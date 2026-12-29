// Encrypted local history (opaque IndexedDB keys + per-record AES-GCM via
// trusted main process). No raw account/history key leaves main.
const LEGACY_DB='bag-desktop', DB='bag-desktop-encrypted-v1', KV='kv';
const CHUNK=256*1024, MAX_FILE=100*1024*1024, MAX_CHUNKS=Math.ceil(MAX_FILE/CHUNK);
const MAX_RECORD=2*1024*1024, PAGE_COUNT=80, LEGACY_LIMIT=5*1024*1024;
const MAX_STAGED=32, MAX_STAGED_BYTES=512*1024*1024, STAGED_TTL=7*24*3600*1000;
const ID=/^[A-Za-z0-9_:-]{1,384}$/;
const enc=new TextEncoder(),dec=new TextDecoder('utf-8',{fatal:true});
let encryptedDb=null,ready=null,activeNative=null,saveTail=Promise.resolve(),ioTail=Promise.resolve();
const written=new Map(); // record fingerprint only; never another plaintext history copy
const BLOB_KINDS=['photo','file','music','voice','vnote'];
function idCheck(id){if(typeof id!=='string'||!ID.test(id))throw Error('Некорректный ID локального вложения');return id;}
function openDb(name){
  return new Promise((res,rej)=>{
    const r=indexedDB.open(name,1);
    r.onupgradeneeded=()=>{if(!r.result.objectStoreNames.contains(KV))r.result.createObjectStore(KV);};
    r.onsuccess=()=>res(r.result);r.onerror=()=>rej(Error('Локальная база недоступна'));
    r.onblocked=()=>rej(Error('Закройте другие окна BAG'));
  });
}
function rawGet(d,key){return new Promise((res,rej)=>{const t=d.transaction(KV,'readonly'),r=t.objectStore(KV).get(key);t.oncomplete=()=>res(r.result);t.onerror=t.onabort=()=>rej(Error('Ошибка чтения локальной базы'));});}
function rawKeys(d){return new Promise((res,rej)=>{const t=d.transaction(KV,'readonly'),r=t.objectStore(KV).getAllKeys();t.oncomplete=()=>res(r.result);t.onerror=t.onabort=()=>rej(Error('Ошибка чтения локальной базы'));});}
function rawCount(d){return new Promise((res,rej)=>{const t=d.transaction(KV,'readonly'),r=t.objectStore(KV).count();t.oncomplete=()=>res(r.result);t.onerror=t.onabort=()=>rej(Error('Ошибка чтения локальной базы'));});}
function rawWrite(d,put=[],del=[]){
  return new Promise((res,rej)=>{
    let t;
    try{
      // Strict IndexedDB durability: no successful ACK before the write transaction commits.
      t=d.transaction(KV,'readwrite',{durability:'strict'});
      if(t.durability!=='strict')throw Error('Строгая запись базы недоступна');
      const s=t.objectStore(KV);for(const [k,v]of put)s.put(v,k);for(const k of del)s.delete(k);
      t.oncomplete=()=>res(true);t.onerror=t.onabort=()=>rej(Error('Запись локальной базы не завершена'));
    }catch(e){try{t?.abort();}catch(_){}rej(e);}
  });
}
function deleteDb(name){return new Promise((res,rej)=>{const r=indexedDB.deleteDatabase(name);r.onsuccess=()=>res(true);r.onerror=()=>rej(Error('Не удалось удалить старую базу'));r.onblocked=()=>rej(Error('Закройте другие окна BAG для завершения переноса'));});}
async function seal(native,key,bytes){
  const r=await native.dataSeal(key,bytes);
  if(!r||typeof r.key!=='string'||!/^[a-f0-9]{64}$/.test(r.key)||!r.body)throw Error('Шифрование локальной записи не выполнено');
  return [r.key,r.body];
}
async function jsonSeal(native,key,value){const bytes=enc.encode(JSON.stringify(value));if(bytes.length>MAX_RECORD)throw Error('Локальная запись слишком велика');return seal(native,key,bytes);}
async function bytesGet(native,d,key){
  const token=await native.dataToken(key),raw=await rawGet(d,token);
  if(raw===undefined)return null;
  const bytes=await native.dataOpen(key,raw);
  if(!(bytes instanceof Uint8Array)&&!(bytes instanceof ArrayBuffer))throw Error('Локальная запись повреждена');
  return bytes instanceof Uint8Array?bytes:new Uint8Array(bytes);
}
async function jsonGet(native,d,key){const b=await bytesGet(native,d,key);return b===null?null:JSON.parse(dec.decode(b));}
const hashHex=async bytes=>Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',bytes)),b=>b.toString(16).padStart(2,'0')).join('');
const metaKey=id=>'a:'+idCheck(id)+':manifest',chunkKey=(id,i)=>'a:'+idCheck(id)+':'+i;
function chunkIndex(i){if(!Number.isInteger(i)||i<0||i>=MAX_CHUNKS)throw Error('Некорректная часть вложения');return i;}
function sizeCheck(n){if(!Number.isSafeInteger(n)||n<1||n>MAX_FILE)throw Error('Вложение превышает лимит 100 МиБ');return n;}
function asView(x){if(x instanceof Uint8Array)return x;if(x instanceof ArrayBuffer)return new Uint8Array(x);throw Error('Некорректное вложение');}
function sourceSize(x){return x instanceof Blob?x.size:asView(x).byteLength;}
async function sourceChunk(x,offset,len){return x instanceof Blob?new Uint8Array(await x.slice(offset,offset+len).arrayBuffer()):asView(x).subarray(offset,offset+len);}
function same(a,b){return a.length===b.length&&a.every((v,i)=>v===b[i]);}
function ioSerial(fn){const p=ioTail.then(fn,fn);ioTail=p.catch(()=>{});return p;}
function cleanManifest(m){
  const size=sizeCheck(m.size),sha256=String(m.sha256||'').toLowerCase();
  if(!/^[a-f0-9]{64}$/.test(sha256))throw Error('Контрольная сумма вложения неверна');
  return {version:1,size,sha256,kind:String(m.kind||'file').slice(0,32),name:String(m.name||'file').slice(0,240),mime:String(m.mime||'application/octet-stream').slice(0,120)};
}
async function hashParts(native,parts){
  const handle=await native.dataHashStart();
  try{
    for await(const b of parts)await native.dataHashUpdate(handle,b);
    return await native.dataHashFinish(handle);
  }finally{try{await native.dataHashCancel(handle);}catch(_){}}
}
function legacyBytes(data){
  if(typeof data!=='string'||data.length>4*Math.ceil(LEGACY_LIMIT/3)||data.length%4!==0||!/^[A-Za-z0-9+/]*={0,2}$/.test(data))throw Error('Старое вложение повреждено или превышает старый лимит');
  const raw=atob(data),b=new Uint8Array(raw.length);for(let i=0;i<b.length;i++)b[i]=raw.charCodeAt(i);
  sizeCheck(b.length);return b;
}
function toBase64(b){
  if(b.length>LEGACY_LIMIT)throw Error('Большое вложение открывается через потоковый просмотр');
  let s='';for(let i=0;i<b.length;i+=16384)s+=String.fromCharCode(...b.subarray(i,i+16384));return btoa(s);
}
function createIO(native,getDb){
  const manifest=(d,id)=>jsonGet(native,d,metaKey(id));
  const chunk=(d,id,i)=>bytesGet(native,d,chunkKey(id,chunkIndex(i)));
  const stages=d=>jsonGet(native,d,'staging-index').then(v=>Object.assign(Object.create(null),v||{}));
  async function deleteStaged(d,id,index){
    const stage=index[id];if(!stage)return;
    const dels=await Promise.all(Object.keys(stage.parts||{}).map(i=>native.dataToken(chunkKey(id,chunkIndex(Number(i))))));
    delete index[id];await rawWrite(d,[await jsonSeal(native,'staging-index',index)],dels);
  }
  async function cleanup(){
    const d=await getDb();
    await ioSerial(async()=>{const index=await stages(d);for(const id of Object.keys(index)){
      if(!ID.test(id))throw Error('Повреждён индекс вложений');
      if(Date.now()-index[id].updated>STAGED_TTL&&!(await manifest(d,id)))await deleteStaged(d,id,index);
    }});
  }
  async function writeChunk(id,i,raw){
    idCheck(id);chunkIndex(i);const b=asView(raw);
    if(!b.length||b.length>CHUNK)throw Error('Некорректный размер части вложения');
    const d=await getDb();
    return ioSerial(async()=>{
      const existing=await manifest(d,id);
      if(existing){const old=await chunk(d,id,i);if(!old||!same(old,b))throw Error('Вложение уже сохранено с другими данными');return true;}
      const index=await stages(d);
      if(!Object.hasOwn(index,id)&&Object.keys(index).length>=MAX_STAGED)throw Error('Слишком много незавершённых вложений');
      const rec=index[id]||{parts:{},updated:Date.now()};
      // At most 512 MiB of staged data, without scanning attachment payloads.
      const total=Object.values(index).flatMap(v=>Object.values(v.parts||{})).reduce((n,v)=>n+Number(v),0);
      const old=Number(rec.parts[i]||0);
      if(total-old+b.length>MAX_STAGED_BYTES)throw Error('Лимит временных вложений');
      rec.parts[i]=b.length;rec.updated=Date.now();index[id]=rec;
      const a=await seal(native,chunkKey(id,i),b),idx=await jsonSeal(native,'staging-index',index);
      await rawWrite(d,[a,idx]);return true;
    });
  }
  async function commit(id,metadata){
    idCheck(id);let wanted;try{wanted=cleanManifest(metadata);}catch(_){return false;}
    const d=await getDb();
    return ioSerial(async()=>{
      const prior=await manifest(d,id);
      if(prior&&(prior.size!==wanted.size||prior.sha256!==wanted.sha256))return false;
      const index=await stages(d),rec=index[id],parts=Math.ceil(wanted.size/CHUNK);
      if(!prior&&(!rec||Object.keys(rec.parts).length!==parts))return false;
      async function* verifiedParts(){
        for(let i=0;i<parts;i++){
          const expected=Math.min(CHUNK,wanted.size-i*CHUNK),b=await chunk(d,id,i);
          if(!b||b.length!==expected||(!prior&&Number(rec.parts[i])!==expected))throw Error('Неполное вложение');
          yield b;
        }
      }
      let digest;
      try{digest=await hashParts(native,verifiedParts());}catch(_){return false;}
      if(digest.size!==wanted.size||digest.sha256!==wanted.sha256)return false;
      if(prior)return true;
      // One strict transaction publishes the manifest and removes the staging
      // marker. A crash before commit leaves encrypted resumable chunks only.
      delete index[id];await rawWrite(d,[await jsonSeal(native,metaKey(id),wanted),await jsonSeal(native,'staging-index',index)]);
      return true;
    });
  }
  async function discard(id){
    idCheck(id);const d=await getDb();return ioSerial(async()=>{if(await manifest(d,id))return false;await deleteStaged(d,id,await stages(d));return true;});
  }
  async function stage({id,bytes,kind,name,mime,size}){
    idCheck(id);const n=sizeCheck(sourceSize(bytes));if(size!==undefined&&size!==n)throw Error('Размер вложения изменился');
    const d=await getDb(),prior=await manifest(d,id);
    const handle=await native.dataHashStart();
    try{
      for(let offset=0,i=0;offset<n;offset+=CHUNK,i++){
        const b=await sourceChunk(bytes,offset,Math.min(CHUNK,n-offset));
        await native.dataHashUpdate(handle,b);await writeChunk(id,i,b);
      }
      const digest=await native.dataHashFinish(handle);
      if(digest.size!==n||(prior&&prior.sha256!==digest.sha256)||!await commit(id,{size:n,sha256:digest.sha256,kind,name,mime}))throw Error('Проверка вложения не пройдена');
      return {size:n,sha256:digest.sha256};
    }catch(e){await discard(id).catch(()=>{});throw e;}
    finally{try{await native.dataHashCancel(handle);}catch(_){}}
  }
  async function read(id,offset,length){
    idCheck(id);const d=await getDb(),m=await manifest(d,id);
    if(!m||!Number.isSafeInteger(offset)||!Number.isSafeInteger(length)||offset<0||length<0||length>CHUNK||offset+length>m.size)throw Error('Вложение недоступно');
    const out=new Uint8Array(length);let n=0;
    while(n<length){const pos=offset+n,i=Math.floor(pos/CHUNK),start=pos%CHUNK,b=await chunk(d,id,i),expected=Math.min(CHUNK,m.size-i*CHUNK);
      if(!b||b.length!==expected)throw Error('Вложение повреждено');const take=Math.min(length-n,b.length-start);if(take<=0)throw Error('Вложение повреждено');out.set(b.subarray(start,start+take),n);n+=take;}
    return out;
  }
  async function hasChunk(id,i,expectedLength){idCheck(id);const d=await getDb();try{return (await chunk(d,id,i))?.length===expectedLength;}catch(_){return false;}}
  async function getBlob(id,mime){
    idCheck(id);const d=await getDb(),m=await manifest(d,id);if(!m)return null;
    const parts=[];
    async function* verified(){for(let offset=0,i=0;offset<m.size;offset+=CHUNK,i++){const b=await chunk(d,id,i);if(!b||b.length!==Math.min(CHUNK,m.size-offset))throw Error('Вложение повреждено');parts.push(b);yield b;}}
    try{const result=await hashParts(native,verified());if(result.size!==m.size||result.sha256!==m.sha256)return null;return new Blob(parts,{type:mime||m.mime});}catch(_){return null;}
  }
  async function readLegacy(id){
    const d=await getDb(),m=await manifest(d,id);if(!m||m.size>LEGACY_LIMIT)return null;
    const blob=await getBlob(id,m.mime);return blob?toBase64(new Uint8Array(await blob.arrayBuffer())):null;
  }
  return {stage,read,writeChunk,commit,hasChunk,discard,getBlob,readLegacy,cleanup,has:async id=>!!await manifest(await getDb(),id)};
}
const META_LIMIT=64*1024*1024,META_BLOCK=1024*1024;
async function readMeta(native,d){
  const desc=await jsonGet(native,d,'meta');
  if(desc===null)return null;
  if(desc.version!==1||!Number.isSafeInteger(desc.bytes)||desc.bytes<1||desc.bytes>META_LIMIT||
      desc.blocks!==Math.ceil(desc.bytes/META_BLOCK)||!/^[a-f0-9]{64}$/.test(desc.sha256||''))throw Error('Повреждён профиль');
  const bytes=new Uint8Array(desc.bytes);
  for(let i=0;i<desc.blocks;i++){
    const b=await bytesGet(native,d,'meta:block:'+i),n=Math.min(META_BLOCK,desc.bytes-i*META_BLOCK);
    if(!b||b.length!==n)throw Error('Неполный профиль');
    bytes.set(b,i*META_BLOCK);
  }
  if(await hashHex(bytes)!==desc.sha256)throw Error('Профиль повреждён');
  written.set('meta',desc.sha256);
  return JSON.parse(dec.decode(bytes));
}
async function metaRecords(native,d,meta,force=false){
  const bytes=enc.encode(JSON.stringify(meta));
  if(!bytes.length||bytes.length>META_LIMIT)throw Error('Профиль слишком велик; исходные данные сохранены');
  const digest=await hashHex(bytes),prev=await jsonGet(native,d,'meta');
  if(!force&&written.get('meta')===digest)return {puts:[],dels:[],fingerprint:digest};
  const puts=[],dels=[],blocks=Math.ceil(bytes.length/META_BLOCK);
  for(let i=0;i<blocks;i++)puts.push(await seal(native,'meta:block:'+i,bytes.subarray(i*META_BLOCK,(i+1)*META_BLOCK)));
  for(let i=blocks;prev&&i<prev.blocks;i++)dels.push(await native.dataToken('meta:block:'+i));
  puts.push(await jsonSeal(native,'meta',{version:1,bytes:bytes.length,blocks,sha256:digest}));
  return {puts,dels,fingerprint:digest};
}
async function legacyDigest(old){
  const keys=(await rawKeys(old)).sort();
  const hashes=[];
  // Each record is processed individually, not a second full history copy.
  for(const key of keys){if(typeof key!=='string')throw Error('Неизвестный формат старой базы');
    hashes.push([key,await hashHex(enc.encode(JSON.stringify(await rawGet(old,key))))]);}
  return {keys,digest:await hashHex(enc.encode(JSON.stringify(hashes)))};
}
async function oldExists(){
  if(typeof indexedDB.databases==='function')return (await indexedDB.databases()).some(v=>v.name===LEGACY_DB);
  return true; // older Chromium: opening an absent store creates only an empty database
}
function historyPages(list){
  const pages=[];let page=[],bytes=2;
  for(const m of list){
    const js=JSON.stringify(m),b=enc.encode(js).length+1;
    if(b>MAX_RECORD-16)throw Error('Сообщение слишком велико для локальной базы');
    if(page.length&&(page.length>=PAGE_COUNT||bytes+b>MAX_RECORD-16)){pages.push(page);page=[];bytes=2;}
    page.push(m);bytes+=b;
  }
  if(page.length)pages.push(page);return pages;
}
function historyKey(peer,i){return 'm:'+idCheck(peer)+':'+i;}
async function savePages(native,d,peer,list){
  const pages=historyPages(list);
  for(let i=0;i<pages.length;i++){
    const key=historyKey(peer,i),value=pages[i],record=await jsonSeal(native,key,value);
    await rawWrite(d,[record]);
    const read=await jsonGet(native,d,key);
    if(JSON.stringify(read)!==JSON.stringify(value))throw Error('Проверка переноса сообщений не пройдена');
  }
  return pages.length;
}
async function migrate(native,d){
  const marker=await jsonGet(native,d,'migration');
  if(marker?.version===1&&marker.complete===true){
    // Retry deletion after a crash, but never destroy data written by an
    // older application after migration. A changed source needs recovery.
    if(await oldExists()){
      const old=await openDb(LEGACY_DB);let source;
      try{source=await legacyDigest(old);}finally{old.close();}
      if(source.digest!==marker.digest&&source.keys.length!==0)throw Error('Старая база изменилась после переноса; исходник сохранён');
      await deleteDb(LEGACY_DB);
    }
    return;
  }
  const old=await openDb(LEGACY_DB),io=createIO(native,()=>Promise.resolve(d));
  try{
    const source=await legacyDigest(old),keys=source.keys,index=Object.create(null);let meta=null,count=0;
    for(const key of keys){
      if(typeof key!=='string')throw Error('Неизвестный формат старой базы');
      const item=await rawGet(old,key);
      if(key==='meta'){
        if(!item||typeof item!=='object'||Array.isArray(item))throw Error('Старый профиль повреждён');
        meta=item;
      }else if(key.startsWith('m:')){
        const peer=idCheck(key.slice(2));if(!Array.isArray(item))throw Error('Старая история повреждена');
        // Very old versions could retain inline media in an unsent row.
        const list=[];
        for(const m of item){
          if(m?.att?.data&&BLOB_KINDS.includes(m.att.kind)){
            const a=m.att,id=idCheck(a.storageId||m.id),bytes=legacyBytes(a.data);
            await io.stage({id,bytes,size:bytes.length,kind:a.kind,name:a.name,mime:a.mime});
            list.push({...m,att:{...a,data:undefined,has:true}});
          }else list.push(m);
        }
        index[peer]=await savePages(native,d,peer,list);count+=item.length;
      }else if(key.startsWith('b:')){
        const id=idCheck(key.slice(2)),bytes=legacyBytes(item);
        const result=await io.stage({id,bytes,size:bytes.length,kind:'file',name:'local-legacy',mime:'application/octet-stream'});
        // stage commits after independently re-reading and hashing all chunks.
        if(result.size!==bytes.length)throw Error('Проверка переноса вложения не пройдена');
      }else throw Error('Неизвестная запись старой базы; исходник сохранён');
    }
    if(keys.length&&meta===null)throw Error('Старая история без профиля сохранена для восстановления');
    if((await legacyDigest(old)).digest!==source.digest)throw Error('Старая база изменилась во время переноса');
    const markerValue={version:1,complete:true,records:keys.length,messages:count,digest:source.digest};
    const puts=[await jsonSeal(native,'history-index',index)],dels=[];
    if(meta!==null){const prepared=await metaRecords(native,d,meta,true);puts.push(...prepared.puts);dels.push(...prepared.dels);}
    await rawWrite(d,puts,dels);
    if(meta!==null&&JSON.stringify(await readMeta(native,d))!==JSON.stringify(meta))throw Error('Проверка профиля не пройдена');
    // Complete marker is committed only AFTER the copied database verified.
    // A crash earlier repeats the idempotent copy; legacy stays intact.
    await rawWrite(d,[await jsonSeal(native,'migration',markerValue)]);
    const check=await jsonGet(native,d,'migration');
    if(!check?.complete||check.records!==keys.length||check.messages!==count||check.digest!==source.digest)throw Error('Проверка переноса не пройдена');
  }finally{old.close();}
  // Only after every encrypted record was verified, retire the original DB.
  // If blocked/error, fail closed and retry on next launch; no silent deletion.
  await deleteDb(LEGACY_DB);
}
async function prepare(native){
  if(ready)return ready;
  activeNative=native;
  ready=(async()=>{
    const d=await openDb(DB);encryptedDb=d;
    const count=await rawCount(d);
    await native.dataInit(count===0);
    await migrate(native,d);
    await createIO(native,()=>Promise.resolve(d)).cleanup();
    return d;
  })().catch(e=>{encryptedDb?.close();encryptedDb=null;ready=null;throw e;});
  return ready;
}
export function createAttachmentIO(native){return createIO(native,()=>prepare(native));}
export async function getAttachmentBlob(native,id,mime){return createAttachmentIO(native).getBlob(id,mime);}
export async function getBlob(id){return activeNative?createAttachmentIO(activeNative).readLegacy(id):null;}
/** No reads/writes to plaintext legacy DB after the verified migration. */
export const kvGet=async key=>{if(!activeNative)throw Error('Хранилище не открыто');return jsonGet(activeNative,await prepare(activeNative),key);};
export const kvSet=async(key,value)=>{if(!activeNative)throw Error('Хранилище не открыто');const d=await prepare(activeNative);return rawWrite(d,[await jsonSeal(activeNative,key,value)]);};
export const kvDel=async key=>{if(!activeNative)throw Error('Хранилище не открыто');return rawWrite(await prepare(activeNative),[],[await activeNative.dataToken(key)]);};

export async function loadStateEx(native){
  let d,meta,index;
  try{d=await prepare(native);meta=await readMeta(native,d);index=await jsonGet(native,d,'history-index')||{};}
  catch(_){return {problem:'idb',detail:'Зашифрованная база не открылась. Исходные данные не удалены.'};}
  let sec=null;try{sec=await native.secretGet();}catch(_){}
  const has=!!(sec?.priv&&sec?.token);
  if(!meta){if(has&&sec.id&&sec.pub&&sec.serverUrl)return {mirror:sec};return {};}
  if(!has)return {problem:'secret',detail:'Ключ устройства недоступен. История сохранена.'};
  if(sec.id&&meta.profile?.id!==sec.id)return {problem:'secret',detail:'Профиль и ключ устройства не совпадают. Данные сохранены.'};
  try{
    const st={...meta,profile:{...meta.profile,priv:sec.priv,token:sec.token},messages:{}};
    const io=createAttachmentIO(native);
    for(const peer of Object.keys(index)){
      const n=index[peer];if(!Number.isSafeInteger(n)||n<0||n>100000)throw Error('Повреждён индекс истории');
      const list=[];for(let i=0;i<n;i++){const page=await jsonGet(native,d,historyKey(peer,i));if(!Array.isArray(page))throw Error('Неполная история');list.push(...page);written.set(historyKey(peer,i),await hashHex(enc.encode(JSON.stringify(page))));}
      st.messages[peer]=list;
    }
    // Only old inline sending messages need legacy base64 on restart. New
    // chunked messages keep storageId and are read on demand by the core.
    for(const list of Object.values(st.messages))for(const m of list)
      if(m.fromMe&&m.status==='sending'&&m.att?.has&&!m.att.storageId){const data=await io.readLegacy(m.id);if(data){m.att.data=data;delete m.att.has;}}
    written.set('history-index',await hashHex(enc.encode(JSON.stringify(index))));
    written.set('secret',await hashHex(enc.encode(JSON.stringify({priv:sec.priv,token:sec.token,id:meta.profile.id,name:meta.profile.name,bio:meta.profile.bio||'',pub:meta.profile.pub,serverUrl:meta.serverUrl}))));
    return {st};
  }catch(_){return {problem:'idb',detail:'История не прошла проверку целостности. Данные сохранены.'};}
}
export async function loadState(native){const r=await loadStateEx(native);return r.st||null;}

async function persist(native,st){
  const d=await prepare(native),{messages,profile,...rest}=st,{priv,token,...pub}=profile;
  const io=createAttachmentIO(native),index=Object.create(null),puts=[],dels=[],deletedLogical=[],fingerprints=new Map(),release=[];
  const old=await jsonGet(native,d,'history-index')||Object.create(null);
  async function add(key,value){
    const bytes=enc.encode(JSON.stringify(value));if(bytes.length>MAX_RECORD)throw Error('Локальная запись слишком велика');
    const fingerprint=await hashHex(bytes);fingerprints.set(key,fingerprint);
    if(written.get(key)!==fingerprint)puts.push(await seal(native,key,bytes));
  }
  for(const [peer,list] of Object.entries(messages)){
    const slim=[];
    for(const m of list){
      const a=m.att;
      if(a&&BLOB_KINDS.includes(a.kind)&&a.data){
        const id=a.storageId||m.id;
        if(!await io.has(id)){const bytes=legacyBytes(a.data);await io.stage({id,bytes,size:bytes.length,kind:a.kind,name:a.name,mime:a.mime});}
        slim.push({...m,att:{...a,data:undefined,has:true}});
        if(m.status!=='sending')release.push({a,data:a.data});
      }else slim.push(m);
    }
    const pages=historyPages(slim);index[peer]=pages.length;
    for(let i=0;i<pages.length;i++)await add(historyKey(peer,i),pages[i]);
  }
  for(const [peer,n] of Object.entries(old))for(let i=Object.hasOwn(index,peer)?index[peer]:0;i<n;i++){
    const key=historyKey(peer,i);dels.push(await native.dataToken(key));deletedLogical.push(key);
  }
  const meta={...rest,profile:pub};
  const secret={priv,token,id:pub.id,name:pub.name,bio:pub.bio||'',pub:pub.pub,serverUrl:rest.serverUrl};
  // Credentials must be durably verified before a new state can be committed.
  const secFingerprint=await hashHex(enc.encode(JSON.stringify(secret)));
  if(written.get('secret')!==secFingerprint){
    if(await native.secretSet(secret)!==true)throw Error('Ключ устройства не сохранён');
  }
  fingerprints.set('secret',secFingerprint);
  const prepared=await metaRecords(native,d,meta);puts.push(...prepared.puts);dels.push(...prepared.dels);fingerprints.set('meta',prepared.fingerprint);
  await add('history-index',index);
  await rawWrite(d,puts,dels);
  for(const k of deletedLogical)written.delete(k);
  for(const [k,v] of fingerprints)written.set(k,v);
  for(const {a,data} of release)if(a.data===data){a.has=true;delete a.data;}
  return true;
}
export function saveState(native,st){
  const operation=saveTail.then(()=>persist(native,st),()=>persist(native,st));
  saveTail=operation.catch(()=>{});return operation;
}
export async function wipe(native){
  await saveTail.catch(()=>{});await ioTail.catch(()=>{});
  encryptedDb?.close();encryptedDb=null;ready=null;written.clear();
  // Never erase a key when IndexedDB deletion was blocked or failed.
  await deleteDb(DB);await deleteDb(LEGACY_DB);
  await native.dataClear();await native.secretClear();activeNative=null;
}

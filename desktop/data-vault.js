'use strict';
// Main-process only. A random per-installation history key is wrapped by
// Electron's OS-backed safeStorage. Renderer never sees the raw key.
const fs=require('node:fs'),path=require('node:path'),crypto=require('node:crypto');
const RECORD_MAX=2*1024*1024, CHUNK_MAX=256*1024, FILE_MAX=100*1024*1024;
const MAGIC=Buffer.from('BAGD1'), KEY_MAGIC=Buffer.from('BAGK1');
const LOGICAL=/^[A-Za-z0-9_:@.-]{1,512}$/;
function protectedStorage(safeStorage,platform=process.platform){
  try{
    if(!safeStorage?.isEncryptionAvailable())return false;
    // Electron basic_text uses a hardcoded password, not an OS secret store.
    if(platform==='linux'&&safeStorage.getSelectedStorageBackend?.()==='basic_text')return false;
    return true;
  }catch(_){return false;}
}
function durableReplace(file,bytes,tries=5){
  const tmp=path.join(path.dirname(file),'.'+path.basename(file)+'.'+crypto.randomUUID()+'.tmp');
  let fd;
  try{
    fd=fs.openSync(tmp,'wx',0o600);
    fs.writeFileSync(fd,bytes);fs.fsyncSync(fd);fs.closeSync(fd);fd=undefined;
    let err;
    for(let i=0;i<tries;i++){
      try{fs.renameSync(tmp,file);err=null;break;}
      catch(e){err=e;if(!['EPERM','EBUSY','EACCES'].includes(e.code))throw e;
        try{Atomics.wait(new Int32Array(new SharedArrayBuffer(4)),0,0,20*(i+1));}catch(_){}}
    }
    if(err)throw err;
    fs.chmodSync(file,0o600);
    // Directory fsync is supported on POSIX; Windows does not expose a
    // normal writable directory fd. File itself was flushed before rename.
    let d;
    try{d=fs.openSync(path.dirname(file),'r');fs.fsyncSync(d);}
    catch(e){if(process.platform!=='win32')throw e;}
    finally{if(d!==undefined)fs.closeSync(d);}
  }finally{
    if(fd!==undefined)try{fs.closeSync(fd);}catch(_){}
    try{fs.unlinkSync(tmp);}catch(_){}
  }
}
function asBytes(value,max){
  if(!(value instanceof Uint8Array)&&!(value instanceof ArrayBuffer))throw Error('invalid binary record');
  const b=value instanceof ArrayBuffer?Buffer.from(value):Buffer.from(value.buffer,value.byteOffset,value.byteLength);
  if(b.length>max)throw Error('record exceeds limit');
  return b;
}
function logicalKey(value){
  if(typeof value!=='string'||!LOGICAL.test(value))throw Error('invalid record key');
  return value;
}
function readRegular(file,max){
  const st=fs.lstatSync(file);
  if(!st.isFile()||st.size<1||st.size>max)throw Error('invalid protected key file');
  return fs.readFileSync(file);
}
function equal(a,b){return a.length===b.length&&crypto.timingSafeEqual(a,b);}
function createDataVault({dir,safeStorage,platform=process.platform}){
  const primary=path.join(dir,'history-key.bin'),backup=path.join(dir,'history-key.bak');
  let key=null;
  const wrapped=bytes=>{
    const result=safeStorage.encryptString(bytes.toString('base64'));
    if(!Buffer.isBuffer(result)||!result.length)throw Error('OS key wrap failed');
    return Buffer.concat([KEY_MAGIC,result]);
  };
  const unwrap=file=>{
    const b=readRegular(file,65536);
    if(!equal(b.subarray(0,KEY_MAGIC.length),KEY_MAGIC))throw Error('unknown protected key format');
    const txt=safeStorage.decryptString(b.subarray(KEY_MAGIC.length));
    const out=Buffer.from(txt,'base64');
    if(out.length!==32||out.toString('base64')!==txt)throw Error('invalid protected key');
    return out;
  };
  function verifyWrite(file,k){
    durableReplace(file,wrapped(k));
    const got=unwrap(file);
    try{if(!equal(got,k))throw Error('protected key verification failed');}finally{got.fill(0);}
  }
  function ensure(allowCreate=false){
    if(!protectedStorage(safeStorage,platform))throw Error('OS-backed encryption unavailable');
    if(key)return true;
    fs.mkdirSync(dir,{recursive:true,mode:0o700});
    const p=fs.existsSync(primary),b=fs.existsSync(backup);
    let a=null,c=null;
    try{
      if(p)try{a=unwrap(primary);}catch(_){}
      if(b)try{c=unwrap(backup);}catch(_){}
      if(a&&c&&!equal(a,c))throw Error('protected key copies disagree');
      const chosen=a||c;
      if(!chosen&&(p||b||!allowCreate))throw Error('protected history key unavailable');
      const next=chosen?Buffer.from(chosen):crypto.randomBytes(32);
      try{
        // Write/verify the missing copy, never generate a replacement for
        // a damaged existing history key. The good copy survives any crash.
        if(!c)verifyWrite(backup,next);
        if(!a)verifyWrite(primary,next);
        key=next;return true;
      }catch(e){next.fill(0);throw e;}
    }finally{a?.fill(0);c?.fill(0);}
  }
  const aad=k=>Buffer.from('BAG desktop data v1\0'+logicalKey(k),'utf8');
  function token(k){ensure();return crypto.createHmac('sha256',key).update(aad(k)).digest('hex');}
  function seal(k,value){
    ensure();const src=asBytes(value,RECORD_MAX),iv=crypto.randomBytes(12);
    const c=crypto.createCipheriv('aes-256-gcm',key,iv);c.setAAD(aad(k));
    const body=Buffer.concat([c.update(src),c.final()]);
    return {key:token(k),body:Buffer.concat([MAGIC,iv,c.getAuthTag(),body])};
  }
  function open(k,value){
    ensure();const b=asBytes(value,RECORD_MAX+33);
    if(b.length<33||!equal(b.subarray(0,5),MAGIC))throw Error('invalid encrypted record');
    const d=crypto.createDecipheriv('aes-256-gcm',key,b.subarray(5,17));
    d.setAAD(aad(k));d.setAuthTag(b.subarray(17,33));
    return Buffer.concat([d.update(b.subarray(33)),d.final()]);
  }
  function clear(){
    // Called only after both IndexedDB stores are confirmed deleted.
    key?.fill(0);key=null;
    for(const f of [primary,backup]){
      try{fs.unlinkSync(f);}catch(e){if(e.code!=='ENOENT')throw e;}
    }
    return true;
  }
  return {ensure,token,seal,open,clear,close(){key?.fill(0);key=null;},files:{primary,backup}};
}
function createHashSessions({now=Date.now,max=4,ttl=120000}={}){
  const jobs=new Map();
  function sweep(){const t=now();for(const [id,j]of jobs)if(t-j.time>ttl)jobs.delete(id);}
  return {
    start(){sweep();if(jobs.size>=max)throw Error('too many hash operations');const id=crypto.randomUUID();jobs.set(id,{h:crypto.createHash('sha256'),n:0,time:now()});return id;},
    update(id,value){sweep();const j=jobs.get(id);if(!j)throw Error('hash operation expired');const b=asBytes(value,CHUNK_MAX);if(j.n+b.length>FILE_MAX){jobs.delete(id);throw Error('attachment size limit');}j.h.update(b);j.n+=b.length;j.time=now();return j.n;},
    finish(id){sweep();const j=jobs.get(id);if(!j)throw Error('hash operation expired');jobs.delete(id);return {size:j.n,sha256:j.h.digest('hex')};},
    cancel(id){jobs.delete(id);return true;},clear(){jobs.clear();}
  };
}
module.exports={createDataVault,createHashSessions,protectedStorage,durableReplace,RECORD_MAX,CHUNK_MAX,FILE_MAX};

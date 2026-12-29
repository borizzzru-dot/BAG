'use strict';
// Device credentials, with backward-reading of legacy P1/R1 records solely
// to migrate them to redundant OS-protected copies. No new plaintext or
// machine/user-name-derived recovery key is written.
const fs=require('node:fs'),path=require('node:path'),os=require('node:os'),crypto=require('node:crypto');
const {protectedStorage,durableReplace}=require('./data-vault');
const defaultIdentity=()=>{let user='';try{user=os.userInfo().username;}catch(_){}return {user,host:os.hostname(),home:os.homedir()};};
function writeAtomic(file,buf){return durableReplace(file,buf);}
function createVault({dir,safeStorage,log=()=>{},identity=defaultIdentity,platform=process.platform}){
  const primaryFile=path.join(dir,'secret.bin'),recFile=path.join(dir,'secret.rec');
  let last={source:null,problems:[],protectedByOs:false};
  const osAvailable=()=>protectedStorage(safeStorage,platform);
  const valid=o=>o&&typeof o==='object'&&typeof o.priv==='string'&&o.priv&&typeof o.token==='string'&&o.token;
  const recKey=salt=>{const i=identity();return crypto.scryptSync('bag-vault|'+i.user+'|'+i.host+'|'+i.home,salt,32,{N:1<<14});};
  function readFile(file){
    const st=fs.lstatSync(file);if(!st.isFile()||st.size<2||st.size>1024*1024)throw Error('invalid credential file');
    const b=fs.readFileSync(file),tag=b.subarray(0,2).toString(),body=b.subarray(2);
    let json,legacy=false;
    if(tag==='E2'||tag==='R2'){if(!osAvailable())throw Error('OS protection unavailable');json=safeStorage.decryptString(body);}
    else if(tag==='E1'){legacy=true;if(!osAvailable())throw Error('OS protection unavailable');json=safeStorage.decryptString(body);}
    else if(tag==='P1'){legacy=true;json=body.toString('utf8');}
    else if(tag==='R1'){
      legacy=true;if(b.length<47)throw Error('invalid legacy credential');
      const key=recKey(b.subarray(2,18));
      try{const d=crypto.createDecipheriv('aes-256-gcm',key,b.subarray(18,30));d.setAuthTag(b.subarray(30,46));json=Buffer.concat([d.update(b.subarray(46)),d.final()]).toString('utf8');}
      finally{key.fill(0);}
    }else throw Error('unknown credential format');
    const parsed=JSON.parse(json),value=legacy?parsed:parsed.value,generation=legacy?0:parsed.generation;
    if(!valid(value)||!Number.isSafeInteger(generation)||generation<0||(!legacy&&parsed.version!==2))throw Error('invalid credential record');
    return {value,generation,legacy};
  }
  function copies(){
    const problems=[];let p=null,r=null,exists=false;
    for(const [file,type]of [[primaryFile,'primary'],[recFile,'recovery']]){
      if(!fs.existsSync(file))continue;exists=true;
      try{const record=readFile(file);if(type==='primary')p=record;else r=record;}
      catch(_){problems.push(type==='primary'?'Основная копия секрета недоступна':'Резервная копия секрета недоступна');}
    }
    if(p&&r&&p.generation===r.generation&&!p.legacy&&!r.legacy&&JSON.stringify(p.value)!==JSON.stringify(r.value))
      return {p,r,chosen:null,source:null,exists,problems:[...problems,'Защищённые копии секрета не совпадают']};
    const chosen=(!p||r&&r.generation>p.generation)?r:p;
    return {p,r,chosen,source:chosen?(chosen===p?'primary':'recovery'):null,exists,problems};
  }
  function verifyWrite(file,tag,value,generation){
    const json=JSON.stringify({version:2,generation,value});
    if(Buffer.byteLength(json)>512*1024)throw Error('credential exceeds limit');
    const body=safeStorage.encryptString(json);
    writeAtomic(file,Buffer.concat([Buffer.from(tag),body]));
    const check=readFile(file);
    if(check.generation!==generation||JSON.stringify(check.value)!==JSON.stringify(value))throw Error('credential verification failed');
  }
  function set(value){
    if(!valid(value))throw Error('Не удалось сохранить ключ устройства');
    if(!osAvailable())throw Error('Защита Windows недоступна; секрет не записан');
    const c=copies();
    if(c.exists&&!c.chosen)throw Error('Существующий ключ устройства не открыт; исходник сохранён');
    const generation=(c.chosen?.generation||0)+1;
    if(!Number.isSafeInteger(generation))throw Error('credential generation exhausted');
    // Backup first; generation chooses the newest verified copy if a crash
    // occurs before the primary is atomically replaced. No unsafe direct-write fallback.
    try{verifyWrite(recFile,'R2',value,generation);verifyWrite(primaryFile,'E2',value,generation);}
    catch(_){last={source:c.source,problems:['Защищённая запись не завершена'],protectedByOs:osAvailable()};log('Защищённая запись секрета не завершена');throw Error('Ключ устройства не подтверждён');}
    last={source:'primary',problems:[],protectedByOs:true};return true;
  }
  function get(){
    const c=copies(),value=c.chosen?.value||null;
    last={source:c.source,problems:c.problems,protectedByOs:osAvailable()};
    if(value&&(!c.p||!c.r||c.p.legacy||c.r.legacy||c.p.generation!==c.r.generation||c.source==='recovery')){
      try{set(value);last={...last,source:c.source};log('Защищённые копии ключа проверены и восстановлены');}
      catch(_){last={source:c.source,problems:[...c.problems,'Не удалось обновить защиту ключа'],protectedByOs:osAvailable()};}
    }
    return {value,source:c.source,problems:last.problems};
  }
  function clear(){
    for(const f of [primaryFile,recFile,primaryFile+'.tmp',recFile+'.tmp'])try{fs.unlinkSync(f);}catch(e){if(e.code!=='ENOENT')throw Error('Не удалось удалить ключ устройства');}
    last={source:null,problems:[],protectedByOs:osAvailable()};return true;
  }
  return {get,set,clear,info:()=>({...last,protectedByOs:osAvailable()}),files:{primaryFile,recFile}};
}
/** Short privacy-safe journal. Caller only supplies fixed operational codes. */
function createMainLog(file,{max=120000,keep=300}={}){
  const stamp=()=>new Date().toISOString().replace('T',' ').slice(0,19);
  return {
    write(text){try{fs.appendFileSync(file,stamp()+'  '+String(text).replace(/\s+/g,' ').slice(0,500)+'\n',{mode:0o600});
      if(fs.statSync(file).size>max)fs.writeFileSync(file,fs.readFileSync(file,'utf8').split('\n').slice(-keep).join('\n'),{mode:0o600});}catch(_){}},
    read(){try{return fs.readFileSync(file,'utf8');}catch(_){return '';}}
  };
}
module.exports={createVault,createMainLog,writeAtomic};

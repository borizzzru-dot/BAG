'use strict';
// Offline migration rollback helper. Never expose this snapshot over network.
// Operator MUST stop BAG first and retain the original JSON + DB + key backup.
const fs=require('node:fs'),path=require('node:path'),crypto=require('node:crypto');
const {readQueueSnapshot}=require('./pending-queue');
if(process.argv.length!==5||process.argv[2]!=='--offline'){
  console.error('Usage (BAG stopped): node export-pending.js --offline LEGACY_PENDING_PATH NEW_EXPORT_PATH');process.exit(2);
}
const source=path.resolve(process.argv[3]),dest=path.resolve(process.argv[4]),tmp=dest+'.tmp-'+process.pid;
if(source===dest||fs.existsSync(dest)){console.error('Choose a new private export file; original not overwritten');process.exit(2);}
let fd;
try{
  const data=readQueueSnapshot(source);
  const count=Object.values(data).reduce((n,a)=>n+a.length,0), body=JSON.stringify(data);
  fd=fs.openSync(tmp,'wx',0o600);fs.writeFileSync(fd,body,'utf8');fs.fsyncSync(fd);fs.closeSync(fd);fd=undefined;
  // Link is exclusive; cannot silently overwrite a previous export.
  fs.linkSync(tmp,dest);fs.unlinkSync(tmp);
  const dir=fs.openSync(path.dirname(dest),'r');try{fs.fsyncSync(dir);}finally{fs.closeSync(dir);}
  const actual=fs.readFileSync(dest);
  if(crypto.createHash('sha256').update(actual).digest('hex')!==crypto.createHash('sha256').update(body).digest('hex'))throw Error('rollback export verification failed');
  console.log('Offline queue export verified: '+count+' unexpired envelopes, mode 0600');
}catch(e){
  if(fd!==undefined)try{fs.closeSync(fd);}catch(_){}
  try{fs.unlinkSync(tmp);}catch(_){}
  console.error('Offline queue export failed:',e.code||e.name);process.exitCode=1;
}

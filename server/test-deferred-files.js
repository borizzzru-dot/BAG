'use strict';
// Synthetic identities, encrypted bytes and disposable server processes only.
const assert = require('node:assert/strict');
const fs = require('node:fs'), path = require('node:path'), os = require('node:os');
const crypto = require('node:crypto'), {spawn} = require('node:child_process');
const WebSocket = require('ws');
const dir = fs.mkdtempSync(path.join(os.tmpdir(),'bag-deferred-test-'));
const users = path.join(dir,'users.json'), pending = users+'.pending', files=users+'.files';
const RX=10*1024*1024+64*1024;
const wait = ms => new Promise(r=>setTimeout(r,ms));
const is=(type,attrs={})=>m=>m.type===type&&Object.entries(attrs).every(([k,v])=>m[k]===v);
const sockets=new Set();
let proc;
async function start() {
  proc=spawn(process.execPath,['-e','const {server}=require("./server");server.listen(0,"127.0.0.1",()=>console.log("PORT="+server.address().port))'],{
    cwd:__dirname,env:{...process.env,USERS_FILE:users,PENDING_FILE:pending,FCM_KEY_FILE:path.join(dir,'none'),TLS_CERT:'',TLS_KEY:'',MAX_FRAME:String(10*1024*1024)},
    stdio:['ignore','pipe','pipe']
  });
  let out=''; proc.stdout.on('data',d=>out+=d); proc.stderr.on('data',d=>out+=d);
  for(let i=0;i<200;i++){const m=out.match(/PORT=(\d+)/);if(m)return Number(m[1]);if(proc.exitCode!==null)throw Error(out);await wait(25)}
  throw Error('server startup timeout');
}
async function stop() {
  for(const ws of sockets)ws.terminate(); sockets.clear();
  if(proc&&proc.exitCode===null&&proc.signalCode===null){const p=new Promise(r=>proc.once('exit',r));proc.kill('SIGKILL');await p;}
}
async function client(port,id,deferred=true,rx=RX) {
  const ws = new WebSocket('ws://127.0.0.1:'+port);
  sockets.add(ws); const q=[];
  ws.on('message',d=>q.push(JSON.parse(d.toString())));
  await new Promise((r,j)=>{ws.once('open',r);ws.once('error',j);});
  ws.j=x=>ws.send(JSON.stringify(x)); ws.next=async(p,ms=12000)=>{
    for(const t=Date.now()+ms;Date.now()<t;){const i=q.findIndex(p);if(i>=0)return q.splice(i,1)[0];await wait(20)}
    throw Error('missing expected packet');
  };
  ws.none=async(p,ms=250)=>{for(const t=Date.now()+ms;Date.now()<t;){assert(!q.some(p),'unsolicited packet');await wait(20);}};
  ws.leave=async()=>{if(ws.readyState===WebSocket.CLOSED)return;const p=new Promise(r=>ws.once('close',r));ws.close();await p;};
  ws.j({type:'hello',id,token:'synthetic-deferred-token-'+id,durableAck:true,rxFrameBytes:rx,deferredFiles:deferred});
  ws.hello=await ws.next(is('hello-ok'));assert.equal(ws.hello.deferredFiles,deferred);
  return ws;
}
const key=crypto.randomBytes(32);
function makeFile(from,to,id,size) {
  const bytes=Buffer.alloc(size,0xa8), hash=crypto.createHash('sha256').update(bytes).digest('hex');
  const meta={kind:'file',name:'fixture.bin',mime:'application/octet-stream'};
  function seal(body){const nonce=crypto.randomBytes(12),a=crypto.createCipheriv('aes-256-gcm',key,nonce);a.setAAD(Buffer.from(['msg',from,to,id].join('|')));return Buffer.concat([nonce,a.update(JSON.stringify(body)),a.final(),a.getAuthTag()]).toString('base64')}
  function open(enc){const b=Buffer.from(enc,'base64'),d=crypto.createDecipheriv('aes-256-gcm',key,b.subarray(0,12));d.setAAD(Buffer.from(['msg',from,to,id].join('|')));d.setAuthTag(b.subarray(-16));return JSON.parse(Buffer.concat([d.update(b.subarray(12,-16)),d.final()]));}
  const packet={type:'msg',to,id,enc:seal({text:'caption',att:{...meta,data:bytes.toString('base64')}}),deferredEnc:seal({text:'caption',att:{...meta,size,rh:hash}})};
  assert(Buffer.byteLength(JSON.stringify(packet)) < 10*1024*1024);
  return {packet,open,bytes,hash};
}
const ack=(ws,m)=>ws.j({type:'delivery-ack',deliveryId:m.deliveryId});
const get=async(ws,from,id,rid)=>{ws.j({type:'file-get',from,id,rid});return await ws.next(is('file-result',{rid}));};
async function main() {
  let port=await start(),a=await client(port,'sender_defer'),b=await client(port,'receiver_defer');
  const one=makeFile('sender_defer','receiver_defer','large1',5*1024*1024);
  await b.leave();
  a.j(one.packet);
  await a.next(is('accepted',{id:'large1'}));
  let disk=require('./pending-queue').readQueueSnapshot(pending);
  const queued=Object.values(disk).flat().find(i=>i.out.id==='large1');
  assert(queued.out.fileDeferred);assert.equal(queued.out.enc,one.packet.deferredEnc);
  assert(!JSON.stringify(disk).includes(one.packet.enc),'full bytes must not be in recipient queue');
  const blob=path.join(files,'sender_defer!receiver_defer!large1.blob');
  assert.equal(fs.readFileSync(blob,'utf8'),one.packet.deferredEnc+'\n'+one.packet.enc);
  assert.equal(fs.statSync(blob).mode&0o777,0o600);
  const retry=makeFile('sender_defer','receiver_defer','large1',5*1024*1024);
  a.j(retry.packet);await a.next(is('accepted',{id:'large1'}));
  assert.equal(fs.readFileSync(blob,'utf8'),one.packet.deferredEnc+'\n'+one.packet.enc,'retry preserves immutable pair');
  await stop();port=await start();a=await client(port,'sender_defer');b=await client(port,'receiver_defer');
  const manifest=await b.next(is('msg',{id:'large1'}));
  assert.equal(manifest.deliveryId,queued.deliveryId);
  const decoded=one.open(manifest.enc);assert.equal(decoded.att.rh,one.hash);assert.equal(decoded.att.size,one.bytes.length);assert(!decoded.att.data);
  ack(b,manifest);b.j({type:'lookup',id:'sender_defer'});await b.next(is('lookup-result'));
  await b.none(is('file-result'));
  // Retry *after* ACK must still relay the first encrypted manifest,
  // not a different (possibly inconsistent) same-ID metadata envelope.
  a.j(retry.packet); await a.next(is('accepted',{id:'large1'}));
  const retried=await b.next(is('msg',{id:'large1'}));
  assert.equal(retried.enc,one.packet.deferredEnc);assert.equal(retried.deliveryId,manifest.deliveryId);ack(b,retried);
  // A different account cannot resolve the same sender+message identifier.
  const c=await client(port,'other_defer');
  const denial=await get(c,'sender_defer','large1','deny');
  assert.equal(denial.reason,'expired-or-unavailable');assert(!denial.enc);
  // Only intentional recipient download retrieves the original after restart/ACK.
  const download=await get(b,'sender_defer','large1','fetch');
  assert.equal(download.enc,one.packet.enc);
  const restored=Buffer.from(one.open(download.enc).att.data,'base64');
  assert(restored.equals(one.bytes));assert.equal(crypto.createHash('sha256').update(restored).digest('hex'),one.hash);
  // Multiple recipients/devices may download independently; no consume-on-read.
  const repeated=await get(b,'sender_defer','large1','fetch2');assert.equal(repeated.enc,one.packet.enc);
  // Legacy Android with modern frame limit receives eager encrypted body, not manifest.
  const legacy=await client(port,'legacy_defer',false);
  const old=makeFile('sender_defer','legacy_defer','legacy1',1024*1024);
  a.j(old.packet);await a.next(is('accepted',{id:'legacy1'}));
  const eager=await legacy.next(is('msg',{id:'legacy1'}));
  assert.equal(eager.enc,old.packet.enc);assert(!eager.fileDeferred);ack(legacy,eager);
  // Recipient downgrades after a manifest is durably queued; restore original frame.
  await b.leave();
  const dow=makeFile('sender_defer','receiver_defer','down1',1024*1024);
  a.j(dow.packet);await a.next(is('accepted',{id:'down1'}));
  b=await client(port,'receiver_defer',false);
  const converted=await b.next(is('msg',{id:'down1'}));
  assert.equal(converted.enc,dow.packet.enc);assert(!converted.fileDeferred);ack(b,converted);
  await b.leave();b=await client(port,'receiver_defer',true);
  // Expired ciphertext is never returned, even if the message remains in chat.
  const thirteenDays=new Date(Date.now()-13*24*3600*1000);fs.utimesSync(blob,thirteenDays,thirteenDays);
  const still=await get(b,'sender_defer','large1','13days');assert.equal(still.enc,one.packet.enc);
  // A retry from the same authenticated sender renews the immutable body.
  a.j(one.packet);await a.next(is('accepted',{id:'large1'}));
  assert(Date.now()-fs.statSync(blob).mtimeMs<10000);
  const expired=new Date(Date.now()-15*24*3600*1000);fs.utimesSync(blob,expired,expired);
  const gone=await get(b,'sender_defer','large1','expired');assert.equal(gone.reason,'expired-or-unavailable');assert(!gone.enc);
  // Flood attempts stop at quota without evicting already accepted transfers.
  // Eight 5MiB uploads are ~75MiB ciphertext >64MiB party quota.
  let blocked=false;
  for(let i=0;i<9;i++){
    const f=makeFile('sender_defer','receiver_defer','q'+i,5*1024*1024);
    a.j(f.packet);
    const answer=await a.next(m=>['accepted','undelivered'].includes(m.type)&&m.id==='q'+i);
    if(answer.type==='undelivered'){assert.equal(answer.reason,'file-storage-full');blocked=true;break;}
    ack(b,await b.next(is('msg',{id:'q'+i})));
  }
  assert(blocked);assert(fs.existsSync(path.join(files,'sender_defer!receiver_defer!down1.blob')));
  assert(!fs.existsSync(blob),'expired blob pruned on next upload');
  console.log('OK: deferred 5 MiB manifest, encrypted durable restart, ACK separation, recipient ACL, explicit fetch, dedup, expiry, legacy downgrade, quota');
}
main().catch(e=>{console.error('FAIL',e);process.exitCode=1;}).finally(async()=>{await stop();fs.rmSync(dir,{recursive:true,force:true});});

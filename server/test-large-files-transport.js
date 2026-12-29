'use strict';
// Synthetic identities, encrypted bytes and disposable server processes only.
const assert = require('node:assert/strict');
const fs = require('node:fs'), path = require('node:path'), os = require('node:os');
const crypto = require('node:crypto'), {spawn} = require('node:child_process');
const WebSocket = require('ws');
const dir = fs.mkdtempSync(path.join(os.tmpdir(),'bag-chunk-loopback-'));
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
async function client(port,id,deferred=true,rx=RX,chunked=true) {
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
  ws.j({type:'hello',id,token:'synthetic-deferred-token-'+id,durableAck:true,rxFrameBytes:rx,deferredFiles:deferred,chunkedFiles:chunked});
  ws.hello=await ws.next(is('hello-ok'));assert.equal(ws.hello.deferredFiles,deferred);assert.equal(ws.hello.chunkedFiles,deferred&&chunked);
  return ws;
}
const {CHUNK,chunks,encryptedBytes}=require('./large-files');
const key=crypto.randomBytes(32),from='sender_chunk',to='receive_chunk',id='transfer21',size=21*1024*1024+123;
function seal(aad,bytes){
  const nonce=crypto.randomBytes(12),c=crypto.createCipheriv('aes-256-gcm',key,nonce);c.setAAD(Buffer.from(aad));
  return Buffer.concat([nonce,c.update(bytes),c.final(),c.getAuthTag()]).toString('base64');
}
function open(aad,enc){
  const raw=Buffer.from(enc,'base64'),c=crypto.createDecipheriv('aes-256-gcm',key,raw.subarray(0,12));
  c.setAAD(Buffer.from(aad));c.setAuthTag(raw.subarray(-16));return Buffer.concat([c.update(raw.subarray(12,-16)),c.final()]);
}
const getBytes=i=>Buffer.alloc(Math.min(CHUNK,size-i*CHUNK),i%256);
const plainDigest=crypto.createHash('sha256');
for(let i=0;i<chunks(size);i++)plainDigest.update(getBytes(i));
const rh=plainDigest.digest('hex');
const manifest=seal('msg|'+from+'|'+to+'|'+id,Buffer.from(JSON.stringify({text:'caption',att:{kind:'file',name:'fixture.bin',mime:'application/octet-stream',size,rh}})));
async function req(ws,type,fields,idOverride=id){
  const rid=crypto.randomUUID();
  ws.j({type,id:idOverride,rid,...fields});
  return await ws.next(is('large-result',{rid}));
}
async function main(){
  let port=await start(),a=await client(port,from),b=await client(port,to);
  let legacy=await client(port,'legacy_aaa',true,RX,false);
  const old=await req(a,'large-begin',{to:'legacy_aaa',size,manifest});
  assert.equal(old.reason,'recipient-update-required');
  await b.leave();
  assert.equal((await req(a,'large-begin',{to,size,manifest})).next,0);
  a.j({type:'msg',to,id,enc:manifest,largeFile:true});
  assert.equal((await a.next(is('undelivered',{id}))).reason,'file-incomplete');
  for(let i=0;i<2;i++){
    const enc=seal(['bag-file-chunk-v1',from,to,id,size,i].join('|'),getBytes(i));
    assert.equal((await req(a,'large-put',{to,index:i,enc})).next,i+1);
  }
  await stop();port=await start();a=await client(port,from);
  assert.equal((await req(a,'large-begin',{to,size,manifest})).next,2);
  for(let i=2;i<chunks(size);i++){
    const enc=seal(['bag-file-chunk-v1',from,to,id,size,i].join('|'),getBytes(i));
    assert.equal((await req(a,'large-put',{to,index:i,enc})).next,i+1);
  }
  assert.equal((await req(a,'large-finish',{to})).done,true);
  a.j({type:'msg',to,id,enc:manifest,largeFile:true});
  await a.next(is('accepted',{id}));
  let q=require('./pending-queue').readQueueSnapshot(pending);
  assert(JSON.stringify(q).length<50000,'only tiny manifest is queued');
  const item=Object.values(q).flat().find(it=>it.out.id===id);
  assert.equal(item.out.enc,manifest);
  assert.equal(item.out.largeFile,true);
  // Metadata survives restart; downgrade does not get an unreadable manifest.
  await stop();port=await start();a=await client(port,from);b=await client(port,to,true,RX,false);
  await b.none(is('msg',{id}));await b.leave();
  b=await client(port,to);
  const received=await b.next(is('msg',{id}));
  assert.equal(received.enc,manifest);
  assert.equal(JSON.parse(open('msg|'+from+'|'+to+'|'+id,received.enc)).att.rh,rh);
  b.j({type:'delivery-ack',deliveryId:received.deliveryId});
  const outsider=await client(port,'outsider_abc');
  assert.equal((await req(outsider,'large-get',{from,index:0})).reason,'expired-or-unavailable');
  const digest=crypto.createHash('sha256');
  for(let i=0;i<chunks(size);i++){
    let r=await req(b,'large-get',{from,index:i});
    assert.equal(r.index,i);assert.equal(r.total,chunks(size));
    digest.update(open(['bag-file-chunk-v1',from,to,id,size,i].join('|'),r.enc));
  }
  assert.equal(digest.digest('hex'),rh);
  console.log('OK: 21 MiB encrypted chunk transport across restart, recipient-only fetch, legacy downgrade/upgrade gating, manifest after fsync, realistic hash');
}
main().catch(e=>{console.error(e);process.exitCode=1;}).finally(async()=>{await stop();fs.rmSync(dir,{recursive:true,force:true});});

'use strict';
const { EventEmitter } = require('node:events');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
let now = 1700000000000;
class FakeDate extends Date { static now() { return now; } }
const data = new Map(), fds = new Map(), wake = [], timers = [];
let nextFd = 100;
const fakeFs = {
  readFileSync(p) { if (!data.has(p)) throw Object.assign(Error('not found'), { code: 'ENOENT' }); return data.get(p); },
  openSync(p) { const fd = ++nextFd; fds.set(fd, p); return fd; },
  writeFileSync(fd, value) { data.set(fds.get(fd), value); },
  fsyncSync() {}, closeSync(fd) { fds.delete(fd); },
  renameSync(a,b) { data.set(b, data.get(a)); data.delete(a); },
  unlinkSync(p) { data.delete(p); },
};
class FakeWSS extends EventEmitter { constructor() { super(); this.clients = new Set(); } }
const mod = { exports: {} };
const fakeRequire = (n) => n === 'fs' ? fakeFs : n === 'http' ? {createServer:()=>new EventEmitter()} : n === 'ws' ? {WebSocketServer:FakeWSS} : n === './fcm' ? {create:()=>({project:'test-only',wake:async(token,kind)=>{ wake.push({token,kind}); return 'ok'; }})} : require(n);
vm.runInNewContext(fs.readFileSync(path.join(__dirname,'server.js'),'utf8'), {
  module:mod, require:fakeRequire, __dirname:'/virtual',
  process:{env:{USERS_FILE:'/virtual/users',PENDING_FILE:'/virtual/queue'}}, Buffer, console, Date:FakeDate,
  setInterval(fn,ms) { timers.push({fn,ms}); return {unref(){}}; }, clearInterval(){},
}, {filename:'server.js'});
const {wss}=mod.exports;
function client(id,{push,online=true}={}) {
  const w=new EventEmitter(); w.readyState=1; w.bufferedAmount=0; w.received=[];
  w.send=(s,cb)=>{w.received.push(JSON.parse(s)); if(cb)setImmediate(()=>cb());};
  w.close=w.terminate=()=>{if(w.readyState===1){w.readyState=3;wss.clients.delete(w);w.emit('close');}};
  w.ping=()=>{};wss.clients.add(w);wss.emit('connection',w,{socket:{remoteAddress:'127.0.0.1'},headers:{}});
  const pub=crypto.generateKeyPairSync('ec',{namedCurve:'prime256v1'}).publicKey.export({format:'der',type:'spki'}).toString('base64');
  w.sendIn=o=>w.emit('message',Buffer.from(JSON.stringify(o)));
  w.sendIn({type:'hello',id,token:'synthetic-long-token-'+id,pub,durableAck:true,fcm:push});
  assert(w.received.some(x=>x.type==='hello-ok'&&x.durableAck)); if(!online)w.close(); return w;
}
const sweep=timers.find(t=>t.ms===5000); assert(sweep,'pending wake sweep must be registered');
const advance=async(ms)=>{now+=ms;sweep.fn();await new Promise(r=>setImmediate(r));};
const count=(name)=>wake.filter(x=>x.token.includes(name)).length;
(async()=>{
 const a=client('sender_test'), b=client('offline_test',{push:'synthetic-offline-fcm-token-1234567890',online:false}), c=client('stale_test',{push:'synthetic-stale-fcm-token-1234567890'}), d=client('awake_test',{push:'synthetic-awake-fcm-token-1234567890'});
 function send(to,id){a.sendIn({type:'msg',id,to,enc:'synthetic-encrypted-envelope'});assert(a.received.some(x=>x.type==='accepted'&&x.id===id));}
 send('offline_test','m1'); assert.equal(count('offline'),1);
 send('stale_test','m2'); assert.equal(count('stale'),0);
 send('awake_test','m3');const got=d.received.find(x=>x.type==='msg'&&x.id==='m3'); assert(got?.deliveryId);
 d.sendIn({type:'delivery-ack',deliveryId:got.deliveryId});
 await advance(8000);assert.equal(count('stale'),1,'stale connected device must be woken');assert.equal(count('awake'),0,'durably acknowledged message must not wake');
 await advance(5000);assert.equal(count('stale'),1,'throttle prevents repeated wake');
 c.close();await advance(20000);assert.equal(count('offline'),2);
 await advance(10000);assert.equal(count('stale'),2);
 await advance(60000);await advance(60000);
 assert.equal(count('awake'),0);assert.equal(count('stale'),2,'fallback retries bounded');assert.equal(count('offline'),3,'one immediate + max two retries');
 const queue=JSON.parse(data.get('/virtual/queue')); assert(Object.values(queue).flat().some(it=>it.out.id==='m2'),'message retained without ACK');
 console.log('OK: pending wake fallback, durable ACK suppression, timeout/throttle and bounded retry');
})().catch(e=>{console.error(e);process.exitCode=1;});

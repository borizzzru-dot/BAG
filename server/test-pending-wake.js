'use strict';
const { EventEmitter } = require('node:events');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const os=require('node:os');
const useSqlite=process.env.BAG_TEST_SQLITE_WAKE==='1';
const temp=useSqlite?fs.mkdtempSync(path.join(os.tmpdir(),'bag-sqlite-wake-')):null;
const queueFile=temp?path.join(temp,'pending.json'):'/virtual/queue';
let sqlite;
let now = 1700000000000;
class FakeDate extends Date { static now() { return now; } }
const data = new Map(), fds = new Map(), wake = [], timers = [], wire = [];
let queueCommits=0, failQueueWrite=false;
let nextFd = 100;
const fakeFs = {
  readFileSync(p) { if (!data.has(p)) throw Object.assign(Error('not found'), { code: 'ENOENT' }); return data.get(p); },
  openSync(p) { const fd = ++nextFd; fds.set(fd, p); return fd; },
  writeFileSync(fd, value) {
    const p=fds.get(fd);
    if(failQueueWrite && p.startsWith('/virtual/queue.tmp-')) { failQueueWrite=false; throw Object.assign(Error('synthetic disk failure'),{code:'EIO'}); }
    data.set(p,value);
  },
  fsyncSync() {}, closeSync(fd) { fds.delete(fd); },
  renameSync(a,b) { data.set(b, data.get(a)); data.delete(a); if(b==='/virtual/queue')queueCommits++; },
  unlinkSync(p) { data.delete(p); },
};
class FakeWSS extends EventEmitter { constructor() { super(); this.clients = new Set(); } }
const mod = { exports: {} };
const fakeSqlite=useSqlite?(()=>{
  const api=require('./pending-queue');
  return {...api,PendingSQLite:class extends api.PendingSQLite{
    constructor(file,opts){super(file,{...opts,now:()=>now,checkSpace:false});sqlite=this;}
    tx(fn){
      if(failQueueWrite){failQueueWrite=false;throw Object.assign(Error('synthetic SQLite failure'),{code:'EIO'});}
      const result=super.tx(fn);queueCommits++;return result;
    }
  }};
})():null;
const fakeRequire = (n) => n === './pending-queue' && fakeSqlite ? fakeSqlite : n === 'fs' ? fakeFs : n === 'http' ? {createServer:()=>new EventEmitter()} : n === 'ws' ? {WebSocketServer:FakeWSS} : n === './fcm' ? {create:()=>({project:'test-only',wake:async(token,kind)=>{ wake.push({token,kind}); return 'ok'; }})} : require(n);
vm.runInNewContext(fs.readFileSync(path.join(__dirname,'server.js'),'utf8'), {
  module:mod, require:fakeRequire, __dirname:'/virtual',
  process:{env:{USERS_FILE:'/virtual/users',PENDING_FILE:queueFile,BAG_QUEUE_BACKEND:useSqlite?'sqlite':'json'}}, Buffer, console, Date:FakeDate,
  setInterval(fn,ms) { timers.push({fn,ms}); return {unref(){}}; }, clearInterval(){},
}, {filename:'server.js'});
const {wss}=mod.exports;
function client(id,{push,online=true,durable=true}={}) {
  const w=new EventEmitter(); w.readyState=1; w.bufferedAmount=0; w.received=[];
  w.send=(s,cb)=>{const m=JSON.parse(s);w.received.push(m);wire.push({id,m,queueCommits});if(cb)setImmediate(()=>cb());};
  w.close=w.terminate=()=>{if(w.readyState===1){w.readyState=3;wss.clients.delete(w);w.emit('close');}};
  w.ping=()=>{};wss.clients.add(w);wss.emit('connection',w,{socket:{remoteAddress:'127.0.0.1'},headers:{}});
  const pub=crypto.generateKeyPairSync('ec',{namedCurve:'prime256v1'}).publicKey.export({format:'der',type:'spki'}).toString('base64');
  w.sendIn=o=>w.emit('message',Buffer.from(JSON.stringify(o)));
  w.sendIn({type:'hello',id,token:'synthetic-long-token-'+id,pub,durableAck:durable,fcm:push});
  assert(w.received.some(x=>x.type==='hello-ok'&&x.durableAck===durable)); if(!online)w.close(); return w;
}
const sweep=timers.find(t=>t.ms===1000); assert(sweep,'pending wake sweep must run every second');
const cleanup=timers.find(t=>t.ms===250);assert(cleanup,'durable ACK cleanup sweep must be registered');
const disk=()=>Object.values(useSqlite?require('./pending-queue').readQueueSnapshot(queueFile,now):JSON.parse(data.get('/virtual/queue')||'{}')).flat();
const advance=async(ms)=>{now+=ms;sweep.fn();await new Promise(r=>setImmediate(r));};
const count=(name)=>wake.filter(x=>x.token.includes(name)).length;
(async()=>{
 const a=client('sender_test'), b=client('offline_test',{push:'synthetic-offline-fcm-token-1234567890',online:false}), c=client('stale_test',{push:'synthetic-stale-fcm-token-1234567890'}), d=client('awake_test',{push:'synthetic-awake-fcm-token-1234567890'});
 function send(to,id){a.sendIn({type:'msg',id,to,enc:'synthetic-encrypted-envelope'});assert(a.received.some(x=>x.type==='accepted'&&x.id===id));}
 send('offline_test','m1'); assert.equal(count('offline'),1);
 send('stale_test','m2'); assert.equal(count('stale'),0);
 const commitsBefore=queueCommits;
 send('awake_test','m3');const got=d.received.find(x=>x.type==='msg'&&x.id==='m3'); assert(got?.deliveryId);
 const sent=wire.findIndex(x=>x.id==='sender_test'&&x.m.type==='accepted'&&x.m.id==='m3');
 const relay=wire.findIndex(x=>x.id==='awake_test'&&x.m.type==='msg'&&x.m.id==='m3');
 assert(sent>=0&&relay>sent,'durably persisted sender acceptance precedes the recipient flush');
 assert(wire[sent].queueCommits>commitsBefore,'acceptance requires an atomic queue commit first');
 for(const id of ['m4','m5','m6'])send('awake_test',id);
 const beforeAcks=queueCommits;
 for(const id of ['m3','m4','m5','m6'])d.sendIn({type:'delivery-ack',deliveryId:d.received.find(x=>x.type==='msg'&&x.id===id).deliveryId});
 assert.equal(queueCommits,beforeAcks,'durable ACKs should free in-memory slots without rewriting the queue for each receipt');
 assert(disk().some(it=>it.out.id==='m3'),'before cleanup a crash can safely replay an already committed recipient message');
 cleanup.fn();assert.equal(queueCommits,beforeAcks+1,'the ACK burst needs a single disk rewrite');
 assert(!disk().some(it=>['m3','m4','m5','m6'].includes(it.out.id)),'only acknowledged items removed');
 assert(disk().some(it=>it.out.id==='m2'),'unacknowledged item retained');
 await advance(2999);assert.equal(count('stale'),0,'no premature FCM for a responsive socket');
 await advance(1);assert.equal(count('stale'),1,'stale connected device must be woken by 3 seconds');assert.equal(count('awake'),0,'durably acknowledged message must not wake');
 await advance(1000);assert.equal(count('stale'),1,'throttle prevents repeated wake');
 c.close();await advance(20000);assert.equal(count('offline'),2);
 await advance(10000);assert.equal(count('stale'),2);
 await advance(60000);await advance(60000);
 assert.equal(count('awake'),0);assert.equal(count('stale'),2,'fallback retries bounded');assert.equal(count('offline'),3,'one immediate + max two retries');
 assert(disk().some(it=>it.out.id==='m2'),'message retained without ACK');
 // A queue write failure is never reported as accepted, or sent onward.
 failQueueWrite=true;a.sendIn({type:'msg',id:'diskfail',to:'awake_test',enc:'synthetic-encrypted-envelope'});
 assert(a.received.some(x=>x.type==='undelivered'&&x.id==='diskfail'&&x.reason==='storage'));
 assert(!a.received.some(x=>x.type==='accepted'&&x.id==='diskfail'));assert(!d.received.some(x=>x.id==='diskfail'));
 // Legacy clients retain the original eager frame/transport callback semantics.
 const old=client('legacy_test',{durable:false});send('legacy_test','old1');
 const legacy=old.received.find(x=>x.type==='msg'&&x.id==='old1');assert(legacy&&!legacy.deliveryId);
 await new Promise(r=>setImmediate(r));assert(!disk().some(it=>it.out.id==='old1'));
 // Any enqueue while ack cleanup is dirty atomically flushes the removals too.
 send('awake_test','m7');d.sendIn({type:'delivery-ack',deliveryId:d.received.find(x=>x.id==='m7'&&x.type==='msg').deliveryId});
 failQueueWrite=true;cleanup.fn();assert(disk().some(it=>it.out.id==='m7'),'failed cleanup keeps old durable snapshot for safe replay');
 send('stale_test','m8');assert(!disk().some(it=>it.out.id==='m7'));assert(disk().some(it=>it.out.id==='m8'));
 console.log('OK: '+(useSqlite?'SQLite WAL':'legacy JSON')+' prompt durable sender acceptance, ACK batch, crash replay safety, storage failure, legacy delivery, 3s wake and bounded retry');
})().catch(e=>{console.error(e);process.exitCode=1;}).finally(()=>{if(sqlite)sqlite.close();if(temp)fs.rmSync(temp,{recursive:true,force:true});});

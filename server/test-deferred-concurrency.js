'use strict';
// Deterministic transport backpressure test: hold send callbacks in the
// actual server handler. Synthetic ciphertext only, no real accounts.
const assert = require('node:assert/strict');
const {EventEmitter} = require('node:events'), vm=require('node:vm');
const fs = require('node:fs'), path=require('node:path');
const source=fs.readFileSync(path.join(__dirname,'server.js'),'utf8');
const data=new Map(), dirs=new Set(), handles=new Map(); let fd=100;
const missing=()=>Object.assign(Error('missing'),{code:'ENOENT'});
const fakeFs={
  mkdirSync(p){dirs.add(p)},chmodSync(){},lstatSync(p){
    if(dirs.has(p))return {isDirectory:()=>true,isFile:()=>false};
    const d=data.get(p);if(!d)throw missing();
    return {isDirectory:()=>false,isFile:()=>true,size:Buffer.byteLength(d.text),mtimeMs:d.mtime};
  },
  readdirSync(p){return [...data.keys()].filter(k=>path.dirname(k)===p).map(k=>path.basename(k));},
  readFileSync(p){if(!data.has(p))throw missing();return data.get(p).text;},
  openSync(p){handles.set(++fd,p);return fd;},writeFileSync(h,text){data.set(handles.get(h),{text,mtime:Date.now()});},
  fsyncSync(){},closeSync(h){handles.delete(h);},
  renameSync(a,b){data.set(b,data.get(a));data.delete(a);},unlinkSync(p){data.delete(p);}
};
class FakeWSS extends EventEmitter {constructor(){super();this.clients=new Set()}}
const mod={exports:{}};
const fakeRequire=n=>n==='fs'?fakeFs:n==='http'?{createServer:()=>new EventEmitter()}:n==='ws'?{WebSocketServer:FakeWSS}:n==='./fcm'?{create:()=>null}:require(n);
vm.runInNewContext(source,{module:mod,require:fakeRequire,__dirname:'/virtual',
  process:{env:{USERS_FILE:'/virtual/users',PENDING_FILE:'/virtual/pending',BAG_QUEUE_BACKEND:'json'}},Buffer,console,Date,
  setInterval(){return {unref(){}}},clearInterval(){}},{filename:'server.js'});
const {wss}=mod.exports;
function client(id) {
  const w=new EventEmitter();w.readyState=1;w.bufferedAmount=0;w.received=[];w.held=[];
  w.send=(s,cb)=>{const m=JSON.parse(s);w.received.push(m);if(cb){if(m.type==='file-result'&&m.enc)w.held.push(cb);else setImmediate(()=>cb())}};
  w.close=w.terminate=()=>{if(w.readyState===1){w.readyState=3;wss.clients.delete(w);w.emit('close',1000)}};
  w.ping=()=>{};wss.clients.add(w);wss.emit('connection',w,{socket:{remoteAddress:'127.0.0.1'},headers:{}});
  w.j=m=>w.emit('message',Buffer.from(JSON.stringify(m)));
  w.j({type:'hello',id,token:'fake-token-deferred-'+id,durableAck:true,deferredFiles:true,rxFrameBytes:10551296});
  assert(w.received.some(m=>m.type==='hello-ok'&&m.deferredFiles));
  return w;
}
const sender=client('sender_fixture'), recipients=Array.from({length:6},(_,i)=>client('recipient_'+i));
const body='A'.repeat(800000), manifest='B'.repeat(100);
for(let i=0;i<recipients.length;i++){
  sender.j({type:'msg',to:'recipient_'+i,id:'message_'+i,enc:body,deferredEnc:manifest});
  assert(sender.received.some(m=>m.type==='accepted'&&m.id==='message_'+i));
  const r=recipients[i], message=r.received.find(m=>m.type==='msg'&&m.id==='message_'+i);
  assert(message?.deliveryId);r.j({type:'delivery-ack',deliveryId:message.deliveryId});
}
function get(i,rid){
 const ws=recipients[i];ws.j({type:'file-get',from:'sender_fixture',id:'message_'+i,rid});
 return ws.received.find(m=>m.type==='file-result'&&m.rid===rid);
}
for(let i=0;i<4;i++){assert.equal(get(i,'g'+i).enc,body);assert.equal(recipients[i].held.length,1);}
assert.equal(get(0,'repeat0').reason,'busy');
assert.equal(get(4,'blocked4').reason,'busy');
// Closing a waiting socket releases its global counter slot.
recipients[0].close();
assert.equal(get(4,'after_close4').enc,body);
// A delayed callback from that closed socket must not release another slot.
recipients[0].held.shift()();
assert.equal(get(5,'blocked5').reason,'busy');
// Ordinary completed send releases the per-socket and global slot.
recipients[1].held.shift()();
assert.equal(get(5,'after_callback5').enc,body);
console.log('OK: deferred file-get concurrency capped globally at four, one per socket; releases on close/completion, stale callback harmless');

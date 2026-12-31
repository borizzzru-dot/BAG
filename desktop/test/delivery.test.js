import { test,before,after } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdtempSync,rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createHash } from 'node:crypto';
import { register,linkJoin,BagClient,emptyState } from '../src/core/client.js';
import * as F from '../src/core/attachment-wire.js';
import * as C from '../src/core/crypto.js';
import {DeliveryRetry} from '../src/core/delivery-retry.js';
const PORT=20000+Math.floor(Math.random()*1000),url='ws://127.0.0.1:'+PORT;
const dir=mkdtempSync(join(tmpdir(),'bag-delivery-'));let srv;
const clients=[];
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
async function until(f,ms=12000){let end=Date.now()+ms;while(Date.now()<end){let a=await f();if(a)return a;await sleep(25);}throw Error('timeout '+f);}
const hash=b=>createHash('sha256').update(b).digest('hex');
const data=n=>Uint8Array.from({length:n},(_,i)=>i%251);
function memoryIO(){
 const committed=new Map(),parts=new Map();let writes=0,gets=0;
 return {committed,parts,get writes(){return writes},get gets(){return gets},
 async stage({id,bytes}){const b=bytes instanceof Blob?new Uint8Array(await bytes.arrayBuffer()):new Uint8Array(bytes);committed.set(id,b);return{size:b.length,sha256:hash(b)};},
 async read(id,offset,length){return committed.get(id).slice(offset,offset+length);},
 async writeChunk(id,index,b){writes++;if(!parts.has(id))parts.set(id,new Map());parts.get(id).set(index,new Uint8Array(b));},
 async hasChunk(id,index,len){return parts.get(id)?.get(index)?.length===len;},
 async commit(id,m){const q=parts.get(id),b=new Uint8Array(m.size);for(let i=0;i<F.partCount(m.size);i++){const p=q?.get(i);if(p?.length!==F.partLength(m.size,i))return false;b.set(p,i*F.CHUNK);}if(hash(b)!==m.sha256)return false;committed.set(id,b);parts.delete(id);return true;},
 async discard(id){parts.delete(id);},
 async getBlob(id,mime){gets++;const b=committed.get(id);return b?new Blob([b],{type:mime}):null;}
 };
}
function start(state,io=memoryIO(),persist=true){
 const durable={snapshot:structuredClone(state),fail:false};
 const c=new BagClient({state,device:'Windows-test',attachmentIO:persist?io:null,persistState:persist?async s=>{if(durable.fail)return false;durable.snapshot=structuredClone(s);return true;}:null});
 clients.push(c);c.start();return {c,io,durable};
}
async function mk(id,persist=true){const state=await register({url,id,name:id});const x=start(state,memoryIO(),persist);await until(()=>x.c.conn==='online');return x;}
before(async()=>{srv=spawn(process.execPath,['server.js'],{cwd:new URL('../../server/',import.meta.url),env:{...process.env,HOST:'127.0.0.1',PORT:String(PORT),USERS_FILE:join(dir,'users.json'),MAX_FRAME_BYTES:String(12*1024*1024)},stdio:'ignore'});await until(async()=>{try{return(await fetch('http://127.0.0.1:'+PORT+'/health')).ok}catch{return false}},8000);});
after(()=>{for(const c of clients)c.stop();srv?.kill();rmSync(dir,{recursive:true,force:true});});
test('wire limits and authenticated Android chunk AAD',async()=>{
 for(const n of [F.DEFERRED,F.DEFERRED+1,F.LEGACY,F.LEGACY+1,20*1024*1024,20*1024*1024+1,F.MAX_FILE]){assert.equal(F.partCount(n),Math.ceil(n/F.CHUNK));assert.equal(F.partLength(n,F.partCount(n)-1),n-(F.partCount(n)-1)*F.CHUNK);}
 assert.throws(()=>F.partCount(F.MAX_FILE+1));assert.throws(()=>F.partCount(0));
 const k=crypto.getRandomValues(new Uint8Array(32)),n=F.CHUNK+7,bytes=data(7),enc=await C.seal(k,'bag-file-chunk-v1|win_a|win_b|id_1|'+n+'|1',bytes);
 assert.deepEqual(await F.openPart(k,'win_a','win_b','id_1',n,1,enc),bytes);assert.equal(await F.openPart(k,'win_a','win_b','id_2',n,1,enc),null);
 const tampered=C.fromB64(enc);tampered[15]^=1;assert.equal(await F.openPart(k,'win_a','win_b','id_1',n,1,C.toB64(tampered)),null);
 assert.equal(F.parseRemoteAtt({kind:'file',name:'a.bin',mime:'application/octet-stream',size:F.DEFERRED,rh:'a'.repeat(64)}),null);
 assert.equal(F.parseRemoteAtt({kind:'file',name:'a.bin',size:F.MAX_FILE,rh:'a'.repeat(64)}).size,F.MAX_FILE);
 assert.equal(F.parseRemoteAtt({kind:'photo',name:'a.png',size:F.LEGACY+1,rh:'a'.repeat(64)}),null);
});
test('server accept offline, restart local durable queue, ACK only after persistence',async()=>{
 const a=await mk('dur_a'),b=await mk('dur_b');assert.equal(a.c.durable,true);b.c.stop();await sleep(100);
 const m=a.c.sendMessage('dur_b','offline durable');
 await until(()=>m.status==='sent');await until(()=>a.durable.snapshot.messages.dur_b?.[0]?.status==='sent');
 a.c.stop();const a2=start(a.durable.snapshot,a.io);await until(()=>a2.c.conn==='online');
 const b2=start(b.durable.snapshot,b.io);b2.durable.fail=true;await until(()=>b2.c.state.messages.dur_a?.length);
 assert.notEqual(a2.c.state.messages.dur_b[0].status,'delivered');
 b2.durable.fail=false;b2.c.reconnect();
 await until(()=>a2.c.state.messages.dur_b[0].status==='delivered',18000);
 assert.equal(b2.c.state.messages.dur_a.length,1);assert.equal(b2.durable.snapshot.messages.dur_a.length,1);
});
test('deferred manifest is downloaded only explicitly; old receiver still gets eager inline',async()=>{
 const a=await mk('def_a'),b=await mk('def_b');const old=await mk('def_old',false);
 const bytes=data(F.DEFERRED+1),blob=new Blob([bytes]);
 const m=await a.c.sendAttachment('def_b',{kind:'file',name:'fixture.bin',mime:'application/octet-stream',blob},{text:'caption'});
 const incoming=await until(()=>b.c.state.messages.def_a?.find(x=>x.id===m.id));
 assert.equal(incoming.text,'caption');assert.equal(incoming.att.remoteSha256,hash(bytes));assert.equal(incoming.att.has,false);
 assert.equal(await b.c.attachmentBlob('def_a',m.id),null);assert.equal(b.io.committed.size,0);
 assert.equal(await b.c.downloadAttachment('def_a',m.id),true);
 assert.equal(hash(new Uint8Array(await (await b.c.attachmentBlob('def_a',m.id)).arrayBuffer())),hash(bytes));
 const oldMsg=await a.c.sendAttachment('def_old',{kind:'file',name:'legacy.bin',mime:'application/octet-stream',blob});
 const legacy=await until(()=>old.c.state.messages.def_a?.find(x=>x.id===oldMsg.id));
 assert.ok(legacy.att.data);assert.equal(hash(C.fromB64(legacy.att.data)),hash(bytes));
 // Independent Android-format encrypted packet; receiver did not produce its sender-side manifest.
 const key=await a.c.keyFor('def_b'),id='android-'+crypto.randomUUID(),aad='msg|def_a|def_b|'+id;
 const att={kind:'file',name:'android.bin',mime:'application/octet-stream'};
 assert.ok(a.c.send({type:'msg',id,to:'def_b',enc:await C.sealText(key,aad,JSON.stringify({text:'android fixture',att:{...att,data:C.toB64(bytes)}})),deferredEnc:await C.sealText(key,aad,JSON.stringify({text:'android fixture',att:{...att,size:bytes.length,rh:hash(bytes)}}))}));
 const android=await until(()=>b.c.state.messages.def_a?.find(x=>x.id===id));assert.equal(android.att.remoteSha256,hash(bytes));
 assert.equal(await b.c.downloadAttachment('def_a',id),true);
 assert.equal(hash(new Uint8Array(await (await b.c.attachmentBlob('def_a',id)).arrayBuffer())),hash(bytes));
 const incompatible=await a.c.sendAttachment('def_old',{kind:'file',name:'not-legacy.bin',mime:'application/octet-stream',blob:new Blob([data(F.LEGACY+1)])});
 await until(()=>incompatible.status==='failed');assert.equal(incompatible.deliveryError,'recipient-update-required');
});
test('chunked upload resumes after disconnect, linked account sync, download verifies bytes',async()=>{
 const a=await mk('chunk_a'),b=await mk('chunk_b');assert.equal(a.c.chunked,true);
 const linkedState=await linkJoin({url,code:await a.c.createLinkCode(),device:'linked'});
 const linked=start(linkedState);await until(()=>linked.c.conn==='online');
 let reads=[],cut=false;const read=a.io.read;
 a.io.read=async(id,off,len)=>{reads.push(off);if(off===F.CHUNK&&!cut){cut=true;a.c.reconnect();await sleep(75);}return read(id,off,len);};
 const bytes=data(F.LEGACY+1),blob=new Blob([bytes]);
 const m=await a.c.sendAttachment('chunk_b',{kind:'file',name:'chunk.bin',mime:'application/octet-stream',blob},{text:'big'});
 const received=await until(()=>b.c.state.messages.chunk_a?.find(x=>x.id===m.id),45000);
 assert.ok(cut);
 assert.equal(received.att.remoteSha256,hash(bytes));assert.equal(received.att.has,false);
 const sync=await until(()=>linked.c.state.messages.chunk_b?.find(x=>x.id===m.id),30000);
 assert.equal(sync.att.remoteSha256,hash(bytes));assert.equal(sync.att.has,false);await until(()=>sync.status==='delivered');
 assert.equal(reads.filter(x=>x===0).length,2,'one first part for recipient, one for linked device; interrupted recipient upload resumes rather than restarts');
 assert.equal(reads[0],0);assert.equal(reads[1],F.CHUNK);assert.equal(reads[2],F.CHUNK);
 // Disconnect after one chunk persisted to the local staging store; second explicit attempt resumes.
 let aborted=false;const write=b.io.writeChunk;
 b.io.writeChunk=async(id,i,p)=>{await write(id,i,p);if(i===0&&!aborted){aborted=true;b.c.reconnect();}};
 assert.equal(await b.c.downloadAttachment('chunk_a',m.id),false);await until(()=>b.c.conn==='online');
 assert.equal(await b.c.downloadAttachment('chunk_a',m.id),true);assert.equal(b.io.writes,F.partCount(bytes.length));
 assert.equal(hash(new Uint8Array(await (await b.c.attachmentBlob('chunk_a',m.id)).arrayBuffer())),hash(bytes));
 // Deliberate local corruption after valid AEAD decryption: final SHA commit must fail and not expose blob.
 const goodWrite=linked.io.writeChunk;let spoil=true;linked.io.writeChunk=async(id,i,p)=>{if(i===0&&spoil){const bad=p.slice();bad[0]^=1;await goodWrite(id,i,bad);}else await goodWrite(id,i,p);};
 assert.equal(await linked.c.downloadAttachment('chunk_b',m.id),false);assert.equal(sync.att.has,false);assert.equal(await linked.c.attachmentBlob('chunk_b',m.id),null);
 spoil=false;assert.equal(await linked.c.downloadAttachment('chunk_b',m.id),true);
 assert.equal(hash(new Uint8Array(await (await linked.c.attachmentBlob('chunk_b',m.id)).arrayBuffer())),hash(bytes));
});

test('sender persists offline file before transport; restart drains it with no duplicate',async()=>{
 const a=await mk('send_a'),b=await mk('send_b');a.c.stop();
 const bytes=data(4096),m=await a.c.sendAttachment('send_b',{kind:'file',name:'offline.bin',mime:'application/octet-stream',blob:new Blob([bytes])});
 assert.equal(m.status,'sending');assert.equal(a.durable.snapshot.messages.send_b[0].att.sha256,hash(bytes));
 const a2=start(a.durable.snapshot,a.io);await until(()=>a2.c.conn==='online');
 const got=await until(()=>b.c.state.messages.send_a?.find(x=>x.id===m.id));assert.equal(got.att.has,true);
 assert.equal(hash(new Uint8Array(await(await b.c.attachmentBlob('send_a',m.id)).arrayBuffer())),hash(bytes));
 await until(()=>a2.c.state.messages.send_b[0].status==='delivered');assert.equal(b.c.state.messages.send_a.length,1);
});

test('replayed durable message after local delete does not resurrect',async()=>{
 const a=await mk('replay_a'),b=await mk('replay_b');const m=a.c.sendMessage('replay_b','delete locally');
 await until(()=>b.c.state.messages.replay_a?.length===1&&m.status==='delivered');
 b.c.deleteMessage('replay_a',m.id);assert.equal(await b.c.persist(),true);b.c.stop();
 const b2=start(b.durable.snapshot,b.io);await until(()=>b2.c.conn==='online');
 const key=await a.c.keyFor('replay_b');const accepted=sleep(650);
 assert.ok(a.c.send({type:'msg',to:'replay_b',id:m.id,enc:await C.sealText(key,'msg|replay_a|replay_b|'+m.id,JSON.stringify({text:'delete locally'}))}));
 await accepted;assert.equal(b2.c.state.messages.replay_a?.length,0);
});

test('durable group status is accepted by all intended recipients, not delivered to one',async()=>{
 const a=await mk('grp_aa'),b=await mk('grp_bb'),c=await mk('grp_cc');
 const gid=a.c.createGroup('Group durable',['grp_bb','grp_cc']);assert.ok(gid);
 await until(()=>b.c.state.messages[gid]?.length&&c.c.state.messages[gid]?.length);c.c.stop();await sleep(100);
 const m=a.c.sendMessage(gid,'group offline peer');await until(()=>m.status==='sent');
 assert.deepEqual([...m.acceptedBy].sort(),['grp_bb','grp_cc']);assert.notEqual(m.status,'delivered');
 const c2=start(c.durable.snapshot,c.io);await until(()=>c2.c.state.messages[gid]?.some(x=>x.id===m.id));await until(()=>m.status==='delivered');
 assert.deepEqual([...m.receivedBy].sort(),['grp_bb','grp_cc']);
});

// Offline multi-device replay: Android-shaped encrypted fixtures and bounded ACK window.
async function historyAccount(id='sync_owner'){
  const pair=await C.generateKeyPair(), state=emptyState();
  state.serverUrl='ws://127.0.0.1:1';state.profile={id,name:id,token:crypto.randomUUID(),...pair};
  return state;
}
async function historySync(state,n,opts={}){
  const id='s-'+n,mid='mid-'+n,me=state.profile.id,key=await C.sharedKey(state.profile.priv,state.profile.pub);
  const body={k:'msg',peer:'sync_peer',mid,text:'Android '+n,ts:1000+n,...opts};
  return {type:'sync',id,from:me,to:me,deliveryId:'d-'+n,enc:await C.sealText(key,`sync|${me}|${me}|${id}`,JSON.stringify(body))};
}
function historyTransport(packets,committed){
  const acks=[],other=[],sockets=[];let queue=packets.slice(),pending=new Map(),violation=null;
  class Socket{
    constructor(){this.readyState=1;this.bufferedAmount=0;sockets.push(this);queueMicrotask(()=>this.onopen?.());}
    recv(m){if(this.readyState===1)this.onmessage?.({data:JSON.stringify(m)});}
    fill(){while(this.readyState===1&&pending.size<4&&queue.length){let m=queue.shift();pending.set(m.deliveryId,m);this.recv(m);}}
    send(raw){
      const m=JSON.parse(raw);
      if(m.type==='hello'){queueMicrotask(()=>{this.recv({type:'hello-ok',durableAck:true});this.fill()});return;}
      if(m.type==='delivery-ack'){
        if(!committed(m.deliveryId))violation='ACK before commit: '+m.deliveryId;
        acks.push(m.deliveryId);pending.delete(m.deliveryId);this.fill();
      }else other.push(m);
    }
    close(){if(this.readyState===3)return;this.readyState=3;queue=[...pending.values(),...queue];pending.clear();this.onclose?.({code:1006});}
  }
  return {Socket,acks,other,sockets,get violation(){return violation},get remaining(){return pending.size+queue.length;}};
}
test('own Android history catches up in bounded durable batches without notifications, duplicates or wrong time',async()=>{
  const state=await historyAccount(), packets=[];
  for(let i=0;i<24;i++)packets.push(await historySync(state,i));
  let snapshot=structuredClone(state),saves=0,notifications=0;
  const t=historyTransport(packets,id=>snapshot.deliverySeen?.some(x=>x.startsWith(id+':')));
  const c=new BagClient({state,WS:t.Socket,persistState:async s=>{saves++;await sleep(24);snapshot=structuredClone(s);return true;}});
  c.on('message',()=>notifications++);const began=Date.now();c.start();
  try{
    await until(()=>t.acks.length===packets.length);
    assert.equal(t.violation,null);assert.equal(t.remaining,0);
    assert.equal(snapshot.messages.sync_peer.length,24);
    assert.deepEqual(snapshot.messages.sync_peer.map(x=>x.time),Array.from({length:24},(_,i)=>1000+i));
    assert.ok(snapshot.messages.sync_peer.every(x=>x.fromMe));assert.equal(snapshot.chats.sync_peer.unread,0);assert.equal(notifications,0);
    console.log('sync 24 frames: strict writes='+saves+', ms='+ (Date.now()-began));
    assert.ok(saves<=8,'24 history frames should use ~6 strict transactions plus initial save; actual '+saves);
    const replay=packets[0];t.sockets.at(-1).recv(replay);
    await until(()=>t.acks.length===25);
    assert.equal(snapshot.messages.sync_peer.length,24);assert.equal(notifications,0);
  }finally{c.stop();}
});
test('failed batch persistence leaves server envelopes unacknowledged and reconnect replay durable',async()=>{
  const state=await historyAccount('sync_fail'),packets=await Promise.all([0,1,2,3].map(n=>historySync(state,n)));
  let snapshot=structuredClone(state),fail=true,failCount=0;
  const t=historyTransport(packets,id=>snapshot.deliverySeen?.some(x=>x.startsWith(id+':')));
  const c=new BagClient({state,WS:t.Socket,persistState:async s=>{
    // Ignore hello-triggered empty save. Fail only after actual changes.
    if(fail&&s.deliverySeen?.length){failCount++;return false;}
    snapshot=structuredClone(s);return true;
  }});
  c.start();
  try{
    await until(()=>failCount>0);
    assert.equal(t.acks.length,0);assert.equal(t.remaining,4);
    fail=false;
    await until(()=>t.acks.length===4);
    assert.equal(t.violation,null);assert.equal(snapshot.messages.sync_peer.length,4);
  }finally{c.stop();}
});
test('mixed valid history / tampered cryptographic envelope / live incoming: no false ACK or own notification',async()=>{
  const state=await historyAccount('sync_mixed'),peer=await historyAccount('sync_peer'),key=await C.sharedKey(peer.profile.priv,state.profile.pub);
  state.contacts.push({id:peer.profile.id,name:'Peer',pub:peer.profile.pub});
  const bad=await historySync(state,1);bad.enc='forged';
  const live={type:'msg',from:peer.profile.id,to:state.profile.id,id:'live-1',deliveryId:'live-d',ts:9000,enc:await C.sealText(key,`msg|${peer.profile.id}|${state.profile.id}|live-1`,JSON.stringify({text:'hello',name:'Peer'}))};
  const packets=[await historySync(state,0),bad,live,await historySync(state,2)];
  let snapshot=structuredClone(state),notifications=0;
  const t=historyTransport(packets,id=>snapshot.deliverySeen?.some(x=>x.startsWith(id+':')));
  const c=new BagClient({state,WS:t.Socket,persistState:async s=>{snapshot=structuredClone(s);return true;}});
  c.on('message',()=>notifications++);c.start();
  try{
    await until(()=>t.acks.length===3);
    assert.equal(t.violation,null);assert.ok(!t.acks.includes(bad.deliveryId));assert.equal(t.remaining,1);
    assert.equal(snapshot.messages.sync_peer.length,3);assert.equal(snapshot.chats.sync_peer.unread,1);assert.equal(notifications,1);
    assert.ok(t.other.some(x=>x.type==='ack'&&x.id==='live-1'));assert.ok(!t.other.some(x=>x.type==='ack'&&x.id.startsWith('s-')));
  }finally{c.stop();}
});


test('actual server offline linked Windows history replays Android sync quietly with durable ACK and no duplicate',async()=>{
  const a=await mk('hist_owner'),code=await a.c.createLinkCode();
  const linkedState=await linkJoin({url,code,device:'Windows-history-test'});
  const count=24, original=Array.from({length:count},(_,i)=>1000+i);
  // Android wire sync envelope: copies only to existing linked devices;
  // no direct-message recipient or history injection beyond this test socket.
  for(let i=0;i<count;i++){
    const packet=await historySync(a.c.state,i);
    const {deliveryId,from,...send}=packet;
    assert.equal(a.c.send(send),true);
  }
  // Server accepts persisted self-sync queue before linked device connects.
  // A protocol lookup over the same socket acts as an ordering barrier.
  assert.ok((await a.c.lookup('hist_owner')).found);
  let snapshot=structuredClone(linkedState),saves=0,notifications=0;
  const w=new BagClient({state:linkedState,persistState:async s=>{saves++;await sleep(24);snapshot=structuredClone(s);return true;}});
  clients.push(w);w.on('message',()=>notifications++);w.start();
  await until(()=>snapshot.messages.sync_peer?.length===count);
  await sleep(500);
  assert.equal(snapshot.chats.sync_peer.unread,0);assert.equal(notifications,0);
  assert.deepEqual(snapshot.messages.sync_peer.map(x=>x.time),original);
  assert.ok(snapshot.messages.sync_peer.every(x=>x.fromMe));
  assert.ok(saves<=count/2+3,'actual server did not batch writes: '+saves);
  let offline=false;const off=w.on('conn',v=>{if(v==='offline')offline=true;});
  w.reconnect();await until(()=>offline&&w.conn==='online');off();await sleep(500);
  assert.equal(snapshot.messages.sync_peer.length,count);assert.equal(notifications,0);
});

test('temporary backpressure reasons preserve durable work; retries are monotonic, per route and max 5 min',()=>{
 for(const r of ['network','busy','storage','queue-full','file-storage-full','offline','push-failed','expired-or-unavailable'])assert.equal(F.retryableReason(r),true,r);
 for(const r of ['unknown-account','recipient-update-required','bad-id','bad-file','integrity','auth'])assert.equal(F.retryableReason(r),false,r);
 let now=0;const b=new DeliveryRetry(()=>now),m={id:'stable'},other={id:'independent'};
 for(const delay of [30000,60000,120000,240000,300000,300000]){
  b.defer(m,'msg:a');assert(!b.allowed(m,'msg:a'));assert(b.allowed(m,'msg:b'));assert(b.allowed(other,'msg:a'));
  now+=delay-1;b.defer(m,'msg:a');assert(!b.allowed(m,'msg:a'));
  now+=Math.min(300000-delay,delay/8)+1;assert(b.allowed(m,'msg:a'));
 }
 b.defer(m,'sync:a');assert(!b.allowed(m,'sync:a'));b.clear(m,'sync:a');assert(b.allowed(m,'sync:a'));
});
test('actual server after injected capacity errors: Windows survives reconnect, stable retry, no duplicate or late demotion',async()=>{
 const b=await mk('cap_win_b'),state=await register({url,id:'cap_win_a',name:'Windows capacity'});
 let now=0,blocked=true,attempts=[],activeSocket,blockText=false,blockOp=false,textAttempts=[],opAttempts=[];
 class CapacitySocket extends WebSocket{
  constructor(u){super(u);activeSocket=this;}
  send(raw){
   const p=JSON.parse(raw);
   if(p.type==='large-begin'&&p.to==='cap_win_b'){
    attempts.push(p.id);
    if(blocked){queueMicrotask(()=>this.onmessage?.({data:JSON.stringify({type:'large-result',request:p.type,rid:p.rid,id:p.id,peer:p.to,reason:'file-storage-full'})}));return;}
   }
   if(p.type==='msg'&&p.to==='cap_win_b'){
    textAttempts.push(p.id);if(blockText){queueMicrotask(()=>this.onmessage?.({data:JSON.stringify({type:'undelivered',kind:'msg',id:p.id,to:p.to,reason:'queue-full'})}));return;}
   }
   if(p.type==='vote'&&p.opId&&p.to==='cap_win_b'){
    opAttempts.push(p.opId);if(blockOp){queueMicrotask(()=>this.onmessage?.({data:JSON.stringify({type:'undelivered',kind:'vote',id:p.id,to:p.to,opId:p.opId,reason:'storage'})}));return;}
   }
   super.send(raw);
  }
 }
 const io=memoryIO(),durable={snapshot:structuredClone(state)};
 const a=new BagClient({state,WS:CapacitySocket,retryNow:()=>now,device:'Windows-capacity-test',attachmentIO:io,persistState:async s=>{durable.snapshot=structuredClone(s);return true;}});
 clients.push(a);a.start();await until(()=>a.conn==='online');
 const reconnect=async()=>{a.reconnect();await until(()=>a.conn!=='online');await until(()=>a.conn==='online');await sleep(450);};
 const bytes=data(F.LEGACY+1);
 const m=await a.sendAttachment('cap_win_b',{kind:'file',name:'stable-capacity.bin',mime:'application/octet-stream',blob:new Blob([bytes])});
 await until(()=>m.deliveryError==='file-storage-full');
 assert.equal(m.status,'sending');assert.equal(durable.snapshot.messages.cap_win_b[0].id,m.id);
 assert.deepEqual(attempts,[m.id]);await reconnect();assert.deepEqual(attempts,[m.id]);
 now=35000;await reconnect();await until(()=>attempts.length===2);assert.equal(m.status,'sending');
 // Force another reconnection within second delay: no upload or duplicate.
 await reconnect();assert.deepEqual(attempts,[m.id,m.id]);
 blocked=false;now=110000;await reconnect();await until(()=>m.status==='delivered',30000);
 assert.deepEqual(attempts,[m.id,m.id,m.id]);assert.equal(b.c.state.messages.cap_win_a.filter(x=>x.id===m.id).length,1);
 assert.equal(m.deliveryError,undefined);
 activeSocket.onmessage({data:JSON.stringify({type:'undelivered',kind:'msg',id:m.id,to:'cap_win_b',reason:'unknown-account'})});
 await sleep(150);assert.equal(m.status,'delivered');assert.equal(m.deliveryError,undefined);
 // A delayed rejection of an already settled own sync does not reintroduce an error.
 await until(()=>!m.pendingSync);activeSocket.onmessage({data:JSON.stringify({type:'undelivered',kind:'sync',id:'s-'+m.id,to:'cap_win_a',reason:'queue-full'})});
 await sleep(150);assert.equal(m.pendingSync,false);assert.equal(m.syncError,undefined);
 // Explicit retry of a delivered message is a no-op, not a resend.
 a.retry('cap_win_b',m.id);assert.equal(m.status,'delivered');assert.deepEqual(attempts,[m.id,m.id,m.id]);
 // Small message rejection receives same per-route policy, even before an ACK.
 blockText=true;const t=a.sendMessage('cap_win_b','retry text');
 await until(()=>t.deliveryError==='queue-full');assert.equal(t.status,'sending');
 await reconnect();assert.deepEqual(textAttempts.filter(x=>x===t.id),[t.id]);
 // Permanent rejection must neither be deferred nor overwritten by a late temporary one.
 function injectText(reason){activeSocket.onmessage({data:JSON.stringify({type:'undelivered',kind:'msg',id:t.id,to:'cap_win_b',reason})});}
 injectText('unknown-account');await until(()=>t.status==='failed');
 injectText('storage');await sleep(100);assert.equal(t.deliveryError,'unknown-account');
 blockText=false;a.retry('cap_win_b',t.id);await until(()=>t.status==='delivered');
 assert.deepEqual(textAttempts.filter(x=>x===t.id),[t.id,t.id]);assert.equal(b.c.state.messages.cap_win_a.filter(x=>x.id===t.id).length,1);
 // Durable edit/reaction operation uses same clock; reconnect cannot storm.
 blockOp=true;await a.react('cap_win_b',t.id,'👍');
 const op=await until(()=>a.state.deliveryOps.find(x=>x.to==='cap_win_b'&&x.error==='storage'));
 assert.equal(op.failed,false);await reconnect();assert.deepEqual(opAttempts.filter(x=>x===op.opId),[op.opId]);
 // Terminal operation rejection survives a late transient; explicit retry once.
 function injectOp(reason){activeSocket.onmessage({data:JSON.stringify({type:'undelivered',kind:'vote',id:t.id,to:'cap_win_b',opId:op.opId,reason})});}
 injectOp('unknown-account');await until(()=>op.failed===true);
 injectOp('queue-full');await sleep(100);assert.equal(op.error,'unknown-account');
 blockOp=false;assert.equal(a.retryOperation(op.opId),true);
 await until(()=>!a.state.deliveryOps.some(x=>x.opId===op.opId));
 await until(()=>b.c.state.messages.cap_win_a.find(x=>x.id===t.id)?.reacts?.cap_win_a==='👍');
 assert.deepEqual(opAttempts.filter(x=>x===op.opId),[op.opId,op.opId]);
});

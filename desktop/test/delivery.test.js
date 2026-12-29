import { test,before,after } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdtempSync,rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createHash } from 'node:crypto';
import { register,linkJoin,BagClient } from '../src/core/client.js';
import * as F from '../src/core/attachment-wire.js';
import * as C from '../src/core/crypto.js';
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

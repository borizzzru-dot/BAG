'use strict';
// Disposable synthetic loopback only. Two authenticated author devices and
// a subscriber: compare-and-publish must reject a stale ACL atomically.
const assert=require('node:assert/strict'),{spawn}=require('node:child_process'),{mkdtempSync,rmSync}=require('node:fs'),{tmpdir}=require('node:os'),{join}=require('node:path'),{createServer}=require('node:net');
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
async function until(fn){const end=Date.now()+5000;while(Date.now()<end){if(await fn())return;await sleep(20);}throw Error('timeout '+fn);}
const free=()=>new Promise(r=>{const s=createServer();s.listen(0,'127.0.0.1',()=>{const p=s.address().port;s.close(()=>r(p));});});
(async()=>{const p=await free(),dir=mkdtempSync(join(tmpdir(),'bag-story-policy-')),url='ws://127.0.0.1:'+p, peers=[];
const child=spawn(process.execPath,['server.js'],{cwd:__dirname,env:{...process.env,PORT:String(p),HOST:'127.0.0.1',USERS_FILE:join(dir,'u.json')},stdio:'ignore'});
async function socket(first){const ws=new WebSocket(url),events=[];ws.onmessage=e=>events.push(JSON.parse(e.data));await new Promise((r,j)=>{ws.onopen=r;ws.onerror=j;});peers.push(ws);const send=x=>ws.send(JSON.stringify(x));send(first);return {ws,events,send};}
async function hello(id,token=crypto.randomUUID()){const s=await socket({type:'hello',id,name:id,token,durableAck:true});await until(()=>s.events.some(x=>x.type==='hello-ok'));assert.equal(s.events.find(x=>x.type==='hello-ok').storyPolicyGuard,true);return s;}
try{await until(async()=>{try{return(await fetch('http://127.0.0.1:'+p+'/health')).ok;}catch{return false;}});
const a=await hello('guard_author'),b=await hello('guard_friend'),c=await hello('guard_other');b.send({type:'subscribe',ids:['guard_author']});c.send({type:'subscribe',ids:['guard_author']});
a.send({type:'privacy',storyAudience:'contacts',storyContacts:['guard_friend'],storyAudienceUpdate:true,storyContactsUpdate:true});await until(()=>a.events.some(x=>x.type==='privacy-ok'&&x.storyAudience==='contacts'));
const lid=crypto.randomUUID().replaceAll('-','').repeat(2),token=crypto.randomUUID();a.send({type:'link-open',lid,blob:'synthetic'});await until(()=>a.events.some(x=>x.type==='link-opened'));
const joiner=await socket({type:'link-join',lid,token,device:'Second fixture'});await until(()=>joiner.events.some(x=>x.type==='link-ok'));joiner.ws.close();const second=await hello('guard_author',token);
second.send({type:'privacy',storyAudience:'public',storyContacts:[],storyAudienceUpdate:true,storyContactsUpdate:true});await until(()=>a.events.some(x=>x.type==='story-policy'&&x.storyAudience==='public'));
a.send({type:'status',sid:'stale_private',text:'Do not publish',opId:'stale_op',expectedStoryAudience:'contacts',expectedStoryContacts:['guard_friend']});await until(()=>a.events.some(x=>x.type==='undelivered'&&x.opId==='stale_op'&&x.reason==='story-policy-changed'));await sleep(50);assert.ok(!b.events.some(x=>x.sid==='stale_private'));assert.ok(!c.events.some(x=>x.sid==='stale_private'));
a.send({type:'status',sid:'invalid_ids',text:'Do not publish',opId:'invalid_op',expectedStoryAudience:'public',expectedStoryContacts:['INVALID']});await until(()=>a.events.some(x=>x.type==='undelivered'&&x.opId==='invalid_op'));
a.send({type:'status',sid:'guarded_public',text:'Allowed',opId:'good_op',expectedStoryAudience:'public',expectedStoryContacts:[]});await until(()=>c.events.some(x=>x.type==='status'&&x.sid==='guarded_public'));
second.send({type:'privacy',storyAudience:'contacts',storyContacts:['guard_friend'],storyAudienceUpdate:true,storyContactsUpdate:true});await until(()=>c.events.some(x=>x.type==='status-del'&&x.sid==='guarded_public'));
a.send({type:'status',sid:'guarded_private',text:'Only friend',opId:'private_op',expectedStoryAudience:'contacts',expectedStoryContacts:['guard_friend']});await until(()=>b.events.some(x=>x.type==='status'&&x.sid==='guarded_private'));await sleep(50);assert.ok(!c.events.some(x=>x.sid==='guarded_private'));
a.send({type:'status',sid:'legacy_android',text:'Old Android still works',opId:'legacy_op'});await until(()=>b.events.some(x=>x.type==='status'&&x.sid==='legacy_android'));assert.ok(!c.events.some(x=>x.sid==='legacy_android'));
console.log('OK: same-account policy notification, atomic stale ACL rejection, malformed contacts, public/private fanout, revocation and old Android compatibility');
}finally{for(const ws of peers)try{ws.close();}catch{}child.kill();await sleep(100);rmSync(dir,{recursive:true,force:true});}})().catch(e=>{console.error(e);process.exitCode=1;});

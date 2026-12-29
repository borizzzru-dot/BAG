import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createServer } from 'node:net';
import { SocialState, validJpeg, orderedStories, storyKey, STORY_TTL } from '../src/core/social.js';
import { BagClient, register } from '../src/core/client.js';
const JPEG='/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/2wBDAQkJCQwLDBgNDRgyIRwhMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjL/wAARCAAQABADASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwDnaKKK9I+WP//Z';
const wait=ms=>new Promise(r=>setTimeout(r,ms));
async function until(fn, ms=6000){const end=Date.now()+ms;while(Date.now()<end){if(await fn())return;await wait(25);}throw Error('timeout '+fn);}
const port=()=>new Promise(resolve=>{const s=createServer();s.listen(0,'127.0.0.1',()=>{const p=s.address().port;s.close(()=>resolve(p));});});

test('bounded JPEG, sequential order, no SVG or malformed media',()=>{
  assert.equal(validJpeg(JPEG),true);assert.equal(validJpeg('data:image/svg+xml;base64,PHN2Zz4='),false);
  assert.equal(validJpeg(JPEG,100),false);assert.equal(validJpeg(JPEG,160000,8),false);
  const now=Date.now(), stories=[{author:'aaaa',sid:'2',time:now},{author:'bbbb',sid:'3',time:now-5},{author:'aaaa',sid:'1',time:now-8},{author:'cccc',sid:'4',time:now-STORY_TTL-1}];
  assert.deepEqual(orderedStories(stories,'bbbb',now).map(x=>x.sid),['3','1','2']);
});

test('Android-shaped fixture: actual server guarded story ACL, avatar refresh, comments, reactions, counts, snapshots and stale draft rejection', {timeout:30000}, async()=>{
  const p=await port(),dir=mkdtempSync(join(tmpdir(),'bag-social-test-')),url='ws://127.0.0.1:'+p,clients=[];
  const srv=spawn(process.execPath,['server.js'],{cwd:new URL('../../server/',import.meta.url),env:{...process.env,PORT:String(p),HOST:'127.0.0.1',USERS_FILE:join(dir,'u.json')},stdio:'ignore'});
  const fixture=async(id, contacts,token=crypto.randomUUID())=>{
    const ws=new WebSocket(url),events=[],client={me:id,conn:'online',state:{settings:{},contacts:contacts.map(id=>({id}))},send(o){if(ws.readyState!==1)return false;ws.send(JSON.stringify(o));return true;},emit(){},changed(){}};
    const social=new SocialState(client,{timeout:2000});ws.onmessage=e=>{const m=JSON.parse(e.data);events.push(m);if(m.type==='hello-ok')social.onHello(m);else social.handle(m);};
    const first=new Promise((resolve,reject)=>{ws.onopen=resolve;ws.onerror=reject;});await first;client.send({type:'hello',id,name:id,token,device:'Android-shaped fixture',durableAck:true});await until(()=>events.some(m=>m.type==='hello-ok'));
    client.send({type:'subscribe',ids:[id,...contacts],replace:true});clients.push({stop:()=>ws.close()});return{ws,client,social,events,token};
  };
  try{
    await until(async()=>{try{return(await fetch('http://127.0.0.1:'+p+'/health')).ok;}catch{return false;}});
    const a=await fixture('social_a',['social_b']), b=await fixture('social_b',['social_a']), outsider=await fixture('social_x',['social_a']);
    // Actual legacy BagClient avatar rendering hook (does not claim durable ack).
    const legacy=new BagClient({state:await register({url,name:'Legacy Windows',id:'social_legacy'})});
    clients.push(legacy);legacy.start();await until(()=>legacy.conn==='online');legacy.ensureContact('social_a','Author');
    await until(()=>a.social.guard&&a.social.policy);
    assert.equal((await a.social.setAudience('contacts',['social_b'])).ok,true);
    assert.equal(a.social.setAvatar(JPEG),true);await until(()=>legacy.social.avatars.get('social_a')===JPEG);
    const privatePolicy=structuredClone(a.social.policy);
    const first=await a.social.publish({text:'Private photo',img:JPEG,color:0x177c88,expectedPolicy:privatePolicy});assert.equal(first.ok,true);
    await until(()=>b.social.list.length===1);await wait(80);assert.equal(outsider.social.list.length,0);
    const story=b.social.list[0];assert.equal(story.img,JPEG);assert.equal(story.text,'Private photo');
    assert.equal((await b.social.view(story)).ok,true);assert.equal((await b.social.comment(story,'Комментарий')).ok,true);
    assert.equal((await b.social.react(story,'❤️')).ok,true);
    const k=storyKey('social_a',story.sid);
    await until(()=>a.social.comments.get(k)?.list.length===1&&a.social.stats.get(k)?.reacts.social_b==='❤️');
    assert.ok(a.social.stats.get(k).views.social_b);
    const comment=a.social.comments.get(k).list[0];assert.equal((await a.social.deleteComment(a.social.list[0],comment)).ok,true);
    await until(()=>!b.social.comments.get(k)?.list.length);
    // Link a second independent same-account device using the existing protocol.
    const lid=crypto.randomUUID().replaceAll('-','').repeat(2), token2=crypto.randomUUID();
    a.client.send({type:'link-open',lid,blob:'synthetic-test-link'});await until(()=>a.events.some(m=>m.type==='link-opened'&&m.lid===lid));
    const joinWs=new WebSocket(url);const linked=new Promise((resolve,reject)=>{joinWs.onopen=()=>joinWs.send(JSON.stringify({type:'link-join',lid,token:token2,device:'Second device'}));joinWs.onmessage=e=>{const m=JSON.parse(e.data);if(m.type==='link-ok')resolve(m);else if(m.type==='link-fail')reject(Error(m.code));};joinWs.onerror=reject;});
    await linked;joinWs.close(); const second=await fixture('social_a',['social_b'],token2);
    // A second device changes policy mid-draft; the active Windows account sees
    // a policy update, while a stale packet is still rejected atomically.
    assert.equal((await second.social.setAudience('public',[])).ok,true);
    await until(()=>a.social.policy?.audience==='public');
    assert.equal((await a.social.publish({text:'Stale draft',expectedPolicy:privatePolicy})).reason,'story-policy-changed');
    a.client.send({type:'status',sid:'stale_draft',text:'Must never arrive',opId:'stale_op',expectedStoryAudience:'contacts',expectedStoryContacts:['social_b']});
    await until(()=>a.events.some(m=>m.opId==='stale_op'&&m.reason==='story-policy-changed'));
    assert.ok(!a.social.list.some(x=>x.sid==='stale_draft'));
    assert.equal((await a.social.setAudience('contacts',[])).ok,true);
    await until(()=>b.social.list.length===0&&outsider.social.list.length===0);
    assert.equal((await b.social.comment(story,'Denied after revocation')).ok,false);
    b.social.reset();assert.equal(b.social.comments.size,0);assert.equal(b.social.stats.size,0);
    // Old Android publishes without the optional guard; server compatibility preserved.
    a.client.send({type:'status',sid:'old_android',text:'Legacy status',opId:'old_op'});
    await until(()=>a.events.some(m=>m.opId==='old_op'&&m.type==='accepted'));
    assert.equal(a.social.list.some(x=>x.sid==='old_android'),true);
    const own=a.social.list.find(x=>x.sid==='old_android'); assert.equal((await a.social.deleteStory(own)).ok,true);
    await until(()=>!a.social.list.some(x=>x.sid==='old_android'));
  }finally{for(const c of clients)c.stop();srv.kill();await wait(150);rmSync(dir,{recursive:true,force:true});}
});

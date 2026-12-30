import {test} from 'node:test';
import assert from 'node:assert/strict';
import {DEFAULT_BAG_SERVER,LEGACY_BAG_SERVER,serverCandidates,callIceServers,browserNetworkBudget,videoBudget,availableOutgoing,tuneRtpSender,CallScope,validRoutingBody,callEnvelope,shareConfiguration} from '../src/core/call-policy.js';
import {register,qrLoginPayload} from '../src/core/client.js';

test('managed signaling aliases prefer 443; custom address is never rewritten',()=>{
  assert.deepEqual(serverCandidates(LEGACY_BAG_SERVER),[DEFAULT_BAG_SERVER,LEGACY_BAG_SERVER]);
  assert.deepEqual(serverCandidates(DEFAULT_BAG_SERVER),[DEFAULT_BAG_SERVER,LEGACY_BAG_SERVER]);
  assert.deepEqual(serverCandidates('wss://example.test:9443/path'),['wss://example.test:9443/path']);
  const qr=qrLoginPayload(DEFAULT_BAG_SERVER,'AAAA-AAAA-AAAA-AAAA-AAAA');
  assert.match(decodeURIComponent(qr),/s=wss:\/\/bag\.al29bag\.site:8443$/);
});
test('registration fallback uses same managed identity only before open',async()=>{
  const urls=[];
  class FakeWS {
    constructor(url){this.url=url;urls.push(url);queueMicrotask(()=>url===DEFAULT_BAG_SERVER?this.onerror():this.onopen());}
    send(raw){const m=JSON.parse(raw);assert.equal(m.type,'hello');queueMicrotask(()=>this.onmessage({data:JSON.stringify({type:'hello-ok'})}));}
    close(){}
  }
  const state=await register({url:LEGACY_BAG_SERVER,name:'Fixture',id:'fixture',WS:FakeWS});
  assert.deepEqual(urls,[DEFAULT_BAG_SERVER,LEGACY_BAG_SERVER]);
  assert.equal(state.serverUrl,LEGACY_BAG_SERVER);
  urls.length=0;
  class RejectWS { constructor(url){urls.push(url);queueMicrotask(()=>this.onopen());}
    send(){queueMicrotask(()=>this.onmessage({data:JSON.stringify({type:'error',code:'id-taken'})}));} close(){} }
  await assert.rejects(register({url:DEFAULT_BAG_SERVER,name:'Fixture',id:'fixture',WS:RejectWS}),/id-taken/);
  assert.deepEqual(urls,[DEFAULT_BAG_SERVER]);
});
test('ICE retains STUN, sorts configured UDP relay before TCP/TLS, never derives relay',()=>{
  const s=callIceServers({urls:['turns:relay.example:443?transport=tcp','turn:relay.example:3478?transport=udp','https://bad.example','turn:relay.example:3478?transport=udp'],username:'ephemeral',credential:'fixture'});
  assert.deepEqual(s[0].urls,['stun:stun.l.google.com:19302','stun:stun1.l.google.com:19302']);
  assert.deepEqual(s[1].urls,['turn:relay.example:3478?transport=udp','turns:relay.example:443?transport=tcp']);
  assert.equal(callIceServers({urls:['turn:relay.example:3478']}).length,1);
});
test('adaptive budgets reserve bandwidth and honor explicit settings',()=>{
  assert.equal(browserNetworkBudget({type:'cellular',downlink:100}).constrained,true);
  assert.equal(videoBudget(2500000,true,true,null),650000);
  assert.equal(videoBudget(2500000,true,false,null),1800000);
  assert.equal(videoBudget(2500000,true,true,2000000),1260000);
  assert.equal(videoBudget(2500000,true,true,100000),40000);
  assert.equal(videoBudget(2500000,true,false,10000000),2500000);
  assert.equal(videoBudget(2500000,false,true,100000),2500000);
  assert.ok(videoBudget(700000,true,true,2000000,3)<700000);
  const stats=new Map([['t',{type:'transport',selectedCandidatePairId:'p'}],['p',{type:'candidate-pair',state:'succeeded',availableOutgoingBitrate:1000000}],['old',{type:'candidate-pair',state:'succeeded',nominated:true,availableOutgoingBitrate:3000000}]]);
  assert.equal(availableOutgoing(stats),1000000);
});
test('portable bitrate applied first and voice priority preserved',async()=>{
  let params={encodings:[{networkPriority:'high'}]},applied=[];
  const sender={getParameters:()=>structuredClone(params),setParameters:async p=>{params=structuredClone(p);applied.push(params);}};
  await tuneRtpSender(sender,{maxBitrate:500000,degradationPreference:'balanced'});
  assert.equal(applied[0].encodings[0].maxBitrate,500000);
  assert.equal(params.encodings[0].networkPriority,'low');
  await tuneRtpSender(sender,{audio:true});
  assert.equal(params.encodings[0].networkPriority,'high');
});
test('Android call scope pins cid and authenticated device after answer; old Windows remains compatible',()=>{
  const cid='new-call-123', own='abcdef123456', peer='123456abcdef', other='bbbbbbbbbbbb';
  const outgoing=new CallScope(cid);
  assert.ok(outgoing.match({cid,fromDevice:peer,toDevice:own},own,true));
  assert.deepEqual(outgoing.fields(),{cid,toDevice:peer});
  assert.deepEqual(outgoing.fields(true),{cid});
  assert.ok(!outgoing.match({cid:'old-call',fromDevice:peer},own));
  assert.ok(!outgoing.match({cid,fromDevice:other},own));
  assert.ok(!outgoing.match({fromDevice:peer},own));
  const legacy=new CallScope(cid);
  assert.ok(legacy.match({fromDevice:peer},own,true));
  assert.ok(legacy.match({fromDevice:peer},own));
  const body={cid,toDevice:peer,gid:'room-1'};
  const outer=callEnvelope('call-sdp','fixture',body,'ciphertext');
  assert.ok(validRoutingBody(body,outer));
  assert.ok(!validRoutingBody(body,{...outer,cid:'old-call'}));
});

test('game, clarity and constrained share profiles are bounded, no upscaling or forced exact FPS',()=>{
 const game=shareConfiguration({shareProfile:'game'}),clarity=shareConfiguration({shareProfile:'clarity'}),economy=shareConfiguration({shareProfile:'economy'});
 assert.deepEqual(game.video,{width:{max:1920},height:{max:1080},frameRate:{ideal:60,max:60}});assert.equal(game.hint,'motion');
 assert.equal(clarity.hint,'detail');assert.equal(clarity.fps,15);
 assert.equal(economy.topBps,850000);assert.equal(economy.video.width.max,1280);
 const invalid=shareConfiguration({shareProfile:'__proto__',shareRes:'x',shareFps:-999});assert.equal(invalid.fps,30);assert.equal(invalid.res,'1080');
 const native=shareConfiguration({shareProfile:'custom',shareRes:'native',shareFps:60});assert.deepEqual(native.video,{frameRate:{ideal:60,max:60}});
});

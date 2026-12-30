import { test } from 'node:test';
import assert from 'node:assert/strict';
import {chooseAudioRoute,playOnSink} from '../src/core/audio-route.js';
import { CallScope } from '../src/core/call-policy.js';
import { GroupCall } from '../src/core/group.js';
import { CallManager, defaultMediaPrefs, validScreenMid, videoDegradationPreference } from '../src/core/call.js';
import { ownAudioExcluded, SHARE_AUDIO_CONSTRAINTS, shareVolume } from '../src/core/shareaudio.js';
import {distinctOutputRoutes,sameOutputRoute,openEndpointOutput} from '../src/core/endpoint-route.js';

// в Node нет MediaStream — конструктору CallManager достаточно пустой заглушки
globalThis.MediaStream ||= class { constructor(t = []) { this.t = [...t]; } getTracks() { return [...this.t]; } getAudioTracks() { return this.t.filter((x) => x.kind === 'audio'); } getVideoTracks() { return this.t.filter((x) => x.kind === 'video'); } addTrack(x) { this.t.push(x); } removeTrack(x) { this.t = this.t.filter((y) => y !== x); } };

const track = (kind, settings = {}) => ({ kind, enabled: true, stopped: false, onended: null, contentHint: '', getSettings: () => settings, stop() { this.stopped = true; } });
const stream = (...tr) => { const list = [...tr]; return { getTracks: () => [...list], getVideoTracks: () => list.filter((t) => t.kind === 'video'), getAudioTracks: () => list.filter((t) => t.kind === 'audio'), removeTrack(t) { const i = list.indexOf(t); if (i >= 0) list.splice(i, 1); } }; };
const sender = (t = null) => ({ track: t, async replaceTrack(x) { this.track = x; }, getParameters: () => ({ encodings: [{}] }), async setParameters() {} });

/** Собирает CallManager с поддельным окружением и «активным» звонком; getDisplayMedia отвечает по очереди из `answers`. */
function setup(answers, grant) {
  const calls = [], notices = [], logs = [], added = [];
  const videoSender = sender({ kind: 'video' }), micSender = sender(track('audio'));
  class AC { state='running'; gain={gain:{value:1},connect(n){return n;}}; out=track('audio'); createMediaStreamDestination(){return {stream:new MediaStream([this.out])};} createGain(){return this.gain;} createMediaStreamSource(){return {connect(n){return n;}};} async resume(){} async close(){this.state='closed';} }
  const pc = {
    getSenders: () => [videoSender, micSender, ...added], getTransceivers: () => [],
    addTrack(t) { const s = sender(t); added.push(s); return s; },
  };
  const env = {
    AudioContext: AC,
    native: { chooseScreen: async () => grant },
    mediaDevices: { async getDisplayMedia(c) { calls.push(c); const a = answers.shift(); if (a instanceof Error) throw a; return a; } },
  };
  const client = { on() {}, sendCall: async () => {} };
  const cm = new CallManager(client, () => defaultMediaPrefs(), env);
  cm.s = { phase: 'active', peer: 'p', sharing: false, incoming: false }; cm.pc = pc; cm.mic = micSender.track;
  cm.on('notice', (t) => notices.push(t)); cm.on('log', (t) => logs.push(t));
  return { cm, calls, notices, logs, added, videoSender, micSender };
}

test('звук компьютера передаётся, когда захват исключает звук самого звонка', async () => {
  const sys = track('audio', { restrictOwnAudio: true });
  const { cm, calls, added, notices } = setup([stream(track('video'), sys)]);
  assert.equal(await cm.startShare({ id: 'screen:0', audio: true }), true);
  assert.equal(calls.length, 1);
  assert.equal(calls[0].audio.restrictOwnAudio, true);
  assert.equal(added.length, 1); assert.equal(added[0].track, cm.sysAudio.out);
  assert.equal(cm.s.shareAudio, true); assert.equal(notices.length, 0); assert.equal(sys.stopped, false);
  const processor = cm.sysAudio; cm.setShareAudioVolume(0); assert.equal(processor.gain.gain.value, 0); assert.equal(cm.mic.enabled, true);
  cm.setShareAudioVolume(67); assert.equal(processor.gain.gain.value, .67); assert.equal(calls.length, 1); assert.equal(added.length, 1);
  await cm.stopShare(); assert.equal(sys.stopped, true); assert.equal(processor.out.stopped, true); assert.equal(processor.ctx.state, 'closed'); assert.equal(cm.mic.stopped, false); assert.equal(added[0].track, null);
});

test('если ОС не смогла исключить звук звонка, системный звук НЕ отправляется (иначе собеседник слышит себя)', async () => {
  for (const settings of [{ restrictOwnAudio: false }, {}, { echoCancellation: false }]) {
    const sys = track('audio', settings), vid = track('video');
    const { cm, added, notices, videoSender } = setup([stream(vid, sys)]);
    assert.equal(await cm.startShare({ id: 'screen:0', audio: true }), true, 'показ экрана всё равно начинается');
    assert.equal(added.length, 0, 'дорожка звука не добавлена: ' + JSON.stringify(settings));
    assert.equal(sys.stopped, true, 'захват звука остановлен');
    assert.equal(videoSender.track, vid, 'видео идёт');
    assert.equal(cm.s.shareAudio, false);
    assert.equal(notices.length, 1); assert.match(notices[0], /Windows/);
  }
});

test('показ экрана никогда не запрашивает системный звук без исключения звука приложения', async () => {
  const { cm, calls, added } = setup([new Error('no audio loopback'), stream(track('video'))]);
  assert.equal(await cm.startShare({ id: 'screen:0', audio: true }), true);
  assert.equal(calls.length, 2);
  for (const c of calls) assert.ok(c.audio === false || c.audio.restrictOwnAudio === true, 'запрос звука без restrictOwnAudio: ' + JSON.stringify(c.audio));
  assert.equal(added.length, 0);
  const none = setup([stream(track('video'))]);
  assert.equal(await none.cm.startShare({ id: 'screen:0', audio: false }), true);
  assert.equal(none.calls[0].audio, false);
});

test('ownAudioExcluded: только явное true считается подтверждением', () => {
  assert.equal(ownAudioExcluded(track('audio', { restrictOwnAudio: true })), true);
  for (const s of [{ restrictOwnAudio: false }, {}, { restrictOwnAudio: 'true' }]) assert.equal(ownAudioExcluded(track('audio', s)), false);
  assert.equal(ownAudioExcluded(null), false);
  assert.equal(ownAudioExcluded({ getSettings() { throw new Error('x'); } }), false);
  assert.equal(SHARE_AUDIO_CONSTRAINTS.restrictOwnAudio, true);
});

test('подтверждённый нативный идентификатор исключения, без небезопасной петли', async () => {
  assert.equal(ownAudioExcluded(track('audio',{deviceId:'loopbackWithoutChrome'}),true),true);
  assert.equal(ownAudioExcluded(track('audio',{deviceId:'loopbackWithoutChrome'})),false);
  assert.equal(ownAudioExcluded(track('audio',{deviceId:'loopback',restrictOwnAudio:false}),true),false);
  const {cm, calls, added}=setup([stream(track('video'))],{audioAllowed:false,excluded:false});
  await cm.startShare({id:'screen:0',audio:true}); assert.equal(calls[0].audio,false); assert.equal(added.length,0);
  assert.equal(shareVolume(-1),0); assert.equal(shareVolume(999),100); assert.equal(shareVolume(NaN),100);
});

const output=(deviceId,groupId,label=deviceId)=>({kind:'audiooutput',deviceId,groupId,label});
const twoOutputs=[output('default','desktop'),output('communications','usb'),output('physical-speakers','desktop'),output('physical-headphones','usb')];
test('Windows 10: default / communications aliases and unknown groups are never accepted as separate endpoints',()=>{
  const routes=distinctOutputRoutes(twoOutputs);
  assert.deepEqual(routes.map(r=>r.id),['physical-headphones']);
  assert.equal(routes[0].defaultId,'physical-speakers');
  assert.equal(distinctOutputRoutes(twoOutputs.filter(x=>x.groupId==='desktop')).length,0);
  assert.equal(distinctOutputRoutes([output('default',''),output('headphones','usb')]).length,0);
  assert.equal(distinctOutputRoutes([...twoOutputs,output('duplicate-speakers','desktop')]).length,0);
  assert.equal(sameOutputRoute(routes[0],{...routes[0],defaultId:'new-device'}),false);
});
test('explicit WebAudio output starts after old playback is paused; device or sink change stops route, no fallback',async()=>{
  class EndpointAC extends EventTarget{
    constructor(opts){super();this.sinkId=opts.sinkId;this.state='suspended';this.destination={};EndpointAC.last=this;}
    async setSinkId(id){this.sinkId=id;}
    async resume(){assert.equal(paused,true);this.state='running';}
    async close(){this.state='closed';}
    createGain(){return {gain:{value:1},connect(n){return n;},disconnect(){}};}
    createMediaStreamSource(){return {connect(n){return n;},disconnect(){}};}
  }
  const md=new EventTarget();let devs=twoOutputs;md.enumerateDevices=async()=>devs;
  let paused=false;let lost=0;
  const o=await openEndpointOutput({AC:EndpointAC,mediaDevices:md,selected:'physical-headphones',beforeResume:()=>{paused=true;},onLost:()=>lost++});
  assert.equal(o.sinkId(),'physical-headphones');assert.equal(await o.valid(),true);
  EndpointAC.last.dispatchEvent(new Event('sinkchange'));assert.equal(lost,0);
  devs=[output('default','usb'),...twoOutputs.slice(1)];md.dispatchEvent(new Event('devicechange'));
  assert.equal(lost,1);assert.equal(await o.valid(),false);o.close();assert.equal(EndpointAC.last.state,'closed');
  assert.equal(await o.valid(),false);md.dispatchEvent(new Event('devicechange'));assert.equal(lost,1);
  await assert.rejects(openEndpointOutput({AC:EndpointAC,mediaDevices:md,selected:'physical-headphones'}),/подтвердить/);
});
test('Win10 verified route only: separate output, system gain, stop capture before ordinary playback resumes',async()=>{
  const sys=track('audio',{restrictOwnAudio:false}),vid=track('video');
  const {cm,added,calls}=setup([stream(vid,sys)]);
  let closed=false,valid=true;const choices=[];
  cm.env.native={screenAudioCapability:async()=>({mode:'endpoint'}),chooseScreen:async(id,audio,verified)=>{choices.push({id,audio,verified});return {audioAllowed:!!verified,endpoint:!!verified};}};
  cm.prepareShareAudioRoute=async selected=>{assert.equal(selected,'physical-headphones');return {valid:async()=>valid,close(){assert.equal(sys.stopped,true,'не возвращать звук звонка на default до остановки захвата');closed=true;}}};
  assert.equal(await cm.startShare({id:'screen:0',audio:true,route:'physical-headphones'}),true);
  assert.equal(choices[0].verified,true);assert.equal(calls[0].audio.restrictOwnAudio,false);assert.equal(cm.s.shareAudio,true);
  const proc=cm.sysAudio;cm.setShareAudioVolume(0);assert.equal(proc.gain.gain.value,0);assert.equal(cm.mic.enabled,true);
  valid=false;cm.stopSystemShareAudio('router changed');assert.equal(closed,true);assert.equal(sys.stopped,true);
  assert.equal(proc.out.stopped,true);assert.equal(added[0].track,null);assert.equal(cm.s.sharing,true);assert.equal(vid.stopped,false);assert.equal(cm.s.shareAudio,false);assert.equal(cm.mic.stopped,false);
  await cm.stopShare();
});
test('Win10 route invalid after capture authorization: ordinary loopback is stopped, video remains',async()=>{
  const sys=track('audio',{restrictOwnAudio:false});const {cm,added}=setup([stream(track('video'),sys)]);let count=0,closed=0;
  cm.env.native={screenAudioCapability:async()=>({mode:'endpoint'}),chooseScreen:async(id,audio,verified)=>({audioAllowed:!!verified,endpoint:!!verified})};
  cm.prepareShareAudioRoute=async()=>({valid:async()=>++count<=2,close:()=>{closed++;}});
  assert.equal(await cm.startShare({id:'screen:0',audio:true,route:'headphones'}),true);
  assert.equal(sys.stopped,true);assert.equal(closed,1);assert.equal(added.length,0);assert.equal(cm.s.shareAudio,false);
});

test('encrypted camera keeps selected resolution while still permitting bitrate/framerate control; unencrypted call retains preference',()=>{
  for(const pref of ['balanced','maintain-resolution','maintain-framerate',undefined]){
    assert.equal(videoDegradationPreference(false,true,pref),'maintain-resolution');
    assert.equal(videoDegradationPreference(true,false,pref),'maintain-resolution');
    assert.equal(videoDegradationPreference(true,true,pref),'maintain-resolution');
  }
  assert.equal(videoDegradationPreference(false,false,'maintain-framerate'),'maintain-framerate');
  assert.equal(videoDegradationPreference(false,false,'balanced'),'balanced');
  assert.equal(videoDegradationPreference(false,false,undefined),'balanced');
});

test('dual video: explicit screen MID is a video SDP section, never arbitrary or audio MID',()=>{
  const offer='v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=mid:0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=mid:1\r\na=sendrecv\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=mid:share2\r\na=sendonly\r\n';
  assert.equal(validScreenMid(offer,'share2'),true);assert.equal(validScreenMid(offer,'0'),false);assert.equal(validScreenMid(offer,'absent'),false);assert.equal(validScreenMid(offer,'share2\r\na=sendonly'),false);assert.equal(validScreenMid(offer.replace('a=sendonly','a=recvonly'),'share2'),false);
});
test('dual-video sender preserves camera and microphone, reuses distinct screen sender, removes only screen',async()=>{
  const v1=track('video'),v2=track('video'),cam=track('video'),{cm,videoSender,added}=setup([stream(v1),stream(v2)]);
  videoSender.track=cam;cam.readyState='live';cam.muted=false;
  cm.cam=cam;cm.s.dualVideo=true;cm.s.camOn=true;
  const tx={sender:videoSender,receiver:{track:{kind:'video'}},mid:'1',direction:'sendrecv'};
  cm.cameraTx=tx;
  const trans=[tx];cm.pc.getTransceivers=()=>trans;
  cm.pc.addTransceiver=(t,opts)=>{assert.equal(opts.direction,'sendonly');const sn=sender(t);added.push(sn);const x={sender:sn,receiver:{track:{kind:'video'}},mid:'2',direction:opts.direction};trans.push(x);return x;};
  assert.equal(await cm.startShare({id:'screen:0',audio:false}),true);
  assert.equal(videoSender.track,cam);assert.equal(cm.shareTx.sender.track,v1);assert.equal(cm.s.sharing,true);
  await cm.toggleCam();assert.equal(cam.enabled,false);assert.equal(cm.shareTx.sender.track,v1);assert.equal(cm.s.sharing,true);
  await cm.toggleCam();assert.equal(cam.enabled,true);
  await cm.stopShare();assert.equal(cm.shareTx.sender.track,null);assert.equal(videoSender.track,cam);assert.equal(cam.stopped,false);assert.equal(cm.mic.stopped,false);
  await cm.startShare({id:'screen:0',audio:false});assert.equal(added.length,1);assert.equal(cm.shareTx.sender.track,v2);await cm.stopShare();
  const remoteCam={kind:'video',id:'cam',readyState:'live',muted:false},remoteScreen={kind:'video',id:'screen',readyState:'live',muted:false};
  cm.remote.addTrack(remoteCam);cm.remote.addTrack(remoteScreen);trans[0].receiver.track=remoteCam;trans.push({mid:'9',receiver:{track:remoteScreen}});cm.remoteScreenMid='9';cm.s.peerSharing=true;
  assert.equal(cm.remoteVideoRole(remoteCam),'camera');assert.equal(cm.remoteVideoRole(remoteScreen),'screen');
  assert.deepEqual(cm.remoteVideoStream('camera').getTracks(),[remoteCam]);assert.deepEqual(cm.remoteVideoStream('screen').getTracks(),[remoteScreen]);
  assert.equal(cm.recordingVideoTrack(cm.remoteVideoStream('screen')),remoteScreen);
  assert.equal(cm.recordingVideoTrack(cm.remoteVideoStream('camera')),remoteCam);
  assert.equal(cm.recordingVideoTrack(null),remoteScreen);
  assert.equal(cm.recordingVideoTrack(new MediaStream([{kind:'video',readyState:'live',muted:false}])),remoteScreen);
  cm.s.peerCamOn=false;assert.equal(cm.recordingVideoTrack(cm.remoteVideoStream('camera')),remoteScreen);
});

test('dual-video system audio never reuses the peer receive audio m-section, even after a remote share; stop/start keeps dedicated sender',async()=>{
  const v1=track('video'),v2=track('video'),a1=track('audio',{restrictOwnAudio:true}),a2=track('audio',{restrictOwnAudio:true});
  const {cm,micSender,videoSender}=setup([stream(v1,a1),stream(v2,a2)]);
  cm.s.dualVideo=true;cm.s.peerSharing=true;
  const micTx={sender:micSender,receiver:{track:{kind:'audio'}},mid:'0',direction:'sendrecv'};
  const camTx={sender:videoSender,receiver:{track:{kind:'video'}},mid:'1',direction:'sendrecv'};
  const peerSys={sender:sender(),receiver:{track:{kind:'audio'}},mid:'2',direction:'recvonly'};
  const trans=[micTx,camTx,peerSys],out=[];
  cm.cameraTx=camTx;cm.pc.getTransceivers=()=>trans;
  cm.pc.addTrack=()=>{throw Error('implicit addTrack would reuse a remote audio transceiver');};
  cm.pc.addTransceiver=(t,opts)=>{
    assert.equal(opts.direction,'sendonly');assert.deepEqual(opts.streams[0].getTracks(),[t]);
    const tx={sender:sender(t),receiver:{track:{kind:t.kind}},mid:String(trans.length),direction:opts.direction};trans.push(tx);out.push(tx);return tx;
  };
  const mic=micSender.track;
  assert.equal(await cm.startShare({id:'screen:0',audio:true}),true);
  assert.equal(cm.s.shareAudio,true);assert.deepEqual(out.map(t=>t.sender.track.kind),['video','audio']);
  const sysSender=cm.sysSender;
  assert.equal(sysSender,out[1].sender);assert.equal(sysSender.track,cm.sysAudio.out);assert.equal(peerSys.sender.track,null);
  assert.equal(micSender.track,mic);
  await cm.stopShare();assert.equal(sysSender.track,null);assert.equal(peerSys.sender.track,null);assert.equal(micSender.track,mic);
  assert.equal(await cm.startShare({id:'screen:0',audio:true}),true);
  assert.equal(cm.sysSender,sysSender);assert.equal(sysSender.track,cm.sysAudio.out);assert.equal(out.length,2);
  await cm.stopShare();
});

test('audio-only dual call shares screen without opening or enabling a camera',async()=>{
  const vt=track('video'),{cm,added}=setup([stream(vt)]);
  cm.s.dualVideo=true;cm.s.camOn=false;cm.cam=null;cm.cameraTx=null;
  let cameraRequests=0;cm.env.mediaDevices.getUserMedia=async()=>{cameraRequests++;throw Error('Камеру нельзя включать автоматически');};
  cm.pc.addTransceiver=(t,p)=>{assert.equal(p.direction,'sendonly');const x=sender(t);added.push(x);return {sender:x,mid:'1'};};
  await cm.startShare({id:'screen:0',audio:false});
  assert.equal(cameraRequests,0);assert.equal(cm.s.camOn,false);assert.equal(cm.cam,null);assert.equal(cm.cameraTx,null);assert.equal(cm.shareTx.sender.track,vt);
  await cm.stopShare();assert.equal(cm.shareTx.sender.track,null);assert.equal(cameraRequests,0);
});


test('Windows audio route uses physical pairs and OS aliases, never guesses from unrelated device names',()=>{
  const built=routeDevices('desk'),headset=[...built,...routePair('usb')];
  const start=chooseAudioRoute(built,{},[],null);
  assert.deepEqual([start.mic,start.spk],['desk-mic','desk-spk']);
  const routed=chooseAudioRoute(headset,{},built,start);
  assert.deepEqual([routed.mic,routed.spk],['usb-mic','usb-spk']);
  assert.deepEqual([chooseAudioRoute(built,{},headset,routed).mic,chooseAudioRoute(built,{},headset,routed).spk],['desk-mic','desk-spk']);
  const webcam={kind:'audioinput',deviceId:'camera-mic',groupId:'webcam',label:'USB Camera'};
  assert.deepEqual(chooseAudioRoute([...built,webcam],{},built,start),start);
  assert.deepEqual([chooseAudioRoute(headset,{mic:'desk-mic',spk:'desk-spk'},built,start).mic,chooseAudioRoute(headset,{mic:'desk-mic',spk:'desk-spk'},built,start).spk],['desk-mic','desk-spk']);
  const osHeadset=routeDevices('usb').concat(routePair('desk'));
  assert.deepEqual([chooseAudioRoute(osHeadset,{},built,start).mic,chooseAudioRoute(osHeadset,{},built,start).spk],['usb-mic','usb-spk']);
  // Output-only headset, Windows changes just default output. Preserve desk mic.
  const out=[...built.filter(x=>!(x.kind==='audiooutput'&&x.deviceId==='default')),{kind:'audiooutput',deviceId:'default',groupId:'phones'},{kind:'audiooutput',deviceId:'phone-spk',groupId:'phones'}];
  const r=chooseAudioRoute(out,{},built,start);assert.equal(r.mic,'desk-mic');assert.equal(r.spk,'phone-spk');
  assert.equal(chooseAudioRoute(out,{},out,r).spk,'phone-spk');
});
const routePair=g=>[{kind:'audioinput',deviceId:g+'-mic',groupId:g,label:g+' microphone'},{kind:'audiooutput',deviceId:g+'-spk',groupId:g,label:g+' speakers'}];
const routeDevices=g=>[...routePair(g),...['default','communications'].flatMap(deviceId=>['audioinput','audiooutput'].map(kind=>({kind,deviceId,groupId:g})))];
const routeWait=ms=>new Promise(r=>setTimeout(r,ms));
async function routeUntil(f,ms=2500){for(let end=Date.now()+ms;Date.now()<end;){if(f())return;await routeWait(10);}throw Error('route timeout');}
function liveRouteFixture(){
  let devices=routeDevices('desk'),requests=[],signals=[],tracks=[],hold=null;
  class Mic extends EventTarget {
    constructor(id){super();this.kind='audio';this.id=id+'-'+tracks.length;this.device=id;this.readyState='live';this.enabled=true;tracks.push(this);}
    getSettings(){return{deviceId:this.device};}
    stop(){this.readyState='ended';}
    unplug(){this.readyState='ended';this.dispatchEvent(new Event('ended'));}
  }
  class Devices extends EventTarget{
    async enumerateDevices(){return devices;}
    async getUserMedia(c){assert.ok(c.audio&&!c.video,'automatic route cannot open camera');const id=c.audio.deviceId?.exact||'desk-mic';requests.push(id);if(hold)await hold;return new MediaStream([new Mic(id)]);}
  }
  class PC {
    constructor(){this.senders=[];this.signalingState='stable';}
    addTrack(t){const s=sender(t);this.senders.push(s);return s;}
    getSenders(){return this.senders;}
    getTransceivers(){return [];}
    async createOffer(){return {type:'offer',sdp:'v=0'};}
    async setLocalDescription(desc){this.localDescription=desc;}
    async getStats(){return new Map();}
    close(){this.closed=true;}
  }
  const md=new Devices(),client={conn:'online',me:'me',on(){},async sendCall(m){signals.push(m);return true;}},prefs={...defaultMediaPrefs(),xenc:'off',ptt:true};
  const cm=new CallManager(client,()=>prefs,{mediaDevices:md,RTCPeerConnection:PC,native:{}});
  return {cm,client,prefs,md,requests,signals,tracks,env:cm.env,
    change(list){devices=list;md.dispatchEvent(new Event('devicechange'));},
    block(){let done;hold=new Promise(r=>done=r);return()=>{hold=null;done();};}};
}
test('actual CallManager startCall/devicechange: headset mic+speaker, reconnect-free, mute and unplug fallback',async()=>{
  const f=liveRouteFixture(),{cm,md,requests,prefs}=f;
  f.change(routeDevices('usb'));await routeWait(220);assert.equal(requests.length,0,'no capture while idle');
  f.change(routeDevices('desk'));
  await cm.startCall('peer',false);
  try{
    await routeUntil(()=>cm.audioRoute.route?.spk==='desk-spk');
    const pc=cm.pc,original=cm.mic,signalCount=f.signals.length;assert.equal(original.enabled,false,'initial PTT is closed');
    cm.setTalking(true);assert.equal(original.enabled,true);cm.setTalking(false);assert.equal(original.enabled,false);
    f.change([...routeDevices('desk'),...routePair('usb')]);md.dispatchEvent(new Event('devicechange'));md.dispatchEvent(new Event('devicechange'));
    await routeUntil(()=>cm.mic?.device==='usb-mic'&&cm.audioSink==='usb-spk');
    assert.equal(requests.filter(x=>x==='usb-mic').length,1);assert.equal(original.readyState,'ended');
    assert.equal(cm.mic.enabled,false);assert.equal(pc.getSenders()[0].track,cm.mic);assert.equal(cm.pc,pc);assert.equal(f.signals.length,signalCount);
    cm.setTalking(true);assert.equal(cm.mic.enabled,true);cm.toggleMic();assert.equal(cm.mic.enabled,false);
    const usb=cm.mic;usb.unplug();f.change(routeDevices('desk'));
    await routeUntil(()=>cm.mic?.device==='desk-mic'&&cm.audioSink==='desk-spk');assert.equal(cm.mic.enabled,false);
    assert.equal(cm.pc,pc);assert.equal(f.signals.length,signalCount);assert.equal(prefs.mic,'');assert.equal(prefs.spk,'');
    prefs.mic='desk-mic';prefs.spk='desk-spk';await cm.switchMic('desk-mic');
    f.change([...routeDevices('desk'),...routePair('usb')]);await routeWait(300);
    assert.equal(cm.mic.device,'desk-mic');assert.equal(cm.audioSink,'desk-spk');
    // Manual device unplugged temporarily restores a working OS pair; retains prefs.
    f.change(routeDevices('usb'));await routeUntil(()=>cm.mic.device==='usb-mic'&&cm.audioSink==='usb-spk');
    assert.equal(prefs.mic,'desk-mic');assert.equal(prefs.spk,'desk-spk');
    f.change([...routeDevices('usb'),...routePair('desk')]);await routeUntil(()=>cm.mic.device==='desk-mic'&&cm.audioSink==='desk-spk');
  }finally{cm.hangUp();}
});
test('a stale device capture after hangup is stopped; repeated events are bounded',async()=>{
  const f=liveRouteFixture();await f.cm.startCall('peer',false);
  await routeUntil(()=>f.cm.audioRoute.route);
  const release=f.block();
  f.change([...routeDevices('desk'),...routePair('usb')]);
  await routeUntil(()=>f.requests.includes('usb-mic'));
  f.cm.hangUp();release();await routeUntil(()=>f.tracks.some(x=>x.device==='usb-mic'&&x.readyState==='ended'));
  assert.equal(f.cm.mic,null);assert.equal(f.cm.pc,null);
});
test('group call hotplug uses the same paired route without unmuting or changing peer connections',async()=>{
  const f=liveRouteFixture(),g=new GroupCall(f.client,()=>f.prefs,f.cm,f.env);
  await g.start(['peer_a','peer_b'],false);
  try{
    await routeUntil(()=>g.audioRoute.route);
    g.setMic(false);const a=sender(g.mic),b=sender(g.mic),pcA={getSenders:()=>[a],close(){}},pcB={getSenders:()=>[b],close(){}};
    g.legs.set('peer_a',{pc:pcA});g.legs.set('peer_b',{pc:pcB});
    f.change([...routeDevices('desk'),...routePair('usb')]);
    await routeUntil(()=>g.mic?.device==='usb-mic'&&g.audioSink==='usb-spk');
    assert.equal(g.mic.enabled,false);assert.equal(a.track,g.mic);assert.equal(b.track,g.mic);assert.equal(g.legs.get('peer_a').pc,pcA);
    g.legs.clear(); // fake legs don't have real transceiver teardown
  }finally{g.leave();}
});
test('sink switch failure falls back to system and stale request cannot overwrite a newer route',async()=>{
  const calls=[],el={async setSinkId(id){calls.push(id);if(id==='missing')throw Error('gone');}};
  assert.equal(await playOnSink(el,'missing'),false);assert.deepEqual(calls,['missing','']);
  const a=playOnSink(el,'old'),b=playOnSink(el,'next');await Promise.all([a,b]);assert.equal(calls.at(-1),'next');assert.ok(!calls.includes('old'));
});


test('temporarily muted remote camera and screen keep distinct presentation streams; own screen excludes audio',()=>{
  const {cm}=setup([]),cam={kind:'video',id:'cam',readyState:'live',muted:false},remote={kind:'video',id:'screen',readyState:'live',muted:false},sys=track('audio'),local=track('video');local.readyState='live';
  cm.s.dualVideo=true;cm.s.peerSharing=true;
  cm.remoteScreenMid='r2';cm.pc.getTransceivers=()=>[{mid:'1',receiver:{track:cam}},{mid:'r2',receiver:{track:remote}}];
  cm.remote.addTrack(cam);cm.remote.addTrack(remote);cm.remote.addTrack(sys);
  const c=cm.remoteVideoStream('camera'),r=cm.remoteVideoStream('screen');assert.deepEqual(c.getTracks(),[cam]);assert.deepEqual(r.getTracks(),[remote]);
  cam.muted=true;remote.muted=true;assert.equal(cm.remoteVideoStream('camera'),c);assert.equal(cm.remoteVideoStream('screen'),r);
  cm.screen=stream(local,sys);const own=cm.localScreenStream();assert.deepEqual(own.getTracks(),[local]);assert.equal(cm.localScreenStream(),own);
  local.readyState='ended';assert.equal(cm.localScreenStream(),null);
  remote.readyState='ended';assert.equal(cm.remoteVideoStream('screen'),null);assert.equal(cm.remoteVideoStream('camera'),c);
});

function scopedFixture(){
 const events={},sent=[],client={conn:'online',me:'z-user',myDeviceId:'aaaaaaaaaaaa',on(k,f){events[k]=f},async sendCall(m){sent.push(m);return true;}};
 const cm=new CallManager(client,()=>({...defaultMediaPrefs(),xenc:'off'}),{mediaDevices:{},native:{}});
 return {cm,sent,events,signal(m){return events['call-signal']({...m,from:'a-peer',fromDevice:'bbbbbbbbbbbb',toDevice:'aaaaaaaaaaaa'});}};
}

test('stale call-end and reject from the same contact cannot terminate a newer scoped call',async()=>{
 const {cm,signal}=scopedFixture();cm.s={peer:'a-peer',phase:'active',startedAt:Date.now()};
 cm.callScope=new CallScope('new-call','bbbbbbbbbbbb',true);
 cm.pc={close(){this.closed=true;}};const pc=cm.pc;
 await signal({type:'call-end',cid:'old-call'});await signal({type:'call-reject',cid:'old-call',reason:'busy'});
 assert.equal(cm.pc,pc);assert.equal(cm.s.phase,'active');
 await signal({type:'call-end',cid:'new-call'});assert.equal(cm.s,null);assert.equal(pc.closed,true);
});

test('polite simultaneous offer rollback answers peer first and reoffers own pending screen; ICE waits for SDP',async()=>{
 const {cm,sent,signal}=scopedFixture();
 const scope=new CallScope('simul','bbbbbbbbbbbb',true);cm.s={peer:'a-peer',phase:'active',dualVideo:true,sharing:true,peerSharing:false};cm.callScope=scope;cm.remoteSet=true;
 const trace=[];let release;
 const hold=new Promise(r=>release=r);
 const pc={signalingState:'have-local-offer',getTransceivers:()=>[{receiver:{track:{kind:'video'}},mid:'cam'}],getSenders:()=>[],
   async setLocalDescription(d){trace.push('local:'+d.type);this.localDescription=d;this.signalingState=d.type==='offer'?'have-local-offer':'stable';},
   async setRemoteDescription(d){trace.push('remote:'+d.type);await hold;this.signalingState='have-remote-offer';},
   async createAnswer(){trace.push('answer');return {type:'answer',sdp:'v=0'};},
   async createOffer(){trace.push('reoffer');return {type:'offer',sdp:'v=0'};},
   async addIceCandidate(){trace.push('ice');},
   close(){}};
 cm.pc=pc;
 const offer='v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=mid:peer-share\r\na=sendonly\r\n';
 const pending=signal({type:'call-sdp',cid:'simul',sdpType:'offer',sdp:offer,dv:1,share:true,screenMid:'peer-share'});
 const ice=signal({type:'ice',cid:'simul',candidate:'fake',sdpMid:'peer-share'});
 await routeUntil(()=>trace.includes('remote:offer'));assert.deepEqual(trace,['local:rollback','remote:offer']);release();
 await Promise.all([pending,ice]);await routeUntil(()=>trace.includes('reoffer'));
 assert.deepEqual(trace.slice(0,5),['local:rollback','remote:offer','answer','local:answer','ice']);
 assert.equal(cm.remoteScreenMid,'peer-share');assert.equal(cm.s.peerSharing,true);assert.equal(cm.pc,pc);
 assert.equal(sent[0].sdpType,'answer');assert.equal(sent[1].sdpType,'offer');cm.hangUp();
});

test('new desktop renegotiation turn is exclusive, remote offer is answered without rollback and release follows answer',async()=>{
 const {cm,sent,signal}=scopedFixture();
 cm.s={peer:'a-peer',phase:'active',dualVideo:true,serialReneg:true};cm.callScope=new CallScope('serial','bbbbbbbbbbbb',true);cm.remoteSet=true;cm.renegPending=true;
 const trace=[];
 const pc={signalingState:'stable',getTransceivers:()=>[],getSenders:()=>[],
  async setLocalDescription(d){trace.push('local:'+d.type);this.localDescription=d;this.signalingState=d.type==='offer'?'have-local-offer':'stable';},
  async setRemoteDescription(d){trace.push('remote:'+d.type);this.signalingState=d.type==='offer'?'have-remote-offer':'stable';},
  async createAnswer(){return {type:'answer',sdp:'v=0'};},async createOffer(){trace.push('offer');return {type:'offer',sdp:'v=0'};},close(){}};
 cm.pc=pc;
 try{
  await signal({type:'call-sdp',cid:'serial',sdpType:'offer',sdp:'v=0'});
  await routeUntil(()=>sent.some(m=>m.rnControl==='request'));
  assert.deepEqual(trace,['remote:offer','local:answer']);
  const id=sent.find(m=>m.rnControl==='request').rnTurn;
  await signal({type:'call-sdp',cid:'serial',rnControl:'grant',rnTurn:'wrong'});assert.equal(trace.includes('offer'),false);
  await signal({type:'call-sdp',cid:'serial',rnControl:'grant',rnTurn:id});
  assert.equal(sent.find(m=>m.sdpType==='offer').rnTurn,id);assert.equal(pc.signalingState,'have-local-offer');
  assert.equal(sent.some(m=>m.rnControl==='release'),false);
  await signal({type:'call-sdp',cid:'serial',sdpType:'answer',sdp:'v=0'});
  assert.equal(sent.find(m=>m.rnControl==='release').rnTurn,id);
  await signal({type:'call-sdp',cid:'serial',rnControl:'ack',rnTurn:id});assert.equal(cm.serialTurn.released,null);
  assert.equal(trace.includes('local:rollback'),false);
 }finally{cm.hangUp();}
});

test('new desktop coordinator grants only a stable turn and waits until release before own offer',async()=>{
 const {cm,sent,signal}=scopedFixture();cm.c.me='0-user';
 cm.s={peer:'a-peer',phase:'active',dualVideo:true,serialReneg:true};cm.callScope=new CallScope('serial','bbbbbbbbbbbb',true);cm.remoteSet=true;cm.renegPending=true;
 const trace=[];
 const pc={signalingState:'have-local-offer',getTransceivers:()=>[],getSenders:()=>[],
  async setLocalDescription(d){trace.push('local:'+d.type);this.localDescription=d;this.signalingState=d.type==='offer'?'have-local-offer':'stable';},
  async setRemoteDescription(d){trace.push('remote:'+d.type);this.signalingState=d.type==='offer'?'have-remote-offer':'stable';},
  async createAnswer(){return {type:'answer',sdp:'v=0'};},async createOffer(){trace.push('offer');return {type:'offer',sdp:'v=0'};},close(){}};
 cm.pc=pc;
 try{
  await signal({type:'call-sdp',cid:'serial',rnControl:'request',rnTurn:'one'});assert.equal(sent.length,0);
  await signal({type:'call-sdp',cid:'serial',sdpType:'answer',sdp:'v=0'});await routeUntil(()=>sent.some(m=>m.rnControl==='grant'));
  assert.equal(sent.find(m=>m.rnControl==='grant').rnTurn,'one');assert.equal(trace.includes('offer'),false);
  await signal({type:'call-sdp',cid:'serial',sdpType:'offer',sdp:'v=0',rnTurn:'wrong'});assert.equal(trace.includes('remote:offer'),false);
  await signal({type:'call-sdp',cid:'serial',sdpType:'offer',sdp:'v=0',rnTurn:'one'});
  assert.equal(sent.some(m=>m.sdpType==='answer'),true);assert.equal(trace.includes('offer'),false);
  await signal({type:'call-sdp',cid:'serial',rnControl:'release',rnTurn:'one'});
  assert.equal(sent.find(m=>m.rnControl==='ack').rnTurn,'one');assert.equal(sent.some(m=>m.sdpType==='offer'),true);assert.equal(trace.includes('local:rollback'),false);
 }finally{cm.hangUp();}
});

test('stale initial media permission cannot attach a microphone to a newer call',async()=>{
 let releaseOld,requested=0;const old=track('audio'),fresh=track('audio');old.id='old';fresh.id='fresh';
 const p=new Promise(resolve=>releaseOld=()=>resolve(new MediaStream([old])));
 class PC {
  constructor(){this.senders=[];this.signalingState='stable';}
  addTrack(t){const s=sender(t);this.senders.push(s);return s;}
  getSenders(){return this.senders;}getTransceivers(){return [];}
  async createOffer(){return {type:'offer',sdp:'v=0'};}async setLocalDescription(d){this.localDescription=d;}
  async getStats(){return new Map();}close(){}
 }
 const md={async getUserMedia(){return ++requested===1?p:new MediaStream([fresh]);},async enumerateDevices(){return [];},addEventListener(){},removeEventListener(){}};
 const cm=new CallManager({conn:'online',on(){},async sendCall(){return true;}},()=>({...defaultMediaPrefs(),xenc:'off'}),{mediaDevices:md,RTCPeerConnection:PC,native:{}});
 const a=cm.startCall('a',false);await routeUntil(()=>requested===1);cm.hangUp();const b=cm.startCall('b',false);await b;releaseOld();await a;
 assert.equal(cm.s.peer,'b');assert.equal(cm.mic,fresh);assert.equal(old.stopped,true);assert.equal(fresh.stopped,false);cm.hangUp();
});


test('stale display retry grant cannot initiate another capture in a later call',async()=>{
 const {cm,calls}=setup([new Error('audio unsupported'),stream(track('video'))]);
 let grantCount=0,resolveRetry,entered;
 const ready=new Promise(r=>{entered=r;});
 cm.env.native.chooseScreen=async()=>{if(++grantCount===1)return {audioAllowed:true};entered();return new Promise(r=>{resolveRetry=r;});};
 const pending=cm.startShare({id:'window:old',audio:true});await ready;
 const nextPc={fixture:'new'};const nextTicket={};cm.pc=nextPc;cm.s={phase:'active',peer:'new',sharing:false};cm.sharePreparing=nextTicket;
 resolveRetry({audioAllowed:false});assert.equal(await pending,false);
 assert.equal(calls.length,1);assert.equal(cm.pc,nextPc);assert.equal(cm.sharePreparing,nextTicket);
});

test('stale failed-source rollback cannot touch a newer call or clear its capture ticket',async()=>{
 const video=track('video'),{cm,videoSender}=setup([stream(video)]);
 let resume,entered;const waiting=new Promise(r=>{entered=r;});
 videoSender.replaceTrack=async()=>{throw Error('fixture replace failed');};
 cm.sysSender={replaceTrack:async()=>{entered();await new Promise(r=>{resume=r;});}};
 const pending=cm.startShare({id:'window:old',audio:false}).then(()=>false,e=>e.message);
 await waiting;assert.equal(video.stopped,true,'failed capture stops before awaited cleanup');
 let mutations=0;const nextPc={getSenders:()=>[{track:{kind:'video'},replaceTrack(){mutations++;}}]},nextTicket={};
 cm.pc=nextPc;cm.s={phase:'active',peer:'next',sharing:false};cm.sharePreparing=nextTicket;
 cm.c.sendCall=()=>{mutations++;return Promise.resolve(true);};
 resume();assert.equal(await pending,'fixture replace failed');assert.equal(cm.sharePreparing,nextTicket);assert.equal(cm.pc,nextPc);assert.equal(mutations,0);
});

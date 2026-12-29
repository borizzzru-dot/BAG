import { test } from 'node:test';
import assert from 'node:assert/strict';
import { CallManager, defaultMediaPrefs, validScreenMid } from '../src/core/call.js';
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

test('audio-only dual call shares screen without opening or enabling a camera',async()=>{
  const vt=track('video'),{cm,added}=setup([stream(vt)]);
  cm.s.dualVideo=true;cm.s.camOn=false;cm.cam=null;cm.cameraTx=null;
  let cameraRequests=0;cm.env.mediaDevices.getUserMedia=async()=>{cameraRequests++;throw Error('Камеру нельзя включать автоматически');};
  cm.pc.addTransceiver=(t,p)=>{assert.equal(p.direction,'sendonly');const x=sender(t);added.push(x);return {sender:x,mid:'1'};};
  await cm.startShare({id:'screen:0',audio:false});
  assert.equal(cameraRequests,0);assert.equal(cm.s.camOn,false);assert.equal(cm.cam,null);assert.equal(cm.cameraTx,null);assert.equal(cm.shareTx.sender.track,vt);
  await cm.stopShare();assert.equal(cm.shareTx.sender.track,null);assert.equal(cameraRequests,0);
});

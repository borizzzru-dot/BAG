// Звонки BAG на WebRTC Chromium. Совместимо с Android (CallManager.kt): те же сигналы, SDP Unified Plan, trickle ICE.
import { LiveAudioRoute } from './audio-route.js';
import { Emitter } from './client.js';
import { callIceServers, browserNetworkBudget, videoBudget, availableOutgoing, tuneRtpSender, CallScope, scopedCallId, scopedDevice, shareConfiguration } from './call-policy.js';
import * as X from './xenc.js';
import { toB64, fromB64 } from './crypto.js';
import { SHARE_AUDIO_CONSTRAINTS, ownAudioExcluded, describeShareAudio, createShareAudio, shareVolume } from './shareaudio.js';

const CAM_RES = { 360: [640, 360], 720: [1280, 720], 1080: [1920, 1080] };
const RING_MS = 45000, CONNECT_MS = 30000;
// потолки битрейта показа экрана — как в Android


/** A screen MID is accepted only when the sealed SDP contains that video section. */
export function validScreenMid(sdp,mid){
  if(typeof sdp!=='string'||typeof mid!=='string'||!/^[a-zA-Z0-9_\-]{1,32}$/.test(mid))return false;
  return sdp.split(/\r?\nm=/).some((part,i)=>{const section=i?'m='+part:part,lines=section.split(/\r?\n/);return section.startsWith('m=video ')&&lines[0].split(/ +/)[1]!=='0'&&lines.includes('a=mid:'+mid)&&!lines.includes('a=recvonly')&&!lines.includes('a=inactive');});
}
// VP8 + encrypted insertable streams can get stuck requesting keyframes during
// automatic resolution switches when multiple video senders share one session.
// Keep the selected camera resolution stable in an encrypted session; congestion
// control still adjusts bitrate and framerate. Unencrypted peers retain the
// user's selected degradation strategy. No encrypted frame format changes.
export function videoDegradationPreference(share, encrypted, preference){
  return share||encrypted?'maintain-resolution':
    ['balanced','maintain-resolution','maintain-framerate'].includes(preference)?preference:'balanced';
}

export const defaultMediaPrefs = () => ({ mic: '', cam: '', spk: '', aec: true, ns: true, agc: true, shareProfile:'custom', shareRes: '1080', shareFps: 30, shareAudio: true, rnnoise: false, camRes: '720', camFps: 30, mirror: true, ptt: false, vol: 100, camBps: 4000000, adaptiveVideo: true, degr: 'balanced', camWide: true, volSys: 100, vfx: {}, vidv: 2, shareAudioBps: 192000, shareSendVolume: 100, ringVol: 100, autoAnswer: false, front: true, autoRec: false, callChat: 'side', xenc: 'auto', view: { remote: 'show', local: 'show' }, pipSize: 'M', pipCorner: 'br', fit: 'contain', strangers: true, recSelf: true, ringName: '' });

export class CallManager extends Emitter {
  /** @param client BagClient  @param getPrefs () => defaultMediaPrefs()-подобный объект  @param env окружение (для тестов): {mediaDevices, RTCPeerConnection, AudioContext, native} */
  constructor(client, getPrefs, env = null) {
    super();
    env ||= { mediaDevices: navigator.mediaDevices, RTCPeerConnection: globalThis.RTCPeerConnection, AudioContext: globalThis.AudioContext, native: globalThis.native };
    this.c = client; this.getPrefs = getPrefs; this.env = env;
    this.s = null; // текущая сессия
    this.pc = null; this.mic = null; this.cam = null; this.screen = null; this.sysAudio = null; this.mix = null;
    this.pendingOffer = null; this.pendingIce = []; this.remoteSet = false;
    this.completedCalls=new Map(); this.timers = {}; this.sysSender = null; this.restartAttempts = 0; this.remote = new MediaStream(); this.remoteAudioRoles = new Map(); this.cameraTx = null; this.shareTx = null; this.remoteScreenMid = null; this.roleStreams = {}; this.ringtone = null;this.pcQueue=new WeakMap();this.cameraChange=null;this.shareStopping=null;
    this.audioRoute=new LiveAudioRoute({mediaDevices:env.mediaDevices,getPrefs,getTrack:()=>this.mic,
      replaceMic:(id,valid)=>this.#replaceMic(id,valid),onRoute:r=>this.emit('audio-route',r),
      onError:()=>this.emit('notice','Не удалось переключить микрофон; проверьте аудиоустройство')});
    client.on('call-signal', (m) => this.#onSignal(m).catch((e) => console.error('call signal', e)));
    client.on('call-undelivered', (m) => {
      const s = this.s; if (s && !s.incoming && s.phase === 'ringing' && m.to === s.peer && (!m.cid || m.cid===this.callScope?.cid)) this.#finish('Абонент не в сети', 'missed');
    });
    client.on('conn', (c) => { if (c === 'online') this.#flushIce(); });
  }

  #log(t) { this.emit('log', t); }
  #set(patch) { if (!this.s) return; this.s = { ...this.s, ...patch }; this.emit('session', this.s); }
  #iceServers() { return callIceServers(this.c.turn); }
  #sendSignal(o) {
    const initial=o.type==='call-offer'||o.type==='call-answer'&&this.s?.dualVideo;
    const negotiated=o.type==='call-sdp'&&this.s?.dualVideo;
    const mid=this.shareTx?.mid;
    const roles=initial||negotiated?{dv:1,...(initial?{rn:1}:{}),cameraOn:!!(this.cam&&this.cam.enabled),...(negotiated&&typeof mid==='string'?{screenMid:mid}:{})}:{};
    return this.c.sendCall({...o,...roles,...(this.callScope?.fields(o.to===this.c.me)||{})});
  }
  #rememberRemoteScreenMid(m){
    if(!this.s?.dualVideo||m.dv!==1||m.screenMid===this.cameraTx?.mid||!validScreenMid(m.sdp,m.screenMid))return;
    this.remoteScreenMid=m.screenMid;
  }
  remoteVideoRole(track){
    if(!this.s?.dualVideo)return this.s?.peerSharing?'screen':'camera';
    const xcvr=this.pc?.getTransceivers?.().find(t=>t.receiver?.track===track);
    return typeof this.remoteScreenMid==='string'&&xcvr?.mid===this.remoteScreenMid?'screen':'camera';
  }
  remoteVideoStream(role){
    const all=this.remote.getVideoTracks();
    // A temporary network mute is NOT the end of a stream. Keep its identity
    // (and detached/pinned view) until the peer explicitly stops or the track ends.
    const track=all.find(t=>t.readyState==='live'&&this.remoteVideoRole(t)===role);
    if(!track)return null;
    if(this.roleStreams[role]?.track!==track)this.roleStreams[role]={track,stream:new MediaStream([track])};
    return this.roleStreams[role].stream;
  }
  localScreenStream(){
    const t=this.screen?.getVideoTracks().find(t=>t.readyState==='live');
    if(!t)return null;
    if(this.roleStreams.localScreen?.track!==t)this.roleStreams.localScreen={track:t,stream:new MediaStream([t])};
    return this.roleStreams.localScreen.stream;
  }
  // Serialized SDP operations prevent an async offer from racing a remote offer,
  // answer or ICE from the same signaling socket. Old PCs have independent queues.
  #queuePc(pc,job){
    if(!pc)return Promise.resolve();
    const tail=this.pcQueue.get(pc)||Promise.resolve();
    const run=tail.catch(()=>{}).then(()=>this.pc===pc&&this.s?job():undefined);
    this.pcQueue.set(pc,run.catch(()=>{}));return run;
  }
  recordingVideoTrack(primaryStream){
    const tracks=this.remote.getVideoTracks(),live=t=>t?.readyState==='live';
    if(this.s?.dualVideo&&this.s.peerSharing){
      const primary=primaryStream?.getVideoTracks?.().find(t=>tracks.includes(t)&&live(t)&&!t.muted);
      if(primary&&(this.remoteVideoRole(primary)==='screen'||this.s.peerCamOn!==false))return primary;
      return this.remoteVideoStream('screen')?.getVideoTracks()[0]||null;
    }
    return tracks.find(live)||null;
  }
  #rememberCameraSender(sender){const t=this.pc?.getTransceivers?.().find(x=>x.sender===sender);if(t)this.cameraTx=t;return sender;}
  #cameraStatus(){if(this.s?.dualVideo)this.#sendSignal({type:'call-sdp',to:this.s.peer});}
  async #restoreVideoAfterShare(){
    if(this.s?.dualVideo){await this.shareTx?.sender?.replaceTrack(null);return;}
    await this.#videoSender()?.replaceTrack(this.cam||null);
  }
  #match(m,bind=false) { return this.callScope?.match(m,this.c.myDeviceId,bind) ?? false; }
  #rejectOffer(m,reason) {
    this.c.sendCall({type:'call-reject',to:m.from,reason,
      ...(scopedCallId(m.cid)?{cid:m.cid}:{}),...(scopedDevice(m.fromDevice)?{toDevice:m.fromDevice}:{})});
  }
  #rememberCompleted() {
    const cid=this.callScope?.cid;if(!cid)return;
    const now=Date.now();this.completedCalls.set(cid,now);
    for(const [id,t] of this.completedCalls)if(now-t>180000)this.completedCalls.delete(id);
    while(this.completedCalls.size>256)this.completedCalls.delete(this.completedCalls.keys().next().value);
  }
  #drainPendingIce(pc) {
    const pending=this.pendingIce.splice(0);
    return (async()=>{ for(const m of pending) if(this.pc===pc && this.#match(m)) try {
      await pc.addIceCandidate({sdpMid:m.sdpMid,sdpMLineIndex:m.sdpMLineIndex,candidate:m.candidate});
    } catch {} })();
  }
  get busy() { return !!this.s || !!this.groupBusy?.(); }
  ringOn() { this.#ring(); }
  ringOff() { this.#ringStop(); }

  // ---------- медиа ----------
  #audioConstraints(deviceId=this.getPrefs().mic) {
    const p = this.getPrefs();
    return { deviceId: deviceId ? { exact: deviceId } : undefined, echoCancellation: p.aec, noiseSuppression: p.ns, autoGainControl: p.agc, channelCount: 1, sampleRate: 48000 };
  }
  async #getMic() {
    try { return (await this.env.mediaDevices.getUserMedia({ audio: this.#audioConstraints() })).getAudioTracks()[0]; }
    catch (e) {
      if (['OverconstrainedError','NotFoundError'].includes(e?.name)) { // выбранное устройство пропало — берём по умолчанию
        try { return (await this.env.mediaDevices.getUserMedia({ audio: this.#audioConstraints('') })).getAudioTracks()[0]; } catch {}
      }
      console.error('getUserMedia(audio)', e); throw new Error('Микрофон недоступен (' + (e?.name || 'ошибка') + '). Проверьте разрешения Windows: Параметры → Конфиденциальность → Микрофон');
    }
  }
  async #getCam() {
    const p = this.getPrefs(), md = this.env.mediaDevices;
    const [w, hh] = CAM_RES[p.camRes] || CAM_RES[720], fps = Number(p.camFps) || 30;
    // resizeMode:'none' — Chromium не обрезает и не масштабирует кадр программно (иначе картинка «увеличена» и мутная)
    const mk = (extra) => ({ deviceId: p.cam ? { exact: p.cam } : undefined, width: { ideal: w }, height: { ideal: hh }, frameRate: { ideal: fps, max: fps }, resizeMode: { ideal: 'none' }, ...extra });
    let track = null;
    for (const c of [mk({}), { ...mk({}), resizeMode: undefined }, { deviceId: p.cam ? { exact: p.cam } : undefined }, true]) {
      try { track = (await md.getUserMedia({ video: c })).getVideoTracks()[0]; if (track) break; }
      catch (e) { if (!['OverconstrainedError','TypeError','NotFoundError'].includes(e?.name)) return null; }
    }
    if (!track) return null;
    try { track.contentHint = 'motion'; } catch {}
    // камеры с цифровым масштабом (UVC zoom) могут помнить приближение — возвращаем на минимум, то есть на весь угол обзора
    if (p.camWide !== false) {
      try { const z = track.getCapabilities?.().zoom; if (z) await track.applyConstraints({ advanced: [{ zoom: z.min }] }); } catch {}
    }
    return track;
  }

  #createPc() {
    const pc = new this.env.RTCPeerConnection({ iceServers: this.#iceServers(), bundlePolicy: 'max-bundle', iceTransportPolicy:'all', iceCandidatePoolSize: 2, ...(this.xst ? { encodedInsertableStreams: true } : {}) });
    this.pc = pc; this.remoteSet = false; this.sigReady = false; this.negotiationOn = false; this.restartAttempts = 0;
    this.remote = new MediaStream(); this.remoteAudioRoles.clear();this.cameraTx=null;this.shareTx=null;this.remoteScreenMid=null;this.roleStreams={};this.emit('remote', this.remote);
    pc.onicecandidate = (e) => {
      if (!e.candidate || !this.s || this.pc!==pc) return;
      const o = { type: 'ice', to: this.s.peer, sdpMid: e.candidate.sdpMid, sdpMLineIndex: e.candidate.sdpMLineIndex, candidate: e.candidate.candidate };
      if (!this.sigReady) { if((this.iceQueue ||= []).length<256) this.iceQueue.push(o); return; } // кандидаты уходят только после предложения/ответа: иначе Android их отбросит
      this.#sendSignal(o).then((ok) => { if (!ok && this.pc===pc && (this.iceQueue ||= []).length<256) this.iceQueue.push(o); });
    };
    pc.ontrack = (e) => {
      if(this.pc!==pc)return;
      this.#xHook();
      const st = this.remote;
      if (!st.getTracks().includes(e.track)) st.addTrack(e.track);
      if (e.track.kind === 'audio') {
        const audio = pc.getTransceivers().filter(t => t.receiver.track?.kind === 'audio');
        this.remoteAudioRoles.set(e.track.id, audio.indexOf(e.transceiver) > 0 ? 'sys' : 'voice');
        e.track.onunmute = () => {if(this.pc===pc)this.emit('remote',st);};
        e.track.onmute = () => {if(this.pc===pc)this.emit('remote',st);};
      }
      e.track.onended = () => { try { st.removeTrack(e.track); } catch {} if(this.pc===pc){this.remoteAudioRoles.delete(e.track.id);this.emit('remote', st);} };
      if (e.track.kind === 'video') {
        if (this.s && !this.s.video) this.#set({ video: true });
        e.track.onunmute = () => {if(this.pc===pc)this.emit('remote',st);};
        e.track.onmute = () => {if(this.pc===pc)this.emit('remote',st);};
      }
      this.emit('remote', st);
    };
    pc.oniceconnectionstatechange = () => { if(this.pc===pc) this.#onIce(pc.iceConnectionState); };
    pc.onnegotiationneeded = () => { if (this.pc===pc&&this.negotiationOn) { this.renegPending = true; this.#renegotiate().catch((e) => console.error('reneg', e)); } };
    pc.onsignalingstatechange = () => { if (this.pc === pc && this.renegPending && pc.signalingState === 'stable') this.#renegotiate().catch(e => console.error('reneg', e)); };
    return pc;
  }
  // ---------- шифрование кадров ----------
  #xHook() {
    const pc = this.pc, st = this.xst; if (!pc || !st) return;
    try {
      for (const t of pc.getTransceivers()) {
        const sk = t.sender.track?.kind || t.receiver.track?.kind; if (!sk) continue;
        X.hook(t.sender, sk, st, true); X.hook(t.receiver, sk, st, false);
      }
    } catch (e) { this.#log('xenc hook: ' + (e.message || e)); }
  }
  async #xPrepare(keyBytes) {   // создаёт состояние шифрования для звонка
    const scope=this.callScope,st = X.newState(); st.key = await X.importKey(keyBytes); st.required = (this.getPrefs().xenc === 'required'); if(this.callScope===scope&&this.s)this.xst = st; return st;
  }
  #xOn() { if (!this.xst) return; this.xst.on = true; this.#set({ enc: true }); this.#log('Шифрование кадров включено'); this.#xHook(); }
  xStats() { return this.xst ? { ...this.xst.stats, on: this.xst.on } : null; }
  #flushIce() { if (!this.sigReady) return; const q = this.iceQueue || []; this.iceQueue = []; q.forEach((o) => this.#sendSignal(o)); }

  #onIce(st) {
    if (!this.s) return;
    this.#log('ICE: ' + st);
    this.#set({ ice: st });
    if (st === 'connected' || st === 'completed') {
      clearTimeout(this.timers.disc); clearTimeout(this.timers.conn); this.restartAttempts = 0;
      if (!this.s.startedAt) { this.#set({ phase: 'active', startedAt: Date.now() }); this.negotiationOn = true; }
      const pc=this.pc;setTimeout(()=>{if(this.pc===pc&&this.s)this.#probeRoute();},2500);
      if(!this.timers.adapt) { this.timers.adapt=setInterval(()=>this.#tune(),4000); this.timers.adapt?.unref?.(); }
    } else if (st === 'disconnected') {
      clearTimeout(this.timers.disc);
      this.timers.disc = setTimeout(() => { this.#restartIce(); this.timers.disc = setTimeout(() => this.hangUp('Соединение потеряно', 'failed'), 17000); }, 3000);
    } else if (st === 'failed') {
      if (this.s.startedAt) { this.#restartIce(); clearTimeout(this.timers.disc); this.timers.disc = setTimeout(() => this.hangUp('Соединение потеряно', 'failed'), 20000); }
      else this.#finish('Не удалось установить соединение: сеть блокирует прямой канал. Проверьте TURN-сервер', 'failed');
    }
  }
  #restartIce() {
    const pc=this.pc;return this.#queuePc(pc,()=>this.#restartIceNow(pc));
  }
  async #restartIceNow(pc) {
    const s = this.s;
    if (!s || !pc || this.restartAttempts>=4) return;
    if(s.serialReneg){this.restartAttempts++;this.serialIceRestart=true;this.renegPending=true;return this.#renegotiateNow(pc);}
    if(pc.signalingState!=='stable'||this.making)return;
    this.restartAttempts++; this.making=true;
    try {
      const offer = await pc.createOffer({ iceRestart: true });
      if(this.pc!==pc || pc.signalingState!=='stable') return;
      await pc.setLocalDescription(offer);
      if(this.pc!==pc||this.s?.peer!==s.peer)return;
      await this.#sendSignal({ type: 'call-sdp', to: s.peer, sdpType: 'offer', sdp: offer.sdp });
    } catch (e) { console.error('restartIce', e); } finally { if(this.pc===pc) this.making=false; }
  }
  async #probeRoute() {
    const pc = this.pc; if (!pc || !this.s) return;
    try {
      const stats = await pc.getStats(); let route = '';
      stats.forEach((r) => { if (r.type === 'candidate-pair' && r.nominated && r.state === 'succeeded') {
        const l = stats.get(r.localCandidateId), rm = stats.get(r.remoteCandidateId);
        route = (l?.candidateType === 'relay' || rm?.candidateType === 'relay') ? 'relay' : 'direct';
      } });
      if (route && this.pc===pc) this.#set({ route });
    } catch {}
  }
  // New desktop peers negotiate one exclusive offer turn. Chromium's encoded
  // receiver can stall after glare rollback even while RTP packets arrive.
  // Older Android/Windows peers keep the existing perfect-negotiation path.
  #serialState(){
    return this.serialTurn||={request:null,owned:null,remoteRequest:null,grant:null,released:null,lastRelease:null};
  }
  #serialSend(control,id){
    return this.#sendSignal({type:'call-sdp',to:this.s.peer,rnControl:control,rnTurn:id});
  }
  #serialWake(pc){
    if(this.pc!==pc||!this.s?.serialReneg||this.timers.serial)return;
    this.timers.serial=setTimeout(()=>{delete this.timers.serial;if(this.pc===pc)this.#renegotiate().catch(e=>this.#log(String(e)));},800);
  }
  async #serialCanOffer(pc){
    const t=this.#serialState();
    if(this.c.me<this.s.peer){
      if(t.grant)return false;
      if(t.remoteRequest){
        const id=t.remoteRequest;t.remoteRequest=null;t.grant=id;
        const ok=await this.#serialSend('grant',id);
        if(this.pc===pc&&!ok){t.grant=null;t.remoteRequest=id;this.#serialWake(pc);}
        return false;
      }
      return true;
    }
    if(t.released){await this.#serialSend('release',t.released);this.#serialWake(pc);return false;}
    if(t.owned){
      if(this.renegPending)return true;
      await this.#serialRelease(pc);return false;
    }
    if(!this.renegPending)return false;
    t.request||=crypto.randomUUID();
    await this.#serialSend('request',t.request);this.#serialWake(pc);return false;
  }
  async #serialRelease(pc){
    const t=this.#serialState(),id=t.owned;if(!id)return;
    t.owned=null;t.released=id;t.request=null;
    await this.#serialSend('release',id);this.#serialWake(pc);
  }
  async #serialControl(pc,m){
    const id=scopedCallId(m.rnTurn);if(!id)return;
    const t=this.#serialState(),coord=this.c.me<this.s.peer;
    if(coord&&m.rnControl==='request'){
      if(t.grant===id){await this.#serialSend('grant',id);return;}
      if(t.lastRelease===id){await this.#serialSend('ack',id);return;}
      if(!t.grant)t.remoteRequest=id;
    }else if(!coord&&m.rnControl==='grant'){
      if(t.request!==id||t.released)return;
      t.owned=id;
    }else if(coord&&m.rnControl==='release'){
      if(t.grant!==id&&t.lastRelease!==id)return;
      if(t.grant===id){t.grant=null;t.lastRelease=id;}
      await this.#serialSend('ack',id);
    }else if(!coord&&m.rnControl==='ack'){
      if(t.released!==id)return;t.released=null;
    }else return;
    if(this.pc===pc)await this.#renegotiateNow(pc);
  }
  #renegotiate() {
    const pc=this.pc;return this.#queuePc(pc,()=>this.#renegotiateNow(pc));
  }
  async #renegotiateNow(pc) {
    const s = this.s;
    if (!s || !pc || this.making || pc.signalingState !== 'stable' || !this.remoteSet) return;
    if(s.serialReneg&&!(await this.#serialCanOffer(pc)))return;
    if(!this.renegPending||this.pc!==pc)return;
    this.renegPending = false;
    this.#xHook();
    this.making = true;
    try {
      const restart=!!this.serialIceRestart;this.serialIceRestart=false;
      const offer = await pc.createOffer(restart?{iceRestart:true}:undefined); if (this.pc!==pc || pc.signalingState !== 'stable') return;
      await pc.setLocalDescription(offer);
      if(this.pc!==pc||this.s?.peer!==s.peer)return;
      await this.#sendSignal({ type: 'call-sdp', to: s.peer, sdpType: 'offer', sdp: pc.localDescription.sdp,...(s.serialReneg&&this.serialTurn?.owned?{rnTurn:this.serialTurn.owned}:{}) });
    } catch(e){if(this.pc===pc&&s.serialReneg&&pc.signalingState==='stable'){this.renegPending=true;this.#serialWake(pc);}throw e;} finally { if(this.pc===pc) { this.making = false; if (this.renegPending && pc.signalingState === 'stable'&&!this.timers.serial) queueMicrotask(() => this.#renegotiate().catch(e => console.error('reneg', e))); } }
  }

  // ---------- публичное API ----------
  async startCall(peer, video) {
    if (this.s || this.groupBusy?.()) return;
    if (this.c.conn !== 'online') { this.emit('ended', 'Нет соединения с сервером'); return; }
    this.#reset(); this.callScope=new CallScope(crypto.randomUUID()); this.s = { peer, video, incoming: false, phase: 'ringing', micOn: true, camOn: video, sharing: false, peerSharing: false, startedAt: null, route: '', ice: '' };
    this.emit('session', this.s); this.#ringback(true);
    const scope=this.callScope,current=()=>this.callScope===scope&&!!this.s;
    try {
      if ((this.getPrefs().xenc || 'auto') !== 'off') { this.xkRaw = X.newKeyBytes(); await this.#xPrepare(this.xkRaw); }
      if(!current())return;
      const mic=await this.#getMic();if(!current()){mic?.stop();return;}this.mic=mic;this.#applyMic();
      if(video){const cam=await this.#getCam();if(!current()){cam?.stop();return;}this.cam=cam;if(!cam){this.#set({video:false,camOn:false});this.emit('notice','Камера недоступна — звонок без видео');}}
      if(!current())return;
      const pc = this.#createPc();
      pc.addTrack(this.mic, this.localStream());
      if (this.cam) { this.#rememberCameraSender(pc.addTrack(this.cam, this.localStream())); this.localStream().addTrack(this.cam); }
      else if (video) this.cameraTx=pc.addTransceiver('video', { direction: 'recvonly' });
      this.#xHook();
      await this.#tune();if(!current()||this.pc!==pc)return;
      const offer = await pc.createOffer(); if(!current()||this.pc!==pc)return;await pc.setLocalDescription(offer);if(!current()||this.pc!==pc)return;
      this.emit('local', this.localStream());
      const ok = await this.#sendSignal({ type: 'call-offer', to: peer, sdp: offer.sdp, video: !!this.s?.video, ...(this.xkRaw ? { xk: toB64(this.xkRaw) } : {}) });
      if(!current()||this.pc!==pc)return;if (!ok) return this.#finish('Нет соединения с сервером', 'failed');
      this.sigReady = true; this.#flushIce(); void this.audioRoute.start();
      this.timers.ring = setTimeout(() => { if (this.s?.phase === 'ringing') this.hangUp('Нет ответа', 'missed'); }, RING_MS);
    } catch (e) { if(current())this.#finish(e.message || 'Не удалось начать звонок', 'failed'); }
  }

  async accept(withCam = true) {
    const s = this.s, offer = this.pendingOffer;
    if (!s || !s.incoming || s.phase !== 'ringing' || !offer) return;
    const scope=this.callScope,current=()=>this.callScope===scope&&!!this.s;
    this.#ringStop(); clearTimeout(this.timers.ring);
    this.#notifyOthers(s.peer);
    this.#set({ phase: 'connecting', camOn: s.video && withCam });
    this.timers.conn = setTimeout(() => { if (this.s && !this.s.startedAt) this.#finish('Не удалось установить соединение. Проверьте интернет у обоих', 'failed'); }, CONNECT_MS);
    try {
      if (this.peerXk && (this.getPrefs().xenc || 'auto') !== 'off') await this.#xPrepare(this.peerXk);
      if(!current())return;
      const mic=await this.#getMic();if(!current()){mic?.stop();return;}this.mic=mic;this.#applyMic();
      if(s.video&&withCam){const cam=await this.#getCam();if(!current()){cam?.stop();return;}this.cam=cam;if(!cam){this.#set({camOn:false});this.emit('notice','Камера недоступна — вы видите собеседника, он вас нет');}}
      if(!current())return;
      const pc = this.#createPc();
      await pc.setRemoteDescription({ type: 'offer', sdp: offer });if(!current()||this.pc!==pc)return;
      this.remoteSet = true; this.pendingOffer = null;
      // привязываем свои дорожки к трансиверам, созданным предложением (чтобы не плодить лишние m-секции)
      for (const t of pc.getTransceivers()) {
        const kind = t.receiver.track?.kind;
        if (kind === 'audio' && this.mic) { await t.sender.replaceTrack(this.mic); t.direction = 'sendrecv'; t.sender.setStreams(this.localStream()); }
        else if (kind === 'video') { this.cameraTx=t;if (this.cam) { await t.sender.replaceTrack(this.cam); t.direction = 'sendrecv'; t.sender.setStreams(this.localStream()); } else t.direction = 'recvonly'; }
      }
      if (this.cam && !this.localStream().getVideoTracks().includes(this.cam)) this.localStream().addTrack(this.cam);
      await this.#drainPendingIce(pc);
      this.#xHook();
      await this.#tune();if(!current()||this.pc!==pc)return;
      const ans = await pc.createAnswer();if(!current()||this.pc!==pc)return;await pc.setLocalDescription(ans);if(!current()||this.pc!==pc)return;
      this.emit('local', this.localStream());
      await this.#sendSignal({ type: 'call-answer', to: s.peer, sdp: ans.sdp, ...(this.xst ? { xa: 1 } : {}) });
      if(!current()||this.pc!==pc)return;if (this.xst) this.#xOn();
      this.sigReady = true; this.#flushIce(); void this.audioRoute.start();
    } catch (e) { if(current())this.#finish(e.message || 'Ошибка соединения', 'failed'); }
  }

  decline() {
    const s = this.s; if (!s) return;
    this.#sendSignal({ type: 'call-reject', to: s.peer });
    if (s.incoming && s.phase === 'ringing') this.#notifyOthers(s.peer);
    this.#finish(null, 'declined');
  }
  hangUp(note = null, result = 'done') {
    const s = this.s; if (!s) return;
    if (s.incoming && s.phase === 'ringing') return this.decline();
    this.#sendSignal({ type: 'call-end', to: s.peer });
    this.#finish(note, s.startedAt ? 'done' : result);
  }

  localStream() { return (this.ls ||= new MediaStream()); }

  toggleMic() {
    const s = this.s; if (!s) return;
    this.#set({ micOn: !s.micOn }); this.#applyMic();
  }
  /** «Нажми и говори»: микрофон звучит, только пока удерживается клавиша (если включено в настройках). */
  setTalking(on) { this.talking = !!on; this.#applyMic(); }
  #applyMic() {
    const s = this.s; if (!s) return;
    const on = s.micOn && (!this.getPrefs().ptt || !!this.talking);
    if (this.mix) this.mix.micGain.gain.value = on ? 1 : 0;
    else if (this.mic) this.mic.enabled = on;
  }
  /** Короткий код безопасности: хэш отпечатков обеих сторон из SDP (у собеседника должен совпасть). */
  async safetyCode() {
    const pc = this.pc; if (!pc?.localDescription || !pc?.remoteDescription) return null;
    const fp = (d) => (d.sdp.match(/a=fingerprint:\S+ (\S+)/) || [])[1];
    const a = fp(pc.localDescription), b = fp(pc.remoteDescription); if (!a || !b) return null;
    const h = new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode([a, b].sort().join('|'))));
    return [...h.slice(0, 4)].map((x) => x.toString(16).padStart(2, '0')).join('').toUpperCase().replace(/(.{4})/, '$1 ');
  }
  /** Качество связи: задержка, скорость, потери, разрешение и кадры принимаемого видео. */
  async stats() {
    const pc = this.pc; if (!pc) return null;
    const rep = await pc.getStats();if(this.pc!==pc)return null;const now=performance.now(),prev = this._st || { t: now, in: 0, out: 0 };
    let rtt = null, bin = 0, bout = 0, lost = 0, recv = 0, res = '', fps = 0, jitter = null;
    rep.forEach((r) => {
      if (r.type === 'candidate-pair' && r.nominated && r.state === 'succeeded' && r.currentRoundTripTime != null) rtt = Math.round(r.currentRoundTripTime * 1000);
      if (r.type === 'inbound-rtp') { bin += r.bytesReceived || 0; lost += r.packetsLost || 0; recv += r.packetsReceived || 0; if (r.kind === 'video' && r.frameWidth) { res = r.frameWidth + '×' + r.frameHeight; fps = Math.round(r.framesPerSecond || 0); } if (r.kind === 'audio' && r.jitter != null) jitter = Math.round(r.jitter * 1000); }
      if (r.type === 'outbound-rtp') bout += r.bytesSent || 0;
    });
    const dt = Math.max(0.2, (now - prev.t) / 1000);
    const out = { rtt, inKbps: Math.max(0, Math.round((bin - prev.in) * 8 / dt / 1000)), outKbps: Math.max(0, Math.round((bout - prev.out) * 8 / dt / 1000)), loss: recv + lost ? Math.round(lost * 1000 / (recv + lost)) / 10 : 0, res, fps, jitter };
    this._st = { t: now, in: bin, out: bout };
    return out;
  }
  async toggleCam() {
    const s=this.s,pc=this.pc,scope=this.callScope;if(!s||!pc||this.cameraChange)return;
    if(this.cam&&this.cam.readyState!=='ended'){this.cam.enabled=!s.camOn;this.#set({camOn:!s.camOn});this.#cameraStatus();return;}
    const token={};this.cameraChange=token;let cam;
    const current=()=>this.cameraChange===token&&this.pc===pc&&this.callScope===scope&&!!this.s;
    try{
      if(!s.dualVideo&&this.screen&&this.#videoSender()?.track===this.screen.getVideoTracks()[0])await this.stopShare();
      if(!current())return;
      cam=await this.#getCam();if(!cam){if(current())this.emit('notice','Камера недоступна');return;}
      if(!current())return;
      const sender=this.#videoSender();
      if(sender){await sender.replaceTrack(cam);if(!current())return;const t=pc.getTransceivers().find(x=>x.sender===sender);if(t&&t.direction!=='sendrecv')t.direction='sendrecv';}
      else if(s.dualVideo){this.cameraTx=pc.addTransceiver(cam,{direction:'sendrecv',streams:[this.localStream()]});this.#xHook();}
      else this.#rememberCameraSender(pc.addTrack(cam,this.localStream()));
      if(!current())return;
      this.cam?.stop();this.cam=cam;
      const ls=this.localStream();ls.getVideoTracks().forEach(t=>ls.removeTrack(t));ls.addTrack(cam);
      this.#set({video:true,camOn:true});this.#cameraStatus();this.#tune();this.emit('local',ls);
    }finally{if(cam&&this.cam!==cam)cam.stop();if(this.cameraChange===token)this.cameraChange=null;}
  }
  remoteAudioRole(track) { return this.remoteAudioRoles.get(track.id) || 'voice'; }
  setShareAudioVolume(value) { if (this.sysAudio) this.sysAudio.gain.gain.value = shareVolume(value) / 100; }
  #releaseShareAudioRoute() { const route=this.screenAudioRoute;this.screenAudioRoute=null;try{route?.close();}catch{} }
  #disposeShareAudio() { const a = this.sysAudio; this.sysAudio = null; if (a) { a.source.onended = null; a.source.stop(); a.close(); } this.#releaseShareAudioRoute(); }
  stopSystemShareAudio(note) {
    // Stop the capture synchronously before release() restores normal playback onto the default endpoint.
    for(const t of this.screen?.getAudioTracks()||[]){t.onended=null;t.stop();this.screen.removeTrack(t);}
    this.sysSender?.replaceTrack(null).catch(()=>{});
    this.#disposeShareAudio();
    if(this.s?.sharing)this.#set({shareAudio:false});
    if(note)this.emit('notice',note);
  }
  #videoSender() {
    if(this.cameraTx?.sender)return this.cameraTx.sender;
    if(this.s?.dualVideo)return this.cam?this.pc?.getSenders().find(x=>x.track===this.cam)||null:null;
    return this.pc?.getSenders().find((x) => x.track?.kind === 'video') || this.pc?.getTransceivers().find((t) => t.receiver.track?.kind === 'video' && t.currentDirection !== 'stopped' && t.direction !== 'recvonly')?.sender || null;
  }
  #videoTransceiver() { return this.cameraTx || (!this.s?.dualVideo?this.pc?.getTransceivers().find((t) => t.receiver.track?.kind === 'video'):null) || null; }

  /** Показ экрана. opts: {id, audio}; качество и кадры берутся из настроек. */
  async startShare({ id, audio, route }) {
    const s = this.s, pc = this.pc, scope=this.callScope; if (!s || !pc || s.phase !== 'active' || s.sharing || this.sharePreparing || this.shareStopping) return false;
    const ticket={};this.sharePreparing=ticket;
    const current=()=>this.pc===pc&&this.callScope===scope&&this.sharePreparing===ticket&&this.s?.phase==='active';
    try {
    await this.prepareShareVisuals?.(ticket);
    if(!current())return false;
    const p = this.getPrefs(), native = this.env.native;
    const capability=await native?.screenAudioCapability?.();if(!current())return false;
    const audioConsent=!!(audio&&(p.shareAudio!==false||route));
    if(audioConsent&&route&&capability?.mode==='endpoint'){
      let isolated;
      try {
        isolated=await this.prepareShareAudioRoute?.(route,ticket);
        if(!current()){isolated?.close();return false;}
        if(isolated){const verified=await isolated.valid();if(!current()){isolated.close();return false;}if(verified)this.screenAudioRoute=isolated;else isolated.close();}
      } catch(e){isolated?.close();if(!current())return false;this.#log('Отдельный аудиовыход: '+e?.message);}
      if(!current())return false;
      if(!this.screenAudioRoute)this.emit('notice','Не удалось подтвердить отдельный аудиовыход для голоса — показываем экран без звука');
    }
    const routeGuard=this.screenAudioRoute;
    const routeVerified=!!routeGuard&&await routeGuard.valid();
    if(!current())return false;const grant = await native?.chooseScreen(id, audioConsent, routeVerified);if(!current())return false;
    const legacy = grant?.endpoint===true && routeVerified;
    const wantAudio = !!(audioConsent && grant?.audioAllowed !== false && (!grant?.endpoint || legacy));
    const config=shareConfiguration(p),video=config.video;
    let stream = null;
    // Звук просим только с исключением звука самого приложения (иначе собеседник услышит в показе самого себя).
    // Попытки «без исключения» нет намеренно: обычная петля системного звука содержит голос из звонка.
    const tries = wantAudio ? [{ ...SHARE_AUDIO_CONSTRAINTS, ...(legacy?{restrictOwnAudio:false}:{}) }, false] : [false];
    for (let i = 0; i < tries.length && !stream; i++) {
      if(!current())return false;try {
        if (i > 0) {await native?.chooseScreen(id, !!tries[i]);if(!current())return false;}
        stream = await this.env.mediaDevices.getDisplayMedia({ video, audio: tries[i] });
        if(!current()){stream?.getTracks().forEach(t=>t.stop());return false;}
        if (audio && !stream.getAudioTracks().length) this.#log('Показ экрана: поток получен, но без звукового канала (попытка ' + (i + 1) + ')');
      } catch (e) {
        if(!current())return false;
        this.#log('Показ экрана: getDisplayMedia (попытка ' + (i + 1) + ') — ' + (e?.name || '') + ' ' + (e?.message || ''));
        if (i === tries.length - 1) { this.emit('notice', 'Не удалось начать показ экрана'); return false; }
        if (i === tries.length - 2 && audio) this.emit('notice', 'Звук системы недоступен — показываем только экран');
      }
    }
    const vt = stream?.getVideoTracks()[0]; if (!vt || !current() || this.s.sharing) { stream?.getTracks().forEach(t => t.stop()); return false; }
    vt.contentHint=config.hint;this.shareConfig=config;
    vt.onended=()=>{if(this.pc===pc&&this.screen===stream)this.stopShare();};
    this.screen = stream;
    let at = stream.getAudioTracks()[0] || null;
    if (at) {
      this.#log('Показ экрана: звук компьютера — ' + describeShareAudio(at));
      const isolatedSafe=legacy&&this.screenAudioRoute===routeGuard&&await routeGuard.valid();
      if(!current())return false;
      if (!wantAudio || !(isolatedSafe||ownAudioExcluded(at, grant?.excluded))) {
        // ОС не смогла отделить звук звонка от системного — отправка вернула бы собеседнику его же голос
        this.#log('Показ экрана: звук компьютера не передаётся — захват не исключает звук звонка (нужна Windows 11 или новее)');
        stream.removeTrack(at); at.onended = null; at.stop(); at = null;
        this.emit('notice', 'Звук компьютера не передаётся: эта версия Windows не может отделить звук звонка, собеседник слышал бы себя. Показываем только экран');
      }
    } else if (audio) this.emit('notice', 'Звук компьютера захватить не удалось — показываем только экран');
    if(!at&&routeGuard)this.#releaseShareAudioRoute();
    // 1) видео: отдельный трансивер для совместимых клиентов, иначе совместимый legacy swap.
    if(!current())return false;
    if(s.dualVideo){
      if(this.shareTx?.sender)await this.shareTx.sender.replaceTrack(vt);
      else this.shareTx=pc.addTransceiver(vt,{direction:'sendonly',streams:[new MediaStream([vt])]});
      if(!current())return false;this.#xHook();
      await this.#sendSignal({type:'call-sdp',to:s.peer,share:true});
    }else{
      const sender=this.#videoSender();
      await this.#sendSignal({ type:'call-sdp',to:s.peer,share:true });if(!current())return false;
      if(sender){await sender.replaceTrack(vt);if(!current())return false;const t=this.#videoTransceiver();if(t&&t.direction!=='sendrecv'&&t.direction!=='sendonly')t.direction='sendrecv';}
      else this.#rememberCameraSender(pc.addTrack(vt,this.localStream()));
    }
    if(!current())return false;
    // звук компьютера идёт отдельной дорожкой (как в VAV): не смешивается с микрофоном и не искажается обработкой голоса
    if (at) {
      try {
        const processed = await createShareAudio(this.env.AudioContext, at, p.shareSendVolume);
        if (!current() || this.screen !== stream) { processed.close(); at.stop(); return false; }
        const endpointValid=!legacy||this.screenAudioRoute===routeGuard&&await routeGuard.valid();
        if(!current()||this.screen!==stream){processed.close();at.stop();return false;}
        if(!endpointValid||legacy&&this.screenAudioRoute!==routeGuard){processed.close();throw Error('Аудиоустройства изменились');}
        this.sysAudio = processed;
        at.onended = () => {
          if (this.sysAudio !== processed) return;
          this.stopSystemShareAudio('Захват звука экрана завершён');
        };
        if (this.sysSender) {await this.sysSender.replaceTrack(processed.out);if(!current()){processed.close();return false;}if(this.sysAudio!==processed)throw Error('Передача звука остановлена');}
        else if(s.dualVideo){
          // addTrack may reuse a remote recvonly audio m-section after an offer
          // collision/rollback. Keep our desktop audio independent of both the
          // peer's desktop audio and the original bidirectional microphone.
          // Like the screen video, a dedicated sendonly transceiver survives
          // renegotiation and is reused by replaceTrack on subsequent shares.
          this.sysSender=pc.addTransceiver(processed.out,{direction:'sendonly',streams:[new MediaStream([processed.out])]}).sender;
        }else this.sysSender = pc.addTrack(processed.out, new MediaStream([processed.out]));
        if(!current()){processed.close();return false;}if(this.sysAudio!==processed)throw Error('Передача звука остановлена');this.#xHook();
        const sp = this.sysSender.getParameters(); if (!sp.encodings?.length) sp.encodings = [{}];
        sp.encodings[0].maxBitrate = Number(p.shareAudioBps) || 192000; await this.sysSender.setParameters(sp).catch(() => {});
        if(!current())return false;
        this.#log('Показ экрана: звук компьютера передаётся отдельной дорожкой');
      } catch (e) { at.stop();if(!current())return false;this.#disposeShareAudio(); at = null; this.#log('Показ экрана: не удалось передать звук — ' + e?.message); this.emit('notice', 'Не удалось передать звук компьютера'); }
    }
    if(!current()||this.screen!==stream||vt.readyState==='ended')return false;
    this.#set({ sharing: true, video: true, shareAudio: !!(at && this.sysAudio && this.sysSender?.track) });
    if(!current())return false;this.#tune();this.emit('screen',stream);
    return true;
    } finally {
      if(current()){
        if(!this.s.sharing&&!this.screen)this.#releaseShareAudioRoute();
        if(this.screen&&!this.s.sharing){
          const failed=this.screen;this.screen=null;this.shareConfig=null;
          // Capture MUST stop before restoring ordinary audio output, and
          // never touch senders or session flags after the ticket is stale.
          failed.getTracks().forEach(t=>{t.onended=null;t.stop();});this.#disposeShareAudio();
          try{await this.sysSender?.replaceTrack(null);}catch{}
          if(current()){try{await this.#restoreVideoAfterShare();}catch{}}
          if(current())this.#sendSignal({type:'call-sdp',to:s.peer,share:false}).catch(()=>{});
        }
        if(current()){this.sharePreparing=null;this.emit('share-prepared',ticket);}
      }
    }
  }
  async stopShare() {
    const s=this.s,pc=this.pc,scope=this.callScope;if(!s||!s.sharing||this.shareStopping)return;
    const token={};this.shareStopping=token;const current=()=>this.pc===pc&&this.callScope===scope&&this.shareStopping===token&&!!this.s;
    const st=this.screen;this.screen=null;this.shareConfig=null;
    // Stop source immediately before restoring normal audio routing.
    st?.getTracks().forEach(t=>{t.onended=null;t.stop();});
    this.#disposeShareAudio();
    try{
      try{await this.sysSender?.replaceTrack(null);}catch{}
      if(!current())return;
      try{await this.#restoreVideoAfterShare();}catch{}
      if(!current())return;
      this.#set({sharing:false,shareAudio:false});if(!current())return;
      await this.#sendSignal({type:'call-sdp',to:s.peer,share:false});
      if(current()){this.#tune();this.emit('screen',null);}
    }finally{if(this.shareStopping===token)this.shareStopping=null;}
  }
  #mixAudio(sysTrack) {
    const AC = this.env.AudioContext; if (!AC) return;
    const ctx = new AC({ sampleRate: 48000 }), dest = ctx.createMediaStreamDestination();
    const micGain = ctx.createGain(); micGain.gain.value = this.s.micOn ? 1 : 0;
    const sysGain = ctx.createGain(); sysGain.gain.value = 0.9;
    const micNode=ctx.createMediaStreamSource(new MediaStream([this.mic]));micNode.connect(micGain).connect(dest);
    ctx.createMediaStreamSource(new MediaStream([sysTrack])).connect(sysGain).connect(dest);
    const out = dest.stream.getAudioTracks()[0];
    const sender = this.pc.getSenders().find((x) => x.track?.kind === 'audio');
    sender?.replaceTrack(out);
    // музыке нужен битрейт выше речевого
    if (sender) { const pr = sender.getParameters(); if (pr.encodings?.[0]) { pr.encodings[0].maxBitrate = 128000; sender.setParameters(pr).catch(() => {}); } }
    this.mix = { ctx, micGain, micNode, sysGain, out, sysTrack };
    this.#applyMic();
  }
  #unmix() {
    if (!this.mix) return;
    const { ctx, sysTrack } = this.mix; this.mix = null;
    this.pc?.getSenders().find((x) => x.track?.kind === 'audio')?.replaceTrack(this.mic).catch(() => {});
    this.#applyMic();
    try { sysTrack.stop(); } catch {} try { ctx.close(); } catch {}
    const sender = this.pc?.getSenders().find((x) => x.track?.kind === 'audio');
    if (sender) { const pr = sender.getParameters(); if (pr.encodings?.[0]) { delete pr.encodings[0].maxBitrate; sender.setParameters(pr).catch(() => {}); } }
  }
  /** Потолки битрейта: камера до 2.5 Мбит/с, экран — по выбранному качеству. */
  async #tune() {
    const pc=this.pc, session=this.s;
    if(!pc||!session||this.tuning===pc) return;
    this.tuning=pc;
    try {
      const p=this.getPrefs(), sharing=!!session.sharing;
      const shareTop=(this.shareConfig||shareConfiguration(p)).topBps,camTop=Number(p.camBps)||2500000;
      const both=!!(sharing&&session.dualVideo&&this.cam?.enabled&&this.shareTx?.sender?.track);
      const top=both?shareTop+camTop:sharing?shareTop:camTop;
      const stats=await Promise.resolve(pc.getStats?.()).catch(()=>null);
      if(this.pc!==pc || !this.s) return;
      const network=browserNetworkBudget(this.env.connection || globalThis.navigator?.connection);
      const target=videoBudget(top,p.adaptiveVideo,network.constrained,availableOutgoing(stats));
      for(const sender of pc.getSenders()) {
        if(this.pc!==pc) break;
        if(sender.track?.kind==='audio' && sender !== this.sysSender) await tuneRtpSender(sender,{audio:true});
        else if(sender.track?.kind==='video'){
          const isShare=sharing&&(session.dualVideo?sender===this.shareTx?.sender:sender.track===this.screen?.getVideoTracks()[0]);
          const maxBitrate=both?(p.adaptiveVideo===false?(isShare?shareTop:camTop):Math.min(isShare?shareTop:camTop,Math.max(40000,Math.floor(target*(isShare?0.78:0.22))))):target;
          await tuneRtpSender(sender,{maxBitrate,degradationPreference:videoDegradationPreference(isShare,!!this.xst,p.degr)});
        }
      }
    } catch {} finally { if(this.tuning===pc) this.tuning=null; }
  }

  get audioSink(){return this.audioRoute.sink;}
  refreshAudioRoute(){return this.audioRoute.refresh();}
  async switchMic(deviceId){
    this.getPrefs().mic=deviceId;
    if(!this.s||!this.pc||!this.mic)return false;
    return this.audioRoute.active?this.audioRoute.refresh():this.audioRoute.start();
  }
  async #replaceMic(deviceId,valid){
    const pc=this.pc,old=this.mic,scope=this.callScope;
    if(!this.s||!pc||!old||!valid())return false;
    let t;
    try{
      t=(await this.env.mediaDevices.getUserMedia({audio:this.#audioConstraints(deviceId)})).getAudioTracks()[0];
      if(!t)throw Error('no-mic');
      t.enabled=false;
      const current=()=>valid()&&this.pc===pc&&this.mic===old&&this.callScope===scope&&!!this.s;
      if(!current())return false;
      const mix=this.mix;
      if(mix){
        const n=mix.ctx.createMediaStreamSource(new MediaStream([t]));
        n.connect(mix.micGain);
        if(!current()||this.mix!==mix){n.disconnect();return false;}
        mix.micNode?.disconnect();mix.micNode=n;this.mic=t;t.enabled=true;
      }else{
        const sender=pc.getSenders().find(x=>x!==this.sysSender&&x.track===old);
        if(!sender)throw Error('no-mic-sender');
        await sender.replaceTrack(t);
        if(!current()){
          if(this.pc===pc&&this.mic===old&&sender.track===t)await sender.replaceTrack(old).catch(()=>{});
          return false;
        }
        this.mic=t;
      }
      this.#applyMic();old.stop();this.emit('local',this.localStream());return true;
    }finally{if(t&&this.mic!==t)t.stop();}
  }
  async switchCam(deviceId) {
    this.getPrefs().cam=deviceId;
    const old=this.cam,pc=this.pc,scope=this.callScope;
    if(!this.s||!old||!pc||this.cameraChange)return false;
    const token={};this.cameraChange=token;let t;
    const current=()=>this.cameraChange===token&&this.pc===pc&&this.callScope===scope&&this.cam===old&&!!this.s;
    try{
      t=await this.#getCam();if(!t||!current())return false;t.enabled=this.s.camOn;
      // Legacy sharing occupies the camera sender: update only local restoration target.
      if(!this.s.sharing||this.s.dualVideo){await this.#videoSender()?.replaceTrack(t);if(!current())return false;}
      this.cam=t;const ls=this.localStream();ls.getVideoTracks().forEach(x=>ls.removeTrack(x));ls.addTrack(t);
      old.stop();this.emit('local',ls);return true;
    }finally{if(t&&this.cam!==t)t.stop();if(this.cameraChange===token)this.cameraChange=null;}
  }

  // ---------- сигналы ----------
  #notifyOthers(peer) { const me = this.c.me; this.#sendSignal({ type: 'call-taken', to: me, peer }); }

  async #onSignal(m) {
    const from = m.from;
    if (m.gid) return;                         // сигналы групповых звонков обрабатывает GroupCall
    switch (m.type) {
      case 'call-taken': {
        if (from !== this.c.me) return;
        const s = this.s;
        if (s && s.incoming && s.phase === 'ringing' && s.peer === m.peer && (!this.callScope?.strict ? !m.cid || m.cid===this.callScope?.cid : m.cid===this.callScope?.cid)) { clearTimeout(this.timers.ring); this.#ringStop(); this.pendingOffer = null; this.#rememberCompleted(); this.#reset(); this.s=null; this.emit('session', null); this.emit('taken'); }
        return;
      }
      case 'call-offer': {
        const me = this.c.me; let glare = false;
        if (!from || from===me || (m.cid&&(!scopedCallId(m.cid)||this.completedCalls.has(m.cid))) || typeof m.sdp!=='string' || !m.sdp || m.sdp.length>262144) return;
        const cur = this.s;
        if (cur && cur.peer===from && m.cid && m.cid===this.callScope?.cid) return;
        if (this.getPrefs().strangers === false && !this.c.state.contacts.some((x) => x.id === from)) { this.#rejectOffer(m,'nocontact'); this.emit('notice', 'Звонок от неизвестного отклонён (включён приём только от контактов)'); return; }
        if (cur && !cur.incoming && cur.peer === from && cur.phase === 'ringing') {
          if (me < from) return;                   // встречные вызовы: звонящим остаётся «меньший» id
          clearTimeout(this.timers.ring); this.#ringStop(); this.#rememberCompleted(); this.#stopLocal(); this.#closePc(); this.s = null; glare = true;
        } else if (cur || this.groupBusy?.()) {
          if (this.c.devices.length <= 1) this.#rejectOffer(m,'busy');
          return;
        }
        this.#reset(); this.callScope=new CallScope(m.cid,m.fromDevice,!!m.cid);
        if (m.xk) { try { this.peerXk = fromB64(m.xk); } catch { this.peerXk = null; } }
        if (this.getPrefs().xenc === 'required' && !this.peerXk) { this.#rejectOffer(m,'noenc'); this.emit('notice', 'Входящий звонок отклонён: у собеседника нет шифрования кадров (включён режим «Обязательно»)'); return; }
        this.pendingOffer = m.sdp; this.pendingIce = []; this.remoteSet = false;
        this.s = { peer: from, video: !!m.video, incoming: true, phase: 'ringing', micOn: true, camOn: !!m.video, sharing: false, peerSharing: false, dualVideo:m.dv===1, serialReneg:m.dv===1&&m.rn===1, peerCamOn:typeof m.cameraOn==='boolean'?m.cameraOn:!!m.video, startedAt: null, route: '', ice: '' };
        this.emit('session', this.s);
        if (glare) { this.accept(); return; }
        this.#ring();
        this.emit('incoming', from, !!m.video);
        this.timers.ring = setTimeout(() => { if (this.s?.phase === 'ringing') this.#finish(null, 'missed'); }, RING_MS);
        return;
      }
      case 'call-answer': {
        const s = this.s, pc=this.pc; if (!s || from !== s.peer || s.incoming || s.phase!=='ringing' || !pc || typeof m.sdp!=='string' || !m.sdp || m.sdp.length>262144 || !this.#match(m,true)) return;
        clearTimeout(this.timers.ring); this.#ringback(false);
        this.#set({ phase: 'connecting',dualVideo:m.dv===1,serialReneg:m.dv===1&&m.rn===1,peerCamOn:typeof m.cameraOn==='boolean'?m.cameraOn:!!s.video });
        this.timers.conn = setTimeout(() => { if (this.s && !this.s.startedAt) this.#finish('Не удалось установить соединение. Проверьте интернет у обоих', 'failed'); }, CONNECT_MS);
        if (this.xst) { if (m.xa) this.#xOn(); else if (this.xst.required) return this.#finish('Собеседник не поддерживает шифрование кадров (режим «Обязательно»)', 'failed'); else { this.xst = null; this.#log('Собеседник без шифрования кадров'); } }
        try { await pc.setRemoteDescription({ type:'answer',sdp:m.sdp }); if(this.pc!==pc)return; this.remoteSet=true; await this.#drainPendingIce(pc); }
        catch (e) { if(this.pc===pc)this.#finish('Ошибка соединения','failed'); }
        return;
      }
      case 'call-sdp': {
        const s=this.s,pc=this.pc;if(!s||from!==s.peer||!this.#match(m)||s.phase==='ringing')return;
        return this.#queuePc(pc,async()=>{
          if(!this.#match(m)||this.s?.peer!==from)return;
          const patch={};
          if(typeof m.share==='boolean')patch.peerSharing=m.share;
          if(this.s.dualVideo&&m.dv===1&&typeof m.cameraOn==='boolean')patch.peerCamOn=m.cameraOn;
          if(Object.keys(patch).length)this.#set(patch);
          if(this.s.serialReneg&&m.rnControl){await this.#serialControl(pc,m);return;}
          if(!this.remoteSet||typeof m.sdp!=='string'||!m.sdp||m.sdp.length>262144)return;
          if(m.sdpType==='offer'){
            const collision=this.making||pc.signalingState!=='stable';
            const polite=this.c.me>from;
            if(this.s.serialReneg&&collision){this.#log('Отложено неожиданное встречное SDP');return;}
            if(this.s.serialReneg){const turn=this.serialTurn;if(this.c.me<from?(!turn?.grant||m.rnTurn!==turn.grant):!!turn?.owned)return;}
            if(collision&&!polite)return;
            // With polite rollback, the unnegotiated local share/camera/audio
            // transceivers still need an offer after answering the remote one.
            const oldMid=this.remoteScreenMid;this.#rememberRemoteScreenMid(m);
            try{
              if(collision&&pc.signalingState==='have-local-offer'){
                this.renegPending=true;await pc.setLocalDescription({type:'rollback'});
              }
              if(this.pc!==pc)return;
              await pc.setRemoteDescription({type:'offer',sdp:m.sdp});
            }catch(e){if(this.pc===pc)this.remoteScreenMid=oldMid;throw e;}
            if(this.pc!==pc)return;this.#xHook();
            if(!this.cameraTx){
              const candidate=pc.getTransceivers().find(t=>t.receiver.track?.kind==='video'&&t.mid!==this.remoteScreenMid&&t!==this.shareTx);
              if(candidate)this.cameraTx=candidate;
            }
            const ans=await pc.createAnswer();if(this.pc!==pc)return;
            await pc.setLocalDescription(ans);if(this.pc!==pc)return;
            await this.#sendSignal({type:'call-sdp',to:from,sdpType:'answer',sdp:pc.localDescription?.sdp||ans.sdp});
          }else if(m.sdpType==='answer'&&pc.signalingState==='have-local-offer'){
            const oldMid=this.remoteScreenMid;this.#rememberRemoteScreenMid(m);
            try{await pc.setRemoteDescription({type:'answer',sdp:m.sdp});}
            catch(e){if(this.pc===pc)this.remoteScreenMid=oldMid;throw e;}
            if(this.pc!==pc)return;this.#xHook();
            if(this.s.serialReneg&&this.c.me>from&&this.serialTurn?.owned)await this.#serialRelease(pc);
          }
          if(this.pc===pc){this.emit('remote',this.remote);if((this.renegPending||this.s.serialReneg)&&pc.signalingState==='stable')queueMicrotask(()=>this.#renegotiate().catch(e=>this.#log(String(e))));}
        });
      }
      case 'ice': {
        const s=this.s,pc=this.pc;if(!s||from!==s.peer||!this.#match(m))return;
        const c={sdpMid:m.sdpMid,sdpMLineIndex:m.sdpMLineIndex,candidate:m.candidate};
        if(this.remoteSet&&pc)return this.#queuePc(pc,async()=>{if(this.#match(m))try{await pc.addIceCandidate(c);}catch{}});
        if(this.pendingIce.length<256)this.pendingIce.push({...m});return;
      }
      case 'call-end': {
        const s = this.s; if (!s || from !== s.peer || !this.#match(m)) return;
        const missed = s.incoming && s.phase === 'ringing';
        this.#finish(missed ? null : 'Собеседник завершил звонок', missed ? 'missed' : 'done'); return;
      }
      case 'call-reject': {
        const s = this.s; if (!s || from !== s.peer || !this.#match(m)) return;
        this.#finish({ busy: 'Абонент занят', disabled: 'У абонента отключены звонки', nocontact: 'Абонент принимает звонки только от контактов', noenc: 'У абонента нет шифрования кадров, а у вас режим «Обязательно»' }[m.reason] || 'Звонок отклонён', 'declined'); return;
      }
      default: return;
    }
  }

  // ---------- завершение ----------
  #stopLocal() {
    this.audioRoute.stop();
    this.sharePreparing=null;this.shareStopping=null;this.cameraChange=null;this.shareConfig=null;this._st=null;
    [this.mic, this.cam].forEach((t) => t?.stop()); this.mic = this.cam = null;
    this.screen?.getTracks().forEach((t) => { t.onended = null; t.stop(); }); this.screen = null;
    this.#disposeShareAudio();
    if (this.mix) { try { this.mix.sysTrack.stop(); this.mix.ctx.close(); } catch {} this.mix = null; }
    this.ls = null;
  }
  #closePc() { const pc = this.pc; this.pc = null; this.sysSender = null;this.cameraTx=null;this.shareTx=null;this.remoteScreenMid=null;this.roleStreams={}; if (pc) { pc.onicecandidate = pc.ontrack = pc.oniceconnectionstatechange = pc.onnegotiationneeded = pc.onsignalingstatechange = null; try { pc.close(); } catch {} } }
  #reset() { this.audioRoute.stop();this.talking=false;for (const k of Object.keys(this.timers)) clearTimeout(this.timers[k]); this.timers = {}; this.pendingIce = []; this.iceQueue = []; this.callScope=null; this.tuning=null; this.making = false; this.renegPending = false; this.serialTurn=null;this.serialIceRestart=false;this.xst = null; this.xkRaw = null; this.peerXk = null; }
  #finish(note, result) {
    const s = this.s; if (!s) return;
    const dur = s.startedAt ? Date.now() - s.startedAt : 0;
    this.#ringStop(); this.#ringback(false); this.#rememberCompleted(); this.#reset(); this.#stopLocal(); this.#closePc();
    this.pendingOffer = null; this.s = null;
    this.remote = new MediaStream(); this.remoteAudioRoles.clear(); this.emit('remote', this.remote);
    this.emit('session', null); this.emit('screen', null);
    this.emit('ended', note, result, s, dur);
  }

  // ---------- звуки (без внешних файлов) ----------
  #tone(ctx, t0, freq, dur, vol) {
    const o = ctx.createOscillator(), g = ctx.createGain(); o.frequency.value = freq; o.type = 'sine';
    g.gain.setValueAtTime(0, t0); g.gain.linearRampToValueAtTime(vol, t0 + 0.02); g.gain.setValueAtTime(vol, t0 + dur - 0.05); g.gain.linearRampToValueAtTime(0, t0 + dur);
    o.connect(g).connect(ctx.destination); o.start(t0); o.stop(t0 + dur + 0.02);
  }
  #loopSound(pattern, period, vol) {
    const AC = this.env.AudioContext; if (!AC) return null;
    const ctx = new AC(); const spk = this.getPrefs().spk; if (spk && ctx.setSinkId) ctx.setSinkId(spk).catch(() => {});
    const play = () => { const t = ctx.currentTime + 0.05; pattern.forEach(([dt, f, d]) => this.#tone(ctx, t + dt, f, d, vol * ((this.getPrefs().ringVol ?? 100) / 100))); };
    play(); const iv = setInterval(play, period);
    return () => { clearInterval(iv); try { ctx.close(); } catch {} };
  }
  static RING_KEY = 'bag.ringtone';
  static getRing() { try { return localStorage.getItem(CallManager.RING_KEY) || ''; } catch { return ''; } }
  static setRing(dataUrl) { try { if (dataUrl) localStorage.setItem(CallManager.RING_KEY, dataUrl); else localStorage.removeItem(CallManager.RING_KEY); return true; } catch { return false; } }
  #fileRing() {
    const url = CallManager.getRing(); if (!url) return null;
    try {
      const a = new Audio(url); a.loop = true; a.volume = Math.max(0, Math.min(1, (this.getPrefs().ringVol ?? 100) / 100));
      const spk = this.getPrefs().spk; if (spk && a.setSinkId) a.setSinkId(spk).catch(() => {});
      a.play().catch(() => {}); return () => { try { a.pause(); a.src = ''; } catch {} };
    } catch { return null; }
  }
  previewRing() { this.#ringStop(); this.#ring(); clearTimeout(this.timers.prev); this.timers.prev = setTimeout(() => this.#ringStop(), 6000); }
  stopPreview() { clearTimeout(this.timers.prev); this.#ringStop(); }
  #ring() { this.#ringStop(); const f = this.#fileRing(); if (f) { this.ringtone = f; return; } this.ringtone = this.#loopSound([[0, 880, 0.35], [0.45, 660, 0.35], [0.9, 880, 0.35], [1.35, 660, 0.35]], 3000, 0.25); }
  #ringStop() { this.ringtone?.(); this.ringtone = null; }
  #ringback(on) { this.ringback?.(); this.ringback = on ? this.#loopSound([[0, 425, 1.0]], 4000, 0.08) : null; }
}

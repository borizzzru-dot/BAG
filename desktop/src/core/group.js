// Групповые звонки BAG (Windows ↔ Windows): полная сетка «каждый с каждым», по одному RTCPeerConnection на пару.
// Сигналы идут теми же зашифрованными call-* сообщениями, что и обычный звонок, но с полем gid (id комнаты).
//  call-offer {gid, g:'inv', members, video}  — приглашение (без SDP);  call-sdp {gid, g:'join'} — «я вошёл»;
//  call-sdp {gid, g:'sdp', d:{type,sdp}, xk?, xa?};  ice {gid, ...};  call-sdp {gid, g:'add', who};  call-end / call-reject {gid}.
// Идеальное согласование (perfect negotiation): вежливая сторона — с большим id. Первым предлагает SDP тот, кто уже в комнате.
import { LiveAudioRoute } from './audio-route.js';
import { Emitter } from './client.js';
import { callIceServers,browserNetworkBudget,videoBudget,availableOutgoing,tuneRtpSender } from './call-policy.js';
import * as X from './xenc.js';
import { toB64, fromB64 } from './crypto.js';

const RING_MS = 45000, CONNECT_MS = 30000, MAX_MEMBERS = 6;
export const GROUP_MAX = MAX_MEMBERS;
const newGid = () => toB64(crypto.getRandomValues(new Uint8Array(9))).replace(/[+/=]/g, 'x');

export class GroupCall extends Emitter {
  constructor(client, getPrefs, calls, env = null) {
    super();
    env ||= { mediaDevices: navigator.mediaDevices, RTCPeerConnection: globalThis.RTCPeerConnection, native: globalThis.native };
    this.c = client; this.getPrefs = getPrefs; this.calls = calls; this.env = env;
    this.g = null; this.legs = new Map(); this.mic = null; this.cam = null; this.screen = null; this.timers = {};
    this.local = new MediaStream();
    this.audioRoute=new LiveAudioRoute({mediaDevices:env.mediaDevices,getPrefs,getTrack:()=>this.mic,
      replaceMic:(id,valid)=>this.#replaceMic(id,valid),onRoute:r=>this.emit('audio-route',r),
      onError:()=>this.emit('notice','Не удалось переключить микрофон')});
    client.on('call-signal', (m) => { if (m.gid) this.#onSignal(m).catch((e) => console.error('group signal', e)); });
  }
  get active() { return !!this.g; }
  get me() { return this.c.me; }
  #log(t) { this.emit('log', t); }
  #iceServers() { return callIceServers(this.c.turn); }
  #emit() { this.emit('state', this.snapshot()); }
  snapshot() {
    if (!this.g) return null;
    const peers = [...this.legs.entries()].map(([id, l]) => ({ id, stream: l.remote, state: l.state, enc: !!l.xst?.on, sharing: l.sharing }));
    return { gid: this.g.gid, phase: this.g.phase, incoming: this.g.incoming, from: this.g.from, video: this.g.video, members: [...this.g.members], pending: [...this.g.pending], peers,
      micOn: this.mic ? this.mic.enabled : false, camOn: !!this.cam, sharing: !!this.screen, startedAt: this.g.startedAt, local: this.local };
  }

  // ---------- медиа ----------
  async #getMic() {
    const p = this.getPrefs();
    const a = { deviceId: p.mic ? { exact: p.mic } : undefined, echoCancellation: p.aec, noiseSuppression: p.ns, autoGainControl: p.agc, channelCount: 1 };
    try { return (await this.env.mediaDevices.getUserMedia({ audio: a })).getAudioTracks()[0]; }
    catch (e) { try { return (await this.env.mediaDevices.getUserMedia({ audio: true })).getAudioTracks()[0]; } catch { throw new Error('Микрофон недоступен (' + (e?.name || 'ошибка') + ')'); } }
  }
  async #getCam() {
    const p = this.getPrefs();
    try { return (await this.env.mediaDevices.getUserMedia({ video: { deviceId: p.cam ? { exact: p.cam } : undefined, width: { ideal: 960 }, height: { ideal: 540 }, frameRate: { ideal: 24 } } })).getVideoTracks()[0]; }
    catch { try { return (await this.env.mediaDevices.getUserMedia({ video: true })).getVideoTracks()[0]; } catch { return null; } }
  }
  #syncLocal() { this.local.getTracks().forEach((t) => this.local.removeTrack(t)); [this.mic, this.screen || this.cam].filter(Boolean).forEach((t) => { if (t.kind === 'video') this.local.addTrack(t); }); }
  #videoTrack() { return this.screen || this.cam || null; }
  #stopLocal() {
    this.audioRoute.stop();
    for (const t of [this.mic, this.cam, this.screen]) { try { t?.stop(); } catch {} }
    this.mic = this.cam = this.screen = null; this.local.getTracks().forEach((t) => this.local.removeTrack(t));
  }

  // ---------- старт / приглашения ----------
  async start(ids, video) {
    if (this.g || this.calls.busy) throw new Error('Уже идёт звонок');
    ids = [...new Set(ids.map(String))].filter((x) => x && x !== this.me).slice(0, MAX_MEMBERS - 1);
    if (ids.length < 1) throw new Error('Выберите участников');
    const g = this.g = { gid: newGid(), phase: 'active', incoming: false, from: this.me, video: !!video, members: new Set(ids), pending: new Set(ids), startedAt: null, ice: [] };
    try {
      this.mic = await this.#getMic();
      if (video) { this.cam = await this.#getCam(); if (!this.cam) this.emit('notice', 'Камера недоступна — вы видите других без своего видео'); }
      this.#syncLocal();
    } catch (e) { this.g = null; this.#stopLocal(); throw e; }
    this.#emit();void this.audioRoute.start();
    const mem = [this.me, ...ids];
    for (const id of ids) this.c.sendCall({ type: 'call-offer', to: id, gid: g.gid, g: 'inv', members: mem, video: !!video });
    this.timers.ring = setTimeout(() => { if (this.g && !this.legs.size) this.leave('Никто не ответил'); }, RING_MS);
  }
  /** Пригласить ещё одного человека в идущий звонок. */
  invite(id) {
    const g = this.g; if (!g || g.phase !== 'active' || g.members.size + 1 >= MAX_MEMBERS || g.members.has(id) || id === this.me) return false;
    g.members.add(id); g.pending.add(id);
    const room = [this.me, ...g.members];
    for (const peer of this.legs.keys()) this.c.sendCall({ type: 'call-sdp', to: peer, gid: g.gid, g: 'add', who: [id] });
    this.c.sendCall({ type: 'call-offer', to: id, gid: g.gid, g: 'inv', members: room, video: g.video });
    this.#emit(); return true;
  }
  async accept(withCam = true) {
    const g = this.g; if (!g || g.phase !== 'ringing') return;
    this.calls.ringOff(); clearTimeout(this.timers.ring);
    try {
      this.mic = await this.#getMic();
      if (g.video && withCam) this.cam = await this.#getCam();
      this.#syncLocal();
    } catch (e) { this.emit('notice', e.message); this.decline(); return; }
    g.phase = 'active';
    this.c.sendCall({ type: 'call-taken', to: this.me, gid: g.gid, peer: g.from });   // остальные мои устройства перестают звонить
    for (const id of g.members) if (id !== this.me) this.c.sendCall({ type: 'call-sdp', to: id, gid: g.gid, g: 'join' });
    this.#emit();void this.audioRoute.start();
    this.timers.ring = setTimeout(() => { if (this.g && !this.legs.size) this.leave('Никого нет в звонке'); }, CONNECT_MS);
  }
  decline() {
    const g = this.g; if (!g) return;
    this.calls.ringOff(); clearTimeout(this.timers.ring);
    if (g.phase === 'ringing') this.c.sendCall({ type: 'call-reject', to: g.from, gid: g.gid });
    this.#teardown(); this.emit('ended', null);
  }
  leave(note = null) {
    const g = this.g; if (!g) return;
    for (const id of new Set([...this.legs.keys(), ...g.pending])) this.c.sendCall({ type: 'call-end', to: id, gid: g.gid });
    this.#teardown(); this.emit('ended', note);
  }
  #teardown() {
    clearTimeout(this.timers.ring); clearInterval(this.timers.adapt); this.timers.adapt=null; this.calls.ringOff();
    for (const id of [...this.legs.keys()]) this.#dropLeg(id, true);
    this.#stopLocal(); this.g = null; this.emit('state', null);
  }

  // ---------- связи ----------
  #makeLeg(peer, xkRaw) {
    const pc = new this.env.RTCPeerConnection({ iceServers: this.#iceServers(), bundlePolicy: 'max-bundle', iceTransportPolicy:'all', ...(this.getPrefs().xenc !== 'off' ? { encodedInsertableStreams: true } : {}) });
    const leg = { peer, pc, polite: this.me > peer, making: false, ignore: false, remote: new MediaStream(), state: 'connecting', xst: null, xkRaw: null, iceQ: [], outgoingIce:[], sigReady:false, restarted: false, sharing: false, timer: null };
    this.legs.set(peer, leg);
    const room=this.g;
    if(room) { leg.iceQ.push(...room.ice.filter(x=>x.from===peer).map(x=>x.candidate)); room.ice=room.ice.filter(x=>x.from!==peer); }
    pc.onicecandidate = e => {
      if(!e.candidate || this.g!==room || this.legs.get(peer)!==leg) return;
      const o={type:'ice',to:peer,gid:room.gid,sdpMid:e.candidate.sdpMid,sdpMLineIndex:e.candidate.sdpMLineIndex,candidate:e.candidate.candidate};
      if(!leg.sigReady) { if(leg.outgoingIce.length<256) leg.outgoingIce.push(o); return; }
      this.c.sendCall(o);
    };
    pc.ontrack = (e) => { this.#xHook(leg); if (!leg.remote.getTracks().includes(e.track)) leg.remote.addTrack(e.track); e.track.onended = () => { leg.remote.removeTrack(e.track); this.#emit(); }; this.#emit(); };
    pc.onnegotiationneeded = async () => {
      try {
        leg.making = true; this.#xHook(leg);
        await pc.setLocalDescription();
        if(this.g!==room || this.legs.get(peer)!==leg) return;
        const sent=await this.c.sendCall({ type: 'call-sdp', to: peer, gid: room.gid, g: 'sdp', d: { type: pc.localDescription.type, sdp: pc.localDescription.sdp }, ...(leg.xkRaw && !leg.offerSent ? { xk: toB64(leg.xkRaw) } : {}) });
        if(sent && this.g===room && this.legs.get(peer)===leg) { leg.offerSent=true; this.#flushLegIce(leg); }
      } catch (e) { this.#log('negotiation: ' + e.message); } finally { leg.making = false; }
    };
    pc.onconnectionstatechange = () => {
      if(this.g!==room || this.legs.get(peer)!==leg) return;
      const st = pc.connectionState;
      if (st === 'connected') { clearTimeout(leg.timer); leg.state = 'connected'; if (this.g && !this.g.startedAt) this.g.startedAt = Date.now(); this.g?.pending.delete(peer); this.#emit(); if(!this.timers.adapt) { this.timers.adapt=setInterval(()=>{ for(const l of this.legs.values()) this.#tuneSenders(l); },4000); this.timers.adapt?.unref?.(); } }
      else if (st === 'failed') { if (!leg.restarted) { leg.restarted = true; try { pc.restartIce(); } catch {} } else { this.emit('notice', 'Связь с ' + this.c.nameOf(peer) + ' потеряна'); this.#dropLeg(peer); } }
      else if (st === 'disconnected') { leg.state = 'weak'; this.#emit(); }
    };
    leg.timer = setTimeout(() => { if (leg.state !== 'connected') { this.emit('notice', 'Не удалось соединиться с ' + this.c.nameOf(peer)); this.#dropLeg(peer); } }, CONNECT_MS + 15000);
    return leg;
  }
  async #prepX(leg, keyBytes) {
    if (this.getPrefs().xenc === 'off') return;
    const st = X.newState(); st.key = await X.importKey(keyBytes); st.required = this.getPrefs().xenc === 'required'; leg.xst = st;
  }
  #xHook(leg) {
    if (!leg.xst) return;
    try { for (const t of leg.pc.getTransceivers()) { const k = t.sender.track?.kind || t.receiver.track?.kind; if (!k) continue; X.hook(t.sender, k, leg.xst, true); X.hook(t.receiver, k, leg.xst, false); } }
    catch (e) { this.#log('xenc: ' + e.message); }
  }
  #attachLocal(leg) {
    const pc = leg.pc;
    const a = pc.addTransceiver('audio', { direction: 'sendrecv' }); if (this.mic) a.sender.replaceTrack(this.mic).catch(() => {});
    const v = pc.addTransceiver('video', { direction: 'sendrecv' }); const vt = this.#videoTrack(); if (vt) v.sender.replaceTrack(vt).catch(() => {});
    this.#tuneSenders(leg);
  }
  #flushLegIce(leg) { leg.sigReady=true; for(const o of leg.outgoingIce.splice(0)) this.c.sendCall(o); }
  async #tuneSenders(leg) {
    if(leg.tuning || this.legs.get(leg.peer)!==leg) return;
    leg.tuning=true;
    try {
      const stats=await Promise.resolve(leg.pc.getStats?.()).catch(()=>null);
      if(this.legs.get(leg.peer)!==leg) return;
      const p=this.getPrefs(), network=browserNetworkBudget(this.env.connection || globalThis.navigator?.connection);
      const target=videoBudget(this.screen?2500000:700000,p.adaptiveVideo,network.constrained,availableOutgoing(stats),this.legs.size);
      for(const s of leg.pc.getSenders()) {
        if(this.legs.get(leg.peer)!==leg) break;
        if(s.track?.kind==='audio') await tuneRtpSender(s,{audio:true});
        else if(s.track?.kind==='video') await tuneRtpSender(s,{maxBitrate:target,degradationPreference:this.screen?'maintain-resolution':'balanced'});
      }
    } catch {} finally { leg.tuning=false; }
  }
  #dropLeg(peer, quiet = false) {
    const leg = this.legs.get(peer); if (!leg) return;
    clearTimeout(leg.timer); try { leg.pc.close(); } catch {} this.legs.delete(peer);
    if (!quiet) { this.#emit(); if (this.g && this.g.phase === 'active' && !this.legs.size && !this.g.pending.size && this.g.startedAt) this.leave('Все участники вышли'); }
  }
  async #ensureLegAsOfferer(peer) {
    if (this.legs.has(peer)) return this.legs.get(peer);
    const leg = this.#makeLeg(peer);
    if (this.getPrefs().xenc !== 'off') { leg.xkRaw = X.newKeyBytes(); await this.#prepX(leg, leg.xkRaw); }
    this.#attachLocal(leg);                       // добавление трансиверов запускает negotiationneeded → offer
    return leg;
  }

  // ---------- входящие сигналы ----------
  #allowed(id) { return !!this.g && this.g.members.has(id); }
  async #onSignal(m) {
    const from = m.from, g = this.g;
    if (m.type === 'call-offer' && m.g === 'inv') return this.#onInvite(m);
    if (m.type === 'call-taken' && from === this.me) { if (g && g.gid === m.gid && g.phase === 'ringing') { this.calls.ringOff(); clearTimeout(this.timers.ring); this.#teardown(); this.emit('taken'); } return; }
    if (!g || m.gid !== g.gid || !g.members.has(from)) return;
    switch (m.type) {
      case 'call-reject': { g.pending.delete(from); this.emit('notice', this.c.nameOf(from) + (m.reason === 'busy' ? ' занят' : ' отклонил(а) звонок')); this.#emit(); if (g.phase === 'active' && !this.legs.size && !g.pending.size) this.leave('Никто не присоединился'); return; }
      case 'call-end': { g.pending.delete(from); if (this.legs.has(from)) { this.emit('notice', this.c.nameOf(from) + ' вышел(а) из звонка'); this.#dropLeg(from); } else this.#emit(); return; }
      case 'ice': {
        const leg = this.legs.get(from);
        const cand = { sdpMid: m.sdpMid, sdpMLineIndex: m.sdpMLineIndex, candidate: m.candidate };
        if(!leg) { if(g.ice.length<256) g.ice.push({from,candidate:cand}); return; }
        if (!leg.pc.remoteDescription) { if(leg.iceQ.length<256) leg.iceQ.push(cand); } else { try { await leg.pc.addIceCandidate(cand); } catch (e) { if (!leg.ignore) this.#log('ice: ' + e.message); } }
        return;
      }
      case 'call-sdp': break;
      default: return;
    }
    if (g.phase !== 'active') return;
    if (m.g === 'add') { const added=[...new Set(Array.isArray(m.who)?m.who.map(String):[])].filter(id=>id!==this.me&&!g.members.has(id)&&/^[a-z0-9_]{1,64}$/.test(id)); if(g.members.size+1+added.length>MAX_MEMBERS) return; for(const id of added)g.members.add(id); this.#emit(); return; }
    if (!this.#allowed(from)) return;
    if (m.g === 'join') { g.pending.delete(from); clearTimeout(this.timers.ring); if (this.legs.has(from)) this.#dropLeg(from, true); await this.#ensureLegAsOfferer(from); this.#emit(); return; }
    if (m.g === 'share') { const l = this.legs.get(from); if (l) { l.sharing = !!m.on; this.#emit(); } return; }
    if (m.g === 'sdp' && m.d && ['offer','answer'].includes(m.d.type) && typeof m.d.sdp==='string' && m.d.sdp.length>0 && m.d.sdp.length<=262144) await this.#onDescription(from, m);
  }
  async #onDescription(from, m) {
    let leg = this.legs.get(from), pc;
    if (!leg) {
      if (m.d.type !== 'offer') return;
      leg = this.#makeLeg(from);
      if (m.xk) { try { await this.#prepX(leg, fromB64(m.xk)); leg.keyFromPeer = true; } catch {} }
      if (this.getPrefs().xenc === 'required' && !leg.xst) { this.emit('notice', this.c.nameOf(from) + ': нет шифрования кадров — соединение отклонено'); this.#dropLeg(from); return; }
      pc = leg.pc;
    } else pc = leg.pc;
    const collision = m.d.type === 'offer' && (leg.making || pc.signalingState !== 'stable');
    leg.ignore = !leg.polite && collision; if (leg.ignore) return;
    if (m.d.type === 'offer' && m.xk && (!leg.keyFromPeer)) {        // вежливая сторона принимает ключ победившего предложения
      try { await this.#prepX(leg, fromB64(m.xk)); leg.keyFromPeer = true; leg.xkRaw = null; } catch {}
    }
    if (m.d.type === 'answer' && leg.xst) {
      if (m.xa) { leg.xst.on = true; this.#xHook(leg); this.#log('Шифрование кадров с ' + from + ' включено'); }
      else if (leg.xst.required) { this.emit('notice', this.c.nameOf(from) + ': собеседник без шифрования кадров'); this.#dropLeg(from); return; }
      else leg.xst = null;
    }
    await pc.setRemoteDescription(m.d);
    for (const c of leg.iceQ.splice(0)) { try { await pc.addIceCandidate(c); } catch {} }
    if (m.d.type === 'offer') {
      for (const t of pc.getTransceivers()) {        // отвечаем сразу с отправкой своих треков
        const k = t.receiver.track?.kind; if (!k || t.direction === 'stopped') continue;
        try { t.direction = 'sendrecv'; const tr = k === 'audio' ? this.mic : this.#videoTrack(); if (tr && !t.sender.track) await t.sender.replaceTrack(tr); } catch {}
      }
      this.#xHook(leg); this.#tuneSenders(leg);
      await pc.setLocalDescription();
      const enc = !!leg.xst && !!m.xk;
      if(this.legs.get(from)!==leg || !this.g) return;
      const sent=await this.c.sendCall({ type: 'call-sdp', to: from, gid: this.g.gid, g: 'sdp', d: { type: pc.localDescription.type, sdp: pc.localDescription.sdp }, ...(enc ? { xa: 1 } : {}) });
      if(sent && this.legs.get(from)===leg) this.#flushLegIce(leg);
      if (enc) { leg.xst.on = true; this.#xHook(leg); }
    }
  }
  async #onInvite(m) {
    const from = m.from;
    if(!from || from===this.me || typeof m.gid!=='string' || !/^[a-zA-Z0-9_-]{1,64}$/.test(m.gid) || !Array.isArray(m.members) || m.members.length>MAX_MEMBERS) return;
    if (this.g) {
      if (this.g.gid === m.gid) return;
      this.c.sendCall({ type: 'call-reject', to: from, gid: m.gid, reason: 'busy' }); return;
    }
    if (this.calls.busy) { this.c.sendCall({ type: 'call-reject', to: from, gid: m.gid, reason: 'busy' }); return; }
    if (this.getPrefs().strangers === false && !this.c.state.contacts.some((x) => x.id === from)) { this.c.sendCall({ type: 'call-reject', to: from, gid: m.gid, reason: 'nocontact' }); return; }
    const members = new Set((m.members || []).map(String).filter((x) => x !== this.me)); members.add(from);
    this.g = { gid: m.gid, phase: 'ringing', incoming: true, from, video: !!m.video, members, pending: new Set(), startedAt: null, ice: [] };
    this.calls.ringOn();
    this.timers.ring = setTimeout(() => { if (this.g?.phase === 'ringing') { this.#teardown(); this.emit('ended', null); } }, RING_MS);
    this.#emit(); this.emit('incoming', { from, gid: m.gid, members: [...members], video: !!m.video });
  }

  // ---------- управление ----------
  get audioSink(){return this.audioRoute.sink;}
  refreshAudioRoute(){return this.audioRoute.refresh();}
  async switchMic(id){this.getPrefs().mic=id;return this.audioRoute.refresh();}
  async #replaceMic(deviceId,valid){
    const room=this.g,old=this.mic,p=this.getPrefs(),moved=[];let t;
    if(!room||room.phase!=='active'||!old||!valid())return false;
    const current=()=>valid()&&this.g===room&&this.mic===old;
    try{
      t=(await this.env.mediaDevices.getUserMedia({audio:{deviceId:deviceId?{exact:deviceId}:undefined,echoCancellation:p.aec,noiseSuppression:p.ns,autoGainControl:p.agc,channelCount:1}})).getAudioTracks()[0];
      if(!t)throw Error('no-mic');t.enabled=false;
      if(!current())return false;
      for(const leg of this.legs.values()){
        if(!current())return false;
        for(const sender of leg.pc.getSenders().filter(x=>x.track===old)){await sender.replaceTrack(t);moved.push(sender);}
      }
      if(!current())return false;
      t.enabled=old.enabled;this.mic=t;old.stop();this.#emit();return true;
    }finally{
      if(t&&this.mic!==t){
        if(this.g===room&&this.mic===old)for(const sender of moved)if(sender.track===t)await sender.replaceTrack(old).catch(()=>{});
        t.stop();
      }
    }
  }
  setMic(on) { if (this.mic) this.mic.enabled = !!on; this.#emit(); }
  async setCam(on) {
    if (!this.g || this.g.phase !== 'active') return false;
    if (on && !this.cam) { const t = await this.#getCam(); if (!t) { this.emit('notice', 'Камера недоступна'); return false; } this.cam = t; }
    else if (!on && this.cam) { if (!this.screen) await this.#replaceVideo(null); this.cam.stop(); this.cam = null; }
    if (on && !this.screen) await this.#replaceVideo(this.cam);
    this.#syncLocal(); this.#emit(); return true;
  }
  async #replaceVideo(track) {
    for (const leg of this.legs.values()) for (const t of leg.pc.getTransceivers()) if (t.receiver.track?.kind === 'video' && t.direction !== 'stopped') { try { await t.sender.replaceTrack(track); } catch {} }
    for (const leg of this.legs.values()) this.#tuneSenders(leg);
  }
  async startShare({ id }) {
    if (!this.g || this.g.phase !== 'active' || this.screen) return false;
    try {
      await this.env.native?.chooseScreen(id, false);
      const stream = await this.env.mediaDevices.getDisplayMedia({ video: { frameRate: { ideal: 15, max: 30 }, width: { max: 1920 }, height: { max: 1080 } }, audio: false });
      const vt = stream.getVideoTracks()[0]; if (!vt) return false;
      vt.contentHint = 'detail'; vt.onended = () => this.stopShare();
      this.screen = vt; await this.#replaceVideo(vt); this.#syncLocal();
      for (const peer of this.legs.keys()) this.c.sendCall({ type: 'call-sdp', to: peer, gid: this.g.gid, g: 'share', on: true });
      this.#emit(); return true;
    } catch (e) { this.#log('share: ' + (e?.message || e)); this.emit('notice', 'Не удалось начать показ экрана'); return false; }
  }
  async stopShare() {
    if (!this.screen) return; const s = this.screen; this.screen = null; try { s.onended = null; s.stop(); } catch {}
    await this.#replaceVideo(this.cam); this.#syncLocal();
    if (this.g) for (const peer of this.legs.keys()) this.c.sendCall({ type: 'call-sdp', to: peer, gid: this.g.gid, g: 'share', on: false });
    this.#emit();
  }
}

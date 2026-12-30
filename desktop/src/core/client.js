// Клиент протокола BAG (тот же, что в Android: BagRepository + Signaling).
// Никакого UI и хранилища внутри: состояние — обычный объект, сохранение — через onChange.
import * as C from './crypto.js';
import { readPoll, changePoll, applyLegacy, applyBallot, applyProposal, ballot, pollConfig, closed, getOptions, isExtended } from './polls.js';
import { SocialState } from './social.js';
import { LEGACY_BAG_SERVER, serverCandidates, validRoutingBody, callEnvelope, scopedDevice } from './call-policy.js';

export const isGroupId = (id) => typeof id === 'string' && id.startsWith('g-');
import * as F from './attachment-wire.js';
import {DeliveryRetry} from './delivery-retry.js';
export const FILE_LIMIT = F.MAX_FILE;

export function normalizeServerUrl(s) {
  let u = String(s || '').trim();
  if (!u) return '';
  u = u.replace(/^https?:\/\//i, (m) => (m.toLowerCase() === 'https://' ? 'wss://' : 'ws://'));
  if (!/^wss?:\/\//i.test(u)) u = 'wss://' + u;
  return u.replace(/\/+$/, '');
}

export const emptyState = () => ({
  serverUrl: '', profile: null, contacts: [], chats: {}, messages: {},
  settings: { sendReceipts: true, hideOnline: false, notify: true, preview: true },
});

export class Emitter {
  #h = new Map();
  on(t, f) { (this.#h.get(t) || this.#h.set(t, new Set()).get(t)).add(f); return () => this.#h.get(t)?.delete(f); }
  emit(t, ...a) { for (const f of this.#h.get(t) || []) { try { f(...a); } catch (e) { console.error('handler', t, e); } } }
}

/** Одноразовое подключение (регистрация / присоединение по коду). Возвращает первый ответ сервера или бросает ошибку. */
function oneShot(url, WS, first, accept, timeoutMs = 12000) {
  return new Promise((resolve, reject) => {
    let ws, done = false, opened = false;
    const fail = (message) => Object.assign(new Error(message), { beforeOpen: !opened });
    const fin = (fn, v) => { if (done) return; done = true; clearTimeout(t); try { ws.close(); } catch {} fn(v); };
    const t = setTimeout(() => fin(reject, fail('timeout')), timeoutMs);
    try { ws = new WS(url); } catch (e) { fin(reject, fail('network')); return; }
    ws.onopen = () => { opened = true; try { ws.send(JSON.stringify(first)); } catch { fin(reject, fail('network')); } };
    ws.onmessage = (ev) => { let m; try { m = JSON.parse(ev.data); } catch { return; } if (accept(m)) fin(resolve, m); };
    ws.onerror = () => fin(reject, fail('network'));
    ws.onclose = () => fin(reject, fail('network'));
  });
}

async function oneShotWithFallback(url, WS, first, accept) {
  const candidates = serverCandidates(url);
  for (let i=0; i<candidates.length; i++) {
    try { return await oneShot(candidates[i],WS,first,accept); }
    catch (e) {
      // A link code may be consumed after sending: never replay a request
      // that opened a socket or received an application-level rejection.
      if (!e.beforeOpen || i === candidates.length-1) throw e;
    }
  }
}

/** Новый аккаунт. */
export async function register({ url, name, id, bio = '', device = 'Windows', WS = globalThis.WebSocket }) {
  const u = normalizeServerUrl(url);
  if (!u) throw new Error('no-url');
  id = String(id).trim().toLowerCase();
  const kp = await C.generateKeyPair();
  const token = crypto.randomUUID();
  const r = await oneShotWithFallback(u, WS, { type: 'hello', id, name: name.trim(), token, device, pub: kp.pub, hidden: false },
    (m) => m.type === 'hello-ok' || m.type === 'error');
  if (r.type === 'error') throw new Error(r.code || 'error');
  const st = emptyState();
  st.serverUrl = u;
  st.profile = { id, name: name.trim(), bio: bio.trim(), token, pub: kp.pub, priv: kp.priv };
  return st;
}

/** Разбирает пакет, который старое устройство запечатало кодом, и собирает состояние нового устройства. */
async function stateFromLink({ u, lk, token, r }) {
  const plain = await C.openText(lk.key, 'bag-link', r.blob);
  if (!plain) throw new Error('bad-code');
  let b; try { b = JSON.parse(plain); } catch { throw new Error('bad-code'); }
  if (!b.pub || !b.priv || (r.pub && r.pub !== b.pub)) throw new Error('bad-code');
  const st = emptyState();
  st.serverUrl = u;
  st.profile = { id: r.id, name: b.name || r.id, bio: b.bio || '', token, pub: b.pub, priv: b.priv };
  for (const c of b.contacts || []) {
    if (!c || !c.id) continue;
    st.contacts.push({ id: c.id, name: c.name || c.id, fav: !!c.fav, pub: c.pub || '', pendingPub: '', keyChanged: false });
    st.chats[c.id] = { unread: 0, lastTime: 0 };
  }
  return st;
}

/** Присоединить это устройство к существующему аккаунту по коду с другого устройства (Android или ПК). */
export async function linkJoin({ url, code, device = 'Windows', WS = globalThis.WebSocket }) {
  const u = normalizeServerUrl(url);
  if (!u) throw new Error('no-url');
  if (!C.isValidCode(code)) throw new Error('bad-code');
  const lk = await C.linkKeys(code);
  const token = crypto.randomUUID();
  const r = await oneShot(u, WS, { type: 'link-join', lid: lk.lid, token, device }, (m) => m.type === 'link-ok' || m.type === 'link-fail');
  if (r.type !== 'link-ok') throw new Error(r.code || 'bad-code');
  return stateFromLink({ u, lk, token, r });
}

/** Содержимое QR-кода входа: код из 20 знаков (из него считаются и «адрес» на сервере, и ключ шифрования) и адрес сервера. */
export const qrLoginPayload = (serverUrl, code) => `bag://login?c=${encodeURIComponent(C.normalizeCode(code))}&s=${encodeURIComponent(serverCandidates(normalizeServerUrl(serverUrl)).length>1?LEGACY_BAG_SERVER:serverUrl)}`;
export function parseQrLogin(text) {
  const m = /^bag:\/\/login\?(.+)$/.exec(String(text || '').trim()); if (!m) return null;
  const q = new URLSearchParams(m[1]); const code = C.normalizeCode(q.get('c') || ''), s = normalizeServerUrl(q.get('s') || '');
  return code.length === 20 && s ? { code, serverUrl: s } : null;
}

/**
 * Вход по QR-коду. Это устройство показывает QR (onCode получает текст для QR), а телефон, где аккаунт уже открыт,
 * сканирует его и подтверждает вход. Ключ аккаунта приходит запечатанным кодом из QR: сервер его прочитать не может.
 * QR действует 3 минуты — потом автоматически выдаётся новый. Возвращает { done: Promise<state>, cancel() }.
 */
export function qrLogin({ url, device = 'Windows', WS = globalThis.WebSocket, onCode = () => {} }) {
  const u = normalizeServerUrl(url);
  let cancelled = false, cur = null, rejectAll = () => {}, endpoint = 0;
  const candidates = serverCandidates(u);
  const done = new Promise((resolve, reject) => {
    rejectAll = reject;
    if (!u) { reject(new Error('no-url')); return; }
    const round = async () => {
      if (cancelled) return;
      const code = C.newLinkCode(), lk = await C.linkKeys(code), token = crypto.randomUUID();
      if (cancelled) return;
      let finished = false, gotOk = false, opened = false, timer = null, sock;
      const end = (fn, v) => { if (finished) return; finished = true; clearTimeout(timer); try { sock?.close(); } catch {} fn(v); };
      const networkError = () => {
        if (finished || gotOk) return;
        if (!opened && endpoint+1 < candidates.length) { endpoint++; end(round); }
        else end(reject,new Error('network'));
      };
      try { sock = new WS(candidates[endpoint]); } catch { networkError(); return; }
      cur = sock;
      timer = setTimeout(networkError,12000);
      sock.onopen = () => { opened=true; try { sock.send(JSON.stringify({ type: 'link-wait', lid: lk.lid, token, device })); } catch { networkError(); } };
      sock.onmessage = async (ev) => {
        let m; try { m = JSON.parse(ev.data); } catch { return; }
        if (m.type === 'link-waiting') {
          clearTimeout(timer);
          onCode({ code, payload: qrLoginPayload(u, code), ttl: m.ttl });
          timer = setTimeout(() => end(round), (m.ttl || 180000) + 1000);   // истёк — показываем новый
        } else if (m.type === 'link-ok') {
          gotOk = true;
          try { const st = await stateFromLink({ u, lk, token, r: m }); end(resolve, st); } catch (e) { end(reject, e); }
        } else if (m.type === 'link-fail') {
          if (m.code === 'busy') end(round); else end(reject, new Error(m.code || 'bad-code'));
        }
      };
      sock.onerror = networkError;
      sock.onclose = networkError;
    };
    round().catch(reject);
  });
  return { done, cancel() { cancelled = true; try { cur?.close(); } catch {} rejectAll(new Error('cancelled')); } };
}

export class BagClient extends Emitter {
  constructor({ state, WS = globalThis.WebSocket, device = 'Windows', onChange = () => {}, persistState = null, attachmentIO = null, retryNow = undefined }) {
    super();
    this.state = state; this.WS = WS; this.device = device; this.onChange = onChange;
    this.persistState=persistState; this.attachmentIO=attachmentIO; this.#deliveryRetry=new DeliveryRetry(retryNow); this.durable=false; this.deferred=false; this.chunked=false; this.frameLimit=6*1024*1024;
    this.conn = 'offline'; // offline | connecting | online
    this.online = new Set(); this.typing = new Map(); this.devices = [];
    this.turn = null; this.myDeviceId = ''; this.stranger = new Map(); this.lookups = new Map();
    this.social = new SocialState(this);
    this.#stopped = true; this.#backoff = 1000;
  }
  #ws = null; #stopped; #backoff; #timers = {}; #lastRx = 0; #linkWaiter = null; #saveT = null; #asks = new Set();
  #incomingQueue=[]; #incomingTimer=null; #incomingActive=false; #pendingIn=0; #sending=new Set(); #lastSent=new Map(); #deliveryRetry; #downloads=new Set(); #saveChain=Promise.resolve();
  #endpoint = 0; #endpointBase = ''; #callOut = Promise.resolve(); #callIn = Promise.resolve(); #outCount=0; #inCount=0;

  get me() { return this.state.profile?.id; }
  get priv() { return this.state.profile?.priv; }

  changed() {
    this.emit('state');
    clearTimeout(this.#saveT);
    this.#saveT = setTimeout(() => { try { this.onChange(this.state); } catch (e) { console.error(e); } }, 150);
  }
  flush() { clearTimeout(this.#saveT); try { this.onChange(this.state); } catch (e) { console.error(e); } }

  async #persist() {
    if (!this.persistState) return true; // legacy clients/test fixtures only
    const task=this.#saveChain.then(async()=>{try{return await this.persistState(this.state)===true;}catch{return false;}});
    this.#saveChain=task.catch(()=>false);
    return task;
  }
  #receiveDurable(m, handler) {
    const ws=this.#ws;
    if(this.#pendingIn>=16){this.reconnect();return;}
    this.#pendingIn++;
    this.#incomingQueue.push({ws,m,handler});
    this.#scheduleIncoming();
  }
  #scheduleIncoming(){
    if(this.#incomingActive||!this.#incomingQueue.length)return;
    // Server sends at most four unconfirmed durable envelopes. Collect that
    // small window for a single strict history transaction, not a full-DB
    // rewrite per envelope. A lone message waits at most one short window.
    const live=this.#incomingQueue[0].m.type==='msg';
    if(live||this.#incomingQueue.length>=4){
      clearTimeout(this.#incomingTimer);this.#incomingTimer=null;
      void this.#drainIncoming();return;
    }
    if(this.#incomingTimer===null)this.#incomingTimer=setTimeout(()=>{
      this.#incomingTimer=null;void this.#drainIncoming();
    },12);
  }
  async #drainIncoming(){
    if(this.#incomingActive)return;
    this.#incomingActive=true;
    // Ordinary incoming messages emit end-to-end receipts, which share the
    // server's general signaling rate limit. Do not accelerate that lane.
    const nextLive=this.#incomingQueue.findIndex(x=>x.m.type==='msg');
    const count=nextLive===0?1:Math.min(4,nextLive<0?this.#incomingQueue.length:nextLive);
    const batch=this.#incomingQueue.splice(0,count),applied=[];
    try{
      for(const {ws,m,handler} of batch){
        if(ws!==this.#ws)continue;
        try{
          const stamp=F.validId(m.deliveryId)?[m.deliveryId,m.type,m.from,m.id].join(':'):null;
          const seen=this.state.deliverySeen||(this.state.deliverySeen=[]);
          const valid=stamp&&seen.includes(stamp)?true:await handler(m);
          if(!valid)continue;
          if(stamp&&!seen.includes(stamp)){seen.push(stamp);if(seen.length>4096)seen.splice(0,seen.length-4096);}
          applied.push({ws,m});
        }catch{this.emit('storage-error','incoming');}
      }
      if(!applied.length)return;
      if(!await this.#persist()){
        this.emit('storage-error','incoming');
        if(applied.some(x=>x.ws===this.#ws))this.reconnect();
        return;
      }
      for(const {ws,m} of applied){
        if(ws!==this.#ws)continue;
        if(m.type==='msg'&&this.state.settings.sendReceipts&&F.validAccount(m.from)&&F.validId(m.id)&&!this.send({type:'ack',to:m.from,id:m.id}))continue;
        if(this.durable&&F.validId(m.deliveryId))this.send({type:'delivery-ack',deliveryId:m.deliveryId});
      }
    }catch{this.emit('storage-error','incoming');}
    finally{
      this.#pendingIn-=batch.length;this.#incomingActive=false;this.#scheduleIncoming();
    }
  }
  // ---------- соединение ----------
  start() {
    if (!this.#stopped) return;
    this.#stopped = false; this.#backoff = 1000; this.#endpoint=0; this.#open();
  }
  stop() {
    this.#stopped = true;
    for (const k of Object.keys(this.#timers)) clearTimeout(this.#timers[k]);
    try { this.#ws?.close(); } catch {}
    this.#ws = null; this.#lastSent.clear(); for(const w of [...this.#asks])w.res(null); this.#setConn('offline');
  }
  reconnect() { try { this.#ws?.close(); } catch {} }
  #setConn(c) { if (this.conn !== c) { this.conn = c; if (c !== 'online') this.social.reset(); this.emit('conn', c); } }

  #open() {
    if (this.#stopped) return;
    const p = this.state.profile;
    if (!p || !this.state.serverUrl) return;
    this.#setConn('connecting');
    const base=normalizeServerUrl(this.state.serverUrl);
    if (base!==this.#endpointBase) { this.#endpointBase=base; this.#endpoint=0; }
    const candidates=serverCandidates(base);
    const rotate=()=>{ this.#endpoint=(this.#endpoint+1)%candidates.length; };
    let ws, authenticated=false, rejected=false;
    try { ws = new this.WS(candidates[this.#endpoint] || base); } catch { rotate(); this.#retry(); return; }
    this.#ws = ws;
    clearTimeout(this.#timers.handshake);
    this.#timers.handshake=setTimeout(()=>{ if (this.#ws===ws && !authenticated) try { ws.close(); } catch {} },12000);
    ws.onopen = () => {
      if (this.#ws!==ws) return;
      this.#lastRx = Date.now();
      ws.send(JSON.stringify({ type: 'hello', id: p.id, name: p.name, token: p.token, device: this.device, pub: p.pub, hidden: !!this.state.settings.hideOnline, durableAck:!!this.persistState, deferredFiles:!!this.persistState&&!!this.attachmentIO, chunkedFiles:!!this.persistState&&!!this.attachmentIO, rxFrameBytes: 12*1024*1024, storyViews: this.state.settings.storyViews !== false }));
    };
    ws.onmessage = (ev) => {
      if (this.#ws!==ws) return;
      this.#lastRx = Date.now(); let m; try { m = JSON.parse(ev.data); } catch { return; }
      if (m.type==='hello-ok') { authenticated=true; clearTimeout(this.#timers.handshake); }
      else if (!authenticated && m.type==='error') { rejected=true; clearTimeout(this.#timers.handshake); }
      this.#handle(m).catch((e) => console.error('handle', m.type, e));
    };
    ws.onerror = () => {};
    ws.onclose = (ev) => {
      if (this.#ws !== ws) return;
      this.#ws = null; clearInterval(this.#timers.hb); clearInterval(this.#timers.delivery); clearTimeout(this.#timers.handshake); this.online.clear(); this.#lastSent.clear(); this.durable=this.deferred=this.chunked=false; for(const w of [...this.#asks])w.res(null);
      this.#setConn('offline');
      const code = ev?.code;
      if (code === 4001) { this.#stopped = true; this.emit('revoked'); return; }
      if (code === 4000) { this.#stopped = true; this.emit('replaced'); return; }
      if (!authenticated && !rejected) rotate();
      this.#retry();
    };
  }
  #retry() {
    if (this.#stopped) return;
    clearTimeout(this.#timers.retry);
    this.#timers.retry = setTimeout(() => this.#open(), this.#backoff);
    this.#backoff = Math.min(this.#backoff * 2, 15000);
  }
  #heartbeat() {
    clearInterval(this.#timers.hb);
    // браузер не показывает ping/pong сервера: проверяем канал сами
    this.#timers.hb = setInterval(() => {
      if (Date.now() - this.#lastRx > 75000) { try { this.#ws?.close(); } catch {} return; }
      this.send({ type: 'devices' });
    }, 25000);
  }

  send(o) {
    const ws = this.#ws;
    if (!ws || ws.readyState !== 1 || this.conn !== 'online') return false;
    if((ws.bufferedAmount||0)>12*1024*1024)return false;
    try { ws.send(JSON.stringify(o)); return true; } catch { return false; }
  }
  #sendRaw(o) { const ws = this.#ws; if (!ws || ws.readyState !== 1) return false; try { ws.send(JSON.stringify(o)); return true; } catch { return false; } }

  // ---------- ключи ----------
  pubOf(id) {
    if (id === this.me) return this.state.profile.pub || null;
    return this.state.contacts.find((c) => c.id === id)?.pub || this.stranger.get(id) || null;
  }
  async keyFor(id) {
    const pub = this.pubOf(id);
    if (!pub || !this.priv) return null;
    try { return await C.sharedKey(this.priv, pub); } catch { return null; }
  }
  async ensureKey(id) { return (await this.keyFor(id)) || ((await this.lookup(id)), await this.keyFor(id)); }
  learnPub(id, pub) {
    if (!pub || id === this.me) return;
    const c = this.state.contacts.find((x) => x.id === id);
    if (!c) { if (!this.stranger.has(id)) this.stranger.set(id, pub); return; }
    if (!c.pub) { c.pub = pub; this.changed(); }
    else if (c.pub !== pub && c.pendingPub !== pub) { c.keyChanged = true; c.pendingPub = pub; this.changed(); }
  }
  acceptNewKey(id) {
    const c = this.state.contacts.find((x) => x.id === id);
    if (c && c.pendingPub) { c.pub = c.pendingPub; c.pendingPub = ''; c.keyChanged = false; this.changed(); }
  }
  async safetyNumber(id) {
    const mine = this.state.profile.pub, theirs = this.pubOf(id);
    return mine && theirs ? C.safetyNumber(mine, theirs) : null;
  }

  lookup(id, timeoutMs = 6000) {
    id = String(id).trim().toLowerCase();
    if (this.lookups.has(id)) return this.lookups.get(id).p;
    let res; const p = new Promise((r) => { res = r; });
    this.lookups.set(id, { p, res });
    if (!this.send({ type: 'lookup', id })) { this.lookups.delete(id); return Promise.resolve(null); }
    setTimeout(() => { if (this.lookups.get(id)?.res === res) { this.lookups.delete(id); res(null); } }, timeoutMs);
    return p;
  }

  // ---------- события сервера ----------
  async #handle(m) {
    if (this.social.handle(m)) return;
    for (const w of [...this.#asks]) if (w.pred(m)) { w.res(m); return; }   // ответы на разовые запросы (вход по QR)
    switch (m.type) {
      case 'hello-ok':
        this.turn = m.turn || null; this.myDeviceId = scopedDevice(m.dev); this.#backoff = 1000;
        this.durable=!!this.persistState&&m.durableAck===true; this.deferred=this.durable&&!!this.attachmentIO&&m.deferredFiles===true; this.chunked=this.deferred&&m.chunkedFiles===true&&m.maxAttachmentBytes>=F.MAX_FILE;
        this.frameLimit=Number.isSafeInteger(m.maxFrameBytes)?Math.min(12*1024*1024,m.maxFrameBytes):6*1024*1024;
        clearInterval(this.#timers.delivery); this.#timers.delivery=setInterval(()=>this.#resendPending(),10000);
        this.social.onHello(m); this.#setConn('online'); this.#heartbeat();
        this.send({ type: 'devices' });
        this.subscribeAll();
        this.#resendPending();
        this.emit('hello', m);
        break;
      case 'error':
        if (m.code === 'id-taken') { this.#stopped = true; this.emit('revoked'); }
        this.emit('error', m.code);
        break;
      case 'presence':
        if (m.online) this.online.add(m.id); else this.online.delete(m.id);
        this.emit('presence', m.id, !!m.online);
        break;
      case 'lookup-result': {
        this.learnPub(m.id, m.pub || null);
        const l = this.lookups.get(m.id); this.lookups.delete(m.id);
        l?.res({ id: m.id, found: !!m.found, name: m.name || null, online: !!m.online, pub: m.pub || null });
        if (m.online) this.online.add(m.id);
        const contact = this.state.contacts.find(x => x.id === m.id);
        if (contact && m.found && m.name && contact.name !== m.name) { contact.name = String(m.name).slice(0, 40); this.changed(); }
        break;
      }
      case 'pubkey': this.learnPub(m.id, m.pub); break;
      case 'link-opened': this.#linkWaiter?.(true); break;
      case 'link-fail': this.#linkWaiter?.(false); break;
      case 'devices': this.devices = (m.list || []).map((d) => ({ id: d.d, name: d.name, added: d.added, seen: d.seen, online: !!d.online, current: !!d.current })); this.emit('devices', this.devices); break;
      case 'devices-changed': this.send({ type: 'devices' }); break;
      case 'revoked': this.#stopped = true; this.emit('revoked'); break;
      case 'avatar': this.emit('avatar', m.id, m.data); break;
      case 'msg': this.#receiveDurable(m,x=>this.#onMsg(x)); break;
      case 'vote': this.#receiveDurable(m,x=>this.#onVote(x)); break;
      case 'sync': this.#receiveDurable(m,x=>this.#onSync(x)); break;
      case 'accepted': case 'queued': if(this.durable)this.#accepted(m); break;
      case 'ack': this.#receiveDurable(m,x=>{this.#receipt(x); return F.validAccount(x.from)&&F.validId(x.id);}); break;
      case 'typing': {
        this.#typingOn(m.from, null, 5000); break;
      }
      case 'undelivered':
        if (['msg','sync','vote'].includes(m.kind)) this.#rejected(m);
        else if (String(m.kind || '').startsWith('call') || m.kind === 'ice') this.emit('call-undelivered', m);
        break;
      case 'call-offer': case 'call-sdp': case 'call-answer': case 'ice': case 'call-end': case 'call-reject': case 'call-taken':
        if (this.#inCount>=256) { this.reconnect(); break; }
        this.#inCount++;
        { const ws=this.#ws; this.#callIn=this.#callIn.then(async()=>{ if(this.#ws===ws) await this.#onCall(m); }).catch(()=>{}).finally(()=>this.#inCount--); }
        break;
      default: break;
    }
  }

  subscribeAll() {
    const ids = [...new Set([this.me, ...this.state.contacts.map(c => c.id)])].filter(Boolean).slice(0,1000);
    this.send({ type: 'subscribe', ids, replace: true });
    this.social.contactsChanged();
  }

  // ---------- контакты и чаты ----------
  ensureContact(id, name) {
    if (id === this.me) return;
    let c = this.state.contacts.find((x) => x.id === id);
    if (!c) {
      c = { id, name: name || id, fav: false, pub: this.stranger.get(id) || '', pendingPub: '', keyChanged: false };
      this.state.contacts.push(c); this.subscribeAll();
    } else if (name && c.name === c.id) c.name = name;
  }
  nameOf(id) {
    if (id === this.me) return 'Избранное';
    if (isGroupId(id)) return this.state.chats[id]?.title || 'Группа';
    return this.state.contacts.find((c) => c.id === id)?.name || id;
  }
  /** Чат, в котором лежит сообщение: сначала предполагаемый (автор), затем групповые. */
  #chatOfMsg(id, hint) {
    if (this.state.messages[hint]?.some((x) => x.id === id)) return hint;
    for (const [cid, list] of Object.entries(this.state.messages)) if (isGroupId(cid) && list.some((x) => x.id === id)) return cid;
    return hint;
  }
  /** «Печатает»: ключ — id собеседника или группы; who — имя автора для групп. */
  #typingOn(key, who, ms = 3500) {
    clearTimeout(this.typing.get(key)?.t);
    this.typing.set(key, { who, t: setTimeout(() => { this.typing.delete(key); this.emit('typing', key, false); }, ms) });
    this.emit('typing', key, true);
  }
  #typingOff(key) { const t = this.typing.get(key); if (t) { clearTimeout(t.t); this.typing.delete(key); this.emit('typing', key, false); } }
  /** Участники группы без меня. */
  groupOthers(gid) { return (this.state.chats[gid]?.members || []).filter((x) => x !== this.me); }
  #chat(id) { return this.state.chats[id] || (this.state.chats[id] = { unread: 0, lastTime: 0 }); }
  #list(id) { return this.state.messages[id] || (this.state.messages[id] = []); }
  #insert(chat, msg) {
    const l = this.#list(chat);
    if (l.some((x) => x.id === msg.id)) return false;
    l.push(msg); l.sort((a, b) => a.time - b.time);
    const c = this.#chat(chat); c.lastTime = Math.max(c.lastTime, msg.time);
    return true;
  }
  #setStatus(chat, id, st, onlyFrom) {
    const m = this.state.messages[chat]?.find((x) => x.id === id);
    if (!m) return;
    if (onlyFrom && m.status !== onlyFrom) return;
    if (m.status === 'delivered' && st !== 'delivered') return;
    if (m.status === st) return;
    m.status = st; this.changed();
  }

  async #onMsg(m) {
    const me = this.me; if (!me) return;
    const from = String(m.from).toLowerCase(), id = m.id; if(!F.validAccount(from)||!F.validId(id))return false;
    const key = await this.ensureKey(from); if (!key) return;
    const plain = await C.openText(key, `msg|${from}|${me}|${id}`, m.enc || ''); if (plain == null) return;
    let p; try { p = JSON.parse(plain); } catch { return; }
    const group = isGroupId(p.gid), chatId = group ? p.gid : from;if(group&&!F.validId(chatId))return false;
    const gm = group && Array.isArray(p.gm) ? p.gm.map((x) => String(x).toLowerCase()) : [];
    if (group && !gm.includes(me)) {                // меня нет в составе: сообщение игнорируем, а если меня исключили — убираем чат
      if (gm.length && this.state.chats[chatId]) { delete this.state.chats[chatId]; delete this.state.messages[chatId]; this.changed(); this.emit('group-removed', chatId); }
      return true;
    }
    this.ensureContact(from, p.name || from);
    const existing=this.state.messages[chatId]?.find(x=>x.id===id); if(existing)return !existing.fromMe&&(!group||existing.from===from);
    const logical='msg:'+from+':'+chatId+':'+id;
    if(this.state.messageSeen?.includes(logical))return true;
    const att=await this.#incomingAtt(p.att,from,chatId,id); if(p.att&&(!att||att.invalid))return false;
    const msg = { id, fromMe: false, text: p.text || '', reply: p.reply || null, time: m.ts > 0 ? m.ts : Date.now(), status: 'delivered', att };
    if (group) msg.from = from;
    if (!this.#insert(chatId, msg)) return;
    const ch = this.#chat(chatId);
    if (group) { ch.title = p.gt || ch.title || 'Группа'; ch.members = gm; }
    const reading = this.openChat === chatId && this.focused;
    if (!reading) ch.unread++;
    this.#rememberMessage(logical);this.#applyDeferred(chatId,id);if(!this.#list(chatId).includes(msg)&&!reading)ch.unread=Math.max(0,ch.unread-1);this.changed();
    this.#typingOff(from); if (group) this.#typingOff(chatId);
    if(this.#list(chatId).includes(msg))this.emit('message', chatId, msg, reading); return true;
  }
  async #onVote(m) {
    const me = this.me, from = String(m.from).toLowerCase();
    const key = await this.ensureKey(from); if (!key) return;
    const plain = await C.openText(key, `vote|${from}|${me}|${m.id}`, m.enc || ''); if (plain == null) return;
    let body; try { body = JSON.parse(plain); } catch { return; }
    if (!body) return;
    const chat = isGroupId(body.gid) ? body.gid : from;
    if (isGroupId(chat) && !this.state.chats[chat]?.members?.includes(from)) return;   // действия принимаем только от участников
    if (body.x === 'typing') { if (isGroupId(chat)) this.#typingOn(chat, this.nameOf(from)); return true; }
    // «x» — расширенные действия поверх канала голосов (реакция, правка, удаление)
    if (body.x) return this.#applyOrDefer(chat,from,m.id,body);
    if(!Number.isInteger(body.opt))return true;
    return this.#applyOrDefer(chat,from,m.id,{_legacyVote:body.opt,at:Number.isSafeInteger(m.ts)?m.ts:Date.now(),rev:String(m.deliveryId||m.id)});
  }
  async #onSync(m) {
    const me = this.me;
    if (String(m.from).toLowerCase() !== me) return;
    const key = await this.keyFor(me); if (!key) return;
    const plain = await C.openText(key, `sync|${me}|${me}|${m.id}`, m.enc || ''); if (plain == null) return;
    let p; try { p = JSON.parse(plain); } catch { return; }
    const peer = String(p.peer || '').toLowerCase(); if (!peer) return;
    if (p.k === 'act') return this.#applyOrDefer(peer,me,p.mid,p);
    if (p.k === 'vote') {
      if(!Number.isInteger(p.opt))return true;
      return this.#applyOrDefer(peer,me,p.mid,{_legacyVote:p.opt,at:Number.isSafeInteger(m.ts)?m.ts:Date.now(),rev:String(m.deliveryId||m.id)});
    } else if (p.k === 'msg') {
      const group = isGroupId(peer);
      if (peer !== me && !group) this.ensureContact(peer, this.nameOf(peer));
      const gm = group && Array.isArray(p.gm) ? p.gm.map((x) => String(x).toLowerCase()) : [];
      if (group && gm.length && !gm.includes(me)) {   // это устройство вышло из группы на другом моём устройстве
        if (this.state.chats[peer]) { delete this.state.chats[peer]; delete this.state.messages[peer]; this.changed(); this.emit('group-removed', peer); }
        return true;
      }
      if(!F.validId(p.mid)||(!group&&!F.validAccount(peer)))return false;
      const existing=this.state.messages[peer]?.find(x=>x.id===p.mid);if(existing)return existing.fromMe;
      const logical='sync:'+me+':'+peer+':'+p.mid;if(this.state.messageSeen?.includes(logical))return true;
      const att=await this.#incomingAtt(p.att,me,peer,p.mid);if(p.att&&(!att||att.invalid))return false;
      const early=(this.state.receiptEarly||[]).filter(x=>x.id===p.mid&&(peer===x.from||(group&&gm.includes(x.from))));
      this.state.receiptEarly=(this.state.receiptEarly||[]).filter(x=>!early.includes(x));
      const receivedBy=[...new Set(early.map(x=>x.from))],expected=group?gm.filter(x=>x!==me):peer===me?[]:[peer];
      const msg = { id: p.mid, fromMe: true, text: p.text || '', reply: p.reply || null, time: p.ts || Date.now(), status: peer===me||p.deliveryStatus==='delivered'||(expected.length&&expected.every(x=>receivedBy.includes(x)))?'delivered':'sent', receivedBy,acceptedBy:p.deliveryStatus?expected:receivedBy,legacyUnconfirmed:p.legacyUnconfirmed===true, att };
      const ins = this.#insert(peer, msg);
      if (group && gm.length) { const ch = this.#chat(peer); ch.title = p.gt || ch.title || 'Группа'; ch.members = gm; }
      if (ins) {this.#rememberMessage(logical);this.#applyDeferred(peer,p.mid);this.changed();}
    } else return false;
    return true;
  }

  // ---------- отправка ----------
  /** att: {kind, name, mime, data(base64)} | {kind:'contact'|'poll', extra:string} */
  sendMessage(peer, text, { reply = null, att = null, id = crypto.randomUUID(), extra = null } = {}) {
    const t = String(text || '').trim();
    if (!t && !att) return null;
    const msg = { id, fromMe: true, text: t, reply, time: Date.now(), status: 'sending', att: att ? { ...att } : null, ...(extra || {}) };
    this.#insert(peer, msg);
    const c = this.#chat(peer); c.archived = false;
    this.changed();
    this.#resend(peer, msg);
    return msg;
  }
  retry(peer, id) {
    const m = this.state.messages[peer]?.find((x) => x.id === id && x.fromMe); if (!m||m.status!=='failed') return;
    this.#deliveryRetry.clear(m);m.status = 'sending'; delete m.deliveryError; for(const k of this.#lastSent.keys())if(k.startsWith(peer+':'+id+':'))this.#lastSent.delete(k); this.changed(); this.#resend(peer, m);
  }
  persist(){return this.#persist();}
  async #incomingAtt(raw,from,chat,id) {
    if(!raw)return null;
    const att=parseAtt(raw);if(!att)return null;
    if(!F.FILE_KINDS.has(att.kind))return att;
    const storageId=from+':'+chat+':'+id;
    if(att.remoteSha256)return {...att,storageId};
    if(!att.data)return {...att,size:0,has:false};
    if(!this.attachmentIO)return att;
    try{
      const bytes=C.fromB64(att.data);
      if(bytes.length<1||bytes.length>F.LEGACY)return null;
      const result=await this.attachmentIO.stage({id:storageId,bytes,kind:att.kind,name:att.name,mime:att.mime,size:bytes.length});
      if(result?.size!==bytes.length||!F.shaValid(result.sha256))return null;
      return {kind:att.kind,name:att.name,mime:att.mime,size:result.size,sha256:result.sha256,storageId,has:true};
    }catch{return null;}
  }
  async sendAttachment(peer,{kind,name,mime,blob},{text='',reply=null}={}) {
    if(!this.attachmentIO||!this.persistState)throw Error('storage-unavailable');
    if(!F.FILE_KINDS.has(kind)||!(blob instanceof Blob)||blob.size<1||blob.size>F.MAX_FILE)throw Error('bad-file');
    if(kind==='photo'&&blob.size>F.LEGACY)kind='file';
    const id=crypto.randomUUID(),token=this.state.profile?.token;
    name=F.cleanName(name);mime=F.cleanMime(mime);
    const staged=await this.attachmentIO.stage({id,bytes:blob,kind,name,mime,size:blob.size});
    if(staged?.size!==blob.size||!F.shaValid(staged.sha256)||token!==this.state.profile?.token)throw Error('storage');
    const msg={id,fromMe:true,text:String(text||'').trim(),reply,time:Date.now(),status:'sending',att:{kind,name,mime,size:staged.size,sha256:staged.sha256,storageId:id,has:true}};
    this.#insert(peer,msg);this.#chat(peer).archived=false;
    if(!await this.#persist()){this.state.messages[peer]=this.#list(peer).filter(x=>x!==msg);this.changed();throw Error('storage');}
    this.changed();this.#resend(peer,msg);return msg;
  }
  async attachmentBlob(peer,id){
    const a=this.state.messages[peer]?.find(x=>x.id===id)?.att;if(!a||!F.FILE_KINDS.has(a.kind))return null;
    if(a.data){try{return new Blob([C.fromB64(a.data)],{type:a.mime});}catch{return null;}}
    if(!a.has)return null;
    try{return await this.attachmentIO?.getBlob(a.storageId||id,a.mime)||null;}catch{return null;}
  }
  async #chunkRequest(type,peer,id,fields={},download=false){
    const rid=crypto.randomUUID();
    return this.#ask({type,[download?'from':'to']:peer,id,rid,...fields},m=>m.type==='large-result'&&m.request===type&&m.rid===rid&&m.id===id&&m.peer===peer,30000);
  }
  async downloadAttachment(peer,id){
    const msg=this.state.messages[peer]?.find(x=>x.id===id),a=msg?.att,me=this.me;
    if(!a?.remoteSha256||a.has||!this.attachmentIO||!F.validId(id))return false;
    const storageId=a.storageId||((msg.fromMe?me:msg.from||peer)+':'+peer+':'+id);
    if(this.#downloads.has(storageId))return false;
    if(this.#downloads.size>=1){this.emit('attachment-download',{peer,id,status:'failed',received:0,total:a.size,error:'busy'});return false;}
    const from=msg.fromMe?me:msg.from||peer,wireId=msg.fromMe?'s-'+id:id,chunked=a.size>F.LEGACY;
    const token=this.state.profile?.token, ws=this.#ws;
    const current=()=>this.state.profile?.token===token&&this.state.messages[peer]?.includes(msg)&&msg.att===a;
    const progress=(status,received,error)=>this.emit('attachment-download',{peer,id,status,received,total:a.size,error});
    this.#downloads.add(storageId);let received=0;
    try{
      if(!F.validAccount(from)||!F.validId(wireId)||this.conn!=='online'||(!chunked&&!this.deferred)||(chunked&&!this.chunked))throw Error('network');
      const key=await this.ensureKey(from);if(!key)throw Error('key');
      progress('downloading',0);
      if(chunked){
        const count=F.partCount(a.size);
        for(let i=0;i<count;i++){
          if(!current()||ws!==this.#ws)throw Error('network');
          const len=F.partLength(a.size,i);
          if(!await this.attachmentIO.hasChunk?.(storageId,i,len)){
            const r=await this.#chunkRequest('large-get',from,wireId,{index:i},true);
            if(!r||r.reason)throw Error(r?.reason||'network');
            const b=r.index===i&&r.total===count?await F.openPart(key,from,me,wireId,a.size,i,r.enc):null;
            if(!b)throw Error('integrity');
            if(!current())throw Error('cancelled');
            await this.attachmentIO.writeChunk(storageId,i,b);
          }
          received+=len;progress('downloading',received);await F.pause(130);
        }
        if(!await this.attachmentIO.commit(storageId,{size:a.size,sha256:a.remoteSha256,kind:a.kind,name:a.name,mime:a.mime}))throw Error('integrity');
      }else{
        if(msg.fromMe)throw Error('unavailable');
        const rid=crypto.randomUUID();
        const r=await this.#ask({type:'file-get',from,id:wireId,rid},m=>m.type==='file-result'&&m.rid===rid&&m.id===wireId&&m.from===from,150000);
        if(!r||r.reason)throw Error(r?.reason||'network');
        const plain=await C.openText(key,`msg|${from}|${me}|${id}`,r.enc);if(!plain)throw Error('integrity');
        const body=JSON.parse(plain),raw=body.att;
        if((body.gid||'')!==(isGroupId(peer)?peer:'')||!F.sameFile(a,raw)||typeof raw.data!=='string'||raw.data.length>4*Math.ceil(F.LEGACY/3))throw Error('integrity');
        const bytes=C.fromB64(raw.data);
        if(bytes.length!==a.size||await F.sha256(bytes)!==a.remoteSha256)throw Error('integrity');
        if(!current())throw Error('cancelled');
        const res=await this.attachmentIO.stage({id:storageId,bytes,kind:a.kind,name:a.name,mime:a.mime,size:a.size});
        if(res?.size!==a.size||res.sha256!==a.remoteSha256)throw Error('integrity');
      }
      if(!current())throw Error('cancelled');
      msg.att={...a,has:true,storageId,sha256:a.remoteSha256};
      if(!await this.#persist()){msg.att=a;throw Error('storage');}
      this.changed();progress('ready',a.size);return true;
    }catch(e){
      const reason=String(e?.message||'network');
      if(reason==='integrity')await this.attachmentIO.discard(storageId).catch(()=>{});
      progress('failed',received,reason);return false;
    }finally{this.#downloads.delete(storageId);}
  }
  #rememberMessage(key){const seen=this.state.messageSeen||(this.state.messageSeen=[]);if(!seen.includes(key)){seen.push(key);if(seen.length>4096)seen.splice(0,seen.length-4096);}}
  #deliveryLists(){return [...Object.entries(this.state.messages),...(this.state.deliveryDetached||[]).map(x=>[x.peer,[x.msg]])];}
  #deliveryPeers(peer,m){return m.deliveryPeers|| (isGroupId(peer)?[...new Set(m.rcpt||m.gm||this.state.chats[peer]?.members||[])].filter(x=>x!==this.me):peer===this.me?[]:[peer]);}
  #lookupDelivery(m){
    if(!F.validId(m.id)||!F.validAccount(m.to))return null;
    for(const [peer,list] of this.#deliveryLists()){
      const sync=m.kind==='sync';
      const msg=list.find(x=>x.fromMe&&(sync?'s-'+x.id===m.id:x.id===m.id));
      if(msg&&(sync?m.to===this.me:this.#deliveryPeers(peer,msg).includes(m.to)))return {peer,msg,sync};
    }return null;
  }
  #updateDelivery(peer,msg){
    const peers=this.#deliveryPeers(peer,msg);
    if(peers.every(x=>(msg.acceptedBy||[]).includes(x))){
      if(peers.length&&msg.status!=='delivered')msg.status=peers.every(x=>(msg.receivedBy||[]).includes(x))?'delivered':'sent';
      else if(!peers.length)msg.status='delivered';
      delete msg.deliveryError;
    }
    if(msg.status!=='sending'&&!msg.pendingSync&&msg.status!=='failed'&&this.state.deliveryDetached)this.state.deliveryDetached=this.state.deliveryDetached.filter(x=>x.msg!==msg);
    this.changed();
  }
  #accepted(m){
    if(m.opId&&this.#acceptOp(m))return;
    if(!['msg','sync'].includes(m.kind))return;
    const d=this.#lookupDelivery(m);if(!d)return;
    const {peer,msg,sync}=d;
    this.#lastSent.delete(peer+':'+msg.id+':'+m.kind+':'+m.to);
    this.#deliveryRetry.clear(msg,m.kind+':'+m.to);
    if(sync){msg.pendingSync=false;delete msg.syncError;}
    else msg.acceptedBy=[...new Set([...(msg.acceptedBy||[]),m.to])];
    this.#updateDelivery(peer,msg);
    if(msg.pendingSync&&msg.status!=='failed')this.#resend(peer,msg);
  }
  #rejected(m){
    if(m.opId&&this.#rejectOp(m))return;
    const d=this.#lookupDelivery(m);if(!d)return;
    const {peer,msg,sync}=d,reason=String(m.reason||'undelivered');
    if(sync){
      if(!msg.pendingSync)return;
      msg.syncError=reason;
      if(F.retryableReason(reason))this.#deliveryRetry.defer(msg,'sync:'+m.to);
      else{this.#deliveryRetry.clear(msg,'sync:'+m.to);msg.pendingSync=false;}
    }else if(msg.status==='sending'&&!msg.acceptedBy?.includes(m.to)){
      msg.deliveryError=reason;
      if(F.retryableReason(reason))this.#deliveryRetry.defer(msg,'msg:'+m.to);
      else{this.#deliveryRetry.clear(msg,'msg:'+m.to);msg.status='failed';}
    }else return;
    this.changed();
  }
  #receipt(m){
    const d=this.#lookupDelivery({id:m.id,to:m.from,kind:'msg'});
    if(!d){if(F.validAccount(m.from)&&F.validId(m.id)){const q=this.state.receiptEarly||(this.state.receiptEarly=[]);if(!q.some(x=>x.id===m.id&&x.from===m.from)){q.push({id:m.id,from:m.from});if(q.length>1024)q.splice(0,q.length-1024);this.changed();}}return;}
    const {peer,msg}=d;
    this.#deliveryRetry.clear(msg,'msg:'+m.from);
    msg.receivedBy=[...new Set([...(msg.receivedBy||[]),m.from])];
    msg.acceptedBy=[...new Set([...(msg.acceptedBy||[]),m.from])];
    this.#updateDelivery(peer,msg);
  }
  #resendPending(){
    for(const [peer,list] of this.#deliveryLists())for(const m of list)
      if(m.fromMe&&m.status!=='failed'&&(m.status==='sending'||m.pendingSync))this.#resend(peer,m);
    this.#drainOps();
  }
  #payload(m, data, remote=false){
    const payload={text:m.text,reply:m.reply||'',name:this.state.profile.name};
    if(m.att)payload.att=F.FILE_KINDS.has(m.att.kind)?
      (remote?F.manifestAtt(m.att):{kind:m.att.kind,name:m.att.name,mime:m.att.mime,data}):
      {kind:m.att.kind,extra:m.att.extra||''};
    return payload;
  }
  async #uploadLarge(to,id,type,key,manifest,att,ws,current){
    const me=this.me,enc=await C.sealText(key,`${type}|${me}|${to}|${id}`,JSON.stringify(manifest));
    if(enc.length>32768)throw Error('bad-file');
    const begin=await this.#chunkRequest('large-begin',to,id,{size:att.size,manifest:enc});
    if(!begin||begin.reason)throw Error(begin?.reason||'network');
    if(begin.skip&&type==='sync')return 'skipped';
    const count=F.partCount(att.size);if(!Number.isSafeInteger(begin.next)||begin.next<0||begin.next>count)throw Error('integrity');
    for(let i=begin.next;i<count;i++){
      if(!current()||ws!==this.#ws)throw Error('network');
      const b=await this.attachmentIO.read(att.storageId,i*F.CHUNK,F.partLength(att.size,i));
      const part=await F.sealPart(key,me,to,id,att.size,i,b);
      if(!current()||ws!==this.#ws)throw Error('network');
      const r=await this.#chunkRequest('large-put',to,id,{index:i,enc:part});
      if(!r||r.reason)throw Error(r?.reason||'network');
      if(r.next!==i+1)throw Error('integrity');await F.pause(130);
    }
    const finish=await this.#chunkRequest('large-finish',to,id);
    if(!finish||finish.reason)throw Error(finish?.reason||'network');
    if(!finish.done||finish.next!==count)throw Error('integrity');
    if(!current()||ws!==this.#ws)throw Error('network');
    if(!this.send({type,to,id,enc,largeFile:true}))throw Error('network');
  }
  async #resend(peer,m){
    const scope=peer+':'+m.id;
    if(this.#sending.has(scope)||this.#sending.size>=8)return;
    // Deferred routes do not occupy send slots or rewrite durable history each tick.
    const remaining=this.#deliveryPeers(peer,m).filter(x=>!m.acceptedBy?.includes(x));
    if(remaining.length&&!remaining.some(to=>this.#deliveryRetry.allowed(m,'msg:'+to)))return;
    if(!remaining.length&&m.pendingSync===true&&!this.#deliveryRetry.allowed(m,'sync:'+this.me))return;
    this.#sending.add(scope);
    const me=this.me,token=this.state.profile?.token,ws=this.#ws;
    // Group leave messages can be locally removed immediately; don't stop the
    // initial in-memory send. Other queued messages must still exist.
    const current=()=>this.state.profile?.token===token&&(this.state.messages[peer]?.includes(m)||this.state.deliveryDetached?.some(x=>x.peer===peer&&x.msg===m))&&m.status!=='failed';
    let fileLock=false,failedRoute=null;
    try{
      if(!m.deliveryPeers)m.deliveryPeers=this.#deliveryPeers(peer,m);
      if(isGroupId(peer)&&!m.deliveryGroup){const ch=this.state.chats[peer];if(m.gm||ch?.members)m.deliveryGroup={members:[...(m.gm||ch.members)],title:m.gt??ch?.title??''};}
      if(m.pendingSync===undefined)m.pendingSync=true;
      if(!await this.#persist()){m.deliveryError='storage';this.changed();return;}
      if(this.conn!=='online'||ws!==this.#ws)return;
      const group=isGroupId(peer),ch=this.state.chats[peer];
      const members=m.deliveryGroup?.members||m.gm||ch?.members,title=m.deliveryGroup?.title??m.gt??ch?.title??'';
      if(group&&!members)throw Error('unknown-account');
      const att=m.att,isFile=!!att&&F.FILE_KINDS.has(att.kind),large=isFile&&att.size>F.LEGACY;
      if(isFile){if(this.largeBusy)return;this.largeBusy=true;fileLock=true;}
      if(large){
        if(!this.chunked)throw Error('update-required');
        if(!this.attachmentIO||!F.manifestAtt(att))throw Error('bad-file');
      }
      let data=att?.data;
      if(isFile&&!large&&!data){
        const b=await this.attachmentBlob(peer,m.id);if(!b||b.size>F.LEGACY)throw Error('bad-file');
        data=C.toB64(new Uint8Array(await b.arrayBuffer()));
      }
      const payload=this.#payload(m,data,large),meta=F.manifestAtt(att);
      if(group)Object.assign(payload,{gid:peer,gt:title,gm:members});
      const sendRoute=async(to,id,type,body)=>{
        const route=scope+':'+type+':'+to, now=Date.now(),retryKey=type+':'+to;
        if(!this.#deliveryRetry.allowed(m,retryKey)||(this.durable&&now-(this.#lastSent.get(route)||0)<30000))return;
        failedRoute={type,to,retryKey};
        const k=await this.ensureKey(to);if(!k)throw Error('network');
        if(ws!==this.#ws||!current())throw Error('network');
        if(large){const r=await this.#uploadLarge(to,id,type,k,body,att,ws,current);if(r==='skipped'){m.pendingSync=false;this.changed();return;}}
        else {
          const aad=`${type}|${me}|${to}|${id}`,enc=await C.sealText(k,aad,JSON.stringify(body));
          const packet={type,to,id,enc};
          if(type==='msg'&&this.deferred&&meta){
            const deferredEnc=await C.sealText(k,aad,JSON.stringify({...body,att:meta}));
            if(deferredEnc.length<=32768&&enc.length+deferredEnc.length+1024<=this.frameLimit)packet.deferredEnc=deferredEnc;
          }
          if(JSON.stringify(packet).length+1024>this.frameLimit)throw Error('update-required');
          if(!this.send(packet))throw Error('network');
        }
        if(this.#lastSent.size>=1024)this.#lastSent.delete(this.#lastSent.keys().next().value);
        this.#lastSent.set(route,Date.now());
        if(!this.durable){if(type==='sync')m.pendingSync=false;else{m.acceptedBy=[...new Set([...(m.acceptedBy||[]),to])];m.legacyUnconfirmed=true;}}
        failedRoute=null;
      };
      for(const to of m.deliveryPeers.filter(x=>!m.acceptedBy?.includes(x)))await sendRoute(to,m.id,'msg',payload);
      if(m.pendingSync&&(!this.durable||m.deliveryPeers.every(x=>m.acceptedBy?.includes(x)))) {
        const sid='s-'+m.id;
        if(F.validId(sid))await sendRoute(me,sid,'sync',{...payload,k:'msg',peer,mid:m.id,ts:m.time,deliveryStatus:m.status==='delivered'?'delivered':'sent',legacyUnconfirmed:!!m.legacyUnconfirmed});
        else{m.pendingSync=false;m.syncError='bad-id';}
      }
      this.#updateDelivery(peer,m);await this.#persist();
    }catch(e){
      if(!current())return;
      const reason=String(e?.message||'network'),retryable=F.retryableReason(reason);
      if(failedRoute?.type==='sync'){
        if(!m.pendingSync)return; // acceptance arrived while upload was unwinding
        m.syncError=reason;
        if(retryable)this.#deliveryRetry.defer(m,failedRoute.retryKey);else m.pendingSync=false;
      }else{
        if(m.status!=='sending'||(failedRoute&&m.acceptedBy?.includes(failedRoute.to)))return;
        m.deliveryError=reason;
        if(retryable&&failedRoute)this.#deliveryRetry.defer(m,failedRoute.retryKey);
        if(!retryable)m.status='failed';
      }
      this.changed();
    }finally{this.#sending.delete(scope);if(fileLock)this.largeBusy=false;}
  }
  #applyOrDefer(chat,who,mid,body){
    if(!F.validId(mid)||!F.validAccount(who))return false;
    const target=this.state.messages[chat]?.find(x=>x.id===mid);
    if(target||body.x==='tag'){
      if(Number.isInteger(body._legacyVote))applyVote(target,who,body._legacyVote,body.at||Date.now(),body.rev||"legacy");else this.#applyAction(chat,who,mid,body);
      this.changed();return true;
    }
    const q=this.state.deferredActions||(this.state.deferredActions=[]);
    if(q.length>=256)return false;
    if(JSON.stringify(body).length>32768)return false;
    const record={chat,who,mid,body};if(!q.some(x=>JSON.stringify(x)===JSON.stringify(record)))q.push(record);
    this.changed();return true;
  }
  #applyDeferred(chat,mid){const q=this.state.deferredActions||[];const ordered=q.filter(x=>x.chat===chat&&x.mid===mid);this.state.deferredActions=q.filter(x=>x.chat!==chat||x.mid!==mid);for(const x of ordered)this.#applyOrDefer(chat,x.who,mid,x.body);}
  /** Реакция, правка или удаление. who — кто совершил действие, chat — где лежит сообщение. */
  #applyAction(chat, who, mid, b) {
    if (b.x === 'tag') {   // метка участника группы: каждый задаёт только свою
      const ch = this.state.chats[chat];
      if (!ch || !isGroupId(chat) || !ch.members?.includes(who)) return;
      const t = String(b.t || '').trim().slice(0, 20);
      ch.tags = { ...(ch.tags || {}) }; if (t) ch.tags[who] = t; else delete ch.tags[who];
      this.changed(); return;
    }
    const list = this.state.messages[chat]; const msg = list?.find((x) => x.id === mid); if (!msg) return;
    const mine = who === this.me;
    if ((b.x === 'edit' || b.x === 'del') && !msg.fromMe && msg.from && msg.from !== who) return;   // в группе править и удалять можно только своё
    if (b.x === 'react') {
      const r = { ...(msg.reacts || {}) };
      if (b.e) r[who] = String(b.e); else delete r[who];
      msg.reacts = r;
    } else if (b.x === 'edit') {
      if (msg.fromMe !== mine) return;   // править можно только своё
      msg.text = String(b.text || ''); msg.edited = true;
    } else if (b.x === 'poll-ballot') {
      if (!readPoll(msg)) return false;
      if (changePoll(msg, o => applyBallot(o, who, b.ids, b.at, b.rev))) this.changed();
      return true; // duplicate/older operation is terminal and idempotent
    } else if (b.x === 'poll-option') {
      if (!readPoll(msg)) return false;
      if (changePoll(msg, o => applyProposal(o, who, b.id, b.label, b.at))) this.changed();
      return true;
    } else if (b.x === 'rsvp') {
      applyRsvp(msg, who, String(b.a || ''));
    } else if (b.x === 'pin') {
      const ch = this.#chat(chat);
      if (b.on === false) { if (ch.pinMsg === mid) delete ch.pinMsg; } else ch.pinMsg = mid;
    } else if (b.x === 'del') {
      if (msg.fromMe !== mine) return;
      this.state.messages[chat] = list.filter((x) => x.id !== mid);
    } else return;
    this.changed();
  }
  #ops(){return this.state.deliveryOps||(this.state.deliveryOps=[]);}
  retryOperation(opId){const o=this.#ops().find(x=>x.opId===opId);if(!o||!o.failed)return false;this.#deliveryRetry.clear(o);o.failed=false;delete o.error;this.#lastSent.delete('op:'+opId);this.changed();this.#drainOps();return true;}
  async #queueOperation(chat,mid,body,syncKind='act'){
    if(!F.validId(mid))return false;
    const me=this.me,targets=isGroupId(chat)?this.groupOthers(chat):chat===me?[]:[chat],ops=this.#ops();
    if(ops.length+targets.length+1>256){this.emit('storage-error','operation-queue-full');return false;}
    for(const to of targets){const o={opId:crypto.randomUUID(),type:'vote',to,id:mid,body:isGroupId(chat)?{...body,gid:chat}:body};ops.push(o);}
    const sid=crypto.randomUUID();ops.push({opId:crypto.randomUUID(),type:'sync',to:me,id:sid,body:{...body,k:syncKind,peer:chat,mid}});
    this.changed();if(!await this.#persist()){this.emit('storage-error','operation');return false;}
    this.#drainOps();return true;
  }
  #acceptOp(m){
    const ops=this.#ops(),i=ops.findIndex(x=>x.opId===m.opId&&x.type===m.kind&&x.to===m.to&&x.id===m.id);
    if(i<0)return false;
    this.#deliveryRetry.clear(ops[i]);ops.splice(i,1);this.#lastSent.delete('op:'+m.opId);this.changed();return true;
  }
  #rejectOp(m){
    const op=this.#ops().find(x=>x.opId===m.opId&&x.type===m.kind&&x.id===m.id&&x.to===m.to);
    if(!op)return false;
    if(op.failed)return true;
    op.error=String(m.reason||'undelivered');op.failed=!F.retryableReason(op.error);
    if(op.failed)this.#deliveryRetry.clear(op);else this.#deliveryRetry.defer(op,'op');this.changed();
    if(op.failed)this.emit('operation-error',op.error);return true;
  }
  async #drainOps(){
    if(this.drainingOps||this.conn!=='online')return;this.drainingOps=true;
    const ws=this.#ws,me=this.me;
    try{
      if(!await this.#persist())return;
      let sent=0;
      for(const o of [...this.#ops()]){
        if(ws!==this.#ws||me!==this.me||sent>=16)return;
        if(o.failed||!this.#deliveryRetry.allowed(o,'op')||Date.now()-(this.#lastSent.get('op:'+o.opId)||0)<30000)continue;
        const key=await this.ensureKey(o.to);if(!key)continue;
        if(ws!==this.#ws||!this.#ops().includes(o))return;
        const enc=await C.sealText(key,`${o.type}|${me}|${o.to}|${o.id}`,JSON.stringify(o.body));
        if(!this.send({type:o.type,to:o.to,id:o.id,opId:o.opId,enc}))return;
        this.#lastSent.set('op:'+o.opId,Date.now());sent++;
        if(!this.durable)this.#acceptOp({opId:o.opId,kind:o.type,to:o.to,id:o.id});
      }
    }finally{this.drainingOps=false;}
  }
  async #sendAction(chat,mid,body){return this.#queueOperation(chat,mid,body);}
  /** Служебное сообщение каждому участнику группы по каналу vote (действия, голоса, «печатает»). */
  async #groupVote(gid, id, body) {
    const me = this.me;
    for (const to of this.groupOthers(gid)) {
      const key = await this.ensureKey(to); if (!key) continue;
      const vid = id || crypto.randomUUID();
      this.send({ type: 'vote', to, id: vid, enc: await C.sealText(key, `vote|${me}|${to}|${vid}`, JSON.stringify(body)) });
    }
  }
  react(chat, mid, emoji) {
    const cur = this.state.messages[chat]?.find((x) => x.id === mid)?.reacts?.[this.me];
    const body = { x: 'react', e: cur === emoji ? '' : emoji };
    this.#applyAction(chat, this.me, mid, body); return this.#sendAction(chat, mid, body);
  }
  editMessage(chat, mid, text) {
    const t = String(text || '').trim(); if (!t) return;
    const body = { x: 'edit', text: t };
    this.#applyAction(chat, this.me, mid, body); return this.#sendAction(chat, mid, body);
  }
  pinMessage(chat, mid, on) {
    const body = { x: 'pin', on: !!on };
    this.#applyAction(chat, this.me, mid, body); return this.#sendAction(chat, mid, body);
  }
  deleteForEveryone(chat, mid) {
    const msg=this.state.messages[chat]?.find(x=>x.id===mid);
    if(!msg?.fromMe||msg.status==='failed'||msg.status==='sending')return false;
    const body = { x: 'del' };
    this.#applyAction(chat, this.me, mid, body); return this.#sendAction(chat, mid, body);
  }
  /** Ответ на событие: yes | maybe | no; повторное нажатие снимает ответ. */
  rsvp(chat, mid, answer) {
    const msg = this.state.messages[chat]?.find((x) => x.id === mid); if (!msg?.att || msg.att.kind !== 'event') return;
    let cur = ''; try { cur = JSON.parse(msg.att.extra).rsvp?.[this.me] || ''; } catch {}
    const body = { x: 'rsvp', a: cur === answer ? '' : answer };
    this.#applyAction(chat, this.me, mid, body); return this.#sendAction(chat, mid, body);
  }
  /** Моя метка в группе (видна всем участникам рядом с именем). */
  setMyTag(gid, tag) {
    const body = { x: 'tag', t: String(tag || '').trim().slice(0, 20) };
    this.#applyAction(gid, this.me, crypto.randomUUID(), body); return this.#sendAction(gid, crypto.randomUUID(), body);
  }
  votePoll(chat, mid, ids) {
    const msg = this.state.messages[chat]?.find(x=>x.id===mid), o=readPoll(msg), now=Date.now();
    if (!o || closed(o,now) || !Array.isArray(ids) || ids.some(id=>!getOptions(o).some(x=>x.id===id))) return false;
    const prior=ballot(o,this.me), cfg=pollConfig(o);
    if ((!cfg.changing&&prior.size)||(prior.size===ids.length&&ids.every(id=>prior.has(id)))) return false;
    if(!isExtended(o)){const id=ids.length===1?ids[0]:'';if(!/^o_\d+$/.test(id))return false;this.vote(chat,mid,Number(id.slice(2)));return true;}
    const body={x:'poll-ballot',ids:[...ids].sort(),at:now,rev:crypto.randomUUID()};
    if(!applyBallot(o,this.me,body.ids,body.at,body.rev))return false;
    this.#applyAction(chat,this.me,mid,body);this.#sendAction(chat,mid,body);return true;
  }
  proposePollOption(chat,mid,label){
    const msg=this.state.messages[chat]?.find(x=>x.id===mid),o=readPoll(msg),now=Date.now(),value=String(label).trim();
    if(!o||closed(o,now)||getOptions(o).length>=12||getOptions(o).some(x=>x.label.trim().toLowerCase()===value.toLowerCase()))return false;
    const body={x:'poll-option',id:'n_'+crypto.randomUUID(),label:value,at:now};
    if(!applyProposal(o,this.me,body.id,body.label,body.at))return false;
    this.#applyAction(chat,this.me,mid,body);this.#sendAction(chat,mid,body);return true;
  }
  async vote(chat,msgId,opt){
    const msg=this.state.messages[chat]?.find(x=>x.id===msgId);if(!msg||!applyVote(msg,this.me,opt))return false;
    this.changed();return this.#queueOperation(chat,msgId,{opt},'vote');
  }
  sendTyping(peer) {
    if (peer === this.me) return;
    if (isGroupId(peer)) {
      const now = Date.now(); if (now - (this.lastGroupTyping || 0) < 2500) return;
      this.lastGroupTyping = now; this.#groupVote(peer, null, { x: 'typing', gid: peer }); return;
    }
    this.send({ type: 'typing', to: peer });
  }

  // ---------- группы ----------
  /** Создаёт группу и отправляет первое сообщение (по нему группа появляется у участников). Возвращает id или null. */
  createGroup(title, memberIds) {
    const me = this.me, name = String(title || '').trim().slice(0, 40);
    const members = [...new Set([...(memberIds || []).map((x) => String(x).toLowerCase()), me])];
    if (!name || members.length < 2) return null;
    const gid = 'g-' + crypto.randomUUID().replace(/-/g, '').slice(0, 10);
    this.state.chats[gid] = { unread: 0, lastTime: Date.now(), title: name, members };
    this.sendMessage(gid, `Группа «${name}» создана`);
    return gid;
  }
  /** Добавить участников. Уведомление получают старые и новые участники. */
  addGroupMembers(gid, ids) {
    const ch = this.state.chats[gid]; if (!ch) return false;
    const add = [...new Set(ids.map((x) => String(x).toLowerCase()))].filter((x) => !ch.members.includes(x));
    if (!add.length) return false;
    ch.members = [...ch.members, ...add];
    this.sendMessage(gid, `${this.state.profile.name} добавил(а): ${add.map((x) => this.nameOf(x)).join(', ')}`);
    return true;
  }
  /** Убрать участника. Уведомление получают все, включая удаляемого (увидев себя вне состава, он удалит чат). */
  removeGroupMember(gid, id) {
    const ch = this.state.chats[gid]; if (!ch || !ch.members.includes(id) || id === this.me) return false;
    const old = ch.members;
    ch.members = old.filter((x) => x !== id);
    this.sendMessage(gid, `${this.state.profile.name} удалил(а): ${this.nameOf(id)}`, { extra: { rcpt: old } });
    return true;
  }
  /** Выйти из группы: уведомляем остальных и удаляем чат у себя. false — нет соединения (выход нельзя потерять). */
  leaveGroup(gid) {
    const ch = this.state.chats[gid]; if (!ch) return false;
    if (this.conn !== 'online') return false;
    const gm = ch.members.filter((x) => x !== this.me);
    const leave=this.sendMessage(gid, `${this.state.profile.name} вышел(а) из группы`, { extra: { gm, gt: ch.title, rcpt: ch.members } });
    if(leave)(this.state.deliveryDetached||=([])).push({peer:gid,msg:leave});
    delete this.state.chats[gid]; delete this.state.messages[gid]; this.changed();
    return true;
  }
  markRead(peer) { const c = this.state.chats[peer]; if (c && c.unread) { c.unread = 0; this.changed(); } }
  deleteMessage(chat, id) { this.state.messages[chat] = this.#list(chat).filter((m) => m.id !== id); this.changed(); }
  clearChat(chat) { delete this.state.messages[chat]; this.changed(); }
  deleteChat(chat) { delete this.state.messages[chat]; delete this.state.chats[chat]; this.changed(); }

  // ---------- звонки ----------
  /** Тип и адресат открыты (для маршрутизации), тело зашифровано — как в Android. */
  sendCall(o) {
    const me = this.me, socket=this.#ws, born=Date.now();
    if (this.conn !== 'online' || !me || this.#outCount>=256) return Promise.resolve(false);
    this.#outCount++;
    const payload={...o};
    const work=this.#callOut.then(async()=>{
      if (this.#ws!==socket || this.me!==me || this.conn!=='online' || Date.now()-born>30000) return false;
      const { type,to,...rest }=payload;
      const key=await this.ensureKey(to); if (!key || this.#ws!==socket || this.me!==me || Date.now()-born>30000) return false;
      const body={...rest,t:Date.now()};
      const enc=await C.sealText(key,`call-${type}|${me}|${to}|`,JSON.stringify(body));
      if (this.#ws!==socket || this.me!==me) return false;
      return this.send(callEnvelope(type,to,body,enc));
    }).catch(()=>false).finally(()=>this.#outCount--);
    this.#callOut=work; return work;
  }
  async #onCall(m) {
    const me=this.me, from=String(m.from).toLowerCase(), socket=this.#ws;
    const key=await this.ensureKey(from); if(!key || this.#ws!==socket || this.me!==me) return;
    const plain=await C.openText(key,`call-${m.type}|${from}|${me}|`,m.enc||''); if(plain==null || this.#ws!==socket || this.me!==me) return;
    let body; try { body=JSON.parse(plain); } catch { return; }
    if (!validRoutingBody(body,m)) return;
    if ((m.type==='call-offer'||body.cid) && (!Number.isFinite(Number(body.t)) || Math.abs(Date.now()-Number(body.t||0))>180000)) return;
    if (body.toDevice && this.myDeviceId && body.toDevice!==this.myDeviceId) return;
    this.emit('call-signal',{...body,type:m.type,from,to:me,fromDevice:scopedDevice(m.fromDevice)});
  }

  // ---------- устройства / профиль ----------
  /** Пакет для нового устройства: ключ аккаунта, имя и контакты. Запечатывается кодом, сервер его прочитать не может. */
  async #linkBlob(lk) {
    const p = this.state.profile;
    const blob = JSON.stringify({ priv: p.priv, pub: p.pub, name: p.name, bio: p.bio || '', contacts: this.state.contacts.map((c) => ({ id: c.id, name: c.name, fav: !!c.fav, pub: c.pub || '' })) });
    return C.sealText(lk.key, 'bag-link', blob);
  }
  /** Код для подключения другого устройства (Android или ПК); действует 10 минут. null — не удалось. */
  async createLinkCode() {
    const code = C.newLinkCode(), lk = await C.linkKeys(code);
    const sealed = await this.#linkBlob(lk);
    const ok = new Promise((res) => { this.#linkWaiter = res; setTimeout(() => res(false), 6000); });
    if (!this.send({ type: 'link-open', lid: lk.lid, blob: sealed })) { this.#linkWaiter = null; return null; }
    const r = await ok; this.#linkWaiter = null;
    return r ? code : null;
  }
  /** Разовый запрос с ожиданием ответа; null — не дождались или нет связи. */
  #ask(msg, pred, ms = 6000) {
    return new Promise((res) => {
      const w = { pred, res: (m) => { clearTimeout(t); this.#asks.delete(w); res(m); } };
      const t = setTimeout(() => { this.#asks.delete(w); res(null); }, ms);
      this.#asks.add(w);
      if (!this.send(msg)) { clearTimeout(t); this.#asks.delete(w); res(null); }
    });
  }
  /** Anonymous GIF provider key authorized by the authenticated BAG server.
   * Never store it in desktop state or include it in a message. */
  async managedKlipyKey() {
    if(this.conn!=='online')return null;
    const token=this.state.profile?.token,rid=crypto.randomUUID();
    const r=await this.#ask({type:'klipy-key-get',rid},m=>m.type==='klipy-key-result'&&m.rid===rid);
    return this.conn==='online'&&this.state.profile?.token===token&&typeof r?.key==='string'&&/^[A-Za-z0-9_-]{8,200}$/.test(r.key)?r.key:null;
  }
  /** Какое устройство показывает этот QR-код входа: { found, device, ip, ttl } (null — нет ответа сервера). */
  async qrPeek(code) {
    const lk = await C.linkKeys(code);
    const r = await this.#ask({ type: 'link-peek', lid: lk.lid }, (m) => m.type === 'link-peek-result' && m.lid === lk.lid);
    return r ? { found: !!r.found, device: r.device || '', ip: r.ip || '', ttl: r.ttl || 0 } : null;
  }
  /** Подтвердить вход нового устройства по его QR-коду: { ok: true } или { ok: false, code }. */
  async qrApprove(code) {
    const lk = await C.linkKeys(code), sealed = await this.#linkBlob(lk);
    const r = await this.#ask({ type: 'link-approve', lid: lk.lid, blob: sealed }, (m) => (m.type === 'link-approved' && m.lid === lk.lid) || m.type === 'link-fail');
    return r?.type === 'link-approved' ? { ok: true } : { ok: false, code: r?.code || 'timeout' };
  }
  async qrDeny(code) { this.send({ type: 'link-deny', lid: (await C.linkKeys(code)).lid }); }
  async cancelLinkCode(code) { this.send({ type: 'link-cancel', lid: (await C.linkKeys(code)).lid }); }
  refreshDevices() { this.send({ type: 'devices' }); }
  revokeDevice(d) { this.send({ type: 'device-revoke', d }); }
  setName(name) { const n=String(name).trim().slice(0,40); if(n && n!==this.state.profile.name){this.state.profile.name=n;this.changed();this.reconnect();} }
  setBio(bio) { this.state.profile.bio=String(bio).trim().slice(0,160); this.changed(); }
  setArchived(peer, value) { if(peer===this.me)return false; const ch=this.#chat(peer); ch.archived=!!value; if(value)ch.pinned=false; this.changed(); return true; }
  setPinnedChat(peer, value) { const ch=this.#chat(peer); ch.pinned=!!value; if(value)ch.archived=false; this.changed(); }
  setFavoriteContact(peer, value) { const c=this.state.contacts.find(x=>x.id===peer);if(c){c.fav=!!value;this.changed();} }
  removeContact(peer) { this.state.contacts=this.state.contacts.filter(x=>x.id!==peer); this.online.delete(peer); this.subscribeAll(); this.changed(); }
  setHideOnline(v) { this.state.settings.hideOnline = !!v; this.changed(); this.send({ type: 'privacy', hideOnline: !!v }); }
  sendAvatar(dataB64) { return this.social.setAvatar(dataB64); }
}

export function parseAtt(a) {
  if (!a || typeof a !== 'object') return null;
  if(F.FILE_KINDS.has(a.kind)){const remote=F.parseRemoteAtt(a);if(remote)return remote;if(typeof a.data!=='string'||a.data.length>4*Math.ceil(F.LEGACY/3))return null;return {kind:a.kind,name:F.cleanName(a.name),mime:F.cleanMime(a.mime),data:a.data};}
  if (a.kind === 'contact' || a.kind === 'poll' || a.kind === 'event') return { kind: a.kind, extra: a.extra || '' };
  return null;
}

/** Событие: extra = JSON {t, at, p, rsvp:{userId: 'yes'|'maybe'|'no'}} */
export function applyRsvp(msg, who, answer) {
  const a = msg.att; if (!a || a.kind !== 'event') return;
  let o; try { o = JSON.parse(a.extra); } catch { return; }
  o.rsvp = o.rsvp || {};
  if (['yes', 'maybe', 'no'].includes(answer)) o.rsvp[who] = answer; else delete o.rsvp[who];
  a.extra = JSON.stringify(o);
}

/** Опрос: extra = JSON {q, opts, votes:{voterId: index}} */
export function applyVote(msg,voter,opt,at=Date.now(),rev='legacy') {
  return changePoll(msg,o=>applyLegacy(o,voter,opt,at,rev));
}

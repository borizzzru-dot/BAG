// Клиент протокола BAG (тот же, что в Android: BagRepository + Signaling).
// Никакого UI и хранилища внутри: состояние — обычный объект, сохранение — через onChange.
import * as C from './crypto.js';
import { readPoll, changePoll, applyLegacy, applyBallot, applyProposal, ballot, pollConfig, closed, getOptions, isExtended } from './polls.js';
import { LEGACY_BAG_SERVER, serverCandidates, validRoutingBody, callEnvelope, scopedDevice } from './call-policy.js';

export const isGroupId = (id) => typeof id === 'string' && id.startsWith('g-');
export const FILE_LIMIT = 3 * 1024 * 1024; // кадр сервера 6 МБ, base64 + шифрование добавляют ~40%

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
  constructor({ state, WS = globalThis.WebSocket, device = 'Windows', onChange = () => {} }) {
    super();
    this.state = state; this.WS = WS; this.device = device; this.onChange = onChange;
    this.conn = 'offline'; // offline | connecting | online
    this.online = new Set(); this.typing = new Map(); this.devices = [];
    this.turn = null; this.myDeviceId = ''; this.stranger = new Map(); this.lookups = new Map();
    this.#stopped = true; this.#backoff = 1000;
  }
  #ws = null; #stopped; #backoff; #timers = {}; #lastRx = 0; #linkWaiter = null; #saveT = null; #asks = new Set();
  #endpoint = 0; #endpointBase = ''; #callOut = Promise.resolve(); #callIn = Promise.resolve(); #outCount=0; #inCount=0;

  get me() { return this.state.profile?.id; }
  get priv() { return this.state.profile?.priv; }

  changed() {
    this.emit('state');
    clearTimeout(this.#saveT);
    this.#saveT = setTimeout(() => { try { this.onChange(this.state); } catch (e) { console.error(e); } }, 150);
  }
  flush() { clearTimeout(this.#saveT); try { this.onChange(this.state); } catch (e) { console.error(e); } }

  // ---------- соединение ----------
  start() {
    if (!this.#stopped) return;
    this.#stopped = false; this.#backoff = 1000; this.#endpoint=0; this.#open();
  }
  stop() {
    this.#stopped = true;
    for (const k of Object.keys(this.#timers)) clearTimeout(this.#timers[k]);
    try { this.#ws?.close(); } catch {}
    this.#ws = null; this.#setConn('offline');
  }
  reconnect() { try { this.#ws?.close(); } catch {} }
  #setConn(c) { if (this.conn !== c) { this.conn = c; this.emit('conn', c); } }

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
      ws.send(JSON.stringify({ type: 'hello', id: p.id, name: p.name, token: p.token, device: this.device, pub: p.pub, hidden: !!this.state.settings.hideOnline }));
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
      this.#ws = null; clearInterval(this.#timers.hb); clearTimeout(this.#timers.handshake); this.online.clear();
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
    for (const w of [...this.#asks]) if (w.pred(m)) { w.res(m); return; }   // ответы на разовые запросы (вход по QR)
    switch (m.type) {
      case 'hello-ok':
        this.turn = m.turn || null; this.myDeviceId = scopedDevice(m.dev); this.#backoff = 1000;
        this.#setConn('online'); this.#heartbeat();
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
        break;
      }
      case 'pubkey': this.learnPub(m.id, m.pub); break;
      case 'link-opened': this.#linkWaiter?.(true); break;
      case 'link-fail': this.#linkWaiter?.(false); break;
      case 'devices': this.devices = (m.list || []).map((d) => ({ id: d.d, name: d.name, added: d.added, seen: d.seen, online: !!d.online, current: !!d.current })); this.emit('devices', this.devices); break;
      case 'devices-changed': this.send({ type: 'devices' }); break;
      case 'revoked': this.#stopped = true; this.emit('revoked'); break;
      case 'avatar': this.emit('avatar', m.id, m.data); break;
      case 'msg': await this.#onMsg(m); break;
      case 'vote': await this.#onVote(m); break;
      case 'sync': await this.#onSync(m); break;
      case 'ack': this.#setStatus(this.#chatOfMsg(m.id, m.from), m.id, 'delivered'); break;
      case 'typing': {
        this.#typingOn(m.from, null, 5000); break;
      }
      case 'undelivered':
        if (m.kind === 'msg') { const ch = this.#chatOfMsg(m.id, m.to); if (!isGroupId(ch)) this.#setStatus(ch, m.id, 'failed'); }  // в группе недоставка одному участнику — не провал всей отправки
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
    const ids = this.state.contacts.map((c) => c.id);
    if (ids.length) this.send({ type: 'subscribe', ids });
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
    const from = String(m.from).toLowerCase(), id = m.id;
    const key = await this.ensureKey(from); if (!key) return;
    const plain = await C.openText(key, `msg|${from}|${me}|${id}`, m.enc || ''); if (plain == null) return;
    let p; try { p = JSON.parse(plain); } catch { return; }
    const group = isGroupId(p.gid), chatId = group ? p.gid : from;
    const gm = group && Array.isArray(p.gm) ? p.gm.map((x) => String(x).toLowerCase()) : [];
    if (group && !gm.includes(me)) {                // меня нет в составе: сообщение игнорируем, а если меня исключили — убираем чат
      if (gm.length && this.state.chats[chatId]) { delete this.state.chats[chatId]; delete this.state.messages[chatId]; this.changed(); this.emit('group-removed', chatId); }
      return;
    }
    this.ensureContact(from, p.name || from);
    const msg = { id, fromMe: false, text: p.text || '', reply: p.reply || null, time: m.ts > 0 ? m.ts : Date.now(), status: 'delivered', att: parseAtt(p.att) };
    if (group) msg.from = from;
    if (!this.#insert(chatId, msg)) return;
    const ch = this.#chat(chatId);
    if (group) { ch.title = p.gt || ch.title || 'Группа'; ch.members = gm; }
    const reading = this.openChat === chatId && this.focused;
    if (!reading) ch.unread++;
    this.changed();
    if (this.state.settings.sendReceipts) this.send({ type: 'ack', to: from, id });
    this.#typingOff(from); if (group) this.#typingOff(chatId);
    this.emit('message', chatId, msg, reading);
  }
  async #onVote(m) {
    const me = this.me, from = String(m.from).toLowerCase();
    const key = await this.ensureKey(from); if (!key) return;
    const plain = await C.openText(key, `vote|${from}|${me}|${m.id}`, m.enc || ''); if (plain == null) return;
    let body; try { body = JSON.parse(plain); } catch { return; }
    if (!body) return;
    const chat = isGroupId(body.gid) ? body.gid : from;
    if (isGroupId(chat) && !this.state.chats[chat]?.members?.includes(from)) return;   // действия принимаем только от участников
    if (body.x === 'typing') { if (isGroupId(chat)) this.#typingOn(chat, this.nameOf(from)); return; }
    // «x» — расширенные действия поверх канала голосов (реакция, правка, удаление)
    if (body.x) { return this.#applyAction(chat, from, m.id, body); }
    const opt = body.opt;
    const msg = this.state.messages[chat]?.find((x) => x.id === m.id);
    if (msg) { if (applyVote(msg, from, opt, Date.now(), String(m.deliveryId || m.id))) this.changed(); return true; }
    return false;
  }
  async #onSync(m) {
    const me = this.me;
    if (String(m.from).toLowerCase() !== me) return;
    const key = await this.keyFor(me); if (!key) return;
    const plain = await C.openText(key, `sync|${me}|${me}|${m.id}`, m.enc || ''); if (plain == null) return;
    let p; try { p = JSON.parse(plain); } catch { return; }
    const peer = String(p.peer || '').toLowerCase(); if (!peer) return;
    if (p.k === 'act') { return this.#applyAction(peer, me, p.mid, p); }
    if (p.k === 'vote') {
      const msg = this.state.messages[peer]?.find((x) => x.id === p.mid);
      if (msg) { if (applyVote(msg, me, p.opt, Date.now(), String(m.deliveryId || m.id))) this.changed(); return true; }
      return false;
    } else if (p.k === 'msg') {
      const group = isGroupId(peer);
      if (peer !== me && !group) this.ensureContact(peer, this.nameOf(peer));
      const gm = group && Array.isArray(p.gm) ? p.gm.map((x) => String(x).toLowerCase()) : [];
      if (group && gm.length && !gm.includes(me)) {   // это устройство вышло из группы на другом моём устройстве
        if (this.state.chats[peer]) { delete this.state.chats[peer]; delete this.state.messages[peer]; this.changed(); this.emit('group-removed', peer); }
        return;
      }
      const msg = { id: p.mid, fromMe: true, text: p.text || '', reply: p.reply || null, time: p.ts || Date.now(), status: peer === me ? 'delivered' : 'sent', att: parseAtt(p.att) };
      const ins = this.#insert(peer, msg);
      if (group && gm.length) { const ch = this.#chat(peer); ch.title = p.gt || ch.title || 'Группа'; ch.members = gm; }
      if (ins) this.changed();
    }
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
    const m = this.state.messages[peer]?.find((x) => x.id === id); if (!m) return;
    m.status = 'sending'; this.changed(); this.#resend(peer, m);
  }
  #resendPending() {
    for (const [peer, list] of Object.entries(this.state.messages)) for (const m of list) if (m.fromMe && m.status === 'sending') this.#resend(peer, m);
  }
  #payload(m) {
    const payload = { text: m.text, reply: m.reply || '', name: this.state.profile.name };
    if (m.att) payload.att = ['contact', 'poll', 'event'].includes(m.att.kind) ? { kind: m.att.kind, extra: m.att.extra || '' } : { kind: m.att.kind, name: m.att.name, mime: m.att.mime, data: m.att.data };
    return payload;
  }
  /** Сообщение в группу: каждому участнику отдельно (ключи попарные) + копия на мои устройства. m.gm/m.gt/m.rcpt — только у служебных сообщений о составе. */
  async #resendGroup(peer, m) {
    const me = this.me, ch = this.state.chats[peer];
    const members = m.gm || ch?.members, title = m.gt ?? ch?.title ?? '';
    if (!members) { this.#setStatus(peer, m.id, 'failed'); return; }
    const rcpt = [...new Set(m.rcpt || members)].filter((x) => x !== me);
    const keys = [];
    for (const to of rcpt) { const k = await this.ensureKey(to); if (!k) { this.#setStatus(peer, m.id, 'failed'); return; } keys.push(k); }
    const payload = { ...this.#payload(m), gid: peer, gt: title, gm: members };
    let ok = true;
    for (let i = 0; i < rcpt.length; i++) {
      const to = rcpt[i];
      if (!this.send({ type: 'msg', to, id: m.id, enc: await C.sealText(keys[i], `msg|${me}|${to}|${m.id}`, JSON.stringify(payload)) })) ok = false;
    }
    if (ok) {
      const own = await this.keyFor(me);
      if (own) {
        const sid = 's-' + m.id;
        ok = this.send({ type: 'sync', to: me, id: sid, enc: await C.sealText(own, `sync|${me}|${me}|${sid}`, JSON.stringify({ ...payload, k: 'msg', peer, mid: m.id, ts: m.time })) });
      }
    }
    if (ok) this.#setStatus(peer, m.id, 'sent', 'sending');
  }
  async #resend(peer, m) {
    if (this.conn !== 'online') return; // повторим после подключения
    if (isGroupId(peer)) return this.#resendGroup(peer, m);
    const me = this.me, self = peer === me;
    const key = self ? null : (await this.ensureKey(peer));
    if (!self && !key) { this.#setStatus(peer, m.id, 'failed'); return; }
    const payload = this.#payload(m);
    let ok = true;
    if (!self) ok = this.send({ type: 'msg', to: peer, id: m.id, enc: await C.sealText(key, `msg|${me}|${peer}|${m.id}`, JSON.stringify(payload)) });
    if (ok) {
      const own = await this.keyFor(me);
      if (own) {
        const sid = 's-' + m.id;
        const body = { ...payload, k: 'msg', peer, mid: m.id, ts: m.time };
        ok = this.send({ type: 'sync', to: me, id: sid, enc: await C.sealText(own, `sync|${me}|${me}|${sid}`, JSON.stringify(body)) });
      }
    }
    if (ok) this.#setStatus(peer, m.id, self ? 'delivered' : 'sent', 'sending');
  }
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
  async #sendAction(chat, mid, body) {
    const me = this.me;
    const own = await this.keyFor(me);
    if (own) {
      const sid = crypto.randomUUID();
      this.send({ type: 'sync', to: me, id: sid, enc: await C.sealText(own, `sync|${me}|${me}|${sid}`, JSON.stringify({ ...body, k: 'act', peer: chat, mid })) });
    }
    if (isGroupId(chat)) { await this.#groupVote(chat, mid, { ...body, gid: chat }); return; }
    if (chat !== me) {
      const key = await this.ensureKey(chat); if (!key) return;
      this.send({ type: 'vote', to: chat, id: mid, enc: await C.sealText(key, `vote|${me}|${chat}|${mid}`, JSON.stringify(body)) });
    }
  }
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
  async vote(chat, msgId, opt) {
    const me = this.me;
    const msg = this.state.messages[chat]?.find((x) => x.id === msgId);
    if (!msg || !applyVote(msg, me, opt)) return;
    this.changed();
    const own = await this.keyFor(me);
    if (own) {
      const sid = crypto.randomUUID();
      this.send({ type: 'sync', to: me, id: sid, enc: await C.sealText(own, `sync|${me}|${me}|${sid}`, JSON.stringify({ k: 'vote', peer: chat, mid: msgId, opt })) });
    }
    if (isGroupId(chat)) { await this.#groupVote(chat, msgId, { opt, gid: chat }); return; }
    if (chat !== me) {
      const key = await this.ensureKey(chat); if (!key) return;
      this.send({ type: 'vote', to: chat, id: msgId, enc: await C.sealText(key, `vote|${me}|${chat}|${msgId}`, JSON.stringify({ opt })) });
    }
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
    this.sendMessage(gid, `${this.state.profile.name} вышел(а) из группы`, { extra: { gm, gt: ch.title, rcpt: ch.members } });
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
  setName(name) { this.state.profile.name = name.trim(); this.changed(); this.reconnect(); }
  setHideOnline(v) { this.state.settings.hideOnline = !!v; this.changed(); this.send({ type: 'privacy', hideOnline: !!v }); }
  sendAvatar(dataB64) { this.send({ type: 'avatar', data: dataB64 }); }
}

export function parseAtt(a) {
  if (!a || typeof a !== 'object') return null;
  if (['photo', 'file', 'music', 'voice', 'vnote'].includes(a.kind)) return { kind: a.kind, name: a.name || 'file', mime: a.mime || '', data: a.data || '' };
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

// Клиент протокола BAG (тот же, что в Android: BagRepository + Signaling).
// Никакого UI и хранилища внутри: состояние — обычный объект, сохранение — через onChange.
import * as C from './crypto.js';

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
    let ws, done = false;
    const fin = (fn, v) => { if (done) return; done = true; clearTimeout(t); try { ws.close(); } catch {} fn(v); };
    const t = setTimeout(() => fin(reject, new Error('timeout')), timeoutMs);
    try { ws = new WS(url); } catch (e) { fin(reject, new Error('network')); return; }
    ws.onopen = () => ws.send(JSON.stringify(first));
    ws.onmessage = (ev) => { let m; try { m = JSON.parse(ev.data); } catch { return; } if (accept(m)) fin(resolve, m); };
    ws.onerror = () => fin(reject, new Error('network'));
    ws.onclose = () => fin(reject, new Error('network'));
  });
}

/** Новый аккаунт. */
export async function register({ url, name, id, bio = '', device = 'Windows', WS = globalThis.WebSocket }) {
  const u = normalizeServerUrl(url);
  if (!u) throw new Error('no-url');
  id = String(id).trim().toLowerCase();
  const kp = await C.generateKeyPair();
  const token = crypto.randomUUID();
  const r = await oneShot(u, WS, { type: 'hello', id, name: name.trim(), token, device, pub: kp.pub, hidden: false },
    (m) => m.type === 'hello-ok' || m.type === 'error');
  if (r.type === 'error') throw new Error(r.code || 'error');
  const st = emptyState();
  st.serverUrl = u;
  st.profile = { id, name: name.trim(), bio: bio.trim(), token, pub: kp.pub, priv: kp.priv };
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

export class BagClient extends Emitter {
  constructor({ state, WS = globalThis.WebSocket, device = 'Windows', onChange = () => {} }) {
    super();
    this.state = state; this.WS = WS; this.device = device; this.onChange = onChange;
    this.conn = 'offline'; // offline | connecting | online
    this.online = new Set(); this.typing = new Map(); this.devices = [];
    this.turn = null; this.stranger = new Map(); this.lookups = new Map();
    this.#stopped = true; this.#backoff = 1000;
  }
  #ws = null; #stopped; #backoff; #timers = {}; #lastRx = 0; #linkWaiter = null; #saveT = null;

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
    this.#stopped = false; this.#backoff = 1000; this.#open();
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
    let ws;
    try { ws = new this.WS(this.state.serverUrl); } catch { this.#retry(); return; }
    this.#ws = ws;
    ws.onopen = () => {
      this.#lastRx = Date.now();
      ws.send(JSON.stringify({ type: 'hello', id: p.id, name: p.name, token: p.token, device: this.device, pub: p.pub, hidden: !!this.state.settings.hideOnline }));
    };
    ws.onmessage = (ev) => { this.#lastRx = Date.now(); let m; try { m = JSON.parse(ev.data); } catch { return; } this.#handle(m).catch((e) => console.error('handle', m.type, e)); };
    ws.onerror = () => {};
    ws.onclose = (ev) => {
      if (this.#ws !== ws) return;
      this.#ws = null; clearInterval(this.#timers.hb); this.online.clear();
      this.#setConn('offline');
      const code = ev?.code;
      if (code === 4001) { this.#stopped = true; this.emit('revoked'); return; }
      if (code === 4000) { this.#stopped = true; this.emit('replaced'); return; }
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
    switch (m.type) {
      case 'hello-ok':
        this.turn = m.turn || null; this.#backoff = 1000;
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
      case 'ack': this.#setStatus(m.from, m.id, 'delivered'); break;
      case 'typing': {
        const f = m.from; clearTimeout(this.typing.get(f)?.t);
        this.typing.set(f, { t: setTimeout(() => { this.typing.delete(f); this.emit('typing', f, false); }, 5000) });
        this.emit('typing', f, true); break;
      }
      case 'undelivered':
        if (m.kind === 'msg') this.#setStatus(m.to, m.id, 'failed');
        else if (String(m.kind || '').startsWith('call') || m.kind === 'ice') this.emit('call-undelivered', m);
        break;
      case 'call-offer': case 'call-sdp': case 'call-answer': case 'ice': case 'call-end': case 'call-reject': case 'call-taken':
        await this.#onCall(m); break;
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
  nameOf(id) { return id === this.me ? 'Избранное' : (this.state.contacts.find((c) => c.id === id)?.name || id); }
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
    this.ensureContact(from, p.name || from);
    const msg = { id, fromMe: false, text: p.text || '', reply: p.reply || null, time: m.ts > 0 ? m.ts : Date.now(), status: 'delivered', att: parseAtt(p.att) };
    if (!this.#insert(from, msg)) return;
    const reading = this.openChat === from && this.focused;
    if (!reading) this.#chat(from).unread++;
    this.changed();
    if (this.state.settings.sendReceipts) this.send({ type: 'ack', to: from, id });
    const t = this.typing.get(from); if (t) { clearTimeout(t.t); this.typing.delete(from); this.emit('typing', from, false); }
    this.emit('message', from, msg, reading);
  }
  async #onVote(m) {
    const me = this.me, from = String(m.from).toLowerCase();
    const key = await this.ensureKey(from); if (!key) return;
    const plain = await C.openText(key, `vote|${from}|${me}|${m.id}`, m.enc || ''); if (plain == null) return;
    let body; try { body = JSON.parse(plain); } catch { return; }
    // «x» — расширенные действия поверх канала голосов (реакция, правка, удаление)
    if (body && body.x) { this.#applyAction(from, from, m.id, body); return; }
    const opt = Number(body.opt);
    const msg = this.state.messages[from]?.find((x) => x.id === m.id);
    if (msg) { applyVote(msg, from, opt); this.changed(); }
  }
  async #onSync(m) {
    const me = this.me;
    if (String(m.from).toLowerCase() !== me) return;
    const key = await this.keyFor(me); if (!key) return;
    const plain = await C.openText(key, `sync|${me}|${me}|${m.id}`, m.enc || ''); if (plain == null) return;
    let p; try { p = JSON.parse(plain); } catch { return; }
    const peer = String(p.peer || '').toLowerCase(); if (!peer) return;
    if (p.k === 'act') { this.#applyAction(peer, me, p.mid, p); return; }
    if (p.k === 'vote') {
      const msg = this.state.messages[peer]?.find((x) => x.id === p.mid);
      if (msg) { applyVote(msg, me, Number(p.opt)); this.changed(); }
    } else if (p.k === 'msg') {
      if (peer !== me) this.ensureContact(peer, this.nameOf(peer));
      const msg = { id: p.mid, fromMe: true, text: p.text || '', reply: p.reply || null, time: p.ts || Date.now(), status: peer === me ? 'delivered' : 'sent', att: parseAtt(p.att) };
      if (this.#insert(peer, msg)) this.changed();
    }
  }

  // ---------- отправка ----------
  /** att: {kind, name, mime, data(base64)} | {kind:'contact'|'poll', extra:string} */
  sendMessage(peer, text, { reply = null, att = null, id = crypto.randomUUID() } = {}) {
    const t = String(text || '').trim();
    if (!t && !att) return null;
    const msg = { id, fromMe: true, text: t, reply, time: Date.now(), status: 'sending', att: att ? { ...att } : null };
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
  async #resend(peer, m) {
    if (this.conn !== 'online') return; // повторим после подключения
    const me = this.me, self = peer === me;
    const key = self ? null : (await this.ensureKey(peer));
    if (!self && !key) { this.#setStatus(peer, m.id, 'failed'); return; }
    const payload = { text: m.text, reply: m.reply || '', name: this.state.profile.name };
    if (m.att) payload.att = m.att.kind === 'contact' || m.att.kind === 'poll' ? { kind: m.att.kind, extra: m.att.extra || '' } : { kind: m.att.kind, name: m.att.name, mime: m.att.mime, data: m.att.data };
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
    const list = this.state.messages[chat]; const msg = list?.find((x) => x.id === mid); if (!msg) return;
    const mine = who === this.me;
    if (b.x === 'react') {
      const r = { ...(msg.reacts || {}) };
      if (b.e) r[who] = String(b.e); else delete r[who];
      msg.reacts = r;
    } else if (b.x === 'edit') {
      if (msg.fromMe !== mine) return;   // править можно только своё
      msg.text = String(b.text || ''); msg.edited = true;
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
    if (chat !== me) {
      const key = await this.ensureKey(chat); if (!key) return;
      this.send({ type: 'vote', to: chat, id: mid, enc: await C.sealText(key, `vote|${me}|${chat}|${mid}`, JSON.stringify(body)) });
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
    const body = { x: 'del' };
    this.#applyAction(chat, this.me, mid, body); return this.#sendAction(chat, mid, body);
  }
  async vote(chat, msgId, opt) {
    const me = this.me;
    const msg = this.state.messages[chat]?.find((x) => x.id === msgId);
    if (msg) { applyVote(msg, me, opt); this.changed(); }
    const own = await this.keyFor(me);
    if (own) {
      const sid = crypto.randomUUID();
      this.send({ type: 'sync', to: me, id: sid, enc: await C.sealText(own, `sync|${me}|${me}|${sid}`, JSON.stringify({ k: 'vote', peer: chat, mid: msgId, opt })) });
    }
    if (chat !== me) {
      const key = await this.ensureKey(chat); if (!key) return;
      this.send({ type: 'vote', to: chat, id: msgId, enc: await C.sealText(key, `vote|${me}|${chat}|${msgId}`, JSON.stringify({ opt })) });
    }
  }
  sendTyping(peer) { if (peer !== this.me) this.send({ type: 'typing', to: peer }); }
  markRead(peer) { const c = this.state.chats[peer]; if (c && c.unread) { c.unread = 0; this.changed(); } }
  deleteMessage(chat, id) { this.state.messages[chat] = this.#list(chat).filter((m) => m.id !== id); this.changed(); }
  clearChat(chat) { delete this.state.messages[chat]; this.changed(); }
  deleteChat(chat) { delete this.state.messages[chat]; delete this.state.chats[chat]; this.changed(); }

  // ---------- звонки ----------
  /** Тип и адресат открыты (для маршрутизации), тело зашифровано — как в Android. */
  async sendCall(o) {
    const me = this.me; if (this.conn !== 'online') return false;
    const { type, to, ...rest } = o;
    const key = await this.ensureKey(to); if (!key) return false;
    const body = { ...rest, t: Date.now() };
    return this.send({ type, to, enc: await C.sealText(key, `call-${type}|${me}|${to}|`, JSON.stringify(body)) });
  }
  async #onCall(m) {
    const me = this.me, from = String(m.from).toLowerCase();
    const key = await this.ensureKey(from); if (!key) return;
    const plain = await C.openText(key, `call-${m.type}|${from}|${me}|`, m.enc || ''); if (plain == null) return;
    let body; try { body = JSON.parse(plain); } catch { return; }
    if (m.type === 'call-offer' && Math.abs(Date.now() - (body.t || 0)) > 3 * 60000) return;
    this.emit('call-signal', { ...body, type: m.type, from, to: me });
  }

  // ---------- устройства / профиль ----------
  /** Код для подключения другого устройства (Android или ПК); действует 10 минут. null — не удалось. */
  async createLinkCode() {
    const p = this.state.profile;
    const code = C.newLinkCode(), lk = await C.linkKeys(code);
    const blob = JSON.stringify({ priv: p.priv, pub: p.pub, name: p.name, bio: p.bio || '', contacts: this.state.contacts.map((c) => ({ id: c.id, name: c.name, fav: !!c.fav, pub: c.pub || '' })) });
    const sealed = await C.sealText(lk.key, 'bag-link', blob);
    const ok = new Promise((res) => { this.#linkWaiter = res; setTimeout(() => res(false), 6000); });
    if (!this.send({ type: 'link-open', lid: lk.lid, blob: sealed })) { this.#linkWaiter = null; return null; }
    const r = await ok; this.#linkWaiter = null;
    return r ? code : null;
  }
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
  if (a.kind === 'contact' || a.kind === 'poll') return { kind: a.kind, extra: a.extra || '' };
  return null;
}

/** Опрос: extra = JSON {q, opts, votes:{voterId: index}} */
export function applyVote(msg, voter, opt) {
  const a = msg.att; if (!a || a.kind !== 'poll') return;
  let o; try { o = JSON.parse(a.extra); } catch { return; }
  if (!Array.isArray(o.opts) || opt < 0 || opt >= o.opts.length) return;
  o.votes = o.votes || {}; o.votes[voter] = opt;
  a.extra = JSON.stringify(o);
}

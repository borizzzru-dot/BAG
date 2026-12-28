'use strict';
/**
 * BAG signaling server.
 *
 * Медиа звонков (аудио/видео) через сервер НЕ проходит — это прямое WebRTC-соединение между устройствами.
 * Сервер делает только три вещи:
 *   1. регистрирует BAG ID (id -> токены устройств, публичный ключ аккаунта) и отдаёт присутствие;
 *   2. пересылает служебные сообщения звонков (call-offer / call-answer / ice / call-end ...);
 *   3. пересылает сообщения (они зашифрованы на устройствах — сервер видит только адресатов и размер)
 *      всем устройствам получателя; для устройств не в сети хранит их до 3 дней;
 *   4. помогает привязать новое устройство к аккаунту (одноразовый код, зашифрованный пакет ключей).
 */
const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { WebSocketServer } = require('ws');

const PORT = Number(process.env.PORT || 8080);
const USERS_FILE = process.env.USERS_FILE || path.join(__dirname, 'users.json');
const ID_RE = /^[a-z0-9_]{4,20}$/;
const MAX_FRAME = Number(process.env.MAX_FRAME || 6 * 1024 * 1024); // вложения идут base64 внутри сообщения
const RELAY_TYPES = new Set([
  'msg', 'ack', 'typing', 'vote', 'sync',
  'call-offer', 'call-sdp', 'call-answer', 'ice', 'call-end', 'call-reject', 'call-taken',
]);
const MAX_DEVICES = 5;
const STORY_IMG_MAX = 160000;
const fcm = require('./fcm').create(process.env.FCM_KEY_FILE || '/var/lib/bag/fcm-key.json');
if (fcm) console.log('FCM включён, проект', fcm.project);
const lastWake = new Map();      // «id#устройство» -> время последнего пуша (не чаще раза в 15 с для сообщений)
async function wakeDevice(id, d, kind) {
  if (!fcm || !d.fcm) return false;
  const k = id + '#' + d.h, now = Date.now();
  if (kind !== 'call' && now - (lastWake.get(k) || 0) < 15000) return true;
  lastWake.set(k, now);
  fcm.wake(d.fcm, kind).then((r) => { if (r === 'gone') { delete d.fcm; saveUsers(); } });
  return true;
}
const CALL_QUEUE_MS = 45 * 1000;  // вызов, пришедший пока устройство спало, доставляется только если ему меньше 45 с
const LINK_TTL_MS = 10 * 60 * 1000;
const QR_TTL_MS = Number(process.env.QR_TTL_MS) || 3 * 60 * 1000;   // QR-код входа на новом устройстве живёт 3 минуты (дальше ПК показывает новый)

// ---- TURN: временные учётные данные (схема coturn use-auth-secret) ----
// TURN_SECRET и TURN_URLS ("turn:host:3478?transport=udp,turn:host:3478?transport=tcp") задаёт install-turn.sh.
function turnCredentials(id) {
  const secret = process.env.TURN_SECRET;
  const urls = String(process.env.TURN_URLS || '').split(',').map((x) => x.trim()).filter(Boolean);
  if (!secret || !urls.length) return null;
  const username = (Math.floor(Date.now() / 1000) + 7 * 24 * 3600) + ':' + id;
  const credential = crypto.createHmac('sha1', secret).update(username).digest('base64');
  return { urls, username, credential };
}

// ---- реестр пользователей (id -> {name, tokenHash}) ----
let users = {};
try { users = JSON.parse(fs.readFileSync(USERS_FILE, 'utf8')); } catch (_) { users = {}; }
// миграция: раньше у аккаунта был один tokenHash, теперь список устройств
for (const rec of Object.values(users)) {
  if (!rec.devices) {
    rec.devices = rec.tokenHash ? [{ h: rec.tokenHash, name: 'Устройство', added: Date.now(), seen: 0 }] : [];
    delete rec.tokenHash;
  }
}
let saveTimer = null;
function saveUsers() {
  if (saveTimer) return;
  saveTimer = setTimeout(() => {
    saveTimer = null;
    fs.writeFile(USERS_FILE, JSON.stringify(users), () => {});
  }, 300);
}
// ---- очередь для тех, кто не в сети (msg/ack/vote доставляются при следующем входе) ----
const PENDING_FILE = process.env.PENDING_FILE || (USERS_FILE + '.pending');
const QUEUE_TYPES = new Set(['msg', 'ack', 'vote', 'sync']);
const QUEUE_MAX_ITEMS = 300;
const QUEUE_MAX_BYTES = 12 * 1024 * 1024;
const QUEUE_TTL_MS = 3 * 24 * 3600 * 1000;
let pending = {};                // id -> [{ ts, bytes, out }]
try { pending = JSON.parse(fs.readFileSync(PENDING_FILE, 'utf8')); } catch (_) { pending = {}; }
let pendingTimer = null;
function savePending() {
  if (pendingTimer) return;
  pendingTimer = setTimeout(() => {
    pendingTimer = null;
    fs.writeFile(PENDING_FILE, JSON.stringify(pending), () => {});
  }, 2000);
}
function enqueue(to, out) {
  const list = pending[to] || (pending[to] = []);
  const now = Date.now();
  while (list.length && now - list[0].ts > QUEUE_TTL_MS) list.shift();
  const bytes = JSON.stringify(out).length;
  list.push({ ts: now, bytes, out });
  let total = list.reduce((a, x) => a + x.bytes, 0);
  while (list.length > QUEUE_MAX_ITEMS || total > QUEUE_MAX_BYTES) total -= list.shift().bytes;
  savePending();
}
const qkey = (id, h) => id + '#' + h;
function flushPending(ws) {
  const key = qkey(ws.id, ws.dev);
  const list = pending[key];
  if (!list || !list.length) return;
  delete pending[key];
  savePending();
  const now = Date.now();
  for (const it of list) if (now - it.ts <= (it.out.type === 'call-offer' ? CALL_QUEUE_MS : QUEUE_TTL_MS)) send(ws, it.out);
}

const hash = (t) => crypto.createHash('sha256').update(String(t)).digest('hex');

// ---- онлайн-соединения и подписки на присутствие ----
const online = new Map();        // id -> Map<devHash, ws>   (у аккаунта может быть несколько устройств)
const watchers = new Map();      // id -> Set<ws>  (кто следит за этим id)
const links = new Map();         // lid -> { id, blob, exp }  одноразовые коды привязки устройств
const qrWaiters = new Map();     // lid -> { ws, h, device, ip, exp }  новые устройства, которые показывают QR и ждут подтверждения с телефона
const qrSweep = () => { const t = Date.now(); for (const [k, v] of qrWaiters) if (v.exp < t || v.ws.readyState !== 1) { qrWaiters.delete(k); if (v.ws.qrLid === k) v.ws.qrLid = null; } };

function send(ws, obj) {
  if (ws && ws.readyState === 1) ws.send(JSON.stringify(obj));
}
const conns = (id) => Array.from((online.get(id) || new Map()).values());
// ---- статусы: комментарии, реакции, просмотры ----
const STORY_COMMENTS_MAX = 200, COMMENT_MAX = 300;
const storyDay = () => Date.now() - 24 * 3600 * 1000;
const findStory = (aid, sid) => { const r = users[aid]; return r && r.stories ? r.stories.find((x) => x.sid === sid && x.time >= storyDay()) || null : null; };
// статус видит автор и те, кто на него подписан (так же, как сам статус)
const canSeeStory = (viewer, aid) => viewer === aid || Array.from(watchers.get(aid) || []).some((w) => w.id === viewer);
function storyMsg(id, s) {
  return { type: 'status', from: id, sid: s.sid, text: s.text, color: s.color, time: s.time, ...(s.img ? { img: s.img } : {}), ...(s.rf ? { rf: s.rf, rt: s.rt } : {}) };
}
// комментарии получают автор (на всех его устройствах) и все подписчики
function storyFanout(aid, obj) {
  const done = new Set();
  for (const w of watchers.get(aid) || []) { done.add(w); send(w, obj); }
  for (const w of conns(aid)) if (!done.has(w)) send(w, obj);
}
function sendStoryExtras(ws, aid, s, forAuthor) {
  // снимок комментариев целиком: клиент заменяет им свой список, поэтому удалённые, пока он был офлайн, тоже исчезают
  if ((s.comments || []).length || forAuthor) send(ws, { type: 'status-comments', author: aid, sid: s.sid, list: (s.comments || []).map((c) => ({ cid: c.cid, from: c.from, text: c.text, time: c.time })) });
  if (forAuthor && (s.views || s.reacts)) send(ws, { type: 'status-stats', sid: s.sid, views: s.views || {}, reacts: s.reacts || {} });
}
// «в сети» — если хотя бы одно устройство в сети и не скрыло присутствие
const visibleOnline = (id) => conns(id).some((w) => !w.hidden);
function notifyPresence(id) {
  const set = watchers.get(id);
  if (!set) return;
  const v = visibleOnline(id);
  for (const w of set) send(w, { type: 'presence', id, online: v });
}
const shortId = (h) => h.slice(0, 12);

const handler = (req, res) => {
  if (req.url === '/health') { res.writeHead(200); res.end('ok'); return; }
  res.writeHead(200, { 'content-type': 'text/plain; charset=utf-8' });
  res.end('BAG signaling server\n');
};
// Если заданы TLS_CERT и TLS_KEY — сервер сам отдаёт wss:// (HTTPS), иначе обычный ws://
const server = process.env.TLS_CERT && process.env.TLS_KEY
  ? require('https').createServer({ cert: fs.readFileSync(process.env.TLS_CERT), key: fs.readFileSync(process.env.TLS_KEY) }, handler)
  : http.createServer(handler);
const wss = new WebSocketServer({ server, maxPayload: MAX_FRAME });

wss.on('connection', (ws, req) => {
  ws.id = null;
  ws.ip = String((req && req.headers && req.headers['x-forwarded-for']) || '').split(',')[0].trim().slice(0, 64) || (req && req.socket && req.socket.remoteAddress) || '';
  ws.subs = new Set();
  ws.alive = true;
  ws.on('pong', () => { ws.alive = true; });

  ws.on('message', (raw) => {
    // простой лимит: не более 100 сообщений за 10 секунд с одного соединения
    const now = Date.now();
    if (!ws.win || now - ws.win > 10000) { ws.win = now; ws.cnt = 0; }
    if (++ws.cnt > 100) return;
    let m;
    try { m = JSON.parse(raw.toString()); } catch (_) { return; }
    if (!m || typeof m.type !== 'string') return;

    if (m.type === 'hello') {
      const id = String(m.id || '').toLowerCase();
      if (!ID_RE.test(id) || !m.token) { send(ws, { type: 'error', code: 'bad-id' }); return; }
      const h = hash(m.token);
      let rec = users[id];
      if (!rec) {
        rec = users[id] = { name: String(m.name || id).slice(0, 40), devices: [{ h, name: String(m.device || 'Устройство').slice(0, 40), added: Date.now(), seen: Date.now(), ...(typeof m.fcm === 'string' && m.fcm.length > 20 && m.fcm.length < 400 ? { fcm: m.fcm } : {}) }] };
      } else {
        const dev = rec.devices.find((d) => d.h === h);
        if (!dev) { send(ws, { type: 'error', code: 'id-taken' }); return; }
        dev.seen = Date.now();
        if (typeof m.fcm === 'string' && m.fcm.length > 20 && m.fcm.length < 400) dev.fcm = m.fcm;
        if (m.name) rec.name = String(m.name).slice(0, 40);
      }
      // открытый ключ аккаунта фиксируется первым устройством и дальше не меняется
      if (!rec.pub && typeof m.pub === 'string' && m.pub.length >= 80 && m.pub.length <= 200) rec.pub = m.pub;
      saveUsers();
      const devs = online.get(id) || new Map();
      const prev = devs.get(h);
      if (prev && prev !== ws) { try { prev.close(4000, 'replaced'); } catch (_) {} }
      devs.set(h, ws);
      online.set(id, devs);
      ws.id = id; ws.dev = h;
      ws.hidden = !!m.hidden;
      send(ws, { type: 'hello-ok', id, dev: shortId(h), turn: turnCredentials(id), pub: rec.pub || null });
      flushPending(ws);
      if (rec.stories) for (const s of rec.stories) if (s.time >= storyDay()) sendStoryExtras(ws, id, s, true);   // свои статусы: просмотры, реакции, комментарии
      notifyPresence(id);
      return;
    }

    if (m.type === 'link-join') {
      // новое устройство (ещё без авторизации) присоединяется по коду, созданному на старом устройстве
      ws.badLinks = ws.badLinks || 0;
      const link = links.get(String(m.lid || ''));
      if (!link || link.exp < Date.now() || !m.token) {
        if (++ws.badLinks >= 5) { try { ws.close(4002, 'too many attempts'); } catch (_) {} return; }
        send(ws, { type: 'link-fail', code: 'bad-code' });
        return;
      }
      const rec = users[link.id];
      if (!rec) { send(ws, { type: 'link-fail', code: 'bad-code' }); return; }
      if (rec.devices.length >= MAX_DEVICES) { send(ws, { type: 'link-fail', code: 'too-many' }); return; }
      links.delete(m.lid);
      const h = hash(m.token);
      if (!rec.devices.some((d) => d.h === h)) rec.devices.push({ h, name: String(m.device || 'Устройство').slice(0, 40), added: Date.now(), seen: 0 });
      saveUsers();
      send(ws, { type: 'link-ok', id: link.id, blob: link.blob, pub: rec.pub || null });
      for (const w of conns(link.id)) send(w, { type: 'devices-changed' });
      return;
    }

    if (m.type === 'link-wait') {
      // новое устройство (без авторизации) показывает QR и ждёт, пока уже вошедшее устройство его подтвердит
      ws.badLinks = ws.badLinks || 0;
      const lid = String(m.lid || ''), token = String(m.token || '');
      if (!/^[a-f0-9]{64}$/.test(lid) || token.length < 16 || token.length > 100) {
        if (++ws.badLinks >= 5) { try { ws.close(4002, 'too many attempts'); } catch (_) {} return; }
        send(ws, { type: 'link-fail', code: 'bad-code' });
        return;
      }
      qrSweep();
      if (ws.qrLid && qrWaiters.get(ws.qrLid)?.ws === ws) qrWaiters.delete(ws.qrLid);   // на одно соединение — один код
      if (qrWaiters.has(lid) || qrWaiters.size >= 2000) { send(ws, { type: 'link-fail', code: 'busy' }); return; }
      qrWaiters.set(lid, { ws, h: hash(token), device: String(m.device || 'Устройство').slice(0, 40), ip: ws.ip, exp: Date.now() + QR_TTL_MS });
      ws.qrLid = lid;
      send(ws, { type: 'link-waiting', lid, ttl: QR_TTL_MS });
      return;
    }

    if (!ws.id) { send(ws, { type: 'error', code: 'no-hello' }); return; }

    switch (m.type) {
      case 'lookup': {
        const id = String(m.id || '').toLowerCase();
        const rec = users[id];
        send(ws, { type: 'lookup-result', id, found: !!rec, name: rec ? rec.name : null, online: visibleOnline(id), pub: rec ? rec.pub || null : null });
        return;
      }
      case 'subscribe': {
        const ids = Array.isArray(m.ids) ? m.ids.slice(0, 500) : [];
        for (const raw of ids) {
          const id = String(raw).toLowerCase();
          if (!watchers.has(id)) watchers.set(id, new Set());
          watchers.get(id).add(ws);
          ws.subs.add(id);
          send(ws, { type: 'presence', id, online: visibleOnline(id) });
          if (users[id] && users[id].pub) send(ws, { type: 'pubkey', id, pub: users[id].pub });
          if (users[id] && users[id].avatar) send(ws, { type: 'avatar', id, data: users[id].avatar });
          if (users[id] && users[id].stories) { const day = storyDay(); for (const s of users[id].stories) if (s.time >= day) { send(ws, storyMsg(id, s)); sendStoryExtras(ws, id, s, id === ws.id); } }
        }
        return;
      }
      case 'link-open': {
        const lid = String(m.lid || '');
        const blob = String(m.blob || '');
        if (!/^[a-f0-9]{64}$/.test(lid) || !blob || blob.length > 200000) return;
        const nowMs = Date.now();
        for (const [k, v] of links) if (v.exp < nowMs || (v.id === ws.id && links.size > 50)) links.delete(k);
        let mine = 0;
        for (const v of links.values()) if (v.id === ws.id) mine++;
        if (mine >= 3) { send(ws, { type: 'link-fail', code: 'too-many-codes' }); return; }
        links.set(lid, { id: ws.id, blob, exp: nowMs + LINK_TTL_MS });
        send(ws, { type: 'link-opened', lid, ttl: LINK_TTL_MS });
        return;
      }
      case 'link-peek': {
        // телефон показывает, какое устройство просит вход, прежде чем человек подтвердит
        qrSweep();
        const lid = String(m.lid || ''), w = qrWaiters.get(lid);
        if (!w) { send(ws, { type: 'link-peek-result', lid, found: false }); return; }
        send(ws, { type: 'link-peek-result', lid, found: true, device: w.device, ip: w.ip, ttl: Math.max(0, w.exp - Date.now()) });
        return;
      }
      case 'link-approve': {
        qrSweep();
        const lid = String(m.lid || ''), blob = String(m.blob || ''), w = qrWaiters.get(lid);
        if (!/^[a-f0-9]{64}$/.test(lid) || !blob || blob.length > 200000) { send(ws, { type: 'link-fail', code: 'bad-code' }); return; }
        if (!w) { send(ws, { type: 'link-fail', code: 'expired' }); return; }
        const rec = users[ws.id];
        if (!rec) { send(ws, { type: 'link-fail', code: 'bad-code' }); return; }
        qrWaiters.delete(lid); if (w.ws.qrLid === lid) w.ws.qrLid = null;
        if (rec.devices.length >= MAX_DEVICES && !rec.devices.some((d) => d.h === w.h)) {
          send(w.ws, { type: 'link-fail', code: 'too-many' }); send(ws, { type: 'link-fail', code: 'too-many' }); return;
        }
        if (!rec.devices.some((d) => d.h === w.h)) rec.devices.push({ h: w.h, name: w.device, added: Date.now(), seen: 0 });
        saveUsers();
        send(w.ws, { type: 'link-ok', id: ws.id, blob, pub: rec.pub || null });
        send(ws, { type: 'link-approved', lid });
        for (const c of conns(ws.id)) send(c, { type: 'devices-changed' });
        return;
      }
      case 'link-deny': {
        const lid = String(m.lid || ''), w = qrWaiters.get(lid);
        if (w) { qrWaiters.delete(lid); if (w.ws.qrLid === lid) w.ws.qrLid = null; send(w.ws, { type: 'link-fail', code: 'denied' }); }
        return;
      }
      case 'link-cancel': {
        const l = links.get(String(m.lid || ''));
        if (l && l.id === ws.id) links.delete(m.lid);
        return;
      }
      case 'devices': {
        const rec = users[ws.id];
        const list = rec.devices.map((d) => ({
          d: shortId(d.h), name: d.name, added: d.added, seen: d.seen,
          online: online.has(ws.id) && online.get(ws.id).has(d.h), current: d.h === ws.dev,
        }));
        send(ws, { type: 'devices', list });
        return;
      }
      case 'device-revoke': {
        const rec = users[ws.id];
        const d = rec.devices.find((x) => shortId(x.h) === String(m.d || ''));
        if (!d) return;
        rec.devices = rec.devices.filter((x) => x !== d);
        delete pending[qkey(ws.id, d.h)];
        savePending(); saveUsers();
        const target = online.get(ws.id) && online.get(ws.id).get(d.h);
        if (target) {
          send(target, { type: 'revoked' });
          try { target.close(4001, 'revoked'); } catch (_) {}
        }
        for (const w of conns(ws.id)) if (w !== target) send(w, { type: 'devices-changed' });
        return;
      }
      case 'privacy': {
        ws.hidden = !!m.hideOnline;
        notifyPresence(ws.id);
        return;
      }
      case 'push-token': {
        const rec = users[ws.id], dev = rec && rec.devices.find((x) => x.h === ws.dev);
        if (dev && typeof m.token === 'string' && m.token.length > 20 && m.token.length < 400) { dev.fcm = m.token; saveUsers(); }
        else if (dev && !m.token && dev.fcm) { delete dev.fcm; saveUsers(); }
        return;
      }
      case 'avatar': {
        const d = String(m.data || '');
        if (!d || d.length > 60000) return;
        users[ws.id].avatar = d;
        saveUsers();
        const set = watchers.get(ws.id);
        if (set) for (const w of set) send(w, { type: 'avatar', id: ws.id, data: d });
        return;
      }
      case 'status': {
        // статус (stories) получают те, кто подписан на автора
        const set = watchers.get(ws.id);
        const out = { type: 'status', from: ws.id, sid: String(m.sid || '').slice(0, 60), text: String(m.text || '').slice(0, 500), color: m.color | 0, time: Date.now() };
        if (typeof m.img === 'string' && m.img.length > 100 && m.img.length <= STORY_IMG_MAX) out.img = m.img;   // фото-статус: JPEG в base64
        // репост чужого статуса: кто автор оригинала и когда он был опубликован
        if (typeof m.rf === 'string' && ID_RE.test(m.rf) && Number(m.rt) > 0) { out.rf = m.rf; out.rt = Number(m.rt); }
        // статусы живут 24 часа и хранятся на сервере, чтобы контакты видели их и после входа в сеть
        const rec = users[ws.id];
        if (rec && out.sid) {
          const day = Date.now() - 24 * 3600 * 1000;
          rec.stories = (rec.stories || []).filter((x) => x.time >= day && x.sid !== out.sid).concat([{ sid: out.sid, text: out.text, color: out.color, time: out.time, ...(out.img ? { img: out.img } : {}), ...(out.rf ? { rf: out.rf, rt: out.rt } : {}) }]).slice(-8);
          saveUsers();
        }
        if (set) for (const w of set) send(w, out);
        return;
      }
      case 'status-comment': {
        const aid = String(m.author || '').toLowerCase(), sid = String(m.sid || '').slice(0, 60);
        const text = String(m.text || '').trim().slice(0, COMMENT_MAX);
        const st = findStory(aid, sid);
        if (!st || !text || !canSeeStory(ws.id, aid)) return;
        const cid = String(m.cid || '').replace(/[^A-Za-z0-9_-]/g, '').slice(0, 40) || crypto.randomUUID();
        st.comments = st.comments || [];
        if (st.comments.some((c) => c.cid === cid)) return;
        if (st.comments.length >= STORY_COMMENTS_MAX) st.comments.shift();
        const c = { cid, from: ws.id, text, time: Date.now() };
        st.comments.push(c); saveUsers();
        storyFanout(aid, { type: 'status-comment', author: aid, sid, cid, from: c.from, text, time: c.time });
        return;
      }
      case 'status-comment-del': {
        const aid = String(m.author || '').toLowerCase(), sid = String(m.sid || '').slice(0, 60), cid = String(m.cid || '');
        const st = findStory(aid, sid);
        const c = st && (st.comments || []).find((x) => x.cid === cid);
        if (!c || (c.from !== ws.id && aid !== ws.id)) return;     // удалить может автор комментария или автор статуса
        st.comments = st.comments.filter((x) => x.cid !== cid); saveUsers();
        storyFanout(aid, { type: 'status-comment-del', author: aid, sid, cid });
        return;
      }
      case 'status-react': {
        const aid = String(m.author || '').toLowerCase(), sid = String(m.sid || '').slice(0, 60);
        const st = findStory(aid, sid);
        if (!st || aid === ws.id || !canSeeStory(ws.id, aid)) return;
        const emoji = String(m.emoji || '').slice(0, 8);
        st.reacts = st.reacts || {}; st.views = st.views || {};
        if (emoji) st.reacts[ws.id] = emoji; else delete st.reacts[ws.id];
        if (!st.views[ws.id]) st.views[ws.id] = Date.now();     // реакция тоже считается просмотром
        saveUsers();
        for (const w of conns(aid)) send(w, { type: 'status-react', from: ws.id, sid, emoji, time: st.views[ws.id] });
        return;
      }
      case 'status-view': {
        const aid = String(m.author || '').toLowerCase(), sid = String(m.sid || '').slice(0, 60);
        const st = findStory(aid, sid);
        if (!st || aid === ws.id || !canSeeStory(ws.id, aid)) return;
        st.views = st.views || {};
        if (st.views[ws.id]) return;
        st.views[ws.id] = Date.now(); saveUsers();
        for (const w of conns(aid)) send(w, { type: 'status-view', from: ws.id, sid, time: st.views[ws.id] });
        return;
      }
      case 'status-del': {
        const sid = String(m.sid || ''), rec = users[ws.id];
        if (rec && rec.stories) { rec.stories = rec.stories.filter((x) => x.sid !== sid); saveUsers(); }
        const set = watchers.get(ws.id);
        if (set) for (const w of set) send(w, { type: 'status-del', from: ws.id, sid });
        return;
      }
      default: {
        if (!RELAY_TYPES.has(m.type)) return;
        const to = String(m.to || '').toLowerCase();
        const self = to === ws.id;               // «себе» = другим своим устройствам (синхронизация)
        const out = Object.assign({}, m, { from: ws.id, to });
        delete out.token;
        if (QUEUE_TYPES.has(m.type)) out.ts = Date.now();
        const rec = users[to];
        if (!rec) { send(ws, { type: 'undelivered', to, kind: m.type, id: m.id }); return; }
        const live = online.get(to) || new Map();
        let delivered = 0, queued = 0, pushed = 0;
        const isCall = m.type === 'call-offer';
        for (const d of rec.devices) {
          if (self && d.h === ws.dev) continue;
          const w = live.get(d.h);
          if (w) { send(w, out); delivered++; }
          else if (QUEUE_TYPES.has(m.type)) { enqueue(qkey(to, d.h), out); queued++; if (m.type === 'msg') wakeDevice(to, d, 'msg'); }
          else if (isCall && d.fcm) { out.ts = Date.now(); enqueue(qkey(to, d.h), out); pushed++; wakeDevice(to, d, 'call'); }
          else if (m.type === 'call-end' || m.type === 'call-taken') {   // вызов отменён, пока устройство спало: убираем его из очереди
            const key = qkey(to, d.h), l = pending[key];
            if (l) { pending[key] = l.filter((x) => !(x.out.type === 'call-offer' && x.out.from === ws.id)); if (!pending[key].length) delete pending[key]; savePending(); }
          }
        }
        if (!delivered && !queued && !pushed && !self) { send(ws, { type: 'undelivered', to, kind: m.type, id: m.id }); return; }
        if (!delivered && queued) send(ws, { type: 'queued', to, kind: m.type, id: m.id });
      }
    }
  });

  ws.on('close', () => {
    if (ws.qrLid && qrWaiters.get(ws.qrLid)?.ws === ws) qrWaiters.delete(ws.qrLid);
    for (const id of ws.subs) { const s = watchers.get(id); if (s) { s.delete(ws); if (!s.size) watchers.delete(id); } }
    if (ws.id) {
      const devs = online.get(ws.id);
      if (devs && devs.get(ws.dev) === ws) {
        devs.delete(ws.dev);
        if (!devs.size) online.delete(ws.id);
        notifyPresence(ws.id);
      }
    }
  });
  ws.on('error', () => {});
});

// keep-alive: рвём «мёртвые» соединения
const hb = setInterval(() => {
  for (const ws of wss.clients) {
    if (!ws.alive) { ws.terminate(); continue; }
    ws.alive = false;
    try { ws.ping(); } catch (_) {}
  }
}, 30000);
wss.on('close', () => clearInterval(hb));

if (require.main === module) {
  const HOST = process.env.HOST || '0.0.0.0';
  server.listen(PORT, HOST, () => console.log(`BAG signaling listening on ${HOST}:${PORT}`));
}
module.exports = { server, wss };

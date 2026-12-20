'use strict';
/**
 * BAG signaling server.
 *
 * Медиа звонков (аудио/видео) через сервер НЕ проходит — это прямое WebRTC-соединение между устройствами.
 * Сервер делает только три вещи:
 *   1. регистрирует BAG ID (id -> секретный токен устройства) и отдаёт присутствие (в сети / не в сети);
 *   2. пересылает служебные сообщения звонков (call-offer / call-answer / ice / call-end ...);
 *   3. пересылает текстовые сообщения, статусы и «печатает…» онлайн-получателю (без хранения истории).
 */
const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { WebSocketServer } = require('ws');

const PORT = Number(process.env.PORT || 8080);
const USERS_FILE = process.env.USERS_FILE || path.join(__dirname, 'users.json');
const ID_RE = /^[a-z0-9_]{4,20}$/;
const MAX_FRAME = Number(process.env.MAX_FRAME || 3 * 1024 * 1024); // вложения идут base64 внутри сообщения
const RELAY_TYPES = new Set([
  'msg', 'ack', 'typing', 'vote',
  'call-offer', 'call-sdp', 'call-answer', 'ice', 'call-end', 'call-reject',
]);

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
const QUEUE_TYPES = new Set(['msg', 'ack', 'vote']);
const QUEUE_MAX_ITEMS = 300;
const QUEUE_MAX_BYTES = 12 * 1024 * 1024;
const QUEUE_TTL_MS = 7 * 24 * 3600 * 1000;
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
function flushPending(ws) {
  const list = pending[ws.id];
  if (!list || !list.length) return;
  delete pending[ws.id];
  savePending();
  const now = Date.now();
  for (const it of list) if (now - it.ts <= QUEUE_TTL_MS) send(ws, it.out);
}

const hash = (t) => crypto.createHash('sha256').update(String(t)).digest('hex');

// ---- онлайн-соединения и подписки на присутствие ----
const online = new Map();        // id -> ws
const watchers = new Map();      // id -> Set<ws>  (кто следит за этим id)

function send(ws, obj) {
  if (ws && ws.readyState === 1) ws.send(JSON.stringify(obj));
}
// «в сети» с учётом того, что пользователь может скрыть своё присутствие
const visibleOnline = (id) => { const w = online.get(id); return !!w && !w.hidden; };
function notifyPresence(id) {
  const set = watchers.get(id);
  if (!set) return;
  const v = visibleOnline(id);
  for (const w of set) send(w, { type: 'presence', id, online: v });
}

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

wss.on('connection', (ws) => {
  ws.id = null;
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
      const rec = users[id];
      if (rec && rec.tokenHash !== hash(m.token)) { send(ws, { type: 'error', code: 'id-taken' }); return; }
      if (!rec) users[id] = { tokenHash: hash(m.token), name: String(m.name || id).slice(0, 40) };
      else if (m.name) rec.name = String(m.name).slice(0, 40);
      saveUsers();
      const prev = online.get(id);
      if (prev && prev !== ws) { try { prev.close(4000, 'replaced'); } catch (_) {} }
      ws.id = id;
      online.set(id, ws);
      ws.hidden = !!m.hidden;
      send(ws, { type: 'hello-ok', id, turn: turnCredentials(id) });
      flushPending(ws);
      notifyPresence(id);
      return;
    }

    if (!ws.id) { send(ws, { type: 'error', code: 'no-hello' }); return; }

    switch (m.type) {
      case 'lookup': {
        const id = String(m.id || '').toLowerCase();
        const rec = users[id];
        send(ws, { type: 'lookup-result', id, found: !!rec, name: rec ? rec.name : null, online: visibleOnline(id) });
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
          if (users[id] && users[id].avatar) send(ws, { type: 'avatar', id, data: users[id].avatar });
        }
        return;
      }
      case 'privacy': {
        ws.hidden = !!m.hideOnline;
        notifyPresence(ws.id);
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
        if (!set) return;
        const out = { type: 'status', from: ws.id, sid: m.sid, text: String(m.text || '').slice(0, 500), color: m.color | 0, time: Date.now() };
        for (const w of set) send(w, out);
        return;
      }
      default: {
        if (!RELAY_TYPES.has(m.type)) return;
        const to = String(m.to || '').toLowerCase();
        const target = online.get(to);
        const out = Object.assign({}, m, { from: ws.id, to });
        delete out.token;
        if (QUEUE_TYPES.has(m.type)) out.ts = Date.now();
        if (!target) {
          if (QUEUE_TYPES.has(m.type) && users[to]) { enqueue(to, out); send(ws, { type: 'queued', to, kind: m.type, id: m.id }); return; }
          send(ws, { type: 'undelivered', to, kind: m.type, id: m.id });
          return;
        }
        send(target, out);
      }
    }
  });

  ws.on('close', () => {
    for (const id of ws.subs) { const s = watchers.get(id); if (s) { s.delete(ws); if (!s.size) watchers.delete(id); } }
    if (ws.id && online.get(ws.id) === ws) {
      online.delete(ws.id);
      notifyPresence(ws.id);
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

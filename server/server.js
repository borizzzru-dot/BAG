'use strict';
/**
 * BAG signaling server.
 *
 * Медиа звонков (аудио/видео) через сервер НЕ проходит — это прямое WebRTC-соединение между устройствами.
 * Сервер делает только три вещи:
 *   1. регистрирует BAG ID (id -> токены устройств, публичный ключ аккаунта) и отдаёт присутствие;
 *   2. пересылает служебные сообщения звонков (call-offer / call-answer / ice / call-end ...);
 *   3. пересылает сообщения (они зашифрованы на устройствах — сервер видит только адресатов и размер)
 *      всем устройствам получателя; для устройств не в сети хранит их до 14 дней;
 *   4. помогает привязать новое устройство к аккаунту (одноразовый код, зашифрованный пакет ключей).
 */
const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { WebSocketServer } = require('ws');

const PORT = Number(process.env.PORT || 8080);
const USERS_FILE = process.env.USERS_FILE || path.join(__dirname, 'users.json');
const { KlipyProvision } = require('./klipy-provision');
const klipy = new KlipyProvision(process.env.BAG_KLIPY_CONFIG_FILE || '/etc/bag/klipy.json', USERS_FILE + '.klipy-access', id => users[id]?.pub);
const ID_RE = /^[a-z0-9_]{4,20}$/;
const FIELD_ID_RE = /^[A-Za-z0-9_-]{1,128}$/;
const str = (v, n, min = 1) => typeof v === 'string' && v.length >= min && v.length <= n;
const idOf = (v) => typeof v === 'string' && ID_RE.test(v.toLowerCase()) ? v.toLowerCase() : null;
const object = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);
const own = (obj, key) => Object.hasOwn(obj, key);
function validPublicKey(pub) {
  if (!str(pub, 512, 80) || !/^[A-Za-z0-9+/]+={0,2}$/.test(pub)) return false;
  try {
    const key = crypto.createPublicKey({ key: Buffer.from(pub, 'base64'), format: 'der', type: 'spki' });
    return key.asymmetricKeyType === 'ec' && key.asymmetricKeyDetails?.namedCurve === 'prime256v1';
  } catch (_) { return false; }
}
const dict = (obj = {}) => Object.assign(Object.create(null), obj);
const LEGACY_FRAME = 6 * 1024 * 1024;
const ROUTING_HEADROOM = 64 * 1024;
const MAX_SUPPORTED_FRAME = 10 * 1024 * 1024;
// A 5 MiB file is base64 encoded inside an AES-GCM envelope that is itself
// base64: approximately 9.32 MB, plus bounded metadata. Keep a hard wire cap.
const configuredFrame = Number(process.env.MAX_FRAME || MAX_SUPPORTED_FRAME);
const MAX_FRAME = Number.isSafeInteger(configuredFrame) && configuredFrame >= 1024
  ? Math.min(configuredFrame, MAX_SUPPORTED_FRAME) : MAX_SUPPORTED_FRAME;
const deviceFrameLimit = (value) => Number.isSafeInteger(value)
  ? Math.max(LEGACY_FRAME + ROUTING_HEADROOM, Math.min(value, MAX_SUPPORTED_FRAME + ROUTING_HEADROOM))
  : LEGACY_FRAME + ROUTING_HEADROOM;
const receiveFrameLimit = (d) => deviceFrameLimit(d?.rxFrameBytes);
const compatibleNewFrame = (d, bytes) => bytes <= receiveFrameLimit(d)
  && (receiveFrameLimit(d) > LEGACY_FRAME + ROUTING_HEADROOM || bytes <= 6_220_000);
const RELAY_TYPES = new Set([
  'msg', 'ack', 'typing', 'vote', 'sync',
  'call-offer', 'call-sdp', 'call-answer', 'ice', 'call-end', 'call-reject', 'call-taken',
]);
const MAX_DEVICES = 5;
const { LargeFiles, CHUNK: LARGE_CHUNK, MIN: LARGE_MIN, MAX: LARGE_MAX } = require('./large-files');
const STORY_IMG_MAX = 160000;
const fcm = require('./fcm').create(process.env.FCM_KEY_FILE || '/var/lib/bag/fcm-key.json');
if (fcm) console.log('FCM включён, проект', fcm.project);
const lastWake = new Map();      // «id#устройство» -> время последнего пуша (не чаще раза в 15 с для сообщений)
async function wakeDevice(id, d, kind) {
  if (!fcm || !d.fcm) return false;
  const k = id + '#' + d.h, now = Date.now();
  if (kind !== 'call' && now - (lastWake.get(k) || 0) < 15000) return true;
  lastWake.set(k, now);
  try {
    const token = d.fcm;
    const r = await fcm.wake(token, kind);
    if (r === 'gone' && d.fcm === token) { delete d.fcm; saveUsers(); }
    if (r !== 'ok') lastWake.delete(k);
    return r === 'ok';
  } catch (e) {
    lastWake.delete(k);
    console.error('FCM wake failed:', e.code || e.name);
    return false;
  }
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

// ---- устойчивое хранение: существующие JSON сохраняются в том же формате ----
function readMap(file) {
  try {
    const value = JSON.parse(fs.readFileSync(file, 'utf8'));
    if (!object(value)) throw new Error('ожидался объект JSON: ' + path.basename(file));
    return dict(value);
  } catch (e) {
    if (e.code === 'ENOENT') return dict();
    // Не подменять повреждённый реестр пустым: иначе можно заново захватить чужой ID.
    throw e;
  }
}
function writeAtomic(file, value) {
  const tmp = file + '.tmp-' + process.pid;
  let fd;
  try {
    fd = fs.openSync(tmp, 'w', 0o600);
    fs.writeFileSync(fd, JSON.stringify(value), 'utf8');
    fs.fsyncSync(fd);
    fs.closeSync(fd); fd = undefined;
    fs.renameSync(tmp, file);
    // Синхронизация каталога фиксирует rename при аварийной остановке.
    try {
      const dir = fs.openSync(path.dirname(file), 'r');
      try { fs.fsyncSync(dir); } finally { fs.closeSync(dir); }
    } catch (e) { console.error('directory fsync:', e.code || e.name); }
  } catch (e) {
    if (fd !== undefined) try { fs.closeSync(fd); } catch (_) {}
    try { fs.unlinkSync(tmp); } catch (_) {}
    throw e;
  }
}
function loadUsers() {
  const map = readMap(USERS_FILE);
  for (const [id, rec] of Object.entries(map)) {
    if (!ID_RE.test(id) || !object(rec)) throw new Error('повреждённая запись аккаунта');
    if (!rec.devices) {
      rec.devices = rec.tokenHash ? [{ h: rec.tokenHash, name: 'Устройство', added: Date.now(), seen: 0 }] : [];
      delete rec.tokenHash;
    }
    if (!Array.isArray(rec.devices) || rec.devices.some((d) => !object(d) || !str(d.h, 128))) throw new Error('повреждённый список устройств');
    if (rec.stories) {
      if (!Array.isArray(rec.stories)) throw new Error('повреждённые статусы');
      for (const st of rec.stories) {
        if (!object(st)) throw new Error('повреждённый статус');
        if (st.views) st.views = dict(st.views);
        if (st.reacts) st.reacts = dict(st.reacts);
      }
    }
  }
  return map;
}
let users = loadUsers();

// Deferred attachments: only AES-GCM ciphertext, keyed by authenticated sender,
// recipient, immutable message ID. No metadata or plaintext is stored here.
// Put files on the existing data volume; do not load their contents into RAM at startup.
const FILE_DIR = USERS_FILE + '.files';
const FILE_TTL = 14 * 24 * 3600 * 1000;
const FILE_GLOBAL = 256 * 1024 * 1024;
const FILE_PARTY = 64 * 1024 * 1024;
const FILE_COUNT = 512;
const FILE_NAME = /^([a-z0-9_]{4,20})!([a-z0-9_]{4,20})!([A-Za-z0-9_-]{1,128})\.blob$/;
const fileKey = (from, to, id) => from + '!' + to + '!' + id + '.blob';
const filePath = (from, to, id) => path.join(FILE_DIR, fileKey(from, to, id));
let fileStorageAvailable = true;
try {
  fs.mkdirSync(FILE_DIR, { recursive: true, mode: 0o700 });
  if (!fs.lstatSync(FILE_DIR).isDirectory()) throw Error('invalid attachment store');
  fs.chmodSync(FILE_DIR, 0o700);
} catch (err) {
  fileStorageAvailable = false;
  console.error('attachment store:', err.code || err.name);
}
function syncFileDir() {
  const fd = fs.openSync(FILE_DIR, 'r');
  try { fs.fsyncSync(fd); } finally { fs.closeSync(fd); }
}
function pruneFiles(now = Date.now()) {
  if (!fileStorageAvailable) return [];
  const files = [];
  for (const name of fs.readdirSync(FILE_DIR)) {
    const p = path.join(FILE_DIR, name);
    const m = FILE_NAME.exec(name);
    const st = fs.lstatSync(p);
    if (!st.isFile()) continue;
    if (!m) {
      // Remove only our abandoned temporary uploads, never unknown files.
      // Uploads and pruning are synchronous in this single server process.
      // No live writer can be using a leftover temporary file here.
      if (name.endsWith('.bag-upload-tmp')) fs.unlinkSync(p);
      continue;
    }
    if (now - st.mtimeMs > FILE_TTL) { fs.unlinkSync(p); continue; }
    files.push({ name, from: m[1], to: m[2], bytes: st.size });
  }
  return files;
}
function readDeferred(from, to, id) {
  if (!fileStorageAvailable || typeof from !== 'string' || typeof to !== 'string' ||
      typeof id !== 'string' || !ID_RE.test(from) || !ID_RE.test(to) || !FIELD_ID_RE.test(id)) return null;
  const p = filePath(from, to, id);
  try {
    const st = fs.lstatSync(p);
    if (!st.isFile() || st.size < 1 || st.size > MAX_SUPPORTED_FRAME ||
        Date.now() - st.mtimeMs > FILE_TTL) return null;
    const raw = fs.readFileSync(p, 'utf8'), sep = raw.indexOf('\n');
    if (sep < 36 || sep > 32768) return null;
    const manifest = raw.slice(0, sep), enc = raw.slice(sep + 1);
    return str(enc, MAX_SUPPORTED_FRAME, 500000) ? { manifest, enc } : null;
  } catch (e) { if (e.code === 'ENOENT') return null; throw e; }
}
function putDeferred(from, to, id, enc, manifest) {
  if (!fileStorageAvailable) return { error: 'storage' };
  const files = pruneFiles();
  const name = fileKey(from, to, id);
  // A retry may use different AES-GCM nonces. Keep the first body AND
  // manifest together; never queue mismatched metadata after retry/ACK.
  if (files.some(f => f.name === name)) {
    const prior = readDeferred(from, to, id);
    if(!prior)return {error:'storage'};
    // Refresh only the authenticated sender's existing immutable body before
    // a new queue acceptance/retry, so a newly accepted manifest cannot
    // point to a nearly expired attachment. Quotas still bound disk usage.
    try {
      const p=filePath(from,to,id), now=new Date();
      fs.utimesSync(p,now,now);
      const fd=fs.openSync(p,'r');try{fs.fsyncSync(fd);}finally{fs.closeSync(fd);}
      return {manifest:prior.manifest};
    }catch(e){console.error('attachment renew:',e.code||e.name);return {error:'storage'};}
  }
  const stored = manifest + '\n' + enc;
  const bytes = Buffer.byteLength(stored);
  const total = files.reduce((n, f) => n + f.bytes, 0);
  const fromBytes = files.filter(f => f.from === from).reduce((n, f) => n + f.bytes, 0);
  const toBytes = files.filter(f => f.to === to).reduce((n, f) => n + f.bytes, 0);
  if (files.length >= FILE_COUNT || total + bytes > FILE_GLOBAL ||
      fromBytes + bytes > FILE_PARTY || toBytes + bytes > FILE_PARTY || bytes > MAX_SUPPORTED_FRAME) return { error: 'file-storage-full' };
  const p = filePath(from, to, id), tmp = p + '.bag-upload-tmp';
  let fd;
  try {
    fd = fs.openSync(tmp, 'w', 0o600);
    fs.writeFileSync(fd, stored, 'utf8'); fs.fsyncSync(fd); fs.closeSync(fd); fd = undefined;
    fs.renameSync(tmp, p); syncFileDir();
    return { manifest };
  } catch (e) {
    if (fd !== undefined) try { fs.closeSync(fd); } catch (_) {}
    try { fs.unlinkSync(tmp); } catch (_) {}
    console.error('attachment persist:', e.code || e.name);
    return { error: 'storage' };
  }
}

// Separate from legacy .files; preserve both directories on backups/rollback.
let largeFiles = null;
try { if (MAX_FRAME >= 512 * 1024) largeFiles = new LargeFiles(USERS_FILE + '.large'); }
catch (e) { console.error('large attachment store:', e.code || e.name); }

let storageFault = false;
function saveUsers() {
  try { writeAtomic(USERS_FILE, users); }
  catch (e) {
    // Не открывать регистрацию при сбое хранилища: старым ID нельзя завладеть заново.
    storageFault = true;
    try { users = loadUsers(); } catch (_) {}
    throw e;
  }
}
// ---- очередь для всех устройств, включая онлайн-клиентов с durableAck ----
const PENDING_FILE = process.env.PENDING_FILE || (USERS_FILE + '.pending');
const QUEUE_TYPES = new Set(['msg', 'ack', 'vote', 'sync']);
const QUEUE_MAX_ITEMS = 1500;
// At least two maximum-sized encrypted attachments can wait per device.
// Keep the global cap unchanged for small VPS installations.
const QUEUE_MAX_BYTES = 22 * 1024 * 1024;
const QUEUE_GLOBAL_MAX = Math.min(128 * 1024 * 1024, Math.max(1024, Number(process.env.QUEUE_GLOBAL_MAX) || 128 * 1024 * 1024));
const QUEUE_TTL_MS = 14 * 24 * 3600 * 1000;
const qkey = (id, h) => id + '#' + h;
const queueTtl = (it) => it.out.type === 'call-offer' ? CALL_QUEUE_MS : QUEUE_TTL_MS;
function validPending(value) {
  for (const list of Object.values(value)) {
    if (!Array.isArray(list) || list.some((it) => !object(it) || !object(it.out) || !Number.isFinite(it.ts))) throw new Error('повреждённая очередь доставки');
    // Старые очереди не содержали deliveryId; миграция выполняется без удаления.
    for (const it of list) {
      if (!str(it.deliveryId, 128)) it.deliveryId = crypto.randomUUID();
      it.bytes = Buffer.byteLength(JSON.stringify(it.out));
    }
  }
  return value;
}
// SQLite is the production default (Node >=22.13). The explicit JSON
// backend is retained for pre-migration tests/rollback only; an existing
// SQLite DB blocks stale JSON fallback even under an incompatible runtime.
const queueMode = process.env.BAG_QUEUE_BACKEND || 'sqlite';
let sqlitePending = null;
if (queueMode === 'json') {
  if (typeof fs.existsSync === 'function' && fs.existsSync(PENDING_FILE + '.sqlite3')) throw Error('SQLite queue exists; offline export/archive required');
} else {
  const { PendingSQLite, wantedBackend } = require('./pending-queue');
  if (wantedBackend(PENDING_FILE,queueMode) !== 'sqlite') throw Error('SQLite runtime required');
  sqlitePending = new PendingSQLite(PENDING_FILE,{globalMax:QUEUE_GLOBAL_MAX,deviceMax:QUEUE_MAX_BYTES,maxItems:QUEUE_MAX_ITEMS});
}
const originalPending = sqlitePending ? dict() : readMap(PENDING_FILE);
const migratePending = !sqlitePending && Object.values(originalPending).some((list) => Array.isArray(list) && list.some((it) => !str(it?.deliveryId, 128)));
let pending = sqlitePending ? null : validPending(originalPending);
if (migratePending) writeAtomic(PENDING_FILE, pending);
const pendingBytes = (list) => (list || []).reduce((a, it) => a + it.bytes, 0);
let ackCleanupDirty = false, ackCleanupRetryAt = 0;
function commitPending(next) {
  // New acceptance still requires the complete queue to reach disk first.
  writeAtomic(PENDING_FILE, next);
  pending = next;
  ackCleanupDirty = false;
  ackCleanupRetryAt = 0;
}
// Recipient durable ACK already means its copy is saved. Batch only removal
// of ACKed entries. A crash before this flush may replay an idempotent envelope,
// never lose a queued message. Any intervening enqueue commits removals too.
function flushAckCleanup() {
  if (Date.now()<ackCleanupRetryAt || (!sqlitePending && !ackCleanupDirty)) return;
  try {
    if(sqlitePending)sqlitePending.flushAck();else commitPending(pending);
    ackCleanupRetryAt=0;
  }
  catch (e) { ackCleanupRetryAt=Date.now()+2000;console.error('ACK cleanup persist:',e.code||e.name); }
}
const ackCleanupSweep=setInterval(flushAckCleanup,250);
ackCleanupSweep.unref();
function freshPendingSnapshot() {
  const next = dict(pending), now = Date.now();
  let changed = false;
  for (const [key, list] of Object.entries(next)) {
    const fresh = list.filter((it) => now - it.ts <= queueTtl(it));
    if (fresh.length === list.length) continue;
    changed = true;
    if (fresh.length) next[key] = fresh; else delete next[key];
  }
  return {next,changed};
}
function prunePending() {
  if(sqlitePending){sqlitePending.prune();return;}
  const {next,changed}=freshPendingSnapshot();
  if (changed) commitPending(next);
}
function removePending(key, predicate, durableRecipientAck=false) {
  const list = pending[key];
  if (!list) return;
  const rest = list.filter((it) => !predicate(it));
  if (rest.length === list.length) return;
  const next = dict(pending);
  if (rest.length) next[key] = rest; else delete next[key];
  if(durableRecipientAck){pending=next;ackCleanupDirty=true;}
  else commitPending(next);
}
function enqueueMany(keys, out, senderDevice) {
  if(sqlitePending)return sqlitePending.enqueueMany(keys,out,senderDevice);
  const fresh=freshPendingSnapshot();
  const next = fresh.next, accepted = [], rejected = [];
  let total = Object.values(next).reduce((n, list) => n + pendingBytes(list), 0);
  const bytes = Buffer.byteLength(JSON.stringify(out));
  const stable = out.opId || (['msg', 'sync', 'ack'].includes(out.type) ? out.id : null);
  let changed = fresh.changed;
  for (const key of keys) {
    const list = next[key] || [];
    const deliveryId = stable
      ? hash(JSON.stringify([key, out.from, senderDevice, out.type, stable]))
      : crypto.randomUUID();
    if (list.some((it) => it.deliveryId === deliveryId)) { accepted.push(key); continue; }
    // Никакой тихой потери уже поставленных сообщений при переполнении.
    if (list.length >= QUEUE_MAX_ITEMS || pendingBytes(list) + bytes > QUEUE_MAX_BYTES || total + bytes > QUEUE_GLOBAL_MAX) {
      rejected.push(key); continue;
    }
    next[key] = list.concat([{ ts: Date.now(), bytes, out, deliveryId }]);
    total += bytes; accepted.push(key); changed = true;
  }
  if (changed) commitPending(next);
  return { accepted, rejected };
}
function pendingLatestMessage(key,now=Date.now()) {
  if(sqlitePending)return sqlitePending.latestMessage(key,now);
  const messages=(pending[key]||[]).filter(it=>it.out.type==='msg' && now-it.ts<=QUEUE_TTL_MS);
  return messages[messages.length-1]?.deliveryId;
}
function pendingMessageKeys(now=Date.now()) {
  return sqlitePending ? sqlitePending.keysWithMessages(now) : Object.keys(pending);
}
function pendingAck(key,id) {
  if(sqlitePending)sqlitePending.ack(key,id);
  else removePending(key,it=>it.deliveryId===id&&QUEUE_TYPES.has(it.out.type),true);
}
function pendingRemoveId(key,id) {
  if(sqlitePending)sqlitePending.removeId(key,id);
  else removePending(key,it=>it.deliveryId===id);
}
function pendingRemoveDevice(key) {
  if(sqlitePending)sqlitePending.removeAll(key);
  else removePending(key,()=>true);
}
function pendingRemoveCalls(key,predicate) {
  if(sqlitePending)sqlitePending.removeCallOffers(key,predicate);
  else removePending(key,predicate);
}
// A live WebSocket is not proof the recipient's Android process can receive.
// Only retry pushes for durable, unacknowledged messages. Bound memory and
// concurrent HTTP requests, and use the existing per-device throttle.
const pendingWakes = new Map();
let fallbackActive = 0;
function schedulePendingWake(id,d,delay=3000) {
  if (!fcm || !d?.fcm) return;
  const key=qkey(id,d.h);
  const latest=pendingLatestMessage(key);
  if (!latest) return;
  const current=pendingWakes.get(key);
  if (current) {
    if (current.latest !== latest && current.tries >= 2) {
      current.due=Date.now()+delay; current.tries=0;
    }
    current.latest=latest;
    return;
  }
  if (pendingWakes.size < 4096) pendingWakes.set(key,{id,h:d.h,due:Date.now()+delay,tries:0,latest});
}
function sweepPendingWakes(){
  const now=Date.now();
  for(const [key,wake] of pendingWakes){
    if(wake.due>now)continue;
    const d=users[wake.id]?.devices.find(x=>x.h===wake.h);
    const hasMessage=!!pendingLatestMessage(key,now);
    if(!d?.fcm||!hasMessage||wake.tries>=2){pendingWakes.delete(key);continue;}
    if(fallbackActive>=16)break;
    const last=lastWake.get(key)||0;
    if(last&&now-last<15000){wake.due=last+15000;continue;}
    wake.tries++;wake.due=now+30000*wake.tries;fallbackActive++;
    void wakeDevice(wake.id,d,'msg').finally(()=>{fallbackActive--;});
  }
}
const wakeSweep=setInterval(()=>{
  try{sweepPendingWakes();}
  catch(e){console.error('pending wake read:',e.code||e.name);}
},1000);
wakeSweep.unref();
// A restart must not strand persisted messages for sleeping devices.
if (fcm) {
  for (const key of pendingMessageKeys()) {
    if (pendingWakes.size >= 4096) break;
    const split=key.indexOf('#');
    if (split < 0) continue;
    const id=key.slice(0,split), h=key.slice(split+1);
    const d=users[id]?.devices.find(x=>x.h===h);
    if (pendingLatestMessage(key)) schedulePendingWake(id,d,1000);
  }
}
const inFlightLimit = 4;
function flushPending(ws) {
  if (!ws.id || ws.readyState !== 1) return;
  try { flushPendingFrames(ws); }
  catch(e) {
    // Storage read failures never acknowledge/delete queued data. End the
    // affected transport so reconnect can retry; no exception escapes a
    // WebSocket callback or timer into the Node process.
    console.error('queue read:',e.code||e.name);
    try{ws.terminate();}catch(_){}
  }
}
function flushPendingFrames(ws) {
  if (!ws.id || ws.readyState !== 1) return;
  const key = qkey(ws.id, ws.dev);
  const now = Date.now();
  const list = sqlitePending ? sqlitePending.meta(key,now) : (pending[key] || []);
  const typeOf=it=>it.type||it.out.type;
  // SQLite loads only bounded metadata here; decrypt one eligible wire frame
  // at a time, never all 22 MiB per device or 128 MiB of the global queue.
  const ordered = list.filter(it=>typeOf(it)==='call-offer').concat(list.filter(it=>typeOf(it)!=='call-offer'));
  for (const meta of ordered) {
    if (ws.inFlight.size >= inFlightLimit || ws.bufferedAmount > MAX_FRAME) break;
    if (ws.inFlight.has(meta.deliveryId) || (sqlitePending ? now>meta.expires : now-meta.ts>queueTtl(meta))) continue;
    // A client may downgrade after the attachment was queued. Retain the
    // unacknowledged item until it upgrades; never poison its reconnect loop.
    if (meta.bytes + 512 > ws.rxFrameBytes) continue;
    const it=sqlitePending ? sqlitePending.get(key,meta.deliveryId) : meta;
    if(!it)continue;
    const waitForAck = ws.durableAck && QUEUE_TYPES.has(it.out.type);
    let restored = it.out;
    if (it.out.largeFile && !ws.chunkedFiles) continue; // no eager giant-frame fallback
    if (it.out.fileDeferred && !ws.deferredFiles) {
      // Downgrade after queuing: restore the original envelope only if the
      // older client can receive it; otherwise it waits safely for upgrade.
      let enc;
      try { enc = readDeferred(it.out.from, ws.id, it.out.id)?.enc; } catch (_) { continue; }
      if (!enc || enc.length + 1024 > ws.rxFrameBytes ||
          (ws.rxFrameBytes <= LEGACY_FRAME + ROUTING_HEADROOM && enc.length + 1024 > 6_220_000)) continue;
      restored = { ...it.out, enc }; delete restored.fileDeferred;
    }
    ws.inFlight.set(it.deliveryId, now);
    const out = waitForAck ? { ...restored, deliveryId: it.deliveryId } : restored;
    const sent = send(ws, out, (err) => {
      if (err) { ws.inFlight.delete(it.deliveryId); try { ws.terminate(); } catch (_) {} return; }
      if (waitForAck) return;
      // Старый клиент: только подтверждение успешной отправки WebSocket (не сохранения).
      try { pendingRemoveId(key,it.deliveryId); }
      catch (e) { console.error('legacy queue persist:', e.code || e.name); ws.terminate(); return; }
      ws.inFlight.delete(it.deliveryId);
      flushPending(ws);
    });
    if (!sent) { ws.inFlight.delete(it.deliveryId); break; }
  }
}

const hash = (t) => crypto.createHash('sha256').update(String(t)).digest('hex');

// ---- онлайн-соединения и подписки на присутствие ----
const online = new Map();        // id -> Map<devHash, ws>   (у аккаунта может быть несколько устройств)
const watchers = new Map();      // id -> Set<ws>  (кто следит за этим id)
const links = new Map();         // lid -> { id, blob, exp }  одноразовые коды привязки устройств
const qrWaiters = new Map();     // lid -> { ws, h, device, ip, exp }  новые устройства, которые показывают QR и ждут подтверждения с телефона
const qrSweep = () => { const t = Date.now(); for (const [k, v] of qrWaiters) if (v.exp < t || v.ws.readyState !== 1) { qrWaiters.delete(k); if (v.ws.qrLid === k) v.ws.qrLid = null; } };

function send(ws, obj, callback) {
  if (!ws || ws.readyState !== 1) return false;
  if (ws.bufferedAmount > 2 * MAX_FRAME) { try { ws.close(1013, 'backpressure'); } catch (_) {} return false; }
  try { ws.send(JSON.stringify(obj), callback); return true; }
  catch (_) { return false; }
}
const conns = (id) => Array.from((online.get(id) || new Map()).values());
// ---- статусы: комментарии, реакции, просмотры ----
const STORY_COMMENTS_MAX = 200, COMMENT_MAX = 300;
const storyDay = () => Date.now() - 24 * 3600 * 1000;
const findStory = (aid, sid) => { const r = users[aid]; return r && r.stories ? r.stories.find((x) => x.sid === sid && x.time >= storyDay()) || null : null; };
// статус видит автор и те, кто на него подписан (так же, как сам статус)
const audienceAllows = (viewer, aid) => viewer === aid || (users[aid]?.storyAudience !== 'contacts' || (users[aid]?.storyContacts || []).includes(viewer));
const canSeeStory = (viewer, aid) => viewer === aid || (audienceAllows(viewer, aid) && Array.from(watchers.get(aid) || []).some((w) => w.id === viewer));
function storyMsg(id, s) {
  return { type: 'status', from: id, sid: s.sid, text: s.text, color: s.color, time: s.time, ...(s.img ? { img: s.img } : {}), ...(s.rf ? { rf: s.rf, rt: s.rt } : {}) };
}
// комментарии получают автор (на всех его устройствах) и все подписчики
function storyFanout(aid, obj) {
  const done = new Set();
  for (const w of watchers.get(aid) || []) if (audienceAllows(w.id, aid)) { done.add(w); send(w, obj); }
  for (const w of conns(aid)) if (!done.has(w)) send(w, obj);
}
function sendStoryExtras(ws, aid, s, forAuthor) {
  // снимок комментариев целиком: клиент заменяет им свой список, поэтому удалённые, пока он был офлайн, тоже исчезают
  send(ws, { type: 'status-comments', author: aid, sid: s.sid, revision: s.commentsRevision || 0, list: (s.comments || []).map((c) => ({ cid: c.cid, from: c.from, text: c.text, time: c.time })) });
  if (forAuthor && (s.views || s.reacts)) send(ws, { type: 'status-stats', sid: s.sid, views: s.views || {}, reacts: s.reacts || {} });
}
function sendStorySnapshot(ws, aid) {
  const stories = audienceAllows(ws.id, aid) ? (users[aid]?.stories || []).filter((s) => s.time >= storyDay()) : [];
  send(ws, { type: 'statuses-snapshot', from: aid, ids: stories.map((s) => s.sid) });
  for (const s of stories) { send(ws, storyMsg(aid, s)); sendStoryExtras(ws, aid, s, ws.id === aid); }
}
function updateAudience(id, m, initial = false) {
  const rec = users[id];
  // Reconnecting another device must not reset an account-wide private audience.
  const changeAudience = initial ? !rec.storyAudience : m.storyAudienceUpdate === true;
  const changeContacts = !initial && m.storyContactsUpdate === true;
  if (!changeAudience && !changeContacts) return false;
  const next = changeAudience ? m.storyAudience : rec.storyAudience;
  if (next !== 'contacts' && next !== 'public') return false;
  if (next === 'contacts' && !Array.isArray(m.storyContacts)) return false;
  const oldAllowed = new Map(Array.from(watchers.get(id) || [], (w) => [w, audienceAllows(w.id, id)]));
  rec.storyAudience = next;
  rec.storyContacts = next === 'contacts' ? [...new Set(m.storyContacts.map(idOf).filter(Boolean))].slice(0, 1000) : [];
  return oldAllowed;
}
function fanoutAudience(id, oldAllowed) {
  if (!oldAllowed) return;
  for (const [w, hadAccess] of oldAllowed) {
    const maySee = audienceAllows(w.id, id);
    if (hadAccess && !maySee) {
      for (const s of users[id]?.stories || []) send(w, { type: 'status-del', from: id, sid: s.sid });
      send(w, { type: 'statuses-snapshot', from: id, ids: [] });
    } else if (!hadAccess && maySee) sendStorySnapshot(w, id);
  }
}
// A short grace interval bridges only unexpected transport loss. It is a
// display hint, never a substitute for a live socket when delivering messages.
const presenceGrace = new Map();
const PRESENCE_GRACE_MS = 4000;
const actualVisible = (id) => conns(id).some(w => w.readyState === 1 && !w.hidden &&
  users[id]?.devices.some(d => d.h === w.dev));
const visibleOnline = (id) => actualVisible(id) || (presenceGrace.get(id) || 0) > Date.now();
function sendPresence(w, id, force = false) {
  const v = visibleOnline(id);
  if (force || w.presenceSent.get(id) !== v) {
    if (send(w, { type: 'presence', id, online: v })) w.presenceSent.set(id, v);
  }
}
function notifyPresence(id) {
  for (const w of watchers.get(id) || []) sendPresence(w, id);
}
function updatePresence(id, grace = false) {
  if (actualVisible(id)) presenceGrace.delete(id);
  else if (grace && (presenceGrace.has(id) || presenceGrace.size < 5000)) presenceGrace.set(id, Date.now() + PRESENCE_GRACE_MS);
  else presenceGrace.delete(id);
  notifyPresence(id);
}
const presenceSweep = setInterval(() => {
  const now = Date.now();
  for (const [id, deadline] of presenceGrace) if (now >= deadline) {
    presenceGrace.delete(id);
    notifyPresence(id);
  }
}, 250);
presenceSweep.unref();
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
let fileDownloadsActive = 0;
const FILE_DOWNLOAD_CONCURRENCY = 4;
const ipRate = new Map(), accountRate = new Map();
function overRate(map, key, now, limit, window) {
  let r = map.get(key);
  if (!r || now - r.start >= window) { r = { start: now, count: 0 }; map.set(key, r); }
  return ++r.count > limit;
}
function relayValid(m) {
  if (!idOf(m.to)) return false;
  if (QUEUE_TYPES.has(m.type) && (!str(m.id, 128) || !FIELD_ID_RE.test(m.id))) return false;
  if (own(m, 'opId') && (!str(m.opId, 128) || !FIELD_ID_RE.test(m.opId))) return false;
  for (const key of ['cid', 'gid']) if (own(m, key) && (!str(m[key], 128) || !FIELD_ID_RE.test(m[key]))) return false;
  if (own(m, 'toDevice') && (typeof m.toDevice !== 'string' || !/^[a-f0-9]{12}$/.test(m.toDevice) || !(m.type.startsWith('call-') || m.type === 'ice'))) return false;
  if (own(m, 'enc') && !str(m.enc, MAX_FRAME)) return false;
  if (own(m, 'deferredEnc') && (m.type !== 'msg' || !str(m.enc, MAX_FRAME, 500000) ||
      !str(m.deferredEnc, 32768, 36) || !/^[A-Za-z0-9+/=]+$/.test(m.enc) ||
      !/^[A-Za-z0-9+/=]+$/.test(m.deferredEnc))) return false;
  if (['msg', 'vote', 'sync'].includes(m.type) && !m.enc && !str(m.text, MAX_FRAME, 0)) return false;
  if (m.type === 'call-offer' || m.type === 'call-answer') {
    if (!m.enc && !str(m.sdp, 1024 * 1024) && !(m.type === 'call-offer' && m.g === 'inv' && Array.isArray(m.members))) return false;
  }
  return true;
}
function acceptStatus(ws, m, to) {
  if (ws.durableAck && str(m.opId, 128) && FIELD_ID_RE.test(m.opId)) send(ws, { type: 'accepted', kind: m.type, id: m.sid, to, opId: m.opId });
}
function rejectStatus(ws, m, to, reason) {
  if (ws.durableAck && str(m.opId, 128) && FIELD_ID_RE.test(m.opId)) {
    send(ws, { type: 'undelivered', kind: m.type, id: m.sid, to, opId: m.opId, reason });
  }
}
function undelivered(ws, m, to, reason) {
  send(ws, { type: 'undelivered', to, kind: m.type, id: m.id, ...(m.opId ? { opId: m.opId } : {}), ...(m.cid ? { cid: m.cid } : {}), ...(m.gid ? { gid: m.gid } : {}), ...(reason ? { reason } : {}) });
}

wss.on('connection', (ws, req) => {
  ws.id = null;
  // Заголовки прокси не являются доверенными автоматически.
  const remote = (req && req.socket && req.socket.remoteAddress) || '';
  ws.ip = process.env.TRUST_PROXY === '1'
    ? String(req?.headers?.['x-forwarded-for'] || '').split(',')[0].trim().slice(0, 64) || remote
    : remote;
  if (wss.clients.size > 5000 || overRate(ipRate, 'conn:' + ws.ip, Date.now(), 300, 60000)) { ws.close(1013, 'rate limit'); return; }
  ws.subs = new Set();
  ws.presenceSent = new Map();
  ws.inFlight = new Map();
  ws.missedPongs = 0;
  ws.on('pong', () => { ws.missedPongs = 0; });

  ws.on('message', (raw) => {
    // Ограничения сообщений на соединение, IP и аккаунт.
    const now = Date.now();
    if (!ws.win || now - ws.win > 10000) { ws.win = now; ws.cnt = 0; }
    if (overRate(ipRate, 'msg:' + ws.ip, now, 10000, 10000) || (ws.id && overRate(accountRate, ws.id, now, 3000, 10000))) { ws.close(1013, 'rate limit'); return; }
    let m;
    try { m = JSON.parse(raw.toString()); } catch (_) { return; }
    if (!object(m) || !str(m.type, 40)) return;
    // ACK поступают пачкой после восстановления соединения, лимит отправки применяется отдельно.
    if (!['delivery-ack','large-put','large-get'].includes(m.type) && ++ws.cnt > 150) { send(ws, { type: 'error', code: 'rate-limit' }); ws.close(1013, 'rate limit'); return; }
    try {
    if (storageFault) { send(ws, { type: 'error', code: 'storage-unavailable' }); ws.close(1013, 'storage unavailable'); return; }
    if (m.type === 'hello') {
      if (ws.id) { send(ws, { type: 'error', code: 'already-hello' }); return; }
      const id = idOf(m.id);
      if (!id || !str(m.token, 256)) { send(ws, { type: 'error', code: 'bad-id' }); return; }
      if (m.pub && !validPublicKey(m.pub)) { send(ws, { type: 'error', code: 'bad-key' }); return; }
      const h = hash(m.token);
      let rec = users[id];
      if (!rec) {
        if (m.token.length < 16 || overRate(ipRate, 'register:' + ws.ip, now, 120, 60000)) { send(ws, { type: 'error', code: 'bad-token' }); return; }
        rec = users[id] = { name: String(m.name || id).slice(0, 40), devices: [{ h, name: String(m.device || 'Устройство').slice(0, 40), added: Date.now(), seen: Date.now(), ...(typeof m.fcm === 'string' && m.fcm.length > 20 && m.fcm.length < 400 ? { fcm: m.fcm } : {}) }] };
      } else {
        const dev = rec.devices.find((d) => d.h === h);
        if (!dev) { send(ws, { type: 'error', code: 'id-taken' }); return; }
        dev.seen = Date.now();
        if (typeof m.fcm === 'string' && m.fcm.length > 20 && m.fcm.length < 400) dev.fcm = m.fcm;
        if (m.name) rec.name = String(m.name).slice(0, 40);
      }
      // открытый ключ аккаунта фиксируется первым устройством и дальше не меняется
      if (!rec.pub && m.pub) rec.pub = m.pub;
      // Only the authenticated device may advertise its receive capability.
      // Refresh it on every hello, including when the app is downgraded.
      const rxFrameBytes = deviceFrameLimit(m.rxFrameBytes);
      rec.devices.find(d => d.h === h).rxFrameBytes = rxFrameBytes;
      rec.devices.find(d => d.h === h).deferredFiles = m.deferredFiles === true && m.durableAck === true;
      rec.devices.find(d => d.h === h).chunkedFiles = m.chunkedFiles === true && m.durableAck === true && m.deferredFiles === true;
      const audience = updateAudience(id, m, true);
      saveUsers();
      fanoutAudience(id, audience);
      const devs = online.get(id) || new Map();
      const prev = devs.get(h);
      devs.set(h, ws);
      online.set(id, devs);
      if (prev && prev !== ws) { try { prev.close(4000, 'replaced'); } catch (_) {} }
      ws.id = id; ws.dev = h;
      ws.hidden = m.hidden === true || m.hideOnline === true;
      ws.storyViews = m.storyViews !== false;
      ws.rxFrameBytes = rxFrameBytes;
      ws.durableAck = m.durableAck === true;
      ws.deferredFiles = m.deferredFiles === true && ws.durableAck;
      ws.chunkedFiles = !!largeFiles && m.chunkedFiles === true && ws.deferredFiles;
      send(ws, { type: 'hello-ok', id, dev: shortId(h), turn: turnCredentials(id), pub: rec.pub || null, durableAck: ws.durableAck, maxFrameBytes: MAX_FRAME, deferredFiles: fileStorageAvailable && ws.deferredFiles, chunkedFiles: ws.chunkedFiles, maxAttachmentBytes: ws.chunkedFiles ? LARGE_MAX : 5 * 1024 * 1024, storyAudience: rec.storyAudience || 'public', storyContacts: rec.storyContacts || [], storyPolicyGuard: true });
      flushPending(ws);
      if (rec.stories) sendStorySnapshot(ws, id); // свои статусы и статистика на всех устройствах
      updatePresence(id);
      return;
    }

    if (m.type === 'link-join') {
      // новое устройство (ещё без авторизации) присоединяется по коду, созданному на старом устройстве
      ws.badLinks = ws.badLinks || 0;
      if (ws.id) { send(ws, { type: 'link-fail', code: 'already-hello' }); return; }
      const link = links.get(String(m.lid || ''));
      if (!link || link.exp < Date.now() || !str(m.token, 256, 16)) {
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
      if (ws.id) { send(ws, { type: 'link-fail', code: 'already-hello' }); return; }
      const lid = typeof m.lid === 'string' ? m.lid : '', token = m.token;
      if (!/^[a-f0-9]{64}$/.test(lid) || !str(token, 100, 16)) {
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
    // Не принимать события от уже заменённого/отозванного сокета.
    if (online.get(ws.id)?.get(ws.dev) !== ws || !users[ws.id]?.devices.some((d) => d.h === ws.dev)) { ws.close(4001, 'revoked'); return; }

    switch (m.type) {
      case 'klipy-key-get': {
        if (!str(m.rid,128) || !FIELD_ID_RE.test(m.rid) || raw.length > 1024) return;
        const key = overRate(accountRate, 'klipy-key:'+ws.id, now, 30, 60000) ? null : klipy.keyFor(ws.id);
        send(ws, { type:'klipy-key-result', rid:m.rid, ...(key ? { key } : { reason:'unavailable' }) });
        return;
      }
      case 'klipy-admin-auth': {
        if (!str(m.rid,128) || !FIELD_ID_RE.test(m.rid) || raw.length > 2048 || !str(m.password,128)) return;
        const id = ws.id, dev = ws.dev, rid = m.rid;
        ws.klipyAdmin = null;
        klipy.authorize(id,m.password).then(result => {
          // A revoked, replaced or closed socket must never receive a key.
          if (online.get(id)?.get(dev) !== ws || !users[id]?.devices.some(d=>d.h===dev)) return;
          if (result) {
            ws.klipyAdmin = { session:result.session, expires:result.expires, revision:result.revision };
            send(ws,{type:'klipy-admin-result',rid,key:result.key,accounts:result.accounts,session:result.session});
          } else send(ws,{type:'klipy-admin-result',rid,reason:'unavailable'});
        }).catch(()=>{ if(online.get(id)?.get(dev)===ws)send(ws,{type:'klipy-admin-result',rid,reason:'unavailable'}); });
        return;
      }
      case 'klipy-admin-update': {
        if (!str(m.rid,128) || !FIELD_ID_RE.test(m.rid) || raw.length > 2048) return;
        const result = klipy.update(ws.id,ws.klipyAdmin,m.session,m.accounts);
        send(ws,{type:'klipy-admin-result',rid:m.rid,...(result||{reason:'unavailable'})});
        return;
      }
      case 'large-begin':
      case 'large-put':
      case 'large-finish':
      case 'large-get': {
        // Chunk messages use a separate bounded rate and frame cap; the
        // ordinary signaling budget and the legacy file-get path stay intact.
        if (!largeFiles || !ws.chunkedFiles || !str(m.id,128) || !FIELD_ID_RE.test(m.id) ||
            !str(m.rid,128) || !FIELD_ID_RE.test(m.rid) || raw.length > 384 * 1024) return;
        const downloading = m.type === 'large-get';
        const peer = idOf(downloading ? m.from : m.to);
        if (!peer) return;
        const out = { type:'large-result', request:m.type, rid:m.rid, id:m.id, peer };
        const answer = result => send(ws, {...out,...(result.error ? {reason:result.error} : result)});
        if (overRate(accountRate, 'large:'+ws.id, now, 200, 10000) ||
            overRate(accountRate, 'large-device:'+ws.id+':'+ws.dev, now, 100, 10000) ||
            ws.bufferedAmount > 1024*1024) { answer({error:'busy'}); return; }
        try {
          if (!downloading) {
            const rec = users[peer];
            if (!rec) { answer({error:'unknown-account'}); return; }
            const targets = rec.devices.filter(d=>peer!==ws.id||d.h!==ws.dev);
            if (m.type === 'large-begin' && peer===ws.id && !targets.length) { answer({skip:true}); return; }
            if (targets.some(d=>d.chunkedFiles!==true)) { answer({error:'recipient-update-required'}); return; }
            if (m.type === 'large-begin') answer(largeFiles.begin(ws.id,peer,m.id,m.size,m.manifest));
            else if (m.type === 'large-put') answer(largeFiles.put(ws.id,peer,m.id,m.index,m.enc));
            else answer(largeFiles.finish(ws.id,peer,m.id));
            return;
          }
          // Recipient is authenticated by the session; from/id are merely a
          // selector. Never accept a recipient supplied by another user.
          if (ws.fileGetActive || fileDownloadsActive >= FILE_DOWNLOAD_CONCURRENCY) { answer({error:'busy'}); return; }
          const result = largeFiles.get(peer,ws.id,m.id,m.index);
          if (result.error) { answer(result); return; }
          ws.fileGetActive=true; fileDownloadsActive++;
          let released=false;
          const release=()=>{if(released)return;released=true;ws.fileGetActive=false;fileDownloadsActive--;ws.removeListener('close',release);};
          ws.once('close',release);
          if(!send(ws,{...out,...result},release)) release();
        } catch(e) { console.error('large attachment:', e.code||e.name); answer({error:'storage'}); }
        return;
      }
      case 'file-get': {
        const from = idOf(m.from);
        if (!ws.deferredFiles || !from || !str(m.id, 128) || !FIELD_ID_RE.test(m.id) ||
            !str(m.rid, 128) || !FIELD_ID_RE.test(m.rid)) return;
        const result = { type: 'file-result', from, id: m.id, rid: m.rid };
        if (ws.fileGetActive || fileDownloadsActive >= FILE_DOWNLOAD_CONCURRENCY ||
            ws.bufferedAmount > 1024 * 1024 || overRate(accountRate, 'file-get:' + ws.id, now, 6, 60000)) {
          send(ws, { ...result, reason: 'busy' }); return;
        }
        try {
          const enc = readDeferred(from, ws.id, m.id)?.enc;
          if (!enc) { send(ws, { ...result, reason: 'expired-or-unavailable' }); return; }
          if (enc.length + 1024 > ws.rxFrameBytes) { send(ws, { ...result, reason: 'update-required' }); return; }
          ws.fileGetActive = true;
          fileDownloadsActive++;
          let released = false;
          const release = () => {
            if (released) return;
            released = true;
            ws.fileGetActive = false; fileDownloadsActive--;
            ws.removeListener('close', release);
          };
          ws.once('close', release);
          if (!send(ws, { ...result, enc }, release)) release();
        } catch (_) { send(ws, { ...result, reason: 'storage' }); }
        return;
      }
      case 'delivery-ack': {
        if (!ws.durableAck || !str(m.deliveryId, 128) || !ws.inFlight.has(m.deliveryId)) return;
        pendingAck(qkey(ws.id,ws.dev),m.deliveryId);
        ws.inFlight.delete(m.deliveryId);
        flushPending(ws);
        return;
      }
      case 'lookup': {
        const id = idOf(m.id);
        if (!id) { send(ws, { type: 'error', code: 'bad-id' }); return; }
        const rec = users[id];
        send(ws, { type: 'lookup-result', id, found: !!rec, name: rec ? rec.name : null, online: visibleOnline(id), pub: rec ? rec.pub || null : null });
        return;
      }
      case 'subscribe': {
        const ids = new Set((Array.isArray(m.ids) ? m.ids.slice(0, 1000) : []).map(idOf).filter(Boolean));
        if (m.replace === true) for (const id of ws.subs) if (!ids.has(id)) {
          watchers.get(id)?.delete(ws); if (!watchers.get(id)?.size) watchers.delete(id); ws.subs.delete(id); ws.presenceSent.delete(id);
        }
        for (const id of ids) {
          if (!ws.subs.has(id) && ws.subs.size >= 1000) break;
          if (!watchers.has(id)) watchers.set(id, new Set());
          watchers.get(id).add(ws);
          ws.subs.add(id);
          sendPresence(ws, id, true);
          if (users[id] && users[id].pub) send(ws, { type: 'pubkey', id, pub: users[id].pub });
          if (users[id] && users[id].avatar) send(ws, { type: 'avatar', id, data: users[id].avatar });
          sendStorySnapshot(ws, id);
        }
        return;
      }
      case 'unsubscribe': {
        const ids = (Array.isArray(m.ids) ? m.ids.slice(0, 1000) : []).map(idOf).filter(Boolean);
        for (const id of ids) {
          watchers.get(id)?.delete(ws);
          if (!watchers.get(id)?.size) watchers.delete(id);
          ws.subs.delete(id); ws.presenceSent.delete(id);
          send(ws, { type: 'statuses-snapshot', from: id, ids: [] });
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
        if (mine >= 3 || links.size >= 2000 || links.has(lid)) { send(ws, { type: 'link-fail', code: 'too-many-codes' }); return; }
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
        if (rec.devices.length <= 1) { send(ws, { type: 'error', code: 'last-device' }); return; }
        rec.devices = rec.devices.filter((x) => x !== d);
        saveUsers();
        pendingRemoveDevice(qkey(ws.id,d.h));
        const target = online.get(ws.id) && online.get(ws.id).get(d.h);
        if (target) {
          send(target, { type: 'revoked' });
          try { target.close(4001, 'revoked'); } catch (_) {}
        }
        updatePresence(ws.id);
        for (const w of conns(ws.id)) if (w !== target) send(w, { type: 'devices-changed' });
        return;
      }
      case 'privacy': {
        if (typeof m.hideOnline === 'boolean') ws.hidden = m.hideOnline;
        const audience = updateAudience(ws.id, m);
        if (audience) {
          saveUsers(); fanoutAudience(ws.id, audience);
          send(ws, { type: 'privacy-ok', storyAudience: users[ws.id].storyAudience, storyContacts: users[ws.id].storyContacts || [],
            storyAudienceUpdate: m.storyAudienceUpdate === true, storyContactsUpdate: m.storyContactsUpdate === true });
          // Only other authenticated devices of this same account see its ACL.
          for (const other of conns(ws.id)) if (other !== ws) send(other, { type: 'story-policy', storyAudience: users[ws.id].storyAudience, storyContacts: users[ws.id].storyContacts || [] });
        }
        if (typeof m.storyViews === 'boolean') ws.storyViews = m.storyViews;
        // Explicit hide/show takes effect immediately, never held by grace.
        if (typeof m.hideOnline === 'boolean') {
          if (ws.hidden || actualVisible(ws.id)) updatePresence(ws.id);
          else notifyPresence(ws.id);
        }
        return;
      }
      case 'push-token': {
        const rec = users[ws.id], dev = rec && rec.devices.find((x) => x.h === ws.dev);
        if (dev && typeof m.token === 'string' && m.token.length > 20 && m.token.length < 400) {
          if(dev.fcm!==m.token){dev.fcm=m.token;saveUsers();}
        }
        else if (dev && m.token === '' && dev.fcm) { delete dev.fcm; saveUsers(); }
        return;
      }
      case 'avatar': {
        const d = m.data;
        if (!str(d, 60000) || users[ws.id].avatar === d) return;
        users[ws.id].avatar = d;
        saveUsers();
        const set = watchers.get(ws.id);
        if (set) for (const w of set) send(w, { type: 'avatar', id: ws.id, data: d });
        return;
      }
      case 'status': {
        // статус (stories) получают те, кто подписан на автора
        if (!str(m.sid, 60) || !FIELD_ID_RE.test(m.sid)) { rejectStatus(ws, m, ws.id, 'bad-frame'); return; }
        // Optional compare-and-publish for clients advertising a confirmed ACL.
        // Check atomically before persistence/fanout; old Android packets are unchanged.
        if (Object.hasOwn(m, 'expectedStoryAudience') || Object.hasOwn(m, 'expectedStoryContacts')) {
          const audience = users[ws.id].storyAudience || 'public';
          const contacts = audience === 'contacts' ? [...new Set(users[ws.id].storyContacts || [])].sort() : [];
          const expected = Array.isArray(m.expectedStoryContacts) && m.expectedStoryContacts.length <= 1000 && m.expectedStoryContacts.every(id=>idOf(id)===id)
            ? [...new Set(m.expectedStoryContacts.map(idOf).filter(Boolean))].sort() : null;
          if (m.expectedStoryAudience !== audience || expected === null || expected.length !== contacts.length || expected.some((id,i)=>id!==contacts[i])) {
            rejectStatus(ws,m,ws.id,'story-policy-changed'); return;
          }
        }
        const out = { type: 'status', from: ws.id, sid: m.sid, text: String(m.text || '').slice(0, 500), color: m.color | 0, time: Date.now() };
        if (typeof m.img === 'string' && m.img.length > 100 && m.img.length <= STORY_IMG_MAX) out.img = m.img;   // фото-статус: JPEG в base64
        // репост чужого статуса: кто автор оригинала и когда он был опубликован
        if (typeof m.rf === 'string' && ID_RE.test(m.rf) && Number(m.rt) > 0) { out.rf = m.rf; out.rt = Number(m.rt); }
        // статусы живут 24 часа и хранятся на сервере, чтобы контакты видели их и после входа в сеть
        const rec = users[ws.id];
        if (rec && out.sid) {
          const day = Date.now() - 24 * 3600 * 1000;
          const existing = (rec.stories || []).find((st) => st.sid === out.sid && st.time >= day);
          if (existing) { acceptStatus(ws, m, ws.id); return; }
          rec.stories = (rec.stories || []).filter((x) => x.time >= day && x.sid !== out.sid).concat([{ sid: out.sid, text: out.text, color: out.color, time: out.time, ...(out.img ? { img: out.img } : {}), ...(out.rf ? { rf: out.rf, rt: out.rt } : {}) }]).slice(-8);
          saveUsers();
        }
        if (out.sid) storyFanout(ws.id, out);
        acceptStatus(ws, m, ws.id);
        return;
      }
      case 'status-comment': {
        const aid = String(m.author || '').toLowerCase(), sid = String(m.sid || '').slice(0, 60);
        const text = String(m.text || '').trim().slice(0, COMMENT_MAX);
        const st = findStory(aid, sid);
        if (!st) { rejectStatus(ws, m, aid, 'status-unavailable'); return; }
        if (!canSeeStory(ws.id, aid)) { rejectStatus(ws, m, aid, 'forbidden'); return; }
        if (!text) { rejectStatus(ws, m, aid, 'bad-frame'); return; }
        const cid = String(m.cid || '').replace(/[^A-Za-z0-9_-]/g, '').slice(0, 40) || crypto.randomUUID();
        st.comments = st.comments || [];
        if (st.comments.some((c) => c.cid === cid && c.from === ws.id)) { acceptStatus(ws, m, aid); return; }
        if (st.comments.some((c) => c.cid === cid)) { rejectStatus(ws, m, aid, 'forbidden'); return; }
        const removed = st.comments.length >= STORY_COMMENTS_MAX ? st.comments.shift() : null;
        const c = { cid, from: ws.id, text, time: Date.now() };
        st.comments.push(c); st.commentsRevision = (st.commentsRevision || 0) + 1; saveUsers();
        if (removed) storyFanout(aid, { type: 'status-comment-del', author: aid, sid, cid: removed.cid, revision: st.commentsRevision });
        storyFanout(aid, { type: 'status-comment', author: aid, sid, cid, from: c.from, text, time: c.time, revision: st.commentsRevision });
        acceptStatus(ws, m, aid);
        return;
      }
      case 'status-comment-del': {
        const aid = String(m.author || '').toLowerCase(), sid = String(m.sid || '').slice(0, 60), cid = String(m.cid || '');
        const st = findStory(aid, sid);
        const c = st && (st.comments || []).find((x) => x.cid === cid);
        if (!st) { rejectStatus(ws, m, aid, 'status-unavailable'); return; }
        if (!c) { if (canSeeStory(ws.id, aid)) acceptStatus(ws, m, aid); else rejectStatus(ws, m, aid, 'forbidden'); return; }
        if (c.from !== ws.id && aid !== ws.id) { rejectStatus(ws, m, aid, 'forbidden'); return; }     // удалить может автор комментария или автор статуса
        st.comments = st.comments.filter((x) => x.cid !== cid); st.commentsRevision = (st.commentsRevision || 0) + 1; saveUsers();
        storyFanout(aid, { type: 'status-comment-del', author: aid, sid, cid, revision: st.commentsRevision });
        acceptStatus(ws, m, aid);
        return;
      }
      case 'status-react': {
        const aid = String(m.author || '').toLowerCase(), sid = String(m.sid || '').slice(0, 60);
        const st = findStory(aid, sid);
        if (!st) { rejectStatus(ws, m, aid, 'status-unavailable'); return; }
        if (aid === ws.id || !canSeeStory(ws.id, aid)) { rejectStatus(ws, m, aid, 'forbidden'); return; }
        const emoji = String(m.emoji || '').slice(0, 8);
        st.reacts = st.reacts || dict(); st.views = st.views || dict();
        if (emoji) st.reacts[ws.id] = emoji; else delete st.reacts[ws.id];
        if (ws.storyViews !== false && !st.views[ws.id]) st.views[ws.id] = Date.now();
        saveUsers();
        for (const w of conns(aid)) send(w, { type: 'status-react', from: ws.id, sid, emoji, time: st.views[ws.id] || 0 });
        acceptStatus(ws, m, aid);
        return;
      }
      case 'status-view': {
        const aid = String(m.author || '').toLowerCase(), sid = String(m.sid || '').slice(0, 60);
        const st = findStory(aid, sid);
        if (!st) { rejectStatus(ws, m, aid, 'status-unavailable'); return; }
        if (aid === ws.id || !canSeeStory(ws.id, aid)) { rejectStatus(ws, m, aid, 'forbidden'); return; }
        if (ws.storyViews === false) { acceptStatus(ws, m, aid); return; }
        st.views = st.views || dict();
        if (st.views[ws.id]) { acceptStatus(ws, m, aid); return; }
        st.views[ws.id] = Date.now(); saveUsers();
        for (const w of conns(aid)) send(w, { type: 'status-view', from: ws.id, sid, time: st.views[ws.id] });
        acceptStatus(ws, m, aid);
        return;
      }
      case 'status-del': {
        const sid = String(m.sid || ''), rec = users[ws.id];
        if (rec && rec.stories) { rec.stories = rec.stories.filter((x) => x.sid !== sid); saveUsers(); }
        storyFanout(ws.id, { type: 'status-del', from: ws.id, sid });
        acceptStatus(ws, m, ws.id);
        return;
      }
      default: {
        if (!RELAY_TYPES.has(m.type)) return;
        if (!relayValid(m)) { send(ws, { type: 'error', code: 'bad-frame' }); return; }
        const to = idOf(m.to);
        const self = to === ws.id;
        // Не позволять клиенту подменять отправителя, устройство, метки очереди и время.
        const out = { ...m, from: ws.id, fromDevice: shortId(ws.dev), to };
        delete out.token; delete out.deliveryId; delete out.ts; delete out.__proto__; delete out.constructor; delete out.prototype;
        // These fields are negotiated/internal, not sender-selectable routing.
        delete out.deferredEnc; delete out.fileDeferred; delete out.largeFile;
        if (QUEUE_TYPES.has(m.type)) out.ts = Date.now();
        const rec = users[to];
        if (!rec) { undelivered(ws, m, to, 'unknown-account'); return; }
        const live = online.get(to) || new Map();
        const targets = rec.devices.filter((d) => (!self || d.h !== ws.dev) && (!m.toDevice || shortId(d.h) === m.toDevice));
        const isCall = m.type === 'call-offer';
        if (QUEUE_TYPES.has(m.type)) {
          // Only the authenticated sender can bind a complete stored transfer
          // to its message ID, and the original encrypted manifest wins.
          if (m.largeFile === true) {
            if (!largeFiles || !ws.chunkedFiles || !['msg','sync'].includes(m.type) ||
                (m.type==='sync'&&!self) || targets.some(d=>d.chunkedFiles!==true)) {
              undelivered(ws,m,to,'recipient-update-required'); return;
            }
            let manifest;
            try{manifest=largeFiles.retainManifest(ws.id,to,m.id);}
            catch(e){console.error('large attachment renew:',e.code||e.name);undelivered(ws,m,to,'storage');return;}
            if(!manifest){undelivered(ws,m,to,'file-incomplete');return;}
            for(const k of Object.keys(out)) if(!['type','from','fromDevice','to','id','ts'].includes(k)) delete out[k];
            out.enc=manifest; out.largeFile=true;
          }
          // Keep legacy eager delivery if any linked recipient device cannot
          // read the manifest. Persist encrypted body BEFORE accepting/queuing it.
          if (!out.largeFile && m.type === 'msg' && !self && ws.deferredFiles && fileStorageAvailable &&
              m.deferredEnc && targets.length && targets.every(d => d.deferredFiles === true)) {
            const result = putDeferred(ws.id, to, m.id, m.enc, m.deferredEnc);
            if (result.error) { undelivered(ws, m, to, result.error); return; }
            out.enc = result.manifest;
            out.fileDeferred = true;
          }
          // Large frames cannot be delivered to an older client. Reject before
          // enqueue, rather than let that client disconnect on the same frame
          // repeatedly and strand unrelated messages. Upgrade then retry.
          const neededBytes = Buffer.byteLength(JSON.stringify(out)) + 512;
          if (targets.some(d => ws.rxFrameBytes > LEGACY_FRAME + ROUTING_HEADROOM ? !compatibleNewFrame(d, neededBytes) : neededBytes > receiveFrameLimit(d))) {
            undelivered(ws, m, to, 'recipient-update-required'); return;
          }
          let result;
          try { result = enqueueMany(targets.map((d) => qkey(to, d.h)), out, ws.dev); }
          catch (e) { console.error('queue persist:', e.code || e.name); undelivered(ws, m, to, 'storage'); return; }
          // Acceptance depends only on the successful durable enqueue, never
          // recipient serialization, a sleeping socket or an FCM round trip.
          const complete = !result.rejected.length && (targets.length > 0 || self);
          if (complete && ws.durableAck) send(ws, { type: 'accepted', to, kind: m.type, id: m.id, ...(m.opId ? { opId: m.opId } : {}) });
          for (const d of targets) if (result.accepted.includes(qkey(to, d.h))) {
            const w = live.get(d.h);
            if (w?.readyState === 1) {
              flushPending(w);
              if (m.type === 'msg') schedulePendingWake(to,d);
            } else if (m.type === 'msg') {
              void wakeDevice(to, d, 'msg');
              schedulePendingWake(to,d,20000);
            }
          }
          if (!complete) { undelivered(ws, m, to, 'queue-full'); return; }
          if (!targets.some((d) => live.has(d.h)) && targets.length) send(ws, { type: 'queued', to, kind: m.type, id: m.id });
          return;
        }
        let delivered = 0;
        const wake = [];
        for (const d of targets) {
          const w = live.get(d.h), key = qkey(to, d.h);
          if (m.type === 'call-end' || m.type === 'call-taken' || m.type === 'call-reject') {
            const from = m.type === 'call-taken' && self && idOf(m.peer) ? idOf(m.peer) : ws.id;
            pendingRemoveCalls(key, (it) => it.out.type === 'call-offer' && it.out.from === from
              && (!m.cid || it.out.cid === m.cid) && (!m.gid || it.out.gid === m.gid));
          }
          if (w && send(w, out)) delivered++;
          else if (isCall && fcm && d.fcm) wake.push(d);
        }
        if (wake.length) {
          out.ts = Date.now();
          const result = enqueueMany(wake.map((d) => qkey(to, d.h)), out, ws.dev);
          Promise.all(wake.filter((d) => result.accepted.includes(qkey(to, d.h))).map((d) => wakeDevice(to, d, 'call')))
            .then((sent) => { if (!delivered && !sent.some(Boolean) && !self && !wake.some((d) => online.get(to)?.get(d.h)?.readyState === 1)) undelivered(ws, m, to, 'push-failed'); })
            .catch(() => { if (!delivered && !self) undelivered(ws, m, to, 'push-failed'); });
          return;
        }
        if (!delivered && !self) undelivered(ws, m, to, 'offline');
      }
    }
    } catch (e) {
      console.error('frame rejected:', e.code || e.name); // не логировать личные данные
      send(ws, { type: 'error', code: 'request-failed' });
    }
  });

  ws.on('close', (code) => {
    if (ws.qrLid && qrWaiters.get(ws.qrLid)?.ws === ws) qrWaiters.delete(ws.qrLid);
    for (const id of ws.subs) { const s = watchers.get(id); if (s) { s.delete(ws); if (!s.size) watchers.delete(id); } }
    if (ws.id) {
      const devs = online.get(ws.id);
      if (devs && devs.get(ws.dev) === ws) {
        devs.delete(ws.dev);
        if (!devs.size) online.delete(ws.id);
        const dev=users[ws.id]?.devices.find(x=>x.h===ws.dev);
        try{if (pendingLatestMessage(qkey(ws.id,ws.dev))) schedulePendingWake(ws.id,dev,1000);}
        catch(e){console.error('pending wake read:',e.code||e.name);}
        // Explicit logout, privacy changes and device revocation must
        // not make a device appear online. A replacement socket is already
        // excluded above by the identity check.
        const transient = !ws.hidden && ![1000, 1005, 4000, 4001].includes(code)
          && users[ws.id]?.devices.some(d => d.h === ws.dev);
        if (ws.hidden) notifyPresence(ws.id); else updatePresence(ws.id, transient);
      }
    }
  });
  ws.on('error', () => {});
});

// keep-alive: рвём «мёртвые» соединения
const hb = setInterval(() => {
  const now = Date.now();
  try {
    prunePending();
    pruneFiles(now);
    try { largeFiles?.prune(); } catch (e) { console.error("large file maintenance:",e.code||e.name); }
    let changed = false;
    for (const rec of Object.values(users)) if (rec.stories) {
      const fresh = rec.stories.filter((st) => st.time >= storyDay());
      if (fresh.length !== rec.stories.length) { rec.stories = fresh; changed = true; }
    }
    if (changed) saveUsers();
  } catch (e) { console.error('storage maintenance:', e.code || e.name); }
  for (const [key, r] of ipRate) if (now - r.start > 120000) ipRate.delete(key);
  for (const [key, r] of accountRate) if (now - r.start > 120000) accountRate.delete(key);
  for (const [key, ts] of lastWake) if (now - ts > 60000) lastWake.delete(key);
  for (const [key, link] of links) if (link.exp < now) links.delete(key);
  qrSweep();
  for (const ws of wss.clients) {
    // Permit a brief network stall without repeatedly terminating a good
    // connection; large durable frames need longer to be received and saved.
    if (ws.missedPongs >= 2 || Array.from(ws.inFlight || []).some(([, ts]) => now - ts > 150000)) { ws.terminate(); continue; }
    ws.missedPongs++;
    try { ws.ping(); } catch (_) {}
  }
}, 15000);
wss.on('close', () => { clearInterval(hb); clearInterval(wakeSweep); clearInterval(presenceSweep); clearInterval(ackCleanupSweep); flushAckCleanup(); });

if (require.main === module) {
  const HOST = process.env.HOST || '0.0.0.0';
  server.listen(PORT, HOST, () => console.log(`BAG signaling listening on ${HOST}:${PORT}`));
}
module.exports = { server, wss };

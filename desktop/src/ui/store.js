// Локальное хранилище: IndexedDB (сообщения, вложения, профиль без секретов) + секреты через Windows DPAPI (main-процесс).
const DB = 'bag-desktop', KV = 'kv';
let dbp = null;
const db = () => dbp ||= new Promise((res, rej) => {
  const r = indexedDB.open(DB, 1);
  r.onupgradeneeded = () => r.result.createObjectStore(KV);
  r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error);
});
const tx = async (mode, fn) => { const d = await db(); return new Promise((res, rej) => { const t = d.transaction(KV, mode); const out = fn(t.objectStore(KV)); t.oncomplete = () => res(out instanceof IDBRequest ? out.result : out); t.onerror = () => rej(t.error); t.onabort = () => rej(t.error); }); };
export const kvGet = (k) => tx('readonly', (s) => s.get(k));
export const kvSet = (k, v) => tx('readwrite', (s) => { s.put(v, k); });
export const kvDel = (k) => tx('readwrite', (s) => { s.delete(k); });
const kvKeys = () => tx('readonly', (s) => s.getAllKeys());

const BLOB_KINDS = ['photo', 'file', 'music', 'voice', 'vnote'];
const written = new Map();       // ключ → последний записанный JSON (чтобы не писать то, что не менялось)
const blobSaved = new Set();

/**
 * Читает сохранённый аккаунт. Ничего не стирает.
 * { st } — аккаунт загружен; { mirror } — локальная база потеряна, но ключ устройства цел (аккаунт можно поднять без истории);
 * { problem: 'secret' | 'idb', detail } — данные есть, но не открылись; {} — программа запущена впервые.
 */
export async function loadStateEx(native) {
  let meta;
  try { meta = await kvGet('meta'); } catch (e) { return { problem: 'idb', detail: (e && e.message) || String(e) }; }
  let sec = null;
  try { sec = await native.secretGet(); } catch (e) { console.error('secretGet', e); }
  const hasSecret = !!(sec?.priv && sec?.token);
  if (!meta) {
    if (hasSecret && sec.id && sec.pub && sec.serverUrl) return { mirror: sec };
    return {};
  }
  if (!hasSecret) return { problem: 'secret', detail: 'ключ устройства не прочитан (secret.bin и резервная копия недоступны)' };
  try { return { st: await assemble(meta, sec) }; } catch (e) { return { problem: 'idb', detail: (e && e.message) || String(e) }; }
}
export async function loadState(native) { const r = await loadStateEx(native); return r.st || null; }

async function assemble(meta, sec) {
  const st = { ...meta, profile: { ...meta.profile, priv: sec.priv, token: sec.token }, messages: {} };
  for (const peer of Object.keys(st.chats)) {
    const l = await kvGet('m:' + peer); if (Array.isArray(l)) st.messages[peer] = l;
  }
  for (const peer of Object.keys(st.messages)) for (const m of st.messages[peer]) if (m.att?.has) blobSaved.add(m.id);
  // сообщения, ещё не ушедшие на сервер, должны уйти вместе с содержимым
  for (const list of Object.values(st.messages)) for (const m of list) {
    if (m.fromMe && m.status === 'sending' && m.att?.has) { const d = await kvGet('b:' + m.id); if (d) { m.att.data = d; delete m.att.has; } }
  }
  return st;
}

/** Сохраняет только изменившееся. Данные вложений уходят в отдельные записи и освобождаются из памяти. */
export async function saveState(native, st) {
  const { messages, profile, ...rest } = st;
  const { priv, token, ...pub } = profile;
  const meta = JSON.stringify({ ...rest, profile: pub });
  const sec = JSON.stringify({ priv, token, id: pub.id, name: pub.name, bio: pub.bio || '', pub: pub.pub, serverUrl: rest.serverUrl });
  if (written.get('meta') !== meta) { await kvSet('meta', JSON.parse(meta)); written.set('meta', meta); }
  if (written.get('sec') !== sec) { await native.secretSet(JSON.parse(sec)); written.set('sec', sec); }
  for (const [peer, list] of Object.entries(messages)) {
    const slim = [];
    for (const m of list) {
      const a = m.att;
      if (a && BLOB_KINDS.includes(a.kind) && a.data) {
        if (!blobSaved.has(m.id)) { await kvSet('b:' + m.id, a.data); blobSaved.add(m.id); }
        if (m.status !== 'sending') { a.has = true; delete a.data; slim.push(m); }   // освобождаем память
        else slim.push({ ...m, att: { ...a, data: undefined, has: true } });          // ещё не отправлено: данные остаются в памяти
      } else slim.push(m);
    }
    const js = JSON.stringify(slim);
    if (written.get('m:' + peer) !== js) { await kvSet('m:' + peer, JSON.parse(js)); written.set('m:' + peer, js); }
  }
  // удалённые чаты
  for (const k of await kvKeys()) if (typeof k === 'string' && k.startsWith('m:') && !(k.slice(2) in messages)) { await kvDel(k); written.delete(k); }
}
export const getBlob = (id) => kvGet('b:' + id);
export async function wipe(native) { const d = await db(); d.close(); dbp = null; await new Promise((r) => { const q = indexedDB.deleteDatabase(DB); q.onsuccess = q.onerror = q.onblocked = () => r(); }); written.clear(); blobSaved.clear(); await native.secretClear(); }

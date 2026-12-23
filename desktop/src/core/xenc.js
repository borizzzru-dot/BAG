// Шифрование кадров (insertable streams) поверх обычного SRTP: AES-256-GCM, ключ приходит в E2E-запечатанном сигнале.
// Формат кадра: [открытая часть N байт][IV 12][шифртекст+тег 16][маркер 'BAGX']
// Открытая часть нужна, чтобы депакетизатор видеокодека узнавал ключевые кадры.
const MAGIC = [0x42, 0x41, 0x47, 0x58];
const CLEAR = { video: 10, audio: 1 };

export const newKeyBytes = () => crypto.getRandomValues(new Uint8Array(32));
export const importKey = (raw) => crypto.subtle.importKey('raw', raw, 'AES-GCM', false, ['encrypt', 'decrypt']);
const hasMagic = (u) => u.length > 4 + 12 + 16 && MAGIC.every((b, i) => u[u.length - 4 + i] === b);

// st: { key, on, required, stats:{enc,dec,drop,plain} }
export function makeEncrypt(st, kind) {
  const n = CLEAR[kind] ?? 1;
  return new TransformStream({
    async transform(frame, ctl) {
      try {
        if (!st.on || !st.key) { ctl.enqueue(frame); return; }
        const src = new Uint8Array(frame.data), c = Math.min(n, src.length);
        const iv = crypto.getRandomValues(new Uint8Array(12));
        const ct = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv, additionalData: src.subarray(0, c) }, st.key, src.subarray(c)));
        const out = new Uint8Array(c + 12 + ct.length + 4);
        out.set(src.subarray(0, c), 0); out.set(iv, c); out.set(ct, c + 12); out.set(MAGIC, c + 12 + ct.length);
        frame.data = out.buffer; st.stats.enc++; ctl.enqueue(frame);
      } catch { st.stats.drop++; }
    },
  });
}
export function makeDecrypt(st, kind) {
  const n = CLEAR[kind] ?? 1;
  return new TransformStream({
    async transform(frame, ctl) {
      const u = new Uint8Array(frame.data);
      if (!hasMagic(u)) {
        if (st.required && st.on) { st.stats.drop++; return; }   // в «обязательном» режиме открытые кадры не пропускаем
        st.stats.plain++; ctl.enqueue(frame); return;
      }
      if (!st.key) { st.stats.drop++; return; }
      try {
        const c = Math.min(n, u.length - 4 - 12 - 16);
        const pt = new Uint8Array(await crypto.subtle.decrypt({ name: 'AES-GCM', iv: u.subarray(c, c + 12), additionalData: u.subarray(0, c) }, st.key, u.subarray(c + 12, u.length - 4)));
        const out = new Uint8Array(c + pt.length); out.set(u.subarray(0, c), 0); out.set(pt, c);
        frame.data = out.buffer; st.stats.dec++; ctl.enqueue(frame);
      } catch { st.stats.drop++; }
    },
  });
}
export const newState = () => ({ key: null, on: false, required: false, stats: { enc: 0, dec: 0, drop: 0, plain: 0 } });

// подключает преобразование к sender/receiver (один раз)
const hooked = new WeakSet();
export function hook(obj, kind, st, isSender) {
  if (hooked.has(obj) || typeof obj.createEncodedStreams !== 'function') return false;
  hooked.add(obj);
  const { readable, writable } = obj.createEncodedStreams();
  readable.pipeThrough(isSender ? makeEncrypt(st, kind) : makeDecrypt(st, kind)).pipeTo(writable).catch(() => {});
  return true;
}

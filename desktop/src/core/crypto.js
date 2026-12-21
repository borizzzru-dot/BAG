// Сквозное шифрование BAG — точная копия формата Android (Crypto.kt).
// Работает и в Electron (renderer), и в Node 22 (тесты): только WebCrypto.
const subtle = globalThis.crypto.subtle;
const enc = new TextEncoder();
const dec = new TextDecoder();

export const toB64 = (u8) => {
  let s = '';
  const CH = 0x8000;
  for (let i = 0; i < u8.length; i += CH) s += String.fromCharCode.apply(null, u8.subarray(i, i + CH));
  return btoa(s);
};
export const fromB64 = (s) => {
  const bin = atob(s);
  const u8 = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) u8[i] = bin.charCodeAt(i);
  return u8;
};
const cat = (...a) => {
  const out = new Uint8Array(a.reduce((n, x) => n + x.length, 0));
  let o = 0;
  for (const x of a) { out.set(x, o); o += x.length; }
  return out;
};
const rnd = (n) => globalThis.crypto.getRandomValues(new Uint8Array(n));

export async function generateKeyPair() {
  const kp = await subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
  const pub = new Uint8Array(await subtle.exportKey('spki', kp.publicKey));
  const priv = new Uint8Array(await subtle.exportKey('pkcs8', kp.privateKey));
  return { pub: toB64(pub), priv: toB64(priv) };
}

async function hmac(key, data) {
  const k = await subtle.importKey('raw', key, { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  return new Uint8Array(await subtle.sign('HMAC', k, data));
}

// HKDF-SHA256 ровно как в Crypto.kt (пустая соль → 32 нуля)
export async function hkdf(ikm, salt, info, len) {
  const prk = await hmac(salt.length ? salt : new Uint8Array(32), ikm);
  let t = new Uint8Array(0);
  const parts = [];
  let size = 0;
  for (let i = 1; size < len; i++) {
    t = await hmac(prk, cat(t, info, Uint8Array.of(i)));
    parts.push(t); size += t.length;
  }
  return cat(...parts).slice(0, len);
}

const keyCache = new Map();
export async function sharedKey(myPrivB64, peerPubB64) {
  const ck = myPrivB64.slice(-24) + '|' + peerPubB64;
  if (keyCache.has(ck)) return keyCache.get(ck);
  const priv = await subtle.importKey('pkcs8', fromB64(myPrivB64), { name: 'ECDH', namedCurve: 'P-256' }, false, ['deriveBits']);
  const pub = await subtle.importKey('spki', fromB64(peerPubB64), { name: 'ECDH', namedCurve: 'P-256' }, false, []);
  const secret = new Uint8Array(await subtle.deriveBits({ name: 'ECDH', public: pub }, priv, 256));
  const key = await hkdf(secret, enc.encode('bag-e2e-v1'), enc.encode('bag-pair-key'), 32);
  keyCache.set(ck, key);
  return key;
}

const aesKey = (key, usage) => subtle.importKey('raw', key, 'AES-GCM', false, [usage]);

/** nonce(12) || шифртекст+тег → base64 */
export async function seal(key, aad, plain) {
  const nonce = rnd(12);
  const ct = new Uint8Array(await subtle.encrypt({ name: 'AES-GCM', iv: nonce, additionalData: enc.encode(aad), tagLength: 128 }, await aesKey(key, 'encrypt'), plain));
  return toB64(cat(nonce, ct));
}
/** null — данные повреждены, подделаны или ключ не тот */
export async function open(key, aad, sealedB64) {
  try {
    const raw = fromB64(sealedB64);
    if (raw.length < 28) return null;
    return new Uint8Array(await subtle.decrypt({ name: 'AES-GCM', iv: raw.slice(0, 12), additionalData: enc.encode(aad), tagLength: 128 }, await aesKey(key, 'decrypt'), raw.slice(12)));
  } catch { return null; }
}
export const sealText = (key, aad, text) => seal(key, aad, enc.encode(text));
export async function openText(key, aad, sealed) {
  const r = await open(key, aad, sealed);
  return r ? dec.decode(r) : null;
}

// ---- код привязки ----
const ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
export function newLinkCode() {
  const b = rnd(20);
  let raw = '';
  for (let i = 0; i < 20; i++) raw += ALPHABET[b[i] & 31]; // 32 символа — без смещения
  return raw.match(/.{4}/g).join('-');
}
export const normalizeCode = (s) => [...String(s).toUpperCase()].filter((c) => ALPHABET.includes(c)).join('');
export const isValidCode = (s) => normalizeCode(s).length === 20;

export async function linkKeys(code) {
  const c = enc.encode(normalizeCode(code));
  const h = new Uint8Array(await subtle.digest('SHA-256', cat(enc.encode('bag-link-id'), c)));
  const key = await hkdf(c, enc.encode('bag-link-v1'), enc.encode('bag-link-key'), 32);
  return { lid: [...h].map((x) => x.toString(16).padStart(2, '0')).join(''), key };
}

// ---- номер безопасности ----
export async function safetyNumber(pubA, pubB) {
  // Kotlin sorted() строк = сравнение по UTF-16; base64 — ASCII, поэтому < / > эквивалентно
  const [x, y] = [pubA, pubB].sort();
  const h = new Uint8Array(await subtle.digest('SHA-256', cat(enc.encode('bag-safety'), fromB64(x), fromB64(y))));
  const groups = [];
  for (let i = 0; i < 5; i++) {
    const n = ((h[i * 3] << 16) | (h[i * 3 + 1] << 8) | h[i * 3 + 2]) % 100000;
    groups.push(String(n).padStart(5, '0'));
  }
  return groups.join(' ');
}

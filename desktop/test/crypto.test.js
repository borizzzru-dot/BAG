import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import * as C from '../src/core/crypto.js';

const V = JSON.parse(readFileSync(new URL('./java-vector.json', import.meta.url)));

test('общий ключ совпадает с Java/Android (обе стороны)', async () => {
  const a = await C.sharedKey(V.privA, V.pubB);
  const b = await C.sharedKey(V.privB, V.pubA);
  assert.equal(C.toB64(a), V.key);
  assert.equal(C.toB64(b), V.key);
});
test('расшифровка сообщения, зашифрованного Java', async () => {
  const key = C.fromB64(V.key);
  assert.equal(await C.openText(key, V.aad, V.sealed), 'Привет, мир! 🙂');
  assert.equal(await C.openText(key, 'msg|alice|bob|m2', V.sealed), null, 'другой AAD — отказ');
});
test('seal/open туда-обратно, подделка отвергается', async () => {
  const key = C.fromB64(V.key);
  const s = await C.sealText(key, 'x', 'тест 🙂');
  assert.equal(await C.openText(key, 'x', s), 'тест 🙂');
  const raw = C.fromB64(s); raw[raw.length - 1] ^= 1;
  assert.equal(await C.openText(key, 'x', C.toB64(raw)), null);
});
test('ключ привязки: lid и ключ как в Kotlin', async () => {
  const k = await C.linkKeys(V.code);
  assert.equal(k.lid, V.lid);
  assert.equal(C.toB64(k.key), V.linkKey);
  assert.equal((await C.linkKeys('abcd efgh-ijkl_mnop qrst')).lid, V.lid, 'нормализация кода');
});
test('номер безопасности совпадает и симметричен', async () => {
  assert.equal(await C.safetyNumber(V.pubA, V.pubB), V.safety);
  assert.equal(await C.safetyNumber(V.pubB, V.pubA), V.safety);
});
test('новые ключи: JS-пара совместима сама с собой, код привязки корректен', async () => {
  const a = await C.generateKeyPair(), b = await C.generateKeyPair();
  assert.equal(C.toB64(await C.sharedKey(a.priv, b.pub)), C.toB64(await C.sharedKey(b.priv, a.pub)));
  const code = C.newLinkCode();
  assert.match(code, /^([A-Z2-7]{4}-){4}[A-Z2-7]{4}$/);
  assert.ok(C.isValidCode(code));
});

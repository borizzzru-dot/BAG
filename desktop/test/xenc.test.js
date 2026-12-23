import { test } from 'node:test';
import assert from 'node:assert/strict';
import { makeEncrypt, makeDecrypt, newState, newKeyBytes, importKey } from '../src/core/xenc.js';

async function run(ts, frames) {
  const out = [];
  const w = ts.writable.getWriter(); const r = ts.readable.getReader();
  const rd = (async () => { for (;;) { const { value, done } = await r.read(); if (done) break; out.push(value); } })();
  for (const f of frames) await w.write(f);
  await w.close(); await rd; return out;
}
const fr = (b) => ({ data: Uint8Array.from(b).buffer });

test('кадр шифруется и расшифровывается, открытая часть сохраняется', async () => {
  const key = await importKey(newKeyBytes());
  const a = newState(), b = newState(); a.key = b.key = key; a.on = b.on = true;
  const src = Array.from({ length: 200 }, (_, i) => i % 251);
  const [e] = await run(makeEncrypt(a, 'video'), [fr(src)]);
  const eb = new Uint8Array(e.data);
  assert.notDeepEqual(Array.from(eb.subarray(10, 60)), src.slice(10, 60));
  assert.deepEqual(Array.from(eb.subarray(0, 10)), src.slice(0, 10));
  const [d] = await run(makeDecrypt(b, 'video'), [{ data: e.data }]);
  assert.deepEqual(Array.from(new Uint8Array(d.data)), src);
});

test('подмена кадра отбрасывается; открытые кадры: auto пропускает, required — нет', async () => {
  const key = await importKey(newKeyBytes());
  const a = newState(); a.key = key; a.on = true;
  const [e] = await run(makeEncrypt(a, 'audio'), [fr([1, 2, 3, 4, 5, 6, 7, 8])]);
  const bad = new Uint8Array(e.data); bad[20] ^= 1;
  const b = newState(); b.key = key; b.on = true;
  assert.equal((await run(makeDecrypt(b, 'audio'), [{ data: bad.buffer }])).length, 0);
  assert.equal(b.stats.drop, 1);
  assert.equal((await run(makeDecrypt(b, 'audio'), [fr([9, 9, 9])])).length, 1);   // auto
  b.required = true;
  assert.equal((await run(makeDecrypt(b, 'audio'), [fr([9, 9, 9])])).length, 0);   // required
});

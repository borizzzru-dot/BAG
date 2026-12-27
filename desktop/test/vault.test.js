import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, writeFileSync, existsSync, rmSync, mkdirSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createRequire } from 'node:module';
const { createVault, createMainLog } = createRequire(import.meta.url)('../vault.js');

// «Windows» в миниатюре: ключ ОС — это просто строка; после «перезапуска без записи Local State» ключ другой и старое не расшифровывается
const fakeOs = (key) => ({
  isEncryptionAvailable: () => true,
  encryptString: (s) => Buffer.from(key + '|' + Buffer.from(s, 'utf8').toString('base64')),
  decryptString: (b) => { const [k, body] = b.toString().split('|'); if (k !== key) throw new Error('Error while decrypting the ciphertext provided to safeStorage.decryptString.'); return Buffer.from(body, 'base64').toString('utf8'); },
});
const me = { user: 'ivan', host: 'PC-1', home: 'C:\\Users\\ivan' };
const secret = { priv: 'PRIV-KEY', token: 'TOKEN-1', id: 'ivan', name: 'Иван', pub: 'PUB', serverUrl: 'wss://x.test' };
const mk = (dir, key, identity = () => me, logs = []) => createVault({ dir, safeStorage: fakeOs(key), identity, log: (t) => logs.push(t) });
const tdir = () => mkdtempSync(join(tmpdir(), 'bag-vault-'));

test('секрет записывается и читается, оба файла на месте', () => {
  const d = tdir(), v = mk(d, 'K1');
  assert.equal(v.get().value, null);
  v.set(secret);
  assert.ok(existsSync(join(d, 'secret.bin')) && existsSync(join(d, 'secret.rec')));
  const r = mk(d, 'K1').get();
  assert.deepEqual(r.value, secret); assert.equal(r.source, 'primary');
  assert.ok(!readFileSync(join(d, 'secret.rec')).includes('PRIV-KEY'), 'в резервной копии ключ не лежит открытым текстом');
});

test('ключ защиты ОС потерян после перезапуска: аккаунт берётся из резервной копии и основное хранилище чинится', () => {
  const d = tdir(); mk(d, 'K1').set(secret);
  const logs = [];
  const r = mk(d, 'K2-новый-ключ', () => me, logs).get();   // Windows не сохранила прежний ключ
  assert.deepEqual(r.value, secret); assert.equal(r.source, 'recovery');
  assert.ok(logs.some((l) => l.includes('восстановлено из резервной копии')));
  const again = mk(d, 'K2-новый-ключ').get();                 // основное хранилище перезаписано новым ключом
  assert.equal(again.source, 'primary'); assert.deepEqual(again.value, secret);
});

test('повреждены оба файла или нет секрета: ничего не придумываем, причина в списке проблем', () => {
  const d = tdir(); mk(d, 'K1').set(secret);
  writeFileSync(join(d, 'secret.bin'), Buffer.from('E1мусор')); writeFileSync(join(d, 'secret.rec'), Buffer.from('R1' + 'x'.repeat(80)));
  const r = mk(d, 'K1').get();
  assert.equal(r.value, null); assert.ok(r.problems.length >= 2);
});

test('резервная копия не читается на другом компьютере или под другим пользователем', () => {
  const d = tdir(); mk(d, 'K1').set(secret);
  rmSync(join(d, 'secret.bin'));
  assert.equal(mk(d, 'K1', () => ({ ...me, host: 'OTHER-PC' })).get().value, null);
  assert.equal(mk(d, 'K1', () => ({ ...me, user: 'petr' })).get().value, null);
  assert.deepEqual(mk(d, 'K1').get().value, secret);          // а на своём — читается, даже если основного файла нет
});

test('защиты ОС нет (как на Linux без связки ключей): основное хранилище в открытом виде P1, резервное всё равно создаётся', () => {
  const d = tdir();
  const noOs = { isEncryptionAvailable: () => false };
  const v = createVault({ dir: d, safeStorage: noOs, identity: () => me });
  v.set(secret);
  assert.equal(readFileSync(join(d, 'secret.bin')).subarray(0, 2).toString(), 'P1');
  assert.deepEqual(createVault({ dir: d, safeStorage: noOs, identity: () => me }).get().value, secret);
});

test('прежний формат (только priv и token, старый secret.bin без резервной копии) читается', () => {
  const d = tdir();
  writeFileSync(join(d, 'secret.bin'), Buffer.concat([Buffer.from('E1'), fakeOs('K1').encryptString(JSON.stringify({ priv: 'p', token: 't' }))]));
  const r = mk(d, 'K1').get();
  assert.equal(r.value.priv, 'p'); assert.equal(r.source, 'primary');
});

test('пустые или без ключа данные считаются отсутствующими; clear удаляет всё', () => {
  const d = tdir(); const v = mk(d, 'K1');
  v.set({ priv: '', token: '' });
  assert.equal(mk(d, 'K1').get().value, null);
  v.set(secret); v.clear();
  assert.ok(!existsSync(join(d, 'secret.bin')) && !existsSync(join(d, 'secret.rec')));
  assert.equal(v.get().value, null);
});

test('запись при недоступной папке не роняет чтение и сообщает об ошибке', () => {
  const d = join(tdir(), 'нет', 'такой'); // папки нет
  const v = mk(d, 'K1');
  assert.throws(() => v.set(secret));
  assert.equal(v.get().value, null);
  mkdirSync(d, { recursive: true });
  assert.doesNotThrow(() => v.set(secret));
});

test('журнал оболочки обрезается, чтобы не расти бесконечно', () => {
  const f = join(tdir(), 'bag-main.log'); const l = createMainLog(f, { max: 2000, keep: 10 });
  for (let i = 0; i < 200; i++) l.write('строка номер ' + i);
  const lines = l.read().trim().split('\n');
  assert.ok(lines.length < 80 && lines.at(-1).includes('строка номер 199'));
});

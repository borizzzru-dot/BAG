'use strict';
// Хранилище секретов устройства (закрытый ключ, токен, данные для восстановления аккаунта).
//
// Почему не один файл под safeStorage: на Windows ключ safeStorage лежит в служебном файле Chromium «Local State» и
// записывается на диск отложенно. Если ключ не успел записаться (быстрое закрытие, принудительное завершение, перезагрузка,
// антивирус заблокировал файл), то secret.bin остаётся на диске, но расшифровать его уже нечем — и раньше это выглядело как
// «аккаунт сбросился». Поэтому секрет пишется в двух независимых видах:
//   secret.bin — защита ОС (DPAPI через safeStorage), основное хранилище;
//   secret.rec — резервная копия, зашифрованная ключом из имени пользователя и компьютера. Она переживает потерю ключа
//                safeStorage, но защищена слабее: не даёт прочитать файл на другом компьютере или под другим пользователем,
//                однако не защищает от того, кто уже работает на этом ПК под вашей учётной записью (DPAPI тоже не защищает).
// При чтении берётся основное хранилище; если оно не открылось — резервное, и основное тут же перезаписывается.
const fs = require('fs');
const path = require('path');
const os = require('os');
const crypto = require('crypto');

function sleepSync(ms) { try { Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms); } catch { /* нет SharedArrayBuffer — просто без паузы */ } }

/** Запись «всё или ничего» с повторами: на Windows rename поверх файла иногда падает (EPERM/EBUSY), пока его держит антивирус. */
function writeAtomic(file, buf, tries = 6) {
  const tmp = file + '.tmp';
  let first;
  for (let i = 0; i < tries; i++) {
    try {
      const fd = fs.openSync(tmp, 'w');
      try { fs.writeSync(fd, buf); try { fs.fsyncSync(fd); } catch { /* не везде поддерживается */ } } finally { fs.closeSync(fd); }
      fs.renameSync(tmp, file);
      return;
    } catch (e) { first ||= e; sleepSync(25 * (i + 1)); }
  }
  try { fs.writeFileSync(file, buf); try { fs.unlinkSync(tmp); } catch {} return; } catch (e) { throw first || e; }
}

const defaultIdentity = () => { let user = ''; try { user = os.userInfo().username; } catch {} return { user, host: os.hostname(), home: os.homedir() }; };

function createVault({ dir, safeStorage, log = () => {}, identity = defaultIdentity }) {
  const primaryFile = path.join(dir, 'secret.bin');
  const recFile = path.join(dir, 'secret.rec');
  let last = { source: null, problems: [], protectedByOs: false };

  const osAvailable = () => { try { return !!safeStorage && !!safeStorage.isEncryptionAvailable(); } catch { return false; } };

  const sealPrimary = (json) => (osAvailable()
    ? Buffer.concat([Buffer.from('E1'), safeStorage.encryptString(json)])
    : Buffer.concat([Buffer.from('P1'), Buffer.from(json, 'utf8')]));
  const openPrimary = (b) => {
    const tag = b.subarray(0, 2).toString(), body = b.subarray(2);
    if (tag === 'E1') { if (!safeStorage) throw new Error('нет safeStorage'); return safeStorage.decryptString(body); }
    if (tag === 'P1') return body.toString('utf8');
    throw new Error('неизвестный формат secret.bin');
  };

  const recKey = (salt) => { const i = identity(); return crypto.scryptSync(`bag-vault|${i.user}|${i.host}|${i.home}`, salt, 32, { N: 1 << 14 }); };
  const sealRec = (json) => {
    const salt = crypto.randomBytes(16), iv = crypto.randomBytes(12);
    const c = crypto.createCipheriv('aes-256-gcm', recKey(salt), iv);
    const ct = Buffer.concat([c.update(json, 'utf8'), c.final()]);
    return Buffer.concat([Buffer.from('R1'), salt, iv, c.getAuthTag(), ct]);
  };
  const openRec = (b) => {
    if (b.subarray(0, 2).toString() !== 'R1' || b.length < 2 + 16 + 12 + 16 + 1) throw new Error('неизвестный формат secret.rec');
    const salt = b.subarray(2, 18), iv = b.subarray(18, 30), tag = b.subarray(30, 46), ct = b.subarray(46);
    const d = crypto.createDecipheriv('aes-256-gcm', recKey(salt), iv); d.setAuthTag(tag);
    return Buffer.concat([d.update(ct), d.final()]).toString('utf8');
  };

  const valid = (o) => o && typeof o === 'object' && typeof o.priv === 'string' && typeof o.token === 'string' && o.priv && o.token;
  const readJson = (file, open) => { const b = fs.readFileSync(file); const o = JSON.parse(open(b)); if (!valid(o)) throw new Error('в файле нет ключа или токена'); return o; };

  function set(obj) {
    const json = JSON.stringify(obj);
    const problems = [];
    let okRec = false, okPrimary = false;
    try { writeAtomic(recFile, sealRec(json)); okRec = true; } catch (e) { problems.push('secret.rec: ' + e.message); }
    try {
      writeAtomic(primaryFile, sealPrimary(json));
      okPrimary = true;
      // сразу проверяем, что записанное читается (ключ ОС мог не сохраниться)
      try { if (openPrimary(fs.readFileSync(primaryFile)) !== json) problems.push('secret.bin: после записи прочиталось другое'); }
      catch (e) { problems.push('secret.bin не читается сразу после записи: ' + e.message); }
    } catch (e) { problems.push('secret.bin: ' + e.message); }
    last = { ...last, problems, protectedByOs: osAvailable() };
    if (problems.length) log('секрет: ' + problems.join('; '));
    if (!okRec && !okPrimary) throw new Error(problems.join('; ') || 'не удалось записать секрет');
    return true;
  }

  /** { value, source: 'primary' | 'recovery' | null, problems: [...] }; ничего не бросает. */
  function get() {
    const problems = [];
    const has = (f) => { try { return fs.existsSync(f); } catch { return false; } };
    let value = null, source = null;
    if (has(primaryFile)) {
      try { value = readJson(primaryFile, openPrimary); source = 'primary'; } catch (e) { problems.push('secret.bin не открылся: ' + e.message); }
    } else if (has(recFile)) problems.push('secret.bin отсутствует');
    if (!value && has(recFile)) {
      try { value = readJson(recFile, openRec); source = 'recovery'; } catch (e) { problems.push('secret.rec не открылся: ' + e.message); }
    }
    last = { source, problems, protectedByOs: osAvailable() };
    if (problems.length) log('секрет при запуске: ' + problems.join('; ') + (value ? ' → восстановлено из резервной копии' : ' → восстановить нечем'));
    if (value && source === 'recovery') { try { set(value); } catch (e) { log('секрет: не удалось перезаписать основное хранилище: ' + e.message); } }
    return { value, source, problems };
  }

  function clear() {
    for (const f of [primaryFile, recFile, primaryFile + '.tmp', recFile + '.tmp']) { try { fs.unlinkSync(f); } catch { /* файла нет */ } }
    last = { source: null, problems: [], protectedByOs: osAvailable() };
    return true;
  }

  return { get, set, clear, info: () => ({ ...last, protectedByOs: osAvailable() }), files: { primaryFile, recFile } };
}

/** Короткий журнал оболочки рядом с данными: помогает понять, почему программа что-то не прочитала. Секретов в нём нет. */
function createMainLog(file, { max = 120000, keep = 300 } = {}) {
  const stamp = () => new Date().toISOString().replace('T', ' ').slice(0, 19);
  return {
    write(text) {
      try {
        fs.appendFileSync(file, `${stamp()}  ${String(text).replace(/\s+/g, ' ').slice(0, 500)}\n`);
        if (fs.statSync(file).size > max) fs.writeFileSync(file, fs.readFileSync(file, 'utf8').split('\n').slice(-keep).join('\n'));
      } catch { /* журнал не должен ронять программу */ }
    },
    read() { try { return fs.readFileSync(file, 'utf8'); } catch { return ''; } },
  };
}

module.exports = { createVault, createMainLog, writeAtomic };

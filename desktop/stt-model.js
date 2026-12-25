'use strict';
// Языковая модель Vosk приходит zip-архивом (так её раздаёт alphacephei.com), а движку в браузере нужен tar.gz
// с папкой model/. Переупаковываем на лету без внешних зависимостей.
const zlib = require('zlib');

function readZip(buf) {
  let eocd = -1;
  for (let i = buf.length - 22; i >= Math.max(0, buf.length - 65557); i--) if (buf.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
  if (eocd < 0) throw new Error('это не zip-архив');
  const count = buf.readUInt16LE(eocd + 10);
  let p = buf.readUInt32LE(eocd + 16);
  const out = [];
  for (let n = 0; n < count; n++) {
    if (buf.readUInt32LE(p) !== 0x02014b50) throw new Error('повреждён каталог zip');
    const method = buf.readUInt16LE(p + 10), csize = buf.readUInt32LE(p + 20), usize = buf.readUInt32LE(p + 24);
    const nl = buf.readUInt16LE(p + 28), el = buf.readUInt16LE(p + 30), cl = buf.readUInt16LE(p + 32), off = buf.readUInt32LE(p + 42);
    const name = buf.toString('utf8', p + 46, p + 46 + nl);
    p += 46 + nl + el + cl;
    if (name.endsWith('/')) { out.push({ name, dir: true }); continue; }
    if (buf.readUInt32LE(off) !== 0x04034b50) throw new Error('повреждён заголовок файла в zip');
    const start = off + 30 + buf.readUInt16LE(off + 26) + buf.readUInt16LE(off + 28);
    const raw = buf.subarray(start, start + csize);
    const data = method === 0 ? raw : method === 8 ? zlib.inflateRawSync(raw) : null;
    if (!data) throw new Error('неподдерживаемый способ сжатия zip: ' + method);
    if (data.length !== usize) throw new Error('размер файла в zip не совпал');
    out.push({ name, data });
  }
  return out;
}

function tarHeader(name, size, type) {
  const h = Buffer.alloc(512);
  let prefix = '';
  if (Buffer.byteLength(name) > 100) {
    const cut = name.lastIndexOf('/', 155);
    if (cut < 1 || Buffer.byteLength(name.slice(cut + 1)) > 100) throw new Error('слишком длинное имя файла: ' + name);
    prefix = name.slice(0, cut); name = name.slice(cut + 1);
  }
  h.write(name, 0, 100); h.write(type === '5' ? '0000755\0' : '0000644\0', 100); h.write('0000000\0', 108); h.write('0000000\0', 116);
  h.write(size.toString(8).padStart(11, '0') + '\0', 124); h.write('00000000000\0', 136);
  h.write('        ', 148); h.write(type, 156); h.write('ustar\0', 257); h.write('00', 263); h.write(prefix, 345, 155);
  let sum = 0; for (let i = 0; i < 512; i++) sum += h[i];
  h.write(sum.toString(8).padStart(6, '0') + '\0 ', 148);
  return h;
}

/** zip с моделью → tar.gz вида model/am/final.mdl (верхняя папка архива заменяется на model/). */
function zipToTarGz(zip) {
  const files = readZip(zip);
  const parts = [];
  let have = false;
  for (const f of files) {
    const rel = f.name.split('/').slice(1).join('/');
    if (!rel) continue;
    const name = 'model/' + rel;
    if (f.dir) { parts.push(tarHeader(name.replace(/\/?$/, '/'), 0, '5')); continue; }
    if (rel === 'am/final.mdl') have = true;
    parts.push(tarHeader(name, f.data.length, '0'), f.data, Buffer.alloc((512 - (f.data.length % 512)) % 512));
  }
  if (!have) throw new Error('в архиве нет am/final.mdl — это не модель Vosk');
  parts.push(Buffer.alloc(1024));
  return zlib.gzipSync(Buffer.concat(parts), { level: 6 });
}

module.exports = { readZip, zipToTarGz };

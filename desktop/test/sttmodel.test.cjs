const { test } = require('node:test');
const assert = require('node:assert/strict');
const { execFileSync } = require('node:child_process');
const { mkdtempSync, writeFileSync, mkdirSync, readFileSync } = require('node:fs');
const { tmpdir } = require('node:os');
const { join } = require('node:path');
const zlib = require('node:zlib');
const { zipToTarGz } = require('../stt-model.js');

function readTar(gz) {
  const t = zlib.gunzipSync(gz), out = {};
  for (let p = 0; p + 512 <= t.length;) {
    const h = t.subarray(p, p + 512); if (h.every((b) => b === 0)) break;
    const name = h.toString('utf8', 0, 100).replace(/\0.*$/, ''), size = parseInt(h.toString('utf8', 124, 135), 8), type = String.fromCharCode(h[156]);
    let sum = 0; for (let i = 0; i < 512; i++) sum += (i >= 148 && i < 156) ? 32 : h[i];
    assert.equal(sum, parseInt(h.toString('utf8', 148, 154), 8), 'контрольная сумма заголовка ' + name);
    p += 512;
    if (type === '0') { out[name] = t.subarray(p, p + size); p += Math.ceil(size / 512) * 512; } else out[name] = null;
  }
  return out;
}

test('zip модели Vosk → tar.gz с папкой model/', () => {
  const d = mkdtempSync(join(tmpdir(), 'stt-')), root = join(d, 'vosk-model-small-ru-0.22');
  mkdirSync(join(root, 'am'), { recursive: true }); mkdirSync(join(root, 'graph', 'phones'), { recursive: true });
  const big = Buffer.alloc(100000); for (let i = 0; i < big.length; i++) big[i] = (i * 7) & 255;
  writeFileSync(join(root, 'am', 'final.mdl'), big);
  writeFileSync(join(root, 'graph', 'phones', 'word_boundary.int'), 'абв\n');
  writeFileSync(join(root, 'README'), '');
  execFileSync('python3', ['-c', `import zipfile,os,sys
z=zipfile.ZipFile(sys.argv[1],'w',zipfile.ZIP_DEFLATED)
for r,ds,fs in os.walk(sys.argv[2]):
    for f in fs:
        p=os.path.join(r,f); z.write(p, os.path.relpath(p, os.path.dirname(sys.argv[2])))
z.close()`, join(d, 'm.zip'), root]);
  const tar = readTar(zipToTarGz(readFileSync(join(d, 'm.zip'))));
  assert.ok(tar['model/am/final.mdl'].equals(big));
  assert.equal(tar['model/graph/phones/word_boundary.int'].toString(), 'абв\n');
  assert.equal(tar['model/README'].length, 0);
  assert.ok(!Object.keys(tar).some((n) => n.startsWith('vosk-model')));
  // не модель → понятная ошибка
  writeFileSync(join(root, 'am', 'final.mdl'), 'x');
  assert.throws(() => zipToTarGz(Buffer.from('not a zip at all, definitely not a zip archive')), /zip/);
});

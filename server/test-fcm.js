const assert = require('assert'), crypto = require('crypto'), fs = require('fs'), os = require('os'), path = require('path');
const { create, makeJwt } = require('./fcm');
const { privateKey, publicKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
const key = { client_email: 'x@p.iam.gserviceaccount.com', project_id: 'proj', private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }) };
const jwt = makeJwt(key, 1000), [h, b, s] = jwt.split('.');
assert(crypto.createVerify('RSA-SHA256').update(h + '.' + b).verify(publicKey, Buffer.from(s.replace(/-/g, '+').replace(/_/g, '/'), 'base64')));
assert.strictEqual(JSON.parse(Buffer.from(b, 'base64')).exp, 4600);
const testDir = fs.mkdtempSync(path.join(os.tmpdir(), 'bag-fcm-test-'));
const f = path.join(testDir, 'fcm-test.json'); fs.writeFileSync(f, JSON.stringify(key));
process.on('exit', () => fs.rmSync(testDir, { recursive: true, force: true }));
const calls = [];
const fake = async (url, o) => { calls.push([url, o]); if (url.includes('oauth2')) return { json: async () => ({ access_token: 'AT', expires_in: 3600 }) };
  if (o.body.includes('bad-payload')) return { ok:false, status:400, text:async()=> 'INVALID_ARGUMENT' };
  return { ok: !o.body.includes('dead'), status: 404, text: async () => 'UNREGISTERED' }; };
(async () => {
  const c = create(f, fake);
  assert.strictEqual(await c.wake('tok-live', 'call'), 'ok');
  assert.strictEqual(await c.wake('dead', 'msg'), 'gone');
  assert.strictEqual(await c.wake('bad-payload', 'msg'), 'err'); // generic errors must not erase a valid registration
  const send = JSON.parse(calls[1][1].body).message;
  assert.deepStrictEqual(send.data, { k: 'wake', t: 'call' }); assert.strictEqual(send.android.priority, 'HIGH');
  assert.strictEqual(create('/nonexistent', fake), null);
  console.log('OK: fcm');
})();

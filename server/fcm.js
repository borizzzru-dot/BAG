'use strict';
// Firebase Cloud Messaging (HTTP v1) без внешних зависимостей. Включается, если задан файл ключа сервисного аккаунта:
//   FCM_KEY_FILE=/opt/bag/fcm-key.json   (JSON из Firebase Console → Настройки проекта → Сервисные аккаунты)
// Пуш не содержит текста сообщений (всё зашифровано end-to-end): только сигнал «подключись и забери».
const fs = require('fs');
const crypto = require('crypto');

const b64u = (b) => Buffer.from(b).toString('base64').replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_');

function makeJwt(key, now = Math.floor(Date.now() / 1000)) {
  const head = b64u(JSON.stringify({ alg: 'RS256', typ: 'JWT' }));
  const body = b64u(JSON.stringify({ iss: key.client_email, scope: 'https://www.googleapis.com/auth/firebase.messaging', aud: 'https://oauth2.googleapis.com/token', iat: now, exp: now + 3600 }));
  const sig = crypto.createSign('RSA-SHA256').update(head + '.' + body).sign(key.private_key);
  return head + '.' + body + '.' + b64u(sig);
}

function create(file, fetchImpl = globalThis.fetch) {
  let key = null;
  try { key = JSON.parse(fs.readFileSync(file, 'utf8')); } catch { return null; }
  if (!key?.private_key || !key?.client_email || !key?.project_id) return null;
  let tok = null, exp = 0;
  async function access() {
    if (tok && Date.now() < exp - 60000) return tok;
    const r = await fetchImpl('https://oauth2.googleapis.com/token', { method: 'POST', signal: AbortSignal.timeout(10000), headers: { 'content-type': 'application/x-www-form-urlencoded' }, body: 'grant_type=' + encodeURIComponent('urn:ietf:params:oauth:grant-type:jwt-bearer') + '&assertion=' + makeJwt(key) });
    const j = await r.json();
    if (!j.access_token) throw new Error('fcm auth: ' + (j.error_description || j.error || r.status));
    tok = j.access_token; exp = Date.now() + (j.expires_in || 3600) * 1000; return tok;
  }
  /** kind: 'msg' | 'call'. Возвращает 'ok' | 'gone' (токен недействителен) | 'err'. */
  async function wake(token, kind) {
    try {
      const r = await fetchImpl(`https://fcm.googleapis.com/v1/projects/${key.project_id}/messages:send`, {
        method: 'POST', signal: AbortSignal.timeout(10000), headers: { authorization: 'Bearer ' + await access(), 'content-type': 'application/json' },
        body: JSON.stringify({ message: { token, data: { k: 'wake', t: kind }, android: { priority: 'HIGH', ttl: kind === 'call' ? '45s' : '86400s', ...(kind === 'msg' ? { collapse_key: 'bag-msg-wake' } : {}) } } }),
      });
      if (r.ok) return 'ok';
      const t = await r.text();
      if (/UNREGISTERED/.test(t)) return 'gone'; // do not erase tokens for project/payload errors
      console.error('fcm', r.status, t.slice(0, 200)); return 'err';
    } catch (e) { console.error('fcm', e.message); return 'err'; }
  }
  return { wake, project: key.project_id };
}
module.exports = { create, makeJwt };

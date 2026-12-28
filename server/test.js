'use strict';
// Самопроверка: два клиента, регистрация, занятость ID, присутствие, ретрансляция сообщения и SDP.
const fs = require('fs'), path = require('path'), os = require('os');
const testDir = fs.mkdtempSync(path.join(os.tmpdir(), 'bag-server-test-'));
process.env.USERS_FILE = path.join(testDir, 'users.json');
process.env.PENDING_FILE = path.join(testDir, 'pending.json');
process.env.FCM_KEY_FILE = path.join(testDir, 'no-fcm');
process.env.TLS_CERT = process.env.TLS_KEY = '';
process.on('exit', () => fs.rmSync(testDir, { recursive: true, force: true }));
process.env.PORT = '0';
process.env.QR_TTL_MS = '1500';   // QR-код входа в тестах живёт 1,5 с, чтобы проверить истечение
const assert = require('assert');
const WebSocket = require('ws');
const { server } = require('./server');

function client(port) {
  const ws = new WebSocket(`ws://127.0.0.1:${port}`);
  const q = []; const waiters = [];
  ws.on('message', (d) => { const m = JSON.parse(d); const w = waiters.findIndex((x) => x.p(m)); if (w >= 0) waiters.splice(w, 1)[0].r(m); else q.push(m); });
  ws.next = (p, ms = 2000) => new Promise((r, j) => {
    const i = q.findIndex(p); if (i >= 0) return r(q.splice(i, 1)[0]);
    const err = new Error('timeout ожидания: ' + String(p).slice(0, 120));   // стек снимаем сразу, чтобы видеть, какая проверка не дождалась
    const w = { p, r: (m) => { clearTimeout(t); r(m); } };
    const t = setTimeout(() => { const k = waiters.indexOf(w); if (k >= 0) waiters.splice(k, 1); j(err); }, ms);   // просроченное ожидание не должно «съедать» следующие сообщения
    waiters.push(w);
  });
  ws.j = (o) => {
    // Synthetic fixture tokens stand in for real clients' random UUIDs.
    if ((o.type === 'hello' || o.type === 'link-join') && typeof o.token === 'string' && o.token.length < 16) o = { ...o, token: 'fixture-token-' + o.token };
    ws.send(JSON.stringify(o));
  };
  return new Promise((r) => ws.on('open', () => r(ws)));
}

server.listen(0, async () => {
  const port = server.address().port;
  try {
    const a = await client(port), b = await client(port);
    a.j({ type: 'hello', id: 'alice_1', name: 'Alice', token: 't-a' });
    await a.next((m) => m.type === 'hello-ok');
    b.j({ type: 'hello', id: 'bob_user', name: 'Bob', token: 't-b' });
    await b.next((m) => m.type === 'hello-ok');

    const c = await client(port);
    c.j({ type: 'hello', id: 'alice_1', name: 'Evil', token: 'other' });
    assert.strictEqual((await c.next((m) => m.type === 'error')).code, 'id-taken');

    a.j({ type: 'lookup', id: 'bob_user' });
    const l = await a.next((m) => m.type === 'lookup-result');
    assert(l.found && l.online && l.name === 'Bob');

    a.j({ type: 'subscribe', ids: ['bob_user'] });
    assert.strictEqual((await a.next((m) => m.type === 'presence')).online, true);

    b.j({ type: 'avatar', data: 'QUJD' });
    a.j({ type: 'subscribe', ids: ['bob_user'] });
    assert((await a.next((m) => m.type === 'avatar')).data === 'QUJD');
    await a.next((m) => m.type === 'presence');

    a.j({ type: 'msg', to: 'bob_user', id: 'm1', text: 'привет' });
    const got = await b.next((m) => m.type === 'msg');
    assert(got.from === 'alice_1' && got.text === 'привет');

    a.j({ type: 'call-offer', to: 'bob_user', sdp: 'v=0...', video: true });
    const off = await b.next((m) => m.type === 'call-offer');
    assert(off.from === 'alice_1' && off.video === true);
    b.j({ type: 'call-answer', to: 'alice_1', sdp: 'v=0 answer' });
    assert((await a.next((m) => m.type === 'call-answer')).sdp === 'v=0 answer');

    b.close();
    assert.strictEqual((await a.next((m) => m.type === 'presence')).online, false);
    a.j({ type: 'call-offer', to: 'bob_user', sdp: 'x' });
    assert((await a.next((m) => m.type === 'undelivered')).kind === 'call-offer');

    // очередь: сообщение офлайн-получателю доставляется при следующем входе
    const d = await client(port);
    d.j({ type: 'hello', id: 'carol_cc', name: 'Carol', token: 't-c' });
    await d.next((m) => m.type === 'hello-ok');
    d.close();
    await new Promise((r) => setTimeout(r, 100));
    a.j({ type: 'msg', to: 'carol_cc', id: 'q1', text: 'в очередь', att: { kind: 'file', name: 'x.txt', data: 'QUJD' } });
    assert((await a.next((m) => m.type === 'queued')).id === 'q1');
    const d2 = await client(port);
    d2.j({ type: 'hello', id: 'carol_cc', name: 'Carol', token: 't-c' });
    await d2.next((m) => m.type === 'hello-ok');
    const q = await d2.next((m) => m.type === 'msg');
    assert(q.id === 'q1' && q.from === 'alice_1' && q.att.data === 'QUJD' && q.ts > 0);

    // скрытие присутствия
    const e = await client(port);
    e.j({ type: 'hello', id: 'dave_dd', name: 'Dave', token: 't-d', hidden: true });
    await e.next((m) => m.type === 'hello-ok');
    a.j({ type: 'lookup', id: 'dave_dd' });
    assert((await a.next((m) => m.type === 'lookup-result')).online === false);

    const b2 = await client(port);
    b2.j({ type: 'hello', id: 'bob_two', name: 'Bob2', token: 't-b2' });
    await b2.next((m) => m.type === 'hello-ok');
    const PUB = require('crypto').generateKeyPairSync('ec', { namedCurve: 'prime256v1' }).publicKey.export({ type: 'spki', format: 'der' }).toString('base64');
    const a1 = await client(port);
    a1.j({ type: 'hello', id: 'multi_u', name: 'Multi', token: 'tok-1', device: 'Телефон', pub: PUB });
    const ok1 = await a1.next((m) => m.type === 'hello-ok');
    assert.strictEqual(ok1.pub, PUB);

    // чужое устройство без кода не входит
    const bad = await client(port);
    bad.j({ type: 'hello', id: 'multi_u', name: 'x', token: 'tok-2' });
    assert.strictEqual((await bad.next((m) => m.type === 'error')).code, 'id-taken');

    // старое устройство открывает код привязки
    const lid = 'a'.repeat(64);
    a1.j({ type: 'link-open', lid, blob: 'ENCRYPTED-BLOB' });
    await a1.next((m) => m.type === 'link-opened');
    const wrong = await client(port);
    wrong.j({ type: 'link-join', lid: 'b'.repeat(64), token: 'tok-2' });
    assert.strictEqual((await wrong.next((m) => m.type === 'link-fail')).code, 'bad-code');
    const a2 = await client(port);
    a2.j({ type: 'link-join', lid, token: 'tok-2', device: 'Планшет' });
    const joined = await a2.next((m) => m.type === 'link-ok');
    assert(joined.id === 'multi_u' && joined.blob === 'ENCRYPTED-BLOB' && joined.pub === PUB);
    await a1.next((m) => m.type === 'devices-changed');
    // код одноразовый
    const again = await client(port);
    again.j({ type: 'link-join', lid, token: 'tok-3' });
    assert.strictEqual((await again.next((m) => m.type === 'link-fail')).code, 'bad-code');

    a2.j({ type: 'hello', id: 'multi_u', name: 'Multi', token: 'tok-2' });
    await a2.next((m) => m.type === 'hello-ok');

    // сообщение Бобу-адресату доходит до обоих устройств
    b2.j({ type: 'msg', to: 'multi_u', id: 'mm1', enc: 'x' });
    assert.strictEqual((await a1.next((m) => m.type === 'msg')).id, 'mm1');
    assert.strictEqual((await a2.next((m) => m.type === 'msg')).id, 'mm1');

    // sync «себе» уходит только на другие устройства
    a1.j({ type: 'sync', to: 'multi_u', id: 's1', enc: 'y' });
    assert.strictEqual((await a2.next((m) => m.type === 'sync')).id, 's1');

    // список устройств
    a1.j({ type: 'devices' });
    const dl = await a1.next((m) => m.type === 'devices');
    assert(dl.list.length === 2 && dl.list.filter((x) => x.current).length === 1 && dl.list.every((x) => x.online));

    // очередь на каждое устройство отдельно
    a2.close();
    await new Promise((r) => setTimeout(r, 100));
    b2.j({ type: 'msg', to: 'multi_u', id: 'mm2', enc: 'z' });
    assert.strictEqual((await a1.next((m) => m.type === 'msg')).id, 'mm2');
    const a2b = await client(port);
    a2b.j({ type: 'hello', id: 'multi_u', name: 'Multi', token: 'tok-2' });
    await a2b.next((m) => m.type === 'hello-ok');
    assert.strictEqual((await a2b.next((m) => m.type === 'msg')).id, 'mm2');

    // отзыв устройства
    const other = dl.list.find((x) => !x.current).d;
    a1.j({ type: 'device-revoke', d: other });
    await a2b.next((m) => m.type === 'revoked');
    const rev = await client(port);
    rev.j({ type: 'hello', id: 'multi_u', name: 'Multi', token: 'tok-2' });
    assert.strictEqual((await rev.next((m) => m.type === 'error')).code, 'id-taken');

    // статусы: фото-статус хранится на сервере и приходит подписчику, который вошёл позже; удаление
    const sa = await client(port); sa.j({ type: 'hello', id: 'story_a', name: 'SA', token: 'tsa' }); await sa.next((m) => m.type === 'hello-ok');
    const img = 'A'.repeat(500);
    sa.j({ type: 'status', sid: 's1', text: 'привет', color: 1, img });
    await new Promise((r) => setTimeout(r, 100));
    const sb = await client(port); sb.j({ type: 'hello', id: 'story_b', name: 'SB', token: 'tsb' }); await sb.next((m) => m.type === 'hello-ok');
    sb.j({ type: 'subscribe', ids: ['story_a'] });
    const stGot = await sb.next((m) => m.type === 'status' && m.sid === 's1');
    assert.strictEqual(stGot.img, img); assert.strictEqual(stGot.from, 'story_a'); assert.strictEqual(stGot.text, 'привет');
    sa.j({ type: 'status-del', sid: 's1' });
    assert.strictEqual((await sb.next((m) => m.type === 'status-del')).sid, 's1');
    sb.j({ type: 'subscribe', ids: ['story_a'] }); await new Promise((r) => setTimeout(r, 100));
    assert.ok(!(await sb.next((m) => m.type === 'status', 300).catch(() => null)), 'удалённый статус не должен приходить');

    // статусы: репост, комментарии, реакции, просмотры
    const nope = async (x, pred, ms = 300) => assert.ok(!(await x.next(pred, ms).catch(() => null)), 'лишнее сообщение');
    sa.j({ type: 'status', sid: 's2', text: 'пост', color: 0, rf: 'orig_author', rt: 1700000000000 });
    sb.j({ type: 'subscribe', ids: ['story_a'] });
    const rp = await sb.next((m) => m.type === 'status' && m.sid === 's2');
    assert.strictEqual(rp.rf, 'orig_author'); assert.strictEqual(rp.rt, 1700000000000);
    // комментарий подписчика приходит и ему, и автору; чужой (не подписанный) не принимается
    sb.j({ type: 'status-comment', author: 'story_a', sid: 's2', cid: 'c1', text: '  Круто!  ' });
    const ca = await sa.next((m) => m.type === 'status-comment' && m.cid === 'c1');
    assert.strictEqual(ca.text, 'Круто!'); assert.strictEqual(ca.from, 'story_b'); assert.strictEqual(ca.author, 'story_a');
    await sb.next((m) => m.type === 'status-comment' && m.cid === 'c1');
    const sc = await client(port); sc.j({ type: 'hello', id: 'story_c', name: 'SC', token: 'tsc' }); await sc.next((m) => m.type === 'hello-ok');
    sc.j({ type: 'status-comment', author: 'story_a', sid: 's2', cid: 'c2', text: 'я чужой' });
    await nope(sa, (m) => m.type === 'status-comment' && m.cid === 'c2');
    // повтор того же cid и пустой текст игнорируются
    sb.j({ type: 'status-comment', author: 'story_a', sid: 's2', cid: 'c1', text: 'дубль' });
    sb.j({ type: 'status-comment', author: 'story_a', sid: 's2', cid: 'c3', text: '   ' });
    await nope(sa, (m) => m.type === 'status-comment');
    // подписавшийся позже видит статус вместе с комментарием
    const sd = await client(port); sd.j({ type: 'hello', id: 'story_d', name: 'SD', token: 'tsd' }); await sd.next((m) => m.type === 'hello-ok');
    sd.j({ type: 'subscribe', ids: ['story_a'] });
    await sd.next((m) => m.type === 'status' && m.sid === 's2');
    assert.strictEqual((await sd.next((m) => m.type === 'status-comments' && m.sid === 's2' && m.list.some(c => c.cid === 'c1'))).list.find((c) => c.cid === 'c1').text, 'Круто!');
    // удалять может автор комментария и автор статуса, но не посторонний подписчик
    sd.j({ type: 'status-comment-del', author: 'story_a', sid: 's2', cid: 'c1' });
    await nope(sa, (m) => m.type === 'status-comment-del');
    sa.j({ type: 'status-comment-del', author: 'story_a', sid: 's2', cid: 'c1' });
    assert.strictEqual((await sb.next((m) => m.type === 'status-comment-del')).cid, 'c1');
    // реакция и просмотр видны только автору; повторный просмотр не дублируется
    sb.j({ type: 'status-react', author: 'story_a', sid: 's2', emoji: '❤' });
    const rc = await sa.next((m) => m.type === 'status-react'); assert.strictEqual(rc.from, 'story_b'); assert.strictEqual(rc.emoji, '❤');
    await nope(sd, (m) => m.type === 'status-react');
    sd.j({ type: 'status-view', author: 'story_a', sid: 's2' });
    assert.strictEqual((await sa.next((m) => m.type === 'status-view')).from, 'story_d');
    sd.j({ type: 'status-view', author: 'story_a', sid: 's2' });
    sb.j({ type: 'status-view', author: 'story_a', sid: 's2' });
    await nope(sa, (m) => m.type === 'status-view');
    sc.j({ type: 'status-react', author: 'story_a', sid: 's2', emoji: '👍' });
    await nope(sa, (m) => m.type === 'status-react');
    // автор после повторного входа получает статистику и комментарии своих статусов
    sb.j({ type: 'status-comment', author: 'story_a', sid: 's2', cid: 'c4', text: 'ещё' });
    await sa.next((m) => m.type === 'status-comment' && m.cid === 'c4');
    const sa2 = await client(port); sa2.j({ type: 'hello', id: 'story_a', name: 'SA', token: 'tsa' }); await sa2.next((m) => m.type === 'hello-ok');
    const stat = await sa2.next((m) => m.type === 'status-stats' && m.sid === 's2');
    assert.deepStrictEqual(Object.keys(stat.views).sort(), ['story_b', 'story_d']); assert.strictEqual(stat.reacts.story_b, '❤');
    const snap = (await sa2.next((m) => m.type === 'status-comments' && m.sid === 's2')).list;
    assert.deepStrictEqual(snap.map((c) => c.cid), ['c4']);   // c1 удалён, остался только c4
    assert.strictEqual(snap[0].text, 'ещё');
    // реакцию можно снять
    sb.j({ type: 'status-react', author: 'story_a', sid: 's2', emoji: '' });
    assert.strictEqual((await sa2.next((m) => m.type === 'status-react')).emoji, '');


    // ---- вход по QR: новое устройство показывает код и ждёт, телефон сканирует и подтверждает ----
    const owner = await client(port);
    owner.j({ type: 'hello', id: 'qr_owner', name: 'Владелец', token: 'tok-owner-0123456789', pub: PUB });
    await owner.next((m) => m.type === 'hello-ok');
    const qlid = 'c'.repeat(64);
    const pc = await client(port);
    pc.j({ type: 'link-wait', lid: qlid, token: 'tok-pc-0123456789abcdef', device: 'Windows' });
    const waiting = await pc.next((m) => m.type === 'link-waiting');
    assert(waiting.lid === qlid && waiting.ttl === 1500);
    // тот же код нельзя занять второй раз (чужое устройство не подменит ожидающее)
    const thief = await client(port);
    thief.j({ type: 'link-wait', lid: qlid, token: 'tok-thief-0123456789abcd', device: 'Чужой' });
    assert.strictEqual((await thief.next((m) => m.type === 'link-fail')).code, 'busy');
    // плохой код и короткий токен отклоняются
    const junk = await client(port);
    junk.j({ type: 'link-wait', lid: 'zz', token: 'tok-pc-0123456789abcdef' });
    assert.strictEqual((await junk.next((m) => m.type === 'link-fail')).code, 'bad-code');
    junk.j({ type: 'link-wait', lid: 'd'.repeat(64), token: 'short' });
    assert.strictEqual((await junk.next((m) => m.type === 'link-fail')).code, 'bad-code');
    // без входа в аккаунт подтвердить нельзя
    const anon = await client(port);
    anon.j({ type: 'link-approve', lid: qlid, blob: 'X' });
    assert.strictEqual((await anon.next((m) => m.type === 'error')).code, 'no-hello');
    // телефон видит, кто просит вход
    owner.j({ type: 'link-peek', lid: qlid });
    const peek = await owner.next((m) => m.type === 'link-peek-result');
    assert(peek.found && peek.device === 'Windows' && peek.ttl > 0 && peek.ttl <= 1500 && typeof peek.ip === 'string');
    owner.j({ type: 'link-peek', lid: 'e'.repeat(64) });
    assert.strictEqual((await owner.next((m) => m.type === 'link-peek-result')).found, false);
    // подтверждение: ПК получает зашифрованный пакет и становится устройством аккаунта
    owner.j({ type: 'link-approve', lid: qlid, blob: 'SEALED-FOR-PC' });
    const pcOk = await pc.next((m) => m.type === 'link-ok');
    assert(pcOk.id === 'qr_owner' && pcOk.blob === 'SEALED-FOR-PC' && pcOk.pub === PUB);
    assert.strictEqual((await owner.next((m) => m.type === 'link-approved')).lid, qlid);
    await owner.next((m) => m.type === 'devices-changed');
    const pcHello = await client(port);
    pcHello.j({ type: 'hello', id: 'qr_owner', name: 'Владелец', token: 'tok-pc-0123456789abcdef', device: 'Windows' });
    await pcHello.next((m) => m.type === 'hello-ok');
    // код одноразовый
    owner.j({ type: 'link-approve', lid: qlid, blob: 'AGAIN' });
    assert.strictEqual((await owner.next((m) => m.type === 'link-fail')).code, 'expired');

    // отказ на телефоне доходит до ПК
    const pc2 = await client(port), lid2 = 'f'.repeat(64);
    pc2.j({ type: 'link-wait', lid: lid2, token: 'tok-pc2-0123456789abcdef' });
    await pc2.next((m) => m.type === 'link-waiting');
    owner.j({ type: 'link-deny', lid: lid2 });
    assert.strictEqual((await pc2.next((m) => m.type === 'link-fail')).code, 'denied');
    owner.j({ type: 'link-approve', lid: lid2, blob: 'LATE' });
    assert.strictEqual((await owner.next((m) => m.type === 'link-fail')).code, 'expired');

    // ПК закрыл окно — код пропадает
    const pc3 = await client(port), lid3 = '1'.repeat(64);
    pc3.j({ type: 'link-wait', lid: lid3, token: 'tok-pc3-0123456789abcdef' });
    await pc3.next((m) => m.type === 'link-waiting');
    pc3.close(); await new Promise((r) => setTimeout(r, 150));
    owner.j({ type: 'link-peek', lid: lid3 });
    assert.strictEqual((await owner.next((m) => m.type === 'link-peek-result')).found, false);

    // код живёт ограниченное время
    const pc4 = await client(port), lid4 = '2'.repeat(64);
    pc4.j({ type: 'link-wait', lid: lid4, token: 'tok-pc4-0123456789abcdef' });
    await pc4.next((m) => m.type === 'link-waiting');
    await new Promise((r) => setTimeout(r, 1700));
    owner.j({ type: 'link-approve', lid: lid4, blob: 'TOO-LATE' });
    assert.strictEqual((await owner.next((m) => m.type === 'link-fail')).code, 'expired');

    // лимит устройств: 5 уже занято — шестое не добавляется
    for (let i = 0; i < 3; i++) {   // владелец + ПК = 2 устройства, добавим ещё три
      const w = await client(port), l = String(i + 3).repeat(64);
      w.j({ type: 'link-wait', lid: l, token: 'tok-fill-' + i + '-0123456789abc' });
      await w.next((m) => m.type === 'link-waiting');
      owner.j({ type: 'link-approve', lid: l, blob: 'B' });
      await w.next((m) => m.type === 'link-ok');
      await owner.next((m) => m.type === 'link-approved');
    }
    const pc6 = await client(port), lid6 = '6'.repeat(64);
    pc6.j({ type: 'link-wait', lid: lid6, token: 'tok-pc6-0123456789abcdef' });
    await pc6.next((m) => m.type === 'link-waiting');
    owner.j({ type: 'link-approve', lid: lid6, blob: 'B' });
    assert.strictEqual((await pc6.next((m) => m.type === 'link-fail')).code, 'too-many');
    assert.strictEqual((await owner.next((m) => m.type === 'link-fail')).code, 'too-many');

    console.log('OK: все проверки сервера пройдены');
    process.exit(0);
  } catch (e) { console.error('FAIL', e); process.exit(1); }
});

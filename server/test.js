'use strict';
// Самопроверка: два клиента, регистрация, занятость ID, присутствие, ретрансляция сообщения и SDP.
process.env.USERS_FILE = require('path').join(require('os').tmpdir(), `bag-users-${process.pid}.json`);
process.env.PORT = '0';
const assert = require('assert');
const WebSocket = require('ws');
const { server } = require('./server');

function client(port) {
  const ws = new WebSocket(`ws://127.0.0.1:${port}`);
  const q = []; const waiters = [];
  ws.on('message', (d) => { const m = JSON.parse(d); const w = waiters.findIndex((x) => x.p(m)); if (w >= 0) waiters.splice(w, 1)[0].r(m); else q.push(m); });
  ws.next = (p, ms = 2000) => new Promise((r, j) => {
    const i = q.findIndex(p); if (i >= 0) return r(q.splice(i, 1)[0]);
    const t = setTimeout(() => j(new Error('timeout')), ms); waiters.push({ p, r: (m) => { clearTimeout(t); r(m); } });
  });
  ws.j = (o) => ws.send(JSON.stringify(o));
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
    const PUB = 'B'.repeat(130);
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

    console.log('OK: все проверки сервера пройдены');
    process.exit(0);
  } catch (e) { console.error('FAIL', e); process.exit(1); }
});

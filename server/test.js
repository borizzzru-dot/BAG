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

    console.log('OK: все проверки сервера пройдены');
    process.exit(0);
  } catch (e) { console.error('FAIL', e); process.exit(1); }
});

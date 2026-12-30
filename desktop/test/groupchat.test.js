// Групповые чаты Windows-клиента: настоящий сервер, четыре клиента. Проверяет формат, совместимый с Android.
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { register, BagClient, isGroupId, linkJoin } from '../src/core/client.js';

const PORT = 19000 + Math.floor(Math.random() * 900);
const URL_ = `ws://127.0.0.1:${PORT}`;
let srv;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const until = async (f, ms = 6000) => { const t = Date.now(); while (Date.now() - t < ms) { const v = await f(); if (v) return v; await sleep(25); } throw new Error('timeout: ' + f); };
const clients = [];
const mk = async (name, id) => { const c = new BagClient({ state: await register({ url: URL_, name, id }), device: 'PC' }); c.start(); clients.push(c); await until(() => c.conn === 'online'); return c; };
const know = async (a, b) => { const r = await a.lookup(b.me); a.ensureContact(b.me, r.name); };

before(async () => {
  srv = spawn(process.execPath, ['server.js'], { cwd: new URL('../../server/', import.meta.url), env: { ...process.env, PORT: String(PORT), HOST: '127.0.0.1', USERS_FILE: join(mkdtempSync(join(tmpdir(), 'bag-')), 'u.json') }, stdio: 'ignore' });
  await until(async () => { try { return (await fetch(`http://127.0.0.1:${PORT}/health`)).ok; } catch { return false; } }, 8000);
});
after(() => { clients.forEach((c) => c.stop()); srv?.kill(); });

test('группа: создание, переписка, доставка, реакции, правка, опрос, «печатает», состав, выход', async () => {
  const a = await mk('Алиса', 'gc_alice'), b = await mk('Боб', 'gc_bob'), c = await mk('Карл', 'gc_carl'), d = await mk('Дина', 'gc_dina');
  await know(a, b); await know(a, c); await know(a, d); await know(b, a); await know(c, a);

  // второе устройство Алисы получает группу через sync
  const code = await a.createLinkCode();
  const a2 = new BagClient({ state: await linkJoin({ url: URL_, code, device: 'PC2' }), device: 'PC2' }); a2.start(); clients.push(a2);
  await until(() => a2.conn === 'online');

  // --- создание ---
  const gid = a.createGroup('  Команда  ', ['gc_bob', 'gc_carl', 'gc_bob']);
  assert.ok(isGroupId(gid) && /^g-[0-9a-f]{10}$/.test(gid));
  assert.deepEqual(a.state.chats[gid].members.sort(), ['gc_alice', 'gc_bob', 'gc_carl']);
  assert.equal(a.createGroup('', ['gc_bob']), null); assert.equal(a.createGroup('X', []), null);
  for (const x of [b, c]) {
    await until(() => x.state.chats[gid]?.members?.length === 3);
    assert.equal(x.state.chats[gid].title, 'Команда');
    const m = x.state.messages[gid][0];
    assert.equal(m.from, 'gc_alice'); assert.equal(m.fromMe, false); assert.match(m.text, /создана/);
    assert.equal(x.state.chats[gid].unread, 1);
    assert.equal(x.nameOf(gid), 'Команда');
    assert.ok(!x.state.chats.gc_alice?.unread, 'сообщение группы не попадает в личный чат автора');
  }
  await until(() => a.state.messages[gid][0].status === 'delivered');
  await until(() => a2.state.chats[gid]?.members?.length === 3 && a2.state.messages[gid]?.[0].fromMe);
  assert.equal(a2.state.chats[gid].title, 'Команда');

  // --- переписка ---
  b.sendMessage(gid, 'Всем привет');
  await until(() => a.state.messages[gid].some((x) => x.text === 'Всем привет') && c.state.messages[gid].some((x) => x.text === 'Всем привет'));
  const hi = a.state.messages[gid].find((x) => x.text === 'Всем привет');
  assert.equal(hi.from, 'gc_bob');
  assert.equal(b.state.messages[gid].find((x) => x.text === 'Всем привет').from, undefined);
  await until(() => b.state.messages[gid].find((x) => x.text === 'Всем привет').status === 'delivered');
  await until(() => a2.state.messages[gid].some((x) => x.text === 'Всем привет'));   // чужое сообщение на втором устройстве Алисы

  // --- реакция и правка ---
  const bobMsg = b.state.messages[gid].find((x) => x.text === 'Всем привет');
  a.react(gid, bobMsg.id, '👍'); c.react(gid, bobMsg.id, '❤️');
  await until(() => b.state.messages[gid].find((x) => x.id === bobMsg.id).reacts?.gc_alice === '👍' && b.state.messages[gid].find((x) => x.id === bobMsg.id).reacts?.gc_carl === '❤️');
  b.editMessage(gid, bobMsg.id, 'Всем привет!');
  await until(() => c.state.messages[gid].find((x) => x.id === bobMsg.id).text === 'Всем привет!');
  assert.equal(c.state.messages[gid].find((x) => x.id === bobMsg.id).edited, true);
  // чужое сообщение править нельзя (даже подделкой): Карл «правит» сообщение Боба
  c.editMessage(gid, bobMsg.id, 'взлом');
  await sleep(400);
  assert.equal(b.state.messages[gid].find((x) => x.id === bobMsg.id).text, 'Всем привет!');

  // --- опрос ---
  a.sendMessage(gid, '', { att: { kind: 'poll', extra: JSON.stringify({ q: 'Когда?', opts: ['Утром', 'Вечером'], votes: {} }) } });
  const poll = await until(() => c.state.messages[gid].find((x) => x.att?.kind === 'poll'));
  await c.vote(gid, poll.id, 1); await b.vote(gid, poll.id, 0);
  await until(() => { const o = JSON.parse(a.state.messages[gid].find((x) => x.att?.kind === 'poll').att.extra).votes; return o.gc_carl === 1 && o.gc_bob === 0; });

  // --- «печатает» ---
  c.sendTyping(gid);
  await until(() => a.typing.get(gid)?.who === 'Карл' && b.typing.has(gid));
  assert.ok(!c.typing.has(gid));
  await until(() => !a.typing.has(gid), 6000);

  // --- состав: добавить ---
  assert.equal(a.addGroupMembers(gid, ['gc_dina', 'gc_bob']), true);          // Боб уже в группе
  await until(() => d.state.chats[gid]?.members?.includes('gc_dina'));
  for (const x of [a, b, c, d]) await until(() => x.state.chats[gid].members.length === 4);
  assert.match(d.state.messages[gid].at(-1).text, /добавил/);
  assert.equal(a.addGroupMembers(gid, ['gc_dina']), false);

  // --- состав: убрать Карла ---
  let removed = null; c.on('group-removed', (g) => { removed = g; });
  assert.equal(a.removeGroupMember(gid, 'gc_carl'), true);
  await until(() => removed === gid && !c.state.chats[gid] && !c.state.messages[gid]);
  for (const x of [a, b, d]) await until(() => x.state.chats[gid].members.length === 3 && !x.state.chats[gid].members.includes('gc_carl'));
  b.sendMessage(gid, 'без Карла');
  await until(() => a.state.messages[gid].some((x) => x.text === 'без Карла') && d.state.messages[gid].some((x) => x.text === 'без Карла'));
  assert.ok(!c.state.messages[gid]);

  // --- выход Боба ---
  assert.equal(b.leaveGroup(gid), true);
  assert.ok(!b.state.chats[gid] && !b.state.messages[gid]);
  for (const x of [a, d]) await until(() => !x.state.chats[gid].members.includes('gc_bob') && x.state.chats[gid].members.length === 2);
  assert.match(a.state.messages[gid].at(-1).text, /вышел/);
  await until(() => !a2.state.chats[gid].members.includes('gc_bob'));
  assert.equal(b.leaveGroup(gid), false);   // чата уже нет
});

test('группа: событие с ответами «приду/возможно/нет» и метка участника', async () => {
  const a = await mk('Эва', 'ev_alice'), b = await mk('Ян', 'ev_bob'), c = await mk('Зоя', 'ev_carl');
  await know(a, b); await know(a, c); await know(b, a); await know(c, a);
  const gid = a.createGroup('События', ['ev_bob', 'ev_carl']);
  await until(() => b.state.chats[gid]?.members?.length === 3 && c.state.chats[gid]?.members?.length === 3);
  const at = Date.now() + 864e5;
  a.sendMessage(gid, '', { att: { kind: 'event', extra: JSON.stringify({ t: 'Встреча', at, p: 'Офис', rsvp: {} }) } });
  const find = (x) => x.state.messages[gid]?.find((m) => m.att?.kind === 'event');
  await until(() => find(b) && find(c));
  const mid = find(a).id;
  assert.equal(find(b).id, mid);
  b.rsvp(gid, mid, 'yes'); c.rsvp(gid, mid, 'maybe');
  const rs = (x) => JSON.parse(find(x).att.extra).rsvp;
  await until(() => rs(a).ev_bob === 'yes' && rs(a).ev_carl === 'maybe' && rs(c).ev_bob === 'yes' && rs(b).ev_carl === 'maybe');
  b.rsvp(gid, mid, 'yes');   // повторное нажатие снимает ответ
  await until(() => !('ev_bob' in rs(a)) && !('ev_bob' in rs(c)));
  assert.equal(JSON.parse(find(a).att.extra).t, 'Встреча');
  // метки: каждый задаёт только свою, видят все
  c.setMyTag(gid, '  бухгалтер  ');
  await until(() => a.state.chats[gid].tags?.ev_carl === 'бухгалтер' && b.state.chats[gid].tags?.ev_carl === 'бухгалтер');
  assert.equal(c.state.chats[gid].tags.ev_carl, 'бухгалтер');
  c.setMyTag(gid, '');
  await until(() => !a.state.chats[gid].tags?.ev_carl);
});

test('group picker: searchable ID/name, duplicate contacts, retained selection, full-group bound', async()=>{
  const {participantSelection}=await import('../src/ui/participant-picker.js');
  const p=participantSelection([{id:'anna',name:'Анна'},{id:'bob',name:'Боб'},{id:'anna',name:'Анна'},{id:'ch',name:'Чарли'}],{existing:2,limit:4,initial:['invalid','anna','anna']});
  assert.deepEqual(p.ids,['anna']);assert.equal(p.count,3);assert.deepEqual(p.matching('  @BOB ').map(x=>x.id),['bob']);assert.deepEqual(p.matching('АНН').map(x=>x.id),['anna']);
  assert.equal(p.select('bob',true),true);assert.equal(p.count,4);assert.equal(p.select('ch',true),false);assert.deepEqual(p.matching('чар').map(x=>x.id),['ch']);assert.deepEqual(p.ids,['anna','bob']);
  assert.equal(p.select('bob',false),true);assert.equal(p.select('ch',true),true);assert.deepEqual(p.ids,['anna','ch']);assert.equal(p.select('someone',true),false);
  const full=participantSelection([{id:'x',name:'X'}],{existing:50,limit:50,initial:['x']});assert.deepEqual(full.ids,[]);assert.equal(full.select('x',true),false);
});

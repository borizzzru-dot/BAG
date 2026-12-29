import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { register, linkJoin, BagClient } from '../src/core/client.js';
import * as Crypto from '../src/core/crypto.js';

const PORT = 18000 + Math.floor(Math.random() * 1000);
const URL_ = `ws://127.0.0.1:${PORT}`;
let srv;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const until = async (f, ms = 5000) => { const t = Date.now(); while (Date.now() - t < ms) { const v = await f(); if (v) return v; await sleep(25); } throw new Error('timeout: ' + f); };
const waitEvent = (c, ev, pred = () => true, ms = 5000) => new Promise((res, rej) => { const t = setTimeout(() => rej(new Error('no event ' + ev)), ms); const off = c.on(ev, (...a) => { if (pred(...a)) { clearTimeout(t); off(); res(a); } }); });
const mk = (state, device) => { const c = new BagClient({ state, device }); c.start(); return c; };
const online = (c) => until(() => c.conn === 'online');
const clients = [];

before(async () => {
  srv = spawn(process.execPath, ['server.js'], { cwd: new URL('../../server/', import.meta.url), env: { ...process.env, PORT: String(PORT), HOST: '127.0.0.1', USERS_FILE: join(mkdtempSync(join(tmpdir(), 'bag-')), 'u.json') }, stdio: 'ignore' });
  await until(async () => { try { return (await fetch(`http://127.0.0.1:${PORT}/health`)).ok; } catch { return false; } }, 8000);
});
after(() => { clients.forEach((c) => c.stop()); srv?.kill(); });

test('регистрация, личные сообщения, доставка, очередь для офлайна', async () => {
  const a = mk(await register({ url: URL_, name: 'Алиса', id: 'alice_t1' }), 'PC'); clients.push(a);
  const b = mk(await register({ url: URL_, name: 'Боб', id: 'bob_t1' }), 'PC'); clients.push(b);
  await online(a); await online(b);
  assert.deepEqual(await a.lookup('nobody_xx'), { id: 'nobody_xx', found: false, name: null, online: false, pub: null });
  const l = await a.lookup('bob_t1'); assert.ok(l.found && l.pub);
  a.ensureContact('bob_t1', l.name);
  const got = waitEvent(b, 'message');
  const m = a.sendMessage('bob_t1', 'Привет, Боб! 🙂');
  const [from, msg] = await got;
  assert.equal(from, 'alice_t1'); assert.equal(msg.text, 'Привет, Боб! 🙂');
  await until(() => a.state.messages.bob_t1[0].status === 'delivered');
  assert.equal(b.state.contacts[0].name, 'Алиса');
  assert.equal(b.state.chats.alice_t1.unread, 1);
  // офлайн: Боб отключается, сообщение ждёт на сервере
  const bs = b.state; b.stop(); await sleep(200);
  a.sendMessage('bob_t1', 'пока тебя нет');
  await until(() => a.state.messages.bob_t1[1].status === 'sent');
  const b2 = mk(bs, 'PC'); clients.push(b2);
  await until(() => b2.state.messages.alice_t1?.some((x) => x.text === 'пока тебя нет'));
});

test('привязка Windows к аккаунту по коду: ключ, контакты, синхронизация двух устройств', async () => {
  const a = mk(await register({ url: URL_, name: 'Анна', id: 'anna_t2' }), 'Android'); clients.push(a);
  const b = mk(await register({ url: URL_, name: 'Борис', id: 'boris_t2' }), 'Android'); clients.push(b);
  await online(a); await online(b);
  const lb = await a.lookup('boris_t2'); a.ensureContact('boris_t2', lb.name);
  a.sendMessage('boris_t2', 'до привязки');
  await until(() => b.state.messages.anna_t2?.length === 1);

  const code = await a.createLinkCode();
  assert.match(code, /^([A-Z2-7]{4}-){4}[A-Z2-7]{4}$/);
  await assert.rejects(linkJoin({ url: URL_, code: 'AAAA-AAAA-AAAA-AAAA-AAAA' }), /bad-code/);
  const st2 = await linkJoin({ url: URL_, code, device: 'Windows' });
  assert.equal(st2.profile.id, 'anna_t2'); assert.equal(st2.profile.priv, a.state.profile.priv);
  assert.equal(st2.contacts[0].id, 'boris_t2');
  await assert.rejects(linkJoin({ url: URL_, code }), /bad-code/, 'код одноразовый');
  const w = mk(st2, 'Windows'); clients.push(w);
  await online(w);
  await until(() => a.devices.length === 2 && a.devices.every((d) => d.online) || (a.refreshDevices(), false));

  // Windows отправляет — Борис получает от anna_t2, Android видит копию
  const gotB = waitEvent(b, 'message');
  w.sendMessage('boris_t2', 'с Windows');
  assert.equal((await gotB)[1].text, 'с Windows');
  await until(() => a.state.messages.boris_t2?.some((x) => x.text === 'с Windows' && x.fromMe));
  // Android отправляет — копия на Windows
  a.sendMessage('boris_t2', 'с Android');
  await until(() => w.state.messages.boris_t2?.some((x) => x.text === 'с Android' && x.fromMe));
  // Борис пишет — приходит на оба устройства
  const gotBoth = Promise.all([waitEvent(a, 'message'), waitEvent(w, 'message')]);
  b.sendMessage('anna_t2', 'вам обоим');
  await gotBoth;

  // Избранное синхронизируется
  w.sendMessage('anna_t2', 'заметка');
  await until(() => a.state.messages.anna_t2?.some((x) => x.text === 'заметка'));

  // Опрос и голос с Windows
  const poll = JSON.stringify({ q: 'Чай?', opts: ['да', 'нет'], votes: {} });
  const pm = a.sendMessage('boris_t2', '', { att: { kind: 'poll', extra: poll } });
  await until(() => w.state.messages.boris_t2?.some((x) => x.id === pm.id));
  await until(() => b.state.messages.anna_t2?.some((x) => x.id === pm.id));
  await w.vote('boris_t2', pm.id, 1);
  await until(() => JSON.parse(a.state.messages.boris_t2.find((x) => x.id === pm.id).att.extra).votes.anna_t2 === 1);
  await until(() => JSON.parse(b.state.messages.anna_t2.find((x) => x.id === pm.id).att.extra).votes.anna_t2 === 1);

  // вложение: файл
  const data = Buffer.from('hello bag').toString('base64');
  const gotF = waitEvent(b, 'message', (f, m2) => m2.att?.kind === 'file');
  w.sendMessage('boris_t2', '', { att: { kind: 'file', name: 'a.txt', mime: 'text/plain', data } });
  assert.equal((await gotF)[1].att.data, data);

  // отзыв устройства
  const rev = waitEvent(w, 'revoked');
  await until(() => a.devices.length === 2);
  a.revokeDevice(a.devices.find((d) => !d.current).id);
  await rev;
});

test('сигналы звонка шифруются и доходят; call-taken на второе устройство', async () => {
  const a = mk(await register({ url: URL_, name: 'К1', id: 'call_a3' })); clients.push(a);
  const b = mk(await register({ url: URL_, name: 'К2', id: 'call_b3' })); clients.push(b);
  await online(a); await online(b);
  await a.lookup('call_b3'); a.ensureContact('call_b3', 'К2');
  const sig = waitEvent(b, 'call-signal');
  assert.ok(await a.sendCall({ type: 'call-offer', to: 'call_b3', sdp: 'v=0', video: true }));
  const [s] = await sig;
  assert.equal(s.type, 'call-offer'); assert.equal(s.from, 'call_a3'); assert.equal(s.sdp, 'v=0'); assert.equal(s.video, true);
  const ice = waitEvent(a, 'call-signal');
  await b.sendCall({ type: 'ice', to: 'call_a3', sdpMid: '0', sdpMLineIndex: 0, candidate: 'candidate:1' });
  assert.equal((await ice)[0].candidate, 'candidate:1');
});

test('реакции, правка и удаление у всех доходят до собеседника; чужое сообщение править нельзя', async () => {
  const a = mk(await register({ url: URL_, name: 'Вера', id: 'vera_t4' }), 'PC'); clients.push(a);
  const b = mk(await register({ url: URL_, name: 'Глеб', id: 'gleb_t4' }), 'PC'); clients.push(b);
  await online(a); await online(b);
  const l = await a.lookup('gleb_t4'); a.ensureContact('gleb_t4', l.name);
  const got = waitEvent(b, 'message');
  const m = a.sendMessage('gleb_t4', 'первый вариант');
  await got;
  const id = a.state.messages.gleb_t4[0].id;
  await b.react('vera_t4', id, '👍');
  await until(() => a.state.messages.gleb_t4[0].reacts?.gleb_t4 === '👍');
  await b.react('vera_t4', id, '👍');   // повторно — снимает
  await until(() => !a.state.messages.gleb_t4[0].reacts?.gleb_t4);
  await a.editMessage('gleb_t4', id, 'исправлено');
  await until(() => b.state.messages.vera_t4[0].text === 'исправлено' && b.state.messages.vera_t4[0].edited);
  await b.editMessage('vera_t4', id, 'подделка');   // у Глеба это чужое сообщение
  await sleep(300);
  assert.equal(b.state.messages.vera_t4[0].text, 'исправлено');
  assert.equal(a.state.messages.gleb_t4[0].text, 'исправлено');
  await a.deleteForEveryone('gleb_t4', id);
  await until(() => !b.state.messages.vera_t4?.length);
  assert.equal(a.state.messages.gleb_t4.length, 0);
});

test('Android-shaped encrypted call routing: targeted device, CID integrity, ordered trickle ICE', async()=>{
  const a=mk(await register({url:URL_,name:'Windows',id:'route_pc23'}),'Windows'); clients.push(a);
  const b=mk(await register({url:URL_,name:'Android fixture',id:'route_droid23'}),'Android'); clients.push(b);
  await online(a); await online(b);
  const linked=await linkJoin({url:URL_,code:await b.createLinkCode(),device:'second-device'});
  const other=mk(linked,'second-device'); clients.push(other); await online(other);
  assert.match(a.myDeviceId,/^[a-f0-9]{12}$/); assert.match(b.myDeviceId,/^[a-f0-9]{12}$/);
  const cid=crypto.randomUUID(), seen=[];
  other.on('call-signal',m=>seen.push(m));
  const invite=waitEvent(b,'call-signal',m=>m.type==='call-offer');
  assert.ok(await a.sendCall({type:'call-offer',to:b.me,cid,toDevice:b.myDeviceId,sdp:'v=0',video:true}));
  const [offer]=await invite;
  assert.equal(offer.cid,cid); assert.equal(offer.fromDevice,a.myDeviceId); assert.equal(offer.toDevice,b.myDeviceId);
  // Exact Android BagRepository envelope/AAD: routing fields in both plaintext
  // authenticated body and outer route; xk2 must remain separate from Windows xk.
  const key=await b.ensureKey(a.me);
  const body={cid,toDevice:a.myDeviceId,t:Date.now(),sdp:'v=0',xa2:1};
  const cipher=await Crypto.sealText(key,`call-call-answer|${b.me}|${a.me}|`,JSON.stringify(body));
  const answer=waitEvent(a,'call-signal',m=>m.type==='call-answer');
  assert.ok(b.send({type:'call-answer',to:a.me,cid,toDevice:a.myDeviceId,enc:cipher}));
  const [response]=await answer; assert.equal(response.cid,cid); assert.equal(response.xa2,1); assert.equal(response.fromDevice,b.myDeviceId); assert.equal(response.xa,undefined);
  const ordered=[];
  b.on('call-signal',m=>{if(m.type==='ice') ordered.push(m.candidate);});
  const send=await Promise.all([0,1,2].map(i=>a.sendCall({type:'ice',to:b.me,cid,toDevice:b.myDeviceId,candidate:'candidate:'+i,sdpMid:'0',sdpMLineIndex:0})));
  assert.deepEqual(send,[true,true,true]);
  await until(()=>ordered.length===3); assert.deepEqual(ordered,['candidate:0','candidate:1','candidate:2']);
  let wrong=0; a.on('call-signal',m=>{if(m.type==='call-answer')wrong++;});
  // Outer mismatch cannot be accepted even with legitimately authenticated cipher.
  assert.ok(b.send({type:'call-answer',to:a.me,cid:'wrong-cid',toDevice:a.myDeviceId,enc:cipher}));
  await sleep(350);
  assert.equal(wrong,0); assert.deepEqual(seen,[]);
});

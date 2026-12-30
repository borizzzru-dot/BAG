'use strict';
// All tests use disposable loopback processes and synthetic identities, never a real BAG server.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const crypto = require('node:crypto');
const { spawn } = require('node:child_process');
const WebSocket = require('ws');
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'bag-hardening-'));
const usersFile = path.join(dir, 'users.json');
const pendingFile = usersFile + '.pending';
const sockets = new Set();
let proc;
const token = (id) => 'synthetic-token-' + id;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const is = (type, props = {}) => (m) => m.type === type && Object.entries(props).every(([k, v]) => m[k] === v);
async function start() {
  proc = spawn(process.execPath, ['-e', 'const {server}=require("./server");server.listen(0,"127.0.0.1",()=>console.log("PORT="+server.address().port))'], {
    cwd: __dirname,
    env: { ...process.env, USERS_FILE: usersFile, PENDING_FILE: pendingFile, FCM_KEY_FILE: path.join(dir, 'no-fcm'), TLS_CERT: '', TLS_KEY: '', QUEUE_GLOBAL_MAX: '8192' },
    stdio: ['ignore', 'pipe', 'pipe']
  });
  let output = '';
  proc.stdout.on('data', (d) => { output += d; });
  proc.stderr.on('data', (d) => { output += d; });
  for (let i = 0; i < 100; i++) {
    const m = output.match(/PORT=(\d+)/);
    if (m) return Number(m[1]);
    if (proc.exitCode !== null) throw Error(output);
    await wait(25);
  }
  throw Error('server startup timeout: ' + output);
}
async function stop() {
  if (proc && proc.exitCode === null && proc.signalCode === null) {
    const done = new Promise((r) => proc.once('exit', r));
    proc.kill('SIGKILL'); await done;
  }
  for (const ws of sockets) ws.terminate();
  sockets.clear();
}
async function client(port, id, capability = true, extra = {}) {
  const ws = new WebSocket('ws://127.0.0.1:' + port);
  sockets.add(ws);
  const q = [];
  ws.on('message', (d) => q.push(JSON.parse(d.toString())));
  await new Promise((r, j) => { ws.once('open', r); ws.once('error', j); });
  ws.j = (m) => ws.send(JSON.stringify(m));
  ws.next = async (p, ms = 1500) => {
    for (const until = Date.now() + ms; Date.now() < until; ) {
      const i = q.findIndex(p); if (i >= 0) return q.splice(i, 1)[0];
      await wait(10);
    }
    throw Error('missing expected test event');
  };
  ws.none = async (p, ms = 200) => {
    for (const until = Date.now() + ms; Date.now() < until; ) {
      assert(!q.some(p), 'unexpected event'); await wait(10);
    }
  };
  ws.leave = async () => {
    if (ws.readyState === WebSocket.CLOSED) return;
    const close = new Promise((r) => ws.once('close', r));
    ws.close(); await close;
  };
  if (id) {
    ws.j({ type: 'hello', id, token: token(id), durableAck: capability, ...extra });
    ws.hello = await ws.next(is('hello-ok'));
    assert.equal(ws.hello.durableAck, capability);
  }
  return ws;
}
const sendAck = (ws, m) => ws.j({ type: 'delivery-ack', deliveryId: m.deliveryId });
async function main() {
  // Old account format + legacy queue migration. Token is the original test fixture token.
  fs.writeFileSync(usersFile, JSON.stringify({ migr_user: { name: 'Migr', tokenHash: crypto.createHash('sha256').update(token('migr_user')).digest('hex') } }));
  const h = crypto.createHash('sha256').update(token('migr_user')).digest('hex');
  fs.writeFileSync(pendingFile, JSON.stringify({ ['migr_user#' + h]: [{ ts: Date.now(), bytes: 8, out: { type: 'msg', from: 'old_user', to: 'migr_user', id: 'legacy_1', enc: 'x' } }] }));
  let port = await start();
  const migr = await client(port, 'migr_user');
  const migrated = await migr.next(is('msg', { id: 'legacy_1' }));
  assert(migrated.deliveryId);
  sendAck(migr, migrated);
  const a = await client(port, 'audit_alice'), b = await client(port, 'audit_bob');
  const reserved = await client(port, 'constructor'); // formerly inherited property caused process exit
  assert.equal(reserved.hello.id, 'constructor');
  const junk = await client(port, null);
  junk.j({ type: 'hello', id: 'wrong_key', token: token('wrong_key'), pub: 'a'.repeat(128) });
  await junk.next(is('error', { code: 'bad-key' }));
  a.j({ type: 'hello', id: 'audit_other', token: token('audit_other') });
  await a.next(is('error', { code: 'already-hello' }));
  b.j({ type: 'lookup', id: 'audit_other' }); assert.equal((await b.next(is('lookup-result', { id: 'audit_other' }))).found, false);
  a.j({ type: 'ack', to: 'audit_bob' }); await a.next(is('error', { code: 'bad-frame' }));
  await b.none(is('ack'));
  a.j({ type: 'msg', to: 'audit_bob', id: 'durable_1', enc: 'first' });
  await a.next(is('accepted', { id: 'durable_1' }));
  const first = await b.next(is('msg', { id: 'durable_1' }));
  assert(first.deliveryId);
  // Retry before receipt must not create a second pending item.
  a.j({ type: 'msg', to: 'audit_bob', id: 'durable_1', enc: 'first-retry' });
  await a.next(is('accepted', { id: 'durable_1' }));
  await b.none(is('msg', { id: 'durable_1' }));
  // Recipient did not commit; kill server, restart, retain the same delivery ID.
  await stop();
  port = await start();
  const a2 = await client(port, 'audit_alice'), b2 = await client(port, 'audit_bob');
  const retransmit = await b2.next(is('msg', { id: 'durable_1' }));
  assert.equal(retransmit.deliveryId, first.deliveryId);
  // Another account cannot ACK the recipient's delivery.
  sendAck(a2, retransmit);
  await b2.leave();
  const b3 = await client(port, 'audit_bob');
  const again = await b3.next(is('msg', { id: 'durable_1' }));
  assert.equal(again.deliveryId, first.deliveryId);
  sendAck(b3, again);
  // Establish ordering: lookup executes after ACK on same WebSocket.
  b3.j({ type: 'lookup', id: 'audit_alice' }); await b3.next(is('lookup-result', { id: 'audit_alice' }));
  await b3.leave();
  const b4 = await client(port, 'audit_bob');
  await b4.none(is('msg', { id: 'durable_1' }));
  // Queue rejects oversized incoming items without evicting prior accepted messages.
  await b4.leave();
  a2.j({ type: 'msg', to: 'audit_bob', id: 'keep_me', enc: 'ok' });
  await a2.next(is('accepted', { id: 'keep_me' }));
  a2.j({ type: 'msg', to: 'audit_bob', id: 'too_big', enc: 'b'.repeat(9000) });
  await a2.next(is('undelivered', { id: 'too_big', reason: 'queue-full' }));
  const b5 = await client(port, 'audit_bob');
  const kept = await b5.next(is('msg', { id: 'keep_me' })); sendAck(b5, kept);
  await b5.none(is('msg', { id: 'too_big' }));
  // Reproduce the partial multi-device rejection: 5 KB fits one device, but
  // not twice in the fixture's 8 KB global queue. A negative server response
  // does not prevent a genuine later receipt from a device already delivered.
  const multi = await client(port, 'capacity_multi');
  const join = await client(port, null);
  const lid = 'a'.repeat(64);
  const secondToken = token('capacity_multi_second');
  multi.j({type:'link-open', lid, blob:'synthetic-link'});
  await multi.next(is('link-opened', {lid}));
  join.j({type:'link-join', lid, token:secondToken});
  await join.next(is('link-ok', {id:'capacity_multi'}));
  await multi.next(is('devices-changed'));
  const second = await client(port, 'capacity_multi', true, {token:secondToken});
  a2.j({type:'msg', to:'capacity_multi', id:'partial_multi', enc:'x'.repeat(5000)});
  await a2.next(is('undelivered', {id:'partial_multi', reason:'queue-full'}));
  const partial = await multi.next(is('msg', {id:'partial_multi'}));
  await second.none(is('msg', {id:'partial_multi'}));
  // A retry with the same stable identity cannot enqueue a duplicate for the
  // already pending recipient, even though acceptance is still incomplete.
  a2.j({type:'msg', to:'capacity_multi', id:'partial_multi', enc:'y'.repeat(5000)});
  await a2.next(is('undelivered', {id:'partial_multi', reason:'queue-full'}));
  await multi.none(is('msg', {id:'partial_multi'}));
  multi.j({type:'ack', to:'audit_alice', id:'partial_multi'});
  const actualReceipt = await a2.next(is('ack', {id:'partial_multi', from:'capacity_multi'}));
  sendAck(a2, actualReceipt);
  sendAck(multi, partial);
  await multi.leave(); await second.leave(); await join.leave();
  console.log('OK: partial two-device capacity rejection, stable-ID dedup, later genuine receipt');
  // Explicit audience ACL plus empty comment snapshot and deletion reconciliation.
  const c = await client(port, 'audit_carol');
  a2.j({ type: 'privacy', storyAudience: 'contacts', storyAudienceUpdate: true, storyContacts: ['audit_bob'], hideOnline: true });
  a2.j({ type: 'status', sid: 'story_id', text: 'private', color: 1, opId: 'status_op' });
  await a2.next(is('accepted', { opId: 'status_op' }));
  c.j({ type: 'subscribe', ids: ['audit_alice'] });
  const denied = await c.next(is('statuses-snapshot', { from: 'audit_alice' })); assert.deepEqual(denied.ids, []);
  c.j({ type: 'status-comment', author: 'audit_alice', sid: 'story_id', cid: 'deny_c', text: 'denied', opId: 'deny_op' });
  await c.next(is('undelivered', { opId: 'deny_op', reason: 'forbidden' }));
  c.j({ type: 'status-comment', author: 'audit_alice', sid: 'no_story', cid: 'lost_c', text: 'expired', opId: 'expired_op' });
  await c.next(is('undelivered', { opId: 'expired_op', reason: 'status-unavailable' }));
  await c.none(is('status', { sid: 'story_id' }));
  b5.j({ type: 'subscribe', ids: ['audit_alice'] });
  await b5.next(is('status', { sid: 'story_id' }));
  assert.deepEqual((await b5.next(is('status-comments', { sid: 'story_id' }))).list, []);
  b5.j({ type: 'status-comment', author: 'audit_alice', sid: 'story_id', cid: 'c1', text: 'comment' });
  await a2.next(is('status-comment', { cid: 'c1' }));
  await b5.leave();
  a2.j({ type: 'status-comment-del', author: 'audit_alice', sid: 'story_id', cid: 'c1', opId: 'delete_c1' });
  await a2.next(is('accepted', { opId: 'delete_c1' }));
  const b6 = await client(port, 'audit_bob');
  b6.j({ type: 'subscribe', ids: ['audit_alice'] });
  await b6.next(is('status', { sid: 'story_id' }));
  assert.deepEqual((await b6.next(is('status-comments', { sid: 'story_id' }))).list, []);
  a2.j({ type: 'privacy', storyAudience: 'contacts', storyAudienceUpdate: true, storyContacts: [] });
  await b6.next(is('status-del', { sid: 'story_id' }));
  // Another reconnect with stale local public setting must not broaden the persisted private audience.
  const newAlice = await client(port, 'audit_alice', true, { storyAudience: 'public' });
  assert.equal(newAlice.hello.storyAudience, 'contacts');
  newAlice.j({ type: 'privacy', storyAudience: 'public', hideOnline: false });
  newAlice.j({ type: 'status', sid: 'private2', text: 'still private' });
  await newAlice.next(is('status', { sid: 'private2' }));
  await b6.none(is('status', { sid: 'private2' }));
  await c.none(is('status', { sid: 'private2' }));
  newAlice.j({ type: 'privacy', storyAudience: 'public', storyAudienceUpdate: true });
  await b6.next(is('status', { sid: 'private2' }));
  b6.j({ type: 'unsubscribe', ids: ['audit_alice'] });
  await b6.next(is('statuses-snapshot', { from: 'audit_alice' }));
  newAlice.j({ type: 'status', sid: 'public3', text: 'public now' });
  await c.next(is('status', { sid: 'public3' }));
  await b6.none(is('status', { sid: 'public3' }));
  // Missing FCM: do not report a successful wake for an offline device.
  const sleeper = await client(port, 'sleep_user', false, { fcm: 'synthetic-fcm-token-not-real' });
  await sleeper.leave();
  newAlice.j({ type: 'call-offer', to: 'sleep_user', enc: 'call', cid: 'call_1', gid: 'group_1' });
  const undelivered = await newAlice.next(is('undelivered', { to: 'sleep_user' }));
  assert.equal(undelivered.cid, 'call_1'); assert.equal(undelivered.gid, 'group_1');
  // Legacy client still receives old envelope and needs no new ACK.
  const legacy = await client(port, 'legacy_pc', false);
  newAlice.j({ type: 'msg', to: 'legacy_pc', id: 'legacy_2', enc: 'legacy' });
  const old = await legacy.next(is('msg', { id: 'legacy_2' }));
  assert.equal(old.deliveryId, undefined); assert.equal(old.fromDevice, newAlice.hello.dev);
  console.log('OK: persisted restart/ACK, migration, malformed frames, account binding, queue quotas, status ACL/snapshots, no-FCM accuracy, legacy interop');
}
main().catch((e) => { console.error('FAIL:', e); process.exitCode = 1; }).finally(async () => { await stop(); fs.rmSync(dir, { recursive: true, force: true }); });

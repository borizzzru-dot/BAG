'use strict';
// Loopback-only: synthetic accounts, synthetic 5 MiB file, and temporary queue.
const assert = require('node:assert/strict');
const fs = require('node:fs'), path = require('node:path'), os = require('node:os');
const crypto = require('node:crypto');
const WebSocket = require('ws');
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'bag-presence-capacity-'));
process.env.USERS_FILE = path.join(dir, 'users.json');
process.env.PENDING_FILE = path.join(dir, 'pending.json');
process.env.FCM_KEY_FILE = path.join(dir, 'no-fcm');
process.env.TLS_CERT = process.env.TLS_KEY = '';
delete process.env.MAX_FRAME;
delete process.env.QUEUE_GLOBAL_MAX;
process.on('exit', () => fs.rmSync(dir, { recursive: true, force: true }));
const { server } = require('./server');
const WIRE = 10 * 1024 * 1024;
const RX = WIRE + 64 * 1024;
const wait = ms => new Promise(r => setTimeout(r, ms));
const is = (type, props = {}) => m => m.type === type && Object.entries(props).every(([k,v]) => m[k] === v);
async function client(port, id, modern = true, hidden = false) {
  const ws = new WebSocket('ws://127.0.0.1:' + port);
  const queue = [];
  ws.on('message', d => queue.push(JSON.parse(d.toString())));
  await new Promise((r,j) => { ws.once('open',r); ws.once('error',j); });
  ws.j = m => ws.send(JSON.stringify(m));
  ws.next = async (predicate, timeout = 4000) => {
    const until = Date.now() + timeout;
    do {
      const n = queue.findIndex(predicate);
      if (n >= 0) return queue.splice(n,1)[0];
      await wait(20);
    } while (Date.now() < until);
    throw new Error('Expected packet not received');
  };
  ws.none = async (predicate, timeout = 300) => {
    const until = Date.now() + timeout;
    do { assert(!queue.some(predicate),'Unexpected packet'); await wait(20); } while (Date.now() < until);
  };
  ws.j({type:'hello', id, name:id, token:'fixture-token-'+id, durableAck:true, hideOnline:hidden, ...(modern ? {rxFrameBytes:RX} : {})});
  ws.hello = await ws.next(is('hello-ok'));
  return ws;
}
async function close(ws, abrupt = false) {
  const done = new Promise(r => ws.once('close',r));
  if (abrupt) ws.terminate(); else ws.close(1000,'bye');
  await done;
  await wait(100);
}
function accepted(ws, id) { return ws.next(is('accepted',{id}), 10000); }
function ack(ws, msg) { assert(msg.deliveryId); ws.j({type:'delivery-ack',deliveryId:msg.deliveryId}); }
const FILE = 5 * 1024 * 1024;
function encryptedFile() {
  const data = Buffer.alloc(FILE, 0xA5), key = crypto.randomBytes(32), nonce = crypto.randomBytes(12);
  const plain = JSON.stringify({text:'synthetic', att:{kind:'file',name:'fixture.bin',mime:'application/octet-stream',data:data.toString('base64')}});
  const cipher = crypto.createCipheriv('aes-256-gcm', key, nonce);
  const enc = Buffer.concat([nonce,cipher.update(plain),cipher.final(),cipher.getAuthTag()]).toString('base64');
  function verify(received) {
    assert.equal(received, enc);
    const b = Buffer.from(received,'base64');
    const dec=crypto.createDecipheriv('aes-256-gcm',key,b.subarray(0,12));
    dec.setAuthTag(b.subarray(b.length-16));
    const restored=Buffer.from(JSON.parse(Buffer.concat([dec.update(b.subarray(12,-16)),dec.final()])).att.data,'base64');
    assert.equal(restored.length,FILE); assert(restored.equals(data));
  }
  return {enc,verify};
}
server.listen(0,'127.0.0.1', async () => {
  try {
    const port = server.address().port;
    const a = await client(port,'watcher_test');
    let b = await client(port,'friend_test');
    a.j({type:'subscribe',ids:['friend_test']});
    await a.next(is('presence',{id:'friend_test',online:true}));
    // Unexpected close followed by quick same-device login: no offline flash.
    await close(b,true);
    a.j({type:'lookup',id:'friend_test'});
    assert.equal((await a.next(is('lookup-result',{id:'friend_test'}))).online,true);
    b = await client(port,'friend_test');
    await a.none(is('presence',{id:'friend_test'}),500);
    // Explicit privacy is never delayed and repeating it doesn't spam.
    b.j({type:'privacy',hideOnline:true});
    await a.next(is('presence',{id:'friend_test',online:false}));
    b.j({type:'privacy',hideOnline:true});
    await a.none(is('presence',{id:'friend_test'}));
    b.j({type:'privacy',hideOnline:false});
    await a.next(is('presence',{id:'friend_test',online:true}));
    // A genuinely disconnected peer eventually becomes offline.
    await close(b,true);
    await a.next(is('presence',{id:'friend_test',online:false}),5500);
    b = await client(port,'friend_test');
    await a.next(is('presence',{id:'friend_test',online:true}));
    // Clean logout is immediate, not grace; prior authenticated socket replacement
    // also cannot toggle presence.
    const bReplacement = await client(port,'friend_test');
    await a.none(is('presence',{id:'friend_test'}),400);
    b = bReplacement;
    await close(b);
    await a.next(is('presence',{id:'friend_test',online:false}),1000);
    console.log('OK: presence grace, expiry, immediate privacy/logout, same-device replacement, dedup');

    assert.equal(a.hello.maxFrameBytes,WIRE);
    let modern=await client(port,'modern_test');
    const legacy=await client(port,'legacy_test',false);
    const file=encryptedFile();
    function send(to,id) { const packet={type:'msg',to,id,enc:file.enc}; assert(Buffer.byteLength(JSON.stringify(packet))<WIRE); a.j(packet); }
    send('modern_test','full_file');
    await accepted(a,'full_file');
    const direct=await modern.next(is('msg',{id:'full_file'}),10000);
    file.verify(direct.enc); ack(modern,direct);
    // Existing Android clients must never receive the unsupported frame.
    send('legacy_test','legacy_big');
    await a.next(is('undelivered',{id:'legacy_big',reason:'recipient-update-required'}),10000);
    await legacy.none(is('msg',{id:'legacy_big'}));
    legacy.j({type:'lookup',id:'watcher_test'});
    assert((await legacy.next(is('lookup-result',{id:'watcher_test'}))).found);
    await wait(300);
    // Offline quota fits two files and rejects the third, without removing the first two.
    await close(modern);
    send('modern_test','offline_a'); await accepted(a,'offline_a');
    send('modern_test','offline_b'); await accepted(a,'offline_b');
    send('modern_test','offline_c'); await a.next(is('undelivered',{id:'offline_c',reason:'queue-full'}),10000);
    const before=require('./pending-queue').readQueueSnapshot(process.env.PENDING_FILE);
    assert(Object.values(before).flat().some(it=>it.out.id==='offline_a'));
    assert(Object.values(before).flat().some(it=>it.out.id==='offline_b'));
    // Downgrade receiver with an old app: skip unsupported frames, permit
    // a small subsequent message, retain the large items until upgrade.
    modern=await client(port,'modern_test',false);
    await modern.none(is('msg'));
    a.j({type:'msg',to:'modern_test',id:'small_after',enc:'synthetic'});
    await accepted(a,'small_after');
    ack(modern,await modern.next(is('msg',{id:'small_after'})));
    await close(modern);
    modern=await client(port,'modern_test');
    const x=await modern.next(is('msg',{id:'offline_a'}),10000);
    const y=await modern.next(is('msg',{id:'offline_b'}),10000);
    file.verify(x.enc); file.verify(y.enc); ack(modern,x); ack(modern,y);
    await modern.none(is('msg',{id:'offline_c'}));
    console.log('OK: exact encrypted 5 MiB roundtrip; two offline files retained; quota, incompatible client and downgrade-safe replay');
    // Offline recipient at the former 300-record ceiling: seed a synthetic
    // backlog directly to avoid testing the unrelated per-IP rate limit.
    const offline = 'backlog_test';
    await close(await client(port, offline));
    const dest = offline + '#' + crypto.createHash('sha256').update('fixture-token-' + offline).digest('hex');
    const { PendingSQLite, readQueueSnapshot } = require('./pending-queue');
    const seed = new PendingSQLite(process.env.PENDING_FILE);
    try {
      for (let i = 0; i < 300; i++) {
        const envelope = {type:'msg', from:'watcher_test', to:offline, id:'seed_' + i, enc:'synthetic'};
        assert.deepEqual(seed.enqueueMany([dest], envelope, 'sender').accepted, [dest]);
      }
    } finally { seed.close(); }
    for (let i = 0; i < 2; i++) {
      a.j({type:'msg', to:offline, id:'after_300', enc:'synthetic'});
      await accepted(a, 'after_300');
    }
    assert.equal(readQueueSnapshot(process.env.PENDING_FILE)[dest].length, 301);
    const peer = await client(port, offline);
    for (let i = 0; i <= 300; i++) {
      const packet = await peer.next(is('msg'));
      assert.equal(packet.id, i < 300 ? 'seed_' + i : 'after_300');
      ack(peer, packet);
    }
    await peer.none(is('msg'));
    console.log('OK: backlog of 300, durable acceptance of 301st, idempotent retry and ordered replay');
    process.exit(0);
  } catch(e) { console.error('FAIL',e);process.exit(1); }
});

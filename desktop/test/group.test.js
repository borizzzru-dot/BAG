import { test } from 'node:test';
import assert from 'node:assert/strict';
import { GroupCall } from '../src/core/group.js';
import { Emitter } from '../src/core/client.js';

class MediaStream { constructor(t = []) { this.t = [...t]; } getTracks() { return [...this.t]; } addTrack(x) { if (!this.t.includes(x)) this.t.push(x); } removeTrack(x) { this.t = this.t.filter((y) => y !== x); } getVideoTracks() { return this.t.filter((x) => x.kind === 'video'); } getAudioTracks() { return this.t.filter((x) => x.kind === 'audio'); } }
globalThis.MediaStream = MediaStream;
const track = (kind) => ({ kind, enabled: true, readyState: 'live', stop() { this.readyState = 'ended'; } });

class FakePC {
  constructor() { this.signalingState = 'stable'; this.connectionState = 'new'; this.tr = []; this.remoteDescription = null; this.localDescription = null; this.closed = false; FakePC.all.push(this); }
  addTransceiver(kind) { const t = { sender: { track: null, async replaceTrack(x) { this.track = x; }, getParameters() { return { encodings: [{}] }; }, async setParameters() {} }, receiver: { track: { kind } }, direction: 'sendrecv' }; this.tr.push(t); queueMicrotask(() => this.signalingState === 'stable' && this.onnegotiationneeded?.()); return t; }
  getTransceivers() { return this.tr; } getSenders() { return this.tr.map((t) => t.sender); }
  async setLocalDescription() {
    if (this.signalingState === 'have-remote-offer') { this.localDescription = { type: 'answer', sdp: this.remoteDescription.sdp }; this.signalingState = 'stable'; this.#up(); }
    else { this.localDescription = { type: 'offer', sdp: this.tr.map((t) => t.receiver.track.kind).join(',') }; this.signalingState = 'have-local-offer'; }
  }
  async setRemoteDescription(d) {
    if (d.type === 'offer') {
      this.signalingState = 'have-remote-offer'; this.remoteDescription = d;
      if (!this.tr.length) for (const k of d.sdp.split(',')) { const t = this.addTransceiver(k); t.direction = 'recvonly'; this.ontrack?.({ track: { kind: k, onended: null }, streams: [] }); }
    } else { this.remoteDescription = d; this.signalingState = 'stable'; this.#up(); }
  }
  #up() { queueMicrotask(() => { this.connectionState = 'connected'; this.onconnectionstatechange?.(); }); }
  async addIceCandidate() {} restartIce() {} close() { this.closed = true; }
}
FakePC.all = [];

function mkNet(ids) {
  const nodes = {};
  for (const me of ids) {
    const client = new Emitter(); client.me = me; client.turn = null; client.state = { contacts: ids.filter((x) => x !== me).map((id) => ({ id, name: id })), settings: {} };
    client.nameOf = (x) => x; client.devices = [me];
    client.sendCall = async (o) => { const { to, ...rest } = o; if (nodes[to]) setTimeout(() => nodes[to].client.emit('call-signal', { ...rest, from: me, to }), 0); return true; };
    const calls = { busy: false, ringOn() { this.rang = true; }, ringOff() { this.rang = false; } };
    const env = { RTCPeerConnection: FakePC, mediaDevices: { getUserMedia: async (c) => new MediaStream([track(c.audio ? 'audio' : 'video')]) }, native: null };
    const g = new GroupCall(client, () => ({ xenc: 'off' }), calls, env);
    nodes[me] = { client, calls, g };
  }
  return nodes;
}
const until = async (f, ms = 2000) => { const t = Date.now(); while (!f()) { if (Date.now() - t > ms) throw new Error('timeout'); await new Promise((r) => setTimeout(r, 5)); } };

test('группа из трёх: приглашение, вход, полная сетка соединений', async () => {
  const n = mkNet(['alice', 'bob', 'carol']);
  await n.alice.g.start(['bob', 'carol'], true);
  await until(() => n.bob.g.g?.phase === 'ringing' && n.carol.g.g?.phase === 'ringing');
  assert.ok(n.bob.calls.rang);
  await n.bob.g.accept(true); await n.carol.g.accept(true);
  await until(() => [n.alice, n.bob, n.carol].every((x) => x.g.snapshot().peers.length === 2 && x.g.snapshot().peers.every((p) => p.state === 'connected')));
  assert.equal(n.bob.calls.rang, false);
  for (const x of [n.alice, n.bob, n.carol]) assert.equal(x.g.legs.size, 2);
  // выход Кэрол: у остальных остаётся по одному участнику
  n.carol.g.leave();
  await until(() => n.alice.g.snapshot().peers.length === 1 && n.bob.g.snapshot().peers.length === 1);
  assert.equal(n.carol.g.active, false);
});

test('отклонение и добавление участника', async () => {
  const n = mkNet(['a1', 'b1', 'c1', 'd1']);
  await n.a1.g.start(['b1', 'c1'], false);
  await until(() => n.b1.g.g && n.c1.g.g);
  n.c1.g.decline();
  await n.b1.g.accept(false);
  await until(() => n.a1.g.snapshot().peers.length === 1 && n.a1.g.snapshot().peers[0].state === 'connected');
  assert.equal(n.a1.g.invite('d1'), true);
  await until(() => n.d1.g.g?.phase === 'ringing');
  await n.d1.g.accept(false);
  await until(() => [n.a1, n.b1, n.d1].every((x) => x.g.snapshot().peers.length === 2));
});

test('занятый абонент отвечает «занят», приглашение не создаёт звонок', async () => {
  const n = mkNet(['p', 'q']);
  n.q.calls.busy = true;
  let notice = ''; n.p.g.on('notice', (t) => { notice = t; });
  await n.p.g.start(['q'], false);
  await until(() => /занят/.test(notice));
  assert.equal(n.q.g.active, false);
});

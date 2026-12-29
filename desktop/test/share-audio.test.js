import { test } from 'node:test';
import assert from 'node:assert/strict';
import { CallManager, defaultMediaPrefs } from '../src/core/call.js';
import { ownAudioExcluded, SHARE_AUDIO_CONSTRAINTS, shareVolume } from '../src/core/shareaudio.js';

// в Node нет MediaStream — конструктору CallManager достаточно пустой заглушки
globalThis.MediaStream ||= class { constructor(t = []) { this.t = [...t]; } getTracks() { return [...this.t]; } getAudioTracks() { return this.t.filter((x) => x.kind === 'audio'); } getVideoTracks() { return this.t.filter((x) => x.kind === 'video'); } addTrack(x) { this.t.push(x); } removeTrack(x) { this.t = this.t.filter((y) => y !== x); } };

const track = (kind, settings = {}) => ({ kind, enabled: true, stopped: false, onended: null, contentHint: '', getSettings: () => settings, stop() { this.stopped = true; } });
const stream = (...tr) => { const list = [...tr]; return { getTracks: () => [...list], getVideoTracks: () => list.filter((t) => t.kind === 'video'), getAudioTracks: () => list.filter((t) => t.kind === 'audio'), removeTrack(t) { const i = list.indexOf(t); if (i >= 0) list.splice(i, 1); } }; };
const sender = (t = null) => ({ track: t, async replaceTrack(x) { this.track = x; }, getParameters: () => ({ encodings: [{}] }), async setParameters() {} });

/** Собирает CallManager с поддельным окружением и «активным» звонком; getDisplayMedia отвечает по очереди из `answers`. */
function setup(answers, grant) {
  const calls = [], notices = [], logs = [], added = [];
  const videoSender = sender({ kind: 'video' }), micSender = sender(track('audio'));
  class AC { state='running'; gain={gain:{value:1},connect(n){return n;}}; out=track('audio'); createMediaStreamDestination(){return {stream:new MediaStream([this.out])};} createGain(){return this.gain;} createMediaStreamSource(){return {connect(n){return n;}};} async resume(){} async close(){this.state='closed';} }
  const pc = {
    getSenders: () => [videoSender, micSender, ...added], getTransceivers: () => [],
    addTrack(t) { const s = sender(t); added.push(s); return s; },
  };
  const env = {
    AudioContext: AC,
    native: { chooseScreen: async () => grant },
    mediaDevices: { async getDisplayMedia(c) { calls.push(c); const a = answers.shift(); if (a instanceof Error) throw a; return a; } },
  };
  const client = { on() {}, sendCall: async () => {} };
  const cm = new CallManager(client, () => defaultMediaPrefs(), env);
  cm.s = { phase: 'active', peer: 'p', sharing: false, incoming: false }; cm.pc = pc; cm.mic = micSender.track;
  cm.on('notice', (t) => notices.push(t)); cm.on('log', (t) => logs.push(t));
  return { cm, calls, notices, logs, added, videoSender, micSender };
}

test('звук компьютера передаётся, когда захват исключает звук самого звонка', async () => {
  const sys = track('audio', { restrictOwnAudio: true });
  const { cm, calls, added, notices } = setup([stream(track('video'), sys)]);
  assert.equal(await cm.startShare({ id: 'screen:0', audio: true }), true);
  assert.equal(calls.length, 1);
  assert.equal(calls[0].audio.restrictOwnAudio, true);
  assert.equal(added.length, 1); assert.equal(added[0].track, cm.sysAudio.out);
  assert.equal(cm.s.shareAudio, true); assert.equal(notices.length, 0); assert.equal(sys.stopped, false);
  const processor = cm.sysAudio; cm.setShareAudioVolume(0); assert.equal(processor.gain.gain.value, 0); assert.equal(cm.mic.enabled, true);
  cm.setShareAudioVolume(67); assert.equal(processor.gain.gain.value, .67); assert.equal(calls.length, 1); assert.equal(added.length, 1);
  await cm.stopShare(); assert.equal(sys.stopped, true); assert.equal(processor.out.stopped, true); assert.equal(processor.ctx.state, 'closed'); assert.equal(cm.mic.stopped, false); assert.equal(added[0].track, null);
});

test('если ОС не смогла исключить звук звонка, системный звук НЕ отправляется (иначе собеседник слышит себя)', async () => {
  for (const settings of [{ restrictOwnAudio: false }, {}, { echoCancellation: false }]) {
    const sys = track('audio', settings), vid = track('video');
    const { cm, added, notices, videoSender } = setup([stream(vid, sys)]);
    assert.equal(await cm.startShare({ id: 'screen:0', audio: true }), true, 'показ экрана всё равно начинается');
    assert.equal(added.length, 0, 'дорожка звука не добавлена: ' + JSON.stringify(settings));
    assert.equal(sys.stopped, true, 'захват звука остановлен');
    assert.equal(videoSender.track, vid, 'видео идёт');
    assert.equal(cm.s.shareAudio, false);
    assert.equal(notices.length, 1); assert.match(notices[0], /Windows/);
  }
});

test('показ экрана никогда не запрашивает системный звук без исключения звука приложения', async () => {
  const { cm, calls, added } = setup([new Error('no audio loopback'), stream(track('video'))]);
  assert.equal(await cm.startShare({ id: 'screen:0', audio: true }), true);
  assert.equal(calls.length, 2);
  for (const c of calls) assert.ok(c.audio === false || c.audio.restrictOwnAudio === true, 'запрос звука без restrictOwnAudio: ' + JSON.stringify(c.audio));
  assert.equal(added.length, 0);
  const none = setup([stream(track('video'))]);
  assert.equal(await none.cm.startShare({ id: 'screen:0', audio: false }), true);
  assert.equal(none.calls[0].audio, false);
});

test('ownAudioExcluded: только явное true считается подтверждением', () => {
  assert.equal(ownAudioExcluded(track('audio', { restrictOwnAudio: true })), true);
  for (const s of [{ restrictOwnAudio: false }, {}, { restrictOwnAudio: 'true' }]) assert.equal(ownAudioExcluded(track('audio', s)), false);
  assert.equal(ownAudioExcluded(null), false);
  assert.equal(ownAudioExcluded({ getSettings() { throw new Error('x'); } }), false);
  assert.equal(SHARE_AUDIO_CONSTRAINTS.restrictOwnAudio, true);
});

test('подтверждённый нативный идентификатор исключения, без небезопасной петли', async () => {
  assert.equal(ownAudioExcluded(track('audio',{deviceId:'loopbackWithoutChrome'}),true),true);
  assert.equal(ownAudioExcluded(track('audio',{deviceId:'loopbackWithoutChrome'})),false);
  assert.equal(ownAudioExcluded(track('audio',{deviceId:'loopback',restrictOwnAudio:false}),true),false);
  const {cm, calls, added}=setup([stream(track('video'))],{audioAllowed:false,excluded:false});
  await cm.startShare({id:'screen:0',audio:true}); assert.equal(calls[0].audio,false); assert.equal(added.length,0);
  assert.equal(shareVolume(-1),0); assert.equal(shareVolume(999),100); assert.equal(shareVolume(NaN),100);
});

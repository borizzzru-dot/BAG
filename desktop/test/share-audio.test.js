import { test } from 'node:test';
import assert from 'node:assert/strict';
import { CallManager, defaultMediaPrefs } from '../src/core/call.js';
import { ownAudioExcluded, SHARE_AUDIO_CONSTRAINTS } from '../src/core/shareaudio.js';

// в Node нет MediaStream — конструктору CallManager достаточно пустой заглушки
globalThis.MediaStream ||= class { constructor(t = []) { this.t = [...t]; } getTracks() { return [...this.t]; } getAudioTracks() { return this.t.filter((x) => x.kind === 'audio'); } getVideoTracks() { return this.t.filter((x) => x.kind === 'video'); } addTrack(x) { this.t.push(x); } removeTrack(x) { this.t = this.t.filter((y) => y !== x); } };

const track = (kind, settings = {}) => ({ kind, enabled: true, stopped: false, onended: null, contentHint: '', getSettings: () => settings, stop() { this.stopped = true; } });
const stream = (...tr) => { const list = [...tr]; return { getTracks: () => [...list], getVideoTracks: () => list.filter((t) => t.kind === 'video'), getAudioTracks: () => list.filter((t) => t.kind === 'audio'), removeTrack(t) { const i = list.indexOf(t); if (i >= 0) list.splice(i, 1); } }; };
const sender = (t = null) => ({ track: t, async replaceTrack(x) { this.track = x; }, getParameters: () => ({ encodings: [{}] }), async setParameters() {} });

/** Собирает CallManager с поддельным окружением и «активным» звонком; getDisplayMedia отвечает по очереди из `answers`. */
function setup(answers) {
  const calls = [], notices = [], logs = [], added = [];
  const videoSender = sender({ kind: 'video' });
  const pc = {
    getSenders: () => [videoSender, ...added], getTransceivers: () => [],
    addTrack(t) { const s = sender(t); added.push(s); return s; },
  };
  const env = {
    native: { chooseScreen: async () => {} },
    mediaDevices: { async getDisplayMedia(c) { calls.push(c); const a = answers.shift(); if (a instanceof Error) throw a; return a; } },
  };
  const client = { on() {}, sendCall: async () => {} };
  const cm = new CallManager(client, () => defaultMediaPrefs(), env);
  cm.s = { phase: 'active', peer: 'p', sharing: false, incoming: false }; cm.pc = pc;
  cm.on('notice', (t) => notices.push(t)); cm.on('log', (t) => logs.push(t));
  return { cm, calls, notices, logs, added, videoSender };
}

test('звук компьютера передаётся, когда захват исключает звук самого звонка', async () => {
  const sys = track('audio', { restrictOwnAudio: true });
  const { cm, calls, added, notices } = setup([stream(track('video'), sys)]);
  assert.equal(await cm.startShare({ id: 'screen:0', audio: true }), true);
  assert.equal(calls.length, 1);
  assert.equal(calls[0].audio.restrictOwnAudio, true);
  assert.equal(added.length, 1); assert.equal(added[0].track, sys);
  assert.equal(cm.s.shareAudio, true); assert.equal(notices.length, 0); assert.equal(sys.stopped, false);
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

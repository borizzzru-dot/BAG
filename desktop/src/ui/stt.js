// Расшифровка голосовых на этом компьютере: движок Vosk (WebAssembly) + русская модель.
// Звук никуда не отправляется. Из интернета один раз скачивается только модель (делает основной процесс).
import { ctx } from './ctx.js';

const RATE = 16000;
let frame = null, ready = null, modelSent = false, idleT = null, seq = 0;
const waiting = new Map();

// Движок живёт в отдельной изолированной странице (см. stt-frame.html)
function getFrame() {
  clearTimeout(idleT);
  if (frame) return ready;
  frame = document.createElement('iframe');
  frame.style.display = 'none';
  frame.src = './stt-frame.html';
  ready = new Promise((res, rej) => {
    const t = setTimeout(() => { release(); rej(new Error('движок не запустился')); }, 20000);
    waiting.set('ready', () => { clearTimeout(t); res(frame); });
  });
  document.body.append(frame);
  return ready;
}
function release() { clearTimeout(idleT); frame?.remove(); frame = null; ready = null; modelSent = false; waiting.delete('ready'); }
// модель занимает несколько сотен мегабайт памяти — через пару минут простоя выгружаем страницу вместе с ней
function scheduleRelease() { clearTimeout(idleT); idleT = setTimeout(release, 120000); }
window.addEventListener('message', (e) => {
  if (!frame || e.source !== frame.contentWindow) return;
  const d = e.data || {};
  if (d.ready) return waiting.get('ready')?.();
  if (d.log) { (ctx.stt.logs ||= []).push(d.log); if (ctx.stt.logs.length > 30) ctx.stt.logs.shift(); return; }
  const w = waiting.get(d.id); if (w) { waiting.delete(d.id); w(d); }
});
function call(msg, transfer) {
  return new Promise((resolve) => { const id = ++seq; waiting.set(id, resolve); frame.contentWindow.postMessage({ ...msg, id }, '*', transfer || []); });
}

/** Любой звуковой blob (m4a/webm/ogg) → моно 16 кГц. */
export async function toPcm16k(blob) {
  const ac = new (window.AudioContext || window.webkitAudioContext)();
  let buf;
  try { buf = await ac.decodeAudioData(await blob.arrayBuffer()); } finally { ac.close().catch(() => {}); }
  const off = new OfflineAudioContext(1, Math.max(1, Math.ceil(buf.duration * RATE)), RATE);
  const src = off.createBufferSource(); src.buffer = buf; src.connect(off.destination); src.start();
  return (await off.startRendering()).getChannelData(0);
}

/** Возвращает текст голосового сообщения. */
export async function transcribe(blob) {
  const pcm = await toPcm16k(blob);
  if (!pcm.length) throw new Error('в записи нет звука');
  await getFrame();
  try {
    if (!modelSent) await window.native.sttModel(); // скачает и соберёт модель, если её ещё нет на компьютере
    const r = await call({ cmd: 'transcribe', pcm });
    if (r.error) throw new Error(r.error);
    modelSent = true;
    const t = String(r.text || '').replace(/\s+/g, ' ').trim();
    return t ? t[0].toUpperCase() + t.slice(1) : '(речь не распознана)';
  } catch (e) { release(); if (/модел/.test(String(e.message))) window.native.sttReset().catch(() => {}); throw e; } // после ошибки начинаем с чистого движка
  finally { if (frame) scheduleRelease(); }
}

ctx.stt = { transcribe, has: () => window.native.sttHas(), _probe: async (msg) => { await getFrame(); return call(msg); }, _release: release };

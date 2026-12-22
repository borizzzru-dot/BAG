import { h, clear, avatar, fmtDur } from './util.js';
import { ico } from './icons.js';
import { ctx, toast, savePrefs } from './ctx.js';
import { pickScreen } from './dialogs.js';
import { dlog } from './diag.js';

let overlay = null, incoming = null, timer = null, popEl = null;
const els = {};

export function initCallUI() {
  const calls = ctx.calls, c = ctx.client;
  // каждая входящая звуковая дорожка (голос, звук компьютера собеседника) играет в своём элементе — Chromium иначе воспроизводит только первую
  const auds = new Map();
  els.setVolume = () => auds.forEach((a) => { a.volume = (ctx.prefs.vol ?? 100) / 100; });
  const applySink = () => { const id = ctx.prefs.spk; auds.forEach((a) => a.setSinkId && a.setSinkId(id || '').catch(() => {})); };
  window.addEventListener('bag-sink', applySink);
  const syncAudio = (st) => {
    const live = st.getAudioTracks();
    for (const t of live) if (!auds.has(t.id)) {
      const a = h('audio', { autoplay: true }); a.srcObject = new MediaStream([t]); document.body.append(a); auds.set(t.id, a);
      a.volume = (ctx.prefs.vol ?? 100) / 100; if (ctx.prefs.spk && a.setSinkId) a.setSinkId(ctx.prefs.spk).catch(() => {});
      a.play().catch(() => {}); dlog('звонок', 'входящая звуковая дорожка ' + (auds.size));
    }
    for (const [id, a] of auds) if (!live.some((t) => t.id === id)) { a.remove(); auds.delete(id); }
  };
  els.audio = { get volume() { return 1; }, set volume(v) { auds.forEach((a) => { a.volume = v; }); } };

  calls.on('log', (t) => dlog('звонок', t));
  calls.on('remote', (st) => { syncAudio(st); refreshVideos(); });
  calls.on('local', () => refreshVideos());
  calls.on('screen', () => refreshVideos());
  calls.on('notice', (t) => { dlog('уведомление', t); toast(t, 4500); });
  calls.on('taken', () => toast('Звонок принят на другом устройстве'));
  calls.on('incoming', (from, video) => {
    const name = c.nameOf(from);
    if (c.state.settings.notify) ctx.native.notify({ title: name, body: video ? 'Входящий видеозвонок' : 'Входящий звонок', call: true, silent: true });
    ctx.native.show(); ctx.native.attention(true);
  });
  calls.on('ended', (note, result, s, dur) => {
    if (note) toast(note, 4000);
    if (s && result === 'missed' && s.incoming) { c.state.chats[s.peer] ||= { unread: 0, lastTime: 0 }; toast('Пропущенный звонок: ' + c.nameOf(s.peer), 5000); if (c.state.settings.notify) ctx.native.notify({ title: c.nameOf(s.peer), body: 'Пропущенный звонок', chat: s.peer }); }
    ctx.native.attention(false);
  });
  calls.on('session', render);
  window.addEventListener('keydown', (e) => { if (e.key === 'Escape' && overlay && !popEl && !document.fullscreenElement) minimize(true); });
  // «нажми и говори»: пока удерживается пробел (вне полей ввода)
  const typing = (e) => e.target?.matches?.('input, textarea, select') || document.querySelector('.dlg');
  window.addEventListener('keydown', (e) => { if (e.code === 'Space' && !e.repeat && overlay && ctx.prefs.ptt && !typing(e)) { e.preventDefault(); calls.setTalking(true); els.ptt?.classList.add('talk'); } });
  window.addEventListener('keyup', (e) => { if (e.code === 'Space' && overlay && ctx.prefs.ptt) { calls.setTalking(false); els.ptt?.classList.remove('talk'); } });
}

function refreshVideos() {
  const calls = ctx.calls; if (!overlay) return;
  const st = calls.remote, hasV = st.getVideoTracks().some((t) => t.readyState === 'live');
  const s = calls.s; if (!s) return;
  const swapped = overlay.classList.contains('swapped');
  const big = els.remote, small = els.local;
  const remoteSrc = hasV ? st : null;
  const ls = calls.localStream(); const hasLocal = !s.sharing && ls.getVideoTracks().some((t) => t.readyState === 'live') && s.camOn;
  const localSrc = hasLocal ? ls : null;
  const bigSrc = swapped ? localSrc : remoteSrc, smallSrc = swapped ? remoteSrc : localSrc;
  if (big.srcObject !== bigSrc) big.srcObject = bigSrc; if (small.srcObject !== smallSrc) small.srcObject = smallSrc;
  const mir = ctx.prefs.mirror !== false;
  big.classList.toggle('noflip', !swapped); big.style.transform = swapped && mir ? 'scaleX(-1)' : '';
  small.classList.toggle('noflip', swapped || !mir);
  els.who.style.display = bigSrc ? 'none' : 'grid';
  els.pip.style.display = (smallSrc || s.sharing) ? 'block' : 'none';
  els.pipLbl.style.display = !smallSrc && s.sharing ? 'grid' : 'none';
  [big, small].forEach((v) => v.srcObject && v.play().catch(() => {}));
  overlay.classList.toggle('sharing-view', !!s.peerSharing && !swapped);
}

function ctlBtn(name, title, onclick, cls = '') { const b = h('button', { class: 'cbtn ' + cls, title, onclick }, ico(name)); return b; }

function render(s) {
  clearInterval(timer);
  if (!s) { cleanupExtras(); overlay?.remove(); overlay = null; incoming?.remove(); incoming = null; popEl = null; document.querySelector('.callbar')?.remove(); return; }
  const c = ctx.client;
  if (s.incoming && s.phase === 'ringing') {
    overlay?.remove(); overlay = null; incoming?.remove();
    incoming = h('div', { class: 'incoming' }, h('div', { class: 'row' }, avatar(s.peer, c.nameOf(s.peer), 48), h('div', null, h('b', null, c.nameOf(s.peer)), h('div', { class: 'hint' }, s.video ? 'Входящий видеозвонок…' : 'Входящий звонок…'))),
      h('div', { class: 'row' }, h('button', { class: 'btn danger', onclick: () => ctx.calls.decline() }, 'Отклонить'), h('button', { class: 'btn primary', onclick: () => { ctx.calls.accept(); ctx.native.show(); } }, s.video ? 'Ответить (видео)' : 'Ответить')));
    document.body.append(incoming); return;
  }
  incoming?.remove(); incoming = null;
  if (!overlay) build(s);
  update(s);
  timer = setInterval(() => update(ctx.calls.s), 1000);
}

function build(s) {
  const c = ctx.client, calls = ctx.calls;
  const remote = h('video', { class: 'remote', autoplay: true, playsInline: true, muted: true });
  const local = h('video', { autoplay: true, playsInline: true, muted: true });
  els.remote = remote; els.local = local;
  els.title = h('b'); els.sub = h('span', { style: { opacity: '.8', marginLeft: '10px' } });
  els.who = h('div', { class: 'who' }, h('div', null, avatar(s.peer, c.nameOf(s.peer), 120), h('h2', null, c.nameOf(s.peer)), els.status = h('p')));
  els.pipLbl = h('div', { class: 'lbl' }, 'Вы показываете экран');
  els.pip = h('div', { class: 'pip', title: 'Нажмите, чтобы поменять местами', onclick: () => { overlay.classList.toggle('swapped'); refreshVideos(); } }, local, els.pipLbl);
  els.shareBadge = h('div', { class: 'share-badge' }, '● Вы показываете экран');
  els.mic = ctlBtn('mic', 'Микрофон', () => calls.toggleMic());
  els.cam = ctlBtn('video', 'Камера', () => calls.toggleCam().catch(() => toast('Камера недоступна')));
  els.share = ctlBtn('screen', 'Показать экран', onShare);
  els.settings = ctlBtn('gear', 'Устройства', togglePop);
  els.vol = h('button', { class: 'cbtn', title: 'Громкость', onclick: toggleVol }, '🔊');
  els.rec = h('button', { class: 'cbtn', title: 'Записать звонок', onclick: toggleRec }, '⏺');
  els.snap = h('button', { class: 'cbtn', title: 'Снимок экрана звонка', onclick: snapshot }, '📷');
  els.stat = h('button', { class: 'cbtn', title: 'Качество связи', onclick: toggleStats }, '📶');
  els.full = h('button', { class: 'cbtn', title: 'Во весь экран', onclick: () => { if (document.fullscreenElement) document.exitFullscreen(); else overlay.requestFullscreen().catch(() => {}); } }, '⛶');
  els.ptt = h('div', { class: 'pttbadge', style: { display: 'none' } }, 'Удерживайте пробел, чтобы говорить');
  const hang = ctlBtn('hang', 'Завершить', () => calls.hangUp(), 'hang');
  const minb = h('button', { class: 'ibtn', style: { color: '#fff' }, title: 'Свернуть (Esc)', onclick: () => minimize(true) }, ico('min'));
  overlay = h('div', { class: 'call' },
    h('div', { class: 'top' }, h('div', null, els.title, els.sub), minb),
    h('div', { class: 'stage' }, remote, els.who, els.pip, els.shareBadge, els.ptt),
    h('div', { class: 'ctl' }, els.mic, els.cam, els.share, els.vol, els.rec, els.snap, els.stat, els.full, els.settings, hang));
  // приближение чужого экрана колесом, перемещение — перетаскиванием, сброс — двойным щелчком
  let z = 1, ox = 0, oy = 0, drag = null;
  const tf = () => { remote.style.transform = overlay.classList.contains('swapped') ? 'scaleX(-1)' : `translate(${ox}px,${oy}px) scale(${z})`; };
  remote.addEventListener('wheel', (e) => { if (!overlay.classList.contains('sharing-view')) return; e.preventDefault(); z = Math.min(6, Math.max(1, z * (e.deltaY < 0 ? 1.15 : 1 / 1.15))); if (z === 1) ox = oy = 0; tf(); }, { passive: false });
  remote.addEventListener('dblclick', () => { z = 1; ox = oy = 0; tf(); });
  remote.addEventListener('mousedown', (e) => { if (z > 1) drag = [e.clientX - ox, e.clientY - oy]; });
  window.addEventListener('mousemove', (e) => { if (drag) { ox = e.clientX - drag[0]; oy = e.clientY - drag[1]; tf(); } });
  window.addEventListener('mouseup', () => { drag = null; });
  document.body.append(overlay);
  refreshVideos();
}

// ---------- громкость, запись, снимок, качество ----------
let rec = null, statBox = null, statT = null, volBox = null;
function toggleVol() {
  if (volBox) { volBox.remove(); volBox = null; return; }
  const inp = h('input', { type: 'range', min: 0, max: 100, value: ctx.prefs.vol ?? 100, oninput: (e) => { ctx.prefs.vol = Number(e.target.value); savePrefs(); els.audio.volume = ctx.prefs.vol / 100; } });
  volBox = h('div', { class: 'pop volpop' }, h('b', null, 'Громкость собеседника'), inp);
  overlay.querySelector('.stage').append(volBox);
}
const stamp = () => new Date().toLocaleString('sv').replace(/[: ]/g, '-');
function toggleRec() {
  const calls = ctx.calls;
  if (rec) { try { rec.mr.stop(); } catch {} return; }
  try {
    const ac = new AudioContext(), dest = ac.createMediaStreamDestination();
    const remoteA = calls.remote.getAudioTracks()[0];
    if (remoteA) ac.createMediaStreamSource(new MediaStream([remoteA])).connect(dest);
    if (calls.mic) ac.createMediaStreamSource(new MediaStream([calls.mic])).connect(dest);
    const vt = calls.remote.getVideoTracks().find((t) => t.readyState === 'live');
    const stream = new MediaStream([...dest.stream.getAudioTracks(), ...(vt ? [vt] : [])]);
    const mime = ['video/webm;codecs=vp8,opus', 'video/webm'].find((m) => MediaRecorder.isTypeSupported(m));
    const mr = new MediaRecorder(vt ? stream : new MediaStream(dest.stream.getAudioTracks()), vt && mime ? { mimeType: mime } : undefined), chunks = [];
    mr.ondataavailable = (e) => e.data.size && chunks.push(e.data);
    mr.onstop = async () => {
      rec = null; ac.close().catch(() => {}); els.rec?.classList.remove('share-on');
      const blob = new Blob(chunks, { type: vt ? 'video/webm' : 'audio/webm' });
      if (blob.size && await ctx.native.saveFile('BAG-звонок-' + stamp() + (vt ? '.webm' : '.weba'), await blob.arrayBuffer())) toast('Запись сохранена');
    };
    mr.start(1000); rec = { mr }; els.rec.classList.add('share-on'); toast('Запись звонка началась. Нажмите ещё раз, чтобы остановить и сохранить');
  } catch (e) { console.error(e); toast('Не удалось начать запись'); }
}
async function snapshot() {
  const v = [els.remote, els.local].find((x) => x?.srcObject && x.videoWidth);
  if (!v) return toast('Нет видео для снимка');
  const cv = document.createElement('canvas'); cv.width = v.videoWidth; cv.height = v.videoHeight;
  cv.getContext('2d').drawImage(v, 0, 0);
  const blob = await new Promise((r) => cv.toBlob(r, 'image/png'));
  if (blob && await ctx.native.saveFile('BAG-снимок-' + stamp() + '.png', await blob.arrayBuffer())) toast('Снимок сохранён');
}
function toggleStats() {
  if (statBox) { clearInterval(statT); statBox.remove(); statBox = null; return; }
  statBox = h('div', { class: 'pop statpop' }, 'Измеряю…');
  overlay.querySelector('.stage').append(statBox);
  const tick = async () => {
    const st = await ctx.calls.stats().catch(() => null); if (!statBox) return;
    if (!st) { statBox.textContent = 'Соединение не установлено'; return; }
    const q = st.rtt == null ? '' : st.rtt < 80 ? '🟢' : st.rtt < 200 ? '🟡' : '🔴';
    statBox.textContent = `${q} Задержка: ${st.rtt ?? '—'} мс\nПолучаю: ${st.inKbps} кбит/с · Отправляю: ${st.outKbps} кбит/с\nПотери: ${st.loss}%${st.jitter != null ? ' · джиттер ' + st.jitter + ' мс' : ''}${st.res ? '\nВидео: ' + st.res + ' · ' + st.fps + ' к/с' : ''}`;
  };
  tick(); statT = setInterval(tick, 1000);
}
function cleanupExtras() { if (rec) { try { rec.mr.stop(); } catch {} } clearInterval(statT); statBox = null; volBox = null; els.safe = null; }

function minimize(on) {
  overlay?.classList.toggle('min', on);
  document.querySelector('.callbar')?.remove();
  if (on && ctx.calls.s) { const b = h('div', { class: 'callbar', onclick: () => minimize(false) }, h('span', null, 'Идёт звонок — нажмите, чтобы вернуться'), h('span', null, '')); document.body.append(b); b.dataset.t = '1'; }
}

function update(s) {
  if (!s || !overlay) return;
  const c = ctx.client;
  els.title.textContent = c.nameOf(s.peer);
  const dur = s.startedAt ? fmtDur(Date.now() - s.startedAt) : '';
  const route = s.route === 'relay' ? ' · через сервер' : s.route === 'direct' ? ' · напрямую' : '';
  els.sub.textContent = (s.phase === 'ringing' ? 'вызов…' : s.phase === 'connecting' ? 'соединение…' : dur + route) + (els.safe ? ' · 🔒 ' + els.safe : '');
  if (s.phase === 'active' && els.safe == null) { els.safe = ''; ctx.calls.safetyCode().then((c) => { els.safe = c || null; }).catch(() => { els.safe = null; }); }
  if (els.ptt) els.ptt.style.display = ctx.prefs.ptt && s.phase === 'active' ? 'block' : 'none';
  els.status.textContent = s.phase === 'ringing' ? 'Вызываем…' : s.phase === 'connecting' ? 'Соединяем…' : s.peerSharing ? '' : 'Нет видео';
  els.mic.className = 'cbtn ' + (s.micOn ? 'on' : 'off'); els.mic.replaceChildren(ico(s.micOn ? 'mic' : 'micOff'));
  els.cam.className = 'cbtn ' + (s.camOn ? 'on' : 'off'); els.cam.replaceChildren(ico(s.camOn ? 'video' : 'videoOff'));
  els.share.className = 'cbtn ' + (s.sharing ? 'share-on' : ''); els.share.title = s.sharing ? 'Остановить показ экрана' : 'Показать экран';
  els.share.style.display = s.phase === 'active' ? '' : 'none';
  els.shareBadge.style.display = s.sharing ? 'block' : 'none';
  els.shareBadge.textContent = '● Вы показываете экран' + (s.shareAudio ? ' со звуком' : '');
  const bar = document.querySelector('.callbar span:last-child'); if (bar) bar.textContent = dur;
  refreshVideos();
}

async function onShare() {
  const calls = ctx.calls;
  if (calls.s?.sharing) { await calls.stopShare(); return; }
  try {
    const pick = await pickScreen(); if (!pick) return;
    const ok = await calls.startShare(pick); if (!ok) toast('Не удалось начать показ экрана');
  } catch (e) { console.error(e); toast('Не удалось начать показ экрана'); }
}

async function togglePop() {
  if (popEl) { popEl.remove(); popEl = null; return; }
  const list = await navigator.mediaDevices.enumerateDevices();
  const sel = (label, kind, key, fn) => h('label', { class: 'field' }, h('span', null, label), h('select', { class: 'inp', onchange: (e) => { ctx.prefs[key] = e.target.value; savePrefs(); fn?.(e.target.value); } },
    h('option', { value: '' }, 'По умолчанию'), list.filter((d) => d.kind === kind && d.deviceId && d.deviceId !== 'default' && d.deviceId !== 'communications').map((d, i) => h('option', { value: d.deviceId, selected: ctx.prefs[key] === d.deviceId }, d.label || label + ' ' + (i + 1)))));
  popEl = h('div', { class: 'pop' }, sel('Микрофон', 'audioinput', 'mic', (v) => ctx.calls.switchMic(v).catch(() => toast('Не удалось переключить'))), sel('Динамики', 'audiooutput', 'spk', () => window.dispatchEvent(new Event('bag-sink'))), sel('Камера', 'videoinput', 'cam', (v) => ctx.calls.switchCam(v)));
  overlay.querySelector('.stage').append(popEl);
}

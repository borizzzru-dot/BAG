import { h, clear, avatar, fmtDur } from './util.js';
import { ico } from './icons.js';
import { ctx, toast, savePrefs } from './ctx.js';
import { pickScreen } from './dialogs.js';

let overlay = null, incoming = null, timer = null, popEl = null;
const els = {};

export function initCallUI() {
  const calls = ctx.calls, c = ctx.client;
  const audio = h('audio', { autoplay: true }); document.body.append(audio); els.audio = audio;
  const applySink = () => { const id = ctx.prefs.spk; if (audio.setSinkId) audio.setSinkId(id || '').catch(() => {}); };
  window.addEventListener('bag-sink', applySink); applySink();

  calls.on('remote', (st) => { audio.srcObject = st; audio.play().catch(() => {}); refreshVideos(); });
  calls.on('local', () => refreshVideos());
  calls.on('screen', () => refreshVideos());
  calls.on('notice', (t) => toast(t, 4500));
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
  window.addEventListener('keydown', (e) => { if (e.key === 'Escape' && overlay && !popEl) minimize(true); });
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
  big.classList.toggle('noflip', !swapped); big.style.transform = swapped ? 'scaleX(-1)' : '';
  small.classList.toggle('noflip', swapped);
  els.who.style.display = bigSrc ? 'none' : 'grid';
  els.pip.style.display = (smallSrc || s.sharing) ? 'block' : 'none';
  els.pipLbl.style.display = !smallSrc && s.sharing ? 'grid' : 'none';
  [big, small].forEach((v) => v.srcObject && v.play().catch(() => {}));
  overlay.classList.toggle('sharing-view', !!s.peerSharing && !swapped);
}

function ctlBtn(name, title, onclick, cls = '') { const b = h('button', { class: 'cbtn ' + cls, title, onclick }, ico(name)); return b; }

function render(s) {
  clearInterval(timer);
  if (!s) { overlay?.remove(); overlay = null; incoming?.remove(); incoming = null; popEl = null; document.querySelector('.callbar')?.remove(); return; }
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
  const hang = ctlBtn('hang', 'Завершить', () => calls.hangUp(), 'hang');
  const minb = h('button', { class: 'ibtn', style: { color: '#fff' }, title: 'Свернуть (Esc)', onclick: () => minimize(true) }, ico('min'));
  overlay = h('div', { class: 'call' },
    h('div', { class: 'top' }, h('div', null, els.title, els.sub), minb),
    h('div', { class: 'stage' }, remote, els.who, els.pip, els.shareBadge),
    h('div', { class: 'ctl' }, els.mic, els.cam, els.share, els.settings, hang));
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
  els.sub.textContent = s.phase === 'ringing' ? 'вызов…' : s.phase === 'connecting' ? 'соединение…' : dur + route;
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

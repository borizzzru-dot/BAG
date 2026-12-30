// Интерфейс групповых звонков: выбор участников, входящее приглашение, окно с плитками.
import { h, clear, avatar } from './util.js';
import { ico } from './icons.js';
import { ctx, toast } from './ctx.js';
import { modal, pickScreen } from './dialogs.js';
import { GROUP_MAX } from '../core/group.js';
import {playOnSink} from '../core/audio-route.js';
import { dlog } from './diag.js';
import { participantPicker } from './participant-picker.js';

let groupInputAbort=null;
let ov = null, tiles = new Map(), timerT = null, grid = null, head = null, btn = {}, focusedTile=null;

export function openGroupPicker(pre = []) {
  const c = ctx.client, g = ctx.group;
  if (g.active || ctx.calls.busy) { toast('Сначала завершите текущий звонок'); return; }
  const list = c.state.contacts.filter((x) => x.id !== c.me);
  if (list.length < 2) { toast('Для группового звонка нужно минимум два контакта'); return; }
  const picker=participantPicker(list,{existing:1,limit:GROUP_MAX,initial:pre}); let video=true;
  const body=h('div',null,h('p',{class:'hint'},'Групповой звонок работает между приложениями BAG для Windows. Видео и голос шифруются; каждый участник соединяется с каждым напрямую.'),
    picker.el,h('label',{class:'setrow'},h('div',null,'С видео'),h('label',{class:'sw'},h('input',{type:'checkbox',checked:true,onchange:e=>{video=e.target.checked;}}),h('i'))));
  modal('Групповой звонок', body, { cls: 'sm', buttons: [{ label: 'Отмена' }, { label: 'Позвонить', cls: 'primary', onclick: async () => {
    if (picker.ids.length < 1) { toast('Выберите хотя бы одного участника'); return false; }
    try { await g.start(picker.ids, video); } catch (e) { toast(e.message || 'Не удалось начать звонок'); return false; }
  } }] });
}

export function initGroupUI() {
  const g = ctx.group, c = ctx.client;
  g.on('audio-route',()=>tiles.forEach((t,id)=>{if(id!==c.me)void playOnSink(t.v,g.audioSink);}));
  groupInputAbort?.abort();groupInputAbort=new AbortController();const signal=groupInputAbort.signal;
  window.addEventListener('bag-sink',()=>{if(ctx.group===g)void g.refreshAudioRoute();},{signal});
  window.addEventListener('bag-prefs',()=>{if(ctx.group===g)tiles.forEach((t,id)=>{if(id!==c.me)t.v.volume=groupVolume();});},{signal});
  g.on('log', (t) => dlog('группа', t));
  g.on('notice', (t) => { dlog('группа', t); toast(t, 4500); });
  g.on('taken', () => toast('Звонок принят на другом устройстве'));
  g.on('ended', (note) => { closeOverlay(); if (note) toast(note, 4000); });
  g.on('incoming', (i) => {
    const names = i.members.map((x) => c.nameOf(x)).join(', ');
    if (c.state.settings.notify) ctx.native.notify({ title: 'Групповой звонок', body: c.nameOf(i.from) + ' зовёт вас (' + names + ')', call: true, silent: true });
    if (ctx.prefs.front !== false) ctx.native.show();
    ctx.native.attention(true);
    showIncoming(i, names);
  });
  g.on('state', (s) => { if (!s) { closeOverlay(); return; } if (s.phase === 'active') render(s); });
}

let incoming = null;
function showIncoming(i, names) {
  incoming?.remove();
  const done = () => { incoming?.remove(); incoming = null; ctx.native.attention(false); };
  incoming = h('div', { class: 'ov gin' }, h('div', { class: 'dlg sm' }, h('div', { class: 'dlg-b', style: { textAlign: 'center' } },
    avatar(i.from, ctx.client.nameOf(i.from), 72), h('h2', null, 'Групповой ' + (i.video ? 'видеозвонок' : 'звонок')),
    h('p', null, ctx.client.nameOf(i.from) + ' приглашает вас'), h('p', { class: 'hint' }, 'Участники: ' + names),
    h('div', { class: 'row', style: { justifyContent: 'center', gap: '10px', flexWrap: 'wrap' } },
      h('button', { class: 'btn danger', onclick: () => { done(); ctx.group.decline(); } }, 'Отклонить'),
      i.video && h('button', { class: 'btn', onclick: () => { done(); ctx.group.accept(false); } }, 'Без камеры'),
      h('button', { class: 'btn primary', onclick: () => { done(); ctx.group.accept(true); } }, 'Принять')))));
  document.body.append(incoming);
  const off = () => { if (!ctx.group.active || ctx.group.g?.phase !== 'ringing') { done(); ctx.group.off?.('state', off); } };
  ctx.group.on('state', off);
}

function closeOverlay() { focusedTile=null;clearInterval(timerT); ov?.remove(); ov = null; tiles.forEach((t) => t.el.remove()); tiles.clear(); incoming?.remove(); incoming = null; ctx.native.attention(false); }

function ensureOverlay() {
  if (ov) return;
  const g = ctx.group;
  head = h('div', { class: 'gc-head' });
  const focusToggle=h('button',{class:'ibtn gc-layout-toggle',type:'button',title:'Галерея участников','aria-label':'Галерея участников',onclick:()=>{focusedTile=null;applyGroupLayout();}},ico('layout'));
  const top=h('div',{class:'gc-top'},head,focusToggle);
  grid = h('div', { class: 'gc-grid' });
  const mk=(k,title,fn,txt,icon)=>(btn[k]=h('button',{class:'cbtn',title,'aria-label':title,onclick:fn},h('span',{class:'gc-classic-icon'},txt),h('span',{class:'gc-workspace-icon'},ico(icon))));
  const bar = h('div', { class: 'ctl' },
    mk('mic', 'Микрофон', () => g.setMic(!g.snapshot().micOn), '🎤','mic'),
    mk('cam', 'Камера', () => g.setCam(!g.snapshot().camOn), '📷','video'),
    mk('share', 'Показ экрана', async () => { if (g.snapshot().sharing) { g.stopShare(); return; } const p = await pickScreen(); if (p) g.startShare(p); }, '🖥','screen'),
    mk('add', 'Добавить участника', addMenu, '➕','users'),
    h('button', { class: 'cbtn hang', title: 'Выйти из звонка', onclick: () => g.leave() }, ico('hang')));
  ov = h('div', { class: 'gcall' }, top, grid, bar); document.body.append(ov);
  timerT = setInterval(() => ctx.group.snapshot() && head && updHead(ctx.group.snapshot()), 1000);
}
function addMenu(e) {
  const s = ctx.group.snapshot(), c = ctx.client; if (!s) return;
  const room = new Set([c.me, ...s.members]);
  const free = c.state.contacts.filter((x) => !room.has(x.id));
  if (!free.length) { toast('Все ваши контакты уже в звонке'); return; }
  const m = modal('Добавить в звонок', h('div', null, free.map((x) => h('div', { class: 'chat-i', onclick: () => { if (ctx.group.invite(x.id)) toast('Приглашение отправлено: ' + x.name); else toast('В звонке не больше ' + GROUP_MAX + ' человек'); m.close(); } }, avatar(x.id, x.name, 38), h('div', { class: 'grow' }, h('div', { class: 'nm' }, x.name))))), { cls: 'sm' });
}
const groupVolume=()=>{const v=Number(ctx.prefs.vol??100);return Math.max(0,Math.min(1,(Number.isFinite(v)?v:100)/100));};
const fmt = (ms) => { const s = Math.floor(ms / 1000); return String(Math.floor(s / 60)).padStart(2, '0') + ':' + String(s % 60).padStart(2, '0'); };
function updHead(s) {
  const n = s.peers.filter((p) => p.state === 'connected' || p.state === 'weak').length + 1;
  head.textContent = 'Групповой звонок · ' + n + ' в звонке' + (s.pending.length ? ' · ждём: ' + s.pending.map((x) => ctx.client.nameOf(x)).join(', ') : '') + (s.startedAt ? ' · ' + fmt(Date.now() - s.startedAt) : '');
}
function applyGroupLayout(){
  if(!grid)return;
  if(focusedTile&&!tiles.has(focusedTile))focusedTile=null;
  grid.dataset.focus=focusedTile?'yes':'no';
  for(const [id,t] of tiles){const isFocus=id===focusedTile;t.el.classList.toggle('gc-focused',isFocus);t.el.style.order=String(isFocus?-1:0);t.focus.setAttribute('aria-pressed',String(isFocus));}
}
function tile(id, name) {
  let t = tiles.get(id);
  if (!t) {
    const v = h('video', { autoplay: true, playsinline: true }); if (id === ctx.client.me) v.muted = true;
    const lab = h('div', { class: 'gc-name' }), av = h('div', { class: 'gc-av' }, avatar(id, name, 72));
    const focus=h('button',{class:'gc-focus-tile',type:'button',title:'Крупный план: '+name,'aria-label':'Крупный план: '+name,'aria-pressed':'false',onclick:()=>{focusedTile=focusedTile===id?null:id;applyGroupLayout();}},ico('layout'));
    const el = h('div', { class: 'gc-tile' }, v, av, lab,focus);
    t = { el, v, lab, av, focus,stream: null }; tiles.set(id, t); grid.append(el);
  }
  return t;
}
function render(s) {
  ensureOverlay(); updHead(s);
  const me = ctx.client.me, seen = new Set([me]);
  const lt = tile(me, 'Вы'); lt.lab.textContent = 'Вы' + (s.sharing ? ' · экран' : ''); lt.v.classList.toggle('mirror', !s.sharing && ctx.prefs.mirror !== false);
  if (lt.stream !== s.local) { lt.v.srcObject = s.local; lt.stream = s.local; }
  const lv = s.local.getVideoTracks().some((x) => x.readyState === 'live'); lt.av.style.display = lv ? 'none' : ''; lt.v.style.visibility = lv ? '' : 'hidden';
  for (const p of s.peers) {
    seen.add(p.id); const t = tile(p.id, ctx.client.nameOf(p.id));
    t.lab.textContent = ctx.client.nameOf(p.id) + (p.enc ? ' 🔒' : '') + (p.sharing ? ' · экран' : '') + (p.state === 'weak' ? ' · слабая связь' : p.state === 'connecting' ? ' · соединение…' : '');
    if (t.stream !== p.stream) { t.v.muted=true;t.v.srcObject = p.stream; t.stream = p.stream; t.v.volume = groupVolume(); void playOnSink(t.v,ctx.group.audioSink).finally(()=>{if(tiles.get(p.id)===t&&t.stream===p.stream){t.v.muted=false;t.v.play().catch(()=>{});}}); }
    const hasV = p.stream.getVideoTracks().some((x) => x.readyState === 'live' && !x.muted);
    t.av.style.display = hasV ? 'none' : ''; t.v.style.visibility = hasV ? '' : 'hidden';
  }
  for (const [id, t] of tiles) if (!seen.has(id)) { t.el.remove(); tiles.delete(id); }
  grid.dataset.n = String(tiles.size);applyGroupLayout();
  btn.mic.classList.toggle('off', !s.micOn); btn.cam.classList.toggle('off', !s.camOn); btn.share.classList.toggle('share-on', s.sharing);
}

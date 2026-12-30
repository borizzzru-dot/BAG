import './stt.js';
import './diag.js';
import { captionInset } from './caption-style.js';
import { ChatHistory, SIDEBAR_WIDTH, normalizeSidebarWidth } from './workspace-style.js';
import { createDetachedChat, uiDocument, onUiDocumentClose } from './detached-chat.js';
import { mediaPicker } from './media-picker.js';
import { klipySession, klipyCard, disposeKlipySession } from './klipy-ui.js';
import { parseReference } from '../core/klipy.js';
import { emojiClusterCount, animateEmojiMessage } from '../core/local-art.js';
import { BagClient, register, linkJoin, qrLogin, emptyState, normalizeServerUrl, FILE_LIMIT, isGroupId } from '../core/client.js';
import { CallManager } from '../core/call.js';
import { isValidCode, normalizeCode } from '../core/crypto.js';
import { h, $, clear, avatar, avatarColor, fmtClock, fmtListTime, fmtDay, fmtSize, linkify, badgeIcon, setAvatarSource } from './util.js';
import { ico } from './icons.js';
import { qrSvg } from './qr.js';
import { ctx, toast, errText, applyTheme, savePrefs, open as openUrl } from './ctx.js';
import { loadStateEx, saveState, getBlob, wipe, createAttachmentIO } from './store.js';
import { openSettings, openInfo, openEventDialog, openContactPicker, confirmBox, cmpVer, modal } from './dialogs.js';
import { openContacts, openCallHistory, openStories } from './social-ui.js';
import { initCallUI } from './callui.js';
import { initGroupUI, openGroupPicker } from './groupui.js';
import { openCreateGroup, openGroupInfo } from './groupchat.js';
import { GroupCall } from '../core/group.js';
import { fmtWhen, whenItems, sendOpts, remindOpts, scheduleSend, addReminder, processDue, countFor, openLaterList } from './later.js';
import { FILTERS, searchChat, searchAll, snippet, parseDay, splitHits } from './search.js';
import { openRichPoll, pollCard, openLocation, locationCard, openArticle, openTasks } from './richchat.js';
import { parseLocation, locationLabel, deletableForAll, forwardable } from '../core/richchat.js';
import { resetPoll } from '../core/polls.js';
import { declaredMediaKind } from '../core/media-policy.js';
import { openMediaViewer, renderMediaBubble, renderFileCard, bindAudioAttachment, saveLocalAttachment, readLocalAttachment,
  disposeMediaWithin, closeActiveMedia, yieldDesktopMedia, stopInlinePreview, suspendDesktopMedia } from './media-ui.js';
import { stageMediaFiles } from './media-send.js';
import { captureDesktopMedia } from './media-camera.js';

const native = ctx.native;
const root = $('#root');
const DEFAULT_SERVER = 'wss://bag.al29bag.site';
let ui = {};                       // ссылки на живые элементы основного экрана
let renderQ = 0;
let detached=null;
let chatHistory=new ChatHistory(),quickMenuSeq=0;
function chatFocus(f){const c=ctx.client;if(!c)return;const doc=ui.chat?.ownerDocument||document;c.focused=doc===document&&typeof f==='boolean'?f:doc.hasFocus();if(c.focused&&ctx.openChat){c.markRead(ctx.openChat);if(doc!==document)window.dispatchEvent(new CustomEvent('bag-detached-chat-read',{detail:ctx.openChat}));}if(!c.focused)stopInlinePreview();native.attention(false);queue();}
ctx.closeDetachedCallChat=()=>detached?.redock({force:true})??true;
ctx.prepareDetachedChatForShare=()=>detached?.redock()??true;
ctx.isDetachedCallChatFocused=peer=>!!(detached&&ctx.openChat===peer&&!detached.window.closed&&detached.document.hasFocus()&&!detached.document.hidden);
ctx.focusDetachedCallChat=peer=>{if(detached&&ctx.openChat===peer){detached.focus();return true;}return false;};
ctx.openDetachedCallChat=peer=>{
  if(!ctx.calls?.busy||!peer||!ui.chat)return false;
  if(detached&&ctx.openChat===peer){detached.focus();return true;}
  if(detached&&!detached.redock())return false;
  if(ctx.openChat!==peer)openChat(peer);
  if(ctx.openChat!==peer||!chatUi)return false;
  if(!closeActiveMedia('navigate'))return false;
  const dock=createDetachedChat({native,node:ui.chat,title:'BAG — '+ctx.client.nameOf(peer),onFocus:chatFocus,onKey:chatKeys,beforeRedock:()=>closeActiveMedia('navigate'),onRedock:()=>{detached=null;chatFocus();updateHeader();}});
  if(!dock){toast('Не удалось открыть отдельное окно');return false;}
  detached=dock;updateHeader();return true;
};
ctx.media = { pickFiles: sendFileObj, cameraPhoto: () => openCameraMedia('photo'), videoCircle: () => openCameraMedia('vnote'), openViewer: openMediaViewer };
ctx.logout = logout; window.__bag = ctx;
ctx.closeChat = () => openChat(null);
ctx.openChatById = (id) => openChat(id);
// чат во время звонка: боковая колонка сжимается до аватарок, рядом открывается обычный чат, справа остаётся звонок
ctx.callChat = false;
ctx.setCallChat = (on, peer) => {
  const app = document.querySelector('.app'); on = !!on && !!app;
  ctx.callChat = on; app?.classList.toggle('callchat', on);
  if (on && peer && ctx.openChat !== peer) openChat(peer);
  syncCaptionNav();
  queue();
  if (on) setTimeout(() => ui.chat?.querySelector('textarea')?.focus(), 80);
};
const info = (id) => (isGroupId(id) ? openGroupInfo(id) : openInfo(id));
ctx.openSearch = (peer, filter) => { if (ctx.openChat !== peer) openChat(peer); toggleSearch(true, filter); };

applyTheme();
boot().catch((e) => { console.error(e); root.append(h('pre', { style: { padding: '20px' } }, 'Ошибка запуска: ' + (e.stack || e))); });

async function boot() {
  let r = {};
  try { r = await loadStateEx(native); } catch (e) { console.error('load', e); r = { problem: 'idb', detail: (e && e.message) || String(e) }; }
  if (r.st) { native.mainLogWrite?.('аккаунт открыт'); return startMain(r.st); }
  if (r.mirror) {
    // локальная база сообщений пропала (повреждена или очищена), но ключ и токен устройства целы: остаёмся в том же аккаунте
    const m = r.mirror, st = emptyState();
    st.serverUrl = m.serverUrl; st.profile = { id: m.id, name: m.name || m.id, bio: m.bio || '', token: m.token, pub: m.pub, priv: m.priv };
    native.mainLogWrite?.('локальная база восстановлена из ключа устройства');
    startMain(st);
    toast('Аккаунт сохранён, но историю сообщений на этом компьютере найти не удалось', 9000);
    return;
  }
  if (r.problem) { native.mainLogWrite?.('не удалось открыть сохранённый аккаунт'); return problemScreen(r); }
  const n = sessionStorage.getItem('bag.notice') || ''; sessionStorage.removeItem('bag.notice'); onboarding(n);
}

/** Данные аккаунта на диске есть, но прочитать их не вышло: ничего не стираем и не предлагаем регистрироваться поверх, пока человек не решит сам. */
async function problemScreen(r) {
  clear(root);
  const tail = h('pre', { class: 'diagbox', style: { maxHeight: '160px', overflow: 'auto', fontSize: '11px', whiteSpace: 'pre-wrap', textAlign: 'left' } }, 'Читаю журнал…');
  native.mainLog?.().then((t) => { tail.textContent = (t || '').trim().split('\n').slice(-12).join('\n') || 'Журнал пуст.'; }).catch(() => { tail.textContent = ''; });
  const what = r.problem === 'secret'
    ? 'Переписка на этом компьютере сохранилась, но ключ этого устройства прочитать не удалось. Обычно это бывает, если Windows не успела сохранить свой ключ защиты. Нажмите «Повторить»: данные не удаляются.'
    : 'Не открывается локальное хранилище сообщений. Нажмите «Повторить»: данные не удаляются.';
  root.append(h('div', { class: 'onb' }, h('div', { class: 'card' }, h('div', { class: 'brand' }, h('img', { class: 'logo', src: '../assets/logo.png' }), h('div', null, h('h1', null, 'BAG'), h('div', { class: 'sub' }, 'Не удалось открыть сохранённый аккаунт'))),
    h('p', { class: 'hint', style: { textAlign: 'left' } }, what), h('div', { class: 'err' }, r.detail || ''), tail,
    h('button', { class: 'btn primary', style: { width: '100%', marginTop: '10px' }, onclick: () => location.reload() }, 'Повторить'),
    h('button', { class: 'btn', style: { width: '100%', marginTop: '8px' }, onclick: async () => { try { await navigator.clipboard.writeText('--- BAG: аккаунт не открылся ---\n' + (r.detail || '') + '\n' + tail.textContent); toast('Отчёт скопирован'); } catch { toast('Не удалось скопировать'); } } }, 'Скопировать отчёт'),
    h('button', { class: 'btn', style: { width: '100%', marginTop: '8px' }, onclick: async () => { if (!(await confirmBox('Войти заново?', 'Сохранённая на этом компьютере переписка будет заменена. Аккаунт на сервере и другие устройства не затрагиваются.', 'Войти заново'))) return; await wipe(native); location.reload(); } }, 'Войти заново'))));
}

// =============================================================== вход
function onboarding(notice = '') {
  clear(root); document.querySelectorAll('.ov,.call,.incoming,.callbar').forEach((e) => e.remove());
  let mode = 'new', busy = false;
  const server = h('input', { class: 'inp', value: DEFAULT_SERVER, spellcheck: false });
  const name = h('input', { class: 'inp', placeholder: 'Как вас зовут', maxLength: 40 });
  const id = h('input', { class: 'inp', placeholder: 'латиница, цифры, _ (4–20)', maxLength: 20, spellcheck: false });
  const code = h('input', { class: 'inp code-inp', placeholder: 'XXXX-XXXX-XXXX-XXXX-XXXX', spellcheck: false, maxLength: 29 });
  const err = h('div', { class: 'err' }, notice), go = h('button', { class: 'btn primary', style: { width: '100%', marginTop: '8px' } });
  const pNew = h('div', null, h('label', { class: 'field' }, h('span', null, 'Имя'), name), h('label', { class: 'field' }, h('span', null, 'ID (по нему вас найдут)'), id));
  const pLink = h('div', null, h('label', { class: 'field' }, h('span', null, 'Код с другого устройства'), code),
    h('p', { class: 'hint' }, 'На телефоне: Ещё → Настройки → Устройства → «Подключить устройство». Появится код на 10 минут. Переписка, контакты и ключ шифрования перейдут сюда.'));
  const tabs = h('div', { class: 'tabs' });
  // вход по QR: этот компьютер показывает код, телефон с открытым аккаунтом сканирует и подтверждает
  const qrBox = h('div', { class: 'qrbox' }), qrStat = h('p', { class: 'hint qrstat' });
  const qrRetry = h('button', { class: 'btn', style: { width: '100%', display: 'none' }, onclick: () => qrStart() }, 'Показать QR-код снова');
  const pQr = h('div', null, qrBox, qrStat, qrRetry,
    h('p', { class: 'hint' }, 'На телефоне откройте BAG: меню ⋮ → «Сканировать QR-код» (или Настройки → Устройства → «Войти по QR-коду») и наведите камеру на этот код. Аккаунт, ключ шифрования и контакты перейдут сюда.'));
  let qrSess = null;
  const qrStop = () => { qrSess?.cancel(); qrSess = null; };
  const qrStart = () => {
    qrStop(); clear(qrBox); qrRetry.style.display = 'none'; err.textContent = ''; qrStat.textContent = 'Готовлю QR-код…';
    const sess = qrSess = qrLogin({ url: server.value, onCode: ({ payload }) => { if (qrSess !== sess) return; clear(qrBox); qrBox.dataset.payload = payload; qrBox.append(qrSvg(payload)); qrStat.textContent = 'Ждём подтверждения на телефоне…'; } });
    sess.done.then((st) => { if (qrSess !== sess) return; qrSess = null; native.mainLogWrite?.('вход по QR выполнен'); startMain(st); },
      (e) => { if (qrSess !== sess || e.message === 'cancelled') return; qrSess = null; clear(qrBox); qrStat.textContent = ''; err.textContent = errText(e); qrRetry.style.display = ''; });
  };
  const draw = () => {
    clear(tabs);
    [['new', 'Регистрация'], ['qr', 'Вход по QR'], ['link', 'По коду']].forEach(([k, l]) => tabs.append(h('button', { class: mode === k ? 'on' : '', onclick: () => { if (mode === k) return; mode = k; err.textContent = ''; draw(); } }, l)));
    pNew.style.display = mode === 'new' ? '' : 'none'; pLink.style.display = mode === 'link' ? '' : 'none'; pQr.style.display = mode === 'qr' ? '' : 'none';
    go.style.display = mode === 'qr' ? 'none' : ''; go.textContent = mode === 'new' ? 'Создать аккаунт' : 'Подключить к аккаунту';
    if (mode === 'qr') qrStart(); else qrStop();
  };
  server.addEventListener('change', () => { if (mode === 'qr') qrStart(); });
  code.addEventListener('input', () => { const n = normalizeCode(code.value).slice(0, 20); code.value = (n.match(/.{1,4}/g) || []).join('-'); });
  go.onclick = async () => {
    if (busy) return; busy = true; go.disabled = true; err.textContent = '';
    try {
      const url = normalizeServerUrl(server.value);
      let st;
      if (mode === 'new') {
        if (!name.value.trim()) throw new Error('Введите имя');
        st = await register({ url, name: name.value, id: id.value });
      } else {
        if (!isValidCode(code.value)) throw new Error('bad-code');
        st = await linkJoin({ url, code: code.value });
      }
      startMain(st);
    } catch (e) { err.textContent = e.message && !/^[a-z-]+$/.test(e.message) && !(e.message in { timeout: 1 }) ? e.message : errText(e); busy = false; go.disabled = false; }
  };
  [name, id, code, server].forEach((i) => i.addEventListener('keydown', (e) => { if (e.key === 'Enter') go.onclick(); }));
  draw();
  root.append(h('div', { class: 'onb' }, h('div', { class: 'card' }, h('div', { class: 'brand' }, h('img', { class: 'logo', src: '../assets/logo.png' }), h('div', null, h('h1', null, 'BAG'), h('div', { class: 'sub' }, 'Звонки и сообщения со сквозным шифрованием'))),
    tabs, h('label', { class: 'field' }, h('span', null, 'Сервер'), server), pNew, pQr, pLink, go, err)));
}

// =============================================================== основной экран
function startMain(st) {
  clear(root);
  let saving = Promise.resolve();
  const persistState=s=>{
    const task=saving.then(()=>saveState(native,s)).then(r=>r!==false);
    saving=task.catch(()=>false);
    return task.catch(()=>false);
  };
  const client = new BagClient({ state: st, device: 'Windows', onChange:persistState,persistState,attachmentIO:createAttachmentIO(native) });
  client.on('storage-error',()=>toast('Не удалось сохранить данные. Проверьте свободное место и повторите.'));
  client.on('operation-error',()=>toast('Не удалось отправить изменение сообщения.'));
  client.focused = document.hasFocus();
  ctx.client = client; ctx.openChat = null;
  setAvatarSource(id=>client.social.avatars.get(id)||null);
  ctx.processDue = processDue;
  setInterval(() => { try { processDue(); } catch (e) { console.error(e); } }, 15000); setTimeout(processDue, 3000);
  ctx.calls = new CallManager(client, () => ctx.prefs);
  ctx.group = new GroupCall(client, () => ctx.prefs, ctx.calls);
  ctx.calls.groupBusy = () => ctx.group.active;
  const syncUpdateCall=()=>native.updateCallState(!!ctx.calls.busy).catch(()=>{});
  ctx.calls.on('session',syncUpdateCall);ctx.group.on('state',syncUpdateCall);syncUpdateCall();
  ctx.prepareUpdate=async()=>{
    if(ctx.calls.busy)return false;
    client.flush();
    if(await saving!==true||ctx.calls.busy)return false;
    await syncUpdateCall();
    return !ctx.calls.busy;
  };
  native.onUpdatePrepare(ctx.prepareUpdate);
  // Chat attachment playback yields to calls; never change the Windows mixer,
  // endpoint volume, global communications settings or OS telephony.
  const yieldChatMedia=()=>{ if(ctx.calls.busy) {
    yieldDesktopMedia();
    for(const media of ui.chat?.querySelectorAll('.msgs audio,.msgs video')||[]) { if(media.tagName==='VIDEO') media.muted=true; else media.pause(); }
  } };
  ctx.calls.on('session',yieldChatMedia); ctx.group.on('state',yieldChatMedia);
  // Playback guards travel with the chat node into the other document.
  const guardPlay = e=>{ if(ctx.calls.busy && e.target?.matches?.('.msgs audio,.msgs video')) { if(e.target.tagName==='VIDEO') e.target.muted=true; else e.target.pause(); toast('Звук медиа доступен после звонка'); } };
  const guardVolume =e=>{ if(ctx.calls.busy && e.target?.matches?.('.msgs video') && !e.target.muted) e.target.muted=true; };
  window.addEventListener('beforeunload', () => { detached?.redock({force:true}); closeActiveMedia('unload'); disposeMediaWithin(root); client.flush(); });
  document.addEventListener('visibilitychange',()=>{if(document.hidden&&!detached?.document?.hasFocus())suspendDesktopMedia();});
  native.onFlush?.(async () => { client.flush(); await saving; });
  client.flush();                      // свежий аккаунт сразу записывается на диск, не дожидаясь первого изменения
  setInterval(() => client.flush(), 30000);
  client.on('social', queue);
  ctx.calls.on('ended',(_note,result,session,duration)=>client.social.addCall(session,result,duration));
  let lastGroup=null; ctx.group.on('state',g=>{if(g)lastGroup=g;}); ctx.group.on('ended',()=>{if(lastGroup){const g=lastGroup;lastGroup=null;const peer=g.from===client.me?g.members.find(id=>id!==client.me):g.from;if(peer)client.social.addCall({...g,peer,group:true},g.startedAt?'done':'failed',g.startedAt?Date.now()-g.startedAt:0);}}); ctx.group.on('taken',()=>{lastGroup=null;});
  client.on('state', queue); client.on('presence', queue); client.on('conn', queue); client.on('devices', () => {});
  client.on('typing', (id) => { if (id === ctx.openChat) updateHeader(); });
  client.on('group-removed', (gid) => { if (ctx.openChat === gid) openChat(null); toast('Вы больше не в этой группе'); });
  client.on('message', onIncoming);
  client.on('revoked', () => { toast('Это устройство отключено от аккаунта', 6000); setTimeout(() => forget('Это устройство было отключено от аккаунта. Подключитесь заново по коду.'), 800); });
  client.on('replaced', () => toast('Аккаунт открыт в другом окне BAG', 6000));
  client.on('error', (code) => { if (code && code !== 'id-taken') toast(errText(code)); });
  native.onFocus((f) => chatFocus(f));
  native.onOpenChat((id) => openChat(id));
  native.onOpenCall(() => document.querySelector('.call')?.classList.remove('min'));

  const side = h('div', { class: 'side' });
  const chat = h('div', { class: 'chat' });
  const rail = h('nav',{class:'workspace-rail','aria-label':'Навигация BAG'});
  const app=h('div',{class:'app'},rail,side,chat);
  root.append(app);
  ui = { side, chat, rail, app };
  chatHistory=new ChatHistory();
  chat.addEventListener('play',guardPlay,true);chat.addEventListener('volumechange',guardVolume,true);
  buildSide(); buildWorkspaceRail(); installSidebarResize(); installCaptionNav(); renderChatPane();
  initCallUI(); initGroupUI();
  client.start();
  checkUpdates();
  queue();
}

async function forget(notice) { detached?.redock({force:true}); try { ctx.client.stop(); } catch {} ctx.calls?.hangUp?.(); await wipe(native); ctx.client = null; sessionStorage.setItem('bag.notice', notice || ''); location.reload(); }
async function logout() {
  detached?.redock({force:true});
  const c = ctx.client; disposeKlipySession(c); const me = c.devices.find((d) => d.current);
  if (me && c.conn === 'online') { c.revokeDevice(me.id); await new Promise((r) => setTimeout(r, 500)); } // убираем это устройство из списка аккаунта
  c.stop(); ctx.calls?.hangUp?.();
  await wipe(native); location.reload();
}

function queue() { if (renderQ) return; renderQ = requestAnimationFrame(() => { renderQ = 0; renderSide(); updateHeader(); renderMessages(); updateBadge(); }); }

// ---------- боковая панель ----------
const keyboardClick=e=>{if(e.target===e.currentTarget&&(e.key==='Enter'||e.key===' ')){e.preventDefault();e.currentTarget.click();}};
function buildSide() {
  const c = ctx.client, p = c.state.profile;
  ui.conn = h('div', { class: 'conn' });
  ui.meName = h('b');
  ui.search = h('input', { class: 'inp', placeholder: 'Поиск или ID для нового чата', spellcheck: false, oninput: () => renderSide() });
  ui.list = h('div', { class: 'list' });
  ui.banner = h('div');
  ui.search.addEventListener('keydown', (e) => { if (e.key === 'Enter') { const t = ui.search.value.trim().toLowerCase(); const first = ui.list.querySelector('.chat-i'); if (first) first.click(); else if (/^[a-z0-9_]{4,20}$/.test(t)) startByLookup(t); } });
  ui.meAv = h('div');
  const toggleArchive=()=>{ctx.folder=ctx.folder==='archive'?'all':'archive';renderSide();};
  ui.socialNav=h('nav',{class:'social-nav','aria-label':'Разделы BAG'},h('button',{type:'button',onclick:openContacts},'Контакты'),h('button',{type:'button',onclick:toggleArchive},'Архив'),h('button',{type:'button',onclick:openCallHistory},'Звонки'),h('button',{type:'button',onclick:openStories},'Истории'));
  ui.quickMic=h('button',{type:'button',class:'ibtn workspace-only workspace-mic',title:'Микрофон: настройки','aria-label':'Микрофон: настройки',onclick:()=>{
    if (ctx.group?.active) {const status=ctx.group.snapshot();if(status?.phase==='active')ctx.group.setMic(!status.micOn);else openSettings('audio');}
    else if(ctx.calls?.s?.phase==='active'||ctx.calls?.s?.startedAt)ctx.calls.toggleMic();
    else openSettings('audio');
  }},ico('mic'));
  ui.quickInput=h('button',{type:'button',class:'ibtn workspace-only workspace-input-device',title:'Выбрать микрофон','aria-label':'Выбрать микрофон',onclick:()=>quickAudioDevices('mic',ui.quickInput)},ico('down'));
  ui.quickOutput=h('button',{type:'button',class:'ibtn workspace-only workspace-output-device',title:'Выбрать динамики / наушники','aria-label':'Выбрать динамики / наушники',onclick:()=>quickAudioDevices('spk',ui.quickOutput)},ico('headset'));
  ui.side.append(h('div', { class: 'side-h' }, h('div', { class: 'me', role:'button',tabIndex:0,'aria-label':'Ваш профиль',onkeydown:keyboardClick,onclick: () => openSettings('profile') }, ui.meAv, h('div', { class: 'grow' }, ui.meName, ui.conn)), h('button', { class: 'ibtn', title: 'Создать группу', onclick: () => openCreateGroup() }, ico('users')), h('button', { class: 'ibtn', title: 'Групповой звонок', onclick: () => openGroupPicker() }, ico('video')),ui.quickMic,ui.quickInput,ui.quickOutput, h('button', { class: 'ibtn', title: 'Настройки', onclick: () => openSettings() }, ico('gear'))), ui.banner, ui.socialNav, h('div', { class: 'search' }, ui.search), ui.list);
  const micState=()=>{const s=ctx.group?.active?ctx.group.snapshot():ctx.calls?.s;const available=!!(s&&(s.phase==='active'||s.startedAt));const on=available&&!!s.micOn;
    const label=available?(on?'Выключить микрофон':'Включить микрофон'):'Микрофон: настройки';
    ui.quickMic.title=label;ui.quickMic.setAttribute('aria-label',label);
    if(available)ui.quickMic.setAttribute('aria-pressed',String(!on));else ui.quickMic.removeAttribute('aria-pressed');
    ui.quickMic.classList.toggle('muted',available&&!on);ui.quickMic.replaceChildren(ico(available&&!on?'micOff':'mic'));
  };
  ctx.calls.on('session',micState);ctx.group.on('state',micState);micState();
}
async function quickAudioDevices(key,button) {
  const seq=++quickMenuSeq;let devices;
  try { devices=await navigator.mediaDevices.enumerateDevices(); } catch {toast('Не удалось получить список аудиоустройств');return;}
  if(seq!==quickMenuSeq||!button.isConnected||!button.getClientRects().length||document.querySelector('.ov,.social-dialog[open]'))return;
  const kind = key==='mic'?'audioinput':'audiooutput';
  const set = v=>{
    ctx.prefs[key]=v;savePrefs();
    if(key==='mic'){
      const call=ctx.group?.active?ctx.group:ctx.calls;
      void call?.switchMic(v).catch(()=>toast('Не удалось переключить микрофон'));
    }else window.dispatchEvent(new Event('bag-sink'));
  };
  const items=[['','Автоматически (гарнитура)'],['default','Системное по умолчанию'],...devices.filter(d=>d.kind===kind&&d.deviceId&&!['default','communications'].includes(d.deviceId)).map((d,i)=>[d.deviceId,d.label||(key==='mic'?'Микрофон ':'Динамики / наушники ')+(i+1)])];
  const selected=ctx.prefs[key]||'';
  const rect=button.getBoundingClientRect();
  const range=(title,k)=>{const number=h('b',null,(ctx.prefs[k]??100)+'%');
    return h('label',{class:'field'},h('span',null,title+': ',number),h('input',{type:'range',min:0,max:100,step:5,value:ctx.prefs[k]??100,'aria-label':title,oninput:e=>{ctx.prefs[k]=Number(e.target.value);number.textContent=ctx.prefs[k]+'%';savePrefs();window.dispatchEvent(new Event('bag-prefs'));}}));};
  menu({doc:document,clientX:rect.left,clientY:rect.top-6,above:true,className:'workspace-device-menu'},[
    ...items.map(([id,label])=>[(selected===id?'✓  ':'　 ')+label,()=>set(id)]),
    ...(selected&&!items.some(([id])=>id===selected)?[['Недоступно выбранное устройство',()=>openSettings('audio')]]:[]),
    ...(key==='spk'?[[range('Громкость голоса','vol'),null,'node'],[range('Громкость экрана','volSys'),null,'node']]:[]),
    ['Настройки аудио…',()=>openSettings('audio')]
  ]);
}
function buildWorkspaceRail(){
  const button=(id,label,icon,fn)=>{
    const b=h('button',{type:'button',title:label,'aria-label':label,dataset:{rail:id},onclick:fn},ico(icon));
    ui.rail.append(b);return b;
  };
  ui.railChats=button('chats','Чаты','chat',()=>{ctx.folder='all';ui.search.value='';renderSide();ui.search.focus();});
  button('contacts','Контакты','users',openContacts);
  button('calls','Звонки','phone',openCallHistory);
  button('stories','Истории','image',openStories);
  ui.railArchive=button('archive','Архив','file',()=>{ctx.folder=ctx.folder==='archive'?'all':'archive';renderSide();});
}
function installSidebarResize(){
  const separator=h('div',{class:'workspace-resizer',role:'separator',tabIndex:0,'aria-label':'Ширина списка чатов','aria-orientation':'vertical','aria-valuemin':SIDEBAR_WIDTH.min,'aria-valuemax':SIDEBAR_WIDTH.max});
  ui.side.append(separator);
  let width=normalizeSidebarWidth(ctx.prefs.sideWidth),pointer=null,startX=0,startWidth=0;
  const draw=()=>{ui.app.style.setProperty('--bag-side-width',width+'px');separator.setAttribute('aria-valuenow',String(width));};
  const set=v=>{width=normalizeSidebarWidth(v);draw();};
  const persist=()=>{ctx.prefs.sideWidth=width;savePrefs();};
  function finish(e){if(e.pointerId!==pointer)return;pointer=null;separator.classList.remove('dragging');persist();}
  separator.addEventListener('pointerdown',e=>{
    if(e.button!==0||pointer!==null)return;
    e.preventDefault();pointer=e.pointerId;startX=e.clientX;startWidth=ui.side.getBoundingClientRect().width;separator.setPointerCapture(pointer);separator.classList.add('dragging');
  });
  separator.addEventListener('pointermove',e=>{if(e.pointerId===pointer)set(startWidth+e.clientX-startX);});
  separator.addEventListener('pointerup',finish);separator.addEventListener('pointercancel',finish);separator.addEventListener('lostpointercapture',finish);
  separator.addEventListener('dblclick',()=>{set(SIDEBAR_WIDTH.initial);persist();});
  separator.addEventListener('keydown',e=>{
    if(!['ArrowLeft','ArrowRight','Home','End'].includes(e.key))return;
    e.stopPropagation();e.preventDefault();
    const current=ui.side.getBoundingClientRect().width;
    set(e.key==='Home'?SIDEBAR_WIDTH.min:e.key==='End'?SIDEBAR_WIDTH.max:current+(e.key==='ArrowRight'?16:-16));persist();
  });
  draw();
}
const validHistoryPeer=peer=>peer===null||peer===ctx.client?.me||!!ctx.client?.state.chats[peer];
function syncCaptionNav(){
  const active=!!ctx.client&&!ctx.callChat;
  if(!ui.captionBack)return;
  ui.captionBack.disabled=!active||!chatHistory.candidate(-1,validHistoryPeer);
  ui.captionForward.disabled=!active||!chatHistory.candidate(1,validHistoryPeer);
  ui.captionTitle.textContent=ctx.openChat?ctx.client.nameOf(ctx.openChat):'Чаты';
}
function navigateHistory(direction){
  if(ctx.callChat||document.querySelector('.ov,.social-dialog[open],.bag-media-overlay,dialog[open]'))return;
  const next=chatHistory.candidate(direction,validHistoryPeer);
  if(next&&openChat(next.peer,null,false))chatHistory.commit(next);
  syncCaptionNav();
}
function installCaptionNav(){
  const drag=document.querySelector('#bag-caption .bag-caption-drag');if(!drag)return;
  ui.captionBack=h('button',{class:'caption-nav-button',type:'button',title:'Назад (Alt+←)','aria-label':'Назад',onclick:()=>navigateHistory(-1)},ico('back'));
  ui.captionForward=h('button',{class:'caption-nav-button caption-forward',type:'button',title:'Вперёд (Alt+→)','aria-label':'Вперёд',onclick:()=>navigateHistory(1)},ico('back'));
  ui.captionTitle=h('div',{class:'caption-view-title','aria-live':'polite'});
  drag.append(h('div',{class:'caption-navigation'},ui.captionBack,ui.captionForward),ui.captionTitle);
  syncCaptionNav();

}

function lastOf(peer) { const l = ctx.client.state.messages[peer]; return l?.[l.length - 1]; }
function preview(m) {
  if (!m) return '';
  const a = m.att, pre = m.fromMe ? 'Вы: ' : (m.from ? ctx.client.nameOf(m.from) + ': ' : '');
  if (parseLocation(m.text)) return pre + '📍 Геопозиция';
  if(parseReference(m.text))return pre+'GIF';
  if (a) { const t = { photo: '🖼 Фото', file: '📎 ' + (a.name || 'Файл'), music: '🎵 ' + (a.name || 'Музыка'), voice: '🎤 Голосовое', vnote: '⏺ Видеосообщение', contact: '👤 Контакт', poll: '📊 Опрос', event: '📅 Событие' }[a.kind] || 'Вложение'; return pre + (m.text ? m.text : t); }
  return pre + m.text.replace(/\s+/g, ' ');
}
function renderSide() {
  const c = ctx.client, st = c.state, p = st.profile;
  ui.meName.textContent = p.name; clear(ui.meAv).append(avatar(p.id, p.name, 40));
  ui.conn.textContent = { online: 'в сети', connecting: 'подключение…', offline: 'нет соединения' }[c.conn]; ui.conn.className = 'conn ' + c.conn;
  const arch=ctx.folder==='archive';
  ui.railChats?.setAttribute('aria-current',arch?'false':'page');ui.railArchive?.setAttribute('aria-current',arch?'page':'false');
  syncCaptionNav();
  const q = ui.search.value.trim().toLowerCase();
  const ids = new Set(Object.keys(st.chats)); ids.add(c.me);
  let rows = [...ids].map((id) => ({ id, name: c.nameOf(id), last: lastOf(id), ch: st.chats[id] || { unread: 0, lastTime: 0 } }));
  rows = rows.filter((r) => (ctx.folder==='archive'?!!r.ch.archived:!r.ch.archived) && (!q || r.name.toLowerCase().includes(q) || r.id.includes(q)));
  rows.sort((a, b) => Number(!!b.ch.pinned)-Number(!!a.ch.pinned) || (a.id === c.me ? 1 : 0) - (b.id === c.me ? 1 : 0) || (b.last?.time || b.ch.lastTime || 0) - (a.last?.time || a.ch.lastTime || 0));
  const priorFocus=ui.list.contains(document.activeElement)?document.activeElement?.dataset.chatFocus:null;
  clear(ui.list);
  const flds = st.folders || [];
  if (ctx.folder && !['all', 'unread', 'pinned', 'archive'].includes(ctx.folder) && !flds.some((f) => f.id === ctx.folder)) ctx.folder = 'all';
  ui.list.append(h('div', { class: 'folders' },
    [['all', 'Все'], ['unread', 'Непрочитанные'], ['pinned', 'Закреплённые'], ...(ctx.folder==='archive'?[['archive','Архив']]:[]), ...flds.map((f) => [f.id, f.name])].map(([k, t]) => h('button', { class: 'fchip' + ((ctx.folder || 'all') === k ? ' on' : ''), onclick: () => { ctx.folder = k; renderSide(); },
      oncontextmenu: flds.some((f) => f.id === k) ? (e) => { e.preventDefault(); menu(e, [['Переименовать…', () => folderPrompt(k)], ['Удалить папку', () => deleteFolder(k), 'dng']]); } : null }, t)),
    h('button', { class: 'fchip', title: 'Новая папка', onclick: () => folderPrompt() }, '＋')));
  if (ctx.folder === 'unread') rows = rows.filter((r) => (r.ch.unread || 0) > 0);
  else if (ctx.folder === 'pinned') rows = rows.filter(r=>r.ch.pinned);
  else if (ctx.folder && !['all','archive'].includes(ctx.folder)) rows = rows.filter((r) => r.ch.folder === ctx.folder);
  if (ctx.folder!=='archive' && q && /^[a-z0-9_]{4,20}$/.test(q) && !rows.some((r) => r.id === q)) ui.list.append(h('div', { class:'chat-i',role:'button',tabIndex:0,onkeydown:keyboardClick,dataset:{chatFocus:'lookup:'+q},'aria-label':'Найти '+q,onclick:()=>startByLookup(q) }, h('div', { class: 'avatar', style: { width: '42px', height: '42px', background: 'var(--accent)' } }, ico('search')), h('div', { class: 'grow' }, h('div', { class: 'nm' }, 'Найти «' + q + '»'), h('div', { class: 'meta' }, 'Начать чат по ID'))));
  for (const r of rows) {
    const unread = r.ch.unread || 0;
    ui.list.append(h('div', { class: 'chat-i' + (r.id === ctx.openChat ? ' on' : ''), title:r.name,role:'button',tabIndex:0,onkeydown:keyboardClick,dataset:{chatFocus:r.id},'aria-current':r.id===ctx.openChat?'true':null,'aria-label':r.name+(unread?' — непрочитанных '+unread:''), 'data-unread': unread ? (unread > 99 ? '99+' : String(unread)) : null, onclick: () => openChat(r.id), oncontextmenu: (e) => { e.preventDefault(); menu(e, [['Информация', () => info(r.id)], [r.ch.pinned?'Открепить чат':'Закрепить чат',()=>c.setPinnedChat(r.id,!r.ch.pinned)], r.id!==c.me&&[r.ch.archived?'Вернуть из архива':'В архив',()=>c.setArchived(r.id,!r.ch.archived)], ['В папку…', () => folderMenu(e, r.id)], r.id !== c.me && ['Удалить чат', async () => { if (await confirmBox('Удалить чат?', 'Чат и история удалятся на этом устройстве.', 'Удалить', true)) { c.deleteChat(r.id); if (ctx.openChat === r.id) openChat(null); } }, 'dng']]); } },
      avatar(r.id, r.name, 42, c.online.has(r.id)),
      h('div', { class: 'grow' }, h('div', { class: 'top' }, h('span', { class: 'nm' }, r.ch.pinned?'📌 '+r.name:r.name), h('span', { class: 'meta' }, fmtListTime(r.last?.time))), h('div', { class: 'prev' }, h('span', null, c.typing.has(r.id) ? 'печатает…' : (r.ch.draft && r.id !== ctx.openChat) ? [h('b', { style: { color: 'var(--danger)' } }, 'Черновик: '), r.ch.draft.replace(/\s+/g, ' ')] : preview(r.last)), unread ? h('span', { class: 'badge' }, unread > 99 ? '99+' : unread) : null))));
  }
  if (q.length >= 2) {
    const found = searchAll(st.messages, q, 30);
    if (found.length) ui.list.append(h('div', { class: 'sec' }, 'Сообщения'));
    for (const r of found) ui.list.append(h('div', { class: 'chat-i',role:'button',tabIndex:0,onkeydown:keyboardClick,dataset:{chatFocus:'msg:'+r.m.id},'aria-label':'Найденное сообщение от '+c.nameOf(r.peer),onclick: () => openChat(r.peer, r.m.id) }, avatar(r.peer, c.nameOf(r.peer), 36),
      h('div', { class: 'grow' }, h('div', { class: 'top' }, h('span', { class: 'nm' }, c.nameOf(r.peer)), h('span', { class: 'meta' }, fmtListTime(r.m.time))), h('div', { class: 'prev' }, h('span', null, hlNodes([snippet(r.m, q)], q))))));
    if (!found.length && !rows.length && !/^[a-z0-9_]{4,20}$/.test(q)) ui.list.append(h('div', { class: 'empty' }, 'Ничего не найдено'));
  }
  if (!rows.length && !q) ui.list.append(h('div', { class: 'empty' }, h('div', null, h('b', null, ctx.folder==='archive'?'Архив пуст':ctx.folder==='pinned'?'Нет закреплённых чатов':'Чатов пока нет'), h('p', null, ctx.folder==='archive'?'Архивированные чаты хранятся на этом устройстве.':'Введите ID собеседника в поле поиска, чтобы начать общение.'))));
  if(priorFocus)[...ui.list.querySelectorAll('[data-chat-focus]')].find(x=>x.dataset.chatFocus===priorFocus)?.focus({preventScroll:true});
}
// ---------- папки чатов ----------
function folderPrompt(id) {
  const c = ctx.client, ex = id && (c.state.folders || []).find((f) => f.id === id);
  const inp = h('input', { class: 'inp', placeholder: 'Название папки', maxlength: 24, value: ex ? ex.name : '' });
  modal(ex ? 'Переименовать папку' : 'Новая папка', h('div', null, inp), { cls: 'sm', buttons: [{ label: 'Отмена' }, { label: 'Сохранить', cls: 'primary', onclick: () => {
    const n = inp.value.trim().slice(0, 24); if (!n) return false;
    if (ex) ex.name = n; else { const f = { id: 'f' + Math.random().toString(36).slice(2, 8), name: n }; (c.state.folders ||= []).push(f); ctx.folder = f.id; }
    c.changed(); renderSide();
  } }] });
  setTimeout(() => inp.focus(), 30);
}
function deleteFolder(id) {
  const c = ctx.client; c.state.folders = (c.state.folders || []).filter((f) => f.id !== id);
  for (const ch of Object.values(c.state.chats)) if (ch.folder === id) delete ch.folder;
  if (ctx.folder === id) ctx.folder = 'all'; c.changed(); renderSide();
}
function folderMenu(e, peer) {
  const c = ctx.client, set = (fid) => { c.state.chats[peer] ||= { unread: 0, lastTime: 0 }; if (fid) c.state.chats[peer].folder = fid; else delete c.state.chats[peer].folder; c.changed(); renderSide(); };
  menu(e, [['Без папки', () => set('')], ...(c.state.folders || []).map((f) => [(c.state.chats[peer]?.folder === f.id ? '✓ ' : '') + f.name, () => set(f.id)]), ['＋ Новая папка…', () => folderPrompt()]]);
}
async function startByLookup(id) {
  const c = ctx.client; toast('Ищу…', 1200);
  const r = await c.lookup(id);
  if (!r) { toast('Сервер не ответил'); return; }
  if (!r.found) { toast('Пользователь «' + id + '» не найден'); return; }
  c.ensureContact(r.id, r.name); c.state.chats[r.id] ||= { unread: 0, lastTime: 0 }; c.changed();
  ui.search.value = ''; ctx.folder='all'; c.setArchived(r.id,false); openChat(r.id);
}
function updateBadge() {
  const n = Object.values(ctx.client.state.chats).reduce((a, x) => a + (x.unread || 0), 0);
  if (updateBadge.n !== n) { updateBadge.n = n; native.badge(n, n ? badgeIcon(n) : ''); document.title = n ? `(${n}) BAG` : 'BAG'; }
}
function checkUpdates() {
  setTimeout(async () => {
    const [inf, r] = await Promise.all([native.info(), native.checkUpdate()]);
    if (r && cmpVer(r.version, inf.version) > 0) ui.banner.replaceChildren(h('button', { class: 'banner',onclick:()=>openSettings('about') }, '⬇ Доступна новая версия BAG ' + r.version + ' — обновить в приложении'));
  }, 8000);
}

function menu(e, items) {
  const doc=e.target?.ownerDocument||e.currentTarget?.ownerDocument||e.doc||uiDocument(),win=doc.defaultView;
  if(!win)return;
  doc.querySelector('.menu')?.bagClose?.();
  // закрытие: по нажатию мимо меню, Esc или потере фокуса окном; нажатие на сам пункт не закрывает до «click»,
  // иначе меню исчезало бы раньше, чем сработает пункт
  const onDown = (ev) => { if (!m.contains(ev.target)) close(); };
  const onKey = (ev) => { if(!m.isConnected){close();return;}if (ev.key === 'Escape') {ev.preventDefault();ev.stopImmediatePropagation();close();} };
  let closed=false,off=()=>{};
  const close = () => { if(closed)return;closed=true;off();m.remove();doc.removeEventListener('mousedown', onDown, true);doc.removeEventListener('keydown', onKey, true);win.removeEventListener('blur', close); };
  const m = h('div', { class: 'menu'+(e.className?' '+e.className:'') }, items.filter(Boolean).map(([l, fn, cls, icon]) => cls==='node'?l:cls === 'rxrow'
    ? h('div', { class: 'rxrow' }, l.split(/\s+/).map((e) => h('button', { onclick: () => { close(); fn(e); } }, e)))
    : h('button', { class: ((cls || '') + (icon ? ' wi' : '')).trim(), onclick: () => { close(); fn(); } }, ...(icon ? [ico(icon), h('span', null, l)] : [l]))));
  m.bagClose=close;off=onUiDocumentClose(doc,close);doc.body.append(m);
  // размер без учёта анимации появления (scale), иначе меню у края окна выступало за него; длинное меню прокручивается
  const menuTop=(doc===document?captionInset():0)+8;
  m.style.maxHeight = Math.max(32,win.innerHeight - menuTop - 8) + 'px';
  const w = m.offsetWidth, hh = m.offsetHeight;
  const y0 = e.above ? e.clientY - hh : e.clientY; // above: меню растёт вверх от кнопки и не закрывает её
  m.style.left = Math.max(8, Math.min(e.clientX, win.innerWidth - w - 8)) + 'px'; m.style.top = Math.max(menuTop, Math.min(y0, win.innerHeight - hh - 8)) + 'px';
  setTimeout(() => { if(!closed&&m.isConnected){doc.addEventListener('mousedown', onDown, true);doc.addEventListener('keydown', onKey, true);win.addEventListener('blur', close);}else close(); }, 0);
}

// ---------- чат ----------
let chatUi = null, editing = null, reply = null, rec = null, lastTyping = 0, renderedFor = null;
function openChat(peer, jumpId, record=true) {
  if(detached){if(peer===ctx.openChat){detached.focus();if(jumpId)jumpTo(jumpId);return true;}if(!detached.redock())return false;}
  if(peer!==ctx.openChat&&!closeActiveMedia('navigate')){toast('Подождите, пока вложение будет подготовлено');return false;}
  if(peer!==ctx.openChat&&rec)stopRec(false);
  chatUi?.saveDraft?.();
  ctx.openChat = peer; ctx.client.openChat = peer; reply = null; editing = null;
  if (peer) { ctx.client.state.chats[peer] ||= { unread: 0, lastTime: 0 }; ctx.client.markRead(peer); }
  if(record)chatHistory.visit(peer);
  renderChatPane(); syncCaptionNav(); queue();
  if (jumpId) setTimeout(() => jumpTo(jumpId), 60);
  return true;
}
function renderChatPane() {
  const peer = ctx.openChat, c = ctx.client, el = ui.chat;
  chatUi?.cleanup?.();chatUi?.closeMediaPicker?.();
  disposeMediaWithin(el); clear(el); chatUi = null; renderedFor = null;
  if (!peer) { el.append(h('div', { class: 'empty' }, h('div', null, h('img', { src: '../assets/logo.png', style: { width: '96px', opacity: '.8', borderRadius: '24px' } }), h('p', null, 'Выберите чат слева или найдите человека по ID')))); return; }
  const hdr = h('div', { class: 'chat-h' });
  const msgs = h('div', { class: 'msgs sel', onscroll: () => { chatUi.stick = msgs.scrollHeight - msgs.scrollTop - msgs.clientHeight < 90; } });
  const ta = h('textarea', { placeholder: 'Сообщение', rows: 1, spellcheck: true });
  const replyBar = h('div', { class: 'reply-bar', style: { display: 'none' } });
  const fileIn = h('input', { type: 'file', multiple:true, style: { display: 'none' }, onchange: (e) => {
    const files=[...e.target.files],hint=e.target.dataset.kind;e.target.value='';sendFileObj(files,hint);
  } });
  const sendB = h('button', { class: 'ibtn', style: { color: 'var(--accent)' }, title: 'Отправить', onclick: send }, ico('send'));
  const laterB = h('button', { class: 'ibtn', title: 'Отправить позже', onclick: (e) => sendLater(e) }, ico('clock'));
  const micB = h('button', { class: 'ibtn', title: 'Голосовое сообщение', onclick: toggleRec }, ico('mic'));
  const clipB = h('button', { class: 'ibtn', title: 'Прикрепить', onclick: (e) => { const r = clipB.getBoundingClientRect(); menu({ doc:clipB.ownerDocument,clientX: r.left, clientY: r.top - 8, above: true }, [['Фото', () => pick('photo', 'image/*,video/*'), '', 'image'], ['Сделать фото', () => openCameraMedia('photo'), '', 'image'], ['Видео', () => pick('file', 'video/*'), '', 'video'], ['Видеокружок', () => openCameraMedia('vnote'), '', 'video'], ['Файл', () => pick('file', ''), '', 'file'], ['Музыка', () => pick('music', 'audio/*'), '', 'music'], ['Геопозиция', () => openLocation(peer)], ['Статья', () => openArticle(peer)], ['Опрос', () => openRichPoll(peer), '', 'poll'], ['Задачи', () => openTasks(peer)], ['Событие', () => openEventDialog(peer), '', 'calendar'], ['Контакт', () => openContactPicker(peer), '', 'user']]); } }, ico('clip'));
  const pick = (kind, accept) => { fileIn.dataset.kind = kind; fileIn.accept = accept; fileIn.click(); };
  const sinp = h('input', { class: 'inp', placeholder: 'Поиск в чате (или дата: вчера, 14.08)', spellcheck: false, oninput: () => runSearch(), onkeydown: (e) => { if (e.key === 'Enter') { e.preventDefault(); stepHit(e.shiftKey ? 1 : -1); } else if (e.key === 'Escape') { e.stopPropagation(); toggleSearch(false); } } });
  const ssel = h('select', { class: 'inp', style: { width: '130px' }, onchange: () => { chatUi.filter = ssel.value; runSearch(); } }, FILTERS.map(([v, l]) => h('option', { value: v }, l)));
  const scount = h('span', { class: 'hint', style: { minWidth: '70px', textAlign: 'center' } });
  const sbar = h('div', { class: 'sbar', style: { display: 'none' } }, sinp, ssel, scount,
    h('button', { class: 'ibtn', title: 'Раньше (Enter)', onclick: () => stepHit(-1) }, ico('up')), h('button', { class: 'ibtn', title: 'Позже (Shift+Enter)', onclick: () => stepHit(1) }, ico('down')), h('button', { class: 'ibtn', title: 'Закрыть (Esc)', onclick: () => toggleSearch(false) }, ico('x')));
  const emojiB = h('button', { class: 'ibtn', title: 'Эмодзи, GIF и стикеры', 'aria-label': 'Эмодзи, GIF и стикеры', onclick: () => toggleMediaPicker() }, '☺');
  const comp = h('div', { class: 'composer' }, emojiB, clipB, ta, laterB, micB, sendB);
  sendB.addEventListener('contextmenu', (e) => { e.preventDefault(); sendLater(e); });
  const autosize = () => { ta.style.height = '40px'; ta.style.height = Math.min(140, ta.scrollHeight) + 'px'; };
  // черновик: сохраняется при наборе, подставляется при открытии чата
  const dch = c.state.chats[peer]; if (dch?.draft) { ta.value = dch.draft; autosize(); }
  let draftT = null;
  const saveDraft = () => { const ch = c.state.chats[peer]; if (!ch || editing) return; const v = ta.value.trim() ? ta.value : ''; if ((ch.draft || '') === v) return; if (v) ch.draft = v; else delete ch.draft; c.changed(); };
  ta.addEventListener('input', () => { clearTimeout(draftT); draftT = setTimeout(saveDraft, 600); });
  ta.addEventListener('input', () => { autosize(); if (peer !== c.me && Date.now() - lastTyping > 3000 && ta.value) { lastTyping = Date.now(); c.sendTyping(peer); } });
  ta.addEventListener('keydown', (e) => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); send(); } else if (e.key === 'Escape' && (reply || editing)) { e.stopPropagation(); if (editing) { editing = null; ta.value = ''; autosize(); } reply = null; drawReply(); } });
  ta.addEventListener('paste', (e) => { const f = [...(e.clipboardData?.files || [])]; if (f.length) { e.preventDefault(); sendFileObj(f); } });
  // Replacing the chat pane must not accumulate handlers on the same node.
  const listeners=new AbortController(),opts={signal:listeners.signal};
  el.addEventListener('dragover', (e) => { if([...e.dataTransfer.types].includes('Files')){e.preventDefault();el.classList.add('drag');} },opts);
  el.addEventListener('dragleave', (e) => { if (e.target === el || !el.contains(e.relatedTarget)) el.classList.remove('drag'); },opts);
  el.addEventListener('drop', (e) => { e.preventDefault(); el.classList.remove('drag'); sendFileObj([...e.dataTransfer.files]); },opts);
  el.addEventListener('contextmenu', (e) => e.preventDefault(),opts);
  const pinBar = h('div', { class: 'pinbar', style: { display: 'none' } }), selectionBar = h('div', { class: 'rich-selection', style: { display: 'none' } }), topStack = h('div', { class: 'top-stack' }, hdr, sbar, pinBar, selectionBar), botStack = h('div', { class: 'bot-stack' }, replyBar, comp);
  el.append(msgs, topStack, botStack, fileIn, h('div', { class: 'drop' }, 'Отпустите, чтобы проверить и отправить'));
  chatUi = { pinBar, selectionBar, selected: new Set(), sbar, sinp, ssel, scount, q: '', filter: 'all', hits: [], idx: -1, hdr, msgs, ta, replyBar, comp, micB, stick: true, els: new Map(), peer, sendB };
  let resize=null;
  const fit=()=>{el.style.setProperty('--top',topStack.offsetHeight+12+'px');el.style.setProperty('--bot',botStack.offsetHeight+12+'px');if(chatUi?.msgs===msgs&&chatUi.stick)msgs.scrollTop=msgs.scrollHeight;};
  const bindResize=()=>{resize?.disconnect();const W=el.ownerDocument.defaultView;if(W?.ResizeObserver){resize=new W.ResizeObserver(fit);resize.observe(topStack);resize.observe(botStack);}fit();};
  bindResize();el.addEventListener('bag-owner-document',bindResize,opts);
  chatUi.saveDraft=()=>{clearTimeout(draftT);saveDraft();};
  chatUi.cleanup=()=>{clearTimeout(draftT);listeners.abort();resize?.disconnect();};
  function drawReply() { clear(replyBar); if (editing) { replyBar.style.display = 'flex'; replyBar.append(h('div', { class: 'rb-t' }, ico('edit'), h('span', null, 'Редактирование')), h('button', { class: 'ibtn', title: 'Отменить редактирование (Esc)', onclick: () => { editing = null; ta.value = ''; autosize(); drawReply(); } }, ico('x'))); ta.focus(); return; } if (!reply) { replyBar.style.display = 'none'; return; } replyBar.style.display = 'flex'; replyBar.append(h('div', null, 'Ответ: ' + reply), h('button', { class: 'ibtn', title: 'Отменить ответ (Esc)', onclick: () => { reply = null; drawReply(); } }, ico('x'))); ta.focus(); }
  chatUi.drawReply = drawReply;
  let picker = null;
  function closeMediaPicker(){if(picker){picker.dispose();picker.element.remove();picker=null}emojiB.setAttribute('aria-expanded','false')}
  chatUi.closeMediaPicker=closeMediaPicker;
  function toggleMediaPicker(){
    if(picker){closeMediaPicker();return}
    if(editing){toast('Завершите редактирование сообщения');return}
    picker=mediaPicker({client:c,native,confirmBox,toast,onClose:closeMediaPicker,
      onEmoji:e=>{const {selectionStart:from,selectionEnd:to}=ta;ta.setRangeText(e,from,to,'end');ta.dispatchEvent(new Event('input'));ta.focus()},
      onMedia:async art=>{if(chatUi?.peer!==peer||editing){toast('Завершите редактирование сообщения');return false}
        const ok=await c.sendAttachment(peer,art,{reply});if(ok!==false&&chatUi?.peer===peer){reply=null;drawReply();chatUi.stick=true}return ok},
      onKlipy:ref=>{if(chatUi?.peer!==peer||editing)return;c.sendMessage(peer,ref,{reply});reply=null;drawReply();chatUi.stick=true}});
    botStack.append(picker.element);emojiB.setAttribute('aria-expanded','true');
  }
  botStack.addEventListener('keydown',e=>{if(e.key==='Escape'&&picker&&!e.defaultPrevented){e.stopPropagation();e.preventDefault();if(!picker.back())closeMediaPicker()}});

  function sendLater(e) {
    const t = ta.value.trim(); if (!t || editing) { toast('Сначала напишите сообщение'); return; }
    const r = (e.currentTarget || sendB).getBoundingClientRect();
    menu({doc:ta.ownerDocument, clientX: r.left - 120, clientY: r.top - 8, above: true }, whenItems('Отправить позже', sendOpts(), (when) => {
      scheduleSend(peer, ta.value.trim(), when); if (c.state.chats[peer]) delete c.state.chats[peer].draft; ta.value = ''; autosize(); reply = null; drawReply(); updateHeader();
    }));
  }
  async function send() {
    if (rec) { stopRec(true); return; }
    const t = ta.value.trim(); if (!t) return;
    if (editing) { const e = editing; editing = null; c.editMessage(peer, e, t); ta.value = ''; autosize(); drawReply(); closeMediaPicker(); return; }
    c.sendMessage(peer, t, { reply }); if (c.state.chats[peer]) delete c.state.chats[peer].draft; ta.value = ''; autosize(); reply = null; drawReply(); chatUi.stick = true; closeMediaPicker();
  }
  setTimeout(() => ta.focus(), 30);
  updateHeader(); renderMessages();
}
function updateHeader() {
  if (!chatUi) return;
  const peer = chatUi.peer, c = ctx.client, self = peer === c.me;
  {
    const pm = c.state.chats[peer]?.pinMsg, pmsg = pm && c.state.messages[peer]?.find((x) => x.id === pm);
    clear(chatUi.pinBar);
    chatUi.pinBar.style.display = pmsg ? 'flex' : 'none';
    if (pmsg) chatUi.pinBar.append(
      h('div', { class: 'grow', onclick: () => { const e = chatUi.els.get(pmsg.id)?.el; if (e) e.scrollIntoView({ block: 'center', behavior: 'smooth' }); } }, h('b', null, '📌 Закреплённое сообщение'), h('div', { class: 'ptxt' }, (parseReference(pmsg.text)?'GIF':locationLabel(pmsg.text) || preview(pmsg)).slice(0, 120))),
      h('button', { class: 'ibtn', title: 'Открепить', onclick: () => c.pinMessage(peer, pmsg.id, false) }, ico('x')));
  }
  const group = isGroupId(peer);
  const typing = c.typing.has(peer), online = c.online.has(peer);
  const sub = group ? (typing ? (c.typing.get(peer).who || 'Кто-то') + ' печатает…' : (c.state.chats[peer]?.members?.length || 0) + ' участн.') : self ? 'заметки для себя' : typing ? 'печатает…' : online ? 'в сети' : '';
  const active=chatUi.hdr.ownerDocument.activeElement;
  const priorHeader=chatUi.hdr.contains(active)?(active.title||active.getAttribute('aria-label')):null;
  clear(chatUi.hdr).append(...[h('button',{class:'ibtn narrow-back',title:detached?'Вернуть чат':'К списку чатов',onclick:()=>detached?detached.redock():openChat(null)},ico('back')),avatar(peer, c.nameOf(peer), 40, online && !self && !group), h('div', { class: 'grow t', role:'button',tabIndex:0,'aria-label':'Профиль: '+c.nameOf(peer),onkeydown:keyboardClick,onclick: () => info(peer) }, h('b', null, c.nameOf(peer)), h('small', { class: typing || (online && !group) ? 'on' : '' }, sub)),
    !self && !group && h('button', { class: 'ibtn', title: 'Аудиозвонок', disabled: ctx.calls.busy, onclick: () => ctx.calls.startCall(peer, false) }, ico('phone')),
    !self && !group && h('button', { class: 'ibtn', title: 'Видеозвонок', disabled: ctx.calls.busy, onclick: () => ctx.calls.startCall(peer, true) }, ico('video')),
    countFor(peer) > 0 && h('button', { class: 'ibtn wide', title: 'Отложенные и напоминания', onclick: () => openLaterList(peer) }, ico('clock'), h('span', null, String(countFor(peer)))),
    h('button', { class: 'ibtn', title: 'Информация', onclick: () => info(peer) }, ico('info'))].filter(Boolean));
  if(priorHeader)[...chatUi.hdr.querySelectorAll('button,[role=button]')].find(x=>(x.title||x.getAttribute('aria-label'))===priorHeader)?.focus({preventScroll:true});
}

// --- сообщения ---
const sigOf = (m) => [m.status, m.text, m.edited ? 1 : 0, JSON.stringify(m.reacts || ''), m.att?.extra, m.att?.has, m.att?.data ? 1 : 0, m.att?.remoteSha256, m.att?.storageId, m.att?.size, m.att?.mime, m.deliveryError, m.syncError, m.legacyUnconfirmed, m.reply, m.from, chatUi?.q,parseReference(m.text)?!!ctx.client.state.settings.klipyAllowed:''].join('|');
function renderMessages() {
  if (!chatUi) return;
  const peer = chatUi.peer, list = ctx.client.state.messages[peer] || [];
  const box = chatUi.msgs, els = chatUi.els, keep = new Set();
  let prevDay = '', order = [];
  const win = list.slice(-300);
  if (list.length > win.length && !chatUi.more) order.push({ key: 'more', make: () => h('button', { class: 'btn', style: { alignSelf: 'center' }, onclick: () => { chatUi.more = true; chatUi.win = true; renderMessages(); } }, 'Показать раннюю историю') });
  for (const m of (chatUi.more ? list : win)) {
    const d = new Date(m.time).toDateString();
    if (d !== prevDay) { prevDay = d; order.push({ key: 'd' + d, sig: d, make: () => h('div', { class: 'day' }, fmtDay(m.time)) }); }
    order.push({ key: m.id, sig: sigOf(m), make: () => msgEl(m, peer) });
  }
  let anchor = null;
  for (const o of order) {
    keep.add(o.key);
    let e = els.get(o.key);
    if (!e || e.sig !== o.sig) { const n = o.make(); if (e) { disposeMediaWithin(e.el); e.el.replaceWith(n); } e = { el: n, sig: o.sig }; els.set(o.key, e); if (!n.isConnected) { if (anchor) anchor.after(n); else box.prepend(n); } }
    else if (anchor ? anchor.nextSibling !== e.el : box.firstChild !== e.el) { if (anchor) anchor.after(e.el); else box.prepend(e.el); }
    anchor = e.el;
  }
  for (const [k, e] of els) if (!keep.has(k)) { disposeMediaWithin(e.el); e.el.remove(); els.delete(k); }
  paintSelection();
  if (chatUi.stick) box.scrollTop = box.scrollHeight;
}
const STATUS = { sending: '⏳', sent: '✓', delivered: '✓✓', failed: '❗' };
function msgEl(m, peer) {
  const c = ctx.client, a = m.att, gifRef = parseReference(m.text); const body = [];
  if (!m.fromMe && m.from) body.push(h('div', { class: 'who', style: { color: avatarColor(m.from) } }, c.nameOf(m.from) + (c.state.chats[chatUi.peer]?.tags?.[m.from] ? ' · ' + c.state.chats[chatUi.peer].tags[m.from] : '')));
  if (m.reply) body.push(h('div', { class: 'quote' }, m.reply));
  const point=parseLocation(m.text);
  if(point)body.push(locationCard(point,a?.kind==='photo'?attEl(m,peer):null));
  else{
    if(a)body.push(attEl(m,peer));
    if(gifRef)body.push(klipyCard(gifRef,klipySession(c,native,confirmBox,toast)));
    else if(m.text){const motion=emojiClusterCount(m.text);body.push(h('div',{class:'txt'+(motion?' bag-live-emoji'+(animateEmojiMessage(peer+':'+m.id)?' bag-emoji-motion':''):'')},hlNodes(linkify(m.text,openUrl),chatUi?.q)));}
  }
  const rx = Object.values(m.reacts || {});
  if (rx.length) { const cnt = {}; rx.forEach((e) => { cnt[e] = (cnt[e] || 0) + 1; }); body.push(h('div', { class: 'reacts' }, Object.entries(cnt).map(([e, n]) => h('span', { class: 'rx' + (m.reacts[ctx.client.me] === e ? ' mine' : ''), onclick: () => ctx.client.react(peer, m.id, e) }, n > 1 ? e + ' ' + n : e)))); }
  const st = m.fromMe ? h('span', { class: 'st ' + m.status, title: m.status === 'failed' ? 'Не отправлено — нажмите, чтобы повторить'+(m.deliveryError?' ('+m.deliveryError+')':'') : m.syncError?'Не синхронизировано с другими устройствами':m.legacyUnconfirmed?'Отправлено без подтверждения сервером':m.status==='sending'?'Ожидается принятие сервером':' ', onclick: m.status === 'failed' ? () => retry(peer, m) : null }, STATUS[m.status] || '') : null;
  const canEdit = m.fromMe && m.text && !a && !point && !gifRef && m.status !== 'failed' && m.status !== 'sending';
  const el = h('div', { class: 'msg' + (m.fromMe ? ' me' : '') + (canEdit ? ' editable' : ''), title: canEdit ? 'Нажмите, чтобы изменить' : '', onclick: (e) => {
    // нажатие на своё текстовое сообщение — правка (ссылки и выделение текста не трогаем)
    if (!canEdit || e.target.closest('a') || String(e.target.ownerDocument.getSelection()).length) return;
    editing = m.id; reply = null; chatUi.ta.value = m.text; chatUi.drawReply();
  }, oncontextmenu: (e) => { e.preventDefault(); menu(e, [
    m.status !== 'failed' && m.status !== 'sending' && ['👍 ❤️ 😂 😮 😢 🙏', (e) => c.react(peer, m.id, e), 'rxrow'],
    m.status !== 'failed' && m.status !== 'sending' && [c.state.chats[peer]?.pinMsg === m.id ? 'Открепить' : 'Закрепить', () => c.pinMessage(peer, m.id, c.state.chats[peer]?.pinMsg !== m.id)],
    ['Выбрать', () => toggleSelected(m.id)],
    forwardable(m) && ['Переслать…', () => forwardMessages(peer,[m])],
    ['Ответить', () => { reply = ((gifRef?'GIF':locationLabel(m.text) || preview(m))).slice(0, 120); chatUi.drawReply(); }],
    m.status !== 'failed' && m.status !== 'sending' && ['Напомнить…', () => menu(e, whenItems('Напомнить о сообщении', remindOpts(), (when) => { addReminder(peer, m.id, (gifRef?'GIF':locationLabel(m.text) || preview(m)), when); updateHeader(); }))],
    gifRef && ['Пожаловаться на GIF', () => klipySession(c,native,confirmBox,toast).report(gifRef)],
    m.text && !point && !gifRef && ['Копировать', () => navigator.clipboard.writeText(m.text)],
    a && ['photo', 'file', 'music', 'voice', 'vnote'].includes(a.kind) && ['Сохранить как…', () => saveAtt(m,peer)],
    m.fromMe && m.status === 'failed' && ['Повторить отправку', () => retry(peer, m)],
    canEdit && ['Изменить', () => { editing = m.id; reply = null; chatUi.ta.value = m.text; chatUi.drawReply(); }],
    ['Удалить у меня', () => deleteMessages(peer,[m],false), 'dng'],
    deletableForAll(m) && ['Удалить у всех', () => deleteMessages(peer,[m],true), 'dng']]); } }, body, h('div', { class: 'foot' }, m.edited && h('span', null, 'изм.'), fmtClock(m.time), st));
  el.dataset.mid = m.id;
  el.addEventListener('click', e => { if(chatUi?.peer===peer && chatUi.selected.size){e.preventDefault();e.stopImmediatePropagation();toggleSelected(m.id);} },true);
  return el;
}
function chosenMessages(){if(!chatUi)return [];return (ctx.client.state.messages[chatUi.peer]||[]).filter(m=>chatUi.selected.has(m.id));}
function toggleSelected(id){if(!chatUi)return;const set=chatUi.selected;if(set.has(id))set.delete(id);else set.add(id);paintSelection();}
function clearSelection(peer){if(chatUi?.peer===peer){chatUi.selected.clear();paintSelection();}}
function paintSelection(){
 if(!chatUi)return;const bar=chatUi.selectionBar,list=chosenMessages(),peer=chatUi.peer;
 chatUi.selected=new Set(list.map(m=>m.id));
 for(const {el} of chatUi.els.values())if(el.classList.contains('msg')){const selected=chatUi.selected.has(el.dataset.mid);el.classList.toggle('rich-selected',selected);el.classList.toggle('rich-select-mode',list.length>0);if(list.length)el.setAttribute('aria-selected',String(selected));else el.removeAttribute('aria-selected');}
 clear(bar);bar.style.display=list.length?'flex':'none';if(!list.length)return;
 bar.append(h('b',null,'Выбрано: '+list.length),h('button',{class:'btn',onclick:()=>clearSelection(peer)},'Снять'),h('button',{class:'btn',disabled:!list.every(forwardable),onclick:()=>forwardMessages(peer,list)},'Переслать'),h('button',{class:'btn danger',onclick:()=>deleteMessages(peer,list,false)},'Удалить у меня'));
 if(list.every(deletableForAll))bar.append(h('button',{class:'btn danger',onclick:()=>deleteMessages(peer,list,true)},'Удалить у всех'));
}
async function deleteMessages(peer,list,all){
 const c=ctx.client,ids=new Set(list.map(m=>m.id));
 if(!ids.size||all&&!list.every(deletableForAll))return;
 if(!await confirmBox(all?'Удалить у всех?':'Удалить у меня?',all?'Ваши выбранные сообщения будут удалены у участников чата.':'Выбранные сообщения будут удалены только на этом устройстве.',all?'Удалить у всех':'Удалить у меня',true))return;
 if(ctx.client!==c)return;const fresh=(c.state.messages[peer]||[]).filter(m=>ids.has(m.id));
 if(all&&(fresh.length!==ids.size||!fresh.every(deletableForAll))){toast('Выбор изменился, повторите удаление');return;}
 for(const m of fresh)if(all)await c.deleteForEveryone(peer,m.id);else c.deleteMessage(peer,m.id);
 clearSelection(peer);
}
function forwardMessages(peer,list){
 const c=ctx.client;if(!list.length||!list.every(forwardable))return;
 const ids=[...new Set([c.me,...Object.keys(c.state.chats),...c.state.contacts.map(x=>x.id)])];
 const sel=h('select',{class:'inp'},ids.map(id=>h('option',{value:id},id===c.me?'⭐ Избранное':c.nameOf(id))));
 let busy=false;
 modal('Переслать сообщений: '+list.length,sel,{buttons:[{label:'Отмена'},{label:'Переслать',cls:'primary',onclick:async()=>{
  if(busy)return false;busy=true;
  try{
   const destination=sel.value,prepared=[];
   if(ctx.client!==c||!ids.includes(destination))return false;
   const fresh=(c.state.messages[peer]||[]).filter(m=>list.some(x=>x.id===m.id));
   if(fresh.length!==list.length||!fresh.every(forwardable)){toast('Выбор изменился');return false;}
   for(const m of fresh){
    const att=m.att?{...m.att}:null;
    const file=att&&['photo','file','music','voice','vnote'].includes(att.kind);
    let blob=null;if(file){blob=await c.attachmentBlob(peer,m.id);if(!blob){toast('Файл недоступен. Сначала скачайте его. Ничего не переслано');return false;}}
    if(prepared.reduce((sum,x)=>sum+(x.blob?.size||0),0)+(blob?.size||0)>FILE_LIMIT){toast('Перешлите файлы несколькими партиями');return false;}
    const gifRef=parseReference(m.text);
    if(gifRef){const kl=klipySession(c,native,confirmBox,toast);if(!kl.allowed&&!await kl.ask())return false;const shared=await kl.request({op:'share',slug:gifRef.slug,q:''});if(!shared?.ok||!shared.data){toast('Не удалось переслать GIF');return false;}}
    if(att?.kind==='event'){try{const o=JSON.parse(att.extra);o.rsvp={};att.extra=JSON.stringify(o);}catch{}}
    if(att?.kind==='poll')att.extra=resetPoll(att.extra);
    prepared.push({text:m.text,att,blob});
   }
   if(ctx.client!==c)return false;
   let n=0;for(const m of prepared){try{const sent=m.blob?await c.sendAttachment(destination,{kind:m.att.kind,name:m.att.name,mime:m.att.mime,blob:m.blob},{text:m.text,reply:'↪ Переслано'}):c.sendMessage(destination,m.text,{reply:'↪ Переслано',att:m.att});if(!sent)break;n++;}catch{break;}}
   toast(n===prepared.length?'Переслано: '+n:'Поставлено в очередь: '+n+' из '+prepared.length);clearSelection(peer);return true;
  }finally{busy=false;}
 }}]});
}
async function retry(peer,m){ctx.client.retry(peer,m.id);}
async function attBlob(m, peer=chatUi?.peer) {
  return peer ? readLocalAttachment(peer,m.id) : null;
}
// «Aa Расшифровать» под голосовым: текст хранится вместе с сообщением (m.stt), только на этом компьютере
const sttBusy = new Set();
function sttEl(m,peer) {
  const box = h('div', { class: 'stt' });
  const draw = () => {
    clear(box);
    if (m.stt) { box.append(h('div', { class: 'stt-t sel' }, m.stt), h('a', { class: 'stt-a', onclick: () => { delete m.stt; ctx.client.changed(); draw(); } }, 'Скрыть расшифровку')); return; }
    if (sttBusy.has(m.id)) { box.append(h('div', { class: 'hint stt-w' }, 'Расшифровываю…')); return; }
    box.append(h('a', { class: 'stt-a stt-go', onclick: () => go() }, 'Aa Расшифровать'));
  };
  const go = async () => {
    if (!(await ctx.stt.has())) {
      const ok = await new Promise((res) => {
        let fin = false; const done = (v) => { if (!fin) { fin = true; res(v); } };
        modal('Расшифровка голосовых', h('div', null, 'Текст распознаётся на этом компьютере, звук никуда не отправляется. Один раз нужно скачать языковую модель (около 45 МБ). Скачать сейчас?'),
          { onClose: () => done(false), buttons: [{ label: 'Отмена' }, { label: 'Скачать и расшифровать', cls: 'primary', onclick: () => done(true) }] });
      });
      if (!ok) return;
    }
    sttBusy.add(m.id); draw();
    const off = native.onSttProgress((p) => { const w = box.querySelector('.stt-w'); if (w && p >= 0) w.textContent = 'Скачиваю модель: ' + p + '%'; });
    try {
      const b = await attBlob(m,peer); if (!b) throw new Error('файл недоступен');
      m.stt = await ctx.stt.transcribe(b); ctx.client.changed();
    } catch (e) { toast('Не удалось расшифровать: ' + (e.message || e), 6000); }
    finally { off?.(); sttBusy.delete(m.id); draw(); }
  };
  draw(); return box;
}
async function saveAtt(m,peer=chatUi?.peer) { if(peer) await saveLocalAttachment(peer,m.id); }
function attEl(m,peer=chatUi?.peer) {
  const a = m.att, c = ctx.client;
  if(declaredMediaKind(a))return renderMediaBubble(peer,m);
  switch (a.kind) {
    case 'photo': case 'vnote': case 'file': return renderFileCard(peer,m);
    case 'voice': case 'music': {
      if(!a.has&&!a.data)return renderFileCard(peer,m);
      const au=bindAudioAttachment(h('audio',{controls:true,preload:'none'}),peer,m);
      return h('div',null,a.kind==='music'&&h('div',null,'🎵 '+(a.name||'')),au,a.kind==='voice'&&sttEl(m,peer));
    }
    case 'contact': { let o = {}; try { o = JSON.parse(a.extra); } catch {} return h('div', { class: 'contact' }, avatar(o.id || o.name || '?', o.name, 40), h('div', { class: 'grow' }, h('b', null, o.name || o.id || 'Контакт'), h('div', { class: 'hint sel' }, o.id ? 'ID: ' + o.id : o.phone || '')), o.id && o.id !== c.me && h('button', { class: 'btn', onclick: async () => { c.ensureContact(o.id, o.name); c.state.chats[o.id] ||= { unread: 0, lastTime: 0 }; c.changed(); c.lookup(o.id); openChat(o.id); } }, 'Написать')); }
    case 'poll': return pollCard(m,chatUi.peer,c);
    case 'event': {
      let o; try { o = JSON.parse(a.extra); } catch { return h('div', null, 'Событие недоступно'); }
      const rs = o.rsvp || {}, mine = rs[c.me];
      const who = (k) => Object.keys(rs).filter((id) => rs[id] === k).map((id) => (id === c.me ? 'Вы' : c.nameOf(id)));
      const btn = (k, t) => { const n = who(k).length; return h('button', { class: 'fchip' + (mine === k ? ' on' : ''), onclick: () => c.rsvp(chatUi.peer, m.id, k) }, n ? `${t} ${n}` : t); };
      const yes = who('yes'), maybe = who('maybe');
      return h('div', { class: 'poll' }, h('b', null, '📅 ' + o.t), h('div', { style: { color: 'var(--accent)', margin: '2px 0' } }, fmtWhen(o.at)), o.p && h('div', { class: 'hint' }, '📍 ' + o.p),
        h('div', { class: 'folders', style: { padding: '6px 0 2px' } }, btn('yes', 'Приду'), btn('maybe', 'Возможно'), btn('no', 'Не смогу')),
        yes.length > 0 && h('div', { class: 'hint' }, 'Придут: ' + yes.join(', ')), maybe.length > 0 && h('div', { class: 'hint' }, 'Возможно: ' + maybe.join(', ')),
        o.at > Date.now() + 36e5 && h('button', { class: 'btn ic-l', style: { marginTop: '6px' }, onclick: () => addReminder(chatUi.peer, m.id, 'Через час: ' + o.t, o.at - 36e5) }, ico('clock'), 'Напомнить за час'));
    }
    default: return h('div', null, 'Вложение');
  }
}

// --- отправка файлов и голоса ---
function attachmentSendOptions(peer){
  const capturedReply=reply;
  return {peer,reply:capturedReply||'',onSent:(i)=>{
    if(ctx.openChat===peer&&chatUi){chatUi.stick=true;if(i===0&&reply===capturedReply){reply=null;chatUi.drawReply();}}
  }};
}
async function sendFileObj(files, kindHint) {
  const peer=ctx.openChat;if(!peer)return;
  if(editing||rec){toast('Завершите редактирование или запись');return;}
  const list=Array.isArray(files)?files:[files];
  return stageMediaFiles(list,{...attachmentSendOptions(peer),kindHint});
}
function openCameraMedia(kind){
  if(editing||rec){toast('Завершите редактирование или запись');return;}
  const peer=ctx.openChat;if(!peer)return;
  return captureDesktopMedia({...attachmentSendOptions(peer),kind});
}
async function toggleRec() { if (rec) stopRec(false); else startRec(); }
async function startRec() {
  const peer = ctx.openChat;
  if (ctx.calls.busy) { toast('Во время звонка запись недоступна'); return; }
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: { deviceId: ctx.prefs.mic ? { exact: ctx.prefs.mic } : undefined, echoCancellation: ctx.prefs.aec, noiseSuppression: ctx.prefs.ns, autoGainControl: ctx.prefs.agc } });
    const types = ['audio/mp4;codecs=mp4a.40.2', 'audio/webm;codecs=opus', 'audio/webm'];
    const mime = types.find((t) => MediaRecorder.isTypeSupported(t));
    const mr = new MediaRecorder(stream, mime ? { mimeType: mime, audioBitsPerSecond: 48000 } : undefined);
    const chunks = []; mr.ondataavailable = (e) => e.data.size && chunks.push(e.data);
    rec = { mr, stream, peer, chunks, t0: Date.now(), mime: mr.mimeType || mime || 'audio/webm', cancel: false };
    mr.start(500);
    rec.tick = setInterval(() => { const s = Math.floor((Date.now() - rec.t0) / 1000); if (rec.lbl) rec.lbl.textContent = `Запись ${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; if (s >= 180) stopRec(true); }, 500);
    rec.lbl = h('span', null, 'Запись 0:00');
    rec.ui = h('div', { class: 'rec' }, h('i'), rec.lbl, h('span', { class: 'hint', style: { marginLeft: 'auto' } }, 'Нажмите ➤, чтобы отправить'), h('button', { class: 'btn', onclick: () => stopRec(false) }, 'Отмена'));
    chatUi.ta.style.display = 'none'; chatUi.comp.insertBefore(rec.ui, chatUi.micB);
  } catch { toast('Микрофон недоступен. Проверьте разрешения Windows'); }
}
function stopRec(sendIt) {
  const r = rec; if (!r) return; rec = null; clearInterval(r.tick);
  r.mr.onstop = async () => {
    r.stream.getTracks().forEach((t) => t.stop());
    if (!sendIt || Date.now() - r.t0 < 700) { if (sendIt) toast('Слишком короткая запись'); return; }
    const blob = new Blob(r.chunks, { type: r.mime.split(';')[0] });
    if (blob.size > FILE_LIMIT) { toast('Запись слишком большая'); return; }
    const mp4 = r.mime.startsWith('audio/mp4');
    try{await ctx.client.sendAttachment(r.peer,{kind:'voice',name:mp4?'voice.m4a':'voice.webm',mime:mp4?'audio/mp4':'audio/webm',blob},{text:'',reply:''});}
    catch(e){toast('Не удалось отправить запись: '+String(e?.message||e));return;}
    if (chatUi) chatUi.stick = true;
  };
  try { r.mr.stop(); } catch {}
  r.ui?.remove(); if (chatUi) chatUi.ta.style.display = '';
}

// --- входящие ---
function onIncoming(from, msg, reading) {
  const c = ctx.client, s = c.state.settings;
  if (reading || !s.notify) return;
  native.notify({ title: c.nameOf(from), body: s.preview ? preview(msg) : 'Новое сообщение', chat: from });   // в группе preview уже содержит имя автора
  native.attention(true);
}

// --- подсветка и поиск в чате ---
function hlNodes(nodes, q) {
  if (!q) return nodes;
  return nodes.flatMap((n) => typeof n !== 'string' ? [n] : splitHits(n, q).map((p) => p.hit ? h('mark', null, p.t) : p.t));
}
function toggleSearch(on, filter = 'all') {
  if (!chatUi) return;
  chatUi.sbar.style.display = on ? 'flex' : 'none';
  if (on) { chatUi.filter = filter; chatUi.ssel.value = filter; chatUi.sinp.focus(); chatUi.sinp.select(); runSearch(); }
  else { chatUi.q = ''; chatUi.hits = []; chatUi.sinp.value = ''; chatUi.scount.textContent = ''; renderMessages(); chatUi.ta.focus(); }
}
function runSearch() {
  const c = ctx.client, q = chatUi.sinp.value.trim(), f = chatUi.filter;
  const list = c.state.messages[chatUi.peer] || [];
  const day = f === 'all' ? parseDay(q) : null;
  chatUi.q = day ? '' : q;
  if (day) {
    const m = list.find((x) => x.time >= day);
    chatUi.hits = m ? [m] : []; chatUi.idx = m ? 0 : -1;
    chatUi.scount.textContent = m ? 'к дате' : 'нет сообщений';
    renderMessages(); if (m) jumpTo(m.id); return;
  }
  chatUi.hits = q || f !== 'all' ? searchChat(list, q, f) : [];
  chatUi.idx = chatUi.hits.length - 1;
  renderMessages(); showHit();
}
function showHit() {
  const n = chatUi.hits.length;
  chatUi.scount.textContent = !chatUi.sinp.value.trim() && chatUi.filter === 'all' ? '' : n ? `${chatUi.idx + 1} из ${n}` : 'не найдено';
  if (n) jumpTo(chatUi.hits[chatUi.idx].id);
}
function stepHit(d) { const n = chatUi?.hits.length; if (!n) return; chatUi.idx = (chatUi.idx + d + n) % n; showHit(); }
function jumpTo(id) {
  if (!chatUi) return;
  const list = ctx.client.state.messages[chatUi.peer] || [], i = list.findIndex((m) => m.id === id);
  if (i < 0) return;
  if (i < list.length - 300) chatUi.more = true;
  chatUi.stick = false; renderMessages();
  const e = chatUi.els.get(id)?.el; if (!e) return;
  e.scrollIntoView({ block: 'center' }); e.classList.add('flash'); setTimeout(() => e.classList.remove('flash'), 1800);
}

// --- горячие клавиши ---
function chatKeys(e) {
  const doc=e.currentTarget?.nodeType===9?e.currentTarget:document;
  if (!ctx.client || doc.querySelector('.ov, .social-dialog[open],dialog[open],.bag-media-overlay')) return;
  const localChat=chatUi&&ui.chat.ownerDocument===doc;
  const ctrl = e.ctrlKey || e.metaKey, k = e.key.toLowerCase();
  if(doc===document&&e.altKey&&!ctrl&&!e.shiftKey&&['ArrowLeft','ArrowRight'].includes(e.key)&&document.documentElement.dataset.layout==='workspace'&&!ctx.callChat){e.preventDefault();navigateHistory(e.key==='ArrowLeft'?-1:1);}
  else if (ctrl && (k === 'f' || k === 'а') && localChat) { e.preventDefault(); toggleSearch(true); }
  else if (doc===document&&ctrl && (k === 'k' || k === 'л')) { e.preventDefault(); ui.search?.focus(); ui.search?.select(); }
  else if (doc===document&&((e.altKey && (e.key === 'ArrowDown' || e.key === 'ArrowUp')) || (ctrl && e.key === 'Tab'))) {
    e.preventDefault();
    const order = [...ui.list.children].filter((n) => n.classList.contains('chat-i')); if (!order.length) return;
    const cur = order.findIndex((n) => n.classList.contains('on')); const dir = e.key === 'ArrowUp' || e.shiftKey ? -1 : 1;
    order[(cur + dir + order.length) % order.length].click();
  } else if (e.key === 'Escape' && localChat&&chatUi.selected.size) { e.preventDefault();clearSelection(chatUi.peer); }
  else if (e.key === 'Escape' && localChat && chatUi.sbar.style.display !== 'none') toggleSearch(false);
  else if(e.key==='Escape'&&doc!==document&&detached){e.preventDefault();detached.redock();}
  else if (e.key === 'Escape' && localChat&&ctx.openChat && !document.querySelector('.call:not(.min)')) openChat(null);
}
window.addEventListener('keydown',chatKeys);

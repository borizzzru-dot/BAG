import { uiDocument,onUiDocumentClose } from './detached-chat.js';
import { h, clear, avatar, fmtLastSeen, fmtSize } from './util.js';
import { renderProfile, renderStoryPrivacy } from './social-ui.js';
import { ico } from './icons.js';
import { CallManager } from '../core/call.js';
import { SHARE_PROFILES } from '../core/call-policy.js';
import { distinctOutputRoutes } from '../core/endpoint-route.js';
import { FILTERS, searchChat } from './search.js';
import { ctx, savePrefs, applyTheme, toast, errText, open } from './ctx.js';
import { glassSettings } from './glass-settings.js';
import { LAYOUTS, normalizeLayout, SETTINGS_GROUPS, settingsQueryMatches, normalizeMessageSize, normalizeDensity } from './workspace-style.js';
import { designPalette } from './glass-design.js';
import { updatePanel } from './update-ui.js';

let modalCounter=0;
export function modal(title, body, { cls = '', buttons = [], onClose } = {}) {
  const doc=uiDocument(),prior=doc.activeElement,heading='bag-dialog-'+(++modalCounter);let closed=false,off=()=>{};
  const top=()=>[...doc.querySelectorAll('.ov')].at(-1)===ov;
  const focusables=()=>[...ov.querySelectorAll('button:not(:disabled),input:not(:disabled):not([type=hidden]):not([type=file]),textarea:not(:disabled),select:not(:disabled),a[href],[tabindex]:not([tabindex="-1"])')].filter(x=>x.getClientRects().length&&doc.defaultView.getComputedStyle(x).visibility!=='hidden');
  const close = () => { if(closed)return;closed=true;off();const wasTop=top();ov.remove();doc.removeEventListener('keydown', esc, true);onClose?.();if(wasTop&&prior?.isConnected)prior.focus({preventScroll:true}); };
  const esc = (e) => { if(!top()||doc.querySelector('.social-dialog[open]'))return;if(e.key==='Escape'){e.preventDefault();e.stopImmediatePropagation();close();}else if(e.key==='Tab'){const a=focusables();const first=a[0],last=a.at(-1);if(!first){e.preventDefault();return;}if(e.shiftKey&&(doc.activeElement===first||!ov.contains(doc.activeElement))){e.preventDefault();last.focus();}else if(!e.shiftKey&&(doc.activeElement===last||!ov.contains(doc.activeElement))){e.preventDefault();first.focus();}} };
  const f = buttons.length ? h('div', { class: 'dlg-f' }, buttons.map((b) => h('button', { class: 'btn ' + (b.cls || ''), onclick: async () => { if ((await b.onclick?.(close)) !== false && !b.keep) close(); } }, b.label))) : null;
  const ov = h('div', { class: 'ov', onmousedown: (e) => { if (e.target === ov) close(); } },
    h('div', { class: 'dlg ' + cls, role:'dialog', 'aria-modal':'true','aria-labelledby':heading }, h('div', { class: 'dlg-h' }, h('h2', {id:heading}, title), h('button', { class: 'ibtn', onclick: close, title: 'Закрыть' }, ico('x'))), h('div', { class: 'dlg-b' }, body), f));
  off=onUiDocumentClose(doc,close);doc.body.append(ov);doc.addEventListener('keydown', esc, true);queueMicrotask(()=>{if(top()&&!ov.contains(doc.activeElement))focusables()[0]?.focus({preventScroll:true});});
  return { close, el: ov };
}
export const confirmBox = (title, text, okLabel = 'Да', danger = false) => new Promise((res) => {
  let done = false; const fin = (v) => { if (!done) { done = true; res(v); } };
  modal(title, h('p', null, text), { cls: 'sm', onClose: () => fin(false), buttons: [{ label: 'Отмена' }, { label: okLabel, cls: danger ? 'danger' : 'primary', onclick: () => fin(true) }] });
});
const sw = (checked, onchange) => h('label', { class: 'sw' }, h('input', { type: 'checkbox', checked, onchange: (e) => onchange(e.target.checked) }), h('i'));
const setrow = (title, sub, control) => {control?.querySelector('input[type=checkbox]')?.setAttribute('aria-label',title);return h('div', { class: 'setrow' }, h('div', null, title, sub && h('small', null, sub)), control);};

async function deviceLists() {
  let list = [];
  try { list=await navigator.mediaDevices?.enumerateDevices()||[]; } catch {}
  // Device names may be hidden until permission; don't open a microphone
  // solely to fill a settings list. The user can explicitly test it below.
  const by = (k) => list.filter((d) => d.kind === k && d.deviceId && d.deviceId !== 'default' && d.deviceId !== 'communications');
  return { mic: by('audioinput'), cam: by('videoinput'), spk: by('audiooutput') };
}
function devSelect(label, items, key, onchange) {
  const sel=h('select',{class:'inp','aria-label':label,onchange:e=>{ctx.prefs[key]=e.target.value;savePrefs();onchange?.(e.target.value);}});
  const field=h('label',{class:'field'},h('span',null,label),sel);
  field.refreshOptions=list=>{
    const stored=ctx.prefs[key]||'';
    const aliases=key==='cam'?['']:['','default'];
    const missing=stored&&!aliases.includes(stored)&&!list.some(d=>d.deviceId===stored);
    sel.replaceChildren(h('option',{value:''},key==='cam'?'По умолчанию (системное)':'Автоматически (гарнитура)'),
      ...(key==='cam'?[]:[h('option',{value:'default'},'Системное по умолчанию')]),
      ...list.map((d,i)=>h('option',{value:d.deviceId},d.label||`${label} ${i+1}`)),
      ...(missing?[h('option',{value:stored},'Выбранное устройство недоступно')]:[]));
    sel.value=missing||[...sel.options].some(o=>o.value===stored)?stored:'';
  };
  field.refreshOptions(items);return field;
}

export async function openSettings(tab = 'profile') {
  const c = ctx.client, st = c.state;
  const pane = h('div', { class: 'pane' });
  const tabs = [
    ['profile','Профиль','аватар имя аккаунт'],
    ['devices','Устройства','код подключение синхронизация'],
    ['calls','Звонки','автоответ запись шифрование контакты'],
    ['video','Видеозвонки','видео камера стриминг трансляция показ экрана качество'],
    ['audio','Аудиозвонки','голос звук микрофон динамики наушники шумоподавление эхо'],
    ['notify','Уведомления','автозапуск трей сообщения'],
    ['privacy','Приватность','конфиденциальность безопасность онлайн история'],
    ['diag','Диагностика','журнал ошибки отчёт'],
    ['look','Оформление','стиль тема интерфейс цвет стекло'],
    ['about','О программе','версия обновление лицензии выход'],
  ];
  const nav = h('nav',{'aria-label':'Разделы настроек'});
  const search=h('input',{type:'search',class:'inp settings-search',placeholder:'Поиск настроек','aria-label':'Поиск настроек'});
  const noResults=h('div',{class:'settings-no-results',hidden:true},'Нет подходящих разделов');noResults.hidden=true;
  const groups=[];
  let cleanups=[],generation=0,closed=false,m,observer;
  const disposePane=()=>{generation++;const pending=cleanups;cleanups=[];for(const f of pending)try{f();}catch{}};
  const show = async (t) => {
    if(closed||!m?.el.isConnected)return;
    if(!panes[t])t='profile';
    disposePane();const id=generation;
    const active=()=>!closed&&id===generation&&m.el.isConnected;
    const reg=f=>{if(typeof f!=='function')return;if(active())cleanups.push(f);else try{f();}catch{}};
    for(const b of nav.querySelectorAll('button[data-t]')){b.classList.toggle('on',b.dataset.t===t);b.setAttribute('aria-current',b.dataset.t===t?'page':'false');}
    const label=tabs.find(x=>x[0]===t)?.[1]||'';
    m.el.querySelector('.dlg-h h2').textContent=document.documentElement.dataset.layout==='workspace'?'Настройки / '+label:'Настройки';
    const page=h('div',{class:'settings-page',dataset:{settingsPage:t}});
    clear(pane).append(page);pane.scrollTop=0;
    // Each async section owns its own detached page and cleanup list, so slow
    // enumeration/diagnostics cannot append to a newer tab or leak media.
    try{await panes[t](page,reg,active);}catch{if(active())page.append(h('p',{class:'err'},'Не удалось загрузить настройки. Откройте раздел ещё раз.'));}
  };
  nav.append(search);
  for(const section of SETTINGS_GROUPS){
    const heading=h('div',{class:'settings-group'},section.label),buttons=[];
    nav.append(heading);
    for(const k of section.tabs){const entry=tabs.find(x=>x[0]===k);if(!entry)continue;
      const b=h('button',{dataset:{t:k},onclick:()=>show(k)},entry[1]);buttons.push({entry,b});nav.append(b);
    }
    groups.push({heading,buttons});
  }
  nav.append(noResults);
  const filter=()=>{
    const q=search.value;let count=0;
    for(const group of groups){let found=0;
      for(const {entry,b} of group.buttons){const yes=settingsQueryMatches(q,entry[1],entry[2]+' '+group.heading.textContent);b.hidden=!yes;if(yes){found++;count++;}}
      group.heading.hidden=!found;
    }
    noResults.hidden=!!count;
  };
  search.addEventListener('input',filter);
  search.addEventListener('keydown',e=>{if(e.key==='Enter'){const first=nav.querySelector('button[data-t]:not([hidden])');if(first){e.preventDefault();first.click();first.focus();}}});
  const onLayout=()=>{
    if(document.documentElement.dataset.layout!=='workspace'){search.value='';filter();m?.el.querySelector('.dlg-h h2')?.replaceChildren('Настройки');}
    else {const current=nav.querySelector('button.on')?.textContent;if(current)m?.el.querySelector('.dlg-h h2')?.replaceChildren('Настройки / '+current);}
  };
  m = modal('Настройки', h('div', { class: 'set', style: { margin: '0 -20px' } }, nav, pane), { cls: 'lg bag-settings', onClose: () => {closed=true;disposePane();observer?.disconnect();window.removeEventListener('bag-layout-change',onLayout);} });
  window.addEventListener('bag-layout-change',onLayout);
  observer=new MutationObserver(()=>{if(!m.el.isConnected)m.close();});
  observer.observe(m.el.parentNode,{childList:true});
  // части настроек звонков: общие, видео и звук (каждая — своя вкладка)
  const callParts = async (reg) => {
      const dev = await deviceLists();
      const isCallActive=()=>!!(ctx.calls?.busy||ctx.group?.active);
      const meter = h('i'); let stream=null,raf=0,ctxA=null,testEpoch=0,disposed=false,testBtn=null,outTest=null;
      const meterBox=h('div',{class:'meter',role:'meter','aria-label':'Уровень микрофона','aria-valuemin':0,'aria-valuemax':100,'aria-valuenow':0,style:{margin:'8px 0 4px'}},meter);
      const paintMeter=value=>{meter.style.width=value+'%';meterBox.setAttribute('aria-valuenow',String(value));};
      const stopTest=()=>{testEpoch++;cancelAnimationFrame(raf);stream?.getTracks().forEach(t=>t.stop());stream=null;try{ctxA?.close().catch(()=>{});}catch{}ctxA=null;paintMeter(0);if(testBtn){testBtn.disabled=false;testBtn.textContent='Проверить микрофон';}};
      const stopOutput=()=>{const a=outTest;outTest=null;try{a?.close().catch(()=>{});}catch{}};
      const cameraView=h('video',{class:'settings-camera-preview',muted:true,autoplay:true,playsInline:true,'aria-label':'Локальный предпросмотр камеры'});
      let cameraStream=null,cameraEpoch=0,cameraBtn=null;
      const stopCamera=()=>{cameraEpoch++;cameraStream?.getTracks().forEach(t=>t.stop());cameraStream=null;cameraView.srcObject=null;cameraView.classList.remove('active');if(cameraBtn){cameraBtn.disabled=false;cameraBtn.textContent='Проверить камеру';}};
      const stopAll=()=>{stopTest();stopOutput();stopCamera();};
      const stopDuringCall=()=>{if(isCallActive())stopAll();};
      const offCall=ctx.calls?.on('session',stopDuringCall),offGroup=ctx.group?.on('state',stopDuringCall);
      reg(()=>{disposed=true;stopAll();offCall?.();offGroup?.();});
      testBtn = h('button', { class: 'btn', onclick: async () => {
        if (stream) { stopTest(); return; }
        if(disposed)return;if(isCallActive()){toast('Проверка микрофона доступна после звонка');return;}
        const epoch=++testEpoch; testBtn.disabled=true;testBtn.textContent='Подключение…';
        let captured=null;
        try {
          captured=await navigator.mediaDevices.getUserMedia({ audio: { deviceId: ctx.prefs.mic ? { exact: ctx.prefs.mic } : undefined, echoCancellation: ctx.prefs.aec, noiseSuppression: ctx.prefs.ns, autoGainControl: ctx.prefs.agc } });
          if(disposed||epoch!==testEpoch||isCallActive())return;
          stream=captured;captured=null;ctxA=new AudioContext(); const an=ctxA.createAnalyser(); an.fftSize=512;ctxA.createMediaStreamSource(stream).connect(an);const buf=new Uint8Array(an.fftSize);
          const loop=()=>{if(disposed||epoch!==testEpoch||!stream)return;an.getByteTimeDomainData(buf);let mx=0;for(const v of buf)mx=Math.max(mx,Math.abs(v-128));paintMeter(Math.round(Math.min(100,mx/90*100)));raf=requestAnimationFrame(loop);};loop();
          testBtn.textContent='Остановить проверку';
        }catch{if(!disposed&&epoch===testEpoch){stopTest();toast('Микрофон недоступен. Проверьте разрешения Windows');}}
        finally{captured?.getTracks().forEach(t=>t.stop());if(!disposed&&epoch===testEpoch)testBtn.disabled=false;}
      } }, 'Проверить микрофон');
      const spkTest = h('button', { class: 'btn', onclick: async () => {
        if(disposed||outTest)return;if(isCallActive()){toast('Проверка динамика доступна после звонка');return;}
        let a;
        try{
          a=new AudioContext();outTest=a;
          if(ctx.prefs.spk&&a.setSinkId)await a.setSinkId(ctx.prefs.spk);
          if(disposed||outTest!==a||isCallActive())return;
          await a.resume();if(disposed||outTest!==a||isCallActive())return;
          const o=a.createOscillator(),g=a.createGain();o.frequency.value=660;g.gain.value=.15;o.connect(g).connect(a.destination);o.start();o.stop(a.currentTime+.7);
          o.onended=()=>{if(outTest===a)stopOutput();};
        }catch{if(outTest===a)stopOutput();if(!disposed)toast('Не удалось проверить динамик');}
      } }, 'Проверить динамик');
      cameraBtn=h('button',{class:'btn',onclick:async()=>{
        if(cameraStream){stopCamera();return;}
        if(disposed)return;if(isCallActive()){toast('Проверка камеры доступна после звонка');return;}
        const epoch=++cameraEpoch;cameraBtn.disabled=true;cameraBtn.textContent='Подключение…';let captured=null;
        try{
          captured=await navigator.mediaDevices.getUserMedia({video:ctx.prefs.cam?{deviceId:{exact:ctx.prefs.cam}}:true,audio:false});
          if(disposed||cameraEpoch!==epoch||isCallActive())return;
          cameraStream=captured;captured=null;cameraView.srcObject=cameraStream;cameraView.style.transform=ctx.prefs.mirror!==false?'scaleX(-1)':'none';cameraView.classList.add('active');await cameraView.play();
          if(!disposed&&cameraEpoch===epoch)cameraBtn.textContent='Остановить предпросмотр';
        }catch{if(!disposed&&cameraEpoch===epoch){stopCamera();toast('Камера недоступна. Проверьте разрешения Windows');}}
        finally{captured?.getTracks().forEach(t=>t.stop());if(!disposed&&cameraEpoch===epoch)cameraBtn.disabled=false;}
      }},'Проверить камеру');
      const live = (k) => (v) => { ctx.prefs[k] = v; savePrefs(); window.dispatchEvent(new Event('bag-prefs')); };
      const pref = (label, key, opts, num) => h('label', { class: 'field' }, h('span', null, label), h('select', { class: 'inp', onchange: (e) => live(key)(num ? Number(e.target.value) : e.target.value) },
        opts.map(([v, l]) => h('option', { value: v, selected: String(ctx.prefs[key] ?? '') === String(v) }, l))));
      const viewSel = (label, who) => h('label', { class: 'field' }, h('span', null, label), h('select', { class: 'inp', onchange: (e) => { ctx.prefs.view = { ...(ctx.prefs.view || {}), [who]: e.target.value }; savePrefs(); window.dispatchEvent(new Event('bag-prefs')); } },
        [['show', 'В окне звонка'], ['pop', 'В отдельном окне поверх приложений'], ['off', 'Скрыть']].map(([v, l]) => h('option', { value: v, selected: ((ctx.prefs.view || {})[who] || 'show') === v }, l))));
      const slider = (label, get, set, min, max, step, fmt) => { const out = h('b', null, fmt(get())); return h('label', { class: 'field' }, h('span', null, label + ': ', out), h('input', { type: 'range', min, max, step, value: get(), oninput: (e) => { set(Number(e.target.value)); out.textContent = fmt(Number(e.target.value)); } })); };
      const vfx = (k) => slider({ b: 'Яркость', c: 'Контраст', s: 'Насыщенность' }[k], () => (ctx.prefs.vfx || {})[k] ?? 100, (v) => { ctx.prefs.vfx = { ...(ctx.prefs.vfx || {}), [k]: v }; savePrefs(); window.dispatchEvent(new Event('bag-prefs')); }, 50, 160, 5, (v) => v + '%');
      const profileControls=new Map(),profileButtons=h('div',{class:'settings-profile-buttons','aria-label':'Режим обработки голоса'});
      const profileOf=()=>['aec','ns','agc'].every(k=>ctx.prefs[k]===true)?'voice':['aec','ns','agc'].every(k=>ctx.prefs[k]===false)?'studio':'custom';
      const syncProfile=()=>{for(const b of profileButtons.children)b.setAttribute('aria-pressed',String(b.dataset.profile===profileOf()));};
      const voiceSwitch=(key)=>{const el=sw(!!ctx.prefs[key],v=>{live(key)(v);syncProfile();});profileControls.set(key,el.querySelector('input'));return el;};
      for(const [key,label] of [['voice','Чистая речь'],['studio','Студия']]){
        profileButtons.append(h('button',{class:'btn',dataset:{profile:key},onclick:()=>{
          for(const [k,input] of profileControls){ctx.prefs[k]=key==='voice';input.checked=ctx.prefs[k];}savePrefs();window.dispatchEvent(new Event('bag-prefs'));syncProfile();
        }},label));
      }
      // Custom is a status label, not a misleading button. Adjust individual
      // switches to configure the three built-in WebRTC options.
      const profileHint=h('p',{class:'hint','aria-live':'polite'});
      const baseSync=syncProfile;const paintProfile=()=>{baseSync();profileHint.textContent=profileOf()==='custom'?'Пользовательская обработка: выбраны отдельные эффекты. Применится при следующем получении доступа к микрофону (обычно при новом звонке).':'Готовый профиль. Любой эффект можно настроить отдельно; обработка применяется при следующем получении доступа к микрофону (обычно при новом звонке).';};
      profileButtons.addEventListener('click',paintProfile);
      const micSelect=devSelect('Микрофон',dev.mic,'mic',v=>{stopTest();const call=ctx.group?.active?ctx.group:ctx.calls;void call?.switchMic(v).catch(()=>toast('Не удалось переключить микрофон'));});
      const spkSelect=devSelect('Динамики / наушники',dev.spk,'spk',()=>{stopOutput();window.dispatchEvent(new Event('bag-sink'));});
      const camSelect=devSelect('Камера',dev.cam,'cam',v=>{stopCamera();if(ctx.calls?.s)void ctx.calls.switchCam(v).catch(()=>toast('Не удалось переключить камеру'));});
      let routeEpoch=0;
      const refreshDevices=async()=>{const epoch=++routeEpoch;const fresh=await deviceLists();if(disposed||epoch!==routeEpoch)return;micSelect.refreshOptions(fresh.mic);spkSelect.refreshOptions(fresh.spk);camSelect.refreshOptions(fresh.cam);};
      if(!disposed){navigator.mediaDevices?.addEventListener('devicechange',refreshDevices);reg(()=>navigator.mediaDevices?.removeEventListener('devicechange',refreshDevices));}
      return {
      audio: [
        h('h3',null,'Устройства звука'),
        h('div',{class:'settings-pair'},micSelect,spkSelect),
        h('div',{class:'settings-pair'},
          slider('Громкость собеседника', () => ctx.prefs.vol ?? 100, (v) => { ctx.prefs.vol = v; savePrefs(); window.dispatchEvent(new Event('bag-prefs')); }, 0, 100, 5, (v) => v + '%'),
          slider('Громкость звука экрана собеседника', () => ctx.prefs.volSys ?? 100, (v) => { ctx.prefs.volSys = v; savePrefs(); window.dispatchEvent(new Event('bag-prefs')); }, 0, 100, 5, (v) => v + '%')),
        h('div', { class: 'row', style:{flexWrap:'wrap'} }, testBtn, spkTest), meterBox,
        h('h3', null, 'Обработка голоса'),
        profileButtons,profileHint,
        setrow('Подавление эха', 'Встроенное в Chromium (WebRTC AEC3). Снижает акустическое эхо', voiceSwitch('aec')),
        setrow('Шумоподавление', 'WebRTC Noise Suppression: клавиатура, вентилятор, фон', voiceSwitch('ns')),
        setrow('Автоусиление микрофона', 'Выравнивает громкость голоса', voiceSwitch('agc')),
        (()=>{paintProfile();for(const control of profileControls.values())control.addEventListener('change',paintProfile);return h('div',{hidden:true});})(),
        h('p', { class: 'hint' }, 'В режиме «Автоматически» BAG переключает микрофон и звук на подключённую гарнитуру и возвращает системные устройства при отключении. Ручной выбор сохраняется. Если список устройств пуст, проверьте микрофон и откройте настройки снова. Обработка голоса применяется к следующему звонку.'),
        (() => {
          const nameEl = h('small', null, ctx.prefs.ringName ? 'Файл: ' + ctx.prefs.ringName : 'Стандартная мелодия');
          const inp = h('input', { type: 'file', accept: 'audio/*', style: 'display:none', onchange: async (e) => {
            const f = e.target.files[0]; if (!f) return;
            if (f.size > 2.5 * 1024 * 1024) { toast('Файл больше 2,5 МБ — выберите короче'); return; }
            const url = await new Promise((res) => { const r = new FileReader(); r.onload = () => res(r.result); r.readAsDataURL(f); });
            if (!CallManager.setRing(url)) { toast('Не удалось сохранить файл'); return; }
            ctx.prefs.ringName = f.name; savePrefs(); nameEl.textContent = 'Файл: ' + f.name;
          } });
          return h('div', { class: 'setrow' }, h('div', null, 'Своя мелодия вызова', nameEl), h('div', { class: 'row-btns' },
            inp, h('button', { class: 'btn', onclick: () => inp.click() }, 'Выбрать файл'),
            h('button', { class: 'btn', onclick: () => ctx.calls.previewRing() }, 'Прослушать'),
            h('button', { class: 'btn', onclick: () => { CallManager.setRing(''); ctx.prefs.ringName = ''; savePrefs(); nameEl.textContent = 'Стандартная мелодия'; ctx.calls.stopPreview(); } }, 'Сбросить')));
        })(),
        h('label', { class: 'field' }, h('span', null, 'Громкость мелодии вызова'), h('input', { type: 'range', min: 0, max: 100, value: ctx.prefs.ringVol ?? 100, oninput: (e) => live('ringVol')(Number(e.target.value)) })),
        h('label', { class: 'field' }, h('span', null, 'Качество звука компьютера при показе экрана'), h('select', { class: 'inp', onchange: (e) => live('shareAudioBps')(Number(e.target.value)) }, [[64000, '64 кбит/с'], [128000, '128 кбит/с'], [192000, '192 кбит/с (по умолчанию)'], [256000, '256 кбит/с']].map(([v, l]) => h('option', { value: v, selected: Number(ctx.prefs.shareAudioBps) === v }, l)))),
        setrow('«Нажми и говори»', 'Микрофон работает, только пока удерживается пробел во время звонка', sw(!!ctx.prefs.ptt, live('ptt'))),
],
      video: [
        h('h3',null,'Камера'),
        camSelect,
        cameraBtn,cameraView,
        h('p',{class:'hint'},'Предпросмотр работает только на этом компьютере и не отправляет видео. При переходе в другую вкладку камера автоматически отключается.'),
        h('h3',null,'Вид звонка'),
        h('p', { class: 'hint' }, 'Правый щелчок мыши по видео прямо в звонке открывает те же настройки быстро: масштаб, яркость, отдельное окно поверх приложений.'),
        pref('Масштаб видео', 'fit', [['contain', 'Вписать целиком (без обрезки)'], ['cover', 'Заполнить окно (с обрезкой краёв)']]),
        setrow('Камера на весь угол обзора', 'Сбрасывать цифровое приближение камеры, чтобы кадр был полным (если камера умеет масштабирование)', sw(ctx.prefs.camWide !== false, live('camWide'))),
        setrow('Подстраивать битрейт под сеть', 'Оставляет запас для звука и других приложений; выбранный потолок сохраняется', sw(ctx.prefs.adaptiveVideo !== false, live('adaptiveVideo'))),
        pref('Если связь плохая', 'degr', [['balanced', 'Баланс чёткости и плавности'], ['maintain-resolution', 'Сохранять чёткость (реже кадры)'], ['maintain-framerate', 'Сохранять плавность (мягче картинка)']]),
        viewSel('Камера собеседника', 'remote'), viewSel('Моя камера', 'local'),
        pref('Размер моего окна', 'pipSize', [['S', 'Маленький'], ['M', 'Средний'], ['L', 'Большой']]),
        pref('Положение моего окна', 'pipCorner', [['br', 'Справа внизу'], ['bl', 'Слева внизу'], ['tr', 'Справа вверху'], ['tl', 'Слева вверху']]),
        h('h3', null, 'Изображение'), vfx('b'), vfx('c'), vfx('s'),
        h('button', { class: 'btn', onclick: () => { ctx.prefs.vfx = {}; savePrefs(); window.dispatchEvent(new Event('bag-prefs')); toast('Сброшено — откройте раздел снова'); } }, 'Сбросить яркость, контраст и насыщенность'),
        h('h3', null, 'Камера и управление'),
        h('label', { class: 'field' }, h('span', null, 'Качество камеры'), h('select', { class: 'inp', onchange: (e) => live('camRes')(e.target.value) }, [['360', '360p'], ['720', '720p'], ['1080', '1080p']].map(([v, l]) => h('option', { value: v, selected: String(ctx.prefs.camRes) === v }, l)))),
        h('label', { class: 'field' }, h('span', null, 'Кадры камеры'), h('select', { class: 'inp', onchange: (e) => live('camFps')(Number(e.target.value)) }, [15, 24, 30].map((v) => h('option', { value: v, selected: Number(ctx.prefs.camFps) === v }, v + ' к/с')))),
        setrow('Зеркало для своей камеры', 'Своё изображение отражается, как в зеркале (собеседник видит без отражения)', sw(ctx.prefs.mirror !== false, live('mirror'))),
        h('label', { class: 'field' }, h('span', null, 'Потолок битрейта камеры'), h('select', { class: 'inp', onchange: (e) => live('camBps')(Number(e.target.value)) }, [[500000, '0,5 Мбит/с (экономия)'], [1500000, '1,5 Мбит/с'], [2500000, '2,5 Мбит/с (по умолчанию)'], [4000000, '4 Мбит/с'], [6000000, '6 Мбит/с (максимум)']].map(([v, l]) => h('option', { value: v, selected: Number(ctx.prefs.camBps) === v }, l)))),
        h('h3', null, 'Показ экрана'),
        h('label',{class:'field'},h('span',null,'Режим трансляции'),h('select',{class:'inp',onchange:e=>live('shareProfile')(e.target.value)},[['custom','Мои настройки'],...Object.entries(SHARE_PROFILES).map(([k,v])=>[k,v.label])].map(([v,l])=>h('option',{value:v,selected:(ctx.prefs.shareProfile||'custom')===v},l)))),
        h('p',{class:'hint'},'Режим задаёт предел качества следующего показа. Изменение разрешения или FPS вручную включает «Мои настройки».'),
        h('label', { class: 'field' }, h('span', null, 'Качество'), h('select', { class: 'inp', onchange: (e) => (ctx.prefs.shareProfile='custom',live('shareRes')(e.target.value)) }, [['720', '720p'], ['1080', '1080p'], ['native', 'Исходное разрешение']].map(([v, l]) => h('option', { value: v, selected: ctx.prefs.shareRes === v }, l)))),
        h('label', { class: 'field' }, h('span', null, 'Частота кадров'), h('select', { class: 'inp', onchange: (e) => (ctx.prefs.shareProfile='custom',live('shareFps')(Number(e.target.value))) }, [15, 30, 60].map((v) => h('option', { value: v, selected: Number(ctx.prefs.shareFps) === v }, v + ' к/с')))),
        setrow('Передавать звук компьютера', 'Без звука звонка: Windows 11, либо Windows 10 с двумя отдельными подтверждёнными аудиовыходами', sw(ctx.prefs.shareAudio, live('shareAudio'))),
],
      general: [
        h('h3', null, 'Поведение звонков'),
        setrow('Автоответ контактам', 'Принимать входящие звонки контактов сам (камера не включается)', sw(!!ctx.prefs.autoAnswer, live('autoAnswer'))),
        setrow('Выводить окно вперёд', 'При входящем звонке показывать BAG поверх других окон', sw(ctx.prefs.front !== false, live('front'))),
        setrow('Всегда записывать разговоры', 'Запись начинается сразу после соединения и сохраняется файлом по окончании', sw(!!ctx.prefs.autoRec, live('autoRec'))),
        h('label', { class: 'field' }, h('span', null, 'Чат во время звонка'), h('select', { class: 'inp', onchange: (e) => live('callChat')(e.target.value) }, [['side', 'Сбоку (кнопка в панели звонка)'], ['off', 'Отключить']].map(([v, l]) => h('option', { value: v, selected: (ctx.prefs.callChat || 'side') === v }, l)))),
        setrow('Звонки от не-контактов', 'Выключите, чтобы принимать звонки только от людей из контактов', sw(ctx.prefs.strangers !== false, live('strangers'))),
        setrow('Записывать своё видео', 'В записи звонка своя камера показывается маленьким окном рядом с собеседником', sw(ctx.prefs.recSelf !== false, live('recSelf'))),
        h('h3', null, 'Шифрование кадров'),
        h('label', { class: 'field' }, h('span', null, 'Дополнительное шифрование видео и звука'), h('select', { class: 'inp', onchange: (e) => live('xenc')(e.target.value) }, [['auto', 'Если собеседник поддерживает (BAG для Windows)'], ['required', 'Обязательно: без него звонок не начнётся'], ['off', 'Выключено']].map(([v, l]) => h('option', { value: v, selected: (ctx.prefs.xenc || 'auto') === v }, l)))),
        h('p', { class: 'hint' }, 'Каждый кадр шифруется ключом, известным только участникам звонка (AES-256-GCM поверх обычного шифрования WebRTC). Работает между копиями BAG для Windows; Android такое шифрование пока не поддерживает.'),
],
    };
  };
  const panes = {
    async profile(p,reg) { renderProfile(p,reg); },
    async devices(p, reg, active) {
      const list = h('div'); const codeBox = h('div');
      const drawList = () => { clear(list); if (!c.devices.length) list.append(h('p', { class: 'hint' }, 'Загрузка…'));
        c.devices.forEach((d) => list.append(h('div', { class: 'dev' }, h('i', { class: 'dot2' + (d.online ? ' on' : '') }), h('div', { class: 'grow' }, h('b', null, d.name || 'Устройство', d.current ? ' (это устройство)' : ''), h('div', { class: 'hint' }, d.online ? 'в сети' : 'был(а) ' + fmtLastSeen(d.seen))),
          !d.current && h('button', { class: 'btn', onclick: async () => { if (await confirmBox('Отключить устройство?', `«${d.name}» потеряет доступ к аккаунту и выйдет из BAG.`, 'Отключить', true)) c.revokeDevice(d.id); } }, 'Отключить')))); };
      const off = c.on('devices', drawList); reg(() => { off(); stopCode(); }); c.refreshDevices(); drawList();
      let code = null, tmr = null;
      function stopCode() { clearInterval(tmr); if (code) { c.cancelLinkCode(code); code = null; } }
      const gen = h('button', { class: 'btn primary', onclick: async () => {
        gen.disabled = true; stopCode(); clear(codeBox);
        const cd = await c.createLinkCode(); gen.disabled = false;
        if(!active()){if(cd)c.cancelLinkCode(cd);return;}
        if (!cd) { codeBox.append(h('div', { class: 'err' }, 'Не удалось создать код. Проверьте соединение с сервером')); return; }
        code = cd; const left = h('span'); const until = Date.now() + 10 * 60000;
        const tick = () => { const s = Math.max(0, Math.round((until - Date.now()) / 1000)); left.textContent = `Действует ещё ${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; if (!s) { clearInterval(tmr); clear(codeBox); code = null; } };
        tick(); tmr = setInterval(tick, 1000);
        codeBox.append(h('div', { class: 'big-code' }, cd), h('div', { class: 'row' }, left, h('div', { class: 'grow' }), h('button', { class: 'btn', onclick: () => navigator.clipboard.writeText(cd).then(() => toast('Код скопирован')) }, 'Копировать'), h('button', { class: 'btn', onclick: () => { stopCode(); clear(codeBox); } }, 'Отменить')),
          h('p', { class: 'hint' }, 'На новом устройстве выберите вход по коду (на ПК — вкладка «По коду») и введите его. Код одноразовый. Он передаёт ключ шифрования, поэтому не показывайте его посторонним.'));
      } }, 'Подключить новое устройство');
      p.append(h('p', { class: 'hint' }, 'До 5 устройств на аккаунт. Сообщения и контакты видны на всех.'), list, h('div', { style: { marginTop: '14px' } }, gen), codeBox);
    },
    async calls(p, reg) {
      const P = await callParts(reg);
      p.append(h('p', { class: 'hint' }, 'Подробные параметры звонков вынесены в отдельные разделы:'),
        h('div', { class: 'row', style: { gap: '10px', margin: '6px 0 14px', flexWrap: 'wrap' } },
          h('button', { class: 'btn primary ic-l', onclick: () => show('video') }, ico('video'), 'Настройки видеозвонков'),
          h('button', { class: 'btn primary ic-l', onclick: () => show('audio') }, ico('headset'), 'Настройки аудиозвонков')),
        ...P.general);
    },
    async video(p, reg) { const P = await callParts(reg); p.append(h('h3', null, 'Видеозвонки'), ...P.video); },
    async audio(p, reg) { const P = await callParts(reg); p.append(h('h3', null, 'Аудиозвонки'), ...P.audio); },
    async notify(p) {
      const pr = await ctx.native.prefsGet();
      p.append(setrow('Уведомления о сообщениях', null, sw(st.settings.notify, (v) => { st.settings.notify = v; c.changed(); })),
        setrow('Показывать текст в уведомлениях', 'Выключите — будет только «Новое сообщение»', sw(st.settings.preview, (v) => { st.settings.preview = v; c.changed(); })),
        setrow('Сворачивать в трей при закрытии', 'Чтобы звонки и сообщения приходили, пока окно закрыто', sw(pr.closeToTray, (v) => ctx.native.prefsSet({ closeToTray: v }))),
        setrow('Запускать вместе с Windows', 'Окно откроется свёрнутым в трей', sw(pr.autostart, (v) => ctx.native.prefsSet({ autostart: v }))));
    },
    async privacy(p,reg) {
      p.append(setrow('Скрыть статус «в сети»', 'Собеседники не увидят, когда вы онлайн', sw(st.settings.hideOnline, (v) => c.setHideOnline(v))),
        setrow('Отчёты о доставке', 'Собеседник видит двойную галочку, когда сообщение доставлено', sw(st.settings.sendReceipts, (v) => { st.settings.sendReceipts = v; c.changed(); })),
        h('p', { class: 'hint' }, 'Сообщения, вложения и сигналы звонков шифруются на вашем устройстве (ECDH P-256 + AES-256-GCM); сервер видит только адресата и размер. Аудио и видео звонков идут напрямую между устройствами (или через ваш TURN-сервер) и шифруются WebRTC. Ключи не защищены прямой секретностью — как и в Android-версии. Сверяйте «номер безопасности» в карточке контакта.'),
        h('p', { class: 'hint' }, 'На обновлённом сервере недоставленные сообщения остаются в ограниченной очереди до подтверждения сохранения получателем, но не более 14 суток. Серверная копия файла доступна для скачивания до 14 суток. При заполнении очереди отправка может быть отклонена. На старом сервере сроки могут быть короче. Сервер не хранит полный архив переписки.'),
        h('p', { class: 'hint' }, 'Закрытый ключ хранится на этом компьютере в зашифрованном виде (Windows DPAPI: расшифровать может только ваша учётная запись Windows). История переписки и вложения на ПК хранятся в локальной зашифрованной базе; ключ шифрования защищён средствами Windows.'));
      renderStoryPrivacy(p,reg);
    },
    async look(p) {
      const { THEMES, buildVars, resolveTheme, ACCENT_PRESETS } = await import('./themes.js');
      const osDark = () => matchMedia('(prefers-color-scheme: dark)').matches;
      const cards = h('div', { class: 'themes' });
      const preview = (th) => {   // миниатюра в цветах темы: боковая панель, чат, пузыри
        const p=designPalette(th);const v={'--bg':p.bg,'--panel':p.panel,'--panel2':p.panel2,'--muted':p.muted,'--out1':p.outBubble,'--out2':p.outBubble,'--in':p.inBubble};
        return h('div', { class: 'tp', style: { background: v['--bg'] } },
          h('div', { class: 'tl', style: { background: v['--panel'] } }, h('i', { style: { background: v['--out2'], width: '80%' } }), h('i', { style: { background: v['--muted'], width: '60%', opacity: '.5' } }), h('i', { style: { background: v['--muted'], width: '70%', opacity: '.5' } })),
          h('div', { class: 'tr', style: { background: v['--panel2'] } }, h('i', { style: { background: v['--panel'] } }), h('i', { class: 'me', style: { background: `linear-gradient(135deg,${v['--out1']},${v['--out2']})` } })));
      };
      const draw = () => {
        clear(cards);
        const cur = ctx.prefs.theme || 'auto';
        const entries = [{ id: 'auto', name: 'Как в системе', sub: 'авто', th: resolveTheme('auto', osDark()) }, ...THEMES.map((th) => ({ id: th.id, name: th.name, sub: th.base === 'dark' ? 'тёмная' : 'светлая', th }))];
        for (const e of entries) cards.append(h('button', { class: 'tcard' + (cur === e.id ? ' on' : ''), title: e.name, onclick: () => { ctx.prefs.theme = e.id; savePrefs(); applyTheme(); draw(); } },
          preview(e.th), h('div', { class: 'tn' }, e.name, h('small', null, e.sub))));
      };
      draw();
      const acc = h('div', { class: 'accrow' });
      const drawAcc = () => {
        clear(acc);
        const cur = ctx.prefs.accent || '';
        acc.append(h('button', { class: 'sw2' + (!cur ? ' on' : ''), title: 'Цвет акцента из темы', style: { background: 'conic-gradient(#ef5350,#ffca28,#66bb6a,#42a5f5,#ab47bc,#ef5350)' }, onclick: () => { delete ctx.prefs.accent; savePrefs(); applyTheme(); drawAcc(); } }));
        for (const c of ACCENT_PRESETS) acc.append(h('button', { class: 'sw2' + (cur === c ? ' on' : ''), title: c, style: { background: c }, onclick: () => { ctx.prefs.accent = c; savePrefs(); applyTheme(); drawAcc(); } }));
        acc.append(h('input', { type: 'color', value: /^#[0-9a-f]{6}$/i.test(cur) ? cur : '#2f80ed', title: 'Свой цвет', oninput: (e) => { ctx.prefs.accent = e.target.value; savePrefs(); applyTheme(); }, onchange: () => drawAcc() }));
      };
      drawAcc();
      const layoutHint = h('p', {class:'hint bag-layout-hint','aria-live':'polite'});
      const layoutSelect = h('select', {class:'inp bag-layout-select','aria-label':'Стиль интерфейса'},
        LAYOUTS.map(item=>h('option',{value:item.id},item.label)));
      const syncLayout = () => {
        const current = LAYOUTS.find(item=>item.id===normalizeLayout(ctx.prefs.layout));
        layoutSelect.value=current.id;
        layoutHint.textContent=current.description+(current.id==='workspace'?' Палитры и акцент сохраняются; настройки стекла полностью применяются в классическом стиле.':'');
      };
      layoutSelect.addEventListener('change',()=>{
        ctx.prefs.layout=normalizeLayout(layoutSelect.value);
        savePrefs(); applyTheme(); syncLayout();
      });
      syncLayout();
      p.append(h('h3',null,'Стиль интерфейса'),
        h('label',{class:'field'},h('span',null,'Макет окон'),layoutSelect),layoutHint,
        h('h3',null,'Чтение в рабочем пространстве'),
        h('label',{class:'field'},h('span',null,'Плотность списка чатов и сообщений'),
          h('select',{class:'inp','aria-label':'Плотность чатов',onchange:e=>{ctx.prefs.chatDensity=normalizeDensity(e.target.value);savePrefs();applyTheme();}},
            h('option',{value:'comfortable',selected:normalizeDensity(ctx.prefs.chatDensity)==='comfortable'},'Комфортная'),h('option',{value:'compact',selected:normalizeDensity(ctx.prefs.chatDensity)==='compact'},'Компактная'))),
        (()=>{const out=h('b',null,normalizeMessageSize(ctx.prefs.messageSize)+' px');return h('label',{class:'field'},h('span',null,'Размер текста сообщений: ',out),h('input',{type:'range',min:12,max:20,step:1,value:normalizeMessageSize(ctx.prefs.messageSize),'aria-label':'Размер текста сообщений',oninput:e=>{ctx.prefs.messageSize=normalizeMessageSize(Number(e.target.value));out.textContent=ctx.prefs.messageSize+' px';savePrefs();applyTheme();}}));})(),
        h('p',{class:'hint'},'Размер текста и плотность здесь относятся к BAG Workspace. Классический BAG сохраняет прежнее оформление.'),
        h('h3', null, 'Тема'), cards, h('h3', null, 'Цвет акцента'), acc,
        h('p', { class: 'hint' }, 'Цвет влияет на свои сообщения, кнопки и выделение; контрастность подбирается автоматически. Окно звонка всегда тёмное.'),
        glassSettings());
    },
    async diag(p, reg) {
      const { diagLines, diagClear, dlog } = await import('./diag.js');
      const inf = await ctx.native.info();
      let shell = '', vinfo = '';
      try { shell = (await ctx.native.mainLog()).trim().split('\n').slice(-40).join('\n'); const v = await ctx.native.secretInfo(); vinfo = `Хранилище секрета: источник при запуске — ${v.source || 'нет'}; защита ОС: ${v.protectedByOs ? 'есть' : 'нет'}${v.problems?.length ? '; проблемы: ' + v.problems.join('; ') : ''}`; } catch {}
      const sys = () => [
        `BAG для Windows ${inf.version} (Electron ${inf.electron}, Chromium ${inf.chrome}${inf.portable ? ', портативная' : ''})`,
        `ОС: ${inf.platform}; язык: ${navigator.language}; экран: ${screen.width}×${screen.height} @${devicePixelRatio}`,
        `Аккаунт: ${st.profile.id}; устройство: ${c.devices.find((d) => d.current)?.name || '—'}; сервер: ${st.serverUrl}`,
        `Соединение с сервером: ${c.conn}; звонок: ${ctx.calls?.s ? ctx.calls.s.phase + ' (' + (ctx.calls.s.route || 'маршрут не определён') + ')' : 'нет'}`,
        `Настройки звонков: ${JSON.stringify(ctx.prefs)}`,
        vinfo,
      ].filter(Boolean).join('\n');
      const box = h('textarea', { class: 'inp diagbox', readOnly: true, rows: 14, spellcheck: false });
      const draw = () => { const l = diagLines(); box.value = l.length ? l.join('\n') : 'Ошибок и предупреждений пока нет.'; box.scrollTop = box.scrollHeight; };
      const status = h('p', { class: 'hint' });
      const refresh = () => { status.textContent = (c.conn === 'online' ? '● В сети' : '○ ' + c.conn) + ' · ' + (ctx.calls?.s ? 'идёт звонок' : 'звонка нет'); draw(); };
      refresh(); const tm = setInterval(refresh, 2000); reg(() => clearInterval(tm));
      p.append(h('h3', null, 'Диагностика'), status, box,
        h('div', { class: 'row', style: { marginTop: '10px' } },
          h('button', { class: 'btn primary', onclick: async () => { await navigator.clipboard.writeText('--- BAG: отчёт для поддержки ---\n' + sys() + '\n--- журнал ---\n' + diagLines().join('\n') + (shell ? '\n--- журнал оболочки ---\n' + shell : '')); toast('Отчёт скопирован — отправьте его разработчику'); } }, 'Копировать отчёт об ошибках'),
          h('button', { class: 'btn', onclick: () => { diagClear(); dlog('журнал', 'очищен'); draw(); } }, 'Очистить'),
          h('button', { class: 'btn', onclick: () => { dlog('проверка', 'тестовая запись'); draw(); } }, 'Тестовая запись')),
        h('p', { class: 'hint' }, 'В отчёт попадают версия программы, настройки звонков и последние события и ошибки. Содержимое переписки, ключи и пароли в него не входят.'));
    },
    async about(p,reg) {
      const inf = await ctx.native.info();
      const update=updatePanel({native:ctx.native,info:inf,prepare:()=>ctx.prepareUpdate?.(),busy:()=>!!ctx.calls?.busy});
      reg(update.dispose);
      p.append(h('h3', null, 'BAG для Windows ' + inf.version), h('p', { class: 'hint' }, `Electron ${inf.electron} · Chromium ${inf.chrome}${inf.portable ? ' · портативная версия' : ''}`), h('p', { class: 'hint' }, 'Сервер: ' + st.serverUrl),
        update.panel,
        h('h3', null, 'Лицензии'), h('p', { class: 'hint' }, 'Электрон и Chromium (MIT, BSD-3-Clause и др.), WebRTC — BSD-3-Clause, шумо- и эхоподавление — встроенные модули WebRTC (BSD-3-Clause). Программа распространяется без нарушения лицензий компонентов; полный перечень — в файле LICENSES.chromium.html рядом с программой.'),
        h('h3', null, 'Аккаунт'), h('button', { class: 'btn danger', onclick: async () => { if (await confirmBox('Выйти из аккаунта?', 'Переписка и ключ будут удалены с этого компьютера. Вернуться можно по коду с другого вашего устройства — но история до этого момента останется только там.', 'Выйти', true)) { m.close(); ctx.logout(); } } }, 'Выйти из аккаунта на этом компьютере'));
    },
  };
  show(tab);
}
export function cmpVer(a, b) { const x = String(a).split('.').map(Number), y = String(b).split('.').map(Number); for (let i = 0; i < 3; i++) { const d = (x[i] || 0) - (y[i] || 0); if (d) return d; } return 0; }

export async function openInfo(peer) {
  const c = ctx.client, st = c.state, ct = st.contacts.find((x) => x.id === peer), self = peer === c.me;
  const body = h('div');
  const draw = async () => {
    clear(body);
    body.append(h('div', { class: 'row', style: { margin: '6px 0 12px' } }, avatar(peer, c.nameOf(peer), 64), h('div', null, h('b', { style: { fontSize: '18px' } }, c.nameOf(peer)), h('div', { class: 'hint sel' }, self ? 'Ваши заметки синхронизируются между устройствами' : 'ID: ' + peer))));
    if (self) return;
    const cc = st.contacts.find((x) => x.id === peer);
    if (cc?.keyChanged) body.append(h('div', { class: 'warn' }, h('b', null, 'Ключ шифрования собеседника изменился. '), 'Возможно, он переустановил приложение — а возможно, кто-то подменяет ключ. Сверьте номер безопасности лично или по другому каналу.', h('div', { style: { marginTop: '8px' } }, h('button', { class: 'btn', onclick: async () => { c.acceptNewKey(peer); draw(); } }, 'Принять новый ключ'))));
    const sn = await c.safetyNumber(peer);
    body.append(h('h3', null, 'Номер безопасности'), sn ? h('div', { class: 'safety' }, sn) : h('p', { class: 'hint' }, 'Появится после первого обмена ключами.'), h('p', { class: 'hint' }, 'Он должен совпадать у вас и у собеседника (в Android: профиль контакта → номер безопасности).'));
  };
  draw();
  const list = c.state.messages[peer] || [];
  const media = FILTERS.filter(([v]) => v !== 'all').map(([v, l]) => { const n = searchChat(list, '', v).length; return n ? h('button', { class: 'btn', onclick: () => { mm.close(); ctx.openSearch(peer, v); } }, `${l} (${n})`) : null; }).filter(Boolean);
  const mediaBox = media.length ? h('div', null, h('h3', null, 'Общие материалы'), h('div', { class: 'media-btns' }, media)) : null;
  const mm = modal('Контакт', h('div', null, body, mediaBox), { cls: 'sm', buttons: self ? [] : [
    { label: 'Очистить историю', onclick: async () => { if (await confirmBox('Очистить историю?', 'Сообщения удалятся только на этом устройстве.', 'Очистить', true)) { c.clearChat(peer); } return false; }, keep: true },
    { label: 'Удалить чат', cls: 'danger', onclick: async (close) => { if (await confirmBox('Удалить чат?', 'Чат и история удалятся на этом устройстве.', 'Удалить', true)) { c.deleteChat(peer); if (ctx.openChat === peer) ctx.closeChat(); close(); } return false; }, keep: true },
  ] });
}

export function openPollDialog(peer) {
  const q = h('input', { class: 'inp', placeholder: 'Вопрос', maxLength: 200 });
  const opts = h('div'); const add = () => opts.append(h('input', { class: 'inp', style: { marginTop: '6px' }, placeholder: 'Вариант ' + (opts.children.length + 1), maxLength: 100 }));
  add(); add();
  modal('Новый опрос', h('div', null, q, h('div', { class: 'field' }, opts), h('button', { class: 'btn', onclick: () => opts.children.length < 10 && add() }, '+ вариант')), { buttons: [{ label: 'Отмена' }, { label: 'Отправить', cls: 'primary', onclick: () => {
    const o = [...opts.children].map((i) => i.value.trim()).filter(Boolean);
    if (!q.value.trim() || o.length < 2) { toast('Нужен вопрос и минимум два варианта'); return false; }
    ctx.client.sendMessage(peer, '', { att: { kind: 'poll', extra: JSON.stringify({ q: q.value.trim(), opts: o, votes: {} }) } });
  } }] });
}
export function openEventDialog(peer) {
  const title = h('input', { class: 'inp', placeholder: 'Название события', maxLength: 60 });
  const place = h('input', { class: 'inp', style: { marginTop: '6px' }, placeholder: 'Место (необязательно)', maxLength: 80 });
  const d = new Date(Date.now() + 864e5); d.setHours(19, 0, 0, 0);
  const pad = (n) => String(n).padStart(2, '0');
  const when = h('input', { type: 'datetime-local', class: 'inp', style: { marginTop: '6px' }, value: `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}` });
  modal('Новое событие', h('div', null, title, place, when), { cls: 'sm', buttons: [{ label: 'Отмена' }, { label: 'Создать', cls: 'primary', onclick: () => {
    const at = new Date(when.value).getTime();
    if (!title.value.trim()) { toast('Введите название'); return false; }
    if (!at || at <= Date.now()) { toast('Выберите время в будущем'); return false; }
    ctx.client.sendMessage(peer, '', { att: { kind: 'event', extra: JSON.stringify({ t: title.value.trim(), at, p: place.value.trim(), rsvp: {} }) } });
  } }] });
  setTimeout(() => title.focus(), 30);
}
export function openContactPicker(peer) {
  const list = ctx.client.state.contacts.filter((x) => x.id !== peer);
  if (!list.length) { toast('Нет контактов, которыми можно поделиться'); return; }
  const m = modal('Отправить контакт', h('div', null, list.map((x) => h('div', { class: 'chat-i', onclick: () => { ctx.client.sendMessage(peer, '', { att: { kind: 'contact', extra: JSON.stringify({ id: x.id, name: x.name }) } }); m.close(); } }, avatar(x.id, x.name, 36), h('div', { class: 'grow' }, h('div', { class: 'nm' }, x.name), h('div', { class: 'meta' }, x.id))))), { cls: 'sm' });
}

/** Выбор источника показа экрана (свой диалог вместо системного, чтобы был выбор «со звуком»). */
export async function pickScreen({switching=false,switchGuard=null}={}) {
  if(switchGuard&&!await switchGuard())return null;
  const items = await ctx.native.listScreens();
  const capability=await ctx.native.screenAudioCapability?.().catch(()=>({mode:'none'}))||{mode:'none'};
  const groupMode=ctx.calls.s?.phase!=='active';
  const endpointMode=capability.mode==='endpoint'&&!groupMode;
  const routes=endpointMode&&typeof AudioContext.prototype.setSinkId==='function'?distinctOutputRoutes(await navigator.mediaDevices.enumerateDevices().catch(()=>[])):[];
  if(switchGuard&&!await switchGuard())return null;
  return new Promise((res) => {
    let guardTimer=null,guardBusy=false;
    const workspace=document.documentElement.dataset.layout==='workspace';
    let sel = workspace||switching?null:(items.find(s=>s.screen)?.id||items[0]?.id),audio=ctx.prefs.shareAudio,done=false,route='',profile=ctx.prefs.shareProfile||'custom',kind='window';
    const filter=h('div',{class:'share-picker-tabs'});
    const choose=(next)=>{kind=next;sel=null;draw();};
    const tab=(label,next)=>h('button',{type:'button',class:'btn','aria-pressed':String(kind===next),onclick:()=>choose(next)},label);
    const quality=h('select',{class:'inp','aria-label':'Режим трансляции',onchange:e=>{profile=e.target.value;}},[['custom','Мои настройки'],...Object.entries(SHARE_PROFILES).map(([k,v])=>[k,v.label])].map(([v,label])=>h('option',{value:v,selected:v===profile},label)));
    const picked=h('p',{class:'hint','aria-live':'polite'});
    const fin = (v) => { if (!done) { done = true;clearInterval(guardTimer);res(v); } };
    const grid = h('div', { class: 'shots' });
    const draw=()=>{
      clear(grid);filter.replaceChildren(tab('Приложения','window'),tab('Экраны','screen'),tab('Все источники','all'));
      const visible=workspace?items.filter(s=>kind==='all'||(kind==='screen')===s.screen):items;
      for(const s of visible)grid.append(h('button',{type:'button',class:'shot'+(s.id===sel?' on':''),'aria-pressed':String(s.id===sel),onclick:()=>{sel=s.id;draw();}},s.thumb?h('img',{src:s.thumb,alt:''}):h('div',{style:{aspectRatio:'16/10'}}),h('span',null,(s.screen?'🖥 ':'')+s.name)));
      if(!visible.length)grid.append(h('p',{class:'hint'},'Нет доступных источников в этой вкладке'));
      picked.textContent=sel?'Будет показано: '+(items.find(s=>s.id===sel)?.name||''):'Сначала выберите конкретное окно или экран.';
      const submit=mm.el.querySelector('.dlg-f .primary');if(submit)submit.disabled=!sel;
    };
    const go = async () => { if (!sel||done) return;if(switchGuard&&!await switchGuard()){mm.close();return;}if(done)return;ctx.prefs.shareProfile=profile;ctx.prefs.shareAudio=audio;savePrefs();fin({ id: sel, audio:groupMode?false:endpointMode?!!route:audio, ...(endpointMode&&route?{route}: {}) }); mm.close(); };
    const mm = modal(switching?'Сменить источник трансляции':'Что показать?', h('div', null, workspace?filter:null, grid,picked,groupMode?null:h('label',{class:'field'},h('span',null,'Режим трансляции'),quality),h('p',{class:'hint'},'Разрешение и FPS — верхние пределы. Реальное качество зависит от окна, видеокарты и сети. '+(switching?'Текущий показ остановится только после подтверждения.':'')), !groupMode?h('p',{class:'hint'},'При передаче системного звука могут быть слышны другие приложения и уведомления, даже если выбрано одно окно игры.'):null,groupMode?h('p',{class:'hint'},'В групповом звонке сейчас доступна демонстрация без системного звука и с ограниченным битрейтом.'):endpointMode?h('div',null,
      h('label',{class:'field'},h('span',null,'Звук экрана (Windows 10)'),h('select',{class:'inp','aria-label':'Устройство для голоса собеседника',onchange:e=>{route=e.target.value;}},h('option',{value:''},'Только экран, без системного звука'),routes.map(d=>h('option',{value:d.id},'Голос звонка: '+d.label)))),
      h('p',{class:'hint'},routes.length?'Системный звук будет захватываться с устройства Windows по умолчанию: '+routes[0].defaultLabel+'. Выберите другое устройство для голоса собеседника (например USB-гарнитуру). При смене или отключении аудиоустройства передача системного звука остановится.':'Для передачи системного звука без эха на Windows 10 нужны два подтверждённо разных аудиовыхода. Выберите отдельную гарнитуру и повторите показ. Пока доступен показ без звука.'))
      :h('div',null,setrow('Передавать звук компьютера','Без звука самого звонка (Windows 11 и новее)',sw(audio,(v)=>{audio=v;})),h('p',{class:'hint'},capability.mode==='process'?'При показе отдельного окна передаётся системный звук, а не только звук игры: другие приложения и уведомления могут быть слышны. Звук самого звонка исключается только при подтверждённой поддержке.':'Без безопасного захвата системного звука доступен только показ изображения.'))),
      { cls: 'lg', onClose: () => fin(null), buttons: [{ label: 'Отмена' }, { label: 'Показать', cls: 'primary', onclick: () => { go(); return false; } }] });
    draw();
    if(switchGuard)guardTimer=setInterval(async()=>{if(done||guardBusy)return;guardBusy=true;try{if(!await switchGuard())mm.close();}catch{mm.close();}finally{guardBusy=false;}},400);
  });
}
export function lightbox(url) { const l = h('div', { class: 'lightbox', onclick: () => l.remove() }, h('img', { src: url })); uiDocument().body.append(l); }

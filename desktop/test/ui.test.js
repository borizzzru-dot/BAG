import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createRequire } from 'node:module';
const { launch } = createRequire(import.meta.url)('./smoke.cjs');

const PORT = 19000 + Math.floor(Math.random() * 500);
let srv; const apps = [];
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
before(async () => {
  srv = spawn(process.execPath, ['server.js'], { cwd: new URL('../../server/', import.meta.url), env: { ...process.env, PORT: String(PORT), HOST: '127.0.0.1', USERS_FILE: join(mkdtempSync(join(tmpdir(), 'bag-')), 'u.json') }, stdio: 'ignore' });
  for (let i = 0; i < 40; i++) { try { if ((await fetch(`http://127.0.0.1:${PORT}/health`)).ok) break; } catch {} await sleep(200); }
});
after(() => { apps.forEach((a) => a.kill()); srv?.kill(); });

async function newApp(n, name, id) {
  const dir = mkdtempSync(join(tmpdir(), 'bagui-'));
  const a = await launch(9300 + n + Math.floor(Math.random() * 50) * 10, dir);
  a.dir = dir;
  apps.push(a);
  await a.until(`!!document.querySelector('.onb')`);
  await a.ev(`(()=>{const i=document.querySelectorAll('.onb input');i[0].value='ws://127.0.0.1:${PORT}';i[1].value=${JSON.stringify(name)};i[2].value='${id}';document.querySelector('.onb .btn.primary').click();})()`);
  await a.until(`!!document.querySelector('.app') && document.querySelector('.conn')?.textContent==='в сети'`, 20000);
  return a;
}

test('регистрация в интерфейсе, чат и обмен сообщениями между двумя окнами', async () => {
  const a = await newApp(1, 'Алиса', 'ui_alice'), b = await newApp(2, 'Боб', 'ui_bob');
  // Алиса ищет Боба по ID и пишет
  await a.ev(`(()=>{const s=document.querySelector('.search input');s.value='ui_bob';s.dispatchEvent(new Event('input'));})()`);
  await a.until(`!!document.querySelector('.chat-i')`);
  await a.ev(`document.querySelector('.chat-i').click()`);
  await a.until(`!!document.querySelector('.composer textarea')`);
  await a.until(`document.querySelector('.chat-h b')?.textContent==='Боб'`);
  await a.ev(`(()=>{const t=document.querySelector('.composer textarea');t.value='Привет из окна Алисы';t.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));})()`);
  await b.until(`[...document.querySelectorAll('.chat-i .prev')].some(e=>e.textContent.includes('Привет из окна Алисы'))`);
  await b.ev(`document.querySelector('.chat-i').click()`);
  await b.until(`[...document.querySelectorAll('.msg .txt')].some(e=>e.textContent==='Привет из окна Алисы')`);
  await b.ev(`(()=>{const t=document.querySelector('.composer textarea');t.value='Ответ Боба';t.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));})()`);
  await a.until(`[...document.querySelectorAll('.msg .txt')].some(e=>e.textContent==='Ответ Боба')`);
  await a.until(`document.querySelector('.msg.me .st.delivered')`);
});

test('видеозвонок между двумя окнами Electron: соединение, показ экрана, завершение', async () => {
  const [a, b] = apps; // окна из прошлого теста
  await b.ev(`window.__ended=[];__bag.calls.on('ended',(...x)=>__ended.push(String(x[0])+'/'+x[1]));window.addEventListener('error',e=>__ended.push('ERR '+e.message));window.addEventListener('unhandledrejection',e=>__ended.push('REJ '+(e.reason&&e.reason.stack||e.reason)));__bag.calls.on('session',s=>__ended.push('S:'+(s?s.phase+'/'+s.ice:'null')))`);
  await a.ev(`window.__ended=[];__bag.calls.on('session',s=>__ended.push('S:'+(s?s.phase+'/'+s.ice:'null')));__bag.calls.on('ended',(...x)=>__ended.push(String(x[0])+'/'+x[1]));window.addEventListener('error',e=>__ended.push('ERR '+e.message));window.addEventListener('unhandledrejection',e=>__ended.push('REJ '+(e.reason&&e.reason.message||e.reason)));`);
  await a.ev(`document.querySelector('.chat-h .ibtn[title="Видеозвонок"]').click()`);
  try { await b.until(`!!document.querySelector('.incoming')`, 15000); }
  catch (e) { console.log('A session', await a.ev(`JSON.stringify(__bag.calls.s)+' conn='+__bag.client.conn+' ended='+JSON.stringify(__ended)`), '\nB session', await b.ev(`JSON.stringify(__bag.calls.s)+' conn='+__bag.client.conn`)); throw e; }
  await b.ev(`[...document.querySelectorAll('.incoming .btn')].find(x=>x.textContent.startsWith('Ответить')).click()`);
  try { await a.until(`!!document.querySelector('.call') && /\\d\\d:\\d\\d/.test(document.querySelector('.call .top span')?.textContent||'')`, 30000); }
  catch (e) { for (const [n, x] of [['A', a], ['B', b]]) console.log(n, await x.ev(`JSON.stringify(__bag.calls.s)+' pc='+(__bag.calls.pc&&__bag.calls.pc.iceConnectionState+'/'+__bag.calls.pc.connectionState+'/'+__bag.calls.pc.signalingState)+' ended='+JSON.stringify(window.__ended||null)`)); throw e; }
  await b.until(`!!document.querySelector('.call') && /\\d\\d:\\d\\d/.test(document.querySelector('.call .top span')?.textContent||'')`, 30000);
  // у обоих пошёл поток видео
  await a.until(`(()=>{const v=document.querySelector('.call video.remote');return v&&v.srcObject&&v.videoWidth>0})()`, 20000);
  await b.until(`(()=>{const v=document.querySelector('.call video.remote');return v&&v.srcObject&&v.videoWidth>0})()`, 20000);
  // выключение микрофона
  await a.ev(`document.querySelector('.call .cbtn[title="Микрофон"]').click()`);
  await a.until(`document.querySelector('.call .cbtn[title="Микрофон"]').classList.contains('off')`);
  // показ экрана со звуком системы с выбором из списка
  // панель: только нужные кнопки + шестерёнка слева; остальное в её меню; плашки-подложки нет
  assert.equal(await a.ev(`[...document.querySelectorAll('.call .ctl > button')].map(b=>b.title).join('|')`), 'Ещё|Микрофон|Камера|Чат|Завершить');
  assert.equal(await a.ev(`getComputedStyle(document.querySelector('.call .ctl'),'::before').display`), 'none');
  await a.ev(`document.querySelector('.call .cbtn[title="Ещё"]').click()`);
  await a.until(`!!document.querySelector('.moremenu .mi[title="Показать экран"]')`);
  // правая кнопка по видео собеседника открывает настройки звука и изображения
  await a.ev(`document.querySelector('.call .cbtn[title="Ещё"]').click()`);
  await a.until(`!document.querySelector('.moremenu')`);
  await a.ev(`document.querySelector('.call video.remote').dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,cancelable:true,clientX:300,clientY:300}))`);
  await a.until(`!!document.querySelector('.cm') && /Яркость/.test(document.querySelector('.cm').textContent) && /Голос собеседника/.test(document.querySelector('.cm').textContent)`);
  await a.ev(`(()=>{const r=document.querySelector('.cm input[type=range]');r.value=70;r.dispatchEvent(new Event('input'));})()`);
  await a.ev(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape'}));document.querySelector('.cm')?.remove();`);
  await a.ev(`document.querySelector('.call .cbtn[title="Ещё"]').click()`);
  await a.ev(`document.querySelector('.moremenu .mi[title="Показать экран"]').click()`);
  await a.until(`!!document.querySelector('.shot')`);
  await a.ev(`[...document.querySelectorAll('.dlg .btn.primary')].pop().click()`);
  await a.until(`/Вы показываете экран/.test(document.querySelector('.call .share-badge')?.textContent||'') && getComputedStyle(document.querySelector('.call .share-badge')).display!=='none'`, 20000);
  await b.until(`document.querySelector('.call.sharing-view')`, 15000);
  await a.ev(`(document.querySelector('.call .cbtn[title="Ещё"]').click(), document.querySelector('.moremenu .mi[title="Остановить показ экрана"]').click())`);
  await b.until(`!document.querySelector('.call.sharing-view')`, 15000);
  await a.ev(`document.querySelector('.call .cbtn[title="Завершить"]').click()`);
  await a.until(`!document.querySelector('.call')`); await b.until(`!document.querySelector('.call')`, 10000);
});

// настоящий щелчок мыши по центру элемента (программный .click() обходит mousedown и скрывает ошибки меню)
async function rclick(x, sel) {
  const r = JSON.parse(await x.ev(`(()=>{const e=document.querySelector(${JSON.stringify(sel)});if(!e)return 'null';const r=e.getBoundingClientRect();return JSON.stringify({x:r.left+r.width/2,y:r.top+r.height/2,w:r.width,h:r.height})})()`));
  assert.ok(r && r.w > 0 && r.h > 0, 'элемент не виден: ' + sel);
  for (const [type, buttons] of [['mouseMoved', 0], ['mousePressed', 1], ['mouseReleased', 0]]) await x.cdp('Input.dispatchMouseEvent', { type, x: r.x, y: r.y, button: 'left', buttons, clickCount: 1 });
}

test('скрепка в чате: пункты меню срабатывают при настоящем щелчке мыши', async () => {
  const [a] = apps;
  await a.until(`!!document.querySelector('.composer .ibtn[title="Прикрепить"]')`);
  const n0 = await a.ev(`document.querySelectorAll('.msg').length`);
  await rclick(a, '.composer .ibtn[title="Прикрепить"]');
  await a.until(`!!document.querySelector('.menu')`);
  await a.ev(`document.querySelector('.menu button:nth-child(5)').textContent`); // «Событие»/«Опрос» — любой пункт должен открыть окно
  const label = await a.ev(`[...document.querySelectorAll('.menu button')].map(b=>b.textContent).join('|')`);
  assert.match(label, /Фото.*Файл.*Музыка.*Опрос/);
  const idx = (await a.ev(`[...document.querySelectorAll('.menu button')].findIndex(b=>/Опрос/.test(b.textContent))`)) + 1;
  await rclick(a, `.menu button:nth-child(${idx})`);
  await a.until(`!document.querySelector('.menu') && !!document.querySelector('.dlg')`, 5000);
  await a.ev(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape'}));document.querySelectorAll('.ov').forEach(e=>e.remove())`);
  assert.equal(await a.ev(`document.querySelectorAll('.msg').length`), n0);
});

test('чат во время звонка: колонка сжимается влево, рядом открывается полноценный чат со вложениями', async () => {
  const [a, b] = apps;
  await a.ev(`document.querySelector('.chat-h .ibtn[title="Видеозвонок"]').click()`);
  await b.until(`!!document.querySelector('.incoming')`, 15000);
  await b.ev(`[...document.querySelectorAll('.incoming .btn')].find(x=>x.textContent.startsWith('Ответить')).click()`);
  for (const x of [a, b]) await x.until(`!!document.querySelector('.call') && /\\d\\d:\\d\\d/.test(document.querySelector('.call .top span')?.textContent||'')`, 30000);
  const cw = (x) => x.ev(`(()=>{const q=(s)=>document.querySelector(s)?.getBoundingClientRect();const s=q('.side'),c=q('.chat'),k=q('.call')||{left:0,width:0};return JSON.stringify({side:Math.round(s.width),chat:Math.round(c.width),chatL:Math.round(c.left),callL:Math.round(k.left),callW:Math.round(k.width),vw:innerWidth})})()`).then(JSON.parse);
  const before = await cw(a);
  assert.equal(before.callL, 0, 'без чата звонок на весь экран');
  // открыть чат настоящим щелчком
  await rclick(a, '.call .cbtn[title="Чат"]');
  await a.until(`document.querySelector('.app').classList.contains('callchat') && document.querySelector('.call').classList.contains('with-chat')`, 5000);
  await a.until(`!!document.querySelector('.chat .composer textarea') && document.querySelector('.chat-h b')?.textContent==='Боб'`, 5000);
  const open = await cw(a);
  assert.ok(open.side < 100, 'колонка чатов должна сжаться: ' + open.side);
  assert.ok(open.chat >= 290, 'чат должен быть полноценным по ширине: ' + open.chat);
  assert.ok(open.callL >= open.side + open.chat, 'звонок должен быть справа от чата: ' + JSON.stringify(open));
  assert.ok(open.callW >= 300, 'звонок остаётся виден: ' + open.callW);
  assert.ok(!/false|undefined|null/.test(await a.ev(`document.querySelector('.chat-h').textContent`)), 'в шапке чата не должно быть служебных слов');
  // в узкой колонке нет текста и поиска, только аватарки
  assert.equal(await a.ev(`getComputedStyle(document.querySelector('.side .search')).display`), 'none');
  assert.equal(await a.ev(`getComputedStyle(document.querySelector('.side .chat-i .grow')).display`), 'none');
  assert.ok(await a.ev(`!!document.querySelector('.side .chat-i .avatar')`));
  // полный набор элементов: ответ/вложения/голос/отправка позже
  for (const t of ['Прикрепить', 'Голосовое сообщение', 'Отправить', 'Отправить позже']) assert.ok(await a.ev(`!!document.querySelector('.chat .composer [title="${t}"]')`), 'нет кнопки ' + t);
  // сообщение уходит собеседнику и появляется у него
  await a.ev(`(()=>{const t=document.querySelector('.chat .composer textarea');t.focus();t.value='Сообщение из чата во время звонка';t.dispatchEvent(new Event('input',{bubbles:true}));t.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));})()`);
  await a.until(`[...document.querySelectorAll('.chat .msg .txt')].some(e=>e.textContent.includes('во время звонка'))`, 5000);
  await b.until(`document.querySelector('.cbtn.chatb')?.dataset.n==='1'`, 8000); // у собеседника — счётчик непрочитанного на кнопке «Чат»
  // меню скрепки внутри звонка: пункты кликабельны и окно опроса видно поверх звонка
  await rclick(a, '.chat .composer .ibtn[title="Прикрепить"]');
  await a.until(`!!document.querySelector('.menu')`);
  const idx = (await a.ev(`[...document.querySelectorAll('.menu button')].findIndex(b=>/Опрос/.test(b.textContent))`)) + 1;
  await rclick(a, `.menu button:nth-child(${idx})`);
  await a.until(`!!document.querySelector('.ov .dlg')`, 5000);
  assert.equal(await a.ev(`(()=>{const o=document.querySelector('.ov');return Number(getComputedStyle(o).zIndex)>Number(getComputedStyle(document.querySelector('.call')).zIndex)})()`), true, 'окно должно быть поверх звонка');
  await a.ev(`document.querySelectorAll('.ov').forEach(e=>e.remove())`);
  // файл из диалога выбора уходит как вложение
  await a.ev(`(()=>{const i=document.querySelector('.chat input[type=file]');const dt=new DataTransfer();dt.items.add(new File(['hello'],'в-звонке.txt',{type:'text/plain'}));i.files=dt.files;i.dispatchEvent(new Event('change',{bubbles:true}));})()`);
  await a.until(`[...document.querySelectorAll('.chat .msg')].some(e=>e.textContent.includes('в-звонке.txt'))`, 8000);
  // Esc в поле чата не сворачивает звонок
  await a.ev(`document.querySelector('.chat .composer textarea').dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);
  assert.equal(await a.ev(`document.querySelector('.call').classList.contains('min')`), false);
  // звонок можно свернуть — раскладка возвращается, при возврате чат снова на месте
  await a.ev(`document.querySelector('.call .ibtn[title^="Свернуть"]').click()`);
  await a.until(`!document.querySelector('.app').classList.contains('callchat')`, 3000);
  assert.ok((await cw(a)).side > 300, 'после сворачивания колонка обычная');
  await a.ev(`document.querySelector('.callbar').click()`);
  await a.until(`document.querySelector('.app').classList.contains('callchat')`, 3000);
  // закрыть чат повторным щелчком по «Чат»
  await rclick(a, '.call .cbtn[title="Чат"]');
  await a.until(`!document.querySelector('.app').classList.contains('callchat') && !document.querySelector('.call').classList.contains('with-chat')`, 3000);
  const closed = await cw(a);
  assert.equal(closed.callL, 0); assert.ok(closed.side > 300);
  // завершение звонка при открытом чате возвращает обычную раскладку
  await rclick(a, '.call .cbtn[title="Чат"]');
  await a.until(`document.querySelector('.app').classList.contains('callchat')`, 3000);
  await rclick(a, '.call .cbtn[title="Завершить"]');
  await a.until(`!document.querySelector('.call') && !document.querySelector('.app').classList.contains('callchat')`, 5000);
  assert.ok((await cw(a)).side > 300);
  await b.until(`!document.querySelector('.call')`, 10000);
});

test('поиск: по всем чатам, в чате, фильтры, переход к сообщению', async () => {
  const [a] = apps;
  await a.ev(`(()=>{const s=document.querySelector('.search input');s.value='Ответ';s.dispatchEvent(new Event('input'));})()`);
  await a.until(`document.querySelector('.sec')?.textContent==='Сообщения' && [...document.querySelectorAll('.chat-i mark')].length>0`);
  await a.ev(`[...document.querySelectorAll('.chat-i')].find(e=>e.querySelector('mark')).click()`);
  await a.until(`document.querySelector('.msg.flash') || document.querySelector('.msg mark') === null`);
  // поиск внутри чата (Ctrl+F), подсветка, счётчик
  await a.ev(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'f',ctrlKey:true,bubbles:true}))`).catch(()=>{});
  await a.ev(`window.dispatchEvent(new KeyboardEvent('keydown',{key:'f',ctrlKey:true,bubbles:true}))`);
  await a.until(`getComputedStyle(document.querySelector('.sbar')).display==='flex'`);
  await a.ev(`(()=>{const i=document.querySelector('.sbar input');i.value='привет';i.dispatchEvent(new Event('input'));})()`);
  await a.until(`document.querySelector('.msg .txt mark') && /1 из 1/.test(document.querySelector('.sbar .hint').textContent)`);
  // дата и фильтр «Ссылки» без совпадений
  await a.ev(`(()=>{const i=document.querySelector('.sbar input');i.value='сегодня';i.dispatchEvent(new Event('input'));})()`);
  await a.until(`document.querySelector('.sbar .hint').textContent==='к дате'`);
  await a.ev(`(()=>{const s=document.querySelector('.sbar select');s.value='link';s.dispatchEvent(new Event('change'));})()`);
  await a.until(`document.querySelector('.sbar .hint').textContent==='не найдено'`);
  await a.ev(`window.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);
  await a.until(`getComputedStyle(document.querySelector('.sbar')).display==='none'`);
});

test('отправить позже и напоминание: планирование, список, срабатывание', async () => {
  const [a, b] = apps;
  await a.ev(`document.querySelector('.chat-i')?.click()`);
  await a.until(`!!document.querySelector('.composer textarea')`);
  await a.ev(`(()=>{const t=document.querySelector('.composer textarea');t.value='Отложенное сообщение';t.dispatchEvent(new Event('input'));document.querySelector('.composer .ibtn[title="Отправить позже"]').click();})()`);
  await a.until(`!!document.querySelector('.menu')`);
  await a.ev(`[...document.querySelectorAll('.menu button')].find(x=>x.textContent.startsWith('Через час')).click()`);
  await a.until(`[...document.querySelectorAll('.chat-h .ibtn')].some(x=>x.title==='Отложенные и напоминания' && x.textContent.includes('1'))`);
  assert.equal(await a.ev(`document.querySelector('.composer textarea').value`), '');
  // у Боба сообщения пока нет
  assert.equal(await b.ev(`[...document.querySelectorAll('.msg .txt')].some(e=>e.textContent==='Отложенное сообщение')`), false);
  // время пришло
  await a.ev(`(()=>{__bag.client.state.sched.forEach(x=>x.at=Date.now()-1000);__bag.processDue();})()`);
  await b.until(`[...document.querySelectorAll('.msg .txt')].some(e=>e.textContent==='Отложенное сообщение')`, 15000);
  assert.equal(await a.ev(`(__bag.client.state.sched||[]).length`), 0);
  // напоминание о сообщении: меню → Напомнить… → список
  await a.ev(`document.querySelector('.msg .txt').closest('.msg').dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,clientX:200,clientY:200}))`);
  await a.until(`!!document.querySelector('.menu')`);
  await a.ev(`[...document.querySelectorAll('.menu button')].find(x=>x.textContent.startsWith('Напомнить')).click()`);
  await a.until(`[...document.querySelectorAll('.menu button')].some(x=>x.textContent.startsWith('Через 15 минут'))`);
  await a.ev(`[...document.querySelectorAll('.menu button')].find(x=>x.textContent.startsWith('Через 15 минут')).click()`);
  assert.equal(await a.ev(`__bag.client.state.rem.length`), 1);
  await a.ev(`(()=>{__bag.client.state.rem[0].at=Date.now()-1;__bag.processDue();})()`);
  assert.equal(await a.ev(`__bag.client.state.rem.length`), 0);
});

test('папки чатов: создание, «В папку…», фильтр, удаление', async () => {
  const [a] = apps;
  await a.ev(`(()=>{const q=document.querySelector('.search input');q.value='';q.dispatchEvent(new Event('input'));})()`);
  await a.ev(`(()=>{[...document.querySelectorAll('.fchip')].find(x=>x.title==='Новая папка').click();})()`);
  await a.until(`!!document.querySelector('.dlg input')`);
  await a.ev(`(()=>{const i=document.querySelector('.dlg input');i.value='Работа';[...document.querySelectorAll('.dlg .btn')].find(x=>x.textContent==='Сохранить').click();})()`);
  await a.until(`[...document.querySelectorAll('.fchip')].some(x=>x.textContent==='Работа' && x.classList.contains('on'))`);
  // в новой папке пока пусто
  assert.equal(await a.ev(`document.querySelectorAll('.chat-i').length`), 0);
  await a.ev(`[...document.querySelectorAll('.fchip')].find(x=>x.textContent==='Все').click()`);
  const peer = await a.ev(`(()=>{const k=Object.keys(__bag.client.state.chats).find(x=>x!==__bag.client.me);return k;})()`);
  await a.ev(`document.querySelector('.chat-i').dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,clientX:100,clientY:100}))`);
  await a.until(`!!document.querySelector('.menu')`);
  await a.ev(`[...document.querySelectorAll('.menu button')].find(x=>x.textContent.startsWith('В папку')).click()`);
  await a.until(`[...document.querySelectorAll('.menu button')].some(x=>x.textContent==='Работа')`);
  await a.ev(`[...document.querySelectorAll('.menu button')].find(x=>x.textContent==='Работа').click()`);
  assert.ok(await a.ev(`!!__bag.client.state.chats[${JSON.stringify(peer)}].folder`));
  await a.ev(`[...document.querySelectorAll('.fchip')].find(x=>x.textContent==='Работа').click()`);
  await a.until(`document.querySelectorAll('.chat-i').length>=1`);
  // удаление папки возвращает чат в общий список
  await a.ev(`__bag.client.state.folders=[];__bag.client.changed()`);
  await a.until(`![...document.querySelectorAll('.fchip')].some(x=>x.textContent==='Работа')`);
  assert.equal(await a.ev(`document.querySelectorAll('.chat-i').length>=1`), true);
});

test('входящий звонок от незнакомого: карточка «Нет в ваших контактах» и добавление в контакты', async () => {
  const [a] = apps;
  await a.ev(`(()=>{const c=__bag.calls;c.s={incoming:true,phase:'ringing',peer:'zz_stranger',video:false};c.emit('session',c.s);})()`);
  await a.until(`!!document.querySelector('.incoming .stranger')`);
  const txt = await a.ev(`document.querySelector('.incoming .stranger').textContent`);
  assert.ok(txt.includes('Нет в ваших контактах') && txt.includes('@zz_stranger') && txt.includes('Раньше не писал'), txt);
  await a.ev(`document.querySelector('.incoming .stranger .btn').click()`);
  await a.until(`__bag.client.state.contacts.some(x=>x.id==='zz_stranger') && !document.querySelector('.incoming .stranger')`);
  // для своего контакта карточки нет
  assert.equal(await a.ev(`document.querySelectorAll('.incoming .stranger').length`), 0);
  await a.ev(`(()=>{const c=__bag.calls;c.s=null;c.emit('session',null);})()`);
});

test('голосовое: «Расшифровать» показывает текст (подставной движок) и сохраняет его в сообщении', async () => {
  const [a] = apps;
  const peer = await a.ev(`(()=>{const k=Object.keys(__bag.client.state.chats).find(x=>x!==__bag.client.me);return k;})()`);
  // сообщение с «голосовым»: короткая тишина в wav
  await a.ev(`(async()=>{
    const c=__bag.client, peer=${JSON.stringify(peer)};
    const n=1600, buf=new ArrayBuffer(44+n*2), v=new DataView(buf), w=(o,s)=>[...s].forEach((ch,i)=>v.setUint8(o+i,ch.charCodeAt(0)));
    w(0,'RIFF');v.setUint32(4,36+n*2,true);w(8,'WAVEfmt ');v.setUint32(16,16,true);v.setUint16(20,1,true);v.setUint16(22,1,true);v.setUint32(24,16000,true);v.setUint32(28,32000,true);v.setUint16(32,2,true);v.setUint16(34,16,true);w(36,'data');v.setUint32(40,n*2,true);
    let b64='';const u=new Uint8Array(buf);for(let i=0;i<u.length;i++)b64+=String.fromCharCode(u[i]);
    await c.sendMessage(peer,'',{att:{kind:'voice',name:'voice.wav',mime:'audio/wav',data:btoa(b64)}});
    __bag.stt.transcribe=async()=>'Привет, это проверка';
  })()`);
  await a.ev(`(()=>{const q=document.querySelector('.search input');q.value='';q.dispatchEvent(new Event('input'));})()`);
  await a.until(`!!document.querySelector('.chat-i')`);
  await a.ev(`document.querySelector('.chat-i').click()`);
  await a.until(`!!document.querySelector('.stt .stt-go')`, 10000);
  // модель «уже скачана»
  await a.ev(`__bag.stt.has=async()=>true`);
  await a.ev(`document.querySelector('.stt .stt-go').click()`);
  await a.until(`document.querySelector('.stt-t')?.textContent==='Привет, это проверка'`);
  assert.ok(await a.ev(`Object.values(__bag.client.state.messages).flat().some(m=>m.stt==='Привет, это проверка')`));
  await a.ev(`document.querySelector('.stt .stt-a').click()`);
  await a.until(`!!document.querySelector('.stt .stt-go')`);
});

test('движок Vosk загружается в изолированной странице (CSP, WebAssembly, worker); нет модели — ошибка, а не зависание', async () => {
  const [a] = apps;
  const r = await a.ev(`(async()=>{
    const viol=[]; document.addEventListener('securitypolicyviolation',(e)=>viol.push(e.violatedDirective+' '+e.blockedURI));
    const ping = await Promise.race([__bag.stt._probe({cmd:'ping'}), new Promise((r)=>setTimeout(()=>r({timeout:true}),15000))]);
    const bad = await Promise.race([__bag.stt._probe({cmd:'transcribe', pcm:new Float32Array(16000)}), new Promise((r)=>setTimeout(()=>r({timeout:true}),30000))]);
    __bag.stt._release();
    return JSON.stringify({ping,bad,viol,logs:__bag.stt.logs});
  })()`);
  console.log('vosk probe:', r);
  const o = JSON.parse(r);
  assert.deepEqual(o.viol, [], 'CSP заблокировал: ' + o.viol);
  assert.equal(o.ping.pong, true, 'движок не поднялся: ' + r);
  assert.ok(o.bad.error && !o.bad.timeout, 'без модели должна быть ошибка: ' + r);
});

test('модель из tar.gz нашей сборки распаковывается движком (проверка цепочки; настоящая модель в тесте недоступна)', async () => {
  const [a] = apps;
  const { execFileSync } = await import('node:child_process');
  const { mkdirSync, writeFileSync } = await import('node:fs');
  const root = join(a.dir, 'fake'); mkdirSync(join(root, 'model', 'am'), { recursive: true }); mkdirSync(join(root, 'model', 'conf'), { recursive: true });
  writeFileSync(join(root, 'model', 'am', 'final.mdl'), 'not a real model'); writeFileSync(join(root, 'model', 'conf', 'model.conf'), '--sample-frequency=16000\n');
  mkdirSync(join(a.dir, 'stt'), { recursive: true });
  execFileSync('tar', ['czf', join(a.dir, 'stt', 'vosk-ru-0.22.tar.gz'), '-C', root, 'model']);
  const r = await a.ev(`(async()=>{
    const bad = await Promise.race([__bag.stt._probe({cmd:'transcribe', pcm:new Float32Array(16000)}), new Promise((r)=>setTimeout(()=>r({timeout:true}),40000))]);
    __bag.stt._release();
    return JSON.stringify({bad,logs:__bag.stt.logs});
  })()`);
  console.log('vosk fake-model probe:', r);
  const o = JSON.parse(r);
  assert.ok(!o.bad.timeout, 'движок завис на подставной модели: ' + r);
  assert.ok(!/404/.test(o.bad.error || ''), 'файл модели не отдан движку: ' + r);
});

// ---------- аккаунт не должен сбрасываться при запуске ----------
async function restart(a) {
  const { dir } = a; a.kill(); await sleep(1500);
  const n = await launch(9400 + Math.floor(Math.random() * 400), dir); n.dir = dir; apps.push(n);
  return n;
}
const okFiles = async (dir) => { const { existsSync } = await import('node:fs'); return existsSync(join(dir, 'secret.bin')) && existsSync(join(dir, 'secret.rec')); };

test('перезапуск программы: аккаунт на месте, входить заново не нужно (секрет лежит в двух видах)', async () => {
  const a = await newApp(11, 'Вера', 'ui_vera');
  await sleep(1500);
  assert.ok(await okFiles(a.dir), 'secret.bin и secret.rec должны быть записаны сразу после входа');
  const b = await restart(a);
  await b.until(`!!document.querySelector('.app')`, 20000);
  assert.equal(await b.ev(`__bag.client.state.profile.id`), 'ui_vera');
  assert.equal(await b.ev(`!!document.querySelector('.onb')`), false);
  await b.until(`document.querySelector('.conn')?.textContent==='в сети'`, 20000);   // и тот же токен принят сервером
});

test('основной файл секрета испорчен (ключ Windows потерян): аккаунт берётся из резервной копии и файл чинится', async () => {
  const { writeFileSync, readFileSync } = await import('node:fs');
  const a = await newApp(12, 'Глеб', 'ui_gleb');
  await sleep(1500);
  const b0 = a; b0.kill(); await sleep(1500);
  writeFileSync(join(a.dir, 'secret.bin'), Buffer.from('E1\x00испорчено'));
  const b = await launch(9400 + Math.floor(Math.random() * 400), a.dir); b.dir = a.dir; apps.push(b);
  await b.until(`!!document.querySelector('.app')`, 20000);
  assert.equal(await b.ev(`__bag.client.state.profile.id`), 'ui_gleb');
  await sleep(500);
  const fixed = readFileSync(join(a.dir, 'secret.bin')).subarray(0, 2).toString();
  assert.ok(fixed === 'E1' || fixed === 'P1', 'основной файл перезаписан: ' + fixed);
  const log = readFileSync(join(a.dir, 'bag-main.log'), 'utf8');
  assert.match(log, /восстановлено из резервной копии/);
});

test('локальная база сообщений пропала: остаёмся в том же аккаунте и честно говорим, что истории нет', async () => {
  const { rmSync } = await import('node:fs');
  const a = await newApp(13, 'Дина', 'ui_dina');
  await sleep(1500); a.kill(); await sleep(1500);
  rmSync(join(a.dir, 'IndexedDB'), { recursive: true, force: true });
  const b = await launch(9400 + Math.floor(Math.random() * 400), a.dir); b.dir = a.dir; apps.push(b);
  await b.until(`!!document.querySelector('.app')`, 20000);
  assert.equal(await b.ev(`__bag.client.state.profile.id`), 'ui_dina');
  await b.until(`document.body.textContent.includes('историю сообщений')`, 5000);
  await b.until(`document.querySelector('.conn')?.textContent==='в сети'`, 20000);
});

test('база есть, а ключ прочитать нечем: не предлагаем регистрироваться поверх, показываем причину; «Войти заново» — по подтверждению', async () => {
  const { rmSync } = await import('node:fs');
  const a = await newApp(14, 'Егор', 'ui_egor');
  await sleep(1500); a.kill(); await sleep(1500);
  rmSync(join(a.dir, 'secret.bin'), { force: true }); rmSync(join(a.dir, 'secret.rec'), { force: true });
  const b = await launch(9400 + Math.floor(Math.random() * 400), a.dir); b.dir = a.dir; apps.push(b);
  await b.until(`document.querySelector('.onb .sub')?.textContent==='Не удалось открыть сохранённый аккаунт'`, 20000);
  assert.equal(await b.ev(`document.querySelectorAll('.onb input').length`), 0, 'полей регистрации быть не должно');
  assert.match(await b.ev(`document.querySelector('.onb .err').textContent`), /ключ устройства/);
  // «Повторить» ничего не стирает: экран тот же
  await b.ev(`[...document.querySelectorAll('.onb .btn')].find(x=>x.textContent==='Повторить').click()`);
  await sleep(1500);
  await b.until(`document.querySelector('.onb .sub')?.textContent==='Не удалось открыть сохранённый аккаунт'`, 20000);
  // «Войти заново» требует подтверждения и только потом открывает обычный вход
  await b.ev(`[...document.querySelectorAll('.onb .btn')].find(x=>x.textContent==='Войти заново').click()`);
  await b.until(`!!document.querySelector('.ov')`);
  assert.equal(await b.ev(`document.querySelectorAll('.onb input').length`), 0);
  await b.ev(`[...document.querySelectorAll('.ov .btn')].find(x=>x.textContent==='Войти заново').click()`);
  await b.until(`document.querySelectorAll('.onb input').length>=3`, 20000);
});

test('контакт без переписки (так выглядит аккаунт после подключения по коду) не ломает следующий запуск', async () => {
  const a = await newApp(15, 'Жанна', 'ui_zhanna');
  await a.ev(`(()=>{const s=__bag.client.state; s.contacts.push({id:'ui_nobody',name:'Никто',fav:false,pub:'',pendingPub:'',keyChanged:false}); s.chats['ui_nobody']={unread:0,lastTime:0}; delete s.messages['ui_nobody']; __bag.client.changed();})()`);
  await sleep(1500);
  const b = await restart(a);
  await b.until(`!!document.querySelector('.app')`, 20000);
  assert.equal(await b.ev(`__bag.client.state.profile.id`), 'ui_zhanna');
  assert.equal(await b.ev(`!!__bag.client.state.chats['ui_nobody']`), true);
});

// ---------- вход по QR ----------
async function phone(id, name = 'Телефон', port = PORT) {
  const { register, BagClient } = await import('../src/core/client.js');
  const st = await register({ url: `ws://127.0.0.1:${port}`, name, id, device: 'Android', WS: globalThis.WebSocket });
  const c = new BagClient({ state: st, WS: globalThis.WebSocket, device: 'Android' });
  const hello = new Promise((r) => c.on('hello', r)); c.start(); await hello;
  return c;
}
const qrTab = async (a, port = PORT) => { await a.until(`!!document.querySelector('.onb')`); await a.ev(`document.querySelector('.onb input').value='ws://127.0.0.1:${port}'`); await a.ev(`[...document.querySelectorAll('.onb .tabs button')].find(b=>b.textContent==='Вход по QR').click()`); await a.until(`!!document.querySelector('.qrbox svg')`, 15000); return a.ev(`document.querySelector('.qrbox').dataset.payload`); };
const freshApp = async (n) => { const dir = mkdtempSync(join(tmpdir(), 'bagqr-')); const a = await launch(9300 + n + Math.floor(Math.random() * 50) * 10, dir); a.dir = dir; apps.push(a); return a; };

test('вход по QR: ПК показывает код, телефон сканирует и подтверждает, ПК входит в тот же аккаунт и остаётся в нём после перезапуска', async () => {
  const { parseQrLogin } = await import('../src/core/client.js');
  const ph = await phone('qr_phone');
  ph.state.contacts.push({ id: 'qr_friend', name: 'Друг', fav: true, pub: '', pendingPub: '', keyChanged: false });
  const pc = await freshApp(21);
  const payload = await qrTab(pc);
  const q = parseQrLogin(payload);
  assert.ok(q && q.serverUrl === `ws://127.0.0.1:${PORT}`, 'в QR адрес сервера и код: ' + payload);
  // QR нарисован настоящий и достаточно крупный
  const box = JSON.parse(await pc.ev(`(()=>{const r=document.querySelector('.qrbox svg').getBoundingClientRect();return JSON.stringify({w:r.width,h:r.height,paths:document.querySelector('.qrbox svg path').getAttribute('d').length})})()`));
  assert.ok(box.w >= 200 && box.h >= 200 && box.paths > 500, JSON.stringify(box));
  // телефон видит, что за устройство просит вход, и подтверждает
  const peek = await ph.qrPeek(q.code);
  assert.ok(peek.found && peek.device === 'Windows' && peek.ttl > 0, JSON.stringify(peek));
  assert.deepEqual(await ph.qrApprove(q.code), { ok: true });
  await pc.until(`!!document.querySelector('.app')`, 20000);
  assert.equal(await pc.ev(`__bag.client.state.profile.id`), 'qr_phone');
  assert.equal(await pc.ev(`__bag.client.state.profile.pub`), ph.state.profile.pub, 'тот же ключ аккаунта');
  assert.equal(await pc.ev(`!!__bag.client.state.contacts.find(c=>c.id==='qr_friend')`), true, 'контакты перенесены');
  await pc.until(`document.querySelector('.conn')?.textContent==='в сети'`, 20000);
  // оба устройства в списке устройств аккаунта
  ph.refreshDevices(); await sleep(500);
  assert.ok(ph.devices.some((d) => d.name === 'Windows'), JSON.stringify(ph.devices));
  // и после перезапуска входить заново не нужно
  await sleep(1500);
  const pc2 = await restart(pc);
  await pc2.until(`!!document.querySelector('.app')`, 20000);
  assert.equal(await pc2.ev(`__bag.client.state.profile.id`), 'qr_phone');
  await pc2.until(`document.querySelector('.conn')?.textContent==='в сети'`, 20000);
  ph.stop();
});

test('QR-код обновляется, когда истёк; старый больше не принимает подтверждение; отказ на телефоне виден на ПК', async () => {
  const { parseQrLogin } = await import('../src/core/client.js');
  // отдельный сервер, где QR-код живёт всего 2,5 с — иначе ждать обновления пришлось бы 3 минуты
  const port2 = PORT + 600;
  const srv2 = spawn(process.execPath, ['server.js'], { cwd: new URL('../../server/', import.meta.url), env: { ...process.env, PORT: String(port2), HOST: '127.0.0.1', QR_TTL_MS: '2500', USERS_FILE: join(mkdtempSync(join(tmpdir(), 'bag-')), 'u2.json') }, stdio: 'ignore' });
  after(() => srv2.kill());
  for (let i = 0; i < 40; i++) { try { if ((await fetch(`http://127.0.0.1:${port2}/health`)).ok) break; } catch {} await sleep(200); }
  const ph = await phone('qr_phone2', 'Телефон', port2);
  const pc = await freshApp(22);
  const p1 = await qrTab(pc, port2);
  await pc.until(`document.querySelector('.qrbox').dataset.payload !== ${JSON.stringify(p1)}`, 15000);   // сервер в тесте держит код 2,5 с
  const p2 = await pc.ev(`document.querySelector('.qrbox').dataset.payload`);
  assert.notEqual(parseQrLogin(p1).code, parseQrLogin(p2).code);
  assert.deepEqual(await ph.qrApprove(parseQrLogin(p1).code), { ok: false, code: 'expired' });
  // отказ
  await ph.qrDeny(parseQrLogin(p2).code);
  await pc.until(`document.querySelector('.err')?.textContent.includes('отклонён')`, 5000);
  assert.equal(await pc.ev(`document.querySelectorAll('.qrbox svg').length`), 0);
  await pc.ev(`[...document.querySelectorAll('.onb .btn')].find(b=>b.textContent==='Показать QR-код снова').click()`);
  await pc.until(`!!document.querySelector('.qrbox svg')`, 15000);
  // уход с вкладки останавливает ожидание: код пропадает с сервера
  const p3 = await pc.ev(`document.querySelector('.qrbox').dataset.payload`);
  await pc.ev(`[...document.querySelectorAll('.onb .tabs button')].find(b=>b.textContent==='Регистрация').click()`);
  await sleep(400);
  assert.equal((await ph.qrPeek(parseQrLogin(p3).code)).found, false);
  ph.stop();
});

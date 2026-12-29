import {test,before,after} from 'node:test';
import assert from 'node:assert/strict';
import {spawn} from 'node:child_process';
import {mkdtempSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {createRequire} from 'node:module';
const {launch}=createRequire(import.meta.url)('./smoke.cjs');
const port=20000+Math.floor(Math.random()*500),apps=[];let srv;
const delay=ms=>new Promise(r=>setTimeout(r,ms));
before(async()=>{
  srv=spawn(process.execPath,['server.js'],{cwd:new URL('../../server/',import.meta.url),env:{...process.env,PORT:String(port),HOST:'127.0.0.1',USERS_FILE:join(mkdtempSync(join(tmpdir(),'bag-gif-')),'u.json')},stdio:'ignore'});
  for(let i=0;i<40;i++){try{if((await fetch('http://127.0.0.1:'+port+'/health')).ok)return}catch{}await delay(200)}throw Error('local server unavailable');
});
after(()=>{apps.forEach(a=>a.kill());srv?.kill()});
async function app(id,name){
  const a=await launch(0,mkdtempSync(join(tmpdir(),'bag-gif-ui-')),['--bag-klipy-test-fixture']);apps.push(a);
  await a.until("!!document.querySelector('.onb')");
  await a.ev(`(()=>{const i=document.querySelectorAll('.onb input');i[0].value='ws://127.0.0.1:${port}';i[1].value=${JSON.stringify(name)};i[2].value=${JSON.stringify(id)};document.querySelector('.onb .btn.primary').click()})()`);
  await a.until("document.querySelector('.conn')?.textContent==='в сети'",20000);
  // Only the test renderer substitutes the fake managed key. Production IPC
  // service and authenticated encrypted chat send path remain unchanged.
  await a.ev("window.__gifKeyCalls=0;__bag.client.managedKlipyKey=async()=>{window.__gifKeyCalls++;return 'mock-key-123'}");
  return a;
}
const click=(a,sel)=>a.ev(`document.querySelector(${JSON.stringify(sel)}).click()`);
const textClick=(a,sel,text)=>a.ev(`[...document.querySelectorAll(${JSON.stringify(sel)})].find(b=>b.textContent.trim()===${JSON.stringify(text)}).click()`);
test('Desktop actual media dock: shared composer, KLIPY consent, direct GIF send and receiver inert until consent',async()=>{
  const a=await app('gif_alice','Alice'),b=await app('gif_bob','Bob');
  await a.ev("(()=>{let s=document.querySelector('.search input');s.value='gif_bob';s.dispatchEvent(new Event('input'))})()");
  // Fresh accounts have no local chat yet. The search input shows a
  // distinct "Найти «gif_bob»" lookup row; clicking it authenticates the
  // remote BAG ID, creates the contact and opens the conversation.
  await a.until("!!document.querySelector('.chat-i[data-chat-focus=\"lookup:gif_bob\"]')");
  await click(a,'.chat-i[data-chat-focus="lookup:gif_bob"]');
  await a.until("__bag.openChat==='gif_bob'&&document.querySelector('.chat-h b')?.textContent==='Bob'&&!!document.querySelector('.composer textarea')");

  await click(a,'.composer button[aria-label="Эмодзи, GIF и стикеры"]');
  await a.until("!!document.querySelector('.bag-media-picker .art-tile')");
  await click(a,'.art-tile[aria-label="😀"]');await click(a,'.art-tile[aria-label="😃"]');
  assert.equal(await a.ev("document.querySelector('.composer textarea').value"),'😀😃');
  assert.equal(await a.ev("document.querySelector('.composer').getBoundingClientRect().bottom<=document.querySelector('.bag-media-picker').getBoundingClientRect().top+1"),true);
  await click(a,'.composer button[title="Отправить"]');await a.until("!document.querySelector('.bag-media-picker')");
  await b.until("[...document.querySelectorAll('.chat-i .prev')].some(x=>x.textContent.includes('😀😃'))");
  await b.until("!!document.querySelector('.chat-i[data-chat-focus=\"gif_alice\"]')");
  await click(b,'.chat-i[data-chat-focus="gif_alice"]');
  await b.until("__bag.openChat==='gif_alice'&&[...document.querySelectorAll('.msg .txt')].some(x=>x.textContent==='😀😃')");
  await click(a,'.composer button[aria-label="Эмодзи, GIF и стикеры"]');await textClick(a,'.art-tabs button','GIF');
  await a.until("document.querySelector('.klipy-body')?.textContent.includes('Перед подключением к KLIPY')");
  assert.equal(await a.ev('window.__gifKeyCalls'),0);
  await textClick(a,'.klipy-body button','Разрешить GIF KLIPY');await a.until("!!document.querySelector('.dlg .btn.primary')");
  await click(a,'.dlg .btn.primary');await a.until("document.querySelector('.klipy-cat[aria-label=Hello] img')?.naturalWidth>0");
  await click(a,'.klipy-cat[aria-label=Hello]');await a.until("document.querySelector('.klipy-tile[aria-label=\"Fixture GIF wide\"] img')?.naturalWidth>0");
  await click(a,'.klipy-tile[aria-label="Fixture GIF wide"]');await a.until("!document.querySelector('.bag-media-picker')&&document.querySelector('.msg.me .klipy-card img')?.naturalWidth>0");
  await b.until("document.querySelector('.klipy-card button')?.textContent==='Показать GIF'");
  assert.equal(await b.ev('window.__gifKeyCalls'),0);
  assert.equal(await b.ev("document.querySelector('.klipy-card img')===null"),true);
  assert.equal(await a.ev("[...(__bag.client.state.messages['gif_bob']||[])].filter(m=>m.text?.includes('KLIPY-ID: fixture-wide')).length"),1);
  assert.equal(await b.ev("document.querySelector('.klipy-card').textContent.includes('KLIPY-ID')"),false);
  await click(b,'.klipy-card button');await b.until("!!document.querySelector('.dlg .btn.primary')");await click(b,'.dlg .btn.primary');
  await b.until("document.querySelector('.klipy-card img')?.naturalWidth>0");
  // A custom local emoji uses the same encrypted attachment flow.
  await click(a,'.composer button[aria-label="Эмодзи, GIF и стикеры"]');
  await textClick(a,'.art-tools button','Создать');await a.until("!!document.querySelector('dialog.bag-art-creator[open]')");
  await a.ev("(()=>{const n=document.querySelector('.bag-art-creator input[placeholder=\"Название в коллекции\"]');n.value='Smoke custom';const t=document.querySelector('.bag-art-creator input[placeholder=\"Текст на картинке\"]');t.value='😀';t.dispatchEvent(new Event('input'))})()");
  await textClick(a,'.bag-art-creator button','Предпросмотр');await a.until("document.querySelector('.art-preview')?.naturalWidth>0");
  await textClick(a,'.bag-art-creator button','Сохранить');await a.until("!!document.querySelector('.art-tile[aria-label=\"Smoke custom\"] img')");
  await click(a,'.art-tile[aria-label="Smoke custom"]');
  await a.until("!document.querySelector('.bag-media-picker')&&(__bag.client.state.messages['gif_bob']||[]).some(m=>m.att?.name?.startsWith('bag-emoji_'))");
  await b.until("(__bag.client.state.messages['gif_alice']||[]).some(m=>m.att?.name?.startsWith('bag-emoji_'))");
});

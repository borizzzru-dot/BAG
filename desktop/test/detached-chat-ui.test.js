import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createRequire } from 'node:module';
const { launch }=createRequire(import.meta.url)('./smoke.cjs');
const PORT=20500+Math.floor(Math.random()*400);
const apps=[];let srv;
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
before(async()=>{
  srv=spawn(process.execPath,['server.js'],{cwd:new URL('../../server/',import.meta.url),env:{...process.env,PORT:String(PORT),HOST:'127.0.0.1',USERS_FILE:join(mkdtempSync(join(tmpdir(),'bag-chat-')),'users.json')},stdio:'ignore'});
  for(let i=0;i<50;i++){try{if((await fetch('http://127.0.0.1:'+PORT+'/health')).ok)return;}catch{}await sleep(200)}
  throw Error('fixture server not ready');
});
after(()=>{apps.forEach(a=>a.kill());srv?.kill();});
async function account(n,name,id){
  const a=await launch(9800+n,mkdtempSync(join(tmpdir(),'bag-detached-')),['--bag-focus-test']);apps.push(a);
  await a.until("!!document.querySelector('.onb')");
  await a.ev(`(()=>{const i=document.querySelectorAll('.onb input');i[0].value='ws://127.0.0.1:${PORT}';i[1].value=${JSON.stringify(name)};i[2].value='${id}';document.querySelector('.onb .btn.primary').click();})()`);
  await a.until("document.querySelector('.conn')?.textContent==='в сети'",20000);return a;
}
async function detach(a){
  await a.ev("document.querySelector('.call .cbtn[title=\"Ещё\"]').click()");
  await a.until("!!document.querySelector('.moremenu .mi[title=\"Чат в отдельном окне\"]')");
  await a.ev("document.querySelector('.moremenu .mi[title=\"Чат в отдельном окне\"]').click()");
  await a.until("!!document.querySelector('.detached-chat-placeholder')");
  await a.ev("window.chatFixture=window.open('','bag-chat')");
  await a.until("chatFixture&&!chatFixture.closed&&!!chatFixture.document.querySelector('.composer textarea')");
}
test('actual call menu detaches live chat, keeps transport and composer; child dialogs, send, close and hangup redock', {timeout:120000},async()=>{
  const a=await account(1,'Alice','detach_alice'),b=await account(2,'Bob','detach_bob');
  await a.ev("(()=>{const s=document.querySelector('.search input');s.value='detach_bob';s.dispatchEvent(new Event('input'))})()");
  await a.until("[...document.querySelectorAll('.chat-i')].some(x=>x.textContent.includes('detach_bob'))");
  await a.ev("[...document.querySelectorAll('.chat-i')].find(x=>x.textContent.includes('detach_bob')).click()");
  await a.until("document.querySelector('.chat-h b')?.textContent==='Bob'");
  await a.ev("(()=>{const t=document.querySelector('.composer textarea');t.value='initial';t.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));})()");
  await b.until("[...document.querySelectorAll('.chat-i .prev')].some(e=>e.textContent.includes('initial'))");
  await b.ev("[...document.querySelectorAll('.chat-i')].find(e=>e.textContent.includes('initial')).click()");
  await b.until("[...document.querySelectorAll('.msg .txt')].some(e=>e.textContent==='initial')");
  await a.ev("document.querySelector('.chat-h .ibtn[title=\"Видеозвонок\"]').click()");
  await b.until("!!document.querySelector('.incoming')",20000);
  await b.ev("[...document.querySelectorAll('.incoming .btn')].find(x=>x.textContent.startsWith('Ответить')).click()");
  await a.until("document.querySelector('.call video.remote')?.videoWidth>0",30000);
  await a.ev("window.oldClient=__bag.client;window.oldPc=__bag.calls.pc;window.oldChat=document.querySelector('.chat');window.oldComposer=document.querySelector('.composer textarea');oldComposer.value='detached draft';oldComposer.dispatchEvent(new Event('input'));oldComposer.setSelectionRange(1,5);");
  await detach(a);
  assert.equal(await a.ev("oldChat===chatFixture.document.querySelector('.chat')&&oldComposer===chatFixture.document.querySelector('.composer textarea')&&oldComposer.value==='detached draft'&&oldComposer.selectionStart===1&&oldComposer.selectionEnd===5&&oldClient===__bag.client&&oldPc===__bag.calls.pc"),true);
  // Attachment menu stays with its owning document; close by Esc in the same window.
  await a.ev("chatFixture.document.querySelector('.composer button[title=\"Прикрепить\"]').click()");
  await a.until("!!chatFixture.document.querySelector('.menu')&&!document.querySelector('.menu')");
  await a.ev("chatFixture.document.dispatchEvent(new chatFixture.KeyboardEvent('keydown',{key:'Escape',bubbles:true}))");
  await a.until("!chatFixture.document.querySelector('.menu')");
  await a.ev("chatFixture.document.querySelector('.composer button[title=\"Отправить\"]').click()");
  await b.until("[...document.querySelectorAll('.msg .txt')].some(x=>x.textContent==='detached draft')",20000);
  await b.ev("(()=>{const t=document.querySelector('.composer textarea');t.value='received during call';t.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));})()");
  await a.until("[...chatFixture.document.querySelectorAll('.msg .txt')].some(x=>x.textContent==='received during call')");
  await a.ev("oldComposer.value='keep after close';oldComposer.dispatchEvent(new Event('input'));chatFixture.close()");
  await a.until("chatFixture.closed&&document.querySelector('.composer textarea')===oldComposer&&oldComposer.value==='keep after close'");
  assert.equal(await a.ev("oldPc===__bag.calls.pc&&oldClient===__bag.client"),true);
  await detach(a);
  await a.ev("document.querySelector('.call .cbtn[title=\"Завершить\"]').click()");
  await a.until("chatFixture.closed&&document.querySelector('.composer textarea')===oldComposer&&!__bag.calls.busy");
  await b.until("!__bag.calls.busy");
  assert.equal(await a.ev("oldComposer.value==='keep after close'&&oldClient===__bag.client"),true);
});

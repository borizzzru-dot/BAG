import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdtempSync,rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createServer } from 'node:net';
import { createRequire } from 'node:module';
const { launch }=createRequire(import.meta.url)('./smoke.cjs');
const JPEG='/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/2wBDAQkJCQwLDBgNDRgyIRwhMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjL/wAARCAAQABADASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwDnaKKK9I+WP//Z';
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
const port=()=>new Promise(resolve=>{const s=createServer();s.listen(0,'127.0.0.1',()=>{const p=s.address().port;s.close(()=>resolve(p));});});
const clickText=(a,selector,label)=>a.ev(`(()=>{const e=[...document.querySelectorAll(${JSON.stringify(selector)})].find(x=>x.textContent.trim()===${JSON.stringify(label)});if(!e)throw Error('Missing button '+${JSON.stringify(label)});e.click();})()`);

test('Windows social UI: real Electron profile/avatars, contacts and Android-shaped story viewing', {timeout:90000},async()=>{
  const p=await port(),dir=mkdtempSync(join(tmpdir(),'bag-social-ui-'));let a,raw;const url='ws://127.0.0.1:'+p;
  const server=spawn(process.execPath,['server.js'],{cwd:new URL('../../server/',import.meta.url),env:{...process.env,PORT:String(p),HOST:'127.0.0.1',USERS_FILE:join(dir,'u.json')},stdio:'ignore'});
  try{
    for(let i=0;i<40;i++){try{if((await fetch('http://127.0.0.1:'+p+'/health')).ok)break;}catch{}await sleep(200);}
    // Android-shaped peer posts a true JPEG over the existing server status protocol.
    const events=[];raw=new WebSocket(url);await new Promise((r,j)=>{raw.onopen=r;raw.onerror=j;});raw.onmessage=e=>events.push(JSON.parse(e.data));
    const send=o=>raw.send(JSON.stringify(o));send({type:'hello',id:'social_android',name:'Android Fixture',token:crypto.randomUUID(),device:'Android',durableAck:true});
    for(let i=0;i<50&&!events.some(m=>m.type==='hello-ok');i++)await sleep(50);
    assert.ok(events.some(m=>m.type==='hello-ok'));
    send({type:'avatar',data:JPEG});
    send({type:'status',sid:'story_first',text:'Первый статус',img:JPEG,color:0x177c88,opId:'op_first'});
    await sleep(50);send({type:'status',sid:'story_second',text:'Следующий статус',color:0x7f33cc,opId:'op_second'});
    a=await launch(0,join(dir,'electron'));await a.until('!!document.querySelector(".onb")');
    await a.ev(`(()=>{const i=document.querySelectorAll('.onb input');i[0].value=${JSON.stringify(url)};i[1].value='Windows Social';i[2].value='social_desktop';document.querySelector('.onb .btn.primary').click();})()`);
    await a.until(`document.querySelector('.conn')?.textContent==='в сети'`,20000);
    // Real contact panel search by ID; selected avatar arrives from the server.
    await clickText(a,'.social-nav button','Контакты');
    await a.ev(`(()=>{const q=document.querySelector('dialog[open] .inp');q.value='social_android';q.dispatchEvent(new Event('input'));})()`);
    await clickText(a,'dialog[open] button','Найти @social_android');
    await a.until(`!!document.querySelector('dialog[open] .avatar-photo')`);
    await clickText(a,'dialog[open] button','Написать');
    await a.until(`document.querySelector('.chat-h b')?.textContent==='Android Fixture'`);
    await a.until(`!!document.querySelector('.chat-h .avatar-photo')`);
    // Open own profile and change bio/own actual avatar (local JPEG is decoded and re-encoded).
    await a.ev(`document.querySelector('.side-h .me').click()`);
    await a.until(`document.querySelector('.social-profile')`);
    await a.ev(`(()=>{const b=document.querySelector('.pane textarea');b.value='Локальное описание';const i=document.querySelector('.social-profile input[type=file]');const dt=new DataTransfer();dt.items.add(new File([Uint8Array.from(atob(${JSON.stringify(JPEG)}),c=>c.charCodeAt(0))],'avatar.jpg',{type:'image/jpeg'}));i.files=dt.files;i.dispatchEvent(new Event('change'));})()`);
    await a.until(`!!document.querySelector('.social-profile .avatar-photo')`,15000);
    await a.ev(`document.querySelector('.pane input.inp').value='Windows Updated'`);
    await clickText(a,'.pane button','Сохранить профиль');
    await a.until(`__bag.client.state.profile.bio==='Локальное описание' && __bag.client.state.profile.name==='Windows Updated' && __bag.client.conn==='online'`,15000);
    // Local save can precede the server's reconnect/profile update. Repeat the read-only lookup so the assertion tests eventual propagation, not one early response.
    for(let i=0;i<50&&!events.some(m=>m.type==='lookup-result'&&m.name==='Windows Updated');i++){send({type:'lookup',id:'social_desktop'});await sleep(200);}
    assert.ok(events.some(m=>m.type==='lookup-result'&&m.name==='Windows Updated'),'profile name must propagate to server within 10s');
    assert.equal(await a.ev(`!![...document.querySelectorAll('.pane button')].find(x=>x.textContent==='Копировать BAG ID')`),true);
    await a.ev(`document.querySelector('.dlg-h button[title="Закрыть"]').click()`);
    // Stories from the actual subscribed Android-shaped peer; sequential rendering via real DOM/JPEG.
    await clickText(a,'.social-nav button','Истории');
    await a.until(`[...document.querySelectorAll('dialog[open] .social-story-entry')].some(x=>x.textContent.includes('Android Fixture'))`);
    await a.ev(`[...document.querySelectorAll('dialog[open] .social-story-entry')].find(x=>x.textContent.includes('Android Fixture')).click()`);
    await a.until(`document.querySelector('dialog[open] .story-caption')?.textContent==='Первый статус' && document.querySelector('dialog[open] .story-view img')?.naturalWidth>0`);
    // Autoplay goes to the second status without extra clicks; pause available.
    await a.until(`document.querySelector('dialog[open] .story-caption')?.textContent==='Следующий статус'`,10000);
    await clickText(a,'dialog[open] button','Пауза');await sleep(6500);
    assert.equal(await a.ev(`document.querySelector('dialog[open] .story-caption')?.textContent`),'Следующий статус');
    // Revocation removes the story and immediately closes viewer instead of keeping stale private pixels.
    send({type:'privacy',storyAudience:'contacts',storyContacts:[],storyAudienceUpdate:true,storyContactsUpdate:true});
    await a.until(`!document.querySelector('dialog[open] .story-view')`);
    // Actual archive/pin actions available on context menu and preserve chat record.
    await a.ev(`(()=>{const r=[...document.querySelectorAll('.chat-i')].find(x=>x.textContent.includes('Android Fixture'));r.dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,cancelable:true,clientX:120,clientY:200}));})()`);
    await a.until(`[...document.querySelectorAll('.menu *')].some(x=>x.textContent==='Закрепить чат')`);
    await clickText(a,'.menu button','Закрепить чат');
    await a.until(`__bag.client.state.chats.social_android.pinned===true`);
    await a.ev(`(()=>{const r=[...document.querySelectorAll('.chat-i')].find(x=>x.textContent.includes('Android Fixture'));r.dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,cancelable:true,clientX:120,clientY:200}));})()`);
    await clickText(a,'.menu button','В архив');
    await a.until(`__bag.client.state.chats.social_android.archived===true`);
    await clickText(a,'.social-nav button','Архив');
    await a.until(`[...document.querySelectorAll('.chat-i')].some(x=>x.textContent.includes('Android Fixture'))`);
    // Integrated durable client must offer confirmed publication. A missing
    // delivery hook is a test failure, never a skipped feature.
    assert.equal(await a.ev(`__bag.client.social.durable`),true);
    await clickText(a,'.social-nav button','Истории');await clickText(a,'dialog[open] button','Новая история');
    await a.ev(`(()=>{const t=document.querySelector('dialog[open] textarea');t.value='Windows guarded status';t.dispatchEvent(new Event('input'));})()`);
    await clickText(a,'dialog[open] button','Опубликовать');
    await a.until(`__bag.client.social.list.some(x=>x.text==='Windows guarded status'&&x.author==='social_desktop')`);
  }finally{a?.kill();try{raw?.close();}catch{}server.kill();await sleep(150);rmSync(dir,{recursive:true,force:true});}
});

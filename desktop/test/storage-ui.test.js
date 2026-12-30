// Real Chromium IndexedDB + real OS secret service, isolated synthetic profile.
import {test} from 'node:test';import assert from 'node:assert/strict';
import {mkdtempSync,rmSync} from 'node:fs';import {tmpdir} from 'node:os';import {join} from 'node:path';import {createRequire} from 'node:module';
const {launch}=createRequire(import.meta.url)('./smoke.cjs');
test('legacy IndexedDB migration, interruption recovery, opaque ciphertext and bounded attachments',async()=>{
  const dir=mkdtempSync(join(tmpdir(),'bag-storage-ui-'));let a;
  try{
    a=await launch(19888,dir);await a.until('!!document.querySelector(".onb")',20000);
    const result=await a.ev(`(async()=>{
      const store=await import('app://bag/ui/store.js');
      await store.wipe(native);
      const old=await new Promise((res,rej)=>{const r=indexedDB.open('bag-desktop',1);r.onupgradeneeded=()=>r.result.createObjectStore('kv');r.onsuccess=()=>res(r.result);r.onerror=()=>rej(r.error);});
      const fixture={profile:{id:'fixture_owner',name:'Fixture',pub:'fixture-pub'},serverUrl:'wss://example.invalid',chats:{fixture_peer:{}},contacts:[]};
      const oldMessage={id:'fixture_msg',text:'migration plaintext sentinel',fromMe:false,status:'delivered',att:{kind:'file',name:'fixture.bin',mime:'application/octet-stream',has:true}};
      await new Promise((res,rej)=>{const t=old.transaction('kv','readwrite'),s=t.objectStore('kv');s.put(fixture,'meta');s.put([oldMessage],'m:fixture_peer');s.put(btoa('fixture bytes'),'b:fixture_msg');s.put('unknown','fixture_bad');t.oncomplete=res;t.onerror=rej;});old.close();
      await native.secretSet({priv:'fixture-private',token:'fixture-token',id:'fixture_owner',name:'Fixture',pub:'fixture-pub',serverUrl:'wss://example.invalid'});
      const blocked=await store.loadStateEx(native);
      if(blocked.problem!=='idb')throw Error('Malformed migration must fail closed');
      const old2=await new Promise((res,rej)=>{const r=indexedDB.open('bag-desktop',1);r.onsuccess=()=>res(r.result);r.onerror=()=>rej(r.error);});
      const original=await new Promise((res,rej)=>{const t=old2.transaction('kv','readonly'),r=t.objectStore('kv').get('m:fixture_peer');r.onsuccess=()=>res(r.result);r.onerror=rej;});
      if(original[0].text!=='migration plaintext sentinel')throw Error('Original migration data lost');
      await new Promise((res,rej)=>{const t=old2.transaction('kv','readwrite');t.objectStore('kv').delete('fixture_bad');t.oncomplete=res;t.onerror=rej;});old2.close();
      const restored=await store.loadStateEx(native);
      if(restored.st?.messages.fixture_peer[0].text!=='migration plaintext sentinel')throw Error('History not recovered');
      if(await store.getBlob('fixture_msg')!==btoa('fixture bytes'))throw Error('Legacy attachment not recovered');
      const io=store.createAttachmentIO(native),bytes=new Uint8Array(700000);for(let i=0;i<bytes.length;i++)bytes[i]=i%251;
      const staged=await io.stage({id:'fixture_owner:fixture_peer:large',bytes,kind:'file',name:'large.bin',mime:'application/octet-stream',size:bytes.length});
      if(staged.size!==bytes.length||!(await io.getBlob('fixture_owner:fixture_peer:large')).size)throw Error('Attachment not committed');
      const part=await io.read('fixture_owner:fixture_peer:large',262100,400);
      if(!part.every((v,i)=>v===bytes[262100+i]))throw Error('Chunk cross-boundary read failed');
      await io.writeChunk('corrupt_test',0,new Uint8Array([1,2,3]));
      if(await io.commit('corrupt_test',{size:3,sha256:'0'.repeat(64)}))throw Error('Invalid attachment hash committed');
      await io.discard('corrupt_test');
      if(await io.hasChunk('corrupt_test',0,3))throw Error('Staging not discarded');
      const st=restored.st;st.messages.fixture_peer.push({id:'new_fixture',text:'new plaintext sentinel',fromMe:true,status:'sending'});
      if(await store.saveState(native,st)!==true)throw Error('Durable save failed');
      // Inject a failing crypto boundary only in this disposable test caller:
      // production store must reject, and no uncommitted row may appear.
      st.messages.fixture_peer.push({id:'failed_fixture',text:'uncommitted fixture'});
      let rejected=false;try{await store.saveState({...native,dataSeal:async()=>{throw Error('synthetic failure')}},st);}catch(_){rejected=true;}
      if(!rejected)throw Error('Storage failure reported success');
      const again=await store.loadStateEx(native);
      if(again.st.messages.fixture_peer.length!==2)throw Error('Failed save changed durable history');
      const list=await indexedDB.databases();
      if(list.some(v=>v.name==='bag-desktop'))throw Error('Legacy plaintext DB not retired');
      const d=await new Promise((res,rej)=>{const r=indexedDB.open('bag-desktop-encrypted-v1',1);r.onsuccess=()=>res(r.result);r.onerror=rej;});
      const raw=await new Promise((res,rej)=>{const t=d.transaction('kv','readonly'),s=t.objectStore('kv'),keys=s.getAllKeys(),values=s.getAll();t.oncomplete=()=>res({keys:keys.result,values:values.result});t.onerror=rej;});d.close();
      if(!raw.keys.every(k=>/^[a-f0-9]{64}$/.test(k)))throw Error('Clear metadata keys');
      for(const x of raw.values){const clear=new TextDecoder().decode(x);if(clear.includes('plaintext sentinel')||clear.includes('fixture bytes'))throw Error('Clear content in new DB');}
      return {history:true,attachments:true,opaque:true,recovery:true};
    })()`);
    assert.deepEqual(result,{history:true,attachments:true,opaque:true,recovery:true});
  }finally{try{if(a)await a.closeGracefully();}finally{a?.kill();rmSync(dir,{recursive:true,force:true,maxRetries:10,retryDelay:150});}}
});

import test from 'node:test';
import assert from 'node:assert/strict';
import {parseReference,referenceText,categories,page,categoryFormat,mediaUrl,createKlipyService,LIMIT,safeImage} from '../src/core/klipy.js';
import {encodeLocalGif,oneAnimatedEmoji,emojiClusterCount} from '../src/core/local-art.js';

const gif='https://static.klipy.com/ii/test/wide.gif?token=exact%2Bvalue';
const cover='https://api.klipy.com/assets/images/category/Hello.jpg';
const ref={url:gif,slug:'fixture-wide',title:'Hello',credit:'Fixture creator'};
const pngHeader=(w,h)=>{const b=new Uint8Array(24);b.set([137,80,78,71,13,10,26,10,0,0,0,13,73,72,68,82]);const v=new DataView(b.buffer);v.setUint32(16,w);v.setUint32(20,h);return b};
test('Android GIF reference round-trip preserves literal URL and harmless metadata',()=>{
  assert.deepEqual(parseReference(referenceText(ref)),ref);
  assert.equal(parseReference(referenceText(ref).replace('static.klipy.com','evil.test')),null);
  assert.equal(parseReference(referenceText(ref)+'\nextra'),null);
  assert.equal(parseReference(referenceText(ref).replace('Hello','Hello\u202e')),null);
  assert.equal(mediaUrl('https://static.klipy.com@evil.test/x.gif'),false);
  assert.equal(mediaUrl('https://static.klipy.com:444/x.gif'),false);
  assert.equal(categoryFormat('https://api.klipy.com/private.png'),null);
});
test('provider category/result slots and exact order preserved; safe cover absent fallback',()=>{
  const a=categories({result:true,data:{categories:[{category:'Hello',query:'hello',preview_url:cover},{category:'Lol',query:'lol',preview_url:'https://evil.test/image.png'}]}});
  assert.deepEqual(a,[{title:'Hello',query:'hello',cover},{title:'Lol',query:'lol',cover:null}]);
  const v={url:gif,width:200,height:100,size:512};
  const rows=[{type:'gif',slug:'one',title:'First',username:'author',file:{xs:{gif:v},md:{gif:v}}},{type:'gif',slug:'two',title:'Second',file:{}}];
  const r=page({result:true,data:{current_page:1,data:rows,has_next:false}},1);
  assert.deepEqual(r.items.map(x=>x.slug),['one','two']);
  assert.equal(r.items[0].aspect,2);assert.equal(r.items[0].url,gif);assert.equal(r.items[0].thumb,gif);assert.equal(r.items[1].url,null);
});
test('all KLIPY traffic is consent-gated, direct, bounded, and not redirected/cached',async()=>{
  const requests=[];
  const svc=createKlipyService(async(url,opts)=>{
    requests.push([url,opts]);
    if(url===cover)return new Response(pngHeader(1200,800),{headers:{'Content-Type':'image/png'}});
    if(url.endsWith('/gifs/share/fixture-wide'))return new Response(JSON.stringify({result:true}),{headers:{'Content-Type':'application/json'}});
    return new Response(JSON.stringify({result:true,data:{categories:[{category:'Hello',query:'hello',preview_url:cover}]}}),{headers:{'Content-Type':'application/json'}});
  });
  assert.equal((await svc.request({op:'media',id:'a',kind:'category',url:cover})).ok,false);assert.equal(requests.length,0);
  assert.equal(svc.setKey('mock-key-123'),false);
  svc.setConsent(true);assert.equal(svc.setKey('mock-key-123'),true);
  assert.equal((await svc.request({op:'categories',id:'b',locale:'ru_RU'})).ok,true);
  const c=await svc.request({op:'media',id:'c',kind:'category',url:cover});assert.equal(c.ok,true);assert.equal(c.width,1200);
  const share=await svc.request({op:'share',id:'s',slug:ref.slug,q:'hello',customer:'00000000-0000-4000-8000-000000000001'});
  assert.equal(share.data,true);assert.equal(requests.filter(([u])=>u.includes('/share/')).length,1);
  assert.equal((await svc.request({op:'media',id:'d',kind:'full',url:'https://evil.test/a.gif'})).ok,false);
  assert.ok(requests.every(([u,o])=>u.startsWith('https://api.klipy.com/')&&o.redirect==='error'&&o.cache==='no-store'&&o.credentials==='omit'&&o.headers['Cache-Control']==='no-store'));
  svc.setConsent(false);assert.equal((await svc.request({op:'categories',id:'e'})).ok,false);assert.equal(requests.length,3);
});
test('image headers enforce MIME and dimension boundaries',()=>{
  assert.deepEqual(safeImage(pngHeader(1200,800),['image/png'],2048),{mime:'image/png',width:1200,height:800});
  assert.throws(()=>safeImage(pngHeader(1200,800),['image/png'],1024));
  assert.throws(()=>safeImage(pngHeader(1,1),['image/gif'],2048));
  assert.throws(()=>safeImage(new Uint8Array(100),['image/png'],2048));
});
test('revocation aborts the in-flight media request without returning bytes',async()=>{
  let released=false;
  const service=createKlipyService(async(_url,{signal})=>new Promise((res,rej)=>signal.addEventListener('abort',()=>{released=true;rej(Error('abort'))},{once:true})));
  service.setConsent(true);
  const p=service.request({op:'media',id:'a',kind:'category',url:cover});service.setConsent(false);
  assert.equal((await p).ok,false);assert.equal(released,true);
});
test('local GIF creator creates a bounded looping GIF89a animation; unicode remains compatible',()=>{
  const w=144,h=144, frames=Array.from({length:8},(_,n)=>Uint8Array.from({length:w*h*4},(_,i)=>i%4===3?255:(n*50+i%4*30)%256));
  const b=encodeLocalGif(w,h,frames,30);assert.equal(Buffer.from(b.subarray(0,6)).toString(),'GIF89a');assert.equal(b.at(-1),0x3b);assert.ok(b.length<LIMIT.thumbnail);
  assert.deepEqual(safeImage(b,['image/gif'],144),{mime:'image/gif',width:144,height:144});
  assert.throws(()=>encodeLocalGif(145,144,frames));assert.equal(oneAnimatedEmoji('😀'),true);assert.equal(oneAnimatedEmoji('😀🙂'),false);assert.equal(emojiClusterCount('👩‍💻 👍🏽 🇷🇺'),3);assert.equal(emojiClusterCount('hello 😀'),0);
});

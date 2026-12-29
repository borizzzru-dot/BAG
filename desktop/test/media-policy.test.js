import {test} from 'node:test';
import assert from 'node:assert/strict';
import {sniffMedia,declaredMediaKind,isActiveMedia,inspectMediaBlob,safeMediaName,permitsMediaExtension,squareCrop,recorderMime,localGallery,MEDIA_LIMIT} from '../src/core/media-policy.js';

const b=s=>Uint8Array.from([...s].map(x=>x.charCodeAt(0)));
const png=Uint8Array.from([137,80,78,71,13,10,26,10,0]);
const mp4=Uint8Array.from([0,0,0,24,...b('ftypisom'),0,0,2,0,...b('isommp42')]);

test('recognizes passive signatures, not just a claimed MIME or extension',async()=>{
  assert.equal(sniffMedia(png,'picture.png','image/png').mime,'image/png');
  assert.equal(sniffMedia(mp4,'clip.mp4','video/mp4').kind,'video');
  assert.equal(sniffMedia(Uint8Array.from([0x1a,0x45,0xdf,0xa3,...b('webm')]),'clip.webm','video/webm').mime,'video/webm');
  assert.equal(sniffMedia(b('<html><script>'), 'fake.jpg','image/jpeg'),null);
  assert.equal(sniffMedia(b('MZbad'), 'fake.mp4','video/mp4'),null);
  assert.equal(sniffMedia(png,'payload.exe','image/png'),null);
  assert.equal(sniffMedia(png,'picture.png','image/svg+xml'),null);
  assert.equal(sniffMedia(Uint8Array.from([0,0,0,255,...b('ftypisom')]),'clip.mp4','video/mp4'),null);
  assert.equal(await inspectMediaBlob(new Blob([png]),'picture.png','image/png').then(x=>x.kind),'image');
  assert.equal(await inspectMediaBlob({size:MEDIA_LIMIT+1},'picture.png','image/png'),null);
});
test('only passive metadata candidates appear in photo/video gallery',()=>{
  assert.equal(declaredMediaKind({kind:'file',name:'bag-sticker_1.png',mime:'image/png'}),'image');
  assert.equal(declaredMediaKind({kind:'file',name:'clip.webm',mime:'video/webm'}),'video');
  assert.equal(declaredMediaKind({kind:'voice',name:'voice.webm',mime:'audio/webm'}),'');
  assert.equal(declaredMediaKind({kind:'photo',name:'fake.html',mime:'image/png'}),'');
  assert.ok(isActiveMedia('anything.svg','image/svg+xml'));
  const messages=[
    {id:'local',att:{kind:'photo',name:'p.jpg',has:true}},
    {id:'selected',att:{kind:'file',name:'v.mp4',remoteSha256:'a'.repeat(64)}},
    {id:'remote-other',att:{kind:'photo',name:'other.jpg',remoteSha256:'b'.repeat(64),storageId:'not-local'}},
    {id:'other-chat-document',att:{kind:'file',name:'paper.pdf',has:true}},
  ];
  assert.deepEqual(localGallery(messages,'selected').map(m=>m.id),['local','selected']);
});
test('safe external save filename cannot run active content or reserved devices',()=>{
  const media=sniffMedia(png,'picture.png','image/png');
  assert.equal(safeMediaName('..\\..\\image.jpg.exe',media),'image.jpg.png');
  assert.equal(safeMediaName('CON.jpg',media),'media.png');
  assert.equal(safeMediaName('bad:name?.jpg',media),'bad_name_.png');
  assert.equal(permitsMediaExtension('photo.png',media),true);
  assert.equal(permitsMediaExtension('photo.png.exe',media),false);
  assert.equal(permitsMediaExtension('photo.png:payload.exe',media),false);
  assert.equal(permitsMediaExtension('NUL.png',media),false);
  assert.equal(permitsMediaExtension('photo.png ',media),false);
});
test('square crop uses centered actual video dimensions and recorder fallback is explicit',()=>{
  assert.deepEqual(squareCrop(640,480),{sx:80,sy:0,sw:480,sh:480});
  assert.deepEqual(squareCrop(480,640),{sx:0,sy:80,sw:480,sh:480});
  assert.equal(squareCrop(0,480),null);
  assert.equal(recorderMime(x=>x==='video/webm;codecs=vp8,opus'),'video/webm;codecs=vp8,opus');
  assert.equal(recorderMime(()=>false),'');
});

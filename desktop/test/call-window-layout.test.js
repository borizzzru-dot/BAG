import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {newWindowLayout,changeMode,normalizeFloat,placeFloat,windowRole,videoOnlyStream,selectWorkspaceFeeds,visibleWorkspaceFeeds,compactSelfRole,presentationGain,measuredVideoLabel,canSwitchShare,selectAutoRole} from '../src/ui/call-window-layout.js';
const {fitPresentationBounds}=createRequire(import.meta.url)('../window-bounds.js');
test('per-call view state is separate by role and reset for the next call',()=>{
 const l=newWindowLayout();assert(changeMode(l,'remote','pop'));assert(changeMode(l,'screen','min'));assert(changeMode(l,'local','off'));
 assert.deepEqual(l.modes,{remote:'pop',screen:'min',local:'off',localScreen:'show'});
 assert.equal(changeMode(l,'bad','pop'),false);assert.equal(changeMode(l,'remote','capture'),false);
 assert.deepEqual(newWindowLayout().modes,{remote:'show',screen:'show',local:'show',localScreen:'show'});
 assert.equal(windowRole('self'),'local');assert.equal(windowRole('screen'),'screen');assert.equal(windowRole('camera'),'remote');
});
test('movement preserves normalized position and clamps against header/control bar after resize',()=>{
 const a={width:1000,height:700},b={width:200,height:120},insets={left:10,right:10,top:65,bottom:104};
 const p=normalizeFloat(a,b,{x:500,y:300},insets);assert.deepEqual(placeFloat(a,b,p,insets),{x:500,y:300});
 const q=placeFloat({width:550,height:420},b,p,insets);assert(q.x>=10&&q.x+b.width<=540&&q.y>=65&&q.y+b.height<=316);
 const edge=normalizeFloat(a,b,{x:-2000,y:99999},insets);assert.deepEqual(edge,{x:0,y:1});
 assert.deepEqual(placeFloat({width:160,height:100},b,edge,insets),{x:0,y:0});
});
test('window geometry uses DIP work area of the selected monitor including negative coordinates',()=>{
 const min={minWidth:200,minHeight:140},left={x:-1920,y:0,width:1920,height:1040};
 const saved={x:-1700,y:300,width:450,height:290};assert.deepEqual(fitPresentationBounds(saved,left,min),saved);
 assert.deepEqual(fitPresentationBounds({...saved,x:-2800,y:1500,width:3000,height:2000},left,min),left);
 const current={x:0,y:0,width:1280,height:680};assert.deepEqual(fitPresentationBounds(saved,current,min),{x:0,y:300,width:450,height:290});
});
test('presentation mirrors only a live video track, reusing stream with no audio or track stopping',()=>{
 const prior=globalThis.MediaStream;globalThis.MediaStream=class{constructor(tracks){this.tracks=tracks}};
 try{let stops=0;const t={readyState:'live',stop:()=>stops++},src={getVideoTracks:()=>[t],getAudioTracks:()=>[{kind:'audio'}]},cache={};
  const first=videoOnlyStream(src,cache);assert.deepEqual(first.tracks,[t]);assert.equal(videoOnlyStream(src,cache),first);
  t.readyState='ended';assert.equal(videoOnlyStream(src,cache),null);assert.equal(stops,0);
 }finally{globalThis.MediaStream=prior;}
});

test('workspace supports four stable tracks, independent focus/pop and camera-to-screen auto fallback',()=>{
 const l=newWindowLayout(),src={remote:{},screen:{},local:{},localScreen:{}};
 assert.deepEqual(selectWorkspaceFeeds(l,src),{available:['remote','screen','local','localScreen'],focus:'screen',grid:true});
 l.focused='localScreen';l.workspaceGrid=false;
 assert.deepEqual(selectWorkspaceFeeds(l,src),{available:['remote','screen','local','localScreen'],focus:'localScreen',grid:false});
 assert.equal(windowRole('localScreen'),'localScreen');assert(changeMode(l,'localScreen','pop'));
 assert.equal(selectWorkspaceFeeds(l,src).focus,'screen');
 assert.equal(selectAutoRole(l,src),'remote');assert.equal(selectAutoRole(l,src,{remote:true}),'screen');
 assert(changeMode(l,'remote','off'));assert.equal(selectAutoRole(l,src),'screen');
 assert.equal(selectAutoRole(l,{local:{},localScreen:{}}),null);
 assert.deepEqual(selectWorkspaceFeeds(newWindowLayout(),{screen:{},localScreen:{}}).available,['screen','localScreen']);
});


test('focus filmstrip is presentation-only and restores all enabled tracks without resetting tile modes',()=>{
 const l=newWindowLayout(),sources={remote:{},screen:{},local:{},localScreen:{}};
 l.focused='screen';l.workspaceGrid=false;l.workspaceMembers=false;
 const selection=selectWorkspaceFeeds(l,sources);
 assert.deepEqual(visibleWorkspaceFeeds(l,selection),['screen']);
 assert.deepEqual(selection.available,['remote','screen','local','localScreen']);
 l.workspaceMembers=true;
 assert.deepEqual(visibleWorkspaceFeeds(l,selectWorkspaceFeeds(l,sources)),selection.available);
 assert.deepEqual(visibleWorkspaceFeeds(l,selectWorkspaceFeeds(l,sources,true),true,false),['screen']);
 assert.deepEqual(visibleWorkspaceFeeds(l,selectWorkspaceFeeds(l,sources,true),true,true),selection.available);
 assert(changeMode(l,'screen','pop'));l.workspaceMembers=false;
 assert.deepEqual(visibleWorkspaceFeeds(l,selectWorkspaceFeeds(l,sources)),['remote']);
 l.workspaceGrid=true;
 assert.deepEqual(visibleWorkspaceFeeds(l,selectWorkspaceFeeds(l,sources)),['remote','local','localScreen']);
 assert.equal(l.modes.screen,'pop');
 assert.equal(newWindowLayout().workspaceMembers,true);
});

test('collapsed participant strip keeps optional self view without modifying tracks',()=>{
 const l=newWindowLayout(),sources={remote:{},screen:{},local:{}};
 l.focused='screen';l.workspaceGrid=false;l.workspaceMembers=false;
 assert.equal(compactSelfRole(l,selectWorkspaceFeeds(l,sources)),'local');
 l.workspaceSelf=false;assert.equal(compactSelfRole(l,selectWorkspaceFeeds(l,sources)),null);
 l.workspaceSelf=true;assert.equal(compactSelfRole(l,selectWorkspaceFeeds(l,sources),true),null);
 l.focused='local';assert.equal(compactSelfRole(l,selectWorkspaceFeeds(l,sources)),null);
});

test('screen-only ducking and mute preserve the user voice and screen volume settings',()=>{
 const l=newWindowLayout();assert.equal(presentationGain('sys',80,l,true),.8);
 l.ducking=true;l.duckStrength=50;assert.equal(presentationGain('sys',80,l,true),.4);
 assert.equal(presentationGain('voice',70,l,true),.7);assert.equal(presentationGain('sys',80,l,false),.8);
 l.screenMuted=true;assert.equal(presentationGain('sys',80,l,false),0);assert.equal(presentationGain('voice',70,l,true),.7);
});
test('video readout is decoded geometry and measured playback FPS only',()=>{
 const cache={},v={srcObject:{},videoWidth:180,videoHeight:400,getVideoPlaybackQuality:()=>({totalVideoFrames:20})};
 assert.equal(measuredVideoLabel(v,cache,1000),'180 × 400');
 v.getVideoPlaybackQuality=()=>({totalVideoFrames:44});
 assert.equal(measuredVideoLabel(v,cache,2000),'180 × 400 · 24 FPS');
 v.videoWidth=320;v.videoHeight=180;v.srcObject={};assert.equal(measuredVideoLabel(v,cache,2500),'320 × 180');
 v.srcObject=null;assert.equal(measuredVideoLabel(v,cache,2600),'');
});

test('active stream source selection requires freshly confirmed main-window exclusion',()=>{
 assert.equal(canSwitchShare(false,null),true);
 for(const state of [null,{}, {exclude:false,mainProtected:true},{exclude:true,mainProtected:false}])assert.equal(canSwitchShare(true,state),false);
 assert.equal(canSwitchShare(true,{exclude:true,mainProtected:true}),true);
});

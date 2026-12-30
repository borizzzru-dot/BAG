// Presentation only. No MediaStreamTrack mutation, signaling or devices.
export const WINDOW_ROLES=['remote','screen','local','localScreen'];
export const ROLE_LABELS={remote:'Камера собеседника',screen:'Экран собеседника',local:'Моя камера',localScreen:'Мой экран'};
export const MODES=['show','min','off','pop'];
export function newWindowLayout(){return {modes:{remote:'show',screen:'show',local:'show',localScreen:'show'},grid:false,workspaceGrid:true,workspaceMembers:true,workspaceSelf:true,workspaceNonVideo:true,screenMuted:false,ducking:false,duckStrength:60,focused:null,positions:{}}}
export function changeMode(layout,role,mode){
  if(!WINDOW_ROLES.includes(role)||!MODES.includes(mode))return false;
  layout.modes[role]=mode;return true;
}
const clamp=(v,min,max)=>Math.max(min,Math.min(max,v));
export function floatRange(area,box,inset={}) {
  const l=Math.min(Math.max(0,inset.left||0),Math.max(0,area.width-box.width)),
    t=Math.min(Math.max(0,inset.top||0),Math.max(0,area.height-box.height));
  const r=Math.max(l,area.width-box.width-Math.max(0,inset.right||0)), b=Math.max(t,area.height-box.height-Math.max(0,inset.bottom||0));
  return {l,t,x:r-l,y:b-t};
}
export function normalizeFloat(area,box,point,inset){
  const r=floatRange(area,box,inset);
  return {x:r.x?clamp((point.x-r.l)/r.x,0,1):0,y:r.y?clamp((point.y-r.t)/r.y,0,1):0};
}
export function placeFloat(area,box,pos,inset){
  const r=floatRange(area,box,inset);
  return {x:Math.round(r.l+r.x*clamp(Number(pos?.x)||0,0,1)),y:Math.round(r.t+r.y*clamp(Number(pos?.y)||0,0,1))};
}
export function windowRole(role){return role==='self'?'local':role==='camera'?'remote':role==='screen'?'screen':role==='localScreen'?'localScreen':null;}
export function videoOnlyStream(stream,cache){
  const track=stream?.getVideoTracks().find(t=>t.readyState==='live');
  if(!track){cache.track=null;cache.stream=null;return null;}
  if(cache.track!==track){cache.track=track;cache.stream=new MediaStream([track]);}
  return cache.stream;
}

// Deterministic roles are a view policy, never a peer or capture lifecycle.
export function selectWorkspaceFeeds(layout,sources,immersive=false){
  const available=WINDOW_ROLES.filter(role=>!!sources?.[role]&&layout.modes[role]==='show'&&(role!=='local'||layout.workspaceSelf!==false));
  // Screen shares take focus by default; manual focus survives mute and refresh.
  const priority=['screen','remote','localScreen','local'];
  const focus=available.includes(layout.focused)?layout.focused:priority.find(role=>available.includes(role))||null;
  return {available,focus,grid:!immersive&&layout.workspaceGrid!==false&&available.length>1};
}
// A compact focus presentation can hide the other tiles temporarily without
// altering their modes, muting tracks or affecting any other presentation.
export function visibleWorkspaceFeeds(layout,selection,immersive=false,hasSharing=false){
  return !selection.grid&&selection.focus&&(layout.workspaceMembers===false||immersive&&!hasSharing)
    ? [selection.focus] : selection.available;
}
export function selectAutoRole(layout,sources,popped={}){
  // Prefer peer camera as before; watching a shared screen remains useful
  // if the camera is disabled, detached or hidden.
  return ['remote','screen'].find(role=>sources?.[role]&&layout.modes[role]==='show'&&!popped[role])||null;
}

// Keep an optional small self-view when the participant strip is collapsed.
export function compactSelfRole(layout, selection, immersive=false) {
  return !immersive&&!selection.grid&&layout.workspaceMembers===false&&
    selection.focus!=='local'&&selection.available.includes('local')?'local':null;
}

// Audio ducking never mutates the stored voice or screen gain. Only the
// existing screen-output sink is affected; no voice signal means no ducking.
export function presentationGain(kind,base,layout,speaking=false){
 const n=Number(base),v=Number.isFinite(n)?Math.min(100,Math.max(0,n))/100:1;
 if(kind!=='sys')return v;
 if(layout.screenMuted)return 0;
 const strength=Math.max(0,Math.min(100,Number(layout.duckStrength)||0))/100;
 return layout.ducking&&speaking?v*(1-strength):v;
}
export function measuredVideoLabel(video,cache,now){
 if(!video.srcObject||!video.videoWidth||!video.videoHeight){cache.last=null;return '';}
 const w=video.videoWidth,h=video.videoHeight;
 const q=video.getVideoPlaybackQuality?.(),frames=q?.totalVideoFrames;
 const last=cache.last;
 if(!Number.isFinite(frames))return w+' × '+h;
 if(!last||last.stream!==video.srcObject||last.w!==w||last.h!==h||frames<last.frames){cache.last={stream:video.srcObject,frames,now,w,h};cache.fps=null;}
 else if(now-last.now>=950){cache.fps=Math.max(0,Math.round((frames-last.frames)*1000/(now-last.now)));cache.last={stream:video.srcObject,frames,now,w,h};}
 return w+' × '+h+(Number.isFinite(cache.fps)?' · '+cache.fps+' FPS':'');
}

// A second selection could disclose other applications in an unprotected
// desktop capture. Permit source switching only after genuine native exclusion.
export function canSwitchShare(active,state){return !active||(state?.exclude===true&&state?.mainProtected===true);}

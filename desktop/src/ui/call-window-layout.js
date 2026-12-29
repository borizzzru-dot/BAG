// Presentation only. No MediaStreamTrack mutation, signaling or devices.
export const WINDOW_ROLES=['remote','screen','local'];
export const ROLE_LABELS={remote:'Камера собеседника',screen:'Экран собеседника',local:'Моя камера'};
export const MODES=['show','min','off','pop'];
export function newWindowLayout(){return {modes:{remote:'show',screen:'show',local:'show'},grid:false,positions:{}}}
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
export function windowRole(role){return role==='self'?'local':role==='camera'?'remote':role==='screen'?'screen':null;}
export function videoOnlyStream(stream,cache){
  const track=stream?.getVideoTracks().find(t=>t.readyState==='live');
  if(!track){cache.track=null;cache.stream=null;return null;}
  if(cache.track!==track){cache.track=track;cache.stream=new MediaStream([track]);}
  return cache.stream;
}

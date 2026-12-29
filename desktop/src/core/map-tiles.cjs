'use strict';
// OpenStreetMap public tile policy: one visible viewport, no prefetch, stable app UA,
// HTTPS only, respect Chromium's HTTP cache headers, no redirects or arbitrary URLs.
const MAX=600*1024;
const UA='BAG-Messenger-map/1.0 (+https://github.com/borizzzru-dot/BAG)';
let active=false,last=0;
function validTiles(a){
 if(!Array.isArray(a)||a.length<1||a.length>6)return false;
 const set=new Set();for(const t of a){if(!t||!Number.isInteger(t.x)||!Number.isInteger(t.y)||t.x<0||t.x>=16384||t.y<0||t.y>=16384)return false;const k=t.x+'/'+t.y;if(set.has(k))return false;set.add(k);}
 // Prevent arbitrary scattered tile downloads disguised as one viewport; antimeridian wraps.
 const x=a[0].x,y=a[0].y;return a.every(t=>Math.min(Math.abs(t.x-x),16384-Math.abs(t.x-x))<=2&&Math.abs(t.y-y)<=1);
}
async function loadTiles(ses,tiles,now=Date.now()){
 if(!validTiles(tiles)||active||now-last<1000)return null;
 active=true;last=now;
 const ctrl=new AbortController(),timer=setTimeout(()=>ctrl.abort(),10000);
 try{return await Promise.all(tiles.map(async ({x,y})=>{
  const r=await ses.fetch('https://tile.openstreetmap.org/14/'+x+'/'+y+'.png',{headers:{'User-Agent':UA},cache:'default',redirect:'error',credentials:'omit',signal:ctrl.signal});
  if(!r.ok||!/^image\/png(?:;|$)/i.test(r.headers.get('content-type')||'')||Number(r.headers.get('content-length'))>MAX||!r.body)throw Error('tile');
  const reader=r.body.getReader();let size=0,parts=[];
  for(;;){const b=await reader.read();if(b.done)break;size+=b.value.byteLength;if(size>MAX){await reader.cancel();throw Error('tile size');}parts.push(Buffer.from(b.value));}
  const data=Buffer.concat(parts);if(data.length<8||data.subarray(0,8).toString('hex')!=='89504e470d0a1a0a')throw Error('tile format');
  return 'data:image/png;base64,'+data.toString('base64');
 }));}catch{return null;}finally{ctrl.abort();clearTimeout(timer);active=false;}
}
module.exports={validTiles,loadTiles};

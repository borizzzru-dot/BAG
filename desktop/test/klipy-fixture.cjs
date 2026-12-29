'use strict';
// Source-test-only fetcher, never packaged or connected to the network.
let gifPromise;
async function gif(){
  if(!gifPromise)gifPromise=import('../src/core/local-art.js').then(({encodeLocalGif})=>{
    const w=96,h=48,frames=[0,1,2].map(n=>Uint8Array.from({length:w*h*4},(_,i)=>i%4===3?255:i%4===n?255:0));
    return encodeLocalGif(w,h,frames,20);
  });return gifPromise;
}
const url='https://static.klipy.com/ii/bag-test/fixture-wide.gif';
const cover='https://api.klipy.com/assets/images/category/hello.gif';
const response=(body,type)=>new Response(body,{headers:{'Content-Type':type}});
exports.fetcher=async function(raw,opts){
  if(opts.signal?.aborted)throw Error('cancelled');
  const u=new URL(raw),p=u.pathname;
  if(raw===url||raw===cover)return response(await gif(),'image/gif');
  if(u.hostname==='api.klipy.com'&&p==='/api/v1/mock-key-123/gifs/categories')return response(JSON.stringify({result:true,data:{categories:[{category:'Hello',query:'hello',preview_url:cover},{category:'Lol',query:'lol',preview_url:null}]}}),'application/json');
  if(u.hostname==='api.klipy.com'&&['/api/v1/mock-key-123/gifs/trending','/api/v1/mock-key-123/gifs/search'].includes(p)){
    const v={url,size:(await gif()).length,width:96,height:48};return response(JSON.stringify({result:true,data:{current_page:1,has_next:false,data:[{type:'gif',slug:'fixture-wide',title:'Fixture GIF wide',username:'Fixture creator',file:{xs:{gif:v},md:{gif:v}}}]}}),'application/json')
  }
  if(u.hostname==='api.klipy.com'&&['/api/v1/mock-key-123/gifs/share/fixture-wide','/api/v1/mock-key-123/gifs/report/fixture-wide'].includes(p))return response('{"result":true}','application/json');
  return new Response('{}',{status:404,headers:{'Content-Type':'application/json'}});
};

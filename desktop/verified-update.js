'use strict';
const fs=require('node:fs'),path=require('node:path'),crypto=require('node:crypto');
const nativeRealpath=require('node:util').promisify(fs.realpath.native);
const BASE='https://api.github.com/repos/borizzzru-dot/BAG/releases?per_page=100';
const LINK='https://github.com/borizzzru-dot/BAG/releases';
const MAX_ASSET=300*1024*1024, VERSION=/^(0|[1-9]\d{0,4})\.(0|[1-9]\d{0,4})\.(0|[1-9]\d{0,4})$/;
const hosts=new Set(['release-assets.githubusercontent.com','objects.githubusercontent.com','github-releases.githubusercontent.com']);
const cmp=(a,b)=>{const x=a.split('.').map(Number),y=b.split('.').map(Number);for(let i=0;i<3;i++)if(x[i]!==y[i])return x[i]-y[i];return 0;};
function selectRelease(list,portable=false,requested=null){
  if(!Array.isArray(list)||list.length>500)return null;
  const found=[];
  for(const r of list){
    const v=typeof r?.tag_name==='string'&&r.tag_name.startsWith('win-v')?r.tag_name.slice(5):'';
    if(!VERSION.test(v)||r.draft!==false||r.prerelease!==false||(requested&&v!==requested)||!Array.isArray(r.assets)||r.assets.length>100)continue;
    const name='BAG-'+(portable?'Portable':'Setup')+'-'+v+'.exe';
    const url=LINK+'/download/win-v'+v+'/'+name;
    const asset=r.assets.find(a=>a?.name===name&&a.state==='uploaded'&&a.browser_download_url===url&&
      Number.isSafeInteger(a.size)&&a.size>0&&a.size<=MAX_ASSET&&/^sha256:[a-f0-9]{64}$/.test(a.digest||''));
    if(!asset)continue;
    found.push({version:v,name,download:url,url:LINK+'/tag/win-v'+v,sha256:asset.digest.slice(7),size:asset.size,notes:String(r.body||'').slice(0,600)});
  }
  return found.sort((a,b)=>cmp(b.version,a.version))[0]||null;
}
async function releases(fetch){
  const all=[];
  // GitHub mixes Android and Windows release tags. Use fixed, bounded
  // pagination, never follow a server-supplied URL or its latest Android tag.
  for(let page=1;page<=5;page++){
    const r=await fetch(BASE+'&page='+page,{signal:AbortSignal.timeout(30000),headers:{'User-Agent':'BAG-Desktop',Accept:'application/vnd.github+json'},redirect:'error',cache:'no-store'});
    if(!r.ok)throw Error('release metadata unavailable');
    const chunks=[];let size=0;
    for await(const c of r.body){size+=c.length;if(size>8*1024*1024)throw Error('release metadata too large');chunks.push(Buffer.from(c));}
    const list=JSON.parse(Buffer.concat(chunks).toString('utf8'));
    if(!Array.isArray(list)||list.length>100)throw Error('invalid release metadata');
    all.push(...list);
    if(list.length<100||!/(?:^|,)\s*<[^>]+>;\s*rel="next"/.test(r.headers.get('link')||''))return all;
  }
  // No silent "latest" claim if the bounded scan cannot finish.
  throw Error('release metadata exceeds page limit');
}
function redirectAllowed(raw){
  try{const u=new URL(raw);return u.protocol==='https:'&&!u.username&&!u.password&&!u.port&&hosts.has(u.hostname)&&!u.hash;}
  catch(_){return false;}
}
// Electron net.fetch({redirect:'manual'}) does not surface 302 responses:
 // its underlying ClientRequest requires a synchronous redirect handler.
 // Capture exactly one hop and abort it, so the caller can validate the
 // destination BEFORE opening a new request. Never forward cookies/tokens.
function electronAssetFetch(net,url,{signal,redirect='manual',headers={}}={}){
  if(redirect!=='manual')throw Error('manual redirects required');
  const {Readable}=require('node:stream');
  return new Promise((resolve,reject)=>{
    if(signal?.aborted){reject(signal.reason||Error('update cancelled'));return;}
    let req,response,settled=false;
    const finish=(err,result)=>{if(settled)return;settled=true;err?reject(err):resolve(result);};
    const clean=()=>signal?.removeEventListener('abort',abort);
    const abort=()=>{
      const error=signal?.reason||Error('update cancelled');
      finish(error);response?.destroy(error);req?.abort();clean();
    };
    try{
      req=net.request({url,method:'GET',redirect:'manual',credentials:'omit',useSessionCookies:false,cache:'no-store'});
      // Only this fixed non-secret header is necessary for public assets.
      req.setHeader('User-Agent',String(headers['User-Agent']||'BAG-Desktop'));
      req.on('redirect',(status,_method,destination)=>{
        // No followRedirect(): this request is terminated synchronously.
        // downloadVerified performs the HTTPS CDN allowlist + hop-limit check.
        finish(null,{status,ok:false,headers:new Headers({location:destination}),body:null});
        req.abort();clean();
      });
      req.on('response',r=>{
        response=r;
        r.once('end',clean);r.once('close',clean);
        const h=new Headers();
        for(const [name,value] of Object.entries(r.headers)){
          for(const v of Array.isArray(value)?value:[value])if(typeof v==='string')h.append(name,v);
        }
        const status=r.statusCode;
        finish(null,{status,ok:status>=200&&status<300,headers:h,body:Readable.toWeb(r)});
      });
      req.on('error',error=>{finish(error);response?.destroy(error);clean();});
      req.once('abort',clean);
      signal?.addEventListener('abort',abort,{once:true});
      req.end();
    }catch(error){finish(error);req?.abort();clean();}
  });
}
async function downloadVerified({fetch,asset,dest,onProgress=()=>{},signal,markInternet=false}){
  // Caller passes freshly selected trusted GitHub metadata, never a renderer URL/hash.
  const name='BAG-'+(/Portable/.test(asset.name)?'Portable':'Setup')+'-'+asset.version+'.exe';
  if(!VERSION.test(asset.version)||asset.name!==name||asset.download!==LINK+'/download/win-v'+asset.version+'/'+name||
     !/^[a-f0-9]{64}$/.test(asset.sha256||'')||!Number.isSafeInteger(asset.size)||asset.size<1||asset.size>MAX_ASSET)throw Error('invalid release metadata');
  let u=asset.download,r;
  for(let i=0;i<=4;i++){
    r=await fetch(u,{signal,redirect:'manual',cache:'no-store',headers:{'User-Agent':'BAG-Desktop'}});
    if(r.status>=300&&r.status<400){
      const loc=r.headers.get('location');try{await r.body?.cancel();}catch(_){}
      if(i===4||!redirectAllowed(loc))throw Error('untrusted update redirect');
      u=loc;continue;
    }
    break;
  }
  if(!r?.ok||!r.body){try{await r?.body?.cancel();}catch(_){}throw Error('update download unavailable');}
  const declared=r.headers.get('content-length');
  if(declared!==null&&Number(declared)!==asset.size){try{await r.body.cancel();}catch(_){}throw Error('update size mismatch');}
  const temp=path.join(path.dirname(dest),'.bag-update-'+crypto.randomUUID()+'.part');
  let fh;
  try{
    fh=await fs.promises.open(temp,'wx',0o600);
    let got=0,last=-1;const h=crypto.createHash('sha256');onProgress({received:0,total:asset.size});
    for await(const chunk of r.body){
      signal?.throwIfAborted();const b=Buffer.from(chunk);got+=b.length;
      if(got>asset.size)throw Error('update exceeds verified size');
      h.update(b);let n=0;
      while(n<b.length){const w=await fh.write(b,n,b.length-n,null);if(!w.bytesWritten)throw Error('short write');n+=w.bytesWritten;}
      const pct=Math.floor(got*100/asset.size);if(pct!==last){last=pct;onProgress({received:got,total:asset.size});}
    }
    if(got!==asset.size||h.digest('hex')!==asset.sha256)throw Error('update integrity check failed');
    signal?.throwIfAborted();await fh.sync();await fh.close();fh=null;
    if(markInternet)await writeInternetMark(temp,asset.download);
    signal?.throwIfAborted();await fs.promises.rename(temp,dest);
    if(markInternet&&!await hasInternetMark(dest,asset.download)){await fs.promises.unlink(dest);throw Error('Windows security zone unavailable');}
    return true;
  }finally{if(fh)try{await fh.close();}catch(_){}try{await fs.promises.unlink(temp);}catch(_){}}
}
// Windows Attachment Manager/SmartScreen uses the Internet zone ADS. Fail
// closed on filesystems which cannot preserve it. It is not a signature.
function internetMark(url){return '[ZoneTransfer]\r\nZoneId=3\r\nHostUrl='+url+'\r\n';}
async function writeInternetMark(file,url){
  if(process.platform!=='win32')throw Error('Windows security zone unavailable');
  await fs.promises.writeFile(file+':Zone.Identifier',internetMark(url),{encoding:'utf8',flag:'wx'});
  if(!await hasInternetMark(file,url))throw Error('Windows security zone unavailable');
}
async function hasInternetMark(file,url){
  if(process.platform!=='win32')return false;
  try{return await fs.promises.readFile(file+':Zone.Identifier','utf8')===internetMark(url);}catch{return false;}
}
const samePath=(a,b)=>path.relative(path.toNamespacedPath(path.resolve(a)),path.toNamespacedPath(path.resolve(b)))==='';
const sameIdentity=(a,b)=>a.dev===b.dev&&a.ino===b.ino;
async function pinUpdateDirectory(dir){
  const stat=await fs.promises.lstat(dir,{bigint:true});
  if(!stat.isDirectory()||stat.isSymbolicLink())throw Error('update directory changed');
  const canonical=await nativeRealpath(dir);
  const resolved=await fs.promises.stat(canonical,{bigint:true});
  if(!sameIdentity(stat,resolved))throw Error('update directory changed');
  return {canonical,dev:stat.dev,ino:stat.ino};
}
async function verifyLocal(file,asset,{markInternet=true,directory=null}={}){
  // Native realpath handles Windows short/long names consistently. Pin the
  // newly created directory identity across download, confirmation and launch;
  // a replaced directory/junction is rejected even if the leaf name matches.
  const parent=await pinUpdateDirectory(path.dirname(file));
  if(directory&&(!sameIdentity(parent,directory)||!samePath(parent.canonical,directory.canonical)))throw Error('update directory changed');
  const stat=await fs.promises.lstat(file,{bigint:true});
  if(!stat.isFile()||stat.isSymbolicLink())throw Error('update file type changed');
  if(stat.size!==BigInt(asset.size))throw Error('update file size changed');
  const resolved=await nativeRealpath(file);
  if(!samePath(resolved,path.join(parent.canonical,path.basename(file))))throw Error('update file path changed');
  if(markInternet&&!await hasInternetMark(file,asset.download))throw Error('Windows security zone unavailable');
  const fh=await fs.promises.open(file,'r');
  try{
    const opened=await fh.stat({bigint:true});
    if(!sameIdentity(stat,opened)||opened.size!==stat.size)throw Error('update file identity changed');
    const h=crypto.createHash('sha256');let size=0;
    for await(const b of fh.createReadStream({autoClose:false})){size+=b.length;if(size>asset.size)throw Error('update file changed');h.update(b);}
    if(size!==asset.size||h.digest('hex')!==asset.sha256)throw Error('update integrity check failed');
    const after=await fs.promises.lstat(file,{bigint:true}),endDir=await pinUpdateDirectory(path.dirname(file));
    if(!after.isFile()||after.isSymbolicLink()||!sameIdentity(opened,after)||after.size!==opened.size||after.mtimeNs!==opened.mtimeNs||!sameIdentity(parent,endDir)||!samePath(parent.canonical,endDir.canonical))throw Error('update file changed');
    if(markInternet&&!await hasInternetMark(file,asset.download))throw Error('Windows security zone unavailable');
  }finally{await fh.close();}
  return true;
}
module.exports={electronAssetFetch,selectRelease,releases,downloadVerified,cmp,redirectAllowed,MAX_ASSET,verifyLocal,pinUpdateDirectory,writeInternetMark,hasInternetMark};

import {test} from 'node:test';import assert from 'node:assert/strict';
import {mkdtempSync,readFileSync,existsSync,rmSync,writeFileSync,readdirSync,realpathSync,mkdirSync,renameSync,symlinkSync} from 'node:fs';import {tmpdir} from 'node:os';import {join} from 'node:path';import crypto from 'node:crypto';import {createRequire} from 'node:module';
const {selectRelease,releases,downloadVerified,verifyLocal,hasInternetMark,pinUpdateDirectory}=createRequire(import.meta.url)('../verified-update.js');
const bytes=Buffer.from('fixture installer bytes, not executable'),sha=crypto.createHash('sha256').update(bytes).digest('hex');
const asset=(v='0.6.0',kind='Setup')=>({name:'BAG-'+kind+'-'+v+'.exe',state:'uploaded',browser_download_url:'https://github.com/borizzzru-dot/BAG/releases/download/win-v'+v+'/BAG-'+kind+'-'+v+'.exe',size:bytes.length,digest:'sha256:'+sha});
const rel=(v,extra={})=>({tag_name:'win-v'+v,draft:false,prerelease:false,assets:[asset(v)],...extra});
test('trusted exact stable version, artifact, digest and size',()=>{
  const latest=selectRelease([rel('0.5.9'),rel('0.6.0'),rel('9.0.0',{prerelease:true}),rel('10.0.0',{draft:true})]);
  assert.equal(latest.version,'0.6.0');assert.equal(latest.sha256,sha);
  assert.equal(selectRelease([rel('0.6.0',{assets:[{...asset(),digest:null}]})]),null);
  assert.equal(selectRelease([rel('0.6.0',{assets:[{...asset(),browser_download_url:'https://evil.example/file.exe'}]})]),null);
  assert.equal(selectRelease([rel('0.6.0',{assets:[{...asset(),size:400*1024*1024}]})]),null);
  assert.equal(selectRelease([rel('0.6.0',{assets:[asset('0.6.0','Portable')]})],true).name,'BAG-Portable-0.6.0.exe');
});
test('verified streaming download, reject malicious redirect/content and never publish unverified file',async()=>{
  const dir=mkdtempSync(join(tmpdir(),'bag-update-'));try{
    const selected=selectRelease([rel('0.6.0')]),dest=join(dir,selected.name),cdn='https://release-assets.githubusercontent.com/fixture?token=synthetic';
    const fetch=async url=>url===selected.download?new Response(null,{status:302,headers:{location:cdn}}):new Response(bytes,{status:200,headers:{'content-length':String(bytes.length)}});
    assert(await downloadVerified({fetch,asset:selected,dest}));assert.deepEqual(readFileSync(dest),bytes);
    const other=join(dir,'unverified.exe');
    await assert.rejects(downloadVerified({fetch:async()=>new Response(null,{status:302,headers:{location:'https://evil.example/fixture'}}),asset:selected,dest:other}));
    assert(!existsSync(other));
    await assert.rejects(downloadVerified({fetch:async()=>new Response(Buffer.alloc(bytes.length)),asset:selected,dest:other}));
    assert(!existsSync(other));
  }finally{rmSync(dir,{recursive:true,force:true});}
});

test('progress, cancel, repeat verification and tampering',async()=>{
 const dir=realpathSync(mkdtempSync(join(tmpdir(),'bag-update-progress-')));try{
 const a=selectRelease([rel('0.6.0')]),dest=join(dir,a.name),progress=[];
 await downloadVerified({fetch:async()=>new Response(bytes),asset:a,dest,onProgress:p=>progress.push(p)});
 assert.deepEqual(progress[0],{received:0,total:bytes.length});assert.equal(progress.at(-1).received,bytes.length);
 assert(await verifyLocal(dest,a,{markInternet:false}));
 writeFileSync(dest,Buffer.alloc(bytes.length));await assert.rejects(verifyLocal(dest,a,{markInternet:false}));
 rmSync(dest);const ctrl=new AbortController();
 await assert.rejects(downloadVerified({fetch:async()=>new Response(bytes),asset:a,dest,signal:ctrl.signal,onProgress:()=>ctrl.abort()}));
 assert.equal(readdirSync(dir).length,0);
 }finally{rmSync(dir,{recursive:true,force:true});}
});
test('Windows downloaded executable has Internet zone and fails closed after mark is removed or changed',{skip:process.platform!=='win32'},async()=>{
 const dir=realpathSync(mkdtempSync(join(tmpdir(),'bag-update-zone-')));try{
 const a=selectRelease([rel('0.6.0')]),dest=join(dir,a.name);
 await downloadVerified({fetch:async()=>new Response(bytes),asset:a,dest,markInternet:true});
 assert(await hasInternetMark(dest,a.download));assert(await verifyLocal(dest,a));
 const caseAlias=join(dir,a.name.toUpperCase());assert(await verifyLocal(caseAlias,a));
 writeFileSync(dest+':Zone.Identifier','[ZoneTransfer]\r\nZoneId=0\r\n');await assert.rejects(verifyLocal(dest,a));
 }finally{rmSync(dir,{recursive:true,force:true});}
});

test('bounded GitHub pagination discovers Windows releases after 100 Android releases and rejects incomplete scans',async()=>{
 const android=Array.from({length:100},(_,i)=>({tag_name:'v0.9.'+i,draft:false,prerelease:false,assets:[]}));
 const pageUrls=[];
 const list=await releases(async u=>{pageUrls.push(u);return u.endsWith('page=1')?new Response(JSON.stringify(android),{headers:{link:'<https://evil.example/ignored>; rel="next"'}}):new Response(JSON.stringify([rel('0.6.2')]))});
 assert.equal(selectRelease(list).version,'0.6.2');assert.equal(pageUrls.length,2);assert(pageUrls.every(u=>u.startsWith('https://api.github.com/repos/borizzzru-dot/BAG/releases?')));
 await assert.rejects(releases(async()=>new Response(JSON.stringify(android),{headers:{link:'<https://example.invalid>; rel="next"'}})));
});

test('pinned update directory replacement and symlink fail closed even with expected bytes',async()=>{
 const root=mkdtempSync(join(tmpdir(),'bag-update-dir-pin-'));try{
 const dir=join(root,'source');mkdirSync(dir);const pin=await pinUpdateDirectory(dir);
 const a=selectRelease([rel('0.6.0')]),file=join(dir,a.name);writeFileSync(file,bytes);
 assert(await verifyLocal(file,a,{markInternet:false,directory:pin}));
 renameSync(dir,join(root,'old'));mkdirSync(dir);writeFileSync(file,bytes);
 await assert.rejects(verifyLocal(file,a,{markInternet:false,directory:pin}),/directory changed/);
 if(process.platform!=='win32'){
 const link=join(root,'link');symlinkSync(dir,link);
 await assert.rejects(verifyLocal(join(link,a.name),a,{markInternet:false}),/directory changed/);
 }
 }finally{rmSync(root,{recursive:true,force:true});}
});

import {test} from 'node:test';import assert from 'node:assert/strict';
import {mkdtempSync,readFileSync,existsSync,rmSync} from 'node:fs';import {tmpdir} from 'node:os';import {join} from 'node:path';import crypto from 'node:crypto';import {createRequire} from 'node:module';
const {selectRelease,releases,downloadVerified}=createRequire(import.meta.url)('../verified-update.js');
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

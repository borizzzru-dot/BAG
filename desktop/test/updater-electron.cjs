'use strict';
// Actual Electron/Chromium network stack, disposable Windows runner only.
// Download public immutable release bytes, verify and DELETE; never execute.
const {app,net}=require('electron'),assert=require('node:assert/strict'),fs=require('node:fs'),os=require('node:os'),path=require('node:path'),http=require('node:http'),crypto=require('node:crypto');
const {electronAssetFetch,downloadVerified,selectRelease,releases,verifyLocal,hasInternetMark,pinUpdateDirectory}=require('../verified-update');
const root=process.argv[2];assert(root&&fs.statSync(root).isDirectory());
app.setPath('userData',root);
const fetcher=(u,o)=>electronAssetFetch(net,u,o);
async function main(){
  const bytes=Buffer.from('not an executable'),digest=crypto.createHash('sha256').update(bytes).digest('hex');
  const asset={version:'0.6.1',name:'BAG-Setup-0.6.1.exe',download:'https://github.com/borizzzru-dot/BAG/releases/download/win-v0.6.1/BAG-Setup-0.6.1.exe',sha256:digest,size:bytes.length};
  let rejectedHits=0;
  const server=http.createServer((req,res)=>{
    if(req.url==='/redirect'){res.writeHead(302,{Location:'http://127.0.0.1:'+server.address().port+'/never'});res.end();}
    else if(req.url==='/never'){rejectedHits++;res.end('wrong');}
    else if(req.url==='/short'){res.end(bytes.subarray(0,4));}
    else if(req.url==='/bad'){res.end(Buffer.alloc(bytes.length));}
    else if(req.url==='/correct'){res.end(bytes);}
  });
  await new Promise(r=>server.listen(0,'127.0.0.1',r));
  const base='http://127.0.0.1:'+server.address().port;
  const dest=path.join(root,'fixture.exe');
  try{
    await assert.rejects(net.fetch(base+'/redirect',{redirect:'manual',signal:AbortSignal.timeout(5000)}),/redirect/i);
    const r=await fetcher(base+'/redirect',{redirect:'manual',signal:AbortSignal.timeout(10000)});
    assert.equal(r.status,302);assert.equal(r.headers.get('location'),base+'/never');
    for(const route of ['/redirect','/short','/bad']){
      await assert.rejects(downloadVerified({fetch:(_u,o)=>fetcher(base+route,o),asset,dest,signal:AbortSignal.timeout(10000)}));
      assert(!fs.existsSync(dest));
    }
    assert.equal(rejectedHits,0);
    assert(await downloadVerified({fetch:(_u,o)=>fetcher(base+'/correct',o),asset,dest,signal:AbortSignal.timeout(10000),markInternet:true}));
    assert(await verifyLocal(dest,asset));fs.unlinkSync(dest);
    console.log('Electron loopback: old manual redirect fails; new returns 302; bad host not requested, truncated and hash-corrupt rejected, good bytes + Internet mark verified.');
  }finally{server.closeAllConnections();await new Promise(r=>server.close(r));}
  // The official published artifact metadata is pinned independently of code
  // under test, and queried again using the usual live GitHub discovery.
  const expected={Setup:[126871315,'6a58dbbf65592a90e3009b12b130f5e2ebcb79b2744aa74a9d82090a7dcf192e'],Portable:[115613778,'7a6d92b3394666f190a4c0ac3c8482e63a6f408faa4e7f5ca1858fa531cc5f26']};
  const list=await releases(net.fetch.bind(net));
  for(const kind of Object.keys(expected)){
    const selected=selectRelease(list,kind==='Portable','0.6.1');
    assert(selected,'published stable Windows release missing');
    assert.deepEqual([selected.size,selected.sha256],expected[kind]);
    const filename=path.join(root,selected.name),pin=await pinUpdateDirectory(root),progress=[];
    try{
      if(kind==='Setup')await assert.rejects(net.fetch(selected.download,{redirect:'manual',signal:AbortSignal.timeout(30000)}),/redirect/i);
      await downloadVerified({fetch:fetcher,asset:selected,dest:filename,markInternet:true,signal:AbortSignal.timeout(5*60*1000),onProgress:p=>progress.push(p)});
      assert.equal(progress[0].received,0);assert.equal(progress.at(-1).received,selected.size);
      assert(await hasInternetMark(filename,selected.download));
      assert(await verifyLocal(filename,selected,{directory:pin}));
      console.log('Published '+kind+' '+selected.version+': '+selected.size+' bytes, SHA-256 '+selected.sha256+', Windows ZoneId=3 and pinned path verified.');
    }finally{fs.rmSync(filename,{force:true});}
  }
}
app.whenReady().then(main).then(()=>app.exit(0),err=>{console.error('Updater diagnostic failed:',err?.message||'unknown');app.exit(1);});

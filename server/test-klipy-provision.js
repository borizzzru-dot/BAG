'use strict';
const assert=require('node:assert/strict');
const fs=require('node:fs'),os=require('node:os'),path=require('node:path'),crypto=require('node:crypto');
const {spawn}=require('node:child_process'), WebSocket=require('ws');
const {KlipyProvision,fingerprint,atomicPrivateJson,PASSWORD_OPTIONS}=require('./klipy-provision');
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'bag-klipy-test-')), users=path.join(dir,'users.json'), config=path.join(dir,'cfg.json');
const password='synthetic-password-only', key='synthetic_app_key_2026';
const pub=()=>crypto.generateKeyPairSync('ec',{namedCurve:'prime256v1'}).publicKey.export({type:'spki',format:'der'}).toString('base64');
const keys={owner_test:pub(),friend_test:pub(),outsider_test:pub()};
const salt=crypto.randomBytes(16).toString('hex'), cfg={schema:1,owner:'owner_test',ownerPubSha256:fingerprint(keys.owner_test),key,passwordSalt:salt,passwordHash:crypto.scryptSync(password,Buffer.from(salt,'hex'),32,PASSWORD_OPTIONS).toString('hex')};
assert(atomicPrivateJson(config,cfg));
let proc;const sockets=new Set(), wait=ms=>new Promise(r=>setTimeout(r,ms));
async function start(){
  proc=spawn(process.execPath,['-e','const {server}=require("./server");server.listen(0,"127.0.0.1",()=>console.log("PORT="+server.address().port))'],{cwd:__dirname,env:{...process.env,USERS_FILE:users,PENDING_FILE:users+'.pending',FCM_KEY_FILE:path.join(dir,'none'),BAG_KLIPY_CONFIG_FILE:config,TLS_CERT:'',TLS_KEY:''},stdio:['ignore','pipe','pipe']});
  let out='';proc.stdout.on('data',b=>out+=b);proc.stderr.on('data',b=>out+=b);
  for(let i=0;i<200;i++){let m=out.match(/PORT=(\d+)/);if(m)return +m[1];if(proc.exitCode!==null)throw Error('server startup failure');await wait(25)}
  throw Error('server startup timeout');
}
async function client(port,id,tokenOverride){
  const ws=new WebSocket('ws://127.0.0.1:'+port),q=[];sockets.add(ws);ws.on('message',b=>q.push(JSON.parse(b)));
  await new Promise((r,j)=>{ws.once('open',r);ws.once('error',j)});
  ws.j=m=>ws.send(JSON.stringify(m));
  ws.next=async p=>{for(let t=Date.now()+5000;Date.now()<t;){let i=q.findIndex(p);if(i>=0)return q.splice(i,1)[0];await wait(10)}throw Error('missing response')};
  ws.ask=async(type,extra={})=>{let rid=crypto.randomUUID();ws.j({type,rid,...extra});return ws.next(v=>v.rid===rid)};
  if(id){ws.j({type:'hello',id,name:id,token:tokenOverride||'synthetic-token-'+id,pub:keys[id]});const h=await ws.next(v=>v.type==='hello-ok'||v.type==='error');assert.equal(h.type,'hello-ok');assert(!h.key);}
  return ws;
}
async function main(){
  const port=await start(), owner=await client(port,'owner_test'), friend=await client(port,'friend_test'), outsider=await client(port,'outsider_test'), anonymous=await client(port,null);
  anonymous.j({type:'klipy-key-get',rid:'unauth'});assert.equal((await anonymous.next(v=>v.type==='error')).code,'no-hello');
  assert.equal((await owner.ask('klipy-key-get')).key,key);
  assert.equal((await friend.ask('klipy-key-get')).reason,'unavailable');
  assert.equal((await outsider.ask('klipy-key-get',{id:'owner_test',to:'owner_test'})).reason,'unavailable');
  assert.equal((await outsider.ask('klipy-admin-auth',{password})).reason,'unavailable');
  assert.equal((await owner.ask('klipy-admin-auth',{password:'wrong-synthetic'})).reason,'unavailable');
  const session=await owner.ask('klipy-admin-auth',{password});
  assert.equal(session.key,key);assert.deepEqual(session.accounts,['owner_test']);assert.match(session.session,/^[a-f0-9]{64}$/);
  assert.equal((await friend.ask('klipy-admin-update',{session:session.session,accounts:['owner_test','friend_test']})).reason,'unavailable');
  assert.equal((await owner.ask('klipy-admin-update',{session:session.session,accounts:['friend_test']})).reason,'unavailable');
  assert.equal((await owner.ask('klipy-admin-update',{session:session.session,accounts:['owner_test','friend_test','missing_test']})).reason,'unavailable');
  assert.equal((await owner.ask('klipy-admin-update',{session:session.session,accounts:['owner_test',...Array.from({length:10},(_,i)=>'extra_'+i)]})).reason,'unavailable');
  const updated=await owner.ask('klipy-admin-update',{session:session.session,accounts:['owner_test','friend_test']});
  assert.deepEqual(updated.accounts,['owner_test','friend_test']);
  assert.equal((await friend.ask('klipy-key-get')).key,key);
  const otherOwnerSocket=await client(port,'owner_test','synthetic-token-owner_test'); // replaces old device
  assert.equal((await otherOwnerSocket.ask('klipy-admin-update',{session:session.session,accounts:['owner_test']})).reason,'unavailable');
  const fresh=await otherOwnerSocket.ask('klipy-admin-auth',{password});
  assert.deepEqual((await otherOwnerSocket.ask('klipy-admin-update',{session:fresh.session,accounts:['owner_test']})).accounts,['owner_test']);
  assert.equal((await friend.ask('klipy-key-get')).reason,'unavailable');
  assert.equal(fs.statSync(users+'.klipy-access').mode&0o777,0o600);
  assert(!fs.readFileSync(users+'.klipy-access','utf8').includes(key));
  const module=new KlipyProvision(config,users+'.klipy-access',id=>keys[id]);
  const a=await module.authorize('owner_test',password);
  assert.equal(module.update('owner_test',{...a,expires:Date.now()-1},a.session,['owner_test']),null);
  assert(module.update('owner_test',a,a.session,['owner_test','friend_test']));
  keys.friend_test=pub();assert.equal(module.keyFor('friend_test'),null);
  fs.chmodSync(config,0o644);assert.equal(module.keyFor('owner_test'),null);
  fs.chmodSync(config,0o600);keys.owner_test=pub();assert.equal(module.keyFor('owner_test'),null);
  console.log('OK: managed KLIPY authenticated issuance, pinned identities, owner password, session isolation, max accounts, revocation and private config');
}
main().catch(e=>{console.error(e);process.exitCode=1}).finally(async()=>{for(const s of sockets)s.terminate();if(proc&&proc.exitCode===null){const p=new Promise(r=>proc.once('exit',r));proc.kill('SIGKILL');await p}fs.rmSync(dir,{recursive:true,force:true})});

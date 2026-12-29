import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {createRequire} from 'node:module';
import {createPoll,pollConfig,getOptions,ballot,results,applyBallot,applyLegacy,applyProposal,displayOptions,resetPoll} from '../src/core/polls.js';
import {locationPoint,locationMessage,parseLocation,locationLabel,viewport,articleMessage,taskMessage,deletableForAll,forwardable} from '../src/core/richchat.js';
const {validTiles,loadTiles}=createRequire(import.meta.url)('../src/core/map-tiles.cjs');
const make=(cfg={},n=6)=>createPoll('Question','Description',Array.from({length:n},(_,i)=>({label:'Answer '+(i+1)})),cfg,null,1000);
test('Android PollsTest creation fixture, stable options and bounds',()=>{
 const p=createPoll(' Q ','desc',[{label:'Second',photo:'YWJj'},{label:'First'}],{names:true,shuffle:true,correct:1,deadline:3000},'YWJj',1000);
 assert.deepEqual(p.opts,['Second','First']);assert.equal(p.photos.o_0,'YWJj');assert.equal(p.questionPhoto,'YWJj');assert.equal(pollConfig(p).correct,'o_1');
 assert.equal(make({},13),null);assert.equal(createPoll('Q','',[{label:'Same'},{label:' same '}],{},null,1000),null);assert.equal(make({deadline:1000}),null);
});
test('Android multi-choice replace, replay, revoke, legacy projection',()=>{
 const p=make({multiple:true,names:true});
 assert.equal(applyBallot(p,'a',['o_0','o_2'],1500,'a'),true);assert.deepEqual([...ballot(p,'a')],['o_0','o_2']);assert.equal(p.votes.a,0);
 assert.equal(applyBallot(p,'a',['o_0'],1200,'old'),false);assert.equal(applyBallot(p,'a',['o_0','o_2'],1500,'a'),false);
 assert.equal(applyBallot(p,'a',['o_3'],2000,'b'),true);assert.equal(applyBallot(p,'b',['o_3'],2000,'c'),true);
 assert.equal(applyBallot(p,'a',[],2100,'d'),true);assert.deepEqual([...results(p).keys()],['b']);assert.equal(p.votes.a,undefined);
 assert.equal(applyBallot(p,'__proto__',['o_2'],2500,'x'),true);assert.equal(Object.getPrototypeOf(p.ballots),Object.prototype);assert.deepEqual([...ballot(p,'__proto__')],['o_2']);
});
test('Android locked and timed ballots converge across arrival orders',()=>{
 const a=make({changing:false,deadline:5000}),b=structuredClone(a);
 assert.ok(applyBallot(a,'v',['o_2'],2010,'c'));assert.ok(applyBallot(a,'v',['o_0'],2000,'b'));
 assert.ok(applyBallot(b,'v',['o_0'],2000,'b'));assert.equal(applyBallot(b,'v',['o_2'],2010,'c'),false);
 assert.equal(applyBallot(a,'v',[],1500,'remove'),false);assert.deepEqual([...results(a)],[...results(b)]);assert.equal(applyBallot(a,'late',['o_1'],5000,'late'),false);
});
test('Android proposal IDs converge even ballot arrives first; random order is Android SHA-256',async()=>{
 const a=make({adding:true,multiple:true,shuffle:true,correct:3},10),b=structuredClone(a),ids=[1,2,3].map(i=>'n_00000000-0000-0000-0000-00000000000'+i);
 assert.ok(applyBallot(a,'v',[ids[0]],1500,'op'));assert.equal(ballot(a,'v').size,0);
 for(const i of [2,1,0])assert.ok(applyProposal(a,'p',ids[i],['First','Second','Third'][i],1400+i));
 for(const i of [0,1,2])assert.ok(applyProposal(b,'p',ids[i],['First','Second','Third'][i],1400+i));
 assert.deepEqual(getOptions(a),getOptions(b));assert.equal(getOptions(a).length,12);assert.deepEqual([...ballot(a,'v')],[ids[0]]);
 const expected=getOptions(a).map(x=>x.id).sort((a,b)=>createHash('sha256').update('message|alice|'+a).digest('hex').localeCompare(createHash('sha256').update('message|alice|'+b).digest('hex')));
 assert.deepEqual((await displayOptions(a,'message','alice')).map(x=>x.id),expected);assert.equal(pollConfig(a).correct,'o_3');
});
test('legacy single vote and clear-forward semantics',()=>{
 const old={q:'Old',opts:['Yes','No'],votes:{alice:1}};assert.deepEqual([...ballot(old,'alice')],['o_1']);assert.ok(applyLegacy(old,'alice',0,2000,'op'));assert.equal(applyLegacy(old,'alice',2,2000,'op'),false);
 const extended=make({multiple:true,changing:false});assert.ok(applyLegacy(extended,'oldclient',1,2000,'op'));assert.equal(applyLegacy(extended,'oldclient',2,3000,'next'),false);
 assert.equal(results(JSON.parse(resetPoll(JSON.stringify(extended)))).size,0);
});
const ANDROID='📍 Геопозиция\n55.755800, 37.617600\nhttps://www.openstreetmap.org/?mlat=55.755800&mlon=37.617600#map=16/55.755800/37.617600';
test('Android exact location payload, map preview bounds and hostile link rejection',()=>{
 assert.equal(locationMessage(locationPoint(55.7558,37.6176)),ANDROID);assert.deepEqual(parseLocation(ANDROID),locationPoint(55.7558,37.6176));assert.equal(locationLabel(ANDROID),'Геопозиция');
 assert.equal(parseLocation(ANDROID.replace('www.openstreetmap.org','evil.example')),null);assert.equal(parseLocation(ANDROID+'\ntext'),null);assert.equal(parseLocation(ANDROID.replace('55.755800','99.000000')),null);
 for(const lat of [-85.051,-60,0,55.7558,85.051])for(const lon of [-180,-179.999,0,37.6176,179.999,180]){const v=viewport(locationPoint(lat,lon));assert.ok(validTiles(v.tiles));assert.ok(v.pinX>=0&&v.pinX<=320&&v.pinY>=0&&v.pinY<=210);for(const [x,y] of [[0,0],[319,0],[0,209],[319,209]])assert.ok(v.tiles.some(t=>x>=t.left&&x<t.left+256&&y>=t.top&&y<t.top+256));}
 assert.equal(viewport(locationPoint(90,0)),null);
});
test('OSM tile requests constrained and no cookies/redirects: mocked session, no external network',async()=>{
 const p=viewport(locationPoint(55.7558,37.6176)),calls=[];
 const s={fetch:async(url,opts)=>{calls.push({url,opts});return new Response(Uint8Array.from([137,80,78,71,13,10,26,10]),{headers:{'content-type':'image/png'}});}};
 assert.equal(await loadTiles(s,[{x:-1,y:10}],10000),null);assert.equal(calls.length,0);
 assert.equal((await loadTiles(s,p.tiles,12000)).length,p.tiles.length);assert.equal(calls.length,p.tiles.length);
 for(const x of calls){assert.match(x.url,/^https:\/\/tile\.openstreetmap\.org\/14\/\d+\/\d+\.png$/);assert.equal(x.opts.credentials,'omit');assert.equal(x.opts.redirect,'error');assert.equal(x.opts.cache,'default');assert.match(x.opts.headers['User-Agent'],/BAG-Messenger-map/);}
});
test('Android article/task wire format and deletion permission',()=>{
 assert.equal(articleMessage(' Title ',' body ','https://example.com'),'📝 Title\n\nbody\n\nhttps://example.com');
 assert.equal(articleMessage('t','','https://user:pass@example.com'),null);assert.equal(articleMessage('t','','javascript:alert(1)'),null);
 assert.equal(taskMessage('',' A\n\nB '),'Задачи\n☐ A\n☐ B');assert.equal(taskMessage('t',' '),null);
 assert.equal(deletableForAll({fromMe:false,status:'delivered'}),false);assert.equal(deletableForAll({fromMe:true,status:'sending'}),false);assert.ok(deletableForAll({fromMe:true,status:'sent'}));assert.equal(forwardable({status:'failed'}),false);
});

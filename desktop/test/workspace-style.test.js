import {test} from 'node:test';
import assert from 'node:assert/strict';
import {LAYOUTS,normalizeLayout,applyWorkspaceLayout,ChatHistory,normalizeSidebarWidth,normalizeMessageSize,normalizeDensity,workspaceReadingVars,SETTINGS_GROUPS,settingsQueryMatches} from '../src/ui/workspace-style.js';

test('workspace is the default for old profiles, new profiles and invalid persisted values',()=>{
  for(const value of [undefined,null,'',false,1,{},'discord','Workspace','workspace']) assert.equal(normalizeLayout(value),'workspace');
  assert.equal(normalizeLayout('classic'),'classic');
  assert.equal(LAYOUTS.find(x=>x.id==='classic').label,'Классический BAG');
});
test('switch layout only changes the layout dataset; no theme, glass or caption geometry mutation',()=>{
  const root={dataset:{theme:'dark',skin:'midnight',fx:'liquid',glassMode:'refraction',captionOverlay:'on'}};
  const old={...root.dataset};
  assert.equal(applyWorkspaceLayout(root,'workspace'),true);
  assert.equal(applyWorkspaceLayout(root,'workspace'),false);
  assert.deepEqual(root.dataset,{...old,layout:'workspace'});
  assert.equal(applyWorkspaceLayout(root,'classic'),true);
  assert.deepEqual(root.dataset,{...old,layout:'classic'});
  assert.equal(applyWorkspaceLayout(root,'classic'),false);
  assert.equal(applyWorkspaceLayout(root,undefined),true);
  assert.deepEqual(root.dataset,{...old,layout:'workspace'});
});

test('sidebar preference is bounded and does not treat corrupted values as a width',()=>{
  assert.equal(normalizeSidebarWidth(undefined),300);
  for(const value of [null,NaN,Infinity,'300',{},false])assert.equal(normalizeSidebarWidth(value),300);
  assert.equal(normalizeSidebarWidth(3),208);assert.equal(normalizeSidebarWidth(9999),460);
  assert.equal(normalizeSidebarWidth(315.7),316);
});
test('history candidates skip deleted peers and do not consume navigation before commit',()=>{
  const history=new ChatHistory();history.visit('alice');history.visit('bob');history.visit('bob');history.visit('charlie');
  assert.equal(history.items.length,4);assert.equal(history.index,3);
  const back=history.candidate(-1,peer=>peer!=='bob');assert.deepEqual(back,{index:1,peer:'alice'});
  assert.equal(history.index,3);assert.equal(history.commit(back),true);
  assert.deepEqual(history.candidate(-1),{index:0,peer:null});
  assert.deepEqual(history.candidate(1,peer=>peer!=='bob'),{index:3,peer:'charlie'});
  history.visit('dora');assert.equal(history.candidate(1),null);
  assert.equal(history.commit(back),true);assert.equal(history.index,1);
  assert.equal(history.commit({index:2,peer:'charlie'}),false);
  for(let i=0;i<90;i++)history.visit('peer_'+i);
  assert.equal(history.items.length,64);
});
test('workspace reading preferences have safe bounds and preserve compact/comfortable geometry',()=>{
  assert.equal(normalizeMessageSize('18'),14);assert.equal(normalizeMessageSize(99),20);assert.equal(normalizeMessageSize(-4),12);
  assert.equal(normalizeDensity('no'), 'comfortable');
  assert.deepEqual(workspaceReadingVars({messageSize:17,chatDensity:'compact'}),{
    '--workspace-text-size':'17px','--workspace-list-height':'42px','--workspace-message-gap':'3px','--workspace-message-pad':'6px 10px 4px'});
  assert.equal(workspaceReadingVars({'chatDensity':'comfortable'})['--workspace-text-size'],'14px');
});
test('settings groups cover every original page exactly once and search handles Russian accents/case',()=>{
  const tabs=SETTINGS_GROUPS.flatMap(g=>g.tabs);
  assert.equal(new Set(tabs).size,10);assert.equal(tabs.length,10);
  assert.deepEqual([...tabs].sort(),['about','audio','calls','devices','diag','look','notify','privacy','profile','video']);
  assert.equal(settingsQueryMatches('ОТЧЕТ  ошибки','Диагностика','журнал ошибки отчёт'),true);
  assert.equal(settingsQueryMatches('микрофон шум','Аудиозвонки','голос микрофон шумоподавление'),true);
  assert.equal(settingsQueryMatches('микрофон камера','Аудиозвонки','голос микрофон шумоподавление'),false);
  assert.equal(settingsQueryMatches('','Любое'),true);
});

import {test} from 'node:test';
import assert from 'node:assert/strict';
import {LAYOUTS,normalizeLayout,applyWorkspaceLayout} from '../src/ui/workspace-style.js';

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

import { test } from 'node:test';
import assert from 'node:assert/strict';
import { THEMES, THEME_IDS, REQUIRED, contrast, buildVars, resolveTheme, deriveAccent, pickOn, ACCENT_PRESETS } from '../src/ui/themes.js';

import {ANDROID_SKINS,androidPalette} from '../src/ui/themes.js';
import {normalizeGlass,requestedQuality,effectiveGlass,designPalette,buildGlassDesign,blendOver} from '../src/ui/glass-design.js';
const own = THEMES.filter((t) => t.colors);

test('id тем уникальны, есть светлая и тёмная и не меньше 10 новых', () => {
  assert.equal(new Set(THEME_IDS).size, THEME_IDS.length);
  assert.ok(THEME_IDS.includes('light') && THEME_IDS.includes('dark'));
  assert.ok(own.length >= 10, 'своих тем: ' + own.length);
  for (const t of THEMES) { assert.ok(t.name, t.id); assert.ok(t.base === 'light' || t.base === 'dark', t.id); }
});

test('у каждой темы заданы все обязательные цвета в виде #rrggbb', () => {
  for (const t of own) for (const k of REQUIRED) assert.match(String(t.colors[k]), /^#[0-9a-f]{6}$/i, `${t.id}.${k}`);
});

test('база темы соответствует яркости фона', () => {
  for (const t of own) { const light = contrast(t.colors.panel, '#ffffff') < 2; assert.equal(t.base, light ? 'light' : 'dark', t.id); }
});

test('контраст текста по WCAG AA', () => {
  for (const t of own) {
    const c = t.colors;
    for (const bg of [c.panel, c.bg, c.panel2]) assert.ok(contrast(c.text, bg) >= 4.5, `${t.id}: text/${bg} = ${contrast(c.text, bg).toFixed(2)}`);
    for (const bg of [c.panel, c.bg]) assert.ok(contrast(c.muted, bg) >= 3, `${t.id}: muted/${bg} = ${contrast(c.muted, bg).toFixed(2)}`);
    assert.ok(contrast(c.accent, c.panel) >= 3, `${t.id}: accent/panel = ${contrast(c.accent, c.panel).toFixed(2)}`);
    assert.ok(contrast('#ffffff', c.out2) >= 4.5, `${t.id}: белый на out2 = ${contrast('#ffffff', c.out2).toFixed(2)}`);
    assert.ok(contrast('#ffffff', c.out1) >= 3, `${t.id}: белый на out1 = ${contrast('#ffffff', c.out1).toFixed(2)}`);
    const v = buildVars(t);
    assert.ok(contrast(v['--accent-t'], c.accent) >= 4.5, `${t.id}: текст на акценте`);
  }
});

test('buildVars: у своих тем полный набор переменных, у светлой/тёмной пусто', () => {
  for (const id of ['light', 'dark']) assert.deepEqual(buildVars(THEMES.find((t) => t.id === id)), {});
  for (const t of own) {
    const v = buildVars(t);
    for (const k of ['--bg', '--panel', '--panel2', '--text', '--muted', '--line', '--accent', '--accent-t', '--out1', '--out2', '--a1', '--a2', '--a3', '--bgbase', '--g-fill', '--g-fill2', '--in-fill', '--shadow']) assert.ok(v[k], `${t.id} ${k}`);
  }
});

test('resolveTheme: auto идёт за системой, неизвестный id — тоже', () => {
  assert.equal(resolveTheme('auto', true).id, 'dark'); assert.equal(resolveTheme('auto', false).id, 'light');
  assert.equal(resolveTheme('нет-такой', true).id, 'dark'); assert.equal(resolveTheme('ocean', true).id, 'ocean');
});

test('свой акцент: читаемый на любой теме', () => {
  for (const hex of [...ACCENT_PRESETS, '#ffff00', '#00ff00', '#ffffff', '#000000', '#ff0000']) {
    for (const panel of ['#ffffff', '#171e26', '#000000']) {
      const d = deriveAccent(hex, panel);
      assert.ok(contrast('#ffffff', d.out2) >= 4.5, `${hex}: out2 ${contrast('#ffffff', d.out2).toFixed(2)}`);
      assert.ok(contrast('#ffffff', d.out1) >= 3, `${hex}: out1`);
      assert.ok(contrast(d.accent, panel) >= 3, `${hex} на ${panel}: ${contrast(d.accent, panel).toFixed(2)}`);
      assert.ok(contrast(pickOn(d.accent), d.accent) >= 4.5);
    }
  }
  const v = buildVars(THEMES.find((t) => t.id === 'forest'), '#d32f2f');
  assert.ok(v['--out2'] && v['--accent'] !== '#4fd08a');
  assert.deepEqual(buildVars(THEMES[0], 'мусор'), {});
});

// Mirrors Android GlassCustomization + GlassProfile tokens and tests the composited surfaces.
test('all Android skins preserved and legacy effect preference migration',()=>{
 for(const [id,,base] of ANDROID_SKINS){assert.ok(THEME_IDS.includes(id));assert.equal(resolveTheme(id,true).base,base);assert.equal(designPalette(resolveTheme(id,false)).bg,androidPalette(id).bg);}
 assert.deepEqual(normalizeGlass({scale:999,corners:-5,color:'url(x)',transparency:-99,blur:999,depth:NaN,highlight:50,readable:true}),{color:'theme',scale:120,corners:60,transparency:0,blur:100,depth:50,highlight:50,readable:true});
 assert.equal(requestedQuality({fx:'liquid'}),'realistic');assert.equal(requestedQuality({fx:'frosted'}),'soft');assert.equal(requestedQuality({fx:'off'}),'off');
 assert.equal(requestedQuality({fx:'liquid',glassQuality:'natural'}),'natural');
});
test('quality fallback: accessibility, low resources, unsupported GPU and blur-only mode',()=>{
 assert.equal(effectiveGlass({glassQuality:'realistic'},{backdrop:true,refraction:true}).mode,'refraction');
 assert.equal(effectiveGlass({glassQuality:'realistic'},{backdrop:true,refraction:false}).mode,'blur');
 assert.equal(effectiveGlass({glassQuality:'natural'},{backdrop:true,refraction:true}).mode,'blur');
 for(const env of [{softwareGpu:true},{cores:2},{memory:2},{backdrop:false},{highContrast:true},{forcedColors:true},{reducedTransparency:true}])assert.equal(effectiveGlass({},env).mode,'frosted');
 const soft=buildGlassDesign(resolveTheme('light',false),null,{glass:{readable:true}},{});
 assert.equal(soft.mode,'frosted');assert.equal(soft.colors.chrome,1);assert.equal(soft.colors.shell,1);assert.equal(soft.vars['--bag-blur'],'0px');
 const off=buildGlassDesign(resolveTheme('dark',true),null,{glassQuality:'off'},{});
 assert.equal(off.mode,'off');assert.equal(off.colors.chrome,1);
});
test('custom radius/size/strength/transparency modify geometry, not fonts',()=>{
 const theme=resolveTheme('light',false),env={backdrop:true,refraction:true};
 const a=buildGlassDesign(theme,null,{glass:{scale:85,corners:60,depth:0,blur:0,transparency:0}},env),b=buildGlassDesign(theme,null,{glass:{scale:120,corners:150,depth:100,blur:100,transparency:100}},env);
 assert.equal(a.depth,0);assert.ok(b.depth>0);assert.equal(a.vars['--bag-blur'],'0px');
 assert.ok(parseFloat(b.vars['--r-card'])>parseFloat(a.vars['--r-card']));assert.ok(parseFloat(b.vars['--bag-chrome-height'])>parseFloat(a.vars['--bag-chrome-height']));assert.ok(parseFloat(a.vars['--bag-chrome-height'])>=48);
 assert.ok(a.colors.shell>=b.colors.shell);assert.ok(!Object.keys(a.vars).some(k=>/font/i.test(k)));
});
test('composited text and links have AA contrast on known wallpaper, black/white media, outgoing and custom tint',()=>{
 let combinations=0,min=99;const env={backdrop:true,refraction:true};
 for(const theme of THEMES)for(const quality of ['realistic','natural','soft','off'])for(const color of ['theme','#FF0000','#000000','#FFFFFF','#00FF00'])for(const transparency of [0,50,100]){
  const a=buildGlassDesign(theme,'#ff0000',{glassQuality:quality,glass:{color,transparency}},env),c=a.colors,p=designPalette(theme);
  const all=[p.bg,p.bgbase,p.a1,p.a2,p.a3].map(z=>blendOver(c.tint,z,c.shell)).concat(['#000000','#FFFFFF'].map(z=>blendOver(c.tint,z,c.chrome)),['#000000','#FFFFFF'].map(z=>blendOver(c.inColor,z,c.inAlpha)),c.out,p.panel,p.panel2);
  for(const bg of all)for(const name of ['text','muted','accent']){const ratio=contrast(c[name],bg);min=Math.min(min,ratio);assert.ok(ratio>=4.5,theme.id+' '+quality+' '+color+' '+transparency+' '+name+' '+ratio);}
  assert.ok(contrast(a.vars['--bag-primary'],a.vars['--bag-primary-fg'])>=4.5);combinations++;
 }
 console.log('BAG material:',combinations,'palette/profile/tint/opacity combinations; min contrast',min.toFixed(2));
});

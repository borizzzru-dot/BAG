import test from 'node:test';
import assert from 'node:assert/strict';
import {THEMES,contrast,resolveTheme} from '../src/ui/themes.js';
import {buildGlassDesign,blendOver} from '../src/ui/glass-design.js';
import {captionPalette,captionInset,CAPTION_HEIGHT} from '../src/ui/caption-style.js';
const env={backdrop:true,refraction:true,cores:8,memory:8};
test('all BAG palettes give native symbols and drag title readable contrast, including tinted glass',()=>{
  for(const theme of THEMES)for(const quality of ['realistic','natural','soft','off'])for(const color of ['theme','#FF0080','#00FF85']){
    const appearance=buildGlassDesign(theme,undefined,{glassQuality:quality,glass:{color,transparency:90}},env);
    const p=captionPalette(theme,appearance);
    for(const k of ['color','symbolColor','gleam','border'])assert.match(p[k],/^#[0-9A-F]{6}$/);
    assert.ok(contrast(p.symbolColor,p.color)>=4.5-1e-6,`${theme.id}/${quality} native ${JSON.stringify(p)}`);
    assert.ok(contrast(p.symbolColor,p.gleam)>=4.5-1e-6,`${theme.id}/${quality} sheen`);
    assert.equal(p.glass,quality!=='off');
    if(p.glass)for(const back of ['#000000','#FFFFFF'])assert.ok(contrast(p.symbolColor,blendOver(p.gleam,back,.92))>=4.5-1e-6);
    if(quality==='off')assert.equal(p.color,p.gleam);
  }
});
test('Auto preserves system selection; forced contrast and reduced transparency use opaque caption',()=>{
  for(const dark of [false,true]){
    const theme=resolveTheme('auto',dark),a=buildGlassDesign(theme,null,{glassQuality:'realistic'},{...env,highContrast:true,reducedTransparency:true});
    const p=captionPalette(theme,a);assert.equal(p.glass,false);assert.equal(p.color,p.gleam);assert.ok(contrast(p.symbolColor,p.color)>=4.5);
  }
  const l=resolveTheme('light',false),d=resolveTheme('dark',true);
  assert.notEqual(captionPalette(l,buildGlassDesign(l,null,{},env)).color,captionPalette(d,buildGlassDesign(d,null,{},env)).color);
});
test('popover clamp uses actual rendered caption, never assumes a fixed DPI',()=>{
  assert.equal(CAPTION_HEIGHT,36);
  assert.equal(captionInset({getElementById:()=>null}),0);
  assert.equal(captionInset({getElementById:()=>({getBoundingClientRect:()=>({height:0})})}),0);
  assert.equal(captionInset({getElementById:()=>({getBoundingClientRect:()=>({height:34.5})})}),35);
});

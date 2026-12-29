// Appearance UI shared by all desktop themes, local preference only.
import {h,clear} from './util.js';
import {ctx,savePrefs,applyTheme} from './ctx.js';
import {normalizeGlass,requestedQuality,QUALITY_LABELS,GLASS_DEFAULTS} from './glass-design.js';
import {ico} from './icons.js';
export function glassSettings(){
 const section=h('section',{class:'bag-glass-settings','aria-label':'Визуальная текстура'}),controls=h('div',{class:'bag-glass-settings'});
 const update=patch=>{ctx.prefs.glass=normalizeGlass({...normalizeGlass(ctx.prefs.glass),...patch});savePrefs();applyTheme();};
 const mode=h('select',{class:'inp',onchange:e=>{ctx.prefs.glassQuality=e.target.value;ctx.prefs.fx=({realistic:'liquid',natural:'frosted',soft:'frosted',off:'off'})[e.target.value];savePrefs();applyTheme();}});
 for(const [v,n] of Object.entries(QUALITY_LABELS))mode.append(h('option',{value:v},n));mode.value=requestedQuality(ctx.prefs);
 const output=h('div',{class:'hint','aria-live':'polite'});
 const refresh=()=>{const a=ctx.glassAppearance;if(a){output.textContent=a.accessible?'Системное упрощение: непрозрачные поверхности для читаемости.':a.constrained?'Упрощение для графики/ресурсов: мягкий режим.':a.mode==='refraction'?'Линза · мягкое размытие фона':a.mode==='blur'?'Размытие фона без преломления':a.mode==='frosted'?'Матовое стекло без GPU-эффекта':'Эффекты отключены';}};
 const colorbar=h('div',{class:'bag-glass-colors'});
 const paintColors=()=>{clear(colorbar);const v=normalizeGlass(ctx.prefs.glass).color;
  colorbar.append(h('button',{class:'btn'+(v==='theme'?' primary':''),onclick:()=>{update({color:'theme'});paintColors();}},'Из темы'),
  h('label',null,h('span',{class:'hint'},' Свой оттенок '),h('input',{type:'color',value:v==='theme'?'#A5C8E9':v,'aria-label':'Оттенок стекла',oninput:e=>{update({color:e.target.value});},onchange:paintColors})));
 };
 const slider=(name,key,min,max,desc)=>{const c=normalizeGlass(ctx.prefs.glass),o=h('output',null,String(c[key])+'%'),r=h('input',{type:'range',min,max,step:1,value:c[key],'aria-label':name,title:desc,oninput:e=>{const n=Number(e.target.value);o.textContent=n+'%';update({[key]:n});}});
 return h('label',{class:'bag-glass-control'},h('span',null,name),o,r);
 };
 const draw=()=>{clear(controls);paintColors();const c=normalizeGlass(ctx.prefs.glass);
  const readable=h('input',{type:'checkbox',checked:c.readable,onchange:e=>update({readable:e.target.checked})});
  controls.append(colorbar,slider('Размер панелей','scale',85,120,'Высота и отступы панелей без изменения шрифта'),slider('Скругление','corners',60,150,'Радиусы окон и пузырей; аватары остаются круглыми'),slider('Прозрачность','transparency',0,100,'Контраст ограничивает максимальную прозрачность'),slider('Размытие','blur',0,100,'В реалистичном и естественном режимах'),slider('Глубина линзы','depth',0,100,'Преломление в реалистичном режиме'),slider('Блики по краям','highlight',0,100,'Световой контур по форме элемента'),h('label',{class:'bag-glass-check'},readable,h('span',null,'Повышенная читаемость (непрозрачное стекло)')),h('button',{class:'btn',onclick:()=>{ctx.prefs.glass={...GLASS_DEFAULTS};ctx.prefs.glassQuality='realistic';ctx.prefs.fx='liquid';mode.value='realistic';savePrefs();applyTheme();draw();}},'Сбросить визуальную текстуру'));
 };
 draw();refresh();
 section.append(h('h3',null,'Визуальная текстура'),h('div',{class:'bag-glass-preview','aria-hidden':'true'},h('div',{class:'bag-glass-demo'},ico('search'),h('b',null,'BAG · Liquid Glass'),ico('gear'))),h('label',{class:'field'},h('span',null,'Качество стекла'),mode),output,controls,h('p',{class:'hint'},'Цвет и прозрачность ограничиваются для контрастности текста. Настройка размера меняет поля и высоты, а не размер букв. Настройки хранятся только на этом ПК.'));
 section.refreshBagGlass=refresh;
 return section;
}

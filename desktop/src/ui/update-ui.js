import {h,clear,fmtSize} from './util.js';

// One view for both About and the automatic notification. All actions call the
// narrow preload interface; renderer never supplies a path, URL or digest.
export function updatePanel({native,info,prepare,confirm,busy}) {
  const panel=h('section',{'aria-label':'Обновления BAG'});
  const message=h('p',{class:'hint',role:'status','aria-live':'polite'});
  const bar=h('progress',{max:100,value:0,style:{width:'100%',display:'none'},'aria-label':'Загрузка обновления'});
  let release=null,working=false,ready=false,unsub=null,closed=false,downloading=false;
  const check=h('button',{class:'btn',onclick:async()=>{
    if(working)return;
    working=true;refresh();message.textContent='Проверяю обновления…';
    try{
      release=await native.checkUpdate();ready=false;
      const cmp=(a,b)=>{const x=a.split('.').map(Number),y=b.split('.').map(Number);for(let i=0;i<3;i++)if(x[i]!==y[i])return x[i]-y[i];return 0;};
      if(!release){message.textContent='Не удалось проверить обновления. Проверьте интернет и повторите.';}
      else if(cmp(release.version,info.version)<=0){release=null;message.textContent='У вас последняя версия.';}
      else message.textContent='Доступна версия '+release.version+' · '+fmtSize(release.size);
    }catch{release=null;message.textContent='Не удалось проверить обновления. Повторите попытку.';}
    finally{working=false;refresh();}
  }},'Проверить обновления');
  const download=h('button',{class:'btn primary',onclick:async()=>{
    if(working||!release)return;
    working=true;downloading=true;bar.style.display='block';refresh();message.textContent='Начинаю скачивание…';
    try{
      const r=await native.downloadUpdate(release.version);ready=r?.ready===true;
      message.textContent=r?.message||'Не удалось скачать обновление';
    }catch{message.textContent='Не удалось скачать обновление. Повторите попытку.';}
    finally{working=false;downloading=false;bar.style.display='none';refresh();}
  }},'Скачать обновление');
  const cancel=h('button',{class:'btn',onclick:()=>native.cancelUpdate()},'Отменить скачивание');
  const launch=h('button',{class:'btn primary',onclick:async()=>{
    if(working||!ready||!release)return;
    if(busy()){message.textContent='Сначала завершите звонок.';return;}
    working=true;refresh();
    const text=info.portable?'Новая портативная версия скачана отдельно. Закройте старую BAG и откройте новый файл из папки.':'Размер и SHA-256 проверены по данным GitHub. Это не цифровая подпись издателя: Windows может показать «Неизвестный издатель». Не отключайте защиту. Установщик откроется в обычном окне Windows.';
    try{
      if(!await confirm(info.portable?'Открыть папку обновления?':'Открыть установщик BAG?',text,info.portable?'Открыть папку':'Открыть установщик'))return;
      if(busy()){message.textContent='Сначала завершите звонок.';return;}
      if(!await prepare()){message.textContent='Не удалось сохранить данные или идёт звонок. Обновление не запущено.';return;}
      if(busy()){message.textContent='Сначала завершите звонок.';return;}
      const r=await (info.portable?native.showUpdateFolder(release.version):native.launchUpdate(release.version));
      message.textContent=r?.message||'Не удалось открыть обновление';
    }catch{message.textContent='Не удалось открыть обновление.';}
    finally{working=false;refresh();}
  }},info.portable?'Открыть папку новой версии':'Установить обновление');
  const controls=h('div',{class:'row',style:{flexWrap:'wrap'}});
  const refresh=()=>{
    if(closed)return;check.disabled=working;download.disabled=working;launch.disabled=working;
    clear(controls);controls.append(check);
    if(release&&!ready){controls.append(download);if(working&&bar.style.display!=='none')controls.append(cancel);}
    if(ready)controls.append(launch);
  };
  unsub=native.onUpdateProgress(p=>{
    if(closed||!working)return;
    if(p.state==='downloading'&&p.total>0){bar.style.display='block';bar.value=Math.min(100,Math.floor(p.received*100/p.total));message.textContent='Скачиваю: '+fmtSize(p.received)+' из '+fmtSize(p.total)+' ('+bar.value+'%)';}
    else if(p.state==='checking')message.textContent='Проверяю версию…';
    else if(p.state==='verifying'){bar.value=100;message.textContent='Проверяю целостность и отметку безопасности Windows…';}
  });
  panel.append(controls,bar,message,h('p',{class:'hint'},'Обновление не запускается автоматически. Windows продолжит обычные проверки безопасности.'));
  refresh();
  return {panel,dispose:()=>{closed=true;unsub?.();if(downloading)native.cancelUpdate().catch(()=>{});}};
}

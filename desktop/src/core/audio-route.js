// Windows call audio routing only; never changes the OS device configuration.
// Devicechange, grouping, permissions: https://www.w3.org/TR/mediacapture-streams/
// Output permission and sink fallback: https://www.w3.org/TR/audio-output/
// Chromium Windows alias mapping: https://chromium.googlesource.com/chromium/src/+/HEAD/media/audio/audio_manager_base.cc
const alias=id=>id==='default'||id==='communications';
const real=(list,kind)=>list.filter(d=>d.kind===kind&&d.deviceId&&!alias(d.deviceId));
const byId=(list,kind,id)=>list.find(d=>d.kind===kind&&d.deviceId===id);
const group=(list,kind,id)=>byId(list,kind,id)?.groupId||'';
function endpoint(list,kind,g){
  if(!g)return '';
  const items=real(list,kind).filter(d=>d.groupId===g);
  if(items.length===1)return items[0].deviceId;
  // Multiple Bluetooth profiles can share a physical group. Use the OS's
  // explicit communications/default alias, never guess which profile works.
  for(const id of ['communications','default'])if(group(list,kind,id)===g)return id;
  return '';
}
function defaultEndpoint(list,kind){
  for(const id of ['communications','default'])if(byId(list,kind,id)){
    const g=group(list,kind,id);return endpoint(list,kind,g)||id;
  }
  return '';
}
function pairs(list){
  return [...new Set(real(list,'audioinput').map(d=>d.groupId).filter(Boolean))].filter(g=>endpoint(list,'audioinput',g)&&endpoint(list,'audiooutput',g));
}
export function chooseAudioRoute(list,prefs={},previous=[],prior=null){
  list=Array.isArray(list)?list:[]; previous=Array.isArray(previous)?previous:[];
  const gs=pairs(list),old=new Set(pairs(previous));
  let selected=prior?.group&&gs.includes(prior.group)?prior.group:'';
  const fresh=gs.filter(g=>!old.has(g));
  const comm=group(list,'audioinput','communications');
  const def=group(list,'audioinput','default');
  const pairedAlias=(g,id)=>g&&gs.includes(g)&&g===group(list,'audiooutput',id);
  const changedAlias=(g,id)=>pairedAlias(g,id)&&(
    group(previous,'audioinput',id)!==g||group(previous,'audiooutput',id)!==g);
  const newPair=previous.length&&fresh.length===1||previous.length&&changedAlias(comm,'communications')||previous.length&&changedAlias(def,'default');
  if(previous.length&&fresh.length===1)selected=fresh[0];
  else if(previous.length&&changedAlias(comm,'communications'))selected=comm;
  else if(previous.length&&changedAlias(def,'default'))selected=def;
  else if(!selected)selected=pairedAlias(comm,'communications')?comm:pairedAlias(def,'default')?def:'';
  const pm=typeof prefs.mic==='string'?prefs.mic:'',ps=typeof prefs.spk==='string'?prefs.spk:'';
  // Explicit manual choices survive disconnection. Auto counterpart may
  // match that device but must not jump to an unrelated newly attached pair.
  if(pm||ps){
    const gm=pm&&group(list,'audioinput',pm),gs=ps&&group(list,'audiooutput',ps);
    selected=gm&&(!gs||gm===gs)?gm:gs&&!gm?gs:'';
  }
  const manual=(kind,id)=>id&&byId(list,kind,id)?id:'';
  const mic=manual('audioinput',pm)||endpoint(list,'audioinput',selected)||defaultEndpoint(list,'audioinput');
  let override=!newPair&&!pm&&!ps&&byId(list,'audiooutput',prior?.outputOverride)?prior.outputOverride:'';
  if(!newPair&&!pm&&!ps&&previous.length){
    // Output-only headphones are safe when Windows changed an explicitly
    // designated output alias. Keep the existing microphone, never guess.
    for(const id of ['communications','default']){
      const g=group(list,'audiooutput',id);
      if(g&&g!==group(previous,'audiooutput',id)&&g!==selected){override=endpoint(list,'audiooutput',g)||id;break;}
    }
  }
  const spk=manual('audiooutput',ps)||override||endpoint(list,'audiooutput',selected)||defaultEndpoint(list,'audiooutput');
  return {mic,spk,group:selected,outputOverride:override};
}
const sinkOps=new WeakMap();
export function playOnSink(element,id){
  if(!element?.setSinkId)return Promise.resolve(false);
  const prev=sinkOps.get(element)||Promise.resolve();
  const task=prev.catch(()=>{}).then(async()=>{
    if(sinkOps.get(element)!==task)return false;
    try{await element.setSinkId(id||'');return true;}
    catch{if(sinkOps.get(element)!==task)return false;try{await element.setSinkId('');}catch{}return false;}
  });
  sinkOps.set(element,task);return task;
}
export class LiveAudioRoute {
  constructor({mediaDevices,getPrefs,getTrack,replaceMic,onRoute,onError=()=>{},delay=180}){
    Object.assign(this,{mediaDevices,getPrefs,getTrack,replaceMic,onRoute,onError,delay});
    this.route=null;this.devices=[];this.token=0;this.active=false;this.timer=null;this.tail=Promise.resolve();
    this.changed=()=>{this.token++;clearTimeout(this.timer);if(this.active)this.timer=setTimeout(()=>this.refresh(),this.delay);};
    this.trackEnded=()=>this.changed();
  }
  get sink(){return this.route?.spk??this.getPrefs().spk??'';}
  start(){
    this.stop();this.active=true;
    this.mediaDevices?.addEventListener?.('devicechange',this.changed);this.watchTrack();
    return this.refresh();
  }
  watchTrack(){
    this.watched?.removeEventListener?.('ended',this.trackEnded);
    this.watched=this.getTrack();this.watched?.addEventListener?.('ended',this.trackEnded);
  }
  stop(){
    this.active=false;this.token++;clearTimeout(this.timer);this.timer=null;
    this.mediaDevices?.removeEventListener?.('devicechange',this.changed);
    this.watched?.removeEventListener?.('ended',this.trackEnded);this.watched=null;
    this.route=null;this.devices=[];
  }
  refresh(){
    if(!this.active)return Promise.resolve(false);
    clearTimeout(this.timer);this.timer=null;
    const token=++this.token,valid=()=>this.active&&token===this.token;
    const job=this.tail.catch(()=>{}).then(async()=>{
      if(!valid())return false;
      let list;try{list=await this.mediaDevices.enumerateDevices();}catch{return false;}
      if(!valid()||!Array.isArray(list)||!list.some(d=>d.deviceId&&(d.kind==='audioinput'||d.kind==='audiooutput')))return false;
      const old=this.route,previous=this.devices,route=chooseAudioRoute(list,this.getPrefs(),previous,old);
      const track=this.getTrack(),current=track?.getSettings?.().deviceId;
      // Only compare physical identity for aliases; the OS may return the
      // physical ID or the alias itself on the capture track.
      const same=route.mic===current||(!route.mic&&track?.readyState!=='ended')||(
        alias(route.mic)&&current&&group(list,'audioinput',route.mic)&&group(list,'audioinput',route.mic)===group(list,'audioinput',current));
      if(track&&(!same||track.readyState==='ended')){
        try{
          if(!await this.replaceMic(route.mic,valid))return false;
          if(!valid())return false;
          this.watchTrack();
        }catch(e){
          if(!valid())return false;
          if(track.readyState==='ended'&&route.mic&&['NotFoundError','OverconstrainedError'].includes(e?.name)){
            try{if(!await this.replaceMic('',valid)||!valid())return false;route.mic='';route.group='';this.watchTrack();}
            catch{if(valid())this.onError();return false;}
          }else{this.onError();return false;}
        }
      }
      if(!valid())return false;
      this.devices=list;this.route=route;
      if(!old||old.spk!==route.spk||group(list,'audiooutput',route.spk)!==group(previous,'audiooutput',old.spk))this.onRoute(route);
      return true;
    });
    this.tail=job.catch(()=>false);return job;
  }
}

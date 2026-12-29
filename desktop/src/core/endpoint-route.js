// Windows 10 fallback: Chromium endpoint WASAPI loopback captures the default eRender/eConsole endpoint.
// Chromium maps the default/communications audiooutput aliases to the group ID of their real endpoint.
// Never authorize loopback merely because two deviceId strings differ (aliases may point to the same endpoint).
const aliases = new Set(['', 'default', 'communications']);
export function distinctOutputRoutes(devices) {
  const outputs = (devices || []).filter(d => d.kind === 'audiooutput');
  const def = outputs.find(d => d.deviceId === 'default' && d.groupId && d.label);
  if (!def) return [];
  const real = outputs.filter(d => d.deviceId && !aliases.has(d.deviceId) && d.groupId && d.label);
  const defaults = real.filter(d => d.groupId === def.groupId);
  if (defaults.length !== 1) return []; // cannot identify exactly one concrete default endpoint
  return real.filter(d => d.groupId !== def.groupId && real.filter(x => x.groupId === d.groupId).length === 1)
    .map(d => ({ id: d.deviceId, group: d.groupId, label: d.label, defaultId: defaults[0].deviceId, defaultGroup: def.groupId, defaultLabel: defaults[0].label }));
}
export function sameOutputRoute(a,b) {
  return !!(a&&b&&a.id===b.id&&a.group===b.group&&a.defaultId===b.defaultId&&a.defaultGroup===b.defaultGroup);
}
export async function verifiedOutputRoute(mediaDevices, selected) {
  try { return distinctOutputRoutes(await mediaDevices.enumerateDevices()).find(d => d.id === selected) || null; } catch { return null; }
}

/** Explicit WebAudio sink: Chromium stops with a render error when an explicitly selected sink disappears,
 * rather than automatically switching to the default endpoint. No connection to the default output here.
 * A device change/route error invalidates the capture BEFORE normal call playback is restored.
 */
export async function openEndpointOutput({AC, mediaDevices, selected, beforeResume, onLost}) {
  const route=await verifiedOutputRoute(mediaDevices,selected);
  if(!route||!AC||typeof AC.prototype.setSinkId!=='function')throw Error('Не удалось подтвердить отдельное устройство звука звонка');
  let ac;
  let closed=false, invalid=false, resumed=false, watch=null, checking=false;
  const nodes=new Map();
  const lose=()=>{if(closed||invalid)return;invalid=true;onLost?.();};
  const listener=()=>lose();
  const sinkChanged=()=>{if(ac?.sinkId!==route.id)lose();};
  const valid=async()=>{if(closed||invalid||ac?.sinkId!==route.id||ac.state!=='running')return false;const now=await verifiedOutputRoute(mediaDevices,selected);return !closed&&!invalid&&ac.sinkId===route.id&&ac.state==='running'&&sameOutputRoute(route,now);};
  const sync=(tracks,volume)=>{
    if(closed||invalid)return;
    try{for(const t of tracks){
      let n=nodes.get(t.id);
      if(!n){const src=ac.createMediaStreamSource(new MediaStream([t])),gain=ac.createGain();src.connect(gain).connect(ac.destination);n={src,gain};nodes.set(t.id,n);}
      n.gain.gain.value=volume(t);
    }
    for(const [id,n] of nodes)if(!tracks.some(t=>t.id===id)){n.src.disconnect();n.gain.disconnect();nodes.delete(id);}}catch{lose();}
  };
  const close=()=>{if(closed)return;closed=true;mediaDevices.removeEventListener?.('devicechange',listener);clearInterval(watch);ac?.removeEventListener?.('sinkchange',sinkChanged);ac?.removeEventListener?.('error',listener);ac?.removeEventListener?.('statechange',stateChange);for(const n of nodes.values()){try{n.src.disconnect();n.gain.disconnect();}catch{}}nodes.clear();ac?.close().catch(()=>{});};
  const stateChange=()=>{if(resumed&&ac.state!=='running')lose();};
  try{
    // Constructor selects the explicit sink before any source can render. setSinkId also confirms availability.
    ac=new AC({sinkId:route.id,sampleRate:48000});
    await ac.setSinkId(route.id);
    if(ac.sinkId!==route.id||!sameOutputRoute(route,await verifiedOutputRoute(mediaDevices,selected)))throw Error('Устройство вывода изменилось');
    mediaDevices.addEventListener?.('devicechange',listener);
    ac.addEventListener?.('sinkchange',sinkChanged);ac.addEventListener?.('error',listener);ac.addEventListener?.('statechange',stateChange);
    const output={route,sync,valid,close,sinkId:()=>ac.sinkId};
    // Pause/mute the old HTMLAudio elements before connecting these streams to the explicitly selected device.
    beforeResume?.(output);
    await ac.resume();resumed=true;
    if(!await valid())throw Error('Отдельный аудиовыход недоступен');
    watch=setInterval(async()=>{if(checking||closed||invalid)return;checking=true;try{if(!await valid())lose();}finally{checking=false;}},1000);
    return output;
  }catch(e){close();throw e;}
}

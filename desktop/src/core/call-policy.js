// Network/signaling policy shared by Windows single and group calls.
export const DEFAULT_BAG_SERVER = 'wss://bag.al29bag.site';
export const LEGACY_BAG_SERVER = 'wss://bag.al29bag.site:8443';
export function serverCandidates(url) {
  return [DEFAULT_BAG_SERVER, LEGACY_BAG_SERVER].includes(url)
    ? [DEFAULT_BAG_SERVER, LEGACY_BAG_SERVER] : [url];
}
const STUN = ['stun:stun.l.google.com:19302', 'stun:stun1.l.google.com:19302'];
export function callIceServers(turn) {
  // Never synthesize a STUN/TCP endpoint from TURN, or a TURN endpoint from DNS.
  // Only configured, syntactically valid endpoints and supplied credentials.
  const urls = [...new Set(Array.isArray(turn?.urls) ? turn.urls.filter(u => typeof u === 'string' &&
    /^turns?:[a-z0-9.\-\[\]:]+(?:\?transport=(?:udp|tcp))?$/i.test(u) && u.length <= 512) : [])];
  const servers = [{ urls: STUN.slice() }];
  if (urls.length && typeof turn.username === 'string' && turn.username.length &&
      typeof turn.credential === 'string' && turn.credential.length) {
    const rank = u => /^turn:/i.test(u) && !/transport=tcp$/i.test(u) ? 0 : 1;
    servers.push({ urls: urls.sort((a,b) => rank(a)-rank(b)), username: turn.username, credential: turn.credential });
  }
  return servers;
}
export function browserNetworkBudget(connection) {
  const type = String(connection?.type || '').toLowerCase();
  const effective = String(connection?.effectiveType || '').toLowerCase();
  // Chromium's downlink estimate is NOT a measured uplink.
  // No false uplink cap from download speed.
  return { constrained: type === 'cellular' || !!connection?.saveData ||
    ['slow-2g','2g','3g'].includes(effective) };
}
export function videoBudget(topBps, adaptive, constrained, estimateBps, legs=1) {
  const top = Number.isFinite(topBps) ? Math.max(1, topBps) : 2500000;
  if (adaptive === false) return top;
  const count = Math.max(1, Number.isFinite(legs) ? Math.floor(legs) : 1);
  const estimate = typeof estimateBps === 'number' && Number.isFinite(estimateBps) && estimateBps > 0
    ? Math.min(estimateBps, 100000000) : null;
  const reserve = constrained ? .68 : .85;
  const target = estimate == null ? (constrained ? 650000 : 1800000)/count
    : estimate*reserve/(constrained ? count : 1)-100000;
  return Math.floor(Math.max(Math.min(top,40000), Math.min(top,target)));
}
export function availableOutgoing(stats) {
  let chosen;
  // selectedCandidatePairId takes precedence when browser exposes it.
  stats?.forEach(r => { if (r.type === 'transport' && r.selectedCandidatePairId) {
    const p = stats.get(r.selectedCandidatePairId);
    if (p?.state === 'succeeded' && p.availableOutgoingBitrate > 0) chosen = p.availableOutgoingBitrate;
  } });
  if (chosen == null) stats?.forEach(r => {
    if (r.type === 'candidate-pair' && r.state === 'succeeded' && r.nominated && r.availableOutgoingBitrate > 0)
      chosen ??= r.availableOutgoingBitrate;
  });
  return chosen;
}
export async function tuneRtpSender(sender, { maxBitrate, degradationPreference, audio = false }) {
  // Chromium validates sender's existing encoding count; never invent encodings.
  // Apply portable maxBitrate first, then priority hints (optional on Chromium).
  if (!sender?.getParameters || !sender?.setParameters) return;
  try {
    let p = sender.getParameters();
    if (!p.encodings?.length) return;
    let changed = false;
    if (!audio && Number.isFinite(maxBitrate)) for (const e of p.encodings) {
      if (e.maxBitrate == null || Math.abs(e.maxBitrate-maxBitrate)>maxBitrate*.10) {
        e.maxBitrate = maxBitrate; changed = true;
      }
    }
    if (!audio && degradationPreference && p.degradationPreference !== degradationPreference) {
      p.degradationPreference = degradationPreference; changed = true;
    }
    if (changed) await sender.setParameters(p);
    p = sender.getParameters();
    let priorityChanged = false;
    for (const e of p.encodings || []) {
      if (e.priority !== (audio ? 'high' : 'low')) { e.priority = audio ? 'high' : 'low'; priorityChanged = true; }
      if ('networkPriority' in e && e.networkPriority !== (audio ? 'high' : 'low')) {
        e.networkPriority = audio ? 'high' : 'low'; priorityChanged = true;
      }
    }
    if (priorityChanged) await sender.setParameters(p);
  } catch {} // Media still works on engines not supporting a specific hint.
}
export function scopedCallId(value) { return typeof value === 'string' && /^[a-zA-Z0-9_-]{1,64}$/.test(value) ? value : ''; }
export function scopedDevice(value) { return typeof value === 'string' && /^[a-f0-9]{12}$/.test(value) ? value : ''; }
export const ROUTING_FIELDS = ['cid','gid','toDevice','peer'];
export function validRoutingBody(body, envelope) {
  if (!body || typeof body !== 'object' || Array.isArray(body)) return false;
  return ROUTING_FIELDS.every(k => envelope[k] == null || envelope[k] === '' || String(envelope[k]) === String(body[k]));
}
export function callEnvelope(type,to,body,enc) {
  const outer = { type,to,enc };
  for (const k of ROUTING_FIELDS) if (typeof body[k] === 'string' && body[k]) outer[k] = body[k];
  return outer;
}
export class CallScope {
  constructor(cid='', peerDevice='', strict=false) { this.cid=scopedCallId(cid); this.peerDevice=scopedDevice(peerDevice); this.strict=!!strict && !!this.cid; }
  match(message, ownDevice='', bind=false) {
    const cid = scopedCallId(message.cid), sender=scopedDevice(message.fromDevice), target=scopedDevice(message.toDevice);
    if ((message.cid && !cid) || (message.fromDevice && !sender) || (message.toDevice && !target)) return false;
    if (cid && cid !== this.cid || this.strict && !cid) return false;
    if (target && ownDevice && target !== ownDevice) return false;
    if (this.peerDevice && sender && this.peerDevice !== sender) return false;
    if (bind) { if (cid) this.strict=true; if (!this.peerDevice && sender) this.peerDevice=sender; }
    return true;
  }
  fields(self=false) { return { ...(this.cid ? {cid:this.cid} : {}), ...(!self && this.peerDevice ? {toDevice:this.peerDevice} : {}) }; }
}

// These are bounded capture requests, not promises about negotiated RTP.
export const SHARE_PROFILES=Object.freeze({
 game:Object.freeze({label:'Игры • 1080p / до 60 к/с',res:'1080',fps:60,topBps:6000000,hint:'motion'}),
 clarity:Object.freeze({label:'Текст • 1080p / до 15 к/с',res:'1080',fps:15,topBps:3000000,hint:'detail'}),
 economy:Object.freeze({label:'Слабая сеть • 720p / до 15 к/с',res:'720',fps:15,topBps:850000,hint:'detail'})
});
export function shareConfiguration(p={}){
 const selected=Object.hasOwn(SHARE_PROFILES,p.shareProfile)?SHARE_PROFILES[p.shareProfile]:null;
 const res=selected?.res||(['720','1080','native'].includes(p.shareRes)?p.shareRes:'1080');
 const fps=selected?.fps||([15,30,60].includes(Number(p.shareFps))?Number(p.shareFps):30);
 const dimensions=res==='native'?{}:res==='720'?{width:{max:1280},height:{max:720}}:{width:{max:1920},height:{max:1080}};
 const topBps=selected?.topBps||({720:[2500000,3500000],1080:[4000000,6000000],native:[6000000,9000000]}[res][fps>30?1:0]);
 return {res,fps,topBps,hint:selected?.hint||(fps>15?'motion':'detail'),video:{...dimensions,frameRate:{ideal:fps,max:fps}}};
}

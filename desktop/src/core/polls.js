// Android Polls.kt wire format. Never use object prototype as a voter/option key.
export const MAX_OPTIONS = 12;
const MAX_PHOTOS=80000, MAX_PROPOSALS=64;
const own=(o,k)=>Object.prototype.hasOwnProperty.call(o||{},k);
const record=o=>o && typeof o==='object' && !Array.isArray(o) ? o : {};
const strings=(a,max)=>Array.isArray(a)?a.slice(0,max).filter(x=>typeof x==='string'):[];
const norm=s=>s.trim().toLowerCase();
const proposalId=id=>typeof id==='string' && /^n_[a-f0-9-]{36}$/.test(id);
const put=(o,k,v)=>Object.defineProperty(o,k,{value:v,enumerable:true,configurable:true,writable:true});
export function pollPhoto(v) { return typeof v==='string' && v.length>=4 && v.length<=MAX_PHOTOS && v.length%4===0 && /^[A-Za-z0-9+/=]+$/.test(v) ? v : null; }
export function initialOptions(o) {
  return strings(o?.opts,MAX_OPTIONS).map((label,i)=>({id:'o_'+i,label:label.slice(0,60),photo:pollPhoto(record(o.photos)['o_'+i])}));
}
export function pollConfig(o) {
  const s=record(o?.poll2), correct=initialOptions(o).some(x=>x.id===s.correct)?s.correct:null;
  return {names:s.names===true,multiple:s.multiple===true,adding:s.adding===true,changing:s.changing!==false,shuffle:s.shuffle===true,correct,deadline:Number.isSafeInteger(s.deadline)&&s.deadline>0?s.deadline:null};
}
export function isExtended(o) { const c=pollConfig(o);return !!o?.poll2 && (c.names||c.multiple||c.adding||!c.changing||c.shuffle||c.correct!==null||c.deadline!==null); }
export function closed(o,now=Date.now()) { const d=pollConfig(o).deadline; return d!==null && now>=d; }
export function createPoll(question,description,options,cfg={},questionPhoto=null,now=Date.now()) {
  const q=String(question).trim(),desc=String(description).trim();
  const labels=options.map(x=>String(x.label).trim());
  if(!q||q.length>120||String(description).length>500||labels.length<2||labels.length>MAX_OPTIONS||labels.some(x=>!x||x.length>60)||new Set(labels.map(norm)).size!==labels.length||cfg.correct!=null&&(!Number.isInteger(cfg.correct)||cfg.correct<0||cfg.correct>=labels.length)||cfg.deadline!=null&&(!Number.isSafeInteger(cfg.deadline)||cfg.deadline<=now))return null;
  const poll2={names:!!cfg.names,multiple:!!cfg.multiple,adding:!!cfg.adding,changing:cfg.changing!==false,shuffle:!!cfg.shuffle};
  if(cfg.correct!=null)poll2.correct='o_'+cfg.correct;if(cfg.deadline!=null)poll2.deadline=cfg.deadline;
  const photos={};options.forEach((x,i)=>{const v=pollPhoto(x.photo);if(v)photos['o_'+i]=v;});
  const result={q,desc,opts:labels,votes:{},poll2,ballots:{},proposals:{},photos};
  if(pollPhoto(questionPhoto))result.questionPhoto=questionPhoto;
  return result;
}
export function getOptions(o) {
  const base=initialOptions(o), seen=new Set(base.map(x=>norm(x.label)));
  const props=record(o?.proposals);
  for(const id of Object.keys(props).filter(proposalId).sort().slice(0,MAX_PROPOSALS)){
    if(base.length>=MAX_OPTIONS)break;
    const label=typeof props[id]?.label==='string'?props[id].label.trim():'';
    if(!label||label.length>60||seen.has(norm(label)))continue;
    seen.add(norm(label));base.push({id,label});
  }
  return base;
}
async function hexDigest(s){const b=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(s));return [...new Uint8Array(b)].map(x=>x.toString(16).padStart(2,'0')).join('');}
export async function displayOptions(o,mid,who){const a=getOptions(o);if(!pollConfig(o).shuffle)return a;const entries=await Promise.all(a.map(async x=>[await hexDigest(mid+'|'+who+'|'+x.id),x]));return entries.sort((x,y)=>x[0]<y[0]?-1:x[0]>y[0]?1:0).map(x=>x[1]);}
function rawBallot(o,who){
  if(own(o.ballots,who)){const b=record(o.ballots[who]);return {ids:strings(b.ids,MAX_OPTIONS),at:Number(b.at)||0,revision:String(b.revision||'')};}
  const v=own(o.votes,who)?o.votes[who]:-1;return Number.isInteger(v)&&v>=0&&v<initialOptions(o).length?{ids:['o_'+v],at:0,revision:'legacy'}:null;
}
export function ballot(o,who){ const allowed=new Set(getOptions(o).map(x=>x.id));return new Set((rawBallot(o,who)?.ids||[]).filter(x=>allowed.has(x))); }
export function results(o){const out=new Map();for(const k of new Set([...Object.keys(record(o.ballots)),...Object.keys(record(o.votes))])){const b=ballot(o,k);if(b.size)out.set(k,b);}return out;}
export function applyBallot(o,who,ids,at,rev){
  const c=pollConfig(o);
  if(typeof who!=='string'||!who.trim()||who.length>128||!Number.isSafeInteger(at)||at<=0||typeof rev!=='string'||rev.length<1||rev.length>128||!Array.isArray(ids)||ids.length>(c.multiple?MAX_OPTIONS:1)||new Set(ids).size!==ids.length||closed(o,at)||!c.changing&&!ids.length)return false;
  const initial=new Set(initialOptions(o).map(x=>x.id));
  if(ids.some(id=>!initial.has(id)&&!(c.adding&&proposalId(id))))return false;
  const old=rawBallot(o,who);
  if(old){const order=at===old.at?(rev<old.revision?-1:rev>old.revision?1:0):Math.sign(at-old.at);if(c.changing?order<=0:order>=0)return false;}
  else if(!ids.length)return false;
  o.ballots=record(o.ballots);if(!own(o.ballots,who)&&Object.keys(o.ballots).length>=1024)return false;
  put(o.ballots,who,{ids:[...ids].sort(),at,revision:rev});
  o.votes=record(o.votes);const original=ids.filter(id=>initial.has(id)).sort()[0];if(original==null)delete o.votes[who];else put(o.votes,who,Number(original.slice(2)));return true;
}
export function applyLegacy(o,who,opt,at=Date.now(),rev='legacy'){
  if(!Number.isInteger(opt)||opt<0||opt>=initialOptions(o).length||typeof who!=='string'||!who.trim()||who.length>128)return false;
  if(!isExtended(o)){o.votes=record(o.votes);if(!own(o.votes,who)&&Object.keys(o.votes).length>=1024)return false;put(o.votes,who,opt);return true;}
  return applyBallot(o,who,['o_'+opt],at,rev);
}
export function applyProposal(o,who,id,label,at){
  const c=pollConfig(o);const value=typeof label==='string'?label.trim():'';
  if(!c.adding||!Number.isSafeInteger(at)||at<=0||closed(o,at)||!proposalId(id)||!value||value.length>60||typeof who!=='string'||!who.trim()||who.length>128||initialOptions(o).length>=MAX_OPTIONS||initialOptions(o).some(x=>norm(x.label)===norm(value)))return false;
  o.proposals=record(o.proposals);if(own(o.proposals,id))return false;
  const keys=Object.keys(o.proposals);if(keys.length>=MAX_PROPOSALS){const last=keys.sort().at(-1);if(id>=last)return false;delete o.proposals[last];}
  put(o.proposals,id,{label:value,by:who});return true;
}
export function readPoll(msg){if(msg?.att?.kind!=='poll')return null;try{const o=JSON.parse(msg.att.extra);return o&&typeof o.q==='string'&&Array.isArray(o.opts)?o:null;}catch{return null;}}
export function changePoll(msg,fn){const o=readPoll(msg);if(!o||!fn(o))return false;msg.att.extra=JSON.stringify(o);return true;}
export function resetPoll(extra){try{const o=JSON.parse(extra);o.votes={};delete o.ballots;return JSON.stringify(o);}catch{return extra;}}

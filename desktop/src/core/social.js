// Status/avatars use the established BAG server protocol, not chat ciphertext.
// Received stories are kept ONLY in memory and discarded on disconnect; a
// reconnect must re-authorize each snapshot. No remote URLs or executable media.
export const STORY_TTL = 24 * 60 * 60 * 1000;
export const STORY_IMAGE_LIMIT = 160000;
export const AVATAR_IMAGE_LIMIT = 60000;
const ID = /^[a-z0-9_]{4,20}$/;
const SID = /^[A-Za-z0-9_-]{1,60}$/;
const EMOJI = ['👍','❤️','😂','😮','😢','🙏'];
export const storyKey = (author, sid) => `${author}:${sid}`;
const ids = (list) => [...new Set((Array.isArray(list) ? list : []).filter(x => typeof x === 'string' && ID.test(x)))].sort().slice(0, 1000);
const sameIds = (a,b) => JSON.stringify(ids(a)) === JSON.stringify(ids(b));
const validTime = (time, now) => Number.isSafeInteger(time) && time >= now - STORY_TTL && time <= now + 5 * 60 * 1000;
function bytesOf(b64, max) {
  if (typeof b64 !== 'string' || b64.length < 8 || b64.length > max || b64.length % 4 || !/^[A-Za-z0-9+/]+={0,2}$/.test(b64)) return null;
  try { return Uint8Array.from(atob(b64), c => c.charCodeAt(0)); } catch { return null; }
}
/** Inspect JPEG SOF before Chromium decoding; reject oversized, non-JPEG and SVG. */
export function jpegDimensions(bytes) {
  if (!bytes || bytes.length < 12 || bytes[0] !== 255 || bytes[1] !== 216) return null;
  let pos=2;
  while (pos+3 < bytes.length) {
    if (bytes[pos++] !== 255) return null;
    while (pos < bytes.length && bytes[pos] === 255) pos++;
    const m=bytes[pos++]; if (m === 0xd9 || m === 0xda) return null;
    if (m === 1 || (m >= 0xd0 && m <= 0xd7)) continue;
    const len=(bytes[pos]<<8)|bytes[pos+1];
    if (len<2 || pos+len>bytes.length) return null;
    if ([0xc0,0xc1,0xc2,0xc3,0xc5,0xc6,0xc7,0xc9,0xca,0xcb,0xcd,0xce,0xcf].includes(m) && len>=8) {
      const height=(bytes[pos+3]<<8)|bytes[pos+4], width=(bytes[pos+5]<<8)|bytes[pos+6];
      return width && height ? {width,height} : null;
    }
    pos+=len;
  }
  return null;
}
export function validJpeg(b64, limit=STORY_IMAGE_LIMIT, maxEdge=2048) {
  const d=jpegDimensions(bytesOf(b64,limit));
  return !!(d && d.width <= maxEdge && d.height <= maxEdge && d.width*d.height <= 4_194_304);
}
export function storyColor(value) { return '#' + ((Number(value)||0) & 0xffffff).toString(16).padStart(6,'0'); }
export function orderedStories(stories, me, now=Date.now()) {
  const by=new Map();
  for(const st of stories) if(validTime(st.time,now)) { const list=by.get(st.author)||[]; list.push(st); by.set(st.author,list); }
  return [...by.entries()].sort((a,b)=>Number(b[0]===me)-Number(a[0]===me) || Math.max(...b[1].map(s=>s.time))-Math.max(...a[1].map(s=>s.time)))
    .flatMap(([,list])=>list.sort((a,b)=>a.time-b.time || a.sid.localeCompare(b.sid)));
}
export class SocialState {
  constructor(client, { now=()=>Date.now(), timeout=7000 }={}) {
    this.client=client; this.now=now; this.timeout=timeout;
    this.stories=new Map(); this.comments=new Map(); this.stats=new Map(); this.avatars=new Map(); this.pending=new Map();
    this.policy=null; this.guard=false; this.durable=false; this.policyRequest=null;
    const s=client.state.settings ||= {};
    if(typeof s.storyViews !== 'boolean') s.storyViews=true;
    const local=client.state.social ||= {}; local.seen ||= {}; local.reacted ||= {}; local.calls ||= [];
    this.local=local;
  }
  notify() { this.client.emit('social'); }
  persistLocal() { this.pruneLocal(); this.client.changed(); this.notify(); }
  pruneLocal() { for(const map of [this.local.seen,this.local.reacted]) for(const [k,v] of Object.entries(map)) if(!v || !validTime(v.time,this.now())) delete map[k]; }
  allowed(author) { return author===this.client.me || this.client.state.contacts.some(c=>c.id===author); }
  onHello(m) {
    this.reset(false); this.durable=m.durableAck===true; this.guard=m.storyPolicyGuard===true;
    if(['public','contacts'].includes(m.storyAudience) && Array.isArray(m.storyContacts)) this.policy={audience:m.storyAudience,contacts:ids(m.storyContacts)};
    this.notify();
  }
  reset(emit=true) {
    this.policy=null; this.guard=false; this.durable=false;
    for(const req of this.pending.values()){ clearTimeout(req.timer); req.resolve({ok:false,reason:'disconnected'}); } this.pending.clear();
    if(this.policyRequest){clearTimeout(this.policyRequest.timer); this.policyRequest.resolve({ok:false,reason:'disconnected'}); this.policyRequest=null;}
    this.stories.clear(); this.comments.clear(); this.stats.clear(); if(emit)this.notify();
  }
  get list() { this.prune(); return orderedStories([...this.stories.values()], this.client.me,this.now()); }
  prune() {
    for(const [k,s] of this.stories) if(!this.allowed(s.author)||!validTime(s.time,this.now())) this.remove(k);
    // A hostile/very large subscription set must not exhaust desktop memory.
    const newest=[...this.stories.entries()].sort((a,b)=>Number(b[1].author===this.client.me)-Number(a[1].author===this.client.me)||b[1].time-a[1].time);
    for(const [k] of newest.slice(256))this.remove(k);
  }
  remove(k) { this.stories.delete(k); this.comments.delete(k); this.stats.delete(k); }
  contactsChanged(){ this.prune(); for(const id of this.avatars.keys()) if(!this.allowed(id)) this.avatars.delete(id); this.notify(); }
  setViews(value){ this.client.state.settings.storyViews=!!value;this.client.changed(); this.client.send({type:'privacy',storyViews:!!value}); this.notify(); }
  setAudience(audience, selected) {
    if(!this.policy || !this.guard || this.client.conn!=='online' || this.policyRequest || !['contacts','public'].includes(audience)) return Promise.resolve({ok:false,reason:'unsupported-policy'});
    const contacts=audience==='contacts'?ids(selected):[];
    return new Promise(resolve=>{this.policyRequest={audience,contacts,resolve,timer:setTimeout(()=>{this.policyRequest=null;this.policy=null;this.notify();resolve({ok:false,reason:'timeout'});},this.timeout)};
      if(!this.client.send({type:'privacy',storyAudience:audience,storyContacts:contacts,storyAudienceUpdate:true,storyContactsUpdate:true})){clearTimeout(this.policyRequest.timer);this.policyRequest=null;resolve({ok:false,reason:'offline'});}});
  }
  /** A status action requires durable server acknowledgement; no false success flags. */
  request(packet) {
    if(!this.durable || this.client.conn!=='online') return Promise.resolve({ok:false,reason:'unsupported-or-offline'});
    if(this.pending.size>=32)return Promise.resolve({ok:false,reason:'busy'});
    const opId=crypto.randomUUID();
    return new Promise(resolve=>{
      const req={packet,resolve,timer:setTimeout(()=>{this.pending.delete(opId);resolve({ok:false,reason:'timeout'});},this.timeout)};
      this.pending.set(opId,req);
      if(!this.client.send({...packet,opId})){clearTimeout(req.timer);this.pending.delete(opId);resolve({ok:false,reason:'offline'});}
    });
  }
  publish({text='',color=0,img=null,expectedPolicy=null}){
    text=String(text).trim().slice(0,500);
    if(!this.policy || !this.guard || this.policyRequest) return Promise.resolve({ok:false,reason:'unsupported-policy'});
    if(!expectedPolicy||expectedPolicy.audience!==this.policy.audience||!sameIds(expectedPolicy.contacts,this.policy.contacts))return Promise.resolve({ok:false,reason:'story-policy-changed'});
    if((!text&&!img) || (img&&!validJpeg(img))) return Promise.resolve({ok:false,reason:'invalid-media'});
    if(this.list.filter(s=>s.author===this.client.me).length>=8) return Promise.resolve({ok:false,reason:'limit'});
    const sid=crypto.randomUUID();
    return this.request({type:'status',sid,text,color:(Number(color)||0)&0xffffff,...(img?{img}:{}),expectedStoryAudience:this.policy.audience,expectedStoryContacts:this.policy.contacts});
  }
  isLive(st){return !!st && this.allowed(st.author) && this.stories.has(storyKey(st.author,st.sid)) && validTime(st.time,this.now());}
  deleteStory(st){return this.isLive(st)&&st.author===this.client.me?this.request({type:'status-del',sid:st.sid}):Promise.resolve({ok:false,reason:'unavailable'});}
  comment(st,text){text=String(text).trim().slice(0,300);return this.isLive(st)&&text?this.request({type:'status-comment',author:st.author,sid:st.sid,cid:crypto.randomUUID(),text}):Promise.resolve({ok:false,reason:'unavailable'});}
  deleteComment(st,c){return this.isLive(st)&&(c.from===this.client.me||st.author===this.client.me)?this.request({type:'status-comment-del',author:st.author,sid:st.sid,cid:c.cid}):Promise.resolve({ok:false,reason:'unavailable'});}
  async view(st){if(!this.isLive(st)||st.author===this.client.me)return;const k=storyKey(st.author,st.sid);if(this.local.seen[k])return;
    if(!this.client.state.settings.storyViews){this.local.seen[k]={time:st.time};this.persistLocal();return;}
    const r=await this.request({type:'status-view',author:st.author,sid:st.sid});if(r.ok&&this.isLive(st)){this.local.seen[k]={time:st.time};this.persistLocal();}return r;
  }
  async react(st,emoji){if(!this.isLive(st)||st.author===this.client.me||(!EMOJI.includes(emoji)&&emoji!==''))return {ok:false,reason:'unavailable'};
    const r=await this.request({type:'status-react',author:st.author,sid:st.sid,emoji});if(r.ok&&this.isLive(st)){const k=storyKey(st.author,st.sid);if(emoji)this.local.reacted[k]={emoji,time:st.time};else delete this.local.reacted[k];this.persistLocal();}return r;
  }
  setAvatar(data){if(!validJpeg(data,AVATAR_IMAGE_LIMIT,256)||this.client.conn!=='online')return false;return this.client.send({type:'avatar',data});}
  addCall(s,result,duration){if(!s?.peer)return;this.local.calls.unshift({peer:s.peer,group:!!s.group,members:ids(s.members),video:!!s.video,incoming:!!s.incoming,result:String(result||'failed'),duration:Math.max(0,Number(duration)||0),time:this.now()});this.local.calls=this.local.calls.slice(0,300);this.persistLocal();}
  handle(m) {
    // Own status acceptance/rejection only. Generic message delivery is handled by BagClient.
    if((m.type==='accepted'||m.type==='undelivered')&&String(m.kind||'').startsWith('status')){
      const req=this.pending.get(m.opId);if(req&&req.packet.type===m.kind&&req.packet.sid===m.id){clearTimeout(req.timer);this.pending.delete(m.opId);if(m.reason==='story-policy-changed'){this.policy=null;this.notify();}req.resolve({ok:m.type==='accepted',reason:m.reason||''});}return true;
    }
    if(m.type==='privacy-ok'||m.type==='story-policy'){
      const next=['public','contacts'].includes(m.storyAudience)&&Array.isArray(m.storyContacts)?{audience:m.storyAudience,contacts:ids(m.storyContacts)}:null;
      this.policy=next;
      const r=this.policyRequest;if(r&&m.storyAudienceUpdate===true&&m.storyContactsUpdate===true){clearTimeout(r.timer);this.policyRequest=null;r.resolve({ok:!!next&&next.audience===r.audience&&sameIds(next.contacts,r.contacts),reason:'policy-mismatch'});}this.notify();return true;
    }
    if(m.type==='avatar') { if(this.allowed(m.id)&&validJpeg(m.data,AVATAR_IMAGE_LIMIT,256)){this.avatars.delete(m.id);this.avatars.set(m.id,m.data);while(this.avatars.size>128){const oldest=[...this.avatars.keys()].find(id=>id!==this.client.me);if(!oldest)break;this.avatars.delete(oldest);};this.notify();}return true; }
    if(!['statuses-snapshot','status','status-del','status-comments','status-comment','status-comment-del','status-stats','status-view','status-react'].includes(m.type))return false;
    const author=m.type==='status-stats'||m.type==='status-view'||m.type==='status-react'?this.client.me:(m.author||m.from);
    if(!this.allowed(author)||!ID.test(author))return true;
    if(m.type==='statuses-snapshot'){const sids=new Set(Array.isArray(m.ids)?m.ids.filter(x=>typeof x==='string'&&SID.test(x)).slice(0,8):[]);for(const [k,s] of this.stories)if(s.author===author&&!sids.has(s.sid))this.remove(k);this.notify();return true;}
    if(typeof m.sid!=='string'||!SID.test(m.sid))return true;
    const k=storyKey(author,m.sid);
    if(m.type==='status') {
      if(!validTime(m.time,this.now()))return true;
      const img=validJpeg(m.img)?m.img:null,text=String(m.text||'').slice(0,500);
      if(!text&&!img)return true;
      this.stories.set(k,{author,sid:m.sid,text,img,color:Number(m.color)||0,time:m.time, ...(ID.test(m.rf||'')?{repostFrom:m.rf,repostTime:m.rt}:{})});
      const own=[...this.stories.entries()].filter(([,st])=>st.author===author).sort((a,b)=>b[1].time-a[1].time);for(const [id] of own.slice(8))this.remove(id);
      this.prune();this.notify();return true;
    }
    if(m.type==='status-del'){this.remove(k);this.notify();return true;}
    if(!this.stories.has(k))return true;
    if(m.type==='status-comments'||m.type==='status-comment'||m.type==='status-comment-del'){
      const current=this.comments.get(k)||{revision:-1,list:[]};const revision=Number(m.revision);if(!Number.isSafeInteger(revision)||revision<current.revision)return true;
      const parse=c=>c&&typeof c.cid==='string'&&SID.test(c.cid)&&ID.test(c.from)&&typeof c.text==='string'&&c.text.trim()&&Number.isSafeInteger(c.time)?{cid:c.cid,from:c.from,text:c.text.slice(0,300),time:c.time}:null;
      let list=current.list;if(m.type==='status-comments')list=(Array.isArray(m.list)?m.list:[]).slice(-200).map(parse).filter(Boolean);
      else if(m.type==='status-comment-del')list=list.filter(c=>c.cid!==m.cid);
      else{const c=parse(m);if(c&&!list.some(x=>x.cid===c.cid))list=[...list,c].slice(-200);}
      this.comments.set(k,{revision,list});
    }else{
      const cur=this.stats.get(k)||{views:Object.create(null),reacts:Object.create(null)};
      if(m.type==='status-stats'){cur.views=Object.fromEntries(Object.entries(m.views||{}).filter(([id,v])=>ID.test(id)&&Number.isSafeInteger(v)).slice(0,1000));cur.reacts=Object.fromEntries(Object.entries(m.reacts||{}).filter(([id,v])=>ID.test(id)&&EMOJI.includes(v)).slice(0,1000));}
      else if(ID.test(m.from||'')){if(Number.isSafeInteger(m.time)&&m.time>0)cur.views[m.from]=m.time;if(m.type==='status-react'){if(EMOJI.includes(m.emoji))cur.reacts[m.from]=m.emoji;else delete cur.reacts[m.from];}}
      cur.views=Object.fromEntries(Object.entries(cur.views).slice(-1000));cur.reacts=Object.fromEntries(Object.entries(cur.reacts).slice(-1000));
      this.stats.set(k,cur);
    }
    this.notify();return true;
  }
}

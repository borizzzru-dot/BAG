/** Offline GIF89a encoder ported from BAG Android LocalGifEncoder. */
export const GIF_SIDE=144, GIF_MAX_FRAMES=20, GIF_MAX_BYTES=512*1024;
export function encodeLocalGif(w,h,frames,delayCs=20){
  if(!Number.isInteger(w)||!Number.isInteger(h)||w<1||h<1||w>GIF_SIDE||h>GIF_SIDE||frames.length<2||frames.length>GIF_MAX_FRAMES||delayCs<8||delayCs>100||frames.some(f=>f.length!==w*h*4))throw Error('invalid-gif');
  const out=[],put=(...a)=>out.push(...a.map(v=>v&255)),short=n=>put(n,n>>8),ascii=s=>put(...Array.from(s,c=>c.charCodeAt(0)));
  ascii('GIF89a');short(w);short(h);put(0xf7,255,0);
  for(let r=0;r<6;r++)for(let g=0;g<6;g++)for(let b=0;b<6;b++)put(r*51,g*51,b*51);
  for(let i=0;i<39;i++){const v=Math.floor(i*255/38);put(v,v,v)}put(0,0,0);
  put(0x21,0xff,11);ascii('NETSCAPE2.0');put(3,1,0,0,0);
  for(const frame of frames){
    put(0x21,0xf9,4,9);short(delayCs);put(255,0);
    put(0x2c);short(0);short(0);short(w);short(h);put(0,8);
    let bits=0,count=0,codes=[];
    const code=n=>{bits|=n<<count;count+=9;while(count>=8){codes.push(bits&255);bits>>>=8;count-=8}};
    for(let i=0;i<w*h;i++){
      if(i%200===0)code(256);
      const [r,g,b,a]=frame.subarray(i*4,i*4+4);let index;
      if(a<128)index=255;
      else if(Math.max(r,g,b)-Math.min(r,g,b)<17)index=216+Math.min(38,Math.round((r+g+b)/3*38/255));
      else index=Math.round(r*5/255)*36+Math.round(g*5/255)*6+Math.round(b*5/255);
      code(index);
    }
    code(257);if(count)codes.push(bits&255);
    for(let i=0;i<codes.length;i+=255){const b=codes.slice(i,i+255);put(b.length,...b)}put(0);
  }
  put(0x3b);if(out.length>GIF_MAX_BYTES)throw Error('gif-too-large');return Uint8Array.from(out);
}
export const EMOJI_GROUPS=Object.freeze({
  Лица:'😀 😃 😄 😁 😆 😅 😂 🤣 🙂 🙃 😉 😊 🥰 😍 🤩 😘 😗 😚 😙 🥲 😋 😛 😜 🤪 😝 🤑 🤗 🤭 🤫 🤔 🫡 🤐 🤨 😐 😑 😶 😏 😒 🙄 😬 😮 😯 😲 😳 🥺 😦 😧 😨 😰 😥 😢 😭 😱 😖 😣 😞 😓 😩 😫 🥱 😤 😡 🤬 😈 💀 🤡 👻 🤖'.split(' '),
  Люди:'👋 🤚 🖐️ ✋ 🖖 👌 🤌 🤏 ✌️ 🤞 🤟 🤘 🤙 👈 👉 👆 👇 ☝️ 👍 👎 ✊ 👊 🤛 🤜 👏 🙌 🫶 👐 🤲 🤝 🙏 💪 🦾 🫂 👀'.split(' '),
  Сердца:'❤️ 🩷 🧡 💛 💚 🩵 💙 💜 🤎 🖤 🩶 🤍 💔 ❤️‍🔥 ❤️‍🩹 ❣️ 💕 💞 💓 💗 💖 💘 💝 💟'.split(' '),
  Природа:'🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🐔 🦉 🦋 🐝 🐞 🌹 🌷 🌸 🌻 🌈 ☀️ 🌙 ⭐ ⚡ 🔥 ❄️'.split(' '),
  Еда:'🍏 🍎 🍐 🍊 🍋 🍌 🍉 🍇 🍓 🍒 🍑 🥭 🍍 🥑 🍆 🌽 🥕 🍔 🍟 🍕 🌭 🥪 🍣 🍦 🍩 🍪 🎂 🍰 ☕ 🥤'.split(' '),
  События:'🎉 🎊 🎈 🎂 🎁 🎄 🎆 🎇 ✨ 🎃 🏆 🥇 ⚽ 🏀 🎮 🎵 🎶 🎬 📷 🚀 🚗 ✈️ 🏠 📚 💡 ✅ ❌ ❓ ❗ 💯'.split(' '),
});
export const ANIM_EMOJIS=new Set(['😀','😃','😄','😂','🤣','🥰','😍','😘','🤩','😭','😱','😡','❤️','💖','👍','👎','👏','🙌','🔥','✨','🎉','🎊','👋','💯','🚀']);
export const oneAnimatedEmoji=s=>ANIM_EMOJIS.has(String(s||'').trim());
/** Like Android, animate only complete Unicode emoji clusters (up to 3), not
 * ordinary mixed text. Chromium's grapheme segmentation preserves skin/ZWJ. */
export function emojiClusterCount(value){
  const text=String(value||'');if(!text||text.length>96)return 0;
  const parts=Array.from(new Intl.Segmenter(undefined,{granularity:'grapheme'}).segment(text),x=>x.segment).filter(x=>x!==' ');
  if(!parts.length||parts.length>3)return 0;
  const valid=x=>!x.includes('\uFE0E')&&(/^(?:\p{Regional_Indicator}{2}|[0-9#*]\uFE0F?\u20E3)$/u.test(x)||/\p{Extended_Pictographic}|\p{Emoji_Presentation}/u.test(x));
  return parts.every(valid)?parts.length:0;
}
const seen=new Set();let active=0;
export function animateEmojiMessage(key){
  if(seen.has(key))return false;seen.add(key);if(seen.size>256)seen.delete(seen.values().next().value);
  if(active>=3||globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches)return false;
  active++;setTimeout(()=>active=Math.max(0,active-1),1800);return true;
}

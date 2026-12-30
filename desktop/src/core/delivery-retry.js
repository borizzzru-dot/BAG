// Route-specific monotonic backoff for explicit temporary transport/storage failures.
// Weak owner identity means deleting a message/operation or changing account cannot leak
// retry state into another message; only actual intended routing keys are inserted.
export class DeliveryRetry {
  #owners=new WeakMap();
  #now;
  constructor(now=()=>performance.now()){this.#now=now;}
  allowed(owner,key){const r=this.#owners.get(owner)?.get(key);return !r||this.#now()>=r.at;}
  defer(owner,key){
    let m=this.#owners.get(owner);if(!m)this.#owners.set(owner,m=new Map());
    const now=this.#now(),old=m.get(key);
    if(old&&now<old.at)return; // repeated old responses cannot prolong the same attempt
    const delay=Math.min(300000,(old?.delay||15000)*2);
    let hash=0;for(const c of owner.id+':'+key)hash=(Math.imul(hash,31)+c.charCodeAt(0))>>>0;
    // Positive stable jitter, with maximum 300s inclusive.
    const jitter=hash%Math.max(1,Math.min(delay/8,300000-delay)+1);
    m.set(key,{delay,at:now+delay+jitter});
  }
  clear(owner,key){if(key===undefined)this.#owners.delete(owner);else this.#owners.get(owner)?.delete(key);}
}

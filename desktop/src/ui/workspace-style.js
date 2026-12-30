// The layout is separate from the palette, glass configuration and account data.
// Missing/invalid legacy values opt into the new desktop layout; explicit
// classic selection is stable across upgrades and detached chat windows.
export const LAYOUTS = Object.freeze([
  Object.freeze({ id: 'workspace', label: 'BAG Workspace', description: 'Рабочее пространство: боковая навигация, изменяемая ширина чатов и быстрые настройки связи.' }),
  Object.freeze({ id: 'classic', label: 'Классический BAG', description: 'Прежние плавающие панели, пузырьки и жидкое стекло.' })
]);
export const normalizeLayout = value => value === 'classic' ? 'classic' : 'workspace';
export function applyWorkspaceLayout(root, value) {
  const next = normalizeLayout(value);
  const changed = root.dataset.layout !== next;
  if (changed) root.dataset.layout = next;
  return changed;
}

// Stored independently from chat/history data. Viewport constraints are
// applied by CSS, so shrinking a window never overwrites the chosen width.
export const SIDEBAR_WIDTH = Object.freeze({ min: 208, max: 460, initial: 300 });
export function normalizeSidebarWidth(value) {
  return typeof value === 'number' && Number.isFinite(value)
    ? Math.max(SIDEBAR_WIDTH.min, Math.min(SIDEBAR_WIDTH.max, Math.round(value)))
    : SIDEBAR_WIDTH.initial;
}

// This is only a renderer navigation stack. It never creates/deletes chats
// or restores contacts that have disappeared; commit happens after UI accepts
// the navigation (e.g. an attachment modal may veto it).
export class ChatHistory {
  constructor(initial = null) { this.items = [initial]; this.index = 0; }
  visit(peer) {
    if (this.items[this.index] === peer) return;
    this.items.splice(this.index + 1);
    this.items.push(peer);
    if (this.items.length > 64) this.items.shift();
    this.index = this.items.length - 1;
  }
  candidate(direction, valid = () => true) {
    const step = direction < 0 ? -1 : 1;
    for (let index = this.index + step; index >= 0 && index < this.items.length; index += step)
      if (valid(this.items[index])) return { index, peer: this.items[index] };
    return null;
  }
  commit(candidate) {
    if (!candidate || candidate.index < 0 || candidate.index >= this.items.length ||
        this.items[candidate.index] !== candidate.peer) return false;
    this.index = candidate.index;
    return true;
  }
}

export const SETTINGS_GROUPS = Object.freeze([
  { label:'Учётная запись', tabs:['profile','devices','privacy'] },
  { label:'Общение', tabs:['calls','audio','video','notify'] },
  { label:'Приложение', tabs:['look','diag','about'] },
]);
export function settingsQueryMatches(query, label, keywords = '') {
  const words = String(query || '').toLowerCase().replaceAll('ё','е').trim().split(/\s+/).filter(Boolean);
  const haystack = (label+' '+keywords).toLowerCase().replaceAll('ё','е');
  return words.every(word => haystack.includes(word));
}

export function normalizeMessageSize(value) {
  return typeof value==='number'&&Number.isFinite(value)?Math.max(12,Math.min(20,Math.round(value))):14;
}
export const normalizeDensity=value=>value==='compact'?'compact':'comfortable';
export function workspaceReadingVars(prefs={}) {
  const compact=normalizeDensity(prefs.chatDensity)==='compact';
  return {'--workspace-text-size':normalizeMessageSize(prefs.messageSize)+'px','--workspace-list-height':compact?'42px':'49px','--workspace-message-gap':compact?'3px':'6px','--workspace-message-pad':compact?'6px 10px 4px':'8px 12px 6px'};
}

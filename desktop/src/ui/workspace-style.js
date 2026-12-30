// The layout is separate from the palette, glass configuration and account data.
// Missing/invalid legacy values opt into the new desktop layout; explicit
// classic selection is stable across upgrades and detached chat windows.
export const LAYOUTS = Object.freeze([
  Object.freeze({ id: 'workspace', label: 'BAG Workspace', description: 'Рабочее пространство: компактные панели и отдельная область переписки.' }),
  Object.freeze({ id: 'classic', label: 'Классический BAG', description: 'Прежние плавающие панели, пузырьки и жидкое стекло.' })
]);
export const normalizeLayout = value => value === 'classic' ? 'classic' : 'workspace';
export function applyWorkspaceLayout(root, value) {
  const next = normalizeLayout(value);
  const changed = root.dataset.layout !== next;
  if (changed) root.dataset.layout = next;
  return changed;
}

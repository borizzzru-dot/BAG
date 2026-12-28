/** Reflection is only a video element presentation preference, never a track transform. */
export function callVideoTransform({ localCamera = false, mirrorSelf = false, sharing = false, zoom = 1, x = 0, y = 0 } = {}) {
  if (sharing) return zoom === 1 && x === 0 && y === 0 ? '' : `translate(${x}px,${y}px) scale(${zoom})`;
  return localCamera && mirrorSelf ? 'scaleX(-1)' : '';
}

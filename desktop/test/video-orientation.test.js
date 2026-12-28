import { test } from 'node:test';
import assert from 'node:assert/strict';
import { callVideoTransform } from '../src/ui/video-orientation.js';

test('swapped local camera obeys mirror preference even after zoom/reset interaction', () => {
  assert.equal(callVideoTransform({ localCamera: true, mirrorSelf: false, zoom: 3, x: 120, y: -10 }), '');
  assert.equal(callVideoTransform({ localCamera: true, mirrorSelf: true }), 'scaleX(-1)');
});
test('remote camera and shared screen are never reflected by the local mirror preference', () => {
  assert.equal(callVideoTransform({ mirrorSelf: true }), '');
  assert.equal(callVideoTransform({ mirrorSelf: true, localCamera: true, sharing: true }), '');
  assert.equal(callVideoTransform({ mirrorSelf: true, sharing: true, zoom: 2, x: 8, y: -15 }), 'translate(8px,-15px) scale(2)');
});

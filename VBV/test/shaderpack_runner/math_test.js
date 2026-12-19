// Checks the per-section matrix fast path in math.js. The shader pack runtime now gives every translated
// section the inverse and normal matrix of its view instead of inverting the section matrix again; both
// must equal the generic M.invert and M.normalMatrix results for every affine view.
//   node math_test.js
'use strict';
const fs = require('fs');
const path = require('path');

const root = path.join(__dirname, '..', '..', 'patch', 'resources', 'assets', 'vbvclient', 'shaderpack');
globalThis.VbvPack = {};
(0, eval)(fs.readFileSync(path.join(root, 'math.js'), 'utf8'));
const M = globalThis.VbvPack.M;

let checks = 0, failures = 0;
function check(ok, what) {
  checks++;
  if (!ok) {
    failures++;
    console.log('FAIL: ' + what);
  }
}
function close(a, b, eps) {
  if (a.length !== b.length) return false;
  for (let i = 0; i < a.length; i++) {
    if (!(Math.abs(a[i] - b[i]) <= (eps || 1e-9))) return false;
  }
  return true;
}

const views = [
  ['camera look rotation', M.lookRotation([0.3, -0.4, -0.8], [0, 1, 0])],
  ['rotated non-uniform scale', M.mul(M.rotateX(0.7), M.mul(M.rotateY(-1.1), M.scale(1.5, 0.75, 2.0)))],
  ['identity', M.identity()],
  ['shadow-style view', M.mul(M.translate(3.25, -12.5, 0.75), M.lookRotation([-0.2, -0.9, 0.35], [0, 1, 0]))],
];
const translations = [[0, 0, 0], [12, -34, 56], [-0.5, 128, 7.25], [1e-4, -2e-3, 3e-4]];

// The runtime now writes section matrices straight into the program's float32 uniform buffers. Those
// rounded matrices must still equal the float64 results within float32 precision.
for (const [name, view] of views) {
  const invView = M.invert(view);
  for (const [x, y, z] of translations) {
    const mv64 = M.setTranslateMul(new Float64Array(16), view, x, y, z);
    const mv32 = new Float32Array(16);
    M.setTranslateMul(mv32, view, x, y, z);
    check(close(mv32, Float32Array.from(mv64), 1e-5), name + ': model view written into a Float32Array matches the float64 result');
    const inv32 = new Float32Array(16);
    M.setSectionInverse(inv32, invView, x, y, z);
    check(close(inv32, Float32Array.from(M.invert(mv64)), 1e-3), name + ': section inverse written into a Float32Array matches the float64 inverse');
  }
}
const normal32 = new Float32Array(9);
M.normalMatrixInto(views[1][1], normal32);
check(close(normal32, Float32Array.from(M.normalMatrix(views[1][1])), 1e-5), 'normal matrix written into a Float32Array matches the float64 result');

for (const [name, view] of views) {
  const invView = M.invert(view);
  const viewNormal = M.normalMatrix(view);
  for (const [x, y, z] of translations) {
    const mv = M.setTranslateMul(new Float64Array(16), view, x, y, z);
    const wantInv = M.invert(mv);
    const gotInv = M.setSectionInverse(new Float64Array(16), invView, x, y, z);
    check(close(gotInv, wantInv, 1e-9), name + ': section inverse matches the generic inverse for [' + x + ', ' + y + ', ' + z + ']');
    check(close(viewNormal, M.normalMatrix(mv), 1e-9), name + ': section normal matrix equals the view normal matrix');
    // Applying both inverses to a point must give the same camera-space position.
    const p = [x + 3.5, y - 7.25, z + 11.0, 1];
    const a = [0, 0, 0, 0], b = [0, 0, 0, 0];
    for (let r = 0; r < 4; r++) {
      for (let k = 0; k < 4; k++) {
        a[r] += wantInv[k * 4 + r] * p[k];
        b[r] += gotInv[k * 4 + r] * p[k];
      }
    }
    check(close(a, b, 1e-6), name + ': both inverses map a section point into the same view space');
  }
}

// The runtime's fast path is guarded by M.isAffine on the view and its inverse. The inverse of a float32
// rotation view can have a bottom-right entry like 0.9999999999999998, so the guard needs a tolerance and
// must accept real camera views (a strict === check silently disabled the fast path for many frames).
check(M.isAffine(M.lookRotation([1, 2, 3], [0, 1, 0])), 'a camera view is affine');
check(M.isAffine(M.mul(M.translate(1, 2, 3), M.scale(2, 2, 2))), 'a translate * scale view is affine');
const projective = M.identity();
projective[11] = -1;
check(!M.isAffine(projective), 'a projective matrix is not affine');
const sheared = M.identity();
sheared[3] = 0.25;
check(!M.isAffine(sheared), 'a sheared bottom row is not affine');

// Deterministic pseudo-random camera views stored as float32 (as the game supplies them).
let seed = 0x1234567;
function rand() {
  seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
  return seed / 4294967296;
}
let viewCount = 0, accepted = 0, fastFailures = 0;
for (let i = 0; i < 300; i++) {
  const yaw = (rand() - 0.5) * Math.PI * 2, pitch = (rand() - 0.5) * Math.PI * 0.98;
  const base = M.mul(M.rotateX(pitch), M.mul(M.rotateY(yaw), M.translate((rand() - 0.5) * 200, -40 - rand() * 60, (rand() - 0.5) * 200)));
  const view = new Float32Array(base);
  const invView = M.invert(view);
  viewCount++;
  if (M.isAffine(view) && M.isAffine(invView)) {
    accepted++;
    const x = (rand() - 0.5) * 512, y = (rand() - 0.5) * 256, z = (rand() - 0.5) * 512;
    const mv = M.setTranslateMul(new Float64Array(16), view, x, y, z);
    const wantInv = M.invert(mv);
    const gotInv = M.setSectionInverse(new Float64Array(16), invView, x, y, z);
    if (!close(gotInv, wantInv, 1e-9)) fastFailures++;
    if (!close(M.normalMatrix(view), M.normalMatrix(mv), 1e-9)) fastFailures++;
  }
}
check(viewCount === 300, '300 float32 camera views were generated');
check(accepted === viewCount, 'isAffine accepts every float32 camera view and its inverse (accepted ' + accepted + '/' + viewCount + ')');
check(fastFailures === 0, 'the fast inverse and normal matrix match the generic result for every accepted view');
check(M.isAffine(M.invert(new Float32Array(M.lookRotation([0.3, -0.4, -0.8], [0, 1, 0])))), 'isAffine accepts the inverse of a float32 look rotation');

console.log(checks + ' checks, ' + failures + ' failed');
if (failures > 0) process.exit(1);

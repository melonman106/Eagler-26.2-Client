// Reads the per-frame block that FrameBlobTests (Java) wrote with hook.js and compares: the layout (names and indexes), every
// header number, the draw table. This is what keeps the Java encoder and the page's decoder the same agreement.
//   node blob_test.js DIR   (DIR from: java FrameBlobTests --emit DIR)
'use strict';
const fs = require('fs');
const path = require('path');

const dir = process.argv[2];
if (!dir) {
  console.error('usage: node blob_test.js DIR');
  process.exit(2);
}
const root = path.join(__dirname, '..', '..', 'patch', 'resources', 'assets', 'vbvclient', 'shaderpack');
globalThis.VbvPack = {};
for (const f of ['math.js', 'expr.js', 'runtime.js', 'game.js', 'hook.js']) {
  // the files are plain scripts in strict mode: run them in this realm like the page does
  (0, eval)(fs.readFileSync(path.join(root, f), 'utf8'));
}
const hook = globalThis.VbvPack.hook;
if (!hook) throw new Error('hook.js did not add VbvPack.hook');

let checks = 0, failures = 0;
function check(ok, what) {
  checks++;
  if (!ok) {
    failures++;
    console.log('FAIL: ' + what);
  }
}

const layout = JSON.parse(fs.readFileSync(path.join(dir, 'layout.json'), 'utf8'));
const expected = JSON.parse(fs.readFileSync(path.join(dir, 'expected.json'), 'utf8'));
const blob = new Uint8Array(fs.readFileSync(path.join(dir, 'blob.bin')));

check(layout.header === hook.FRAME_HEADER, 'header size ' + layout.header + ' vs ' + hook.FRAME_HEADER);
check(layout.drawInts === hook.DRAW_INTS, 'ints per draw');
check(layout.drawFloats === hook.DRAW_FLOATS, 'floats per draw');
const javaNames = Object.keys(layout.indexes).sort();
const jsNames = Object.keys(hook.H).sort();
check(JSON.stringify(javaNames) === JSON.stringify(jsNames), 'the same names: java ' + javaNames.join(',') + ' / js ' + jsNames.join(','));
for (const n of javaNames) check(layout.indexes[n] === hook.H[n], 'index of ' + n + ': java ' + layout.indexes[n] + ' js ' + hook.H[n]);

// decode from a copy that starts at an odd offset too: the bytes the page gets need not be aligned
for (const shift of [0, 3]) {
  const holder = new Uint8Array(blob.length + shift + 5);
  holder.set(blob, shift);
  const bytes = holder.subarray(shift, shift + blob.length);
  const d = hook.decode(bytes);
  const tag = ' (offset ' + shift + ')';
  check(d.count === expected.count, 'count' + tag);
  check(d.shadowFrom === 3, 'the first draw only for shadows' + tag);
  let headerOk = true;
  for (let i = 0; i < hook.FRAME_HEADER; i++) if (!Object.is(d.h[i], expected.header[i]) && d.h[i] !== expected.header[i]) { headerOk = false; console.log('header ' + i + ': ' + d.h[i] + ' vs ' + expected.header[i]); }
  check(headerOk, 'the header' + tag);
  check(d.ints.length === expected.ints.length && d.ints.every((v, i) => v === expected.ints[i]), 'the draw ints' + tag);
  check(d.floats.length === expected.floats.length && d.floats.every((v, i) => v === Math.fround(expected.floats[i])), 'the draw floats' + tag);

  const f = hook.frameFrom(d, { atlas: 1 }, { lightmap: 1 });
  const H = hook.H;
  check(f.sky === true, 'the pack sky flag is read' + tag);
  check(f.cameraPos[0] === expected.header[H.camX] && f.cameraPos[2] === expected.header[H.camZ], 'camera position keeps double precision' + tag);
  check(f.view.length === 16 && f.view[0] === 100 && f.view[15] === 115, 'view matrix' + tag);
  check(f.gameProj.length === 16 && f.gameProj[0] === 200 && f.gameProj[15] === 207.5, 'game projection' + tag);
  check(f.width === 1920 && f.height === 1080 && f.atlasSize[0] === 1024 && f.atlasSize[1] === 512 && f.atlasMip === true, 'sizes and atlas' + tag);
  check(f.worldTime === 23999.5 && f.worldDay === 17338 && f.rain === 0.75 && f.thunder === 0.25 && f.wetness === 0.5, 'time and weather' + tag);
  check(f.inWater === 1, 'eye-in-water state' + tag);
  check(f.eyeBrightness[0] === 15 && f.eyeBrightness[1] === 240, 'eye brightness' + tag);
}

// the split is kept inside the table whatever the header says
{
  const copy = Uint8Array.from(blob);
  const h = new Float64Array(copy.buffer, 0, hook.FRAME_HEADER);
  h[hook.H.shadowFrom] = 99999;
  check(hook.decode(copy).shadowFrom === expected.count, 'a split past the end is cut to the count');
  h[hook.H.shadowFrom] = -4;
  check(hook.decode(copy).shadowFrom === 0, 'a negative split is cut to zero');
}

console.log(checks + ' checks, ' + failures + ' failed');
process.exit(failures ? 1 : 0);

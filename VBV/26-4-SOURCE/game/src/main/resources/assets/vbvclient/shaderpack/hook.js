// VBV shader pack, the page's side of the game hook: the one place the Java side talks to. The Java side keeps no WebGL objects of its own
// (it holds the handles the engine's backend gives it and passes them here), so everything it needs from the runtime goes through the
// few functions below, and the whole conversation is numbers in one block per frame.
//
//   start(gl, bundleText, options)   parse the bundle (the JSON of PackBundle.json) and decode the pack's textures. Asynchronous; no GL.
//   status()                         'idle', 'decoding', 'decoded' (call build()), 'compiling', 'ready' or 'failed'
//   build()                          make the runtime and the game from the decoded textures. Synchronous and it changes the GL
//                                    state, so the caller resets the engine's caches afterwards. Returns '' or the error.
//   beginFrame(), addVbo(h), addIbo(h)   the buffers of this frame's draw list; the draw table refers to them by index
//   run(block, atlas, lightmap, colorTex, depthTex, debug)
//                                    one frame: returns 'ok', 'skip: <why>' (the game should draw the terrain itself this frame) or
//                                    'error: <what>' (the pack is switched off for good)
//   shadowRange()                    how far the shadow maps reach in blocks (0: the pack draws no shadows; the game collects no shadow draws)
//   problems(), summary()            text for the screen
//   dispose()
//
// The block (little endian) is FRAME_HEADER numbers of 8 bytes, then the draw table: count * 8 int32, count * 4 float32 (the draws
// before shadowFrom go into the picture, the others only into the shadow maps, see game.js). The header
// holds what rt.setFrame wants, at the indexes of H below; VBV/test/shaderpack_runner/blob_test.js checks these against the Java
// encoder (shaderpack/FrameBlob.java) so that the two cannot drift apart unnoticed.
//
// Load order: math.js, expr.js, runtime.js, game.js, hook.js. Adds globalThis.VbvPack.hook.
(function () {
'use strict';
const ns = (globalThis.VbvPack = globalThis.VbvPack || {});

const FRAME_HEADER = 64;
const H = {
  camX: 0, camY: 1, camZ: 2, fov: 3, near: 4, far: 5, dayTime: 6, rain: 7, thunder: 8, wetness: 9,
  skyR: 10, skyG: 11, skyB: 12, fogR: 13, fogG: 14, fogB: 15, eyeBlock: 16, eyeSky: 17,
  width: 18, height: 19, frame: 20, dt: 21, count: 22, atlasW: 23, atlasH: 24, tile: 25, atlasMip: 26,
  shadowFrom: 27, // draws before this index are drawn into the picture; the rest are only for the shadow maps
  sky: 28, // 1: draw the pack's own sky (its sky program over a dome around the camera); 0: leave the game's sky
  worldDay: 29, // full days since the world started (the moon phase comes from it)
  inWater: 30, // 0 none, 1 water, 2 lava, 3 powder snow (the pack's isEyeInWater uniform)
  view: 32, // 16 numbers: the view matrix with the camera's bobbing in it, rotation only, column-major
  gameProj: 48, // 16 numbers: the game's own projection (depth reversed), without the bobbing
};
const DRAW_INTS = 8, DRAW_FLOATS = 4;

const S = {
  status: 'idle', message: '', gl: null, bundle: null, decoded: null, opts: {}, rt: null, game: null,
  vbos: [], ibos: [], fbo: null, fboColor: null, fboDepth: null, lastSummary: '',
};

function fail(why) {
  S.status = 'failed';
  S.message = String(why && why.message ? why.message : why);
  S.decoded = null;
}

/** A view of the Java side's bytes that can be read as numbers: copied only when it does not start on a multiple of 8. */
function alignedBuffer(bytes) {
  if (bytes.byteOffset % 8 === 0) return { buffer: bytes.buffer, offset: bytes.byteOffset };
  const copy = new Uint8Array(bytes.length);
  copy.set(bytes);
  return { buffer: copy.buffer, offset: 0 };
}

function decode(bytes) {
  const { buffer, offset } = alignedBuffer(bytes);
  const h = new Float64Array(buffer, offset, FRAME_HEADER);
  const count = h[H.count] | 0;
  const ints = new Int32Array(buffer, offset + FRAME_HEADER * 8, count * DRAW_INTS);
  const floats = new Float32Array(buffer, offset + FRAME_HEADER * 8 + count * DRAW_INTS * 4, count * DRAW_FLOATS);
  const shadowFrom = Math.max(0, Math.min(count, h[H.shadowFrom] | 0));
  return { h, count, shadowFrom, ints, floats };
}

/** What rt.setFrame and game.render take, from a decoded block. */
function frameFrom(d, atlas, lightmap) {
  const h = d.h;
  return {
    frame: h[H.frame], dt: h[H.dt],
    cameraPos: h.subarray(H.camX, H.camX + 3),
    view: h.subarray(H.view, H.view + 16),
    fov: h[H.fov], near: h[H.near], far: h[H.far],
    worldTime: h[H.dayTime], worldDay: Math.floor(h[H.worldDay]) || 0, rain: h[H.rain], thunder: h[H.thunder], wetness: h[H.wetness],
    inWater: h[H.inWater] | 0,
    skyColor: h.subarray(H.skyR, H.skyR + 3),
    fogColor: h.subarray(H.fogR, H.fogR + 3),
    eyeBrightness: h.subarray(H.eyeBlock, H.eyeBlock + 2),
    atlas, atlasSize: h.subarray(H.atlasW, H.atlasW + 2), tileSize: h[H.tile], atlasMip: h[H.atlasMip] !== 0,
    lightmap, width: h[H.width] | 0, height: h[H.height] | 0,
    gameProj: h.subarray(H.gameProj, H.gameProj + 16),
    sky: h[H.sky] !== 0,
  };
}

function start(gl, bundleText, options) {
  S.gl = gl;
  S.opts = options || {};
  S.status = 'decoding';
  S.message = '';
  try {
    S.bundle = JSON.parse(bundleText);
  } catch (e) {
    fail('the bundle is not valid JSON: ' + e);
    return;
  }
  ns.decodeTextures(S.bundle).then((d) => {
    if (S.status !== 'decoding') return;
    S.decoded = d;
    S.status = 'decoded';
  }).catch(fail);
}

function build() {
  if (S.status !== 'decoded') return 'not ready to build (' + S.status + ')';
  try {
    const o = S.opts;
    S.rt = ns.createRuntimeSync(S.gl, S.bundle, Object.assign({ width: 16, height: 16 }, o.runtime || {}), S.decoded);
    S.decoded = null;
    S.game = ns.createGame(S.rt, o.game || {});
    S.status = 'compiling';
    return '';
  } catch (e) {
    fail(e);
    return S.message;
  }
}

/** The framebuffer of the game's main target, made again when its textures change (a resized window makes new ones). */
function fboFor(color, depth) {
  const gl = S.gl;
  if (S.fbo && S.fboColor === color && S.fboDepth === depth) return S.fbo;
  if (S.fbo) gl.deleteFramebuffer(S.fbo);
  S.fbo = gl.createFramebuffer();
  gl.bindFramebuffer(gl.FRAMEBUFFER, S.fbo);
  gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, color, 0);
  gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.TEXTURE_2D, depth, 0);
  const st = gl.checkFramebufferStatus(gl.FRAMEBUFFER);
  gl.bindFramebuffer(gl.FRAMEBUFFER, null);
  S.fboColor = color;
  S.fboDepth = depth;
  if (st !== gl.FRAMEBUFFER_COMPLETE) {
    gl.deleteFramebuffer(S.fbo);
    S.fbo = null;
    throw new Error('the main render target cannot be drawn to by the pack (framebuffer status 0x' + st.toString(16) + ')');
  }
  return S.fbo;
}

function run(bytes, atlas, lightmap, color, depth, debug) {
  if (!S.game) return 'skip: not built';
  try {
    const d = decode(bytes);
    const frame = frameFrom(d, atlas, lightmap);
    frame.target = { fbo: fboFor(color, depth) };
    if (debug) frame.debug = debug;
    const table = { count: d.count, shadowFrom: d.shadowFrom, vbos: S.vbos, ibos: S.ibos, ints: d.ints, floats: d.floats };
    const r = S.game.render(frame, table);
    if (S.status === 'compiling' && S.game.status.ready) S.status = 'ready';
    if (!r.ran) {
      if (r.reason === 'compiling') return 'skip: compiling (' + r.left + ' left)';
      if (r.reason === 'no terrain') return 'skip: no terrain';
      fail(r.reason || 'the frame did not run');
      return 'error: ' + S.message;
    }
    S.lastSummary = r.draws + ' draws' + (r.shadowDraws ? ' + ' + r.shadowDraws + ' for shadows' : '') + (r.sky ? ', pack sky' : '') + (r.normals ? ', normals' : '') + ', ' + r.ms + ' ms';
    return 'ok';
  } catch (e) {
    fail(e);
    return 'error: ' + S.message;
  }
}

function problems() {
  const out = [];
  if (S.rt) for (const p of S.rt.report.problems) out.push(p);
  if (S.game) for (const p of S.game.status.problems) out.push(p);
  if (S.rt) for (const g of S.rt.report.glErrors) out.push('GL: ' + g);
  return out.join('\n');
}

function summary() {
  if (S.status === 'compiling' && S.rt) return 'compiling programs (' + S.rt.compiledCount() + ' done)';
  return S.lastSummary;
}

function dispose() {
  const gl = S.gl;
  try {
    if (gl && S.fbo) gl.deleteFramebuffer(S.fbo);
  } catch (e) { /* the context may be gone */ }
  S.fbo = S.fboColor = S.fboDepth = null;
  S.rt = S.game = S.bundle = S.decoded = null;
  S.vbos.length = 0;
  S.ibos.length = 0;
  S.status = 'idle';
  S.message = '';
  S.lastSummary = '';
}

/** What the context can render to, for the pass plan: "colorBufferFloat,colorBufferHalfFloat,maxDrawBuffers" as 1/0 and a number. */
function caps(gl) {
  return (gl.getExtension('EXT_color_buffer_float') ? 1 : 0) + ',' + (gl.getExtension('EXT_color_buffer_half_float') ? 1 : 0) + ',' + gl.getParameter(gl.MAX_DRAW_BUFFERS);
}

ns.hook = {
  FRAME_HEADER, H, DRAW_INTS, DRAW_FLOATS,
  start, build, run, problems, summary, dispose, caps, decode, frameFrom,
  status: () => S.status,
  message: () => S.message,
  /** How far (blocks) the pack's shadow maps reach, or 0 when it has no shadow program: the game then does not collect shadow draws. */
  shadowRange: () => (S.rt && S.rt.hasShadowPass() ? S.rt.shadowDistance : 0),
  beginFrame() { S.vbos.length = 0; S.ibos.length = 0; },
  addVbo(h) { S.vbos.push(h); return S.vbos.length - 1; },
  addIbo(h) { S.ibos.push(h); return S.ibos.length - 1; },
};
})();

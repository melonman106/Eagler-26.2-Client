// VBV shader pack runtime. Takes the bundle that the Java side makes from a pack's pass plan (every translated program, the
// buffers, the pack's textures) and runs it over a WebGL2 context: it makes the colour and depth buffers the plan asks for,
// compiles the programs, evaluates the pack's custom uniforms, and runs the passes in the order the plan gives.
//
// It does not know where its geometry comes from. A caller (the game's chunk renderer; the test runner's synthetic world)
// hands each geometry pass a list of "items", objects with a draw(ctx) method, and says what the camera, the time and the
// weather are with setFrame(). The same file is loaded by the test runner in headless Chromium and by the game, so what the
// tests ran is what the game runs; only the items and the state differ.
//
// It owns the GL state it changes (framebuffer, program, viewport, blend, depth, culling, texture units, vertex array). A
// caller that shares the context with other GL code has to forget what it believed about that state after calling in here.
//
// Load order: math.js, expr.js, runtime.js (then game.js, hook.js). Exports to globalThis.VbvPack: createRuntime(gl, bundle, options)
// (async, for the test runner), and its two halves, which the game uses so that no GL happens between frames: the async
// decodeTextures(bundle) (no GL at all) and the synchronous createRuntimeSync(gl, bundle, options, decoded) (all the GL).
(function () {
'use strict';
const { M, V, ExprLang } = globalThis.VbvPack;

const ATTRIBS = ['vbv_Vertex', 'vbv_Color', 'vbv_Normal', 'vbv_MultiTexCoord0', 'vbv_MultiTexCoord1', 'mc_Entity', 'mc_midTexCoord', 'at_tangent', 'at_midBlock'];

function formatInfo(gl, name) {
  const t = {
    R8: [gl.R8, gl.RED, gl.UNSIGNED_BYTE, false], RG8: [gl.RG8, gl.RG, gl.UNSIGNED_BYTE, false],
    RGB8: [gl.RGB8, gl.RGB, gl.UNSIGNED_BYTE, false], RGBA8: [gl.RGBA8, gl.RGBA, gl.UNSIGNED_BYTE, false],
    R16F: [gl.R16F, gl.RED, gl.HALF_FLOAT, true], RG16F: [gl.RG16F, gl.RG, gl.HALF_FLOAT, true],
    RGB16F: [gl.RGB16F, gl.RGB, gl.HALF_FLOAT, true], RGBA16F: [gl.RGBA16F, gl.RGBA, gl.HALF_FLOAT, true],
    R32F: [gl.R32F, gl.RED, gl.FLOAT, true], RG32F: [gl.RG32F, gl.RG, gl.FLOAT, true], RGBA32F: [gl.RGBA32F, gl.RGBA, gl.FLOAT, true],
    R11F_G11F_B10F: [gl.R11F_G11F_B10F, gl.RGB, gl.UNSIGNED_INT_10F_11F_11F_REV, true],
    RGB10_A2: [gl.RGB10_A2, gl.RGBA, gl.UNSIGNED_INT_2_10_10_10_REV, false],
  }[name];
  return t ? { name, internal: t[0], format: t[1], type: t[2], float: t[3] } : null;
}

const BLEND_FACTORS = ['ZERO', 'ONE', 'SRC_COLOR', 'ONE_MINUS_SRC_COLOR', 'DST_COLOR', 'ONE_MINUS_DST_COLOR', 'SRC_ALPHA', 'ONE_MINUS_SRC_ALPHA',
  'DST_ALPHA', 'ONE_MINUS_DST_ALPHA', 'SRC_ALPHA_SATURATE'];

/** The meaning of a sampler name: {kind: 'color'|'depth'|'shadowDepth'|'shadowColor'|'noise'|'atlas'|'lightmap'|'normals'|'specular', index}. */
function samplerMeaning(name) {
  name = name.replace(/^vbv_v_/, ''); // the translator renames variables that have the name of a function ES 3.00 has (a sampler called texture)
  let m = /^colortex(\d{1,2})$/.exec(name);
  if (m) return { kind: 'color', index: +m[1] };
  const fixed = { gcolor: 0, gdepth: 1, gnormal: 2, composite: 3, gaux1: 4, gaux2: 5, gaux3: 6, gaux4: 7 };
  if (name in fixed) return { kind: 'color', index: fixed[name] };
  m = /^depthtex([0-2])$/.exec(name);
  if (m) return { kind: 'depth', index: +m[1] };
  if (name === 'gdepthtex') return { kind: 'depth', index: 0 };
  m = /^shadowtex([01])$/.exec(name);
  if (m) return { kind: 'shadowDepth', index: +m[1] };
  if (name === 'shadow') return { kind: 'shadowDepth', index: 0 };
  if (name === 'watershadow') return { kind: 'shadowDepth', index: 1 };
  m = /^shadowcolor([01])?$/.exec(name);
  if (m) return { kind: 'shadowColor', index: m[1] ? +m[1] : 0 };
  if (name === 'noisetex') return { kind: 'noise', index: 0 };
  if (name === 'tex' || name === 'texture' || name === 'gtexture') return { kind: 'atlas', index: 0 };
  if (name === 'lightmap') return { kind: 'lightmap', index: 0 };
  if (name === 'normals') return { kind: 'normals', index: 0 };
  if (name === 'specular') return { kind: 'specular', index: 0 };
  return null;
}

function b64ToBytes(b64) {
  const s = atob(b64);
  const out = new Uint8Array(s.length);
  for (let i = 0; i < s.length; i++) out[i] = s.charCodeAt(i);
  return out;
}

function parseNumber(s) {
  const n = Number(String(s).trim().replace(/[fF]$/, ''));
  return Number.isFinite(n) ? n : undefined;
}

function mulberry32(seed) {
  let a = seed >>> 0;
  return function () {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/**
 * options: width, height (the size of the picture), noFloat (do not ask for the float colour buffer extensions: tests the
 * fallbacks), only (list of pass id fragments: the others are never compiled or run), shadowRes (upper limit for the shadow map; the
 * packs' shadowMapResolution shader constant is changed to the map actually made),
 * strips (draw full-screen passes in this many scissored strips; for slow software GL), onPass(pass, rec) (called after a pass),
 * checkErrors (call gl.getError after every pass and copy; the game turns this off and drains once per frame instead).
 */
function createRuntimeSync(gl, bundle, optsIn, decoded) {
  const opts = Object.assign({ width: 480, height: 270, noFloat: false, only: null, shadowRes: 2048, strips: 1, onPass: null, checkErrors: true }, optsIn || {});
  let W = opts.width, H = opts.height;
  const IDENTITY_MAT4 = M.identity();
  const QUAD_PROJ = M.ortho(0, 1, 0, 1, -1, 1);
  const INV_MV = new Float64Array(16);
  const INV_PROJ = new Float64Array(16);
  const NORMAL_MAT = new Float64Array(9);
  const MV_TMP = new Float64Array(16);
  // bumped for every frame's view: lets a draw context know when its uploaded normal matrix is stale
  let viewEpoch = 0;
  const report = { problems: [], notes: [], buffers: [], passes: [], glErrors: [], time: {} };
  const t0 = performance.now();
  const note = (s) => { if (!report.notes.includes(s)) report.notes.push(s); };
  const problem = (s) => { if (!report.problems.includes(s)) report.problems.push(s); };

  const extFloat = opts.noFloat ? null : gl.getExtension('EXT_color_buffer_float');
  const extHalf = opts.noFloat ? null : gl.getExtension('EXT_color_buffer_half_float');
  gl.getExtension('OES_texture_float_linear');
  const extIdx = gl.getExtension('OES_draw_buffers_indexed');
  report.caps = {
    renderer: gl.getParameter(gl.RENDERER), maxDrawBuffers: gl.getParameter(gl.MAX_DRAW_BUFFERS), maxTextureUnits: gl.getParameter(gl.MAX_TEXTURE_IMAGE_UNITS),
    colorBufferFloat: !!extFloat, colorBufferHalfFloat: !!extHalf, indexedBlend: !!extIdx,
  };

  const seenErrors = new Set();
  const errName = (e) => ({ [gl.INVALID_ENUM]: 'INVALID_ENUM', [gl.INVALID_VALUE]: 'INVALID_VALUE', [gl.INVALID_OPERATION]: 'INVALID_OPERATION',
    [gl.INVALID_FRAMEBUFFER_OPERATION]: 'INVALID_FRAMEBUFFER_OPERATION', [gl.OUT_OF_MEMORY]: 'OUT_OF_MEMORY', [gl.CONTEXT_LOST_WEBGL]: 'CONTEXT_LOST' }[e] || ('0x' + e.toString(16)));
  function drain(label) {
    if (!opts.checkErrors && label !== 'frame') return [];
    const out = [];
    for (let k = 0; k < 20; k++) {
      const e = gl.getError();
      if (e === gl.NO_ERROR) break;
      const s = errName(e);
      out.push(s);
      const key = label + ': ' + s;
      if (!seenErrors.has(key)) { seenErrors.add(key); report.glErrors.push(key); }
    }
    return out;
  }
  drain('start');

  // ---------------------------------------------------------------- textures
  function setParams(target, min, mag, wrap) {
    gl.texParameteri(target, gl.TEXTURE_MIN_FILTER, min);
    gl.texParameteri(target, gl.TEXTURE_MAG_FILTER, mag);
    gl.texParameteri(target, gl.TEXTURE_WRAP_S, wrap);
    gl.texParameteri(target, gl.TEXTURE_WRAP_T, wrap);
  }
  function rgbaTexture(w, h, pixels, o) {
    o = o || {};
    const t = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, t);
    gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, false);
    gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, false);
    const levels = o.mip ? Math.floor(Math.log2(Math.max(w, h))) + 1 : 1;
    gl.texStorage2D(gl.TEXTURE_2D, levels, gl.RGBA8, w, h);
    gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, w, h, gl.RGBA, gl.UNSIGNED_BYTE, pixels);
    if (o.mip) gl.generateMipmap(gl.TEXTURE_2D);
    setParams(gl.TEXTURE_2D, o.mip ? gl.LINEAR_MIPMAP_LINEAR : (o.nearest ? gl.NEAREST : gl.LINEAR), o.nearest ? gl.NEAREST : gl.LINEAR, o.repeat ? gl.REPEAT : gl.CLAMP_TO_EDGE);
    return { tex: t, w, h };
  }
  function solidTexture(r, g, b, a) {
    return rgbaTexture(1, 1, new Uint8Array([r, g, b, a]), { nearest: true, repeat: true });
  }
  const blank = solidTexture(0, 0, 0, 255);
  const flatNormals = solidTexture(128, 128, 255, 255);
  const zeroSpecular = solidTexture(0, 0, 0, 0);
  const noiseRng = mulberry32(4242);
  const noisePx = new Uint8Array(128 * 128 * 4);
  for (let i = 0; i < noisePx.length; i++) noisePx[i] = Math.floor(noiseRng() * 256);
  const fallbackNoise = rgbaTexture(128, 128, noisePx, { repeat: true });

  // the game's own sampler state is not ours to rely on: the atlas and the light map are read through sampler objects of this runtime
  const atlasSampler = gl.createSampler();
  gl.samplerParameteri(atlasSampler, gl.TEXTURE_MAG_FILTER, gl.NEAREST);
  gl.samplerParameteri(atlasSampler, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
  gl.samplerParameteri(atlasSampler, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
  const lightmapSampler = gl.createSampler();
  for (const [k, v] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.samplerParameteri(lightmapSampler, k, v);
  let atlasMipSet = null;

  const packTextures = {};
  for (const path of Object.keys(bundle.textures || {})) {
    try {
      const bmp = decoded && decoded[path];
      if (!bmp) throw new Error('not decoded');
      const t = gl.createTexture();
      gl.bindTexture(gl.TEXTURE_2D, t);
      gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, false);
      gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, false);
      gl.pixelStorei(gl.UNPACK_COLORSPACE_CONVERSION_WEBGL, gl.NONE);
      gl.texStorage2D(gl.TEXTURE_2D, 1, gl.RGBA8, bmp.width, bmp.height);
      gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, gl.RGBA, gl.UNSIGNED_BYTE, bmp);
      setParams(gl.TEXTURE_2D, gl.LINEAR, gl.LINEAR, gl.REPEAT);
      packTextures[path] = { tex: t, w: bmp.width, h: bmp.height };
    } catch (e) {
      problem('cannot decode pack texture ' + path + ': ' + e);
    }
  }
  // the context is shared with the game: put the upload settings back to what a context starts with
  gl.pixelStorei(gl.UNPACK_COLORSPACE_CONVERSION_WEBGL, gl.BROWSER_DEFAULT_WEBGL);
  gl.bindTexture(gl.TEXTURE_2D, null);

  // ---------------------------------------------------------------- constants of the pack, and the state of the frame
  const consts = Object.assign({}, bundle.constants || {});
  const numConst = (name, dflt) => {
    const v = parseNumber(consts[name]);
    return v === undefined ? dflt : v;
  };
  const sunPathRotation = numConst('sunPathRotation', 0);
  const shadowDistance = numConst('shadowDistance', 160);
  // OptiFine's shadowIntervalSize: the shadow camera moves in steps, so that the shadow map does not shimmer while the player walks. 0 turns it off.
  const shadowInterval = numConst('shadowIntervalSize', 2);
  const shadowRes = Math.min(numConst('shadowMapResolution', 1024), opts.shadowRes || 2048, gl.getParameter(gl.MAX_TEXTURE_SIZE));
  // Every constant expression and shader must use the map size that is really allocated, not the bigger one the pack asked for.
  consts.shadowMapResolution = String(shadowRes);

  /** What the frame looks like; filled by setFrame(). The game textures are the block atlas and the light map the geometry uses. */
  const S = {
    frame: 0, dt: 1 / 60, time: 0, cam: [0, 64, 0], fwd: [0, 0, -1], near: 0.05, far: 256, fov: 70,
    view: M.identity(), proj: M.identity(), worldTime: 6000, worldDay: 0, rain: 0, thunder: 0, wetness: 0,
    velocity: [0, 0, 0], centerDepthSmooth: null,
    // the pose (view, projection, camera) the last drawn frame had: what the pack's gbufferPrevious* and previousCameraPosition are. null
    // until a frame has been drawn, and again after the picture changes size (the history buffers are new then); the current pose stands in.
    prev: null, begun: false, dropPrev: false, timePending: false,
    atlasSize: [16, 16], tileSize: 16, atlas: null, lightmap: null, atlasMip: true, overrides: {},
  };

  /**
   * state: {frame, dt, cameraPos [x,y,z], view (a rotation-only view matrix, 16 numbers), fov (degrees) or proj (16 numbers), near, far,
   * worldTime (ticks), rain, thunder, wetness, skyColor, fogColor, eyeBrightness [block, sky], atlasSize [w,h], tileSize,
   * atlas (WebGLTexture), atlasMip (true when the atlas has mipmap levels), lightmap (WebGLTexture), uniforms {name: value} that replace the computed ones}.
   * Only what is given changes; the rest keeps its last value.
   */
  function setFrame(st) {
    if (S.begun) {
      // The first setFrame after a frame was drawn starts the next one: the pose the drawn frame had (all of it is still in S, nothing
      // has been overwritten yet) becomes "the previous frame". A pack that blends the last picture into this one (temporal
      // anti-aliasing) moves it by the difference between the two poses; with the same pose on both sides the old picture stays where it
      // was on the screen and smears over the new one as soon as the camera moves or turns. Calling setFrame again before the next
      // frame is drawn does not move the previous pose, and neither does a frame number that stays the same.
      S.prev = S.dropPrev ? null : { view: S.view, proj: S.proj, invView: S.invView, invProj: S.invProj, cam: S.cam };
      S.dropPrev = false;
      S.begun = false;
      S.timePending = true;
    }
    if (st.frame !== undefined) S.frame = st.frame;
    if (st.dt !== undefined) S.dt = st.dt;
    // frameTimeCounter is the seconds the pack has been running (OptiFine wraps it at an hour): the lengths of the frames added up, not the
    // frame number times the last frame's length (that jumps by seconds whenever the frame length changes, and every wave and cloud with it)
    if (S.timePending) { S.time = (S.time + S.dt) % 3600; S.timePending = false; }
    if (st.cameraPos) S.cam = Array.from(st.cameraPos);
    if (st.view) S.view = Float64Array.from(st.view);
    if (st.near !== undefined) S.near = st.near;
    if (st.far !== undefined) S.far = st.far;
    if (st.fov !== undefined) S.fov = st.fov;
    if (st.proj) S.proj = Float64Array.from(st.proj);
    else if (st.fov !== undefined || st.near !== undefined || st.far !== undefined) S.proj = M.perspective((S.fov * Math.PI) / 180, W / H, S.near, S.far);
    if (st.worldTime !== undefined) S.worldTime = st.worldTime;
    if (st.worldDay !== undefined) S.worldDay = Math.trunc(Number(st.worldDay)) || 0;
    if (st.inWater !== undefined) S.inWater = st.inWater | 0;
    if (st.rain !== undefined) S.rain = st.rain;
    if (st.thunder !== undefined) S.thunder = st.thunder;
    if (st.wetness !== undefined) S.wetness = st.wetness;
    if (st.atlasSize) S.atlasSize = Array.from(st.atlasSize);
    if (st.tileSize !== undefined) S.tileSize = st.tileSize;
    if (st.atlas !== undefined) S.atlas = st.atlas ? { tex: st.atlas } : null;
    if (st.lightmap !== undefined) S.lightmap = st.lightmap ? { tex: st.lightmap } : null;
    if (st.atlasMip !== undefined) S.atlasMip = !!st.atlasMip;
    if (atlasMipSet !== S.atlasMip) {
      atlasMipSet = S.atlasMip;
      gl.samplerParameteri(atlasSampler, gl.TEXTURE_MIN_FILTER, S.atlasMip ? gl.LINEAR_MIPMAP_LINEAR : gl.NEAREST);
    }
    if (st.uniforms) S.overrides = st.uniforms;
    S.eyeBrightness = st.eyeBrightness ? Array.from(st.eyeBrightness) : (S.eyeBrightness || [0, 240]);
    S.fwd = V.normalize([-S.view[2], -S.view[6], -S.view[10]]);
    {
      const t = ((S.worldTime % 24000) + 24000) % 24000;
      let d = t / 24000 - 0.25;
      d -= Math.floor(d);
      const e = 0.5 - Math.cos(d * Math.PI) / 2;
      const celestial = d + (e - d) / 3;
      const a = celestial * Math.PI * 2;
      const th = (sunPathRotation * Math.PI) / 180;
      const dx = -Math.sin(a), dy = Math.cos(a);
      S.sunDir = V.normalize([dx, dy * Math.cos(th), dy * Math.sin(th)]);
      S.celestial = celestial;
      S.sunAngle = celestial < 0.75 ? celestial + 0.25 : celestial - 0.75;
      S.shadowAngle = S.sunAngle <= 0.5 ? S.sunAngle : S.sunAngle - 0.5;
      const dayF = Math.min(1, Math.max(0, S.sunDir[1] * 3)) * 0.5 + 0.5 * Math.min(1, Math.max(0, S.sunDir[1] * 3 + 0.3));
      S.dayF = Math.min(1, Math.max(0, dayF));
      S.skyColor = st.skyColor ? Array.from(st.skyColor) : V.lerp([0.01, 0.01, 0.03], [0.47, 0.65, 1.0], S.dayF);
      S.fogColor = st.fogColor ? Array.from(st.fogColor) : V.lerp([0.01, 0.01, 0.02], [0.75, 0.85, 1.0], S.dayF);
    }
    S.invView = M.invert(S.view);
    S.invProj = M.invert(S.proj);
    {
      const L = S.sunDir[1] > -0.05 ? S.sunDir : V.mul(S.sunDir, -1);
      const f = V.mul(L, -1);
      const up = Math.abs(f[1]) > 0.98 ? [0, 0, -1] : [0, 1, 0];
      S.lightDir = L;
      let sv = M.lookRotation(f, up);
      if (shadowInterval > 0) {
        // The pack turns a position relative to the camera (feet player space) into shadow space with this matrix. Moving the map's
        // centre in whole texels keeps every world point on the same texel while the camera walks: the camera's own position in
        // shadow space, L, is split into a multiple of a texel and a remainder, and only the remainder is added here.
        const texel = (2 * shadowDistance) / shadowRes;
        const L = M.apply(sv, [S.cam[0], S.cam[1], S.cam[2], 1]);
        sv = M.mul(M.translate(L[0] - Math.floor(L[0] / texel) * texel, L[1] - Math.floor(L[1] / texel) * texel, 0), sv);
      }
      S.shadowView = sv;
      S.shadowProj = M.ortho(-shadowDistance, shadowDistance, -shadowDistance, shadowDistance, -512, 512);
      S.invShadowView = M.invert(S.shadowView);
      S.invShadowProj = M.invert(S.shadowProj);
    }
    const mat3v = (v) => M.apply(S.view, [v[0], v[1], v[2], 0]).slice(0, 3);
    S.sunPosView = V.mul(mat3v(S.sunDir), 100);
    S.moonPosView = V.mul(S.sunPosView, -1);
    S.shadowLightPosView = V.mul(mat3v(S.lightDir), 100);
    S.upPosView = V.mul(mat3v([0, 1, 0]), 100);
    {
      const p = M.apply(S.proj, [0, 0, -8, 1]);
      S.centerDepth = (p[2] / p[3]) * 0.5 + 0.5;
    }
    // OptiFine moves centerDepthSmooth towards centerDepth over a short time instead of jumping every frame.
    if (S.centerDepthSmooth === null) S.centerDepthSmooth = S.centerDepth;
    else {
      const k = S.dt > 0 ? 1 - Math.exp(-S.dt / 0.1) : 1;
      S.centerDepthSmooth += (S.centerDepth - S.centerDepthSmooth) * k;
    }
    FU = frameUniforms();
    frameCache.clear();
    viewEpoch++;
  }

  // the composite quad: [0,1] square, the same numbers used as texture coordinates
  const quadVao = (() => {
    const verts = [[0, 0], [1, 0], [1, 1], [0, 0], [1, 1], [0, 1]];
    const data = new Float32Array(verts.flatMap(([x, y]) => [x, y, 0, x, y]));
    const vao = gl.createVertexArray();
    gl.bindVertexArray(vao);
    const buf = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, buf);
    gl.bufferData(gl.ARRAY_BUFFER, data, gl.STATIC_DRAW);
    gl.enableVertexAttribArray(0);
    gl.vertexAttribPointer(0, 3, gl.FLOAT, false, 20, 0);
    gl.enableVertexAttribArray(3);
    gl.vertexAttribPointer(3, 2, gl.FLOAT, false, 20, 12);
    gl.bindVertexArray(null);
    return vao;
  })();

  // ---------------------------------------------------------------- colour and depth buffers
  const planBuffers = bundle.buffers || [];
  const byIndex = {};
  const probeFbo = gl.createFramebuffer();
  function renderable(info, probeSize) {
    const t = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, t);
    gl.texStorage2D(gl.TEXTURE_2D, 1, info.internal, probeSize, probeSize);
    gl.bindFramebuffer(gl.FRAMEBUFFER, probeFbo);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, t, 0);
    const ok = gl.checkFramebufferStatus(gl.FRAMEBUFFER) === gl.FRAMEBUFFER_COMPLETE;
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, null, 0);
    gl.bindFramebuffer(gl.FRAMEBUFFER, null);
    gl.deleteTexture(t);
    drain('probe ' + info.name);
    return ok;
  }
  function makeBufferTexture(info, w, h, mip) {
    const t = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, t);
    const levels = mip ? Math.floor(Math.log2(Math.max(w, h))) + 1 : 1;
    gl.texStorage2D(gl.TEXTURE_2D, levels, info.internal, w, h);
    setParams(gl.TEXTURE_2D, mip ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR, gl.LINEAR, gl.CLAMP_TO_EDGE);
    return t;
  }
  function makeDepth(w, h) {
    const t = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, t);
    gl.texStorage2D(gl.TEXTURE_2D, 1, gl.DEPTH_COMPONENT24, w, h);
    setParams(gl.TEXTURE_2D, gl.NEAREST, gl.NEAREST, gl.CLAMP_TO_EDGE);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_COMPARE_MODE, gl.NONE);
    return { tex: t, w, h, mode: 'none' };
  }
  // the format of each buffer is chosen once (what the context can render to); the sizes follow the picture
  const chosenFormat = {};
  for (const pb of planBuffers) {
    let info = null;
    const tried = [];
    for (const name of pb.chain && pb.chain.length ? pb.chain : [pb.format]) {
      const fi = formatInfo(gl, name);
      if (fi && renderable(fi, 4)) { info = fi; break; }
      tried.push(name);
    }
    if (!info) { info = formatInfo(gl, 'RGBA8'); tried.push('(fell back to RGBA8)'); }
    chosenFormat[pb.index] = { info, tried };
    if (info.name !== pb.requested) note('colortex' + pb.index + ': asked for ' + pb.requested + ', got ' + info.name + (pb.lossy ? ' (' + pb.lossy + ')' : ''));
  }
  let depth = null;
  let screen = null;
  const fboCache = new Map();
  const texIds = new Map();
  let nextTexId = 1;
  const bufferList = [];
  const shadow = {
    depth0: makeDepth(shadowRes, shadowRes), depth1: makeDepth(shadowRes, shadowRes),
    color: [0, 1].map(() => { const t = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, t); gl.texStorage2D(gl.TEXTURE_2D, 1, gl.RGBA8, shadowRes, shadowRes); setParams(gl.TEXTURE_2D, gl.LINEAR, gl.LINEAR, gl.CLAMP_TO_EDGE); return { tex: t, w: shadowRes, h: shadowRes }; }),
  };
  function freeTargets() {
    for (const rec of fboCache.values()) gl.deleteFramebuffer(rec.fb);
    fboCache.clear();
    texIds.clear();
    nextTexId = 1;
    for (const b of bufferList) {
      gl.deleteTexture(b.main);
      gl.deleteTexture(b.alt);
    }
    bufferList.length = 0;
    for (const k of Object.keys(byIndex)) delete byIndex[k];
    for (const p of bundle.passes) p._targets = null;
    if (depth) for (const d of depth) gl.deleteTexture(d.tex);
    if (screen) gl.deleteTexture(screen.tex);
    report.buffers.length = 0;
  }
  function allocateTargets() {
    for (const pb of planBuffers) {
      const { info, tried } = chosenFormat[pb.index];
      const w = pb.fixedW > 0 ? pb.fixedW : Math.max(1, Math.round(W * pb.relW));
      const h = pb.fixedH > 0 ? pb.fixedH : Math.max(1, Math.round(H * pb.relH));
      const b = byIndex[pb.index] = { index: pb.index, plan: pb, info, w, h, mip: !!pb.mipmap, main: makeBufferTexture(info, w, h, pb.mipmap), alt: makeBufferTexture(info, w, h, pb.mipmap) };
      bufferList.push(b);
      report.buffers.push({ index: pb.index, requested: pb.requested, planned: pb.format, used: info.name, width: w, height: h, skipped: tried });
    }
    depth = [makeDepth(W, H), makeDepth(W, H), makeDepth(W, H)];
    screen = { tex: makeBufferTexture(formatInfo(gl, 'RGBA8'), W, H, false), w: W, h: H };
    drain('targets');
  }
  // buffers the programs read but the plan does not know (a sampler of a buffer nothing writes): a plain RGBA8 one, black
  function getBuffer(i) {
    if (!byIndex[i]) {
      const info = formatInfo(gl, 'RGBA8');
      byIndex[i] = { index: i, plan: { index: i, clear: true, clearColor: null, mipmap: false }, info, w: W, h: H, mip: false, main: makeBufferTexture(info, W, H, false), alt: makeBufferTexture(info, W, H, false), implicit: true };
      bufferList.push(byIndex[i]);
      note('colortex' + i + ' is read but not in the plan: created as RGBA8');
    }
    return byIndex[i];
  }
  allocateTargets();

  const readFbo = gl.createFramebuffer();
  const copyFbo = gl.createFramebuffer();
  const MAXDB = report.caps.maxDrawBuffers;
  function textureId(tex) {
    if (!tex) return 0;
    let id = texIds.get(tex);
    if (id === undefined) { id = nextTexId++; texIds.set(tex, id); }
    return id;
  }
  /** One framebuffer per colour+depth texture set, attached once and reused every frame. */
  function bindTargetFbo(colors, depthTex) {
    let key = depthTex ? textureId(depthTex) : 0;
    for (let i = 0; i < colors.length; i++) key += ',' + textureId(colors[i]);
    let rec = fboCache.get(key);
    if (rec) {
      gl.bindFramebuffer(gl.FRAMEBUFFER, rec.fb);
      return rec;
    }
    const fb = gl.createFramebuffer();
    gl.bindFramebuffer(gl.FRAMEBUFFER, fb);
    for (let i = 0; i < MAXDB; i++) gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0 + i, gl.TEXTURE_2D, i < colors.length ? colors[i] : null, 0);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.TEXTURE_2D, depthTex || null, 0);
    rec = { fb, status: gl.checkFramebufferStatus(gl.FRAMEBUFFER), dbKey: '' };
    fboCache.set(key, rec);
    return rec;
  }
  function setFboDrawBuffers(rec, dbl) {
    const key = dbl.join(',');
    if (rec.dbKey !== key) {
      rec.dbKey = key;
      gl.drawBuffers(dbl);
    }
  }
  function copyDepth(i, j) {
    const src = depth[i], dst = depth[j];
    gl.bindFramebuffer(gl.READ_FRAMEBUFFER, readFbo);
    gl.framebufferTexture2D(gl.READ_FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.TEXTURE_2D, src.tex, 0);
    gl.bindFramebuffer(gl.DRAW_FRAMEBUFFER, copyFbo);
    gl.framebufferTexture2D(gl.DRAW_FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.TEXTURE_2D, dst.tex, 0);
    gl.blitFramebuffer(0, 0, src.w, src.h, 0, 0, dst.w, dst.h, gl.DEPTH_BUFFER_BIT, gl.NEAREST);
    gl.bindFramebuffer(gl.READ_FRAMEBUFFER, null);
    gl.bindFramebuffer(gl.DRAW_FRAMEBUFFER, null);
    drain('copy depth');
  }
  function clearColor(tex, rgba) {
    const rec = bindTargetFbo([tex], null);
    setFboDrawBuffers(rec, [gl.COLOR_ATTACHMENT0]);
    gl.colorMask(true, true, true, true);
    gl.clearBufferfv(gl.COLOR, 0, rgba);
  }
  function clearDepthTexture(d, value) {
    const rec = bindTargetFbo([], d.tex);
    setFboDrawBuffers(rec, [gl.NONE]);
    gl.depthMask(true);
    gl.clearBufferfv(gl.DEPTH, 0, [value]);
  }

  // ---------------------------------------------------------------- programs
  const programs = {};
  function compileStage(type, text) {
    const sh = gl.createShader(type);
    gl.shaderSource(sh, text);
    gl.compileShader(sh);
    const ok = gl.getShaderParameter(sh, gl.COMPILE_STATUS);
    return { sh, ok, log: ok ? '' : gl.getShaderInfoLog(sh) || '' };
  }
  const SAMPLER_TYPES = new Set([gl.SAMPLER_2D, gl.SAMPLER_2D_SHADOW, gl.SAMPLER_3D, gl.SAMPLER_CUBE, gl.SAMPLER_2D_ARRAY, gl.INT_SAMPLER_2D, gl.UNSIGNED_INT_SAMPLER_2D]);
  /** One reusable typed array per active uniform, so a frame does not make new arrays for every value it sets. */
  function uniformBuffer(type, size) {
    const n = Math.max(1, size | 0);
    switch (type) {
      case gl.FLOAT: return n > 1 ? new Float32Array(n) : null;
      case gl.FLOAT_VEC2: return new Float32Array(2 * n);
      case gl.FLOAT_VEC3: return new Float32Array(3 * n);
      case gl.FLOAT_VEC4: return new Float32Array(4 * n);
      case gl.INT: case gl.BOOL: return n > 1 ? new Int32Array(n) : null;
      case gl.INT_VEC2: case gl.BOOL_VEC2: return new Int32Array(2 * n);
      case gl.INT_VEC3: case gl.BOOL_VEC3: return new Int32Array(3 * n);
      case gl.INT_VEC4: case gl.BOOL_VEC4: return new Int32Array(4 * n);
      case gl.FLOAT_MAT3: return new Float32Array(9 * n);
      case gl.FLOAT_MAT4: return new Float32Array(16 * n);
      default: return null;
    }
  }
  const selected = (p) => !opts.only || opts.only.some((o) => p.id.includes(o));
  const usedAttribs = new Set();
  for (const p of bundle.passes) {
    programs[p.id] = { pass: p, ok: false, log: '', compiled: false, skipped: !selected(p) };
  }
  const extParallel = gl.getExtension('KHR_parallel_shader_compile');
  report.caps.parallelCompile = !!extParallel;
  /** Puts the real shadow-map size into the pack's const so its bias, blur and sampling math agree with the map. */
  function packShaderSource(text) {
    if (text.indexOf('shadowMapResolution') < 0) return text;
    return text.replace(/(const\s+int\s+shadowMapResolution\s*=\s*)\d+(\s*;)/g, '$1' + shadowRes + '$2');
  }
  /** Starts the compile and link of one program. With KHR_parallel_shader_compile this does not wait for the driver. */
  function startProgram(entry) {
    if (entry.started) return;
    entry.started = true;
    const p = entry.pass;
    if (entry.skipped) { entry.compiled = true; return; }
    const vs = gl.createShader(gl.VERTEX_SHADER);
    gl.shaderSource(vs, packShaderSource(p.vertex.text));
    gl.compileShader(vs);
    const fs = gl.createShader(gl.FRAGMENT_SHADER);
    gl.shaderSource(fs, packShaderSource(p.fragment.text));
    gl.compileShader(fs);
    const prog = gl.createProgram();
    gl.attachShader(prog, vs);
    gl.attachShader(prog, fs);
    ATTRIBS.forEach((a, i) => gl.bindAttribLocation(prog, i, a));
    gl.linkProgram(prog);
    entry.vs = vs; entry.fs = fs; entry.prog = prog;
  }
  const programDone = (entry) => !extParallel || gl.getProgramParameter(entry.prog, extParallel.COMPLETION_STATUS_KHR);
  /** Reads the result of a started program (waits for it when it is not done), and looks up what it uses. */
  function finishProgram(entry) {
    if (entry.compiled) return;
    entry.compiled = true;
    const p = entry.pass;
    const vsOk = gl.getShaderParameter(entry.vs, gl.COMPILE_STATUS), fsOk = gl.getShaderParameter(entry.fs, gl.COMPILE_STATUS);
    const prog = entry.prog;
    if (!vsOk || !fsOk) {
      entry.log = (vsOk ? '' : 'vertex: ' + (gl.getShaderInfoLog(entry.vs) || '')) + (fsOk ? '' : 'fragment: ' + (gl.getShaderInfoLog(entry.fs) || ''));
      problem(p.id + ' does not compile: ' + entry.log.split('\n').slice(0, 3).join(' | '));
      return;
    }
    if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) {
      entry.log = gl.getProgramInfoLog(prog) || '';
      problem(p.id + ' does not link: ' + entry.log.split('\n').slice(0, 3).join(' | '));
      return;
    }
    gl.deleteShader(entry.vs);
    gl.deleteShader(entry.fs);
    entry.ok = true;
    entry.uniforms = [];
    entry.byKey = new Map();
    const n = gl.getProgramParameter(prog, gl.ACTIVE_UNIFORMS);
    let sampler = 0;
    for (let i = 0; i < n; i++) {
      const u = gl.getActiveUniform(prog, i);
      const loc = gl.getUniformLocation(prog, u.name);
      if (!loc) continue;
      const isSampler = SAMPLER_TYPES.has(u.type);
      const key = u.name.replace(/\[0\]$/, '');
      const rec = {
        name: u.name, key, type: u.type, size: u.size, loc, sampler: isSampler, unit: isSampler ? sampler++ : -1,
        meaning: isSampler ? samplerMeaning(key) : null, shadowType: u.type === gl.SAMPLER_2D_SHADOW,
        buf: isSampler ? null : uniformBuffer(u.type, u.size),
      };
      entry.uniforms.push(rec);
      entry.byKey.set(rec.key, rec);
    }
    entry.samplerCount = sampler;
    if (sampler > 0) {
      gl.useProgram(prog);
      for (const u of entry.uniforms) if (u.sampler) gl.uniform1i(u.loc, u.unit);
    }
    if (sampler > report.caps.maxTextureUnits) problem(p.id + ' uses ' + sampler + ' samplers, the context has ' + report.caps.maxTextureUnits);
    const na = gl.getProgramParameter(prog, gl.ACTIVE_ATTRIBUTES);
    entry.attribs = [];
    for (let i = 0; i < na; i++) entry.attribs.push(gl.getActiveAttrib(prog, i).name);
    for (const a of entry.attribs) if (!ATTRIBS.includes(a) && !a.startsWith('gl_')) problem(p.id + ' has an attribute the runtime does not supply: ' + a);
    entry.wantsInvMV = entry.byKey.has('vbv_ModelViewMatrixInverse');
    entry.wantsInvProj = entry.byKey.has('vbv_ProjectionMatrixInverse');
    entry.wantsNormal = entry.byKey.has('vbv_NormalMatrix');
    if (p.requested === 'gbuffers_terrain' || p.requested === 'gbuffers_water') {
      for (const a of entry.attribs) usedAttribs.add(a);
    }
    drain('compile ' + p.id);
  }
  function ensureProgram(entry) {
    if (!entry.compiled) { startProgram(entry); finishProgram(entry); }
  }
  /** Compiles every program that has not been compiled yet (all are started first, so a driver that compiles in parallel can). */
  function compileAll() {
    for (const p of bundle.passes) startProgram(programs[p.id]);
    for (const p of bundle.passes) finishProgram(programs[p.id]);
    report.time.compile = Math.round(performance.now() - t0);
    return 0;
  }
  /**
   * Moves the compiling on without stopping for long, and returns how many programs are still not ready. With
   * KHR_parallel_shader_compile every program is started at once and those the driver has finished are collected; without it
   * programs are compiled one after the other until budgetMs is used up (at least one per call).
   */
  function compileStep(budgetMs) {
    const start = performance.now();
    let left = 0, done = 0;
    if (extParallel) for (const p of bundle.passes) startProgram(programs[p.id]);
    for (const p of bundle.passes) {
      const e = programs[p.id];
      if (e.compiled) continue;
      if (extParallel) {
        if (programDone(e)) finishProgram(e); else left++;
        continue;
      }
      if (done > 0 && performance.now() - start >= budgetMs) { left++; continue; }
      startProgram(e);
      finishProgram(e);
      done++;
    }
    if (left === 0) report.time.compile = Math.round(performance.now() - t0);
    return left;
  }
  const compiledCount = () => bundle.passes.filter((p) => programs[p.id].compiled).length;

  // ---------------------------------------------------------------- uniforms
  const customDefs = (bundle.customUniforms || []).map((c) => {
    let tree = null, error = null;
    try { tree = ExprLang.parse(c.expression); } catch (e) { error = String(e.message || e); }
    return { name: c.name, type: c.type, variable: c.variable, tree, error, expression: c.expression };
  });
  for (const c of customDefs) if (c.error) problem('custom uniform ' + c.name + ' cannot be read: ' + c.error);
  const smoothState = new Map();
  const unknownIdentifiers = new Set();
  let FU = {};
  let frameCache = new Map();
  const BIOME_IDS = new Map();
  function biomeId(name) {
    if (name === 'BIOME_PLAINS') return 1;
    if (!BIOME_IDS.has(name)) BIOME_IDS.set(name, 1000 + BIOME_IDS.size);
    return BIOME_IDS.get(name);
  }
  const customByName = new Map(customDefs.map((c) => [c.name, c]));
  // the whole value of one custom uniform (a vec2 uniform gives both numbers), worked out once a frame
  function customValue(name) {
    if (frameCache.has(name)) return frameCache.get(name);
    const c = customByName.get(name);
    const v = c.tree ? ExprLang.evaluate(c.tree, exprCtx) : 0;
    frameCache.set(name, v);
    return v;
  }
  const exprCtx = {
    get dt() { return S.dt; }, smooth: smoothState, unknown: unknownIdentifiers,
    get(name) {
      const dot = name.indexOf('.');
      const base = dot < 0 ? name : name.slice(0, dot);
      const field = dot < 0 ? null : name.slice(dot + 1);
      let v;
      if (customByName.has(base)) {
        v = customValue(base);
      } else if (base in FU) v = FU[base];
      else if (base.startsWith('BIOME_')) return biomeId(base);
      else if (base in consts && parseNumber(consts[base]) !== undefined) v = parseNumber(consts[base]);
      else return undefined;
      if (field === null) return Array.isArray(v) || ArrayBuffer.isView(v) ? v[0] : v;
      // .col.row picks one element of a matrix (they are stored column by column): gbufferProjection.1.1
      const cell = /^([0-3])\.([0-3])$/.exec(field);
      if (cell) return v && v.length === 16 ? v[Number(cell[1]) * 4 + Number(cell[2])] : undefined;
      const idx = { x: 0, y: 1, z: 2, w: 3, r: 0, g: 1, b: 2, a: 3 }[field];
      return v && idx !== undefined ? v[idx] : undefined;
    },
  };

  function frameUniforms() {
    const f = S.frame;
    const cp = S.cam;
    const pv = S.prev || { view: S.view, proj: S.proj, invView: S.invView, invProj: S.invProj, cam: S.cam };
    const near = S.near, far = S.far;
    const u = {
      gbufferModelView: S.view, gbufferModelViewInverse: S.invView, gbufferProjection: S.proj, gbufferProjectionInverse: S.invProj,
      gbufferPreviousModelView: pv.view, gbufferPreviousProjection: pv.proj,
      gbufferPreviousModelViewInverse: pv.invView, gbufferPreviousProjectionInverse: pv.invProj,
      shadowModelView: S.shadowView, shadowModelViewInverse: S.invShadowView, shadowProjection: S.shadowProj, shadowProjectionInverse: S.invShadowProj,
      cameraPosition: cp, previousCameraPosition: pv.cam, eyePosition: cp, relativeEyePosition: [0, 0, 0],
      cameraPositionInt: cp.map(Math.floor), previousCameraPositionInt: pv.cam.map(Math.floor),
      cameraPositionFract: cp.map((x) => x - Math.floor(x)), previousCameraPositionFract: pv.cam.map((x) => x - Math.floor(x)),
      playerLookVector: S.fwd, sunPosition: S.sunPosView, moonPosition: S.moonPosView, shadowLightPosition: S.shadowLightPosView, upPosition: S.upPosView,
      near, far, viewWidth: W, viewHeight: H, aspectRatio: W / H, centerDepthSmooth: S.centerDepthSmooth === null ? S.centerDepth : S.centerDepthSmooth, eyeAltitude: cp[1], screenBrightness: 0.5,
      velocity: S.velocity,
      eyeBrightness: S.eyeBrightness, eyeBrightnessSmooth: S.eyeBrightness, atlasSize: S.atlasSize, terrainTextureSize: S.atlasSize, terrainIconSize: S.tileSize, hideGUI: 0,
      worldTime: S.worldTime, worldDay: S.worldDay, moonPhase: ((S.worldDay % 8) + 8) % 8, frameCounter: f, frameTime: S.dt, frameTimeCounter: S.time,
      sunAngle: S.sunAngle, shadowAngle: S.shadowAngle, rainStrength: S.rain, wetness: S.wetness, thunderStrength: S.thunder,
      skyColor: S.skyColor, fogColor: S.fogColor, fogMode: 9729, fogShape: 0, fogDensity: 0.1, fogStart: far * 0.5, fogEnd: far,
      isEyeInWater: S.inWater | 0, heldItemId: 0, heldItemId2: 0, heldBlockLightValue: 0, heldBlockLightValue2: 0,
      nightVision: 0, blindness: 0, darknessFactor: 0, darknessLightFactor: 0, playerMood: 0, isElytraFlying: 0, isRightHanded: 1,
      entityId: 0, blockEntityId: 0, currentRenderedItemId: 0, renderStage: 0, instanceId: 0, entityColor: [0, 0, 0, 0], lightningBoltPosition: [0, 0, 0, 0],
      biome: 1, biome_category: 1, biome_precipitation: 1, temperature: 0.8, rainfall: 0.4,
      cloudHeight: 192, heavyFog: 0, dhRenderDistance: 0, vxRenderDistance: 0,
      endFlashPosition: [0, 0, 0], endFlashIntensity: 0,
      // the Overworld: it has a sky and no ceiling, and its ambient light is 0 (the shadow pass and the other dimensions are not in yet)
      hasSkylight: 1, hasCeiling: 0, ambientLight: 0,
    };
    return Object.assign(u, S.overrides);
  }

  function parseDefault(type, text) {
    if (text === undefined) return undefined;
    const t = text.trim();
    const ev = (s) => {
      try { return ExprLang.evaluate(ExprLang.parse(s), { get: (n) => (n === 'true' ? 1 : n === 'false' ? 0 : undefined), unknown: new Set(), smooth: new Map(), dt: 0 }); } catch (e) { return undefined; }
    };
    const m = /^(?:i?vec[234])\s*\((.*)\)$/.exec(t);
    if (m) {
      const parts = [];
      let depthParen = 0, cur = '';
      for (const ch of m[1]) {
        if (ch === '(') depthParen++;
        if (ch === ')') depthParen--;
        if (ch === ',' && depthParen === 0) { parts.push(cur); cur = ''; } else cur += ch;
      }
      parts.push(cur);
      const vals = parts.map(ev);
      return vals.some((x) => x === undefined) ? undefined : vals;
    }
    return ev(t);
  }

  function uniformValue(key, local, pass) {
    if (key in local) return local[key];
    if (key in FU) return FU[key];
    if (customByName.has(key)) return customValue(key);
    const dflt = pass.defaults && pass.defaults[key];
    if (dflt !== undefined) {
      // a uniform's initial value is a constant expression of the shader: parse it once, not once per frame
      let cache = pass._defaultValues;
      if (!cache) cache = pass._defaultValues = new Map();
      let v;
      if (cache.has(key)) v = cache.get(key);
      else {
        const parsed = parseDefault(pass.uniforms && pass.uniforms[key], dflt);
        v = parsed === undefined ? null : parsed;
        cache.set(key, v);
      }
      if (v !== null) return v;
    }
    return undefined;
  }

  const arrayLike = (v) => v !== null && typeof v === 'object' && typeof v.length === 'number';
  const firstNumber = (v) => Number(arrayLike(v) ? v[0] : v);
  function fillFloats(buf, v) {
    if (!arrayLike(v)) {
      buf.fill(Number(v));
      return;
    }
    if (ArrayBuffer.isView(v)) {
      // typed arrays (matrices, vectors) copy in one native call instead of a Number() loop per element
      const n = buf.length, m = v.length;
      if (m === n) { buf.set(v); return; }
      if (m > n) { buf.set(v.subarray(0, n)); return; }
      buf.set(v);
      buf.fill(0, m);
      return;
    }
    const n = Math.min(buf.length, v.length);
    for (let i = 0; i < n; i++) buf[i] = Number(v[i]);
    for (let i = n; i < buf.length; i++) buf[i] = 0;
  }
  function fillInts(buf, v) {
    const put = (x) => { const t = Math.trunc(Number(x)); return Number.isFinite(t) ? t : 0; };
    if (!arrayLike(v)) {
      const x = put(v);
      for (let i = 0; i < buf.length; i++) buf[i] = x;
      return;
    }
    const n = Math.min(buf.length, v.length);
    for (let i = 0; i < n; i++) buf[i] = put(v[i]);
    for (let i = n; i < buf.length; i++) buf[i] = 0;
  }
  function intOf(v) {
    const t = Math.trunc(firstNumber(v));
    return Number.isFinite(t) ? t : 0;
  }
  function setUniform(u, v) {
    const L = u.loc;
    switch (u.type) {
      case gl.FLOAT:
        if (u.buf) { fillFloats(u.buf, v); gl.uniform1fv(L, u.buf); } else gl.uniform1f(L, firstNumber(v));
        break;
      case gl.FLOAT_VEC2: fillFloats(u.buf, v); gl.uniform2fv(L, u.buf); break;
      case gl.FLOAT_VEC3: fillFloats(u.buf, v); gl.uniform3fv(L, u.buf); break;
      case gl.FLOAT_VEC4: fillFloats(u.buf, v); gl.uniform4fv(L, u.buf); break;
      case gl.INT: case gl.BOOL:
        if (u.buf) { fillInts(u.buf, v); gl.uniform1iv(L, u.buf); } else gl.uniform1i(L, intOf(v));
        break;
      case gl.INT_VEC2: case gl.BOOL_VEC2: fillInts(u.buf, v); gl.uniform2iv(L, u.buf); break;
      case gl.INT_VEC3: case gl.BOOL_VEC3: fillInts(u.buf, v); gl.uniform3iv(L, u.buf); break;
      case gl.INT_VEC4: case gl.BOOL_VEC4: fillInts(u.buf, v); gl.uniform4iv(L, u.buf); break;
      case gl.UNSIGNED_INT: gl.uniform1ui(L, intOf(v)); break;
      case gl.FLOAT_MAT3: fillFloats(u.buf, v); gl.uniformMatrix3fv(L, false, u.buf); break;
      case gl.FLOAT_MAT4: fillFloats(u.buf, v); gl.uniformMatrix4fv(L, false, u.buf); break;
      default: return false;
    }
    return true;
  }

  // ---------------------------------------------------------------- binding samplers
  const packTexFor = (pass, name) => {
    const key = String(name).replace(/^vbv_v_/, '');
    return pass._packTex ? pass._packTex.get(key) || null : null;
  };
  function bindSampler(pass, u, attached, blanked, boundUnits) {
    const name = u.key;
    const m = u.meaning || samplerMeaning(name);
    gl.activeTexture(gl.TEXTURE0 + u.unit);
    // each sampler uniform belongs to one pass's program, so its pack texture is looked up once
    if (u._packTex === undefined) u._packTex = packTexFor(pass, name);
    const bound = u._packTex;
    const shadowType = u.shadowType;
    let tex = null;
    let depthObj = null;
    if (bound) tex = bound.tex;
    else if (!m) { tex = blank.tex; blanked.push(name + ' (unknown sampler)'); }
    else {
      switch (m.kind) {
        case 'color': {
          const b = getBuffer(m.index);
          if (attached.has(b.main)) { tex = blank.tex; blanked.push(name + ' (the pass writes it)'); } else tex = b.main;
          break;
        }
        case 'depth': depthObj = depth[m.index]; tex = depthObj.tex; break;
        case 'shadowDepth': depthObj = m.index === 0 ? shadow.depth0 : shadow.depth1; tex = depthObj.tex; break;
        case 'shadowColor': tex = shadow.color[m.index].tex; break;
        case 'noise': tex = fallbackNoise.tex; blanked.push('noisetex (none bound: random)'); break;
        case 'atlas': if (S.atlas) { tex = S.atlas.tex; gl.bindSampler(u.unit, atlasSampler); boundUnits.push(u.unit); } else { tex = blank.tex; blanked.push(name + ' (no atlas given)'); } break;
        case 'lightmap': if (S.lightmap) { tex = S.lightmap.tex; gl.bindSampler(u.unit, lightmapSampler); boundUnits.push(u.unit); } else { tex = blank.tex; blanked.push(name + ' (no light map given)'); } break;
        case 'normals': tex = flatNormals.tex; break;
        case 'specular': tex = zeroSpecular.tex; break;
        default: tex = blank.tex;
      }
    }
    gl.bindTexture(gl.TEXTURE_2D, tex);
    if (depthObj) {
      const want = shadowType ? 'compare' : 'none';
      if (depthObj.mode !== want) {
        depthObj.mode = want;
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_COMPARE_MODE, shadowType ? gl.COMPARE_REF_TO_TEXTURE : gl.NONE);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_COMPARE_FUNC, gl.LEQUAL);
        const filt = shadowType && String(consts.shadowHardwareFiltering) === 'true' ? gl.LINEAR : gl.NEAREST;
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, filt);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, filt);
      }
    }
  }

  // ---------------------------------------------------------------- one pass
  function blendFactor(s) {
    const i = BLEND_FACTORS.indexOf(String(s).toUpperCase());
    return i < 0 ? null : gl[BLEND_FACTORS[i]];
  }
  const blendCache = new Map();
  function blendEnums(spec) {
    if (!spec) return null;
    const key = typeof spec === 'string' ? spec : spec.join(',');
    let f = blendCache.get(key);
    if (f === undefined) {
      if (spec === 'off') f = null;
      else {
        const arr = (typeof spec === 'string' ? spec.split(',') : spec).map(blendFactor);
        f = arr.length >= 2 && arr.every((x) => x !== null) ? arr : null;
      }
      blendCache.set(key, f);
    }
    return f;
  }
  function applyBlend(pass, dflt, dbList) {
    gl.disable(gl.BLEND);
    let spec = null;
    if (pass.blend) spec = pass.blend.off ? 'off' : pass.blend.factors;
    else spec = dflt;
    const f = blendEnums(spec);
    let on = false;
    if (f) {
      gl.enable(gl.BLEND);
      if (f.length >= 4) gl.blendFuncSeparate(f[0], f[1], f[2], f[3]); else gl.blendFunc(f[0], f[1]);
      on = true;
    }
    // blend.PROGRAM.BUFFER: per draw buffer
    const keys = pass._bufferBlendKeys;
    if (keys && keys.length) {
      const bb = pass.bufferBlends;
      for (const key of keys) {
        const slot = dbList.indexOf(+key);
        if (slot < 0) continue;
        if (!extIdx) { note('per-buffer blend of ' + pass.id + ' ignored: no OES_draw_buffers_indexed'); continue; }
        const b = bb[key];
        if (b.off) extIdx.disableiOES(gl.BLEND, slot);
        else {
          const bf = blendEnums(b.factors);
          if (bf) {
            extIdx.enableiOES(gl.BLEND, slot);
            if (bf.length >= 4) extIdx.blendFuncSeparateiOES(slot, bf[0], bf[1], bf[2], bf[3]); else extIdx.blendFunciOES(slot, bf[0], bf[1]);
          }
        }
      }
    }
    return on;
  }

  /** The reference for the alpha test of a geometry pass: the pack's own line when it has one, else what the caller asks for. */
  function alphaRefFor(pass, dflt) {
    if (!pass.alphaTestInjected) return 0;
    const a = pass.alphaTest;
    if (a) {
      if (a.off || String(a.function).toUpperCase() === 'ALWAYS') return 0;
      if (Number.isFinite(a.ref)) return a.ref;
    }
    return dflt || 0;
  }

  // Runtime state is kept on the pass objects for speed (report entry, target buffers, draw-buffer list, write textures,
  // parsed uniform defaults). Clear it first: a bundle object another runtime has already used, or a JSON copy of one,
  // must not hand this runtime the other runtime's stale buffers or report entries.
  for (const p of bundle.passes) {
    p._rec = null;
    p._targets = null;
    p._writeTex = null;
    p._dbl = null;
    p._defaultValues = null;
  }
  const recFor = (p) => {
    if (p._rec) return p._rec;
    let r = report.passes.find((x) => x.id === p.id);
    if (!r) { r = { id: p.id, kind: p.kind, geometry: '', draws: 0 }; report.passes.push(r); }
    p._rec = r;
    return r;
  };
  const passesByKind = {};
  for (const p of bundle.passes) {
    recFor(p);
    (passesByKind[p.kind] || (passesByKind[p.kind] = [])).push(p);
    const texMap = new Map();
    if (p.textures) for (const t of p.textures) {
      if (t.game || !t.exists) continue;
      const key = String(t.sampler || '').replace(/^vbv_v_/, '');
      if (!texMap.has(key)) texMap.set(key, packTextures[t.path] || null);
    }
    p._packTex = texMap;
    p._outputs = p.outputs && p.outputs.length ? new Set(p.outputs) : null;
    p._bufferBlendKeys = p.bufferBlends ? Object.keys(p.bufferBlends) : null;
    p._hasBufferBlends = p._bufferBlendKeys !== null && p._bufferBlendKeys.length > 0;
  }
  const attachedScratch = new Set();

  /**
   * One draw context per program, reused across frames. The matrix uniform handles are looked up once
   * here instead of by name for every section draw. setSectionModelView also reuses the frame's view
   * inverse and normal matrix: for an affine view, view * translate(x, y, z) has the inverse
   * translate(-x, -y, -z) * viewInverse and the same normal matrix as the view itself (a translation
   * does not change the upper-left 3x3 block).
   */
  function drawContext(entry) {
    if (entry._ctx) return entry._ctx;
    const byKey = entry.byKey;
    const uMV = byKey.get('vbv_ModelViewMatrix');
    const uInvMV = byKey.get('vbv_ModelViewMatrixInverse');
    const uNormal = byKey.get('vbv_NormalMatrix');
    // the common case: a single matrix uniform whose float buffer can be written and uploaded directly
    const directMV = !!(uMV && !uMV.sampler && uMV.buf && uMV.buf.length === 16);
    const directInv = !!(uInvMV && uInvMV.buf && uInvMV.buf.length === 16);
    const directNormal = !!(uNormal && uNormal.buf && uNormal.buf.length === 9);
    const ctx = {
      gl, pass: null, entry, normalRef: null, normalEpoch: -1,
      setLocal(key, v) { const u = byKey.get(key); if (u && !u.sampler) setUniform(u, v); },
      setModelView(mv) {
        if (uMV && !uMV.sampler) setUniform(uMV, mv);
        if (uInvMV) setUniform(uInvMV, M.invertInto(mv, INV_MV));
        if (uNormal) {
          // this normal is not a frame view's: forget the cached fast-path upload
          ctx.normalRef = null;
          setUniform(uNormal, M.normalMatrixInto(mv, NORMAL_MAT));
        }
      },
      /**
       * One terrain section: model view = view * translate(x, y, z). When the caller passed viewInv and
       * viewNormal (it checked once per frame that the view is affine), the inverse is
       * translate(-x, -y, -z) * viewInverse and the normal matrix is the view's own, uploaded once per
       * view and frame. The model view and its inverse are written straight into the float uniform
       * buffers, so a section makes one fewer copy of each matrix. Without those two arrays the
       * generic inverse and normal matrix are used.
       */
      setSectionModelView(view, viewInv, viewNormal, x, y, z) {
        const fast = !!viewInv && !!viewNormal;
        let mv = null;
        if (uMV && !uMV.sampler) {
          if (directMV) {
            M.setTranslateMul(uMV.buf, view, x, y, z);
            gl.uniformMatrix4fv(uMV.loc, false, uMV.buf);
          } else {
            mv = M.setTranslateMul(MV_TMP, view, x, y, z);
            setUniform(uMV, mv);
          }
        }
        if (fast) {
          if (uInvMV) {
            if (directInv) {
              M.setSectionInverse(uInvMV.buf, viewInv, x, y, z);
              gl.uniformMatrix4fv(uInvMV.loc, false, uInvMV.buf);
            } else {
              setUniform(uInvMV, M.setSectionInverse(INV_MV, viewInv, x, y, z));
            }
          }
          if (uNormal && (ctx.normalRef !== viewNormal || ctx.normalEpoch !== viewEpoch)) {
            if (directNormal) {
              fillFloats(uNormal.buf, viewNormal);
              gl.uniformMatrix3fv(uNormal.loc, false, uNormal.buf);
            } else {
              setUniform(uNormal, viewNormal);
            }
            ctx.normalRef = viewNormal;
            ctx.normalEpoch = viewEpoch;
          }
        } else {
          ctx.normalRef = null;
          if (uInvMV || uNormal) {
            if (mv === null) mv = M.setTranslateMul(MV_TMP, view, x, y, z);
            if (uInvMV) setUniform(uInvMV, M.invertInto(mv, INV_MV));
            if (uNormal) setUniform(uNormal, M.normalMatrixInto(mv, NORMAL_MAT));
          }
        }
      },
    };
    entry._ctx = ctx;
    return ctx;
  }

  /**
   * Draws one pass. o: {rec, items | quad, local, target ('screen' | 'shadow' | undefined: the pass's own buffers), targets, targetAlt,
   * depthTexture, depthTest, depthFunc, depthWrite, cull, blend, alphaRef, vw, vh}.
   * An item is {draw(ctx), draws, vertices}: ctx has setLocal(key, value) and setModelView(matrix) for values that change per draw.
   */
  function runPass(pass, o) {
    const entry = programs[pass.id];
    const rec = o.rec || recFor(pass);
    if (entry) ensureProgram(entry);
    if (!entry || !entry.ok) { rec.skipped = entry && entry.skipped ? 'not selected' : 'program missing'; return false; }
    const prog = entry.prog;
    // targets (the per-pass arrays are reused, so a frame makes no new ones here)
    const db = pass.drawBuffers || [];
    const writeTex = pass._writeTex || (pass._writeTex = []);
    writeTex.length = 0;
    if (o.target === 'screen') {
      writeTex.push(screen.tex);
    } else if (o.target === 'shadow') {
      writeTex.push(shadow.color[0].tex, shadow.color[1].tex);
    } else {
      const bufs = o.targets || pass._targets || (pass._targets = db.map((i) => getBuffer(i)));
      if (o.targetAlt) for (let i = 0; i < bufs.length; i++) writeTex.push(bufs[i].alt);
      else for (let i = 0; i < bufs.length; i++) writeTex.push(bufs[i].main);
    }
    const depthTex = o.depthTexture || null;
    const targetFbo = bindTargetFbo(writeTex, depthTex);
    const outs = pass._outputs;
    const dbl = pass._dbl || (pass._dbl = []);
    dbl.length = writeTex.length;
    for (let i = 0; i < writeTex.length; i++) dbl[i] = !outs || outs.has(i) ? gl.COLOR_ATTACHMENT0 + i : gl.NONE;
    if (dbl.length === 0) dbl.push(gl.NONE);
    setFboDrawBuffers(targetFbo, dbl);
    const status = targetFbo.status;
    rec.fbo = status === gl.FRAMEBUFFER_COMPLETE ? 'complete' : 'INCOMPLETE 0x' + status.toString(16);
    if (status !== gl.FRAMEBUFFER_COMPLETE) { problem(pass.id + ': framebuffer is not complete (0x' + status.toString(16) + ')'); return false; }
    attachedScratch.clear();
    for (let i = 0; i < writeTex.length; i++) attachedScratch.add(writeTex[i]);
    const attached = attachedScratch;

    gl.useProgram(prog);
    // viewport (scaled passes draw into a corner of the buffers)
    const vw = o.vw || W, vh = o.vh || H;
    let vx = 0, vy = 0, w = vw, h = vh;
    if (pass.scale) {
      w = Math.max(1, Math.round(vw * pass.scale.factor));
      h = Math.max(1, Math.round(vh * pass.scale.factor));
      vx = Math.round(pass.scale.x * vw);
      vy = Math.round(pass.scale.y * vh);
    }
    gl.viewport(vx, vy, w, h);
    gl.disable(gl.SCISSOR_TEST);
    // state
    gl.colorMask(true, true, true, true);
    if (o.cull) { gl.enable(gl.CULL_FACE); gl.cullFace(gl.BACK); gl.frontFace(gl.CCW); } else gl.disable(gl.CULL_FACE);
    if (o.depthTest) { gl.enable(gl.DEPTH_TEST); gl.depthFunc(o.depthFunc || gl.LEQUAL); } else gl.disable(gl.DEPTH_TEST);
    gl.depthMask(!!o.depthWrite);
    const blendOn = applyBlend(pass, o.blend || 'off', pass.drawBuffers || []);
    // mipmaps of buffers this pass reads
    for (const i of pass.mipmapBefore || []) {
      const b = getBuffer(i);
      if (b.mip && !attached.has(b.main)) { gl.bindTexture(gl.TEXTURE_2D, b.main); gl.generateMipmap(gl.TEXTURE_2D); }
    }
    // uniforms: work out the derived matrices only when the program really reads them
    const local = o.local;
    const localMV = local.vbv_ModelViewMatrix;
    // the world and shadow passes use the frame's own view, whose inverse is already worked out
    if (entry.wantsInvMV) local.vbv_ModelViewMatrixInverse = localMV === S.view ? S.invView
      : (localMV === S.shadowView ? S.invShadowView : M.invertInto(localMV, INV_MV));
    if (entry.wantsInvProj) local.vbv_ProjectionMatrixInverse = M.invertInto(local.vbv_ProjectionMatrix, INV_PROJ);
    if (entry.wantsNormal) local.vbv_NormalMatrix = M.normalMatrixInto(local.vbv_ModelViewMatrix, NORMAL_MAT);
    local.vbv_alphaRef = o.quad ? 0 : alphaRefFor(pass, o.alphaRef);
    const unknown = rec._unknown || (rec._unknown = []);
    unknown.length = 0;
    const blanked = rec._blanked || (rec._blanked = []);
    blanked.length = 0;
    const boundUnits = rec._boundUnits || (rec._boundUnits = []);
    boundUnits.length = 0;
    for (const u of entry.uniforms) {
      if (u.sampler) { bindSampler(pass, u, attached, blanked, boundUnits); continue; }
      const v = uniformValue(u.key, local, pass);
      if (v === undefined || v === null) { unknown.push(u.key); continue; }
      if (!setUniform(u, v)) unknown.push(u.key + ' (type)');
    }
    rec.unknownUniforms = unknown;
    rec.blanked = blanked;
    gl.activeTexture(gl.TEXTURE0);
    // attribute constants: what a draw that does not supply an attribute gets
    gl.vertexAttrib4f(1, 1, 1, 1, 1);
    gl.vertexAttrib3f(2, 0, o.quad ? 0 : 1, o.quad ? 1 : 0);
    gl.vertexAttrib4f(4, 0, 0, 0, 1);
    gl.vertexAttrib4f(5, 0, 0, 0, 0);
    gl.vertexAttrib2f(6, 0, 0);
    gl.vertexAttrib4f(7, 1, 0, 0, 1);
    gl.vertexAttrib4f(8, 0, 0, 0, 0);
    if (o.quad) {
      gl.bindVertexArray(quadVao);
      const strips = Math.max(1, opts.strips | 0);
      if (strips === 1) gl.drawArrays(gl.TRIANGLES, 0, 6);
      else {
        gl.enable(gl.SCISSOR_TEST);
        for (let s = 0; s < strips; s++) {
          const y0 = vy + Math.floor((h * s) / strips), y1 = vy + Math.floor((h * (s + 1)) / strips);
          gl.scissor(vx, y0, w, y1 - y0);
          gl.drawArrays(gl.TRIANGLES, 0, 6);
          gl.finish();
        }
        gl.disable(gl.SCISSOR_TEST);
      }
      rec.draws = (rec.draws || 0) + 1;
    } else {
      const ctx = drawContext(entry);
      ctx.pass = pass;
      for (const item of o.items) {
        // an item may need its own alpha reference (the shadow pass draws solid and cutout terrain in one pass)
        if (item.alphaRef !== undefined) ctx.setLocal('vbv_alphaRef', alphaRefFor(pass, item.alphaRef));
        item.draw(ctx);
        rec.draws = (rec.draws || 0) + (item.draws === undefined ? 1 : item.draws);
        rec.vertices = (rec.vertices || 0) + (item.vertices || 0);
      }
    }
    gl.bindVertexArray(null);
    if (blendOn) gl.disable(gl.BLEND);
    if (extIdx && pass._hasBufferBlends) for (let i = 0; i < MAXDB; i++) extIdx.disableiOES(gl.BLEND, i);
    for (const unit of boundUnits) gl.bindSampler(unit, null);
    if (opts.checkErrors) {
      const errs = drain(pass.id);
      if (errs.length) rec.glErrors = errs;
    }
    return true;
  }
  /** Tells the caller (options.onPass) that a pass is finished, after the buffers it wrote have become the current ones. */
  function passDone(pass) {
    if (opts.onPass) opts.onPass(pass, recFor(pass));
  }

  function lightmapTextureMatrixArray() {
    // vbv_TextureMatrix[0] = identity, [1] = light map coordinates 0..240 to 0..1 with the half-texel offset, then 6 more identities.
    // A Float32Array lets fillFloats copy all 128 numbers into the uniform buffer with one native call.
    const out = new Float32Array(8 * 16);
    const lightmap = M.mul(M.translate(8 / 256, 8 / 256, 0), M.scale(1 / 256, 1 / 256, 1));
    for (let i = 0; i < 8; i++) out.set(i === 1 ? lightmap : IDENTITY_MAT4, i * 16);
    return out;
  }
  const TEXTURE_MATRICES = lightmapTextureMatrixArray();
  const FOG_COLOR = new Float32Array(4);
  function updateFogLocal(o) {
    const endF = S.far, startF = S.far * 0.5;
    FOG_COLOR[0] = S.fogColor[0]; FOG_COLOR[1] = S.fogColor[1]; FOG_COLOR[2] = S.fogColor[2]; FOG_COLOR[3] = 1;
    o['vbv_Fog.color'] = FOG_COLOR;
    o['vbv_Fog.density'] = 0.1;
    o['vbv_Fog.start'] = startF;
    o['vbv_Fog.end'] = endF;
    o['vbv_Fog.scale'] = 1 / (endF - startF);
    return o;
  }
  const QUAD_LOCAL = { vbv_ModelViewMatrix: IDENTITY_MAT4, vbv_ProjectionMatrix: QUAD_PROJ, vbv_TextureMatrix: TEXTURE_MATRICES };
  const WORLD_LOCAL = { vbv_ModelViewMatrix: null, vbv_ProjectionMatrix: null, vbv_TextureMatrix: TEXTURE_MATRICES };
  const SHADOW_LOCAL = { vbv_ModelViewMatrix: null, vbv_ProjectionMatrix: null, vbv_TextureMatrix: TEXTURE_MATRICES };
  function quadLocal() {
    return updateFogLocal(QUAD_LOCAL);
  }
  /** The per-pass values of a geometry pass over the world: the camera's view and the pack's projection. */
  function worldLocal() {
    WORLD_LOCAL.vbv_ModelViewMatrix = S.view;
    WORLD_LOCAL.vbv_ProjectionMatrix = S.proj;
    return updateFogLocal(WORLD_LOCAL);
  }

  // ---------------------------------------------------------------- the steps of a frame
  const passByRequested = {};
  for (const p of bundle.passes) passByRequested[p.requested] = p;
  const NO_PASSES = [];
  const passesOf = (kind) => passesByKind[kind] || NO_PASSES;

  /** Starts a frame: new state, the colour buffers back to their clear values, the depth buffer to 1. */
  function beginFrame(st) {
    viewEpoch++;
    if (st) setFrame(st);
    else { FU = frameUniforms(); frameCache.clear(); }
    S.begun = true;
    for (const c of customDefs) exprCtx.get(c.name); // evaluate everything once, in file order
    for (const b of bufferList) {
      if (b.plan.clear === false) continue;
      let c = b.plan.clearColor;
      if (!c) c = b.index === 0 ? [S.fogColor[0], S.fogColor[1], S.fogColor[2], 1] : b.index === 1 ? [1, 1, 1, 1] : [0, 0, 0, 0];
      clearColor(b.main, c);
    }
    clearDepthTexture(depth[0], 1);
    drain('clear');
  }

  /** Empties the shadow maps (far away everywhere: nothing is in shadow). A caller that does not draw a shadow pass calls this each frame. */
  function clearShadow() {
    clearDepthTexture(shadow.depth0, 1);
    clearDepthTexture(shadow.depth1, 1);
    for (const c of shadow.color) clearColor(c.tex, [1, 1, 1, 1]);
    drain('clear shadow');
  }
  /** The shadow program over two lists of items (opaque, then translucent); the maps are cleared first. */
  function drawShadow(opaqueItems, translucentItems, label) {
    const shadowPass = passesOf('SHADOW')[0];
    if (!shadowPass) return false;
    const rec = recFor(shadowPass);
    clearShadow();
    SHADOW_LOCAL.vbv_ModelViewMatrix = S.shadowView;
    SHADOW_LOCAL.vbv_ProjectionMatrix = S.shadowProj;
    const local = updateFogLocal(SHADOW_LOCAL);
    rec.geometry = label || 'terrain, translucent, entity';
    const common = { rec, target: 'shadow', depthTest: true, depthWrite: true, local, vw: shadowRes, vh: shadowRes, depthTexture: shadow.depth0.tex };
    if (opaqueItems && opaqueItems.length) runPass(shadowPass, Object.assign({ items: opaqueItems }, common));
    copyDepth0to1(shadow);
    if (translucentItems && translucentItems.length) runPass(shadowPass, Object.assign({}, common, { items: translucentItems, blend: ['SRC_ALPHA', 'ONE_MINUS_SRC_ALPHA'] }));
    shadow.depth0.mode = 'unknown';
    shadow.depth1.mode = 'unknown';
    return true;
  }
  function copyDepth0to1(sh) {
    gl.bindFramebuffer(gl.READ_FRAMEBUFFER, readFbo);
    gl.framebufferTexture2D(gl.READ_FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.TEXTURE_2D, sh.depth0.tex, 0);
    gl.bindFramebuffer(gl.DRAW_FRAMEBUFFER, copyFbo);
    gl.framebufferTexture2D(gl.DRAW_FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.TEXTURE_2D, sh.depth1.tex, 0);
    gl.blitFramebuffer(0, 0, sh.depth0.w, sh.depth0.h, 0, 0, sh.depth1.w, sh.depth1.h, gl.DEPTH_BUFFER_BIT, gl.NEAREST);
    gl.bindFramebuffer(gl.READ_FRAMEBUFFER, null);
    gl.bindFramebuffer(gl.DRAW_FRAMEBUFFER, null);
    drain('copy shadow depth');
  }

  function fullscreen(p) {
    const rec = recFor(p);
    rec.geometry = 'fullscreen quad';
    const ran = runPass(p, { rec, quad: true, targetAlt: true, local: quadLocal() });
    if (!ran) return false;
    // the buffers this pass wrote become the "main" ones, unless the pack says otherwise
    const flips = p.flips || {};
    for (const i of p.drawBuffers || []) {
      if (flips[String(i)] === false) continue;
      const b = getBuffer(i);
      const t = b.main; b.main = b.alt; b.alt = t;
    }
    passDone(p);
    return true;
  }
  /** begin and prepare programs */
  function runPrepare() { for (const p of passesOf('PREPARE')) fullscreen(p); }
  /**
   * A geometry program over a list of items. name is the program the pipeline asks for ("gbuffers_terrain"); a pack that has no file
   * of its own for it falls back as the plan says. o: label, depthTest, depthWrite, cull, blend, alphaRef.
   */
  function drawGeometry(name, items, o) {
    const p = passByRequested[name];
    if (!p) return false;
    const rec = recFor(p);
    rec.geometry = o.label || '';
    const ran = runPass(p, Object.assign({ rec, items, local: worldLocal(), depthTexture: depth[0].tex }, o));
    if (ran) passDone(p);
    return ran;
  }
  /** deferred, composite, then final into the screen texture */
  function runPost() {
    for (const p of passesOf('DEFERRED')) fullscreen(p);
    for (const p of passesOf('COMPOSITE')) fullscreen(p);
    const fin = passesOf('FINAL')[0];
    if (fin) {
      const rec = recFor(fin);
      rec.geometry = 'fullscreen quad';
      if (runPass(fin, { rec, quad: true, target: 'screen', local: quadLocal() })) passDone(fin);
    }
  }

  /** The picture changes size: the buffers that follow it are made again (the next beginFrame clears them). The caller sends setFrame
   *  again afterwards, so that the projection follows the new aspect ratio. */
  function resize(w, h) {
    if (w === W && h === H) return;
    W = w; H = h;
    S.prev = null; // the history buffers are made again: there is no previous picture to line the next one up with
    S.dropPrev = S.begun; // and the pose of the frame drawn so far is not kept as the previous one either
    freeTargets();
    allocateTargets();
  }

  report.time.setup = Math.round(performance.now() - t0);
  return {
    gl, bundle, report, state: S, setFrame, beginFrame, drawShadow, clearShadow, runPrepare, drawGeometry, runPost, copyDepth, resize,
    /** Whether the plan has a program for this geometry pass (the pack's own, or the one it falls back to). */
    hasGeometry: (name) => !!passByRequested[name],
    /** Whether a compiled terrain or water program of the pack reads this attribute (the compiler drops the ones it does not use). */
    usesAttribute: (attrib) => usedAttribs.has(attrib),
    compileAll, compileStep, compiledCount, hasPass: (name) => !!passByRequested[name], passesOf, pass: (name) => passByRequested[name],
    get width() { return W; }, get height() { return H; },
    get depth() { return depth; }, shadow, get screen() { return screen; },
    get unknownIdentifiers() { return Array.from(unknownIdentifiers); },
    buffer: (i) => byIndex[i], buffers: () => byIndex, drain, fbo: { read: readFbo },
    quadLocal, worldLocal, formatInfo: (n) => formatInfo(gl, n), shadowResolution: shadowRes, rgbaTexture, mulberry32,
    /** How far from the camera the shadow map reaches (blocks), and whether the pack has a shadow program at all. */
    shadowDistance, hasShadowPass: () => passesOf('SHADOW').length > 0,
    /** The uniform values worked out for the frame set last (a test aid). */
    uniformValues: () => FU,
  };
}

/**
 * The pack's textures as bitmaps, {path: ImageBitmap}. This is the only asynchronous part of making a runtime and it touches no
 * graphics context, so a caller that shares its context with the game can do it whenever it likes and then call createRuntimeSync
 * at a moment of its own choosing (the context's state is changed from there on and not before).
 */
async function decodeTextures(bundle) {
  const out = {};
  for (const path of Object.keys(bundle.textures || {})) {
    try {
      const bytes = b64ToBytes(bundle.textures[path]);
      out[path] = await createImageBitmap(new Blob([bytes], { type: 'image/png' }), { premultiplyAlpha: 'none', colorSpaceConversion: 'none' });
    } catch (e) {
      out[path] = null;
    }
  }
  return out;
}

async function createRuntime(gl, bundle, optsIn) {
  return createRuntimeSync(gl, bundle, optsIn, await decodeTextures(bundle));
}

const ns = (globalThis.VbvPack = globalThis.VbvPack || {});
ns.createRuntime = createRuntime;
ns.createRuntimeSync = createRuntimeSync;
ns.decodeTextures = decodeTextures;
})();

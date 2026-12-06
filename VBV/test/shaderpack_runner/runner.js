'use strict';
// Stand-alone shader pack runner for headless Chromium (WebGL2). Takes the bundle that ShaderPackBundle writes (the pass plan,
// every translated program, the pack's textures), builds a small synthetic world (scene.js), and runs one or more frames through
// the plan exactly as the plan says: shadow pass, the gbuffers programs over the world, deferred, composite, final. Returns the
// pictures (final and each colour buffer, as PNG data URLs) and statistics, GL errors and anything it could not supply.
//
// Everything here is a test aid. It stands in for the game, which will do the same thing with real chunk meshes; the choices it
// makes (clear colours, filtering, the order the layers are drawn) are written down in docs/shader-packs.md as guesses that
// have not been checked against the original renderer.
//
// Load order: math.js, expr.js, scene.js, runner.js. Entry point: vbvRun(bundle, opts).

const ATTRIBS = ['vbv_Vertex', 'vbv_Color', 'vbv_Normal', 'vbv_MultiTexCoord0', 'vbv_MultiTexCoord1', 'mc_Entity', 'mc_midTexCoord', 'at_tangent', 'at_midBlock'];

const FORMAT_NAMES = ['R8', 'RG8', 'RGB8', 'RGBA8', 'R16F', 'RG16F', 'RGB16F', 'RGBA16F', 'R32F', 'RG32F', 'RGBA32F', 'R11F_G11F_B10F', 'RGB10_A2'];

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

async function vbvRun(bundle, optsIn) {
  const opts = Object.assign({
    width: 480, height: 270, frames: 2, worldTime: 6000, strips: 1, noFloat: false, only: null, snap: [], skipShadow: false,
    cameraPos: [18, 69, -4], cameraTarget: [22, 61, 16], fov: 70, rain: 0, noEntity: false,
  }, optsIn || {});
  const W = opts.width, H = opts.height;
  const report = { problems: [], notes: [], buffers: [], passes: [], images: {}, stats: {}, glErrors: [], time: {} };
  const t0 = performance.now();
  const note = (s) => { if (!report.notes.includes(s)) report.notes.push(s); };
  const problem = (s) => { if (!report.problems.includes(s)) report.problems.push(s); };

  const canvas = document.createElement('canvas');
  canvas.width = W; canvas.height = H;
  let lost = false;
  canvas.addEventListener('webglcontextlost', (e) => { lost = true; e.preventDefault(); });
  const gl = canvas.getContext('webgl2', { antialias: false, alpha: false, depth: true, stencil: false, preserveDrawingBuffer: true, powerPreference: 'high-performance' });
  if (!gl) throw new Error('no WebGL2');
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

  const packTextures = {};
  for (const path of Object.keys(bundle.textures || {})) {
    try {
      const bytes = b64ToBytes(bundle.textures[path]);
      const bmp = await createImageBitmap(new Blob([bytes], { type: 'image/png' }), { premultiplyAlpha: 'none', colorSpaceConversion: 'none' });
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

  // ---------------------------------------------------------------- state of the world for this run
  const consts = bundle.constants || {};
  const numConst = (name, dflt) => {
    const v = parseNumber(consts[name]);
    return v === undefined ? dflt : v;
  };
  const sunPathRotation = numConst('sunPathRotation', 0);
  const shadowDistance = numConst('shadowDistance', 160);
  const shadowRes = Math.min(numConst('shadowMapResolution', 1024), opts.shadowRes || 2048, gl.getParameter(gl.MAX_TEXTURE_SIZE));
  const near = 0.05, far = 256;

  const cam = opts.cameraPos;
  const fwd = V.normalize(V.sub(opts.cameraTarget, cam));
  const S = {
    cam, fwd,
    view: M.lookRotation(fwd), proj: M.perspective((opts.fov * Math.PI) / 180, W / H, near, far),
    frame: 0, dt: 1 / 60,
  };
  {
    const t = ((opts.worldTime % 24000) + 24000) % 24000;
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
    S.skyColor = V.lerp([0.01, 0.01, 0.03], [0.47, 0.65, 1.0], S.dayF);
    S.fogColor = V.lerp([0.01, 0.01, 0.02], [0.75, 0.85, 1.0], S.dayF);
  }
  S.invView = M.invert(S.view);
  S.invProj = M.invert(S.proj);
  {
    const L = S.sunDir[1] > -0.05 ? S.sunDir : V.mul(S.sunDir, -1);
    const f = V.mul(L, -1);
    const up = Math.abs(f[1]) > 0.98 ? [0, 0, -1] : [0, 1, 0];
    S.lightDir = L;
    S.shadowView = M.lookRotation(f, up);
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

  // ---------------------------------------------------------------- the world
  const world = buildWorld(bundle.blockIds || {}, bundle.settings || {}, cam);
  const skyMeshes = buildSky(S.skyColor, S.fogColor);
  const sunQuad = buildSkyQuad(S.sunDir, TILE_INDEX.sun, 24, [1, 1, 1, 1]);
  const moonQuad = buildSkyQuad(V.mul(S.sunDir, -1), TILE_INDEX.moon, 18, [1, 1, 1, 1]);
  function makeVao(mb) {
    const data = mb.float32();
    const vao = gl.createVertexArray();
    gl.bindVertexArray(vao);
    const buf = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, buf);
    gl.bufferData(gl.ARRAY_BUFFER, data, gl.STATIC_DRAW);
    const stride = FLOATS * 4;
    [[0, 3, 0], [1, 4, 3], [2, 3, 7], [3, 2, 10], [4, 2, 12], [5, 4, 14], [6, 2, 18], [7, 4, 20], [8, 4, 24]].forEach(([loc, size, off]) => {
      gl.enableVertexAttribArray(loc);
      gl.vertexAttribPointer(loc, size, gl.FLOAT, false, stride, off * 4);
    });
    gl.bindVertexArray(null);
    return { vao, count: data.length / FLOATS };
  }
  const meshes = {
    solid: makeVao(world.meshes.solid), trans: makeVao(world.meshes.trans), entity: makeVao(world.meshes.entity),
    dome: makeVao(skyMeshes.dome), below: makeVao(skyMeshes.below), stars: makeVao(skyMeshes.stars), sun: makeVao(sunQuad), moon: makeVao(moonQuad),
  };
  report.world = { solidVertices: meshes.solid.count, translucentVertices: meshes.trans.count, entityVertices: meshes.entity.count };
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

  // atlas, light map
  const atlas = rgbaTexture(ATLAS, ATLAS, makeAtlasPixels(), { mip: true, repeat: false });
  gl.bindTexture(gl.TEXTURE_2D, atlas.tex);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.NEAREST);
  const lightmap = rgbaTexture(16, 16, makeLightmapPixels(0.25 + 0.75 * S.dayF), {});

  // ---------------------------------------------------------------- colour buffers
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
  for (const pb of planBuffers) {
    let info = null;
    const tried = [];
    for (const name of pb.chain && pb.chain.length ? pb.chain : [pb.format]) {
      const fi = formatInfo(gl, name);
      if (fi && renderable(fi, 4)) { info = fi; break; }
      tried.push(name);
    }
    if (!info) { info = formatInfo(gl, 'RGBA8'); tried.push('(fell back to RGBA8)'); }
    const w = pb.fixedW > 0 ? pb.fixedW : Math.max(1, Math.round(W * pb.relW));
    const h = pb.fixedH > 0 ? pb.fixedH : Math.max(1, Math.round(H * pb.relH));
    const buf = { index: pb.index, plan: pb, info, w, h, mip: !!pb.mipmap, main: makeBufferTexture(info, w, h, pb.mipmap), alt: makeBufferTexture(info, w, h, pb.mipmap) };
    byIndex[pb.index] = buf;
    const row = { index: pb.index, requested: pb.requested, planned: pb.format, used: info.name, width: w, height: h, skipped: tried };
    report.buffers.push(row);
    if (info.name !== pb.requested) note('colortex' + pb.index + ': asked for ' + pb.requested + ', got ' + info.name + (pb.lossy ? ' (' + pb.lossy + ')' : ''));
  }
  // buffers the programs read but the plan does not know (a sampler of a buffer nothing writes): a plain RGBA8 one, black
  function getBuffer(i) {
    if (!byIndex[i]) {
      const info = formatInfo(gl, 'RGBA8');
      byIndex[i] = { index: i, plan: { index: i, clear: true, clearColor: null, mipmap: false }, info, w: W, h: H, mip: false, main: makeBufferTexture(info, W, H, false), alt: makeBufferTexture(info, W, H, false), implicit: true };
      note('colortex' + i + ' is read but not in the plan: created as RGBA8');
    }
    return byIndex[i];
  }

  // depth: the one the world is drawn with, and copies for depthtex1 (no translucent) and depthtex2 (also no hand)
  function makeDepth(w, h) {
    const t = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, t);
    gl.texStorage2D(gl.TEXTURE_2D, 1, gl.DEPTH_COMPONENT24, w, h);
    setParams(gl.TEXTURE_2D, gl.NEAREST, gl.NEAREST, gl.CLAMP_TO_EDGE);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_COMPARE_MODE, gl.NONE);
    return { tex: t, w, h, mode: 'none' };
  }
  const depth = [makeDepth(W, H), makeDepth(W, H), makeDepth(W, H)];
  const shadow = {
    depth0: makeDepth(shadowRes, shadowRes), depth1: makeDepth(shadowRes, shadowRes),
    color: [0, 1].map(() => { const t = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, t); gl.texStorage2D(gl.TEXTURE_2D, 1, gl.RGBA8, shadowRes, shadowRes); setParams(gl.TEXTURE_2D, gl.LINEAR, gl.LINEAR, gl.CLAMP_TO_EDGE); return { tex: t, w: shadowRes, h: shadowRes }; }),
  };
  const screen = { tex: makeBufferTexture(formatInfo(gl, 'RGBA8'), W, H, false), w: W, h: H };

  const fbo = gl.createFramebuffer();
  const readFbo = gl.createFramebuffer();
  const copyFbo = gl.createFramebuffer();
  const MAXDB = report.caps.maxDrawBuffers;
  function attachColors(list) {
    gl.bindFramebuffer(gl.FRAMEBUFFER, fbo);
    for (let i = 0; i < MAXDB; i++) gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0 + i, gl.TEXTURE_2D, i < list.length ? list[i] : null, 0);
  }
  function setDepthAttachment(t) {
    gl.bindFramebuffer(gl.FRAMEBUFFER, fbo);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.TEXTURE_2D, t, 0);
  }
  function copyDepth(src, dst) {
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
    gl.bindFramebuffer(gl.FRAMEBUFFER, fbo);
    attachColors([tex]);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.TEXTURE_2D, null, 0);
    gl.drawBuffers([gl.COLOR_ATTACHMENT0]);
    gl.colorMask(true, true, true, true);
    gl.clearBufferfv(gl.COLOR, 0, rgba);
  }
  function clearDepthTexture(d, value) {
    gl.bindFramebuffer(gl.FRAMEBUFFER, fbo);
    attachColors([]);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.TEXTURE_2D, d.tex, 0);
    gl.drawBuffers([gl.NONE]);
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
  const selected = (p) => !opts.only || opts.only.some((o) => p.id.includes(o));
  for (const p of bundle.passes) {
    const entry = { pass: p, ok: false, log: '' };
    programs[p.id] = entry;
    if (!selected(p)) { entry.skipped = true; continue; }
    const vs = compileStage(gl.VERTEX_SHADER, p.vertex.text);
    const fs = compileStage(gl.FRAGMENT_SHADER, p.fragment.text);
    if (!vs.ok || !fs.ok) {
      entry.log = (vs.ok ? '' : 'vertex: ' + vs.log) + (fs.ok ? '' : 'fragment: ' + fs.log);
      problem(p.id + ' does not compile: ' + entry.log.split('\n').slice(0, 3).join(' | '));
      continue;
    }
    const prog = gl.createProgram();
    gl.attachShader(prog, vs.sh);
    gl.attachShader(prog, fs.sh);
    ATTRIBS.forEach((a, i) => gl.bindAttribLocation(prog, i, a));
    gl.linkProgram(prog);
    if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) {
      entry.log = gl.getProgramInfoLog(prog) || '';
      problem(p.id + ' does not link: ' + entry.log.split('\n').slice(0, 3).join(' | '));
      continue;
    }
    entry.prog = prog;
    entry.ok = true;
    entry.uniforms = [];
    const n = gl.getProgramParameter(prog, gl.ACTIVE_UNIFORMS);
    let sampler = 0;
    for (let i = 0; i < n; i++) {
      const u = gl.getActiveUniform(prog, i);
      const loc = gl.getUniformLocation(prog, u.name);
      if (!loc) continue;
      const isSampler = SAMPLER_TYPES.has(u.type);
      entry.uniforms.push({ name: u.name, key: u.name.replace(/\[0\]$/, ''), type: u.type, size: u.size, loc, sampler: isSampler, unit: isSampler ? sampler++ : -1 });
    }
    entry.samplerCount = sampler;
    if (sampler > report.caps.maxTextureUnits) problem(p.id + ' uses ' + sampler + ' samplers, the context has ' + report.caps.maxTextureUnits);
    const na = gl.getProgramParameter(prog, gl.ACTIVE_ATTRIBUTES);
    entry.attribs = [];
    for (let i = 0; i < na; i++) entry.attribs.push(gl.getActiveAttrib(prog, i).name);
    for (const a of entry.attribs) if (!ATTRIBS.includes(a) && !a.startsWith('gl_')) problem(p.id + ' has an attribute the runner does not supply: ' + a);
  }
  drain('compile');
  report.time.compile = Math.round(performance.now() - t0);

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
  const exprCtx = {
    dt: S.dt, smooth: smoothState, unknown: unknownIdentifiers,
    get(name) {
      const dot = name.indexOf('.');
      const base = dot < 0 ? name : name.slice(0, dot);
      const field = dot < 0 ? null : name.slice(dot + 1);
      let v;
      if (customByName.has(base)) {
        if (frameCache.has(base)) v = frameCache.get(base);
        else {
          const c = customByName.get(base);
          v = c.tree ? ExprLang.evaluate(c.tree, exprCtx) : 0;
          frameCache.set(base, v);
        }
      } else if (base in FU) v = FU[base];
      else if (base.startsWith('BIOME_')) return biomeId(base);
      else if (base in consts && parseNumber(consts[base]) !== undefined) v = parseNumber(consts[base]);
      else return undefined;
      if (field === null) return Array.isArray(v) || ArrayBuffer.isView(v) ? v[0] : v;
      const idx = { x: 0, y: 1, z: 2, w: 3, r: 0, g: 1, b: 2, a: 3 }[field];
      return v && idx !== undefined ? v[idx] : undefined;
    },
  };

  function frameUniforms() {
    const f = S.frame;
    const cp = S.cam;
    const u = {
      gbufferModelView: S.view, gbufferModelViewInverse: S.invView, gbufferProjection: S.proj, gbufferProjectionInverse: S.invProj,
      gbufferPreviousModelView: S.view, gbufferPreviousProjection: S.proj,
      gbufferPreviousModelViewInverse: S.invView, gbufferPreviousProjectionInverse: S.invProj,
      shadowModelView: S.shadowView, shadowModelViewInverse: S.invShadowView, shadowProjection: S.shadowProj, shadowProjectionInverse: S.invShadowProj,
      cameraPosition: cp, previousCameraPosition: cp, eyePosition: cp, relativeEyePosition: [0, 0, 0],
      cameraPositionInt: cp.map(Math.floor), previousCameraPositionInt: cp.map(Math.floor),
      cameraPositionFract: cp.map((x) => x - Math.floor(x)), previousCameraPositionFract: cp.map((x) => x - Math.floor(x)),
      playerLookVector: S.fwd, sunPosition: S.sunPosView, moonPosition: S.moonPosView, shadowLightPosition: S.shadowLightPosView, upPosition: S.upPosView,
      near, far, viewWidth: W, viewHeight: H, aspectRatio: W / H, centerDepthSmooth: S.centerDepth, eyeAltitude: cp[1], screenBrightness: 0.5,
      eyeBrightness: [0, 240], eyeBrightnessSmooth: [0, 240], atlasSize: [ATLAS, ATLAS], terrainTextureSize: [ATLAS, ATLAS], terrainIconSize: TILE, hideGUI: 0,
      worldTime: opts.worldTime, worldDay: 0, moonPhase: 0, frameCounter: f, frameTime: S.dt, frameTimeCounter: f * S.dt,
      sunAngle: S.sunAngle, shadowAngle: S.shadowAngle, rainStrength: opts.rain, wetness: 0, thunderStrength: 0,
      skyColor: S.skyColor, fogColor: S.fogColor, fogMode: 9729, fogShape: 0, fogDensity: 0.1, fogStart: far * 0.5, fogEnd: far,
      isEyeInWater: 0, heldItemId: 0, heldItemId2: 0, heldBlockLightValue: 0, heldBlockLightValue2: 0,
      nightVision: 0, blindness: 0, darknessFactor: 0, darknessLightFactor: 0, playerMood: 0, isElytraFlying: 0, isRightHanded: 1,
      entityId: 0, blockEntityId: 0, currentRenderedItemId: 0, renderStage: 0, instanceId: 0, entityColor: [0, 0, 0, 0], lightningBoltPosition: [0, 0, 0, 0],
      biome: 1, biome_category: 1, biome_precipitation: 1, temperature: 0.8, rainfall: 0.4,
      endFlashIntensity: 0,
    };
    return u;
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
    const v = ev(t);
    return v;
  }

  function uniformValue(key, local, pass) {
    if (key in local) return local[key];
    if (key in FU) return FU[key];
    if (customByName.has(key)) return exprCtx.get(key);
    const dflt = pass.defaults && pass.defaults[key];
    if (dflt !== undefined) {
      const v = parseDefault(pass.uniforms && pass.uniforms[key], dflt);
      if (v !== undefined) return v;
    }
    return undefined;
  }

  function setUniform(u, v) {
    const L = u.loc;
    const arr = (x) => (typeof x === 'number' || typeof x === 'boolean' ? [Number(x)] : Array.from(x));
    switch (u.type) {
      case gl.FLOAT: if (u.size > 1) gl.uniform1fv(L, arr(v)); else gl.uniform1f(L, Number(Array.isArray(v) ? v[0] : v)); break;
      case gl.FLOAT_VEC2: gl.uniform2fv(L, arr(v)); break;
      case gl.FLOAT_VEC3: gl.uniform3fv(L, arr(v)); break;
      case gl.FLOAT_VEC4: gl.uniform4fv(L, arr(v)); break;
      case gl.INT: case gl.BOOL: if (u.size > 1) gl.uniform1iv(L, arr(v)); else gl.uniform1i(L, Math.trunc(Number(Array.isArray(v) ? v[0] : v))); break;
      case gl.INT_VEC2: case gl.BOOL_VEC2: gl.uniform2iv(L, arr(v).map(Math.trunc)); break;
      case gl.INT_VEC3: case gl.BOOL_VEC3: gl.uniform3iv(L, arr(v).map(Math.trunc)); break;
      case gl.INT_VEC4: case gl.BOOL_VEC4: gl.uniform4iv(L, arr(v).map(Math.trunc)); break;
      case gl.UNSIGNED_INT: gl.uniform1ui(L, Math.trunc(Number(Array.isArray(v) ? v[0] : v))); break;
      case gl.FLOAT_MAT3: gl.uniformMatrix3fv(L, false, new Float32Array(v)); break;
      case gl.FLOAT_MAT4: gl.uniformMatrix4fv(L, false, new Float32Array(Array.from(v).slice(0, u.size * 16))); break;
      default: return false;
    }
    return true;
  }

  // ---------------------------------------------------------------- binding samplers
  const packTexFor = (pass, name) => {
    const b = (pass.textures || []).find((t) => t.sampler === name && !t.game && t.exists);
    return b ? packTextures[b.path] : null;
  };
  function bindSampler(pass, u, attached, blanked) {
    const name = u.key;
    const m = samplerMeaning(name);
    gl.activeTexture(gl.TEXTURE0 + u.unit);
    const bound = packTexFor(pass, name);
    const shadowType = u.type === gl.SAMPLER_2D_SHADOW;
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
        case 'atlas': tex = atlas.tex; break;
        case 'lightmap': tex = lightmap.tex; break;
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
    gl.uniform1i(u.loc, u.unit);
  }

  // ---------------------------------------------------------------- one pass
  function blendFactor(s) {
    const i = BLEND_FACTORS.indexOf(String(s).toUpperCase());
    return i < 0 ? null : gl[BLEND_FACTORS[i]];
  }
  function applyBlend(pass, dflt, dbList) {
    gl.disable(gl.BLEND);
    let spec = null;
    if (pass.blend) spec = pass.blend.off ? 'off' : pass.blend.factors;
    else spec = dflt;
    if (spec && spec !== 'off' && spec.length >= 2) {
      const f = spec.map(blendFactor);
      if (f.every((x) => x !== null)) {
        gl.enable(gl.BLEND);
        if (f.length >= 4) gl.blendFuncSeparate(f[0], f[1], f[2], f[3]); else gl.blendFunc(f[0], f[1]);
      }
    }
    // blend.PROGRAM.BUFFER: per draw buffer
    const bb = pass.bufferBlends || {};
    for (const key of Object.keys(bb)) {
      const slot = dbList.indexOf(+key);
      if (slot < 0) continue;
      if (!extIdx) { note('per-buffer blend of ' + pass.id + ' ignored: no OES_draw_buffers_indexed'); continue; }
      const b = bb[key];
      if (b.off) extIdx.disableiOES(gl.BLEND, slot);
      else {
        const f = b.factors.map(blendFactor);
        if (f.length >= 2 && f.every((x) => x !== null)) {
          extIdx.enableiOES(gl.BLEND, slot);
          if (f.length >= 4) extIdx.blendFuncSeparateiOES(slot, f[0], f[1], f[2], f[3]); else extIdx.blendFunciOES(slot, f[0], f[1]);
        }
      }
    }
  }

  /**
   * Draws one pass. kind: 'world' (the meshes in `items`), 'quad' (fullscreen). local: per-pass matrices.
   */
  function runPass(pass, o) {
    const entry = programs[pass.id];
    const rec = o.rec;
    if (!entry || !entry.ok) { rec.skipped = entry && entry.skipped ? 'not selected' : 'program missing'; return false; }
    const prog = entry.prog;
    // targets
    const db = pass.drawBuffers || [];
    const bufs = o.targets ? o.targets : db.map((i) => getBuffer(i));
    const writeTex = o.target === 'screen' ? [screen.tex] : (o.target === 'shadow' ? shadow.color.map((c) => c.tex) : bufs.map((b) => (o.targetAlt ? b.alt : b.main)));
    attachColors(writeTex);
    setDepthAttachment(o.depthTexture || null);
    const outs = pass.outputs && pass.outputs.length ? new Set(pass.outputs) : null;
    const dbl = writeTex.map((_, i) => (!outs || outs.has(i) ? gl.COLOR_ATTACHMENT0 + i : gl.NONE));
    gl.drawBuffers(dbl.length ? dbl : [gl.NONE]);
    const status = gl.checkFramebufferStatus(gl.FRAMEBUFFER);
    rec.fbo = status === gl.FRAMEBUFFER_COMPLETE ? 'complete' : 'INCOMPLETE 0x' + status.toString(16);
    if (status !== gl.FRAMEBUFFER_COMPLETE) { problem(pass.id + ': framebuffer is not complete (0x' + status.toString(16) + ')'); return false; }
    const attached = new Set(writeTex);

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
    gl.disable(gl.CULL_FACE);
    if (o.depthTest) { gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LEQUAL); } else gl.disable(gl.DEPTH_TEST);
    gl.depthMask(!!o.depthWrite);
    applyBlend(pass, o.blend || 'off', pass.drawBuffers || []);
    // mipmaps of buffers this pass reads
    for (const i of pass.mipmapBefore || []) {
      const b = getBuffer(i);
      if (b.mip && !attached.has(b.main)) { gl.bindTexture(gl.TEXTURE_2D, b.main); gl.generateMipmap(gl.TEXTURE_2D); }
    }
    // uniforms
    const local = o.local;
    local.vbv_ModelViewMatrixInverse = M.invert(local.vbv_ModelViewMatrix);
    local.vbv_ProjectionMatrixInverse = M.invert(local.vbv_ProjectionMatrix);
    local.vbv_NormalMatrix = M.normalMatrix(local.vbv_ModelViewMatrix);
    const unknown = [];
    const blanked = [];
    for (const u of entry.uniforms) {
      if (u.sampler) { bindSampler(pass, u, attached, blanked); continue; }
      const v = uniformValue(u.key, local, pass);
      if (v === undefined || v === null) { unknown.push(u.key); continue; }
      if (!setUniform(u, v)) unknown.push(u.key + ' (type)');
    }
    rec.unknownUniforms = unknown;
    rec.blanked = blanked;
    gl.activeTexture(gl.TEXTURE0);
    // attribute constants for the quad
    if (o.quad) {
      gl.vertexAttrib4f(1, 1, 1, 1, 1);
      gl.vertexAttrib3f(2, 0, 0, 1);
      gl.vertexAttrib4f(4, 0, 0, 0, 1);
      gl.vertexAttrib4f(5, 0, 0, 0, 0);
      gl.vertexAttrib2f(6, 0, 0);
      gl.vertexAttrib4f(7, 1, 0, 0, 1);
      gl.vertexAttrib4f(8, 0, 0, 0, 0);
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
      for (const item of o.items) {
        if (item.entity) { /* entity uniform values are set below */ }
        gl.bindVertexArray(item.mesh.vao);
        gl.drawArrays(gl.TRIANGLES, 0, item.mesh.count);
        rec.draws = (rec.draws || 0) + 1;
        rec.vertices = (rec.vertices || 0) + item.mesh.count;
      }
    }
    gl.bindVertexArray(null);
    gl.disable(gl.BLEND);
    if (extIdx) for (let i = 0; i < MAXDB; i++) extIdx.disableiOES(gl.BLEND, i);
    const errs = drain(pass.id);
    if (errs.length) rec.glErrors = errs;
    return true;
  }

  function quadLocal() {
    return Object.assign({ vbv_ModelViewMatrix: M.identity(), vbv_ProjectionMatrix: M.ortho(0, 1, 0, 1, -1, 1), vbv_TextureMatrix: lightmapTextureMatrixArray() }, fogLocal());
  }
  function lightmapTextureMatrixArray() {
    // vbv_TextureMatrix[0] = identity, [1] = light map coordinates 0..240 to 0..1 with the half-texel offset, then 6 more identities
    const out = [];
    for (let i = 0; i < 8; i++) {
      const m = i === 1 ? M.mul(M.translate(8 / 256, 8 / 256, 0), M.scale(1 / 256, 1 / 256, 1)) : M.identity();
      for (const x of m) out.push(x);
    }
    return out;
  }
  function fogLocal() {
    const endF = far, startF = far * 0.5;
    return { 'vbv_Fog.color': [S.fogColor[0], S.fogColor[1], S.fogColor[2], 1], 'vbv_Fog.density': 0.1, 'vbv_Fog.start': startF, 'vbv_Fog.end': endF, 'vbv_Fog.scale': 1 / (endF - startF) };
  }
  function worldLocal() {
    return Object.assign({ vbv_ModelViewMatrix: S.view, vbv_ProjectionMatrix: S.proj, vbv_TextureMatrix: lightmapTextureMatrixArray() }, fogLocal());
  }

  const passByRequested = {};
  for (const p of bundle.passes) passByRequested[p.requested] = p;
  const recFor = (p) => {
    let r = report.passes.find((x) => x.id === p.id);
    if (!r) { r = { id: p.id, kind: p.kind, geometry: '', draws: 0 }; report.passes.push(r); }
    return r;
  };
  for (const p of bundle.passes) recFor(p);

  // ---------------------------------------------------------------- one frame
  function snapshot(afterId) {
    for (const s of opts.snap || []) {
      const [id, b] = s.split(':');
      if (id !== afterId) continue;
      const buf = getBuffer(+b);
      report.images['snap ' + afterId + ' colortex' + b] = imageOf(buf.main, buf.w, buf.h, buf.info, /SNORM/.test(buf.plan.requested || ''));
    }
  }

  function runFrame(f) {
    S.frame = f;
    FU = frameUniforms();
    frameCache = new Map();
    for (const c of customDefs) exprCtx.get(c.name); // evaluate everything once, in file order

    // clear
    for (const idx of Object.keys(byIndex)) {
      const b = byIndex[idx];
      if (b.plan.clear === false) continue;
      let c = b.plan.clearColor;
      if (!c) c = +idx === 0 ? [S.fogColor[0], S.fogColor[1], S.fogColor[2], 1] : +idx === 1 ? [1, 1, 1, 1] : [0, 0, 0, 0];
      clearColor(b.main, c);
    }
    clearDepthTexture(depth[0], 1);
    drain('clear');

    // shadow
    const shadowPass = bundle.passes.find((p) => p.kind === 'SHADOW');
    if (shadowPass && !opts.skipShadow) {
      const rec = recFor(shadowPass);
      clearDepthTexture(shadow.depth0, 1);
      clearDepthTexture(shadow.depth1, 1);
      for (const c of shadow.color) clearColor(c.tex, [1, 1, 1, 1]);
      const local = { vbv_ModelViewMatrix: S.shadowView, vbv_ProjectionMatrix: S.shadowProj, vbv_TextureMatrix: lightmapTextureMatrixArray() };
      Object.assign(local, fogLocal());
      rec.geometry = 'terrain, translucent, entity';
      const common = { rec, target: 'shadow', depthTest: true, depthWrite: true, local, vw: shadowRes, vh: shadowRes, depthTexture: shadow.depth0.tex };
      gl.bindFramebuffer(gl.FRAMEBUFFER, fbo);
      runPass(shadowPass, Object.assign({ items: [{ mesh: meshes.solid }, ...(opts.noEntity ? [] : [{ mesh: meshes.entity }])] }, common));
      copyDepth(shadow.depth0, shadow.depth1);
      runPass(shadowPass, Object.assign({}, common, { items: [{ mesh: meshes.trans }], blend: ['SRC_ALPHA', 'ONE_MINUS_SRC_ALPHA'] }));
      depth_mode_reset();
    }

    // begin, prepare
    for (const p of bundle.passes.filter((x) => x.kind === 'PREPARE')) fullscreen(p);

    // gbuffers
    const gb = (name) => passByRequested[name];
    const targetsOf = (p) => (p.drawBuffers || []).map((i) => getBuffer(i));
    function geo(name, items, o) {
      const p = gb(name);
      if (!p) return;
      const rec = recFor(p);
      rec.geometry = o.label;
      runPass(p, Object.assign({ rec, items, local: worldLocal(), depthTexture: depth[0].tex, targets: targetsOf(p) }, o));
      snapshot(p.id);
    }
    geo('gbuffers_skybasic', [{ mesh: meshes.dome }, { mesh: meshes.below }, { mesh: meshes.stars }], { label: 'sky dome, stars', depthTest: false, depthWrite: false });
    geo('gbuffers_skytextured', [{ mesh: meshes.sun }, { mesh: meshes.moon }], { label: 'sun, moon', depthTest: false, depthWrite: false, blend: ['SRC_ALPHA', 'ONE', 'ONE', 'ZERO'] });
    geo('gbuffers_terrain', [{ mesh: meshes.solid }], { label: 'terrain', depthTest: true, depthWrite: true });
    if (!opts.noEntity) geo('gbuffers_entities', [{ mesh: meshes.entity }], { label: 'one box', depthTest: true, depthWrite: true });
    copyDepth(depth[0], depth[1]);
    geo('gbuffers_water', [{ mesh: meshes.trans }], { label: 'water, glass', depthTest: true, depthWrite: true, blend: ['SRC_ALPHA', 'ONE_MINUS_SRC_ALPHA', 'ONE', 'ONE_MINUS_SRC_ALPHA'] });
    copyDepth(depth[1], depth[2]); // no hand in the scene: depthtex2 equals depthtex1

    // deferred, composite
    for (const p of bundle.passes.filter((x) => x.kind === 'DEFERRED')) fullscreen(p);
    for (const p of bundle.passes.filter((x) => x.kind === 'COMPOSITE')) fullscreen(p);
    const fin = bundle.passes.find((p) => p.kind === 'FINAL');
    if (fin) {
      const rec = recFor(fin);
      rec.geometry = 'fullscreen quad';
      runPass(fin, { rec, quad: true, target: 'screen', local: quadLocal() });
      snapshot(fin.id);
    }
  }
  function depth_mode_reset() {
    shadow.depth0.mode = 'unknown';
    shadow.depth1.mode = 'unknown';
  }

  function fullscreen(p) {
    const rec = recFor(p);
    rec.geometry = 'fullscreen quad';
    const ran = runPass(p, { rec, quad: true, targetAlt: true, local: quadLocal() });
    if (!ran) return;
    // the buffers this pass wrote become the "main" ones, unless the pack says otherwise
    const flips = p.flips || {};
    for (const i of p.drawBuffers || []) {
      if (flips[String(i)] === false) continue;
      const b = getBuffer(i);
      const t = b.main; b.main = b.alt; b.alt = t;
    }
    snapshot(p.id);
  }

  // ---------------------------------------------------------------- go
  const frameTimes = [];
  for (let f = 0; f < opts.frames; f++) {
    const tf = performance.now();
    runFrame(f);
    gl.finish();
    frameTimes.push(Math.round(performance.now() - tf));
    if (lost) { problem('the WebGL context was lost during frame ' + f); break; }
  }
  report.time.frames = frameTimes;
  report.time.unknownIdentifiers = Array.from(unknownIdentifiers);

  // ---------------------------------------------------------------- the pictures and numbers
  function readBack(tex, w, h, info) {
    gl.bindFramebuffer(gl.FRAMEBUFFER, readFbo);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, tex, 0);
    gl.readBuffer(gl.COLOR_ATTACHMENT0);
    const isFloat = info.float;
    const out = isFloat ? new Float32Array(w * h * 4) : new Uint8Array(w * h * 4);
    gl.readPixels(0, 0, w, h, gl.RGBA, isFloat ? gl.FLOAT : gl.UNSIGNED_BYTE, out);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, null, 0);
    drain('read');
    return out;
  }
  function imageOf(tex, w, h, info, signed) {
    const px = readBack(tex, w, h, info);
    const img = new Uint8ClampedArray(w * h * 4);
    for (let y = 0; y < h; y++) {
      for (let x = 0; x < w; x++) {
        const s = ((h - 1 - y) * w + x) * 4, d = (y * w + x) * 4;
        for (let c = 0; c < 3; c++) {
          let v = info.float ? px[s + c] : px[s + c] / 255;
          if (signed) v = v * 0.5 + 0.5;
          img[d + c] = Number.isFinite(v) ? Math.round(Math.min(1, Math.max(0, v)) * 255) : (v > 0 ? 255 : 255);
        }
        img[d + 3] = 255;
        if (info.float && (!Number.isFinite(px[s]) || !Number.isFinite(px[s + 1]) || !Number.isFinite(px[s + 2]))) { img[d] = 255; img[d + 1] = 0; img[d + 2] = 255; }
      }
    }
    const c = document.createElement('canvas');
    c.width = w; c.height = h;
    c.getContext('2d').putImageData(new ImageData(img, w, h), 0, 0);
    return c.toDataURL('image/png');
  }
  function statsOf(tex, w, h, info) {
    const px = readBack(tex, w, h, info);
    const ch = info.name.startsWith('R8') || info.name.startsWith('R16') || info.name.startsWith('R32') ? 1 : 4;
    const mn = [Infinity, Infinity, Infinity, Infinity], mx = [-Infinity, -Infinity, -Infinity, -Infinity], sum = [0, 0, 0, 0];
    let nan = 0, inf = 0, nonzero = 0;
    const n = w * h;
    for (let i = 0; i < n; i++) {
      let any = false;
      for (let c = 0; c < 4; c++) {
        let v = px[i * 4 + c];
        if (!info.float) v /= 255;
        if (Number.isNaN(v)) { nan++; continue; }
        if (!Number.isFinite(v)) { inf++; continue; }
        if (v < mn[c]) mn[c] = v;
        if (v > mx[c]) mx[c] = v;
        sum[c] += v;
        if (v !== 0 && c < 3) any = true;
      }
      if (any) nonzero++;
    }
    const r = (x) => Math.round(x * 10000) / 10000;
    return { format: info.name, width: w, height: h, min: mn.map(r), max: mx.map(r), mean: sum.map((s) => r(s / n)), nan, inf, nonZeroFraction: r(nonzero / n), channelsMeaningful: ch };
  }
  if (opts.probes && opts.probes.length) {
    report.probes = [];
    for (const [px, py] of opts.probes) {
      const row = { x: px, y: py, values: {} };
      for (const idx of Object.keys(byIndex)) {
        const b = byIndex[idx];
        if (b.implicit) continue;
        gl.bindFramebuffer(gl.FRAMEBUFFER, readFbo);
        gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, b.main, 0);
        gl.readBuffer(gl.COLOR_ATTACHMENT0);
        const out = b.info.float ? new Float32Array(4) : new Uint8Array(4);
        gl.readPixels(Math.min(b.w - 1, px), Math.min(b.h - 1, b.h - 1 - py), 1, 1, gl.RGBA, b.info.float ? gl.FLOAT : gl.UNSIGNED_BYTE, out);
        row.values['colortex' + idx] = Array.from(out).map((v) => (b.info.float ? v : v / 255));
      }
      report.probes.push(row);
    }
    gl.bindFramebuffer(gl.FRAMEBUFFER, null);
  }
  report.images.final = imageOf(screen.tex, W, H, formatInfo(gl, 'RGBA8'), false);
  report.stats.final = statsOf(screen.tex, W, H, formatInfo(gl, 'RGBA8'));
  for (const idx of Object.keys(byIndex)) {
    const b = byIndex[idx];
    if (b.implicit) continue;
    const signed = /SNORM/.test(b.plan.requested || '');
    report.images['colortex' + idx] = imageOf(b.main, b.w, b.h, b.info, signed);
    report.stats['colortex' + idx] = statsOf(b.main, b.w, b.h, b.info);
  }
  report.time.total = Math.round(performance.now() - t0);
  drain('end');
  return report;
}

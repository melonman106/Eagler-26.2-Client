// VBV shader pack, the game's side: takes the terrain the game has ready to draw for this frame (as a table of buffer handles and
// offsets), draws it through the pack's runtime (runtime.js) in the order a shader pack expects, and puts the result into the
// game's own main render target, with the depth converted to the game's depth, so that what the game draws afterwards (entities,
// particles, the hand, the interface) sits correctly in front of or behind the pack's picture.
//
// The runtime does not know where its geometry comes from; this file is the one place that knows the game's chunk vertex format
// and its projection. It is loaded by the game and by the test harness (VBV/test/shaderpack_runner/runner.js, "--game"), which
// builds such a table from the synthetic world, so what the tests run is what the game runs.
//
// Load order: math.js, expr.js, runtime.js, game.js. Exports globalThis.VbvPack.createGame(runtime, options) and
// VbvPack.reversedProjection(fovDegrees, aspect, near, far).
(function () {
'use strict';
const { M } = globalThis.VbvPack;

/** The game's chunk vertex: position 3 floats, colour 4 bytes, texture coordinates 2 floats, light 2 shorts (0..240): 28 bytes. */
const VERTEX_STRIDE = 28;
const LAYER = { SOLID: 0, CUTOUT: 1, TRANSLUCENT: 2 };
const INTS = 8, FLOATS = 4;

/**
 * The draw table of a frame (the game builds it once per frame):
 *   { count, vbos: [WebGLBuffer], ibos: [WebGLBuffer], ints: Int32Array(count * 8), floats: Float32Array(count * 4) }
 * ints of draw i (at i * 8): 0 index of its vertex buffer in vbos, 1 index of its index buffer in ibos, 2 number of indices,
 *   3 the vertex (not the byte) at which this draw's vertices start in the vertex buffer, 4 byte offset of its first index in the
 *   index buffer, 5 index type (0 unsigned short, 1 unsigned int), 6 layer (0 solid, 1 cutout, 2 translucent), 7 spare.
 * floats of draw i (at i * 4): 0..2 the position of the section's origin minus the camera position, 3 spare.
 * Vertex positions are relative to that origin, so the model view of a draw is the camera's rotation times a translation by it.
 * Optionally table.shadowFrom: the draws before it are the ones to draw into the picture (what the game has in view); the draws from
 * it on are only for the shadow maps (every section the game has built within the pack's shadow distance, in view or not). Without
 * it every draw is a picture draw and there are no shadow draws.
 */

/** The game's projection has near and far the other way round (depth 1 at the near plane): the same matrix with the two swapped. */
function reversedProjection(fovDegrees, aspect, near, far) {
  return M.perspective((fovDegrees * Math.PI) / 180, aspect, far, near);
}

const COMPOSE_VS = `#version 300 es
out vec2 vUv;
void main() {
  vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
  vUv = p;
  gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}`;
// Colour from the pack's picture (or any other texture, for a debug view), depth from the pack's depth turned into the game's.
// Where the pack drew nothing (depth 1) the game's own picture is left alone, unless the whole picture is wanted.
const COMPOSE_FS = `#version 300 es
precision highp float;
precision highp sampler2D;
uniform sampler2D uColor;
uniform sampler2D uDepth;
uniform mat4 uPackProjInv;
uniform mat4 uGameProj;
uniform int uMode;      // 0 colour, 1 depth picture, 2 the depth texture as it is (the shadow map's)
uniform int uShowAll;   // 1: also where the pack drew nothing
in vec2 vUv;
out vec4 fragColor;
void main() {
  float d = texture(uDepth, vUv).r;
  if (uShowAll == 0 && d >= 1.0) discard;
  if (uMode == 2) { fragColor = vec4(vec3(d), 1.0); gl_FragDepth = 0.0; return; }
  vec4 ndc = vec4(vUv * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
  vec4 v = uPackProjInv * ndc;
  v /= v.w;
  vec4 c = uGameProj * vec4(v.xyz, 1.0);
  gl_FragDepth = clamp((c.z / c.w) * 0.5 + 0.5, 0.0, 1.0);
  if (uMode == 1) fragColor = vec4(vec3(exp(-(-v.z) / 48.0)), 1.0);
  else fragColor = vec4(texture(uColor, vUv).rgb, 1.0);
}`;

function createGame(rt, optsIn) {
  const gl = rt.gl;
  const opts = Object.assign({ alphaRefCutout: 0.5, alphaRefTranslucent: 0.1, compileBudgetMs: 8, shadows: true }, optsIn || {});
  const status = { problems: [], draws: 0, shadowDraws: 0, frames: 0, lastMs: 0, ready: false };
  const problem = (s) => { if (!status.problems.includes(s)) status.problems.push(s); };

  // ---------------------------------------------------------------- the terrain
  const vao = gl.createVertexArray();
  gl.bindVertexArray(vao);
  for (const loc of [0, 1, 3, 4]) gl.enableVertexAttribArray(loc);
  gl.bindVertexArray(null);
  const noVao = gl.createVertexArray();

  /** One item per layer: the runtime calls draw() once, and it draws every section of the layer among the draws from..to of the table. */
  function layerItem(table, layer, view, from, to) {
    const first = from === undefined ? 0 : from;
    const last = to === undefined ? table.count : to;
    const item = {
      draws: 0, vertices: 0,
      draw(ctx) {
        const ints = table.ints, floats = table.floats;
        let n = 0, verts = 0, vboNow = -1, iboNow = -1;
        gl.bindVertexArray(vao);
        for (let i = first; i < last; i++) {
          const o = i * INTS;
          if (ints[o + 6] !== layer) continue;
          const f = i * FLOATS;
          ctx.setModelView(M.mul(view, M.translate(floats[f], floats[f + 1], floats[f + 2])));
          if (ints[o] !== vboNow) { vboNow = ints[o]; gl.bindBuffer(gl.ARRAY_BUFFER, table.vbos[vboNow]); }
          if (ints[o + 1] !== iboNow) { iboNow = ints[o + 1]; gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, table.ibos[iboNow]); }
          // no base-vertex draw in WebGL 2: the vertex pointers start at the section's own first vertex instead
          const base = ints[o + 3] * VERTEX_STRIDE;
          gl.vertexAttribPointer(0, 3, gl.FLOAT, false, VERTEX_STRIDE, base);
          gl.vertexAttribPointer(1, 4, gl.UNSIGNED_BYTE, true, VERTEX_STRIDE, base + 12);
          gl.vertexAttribPointer(3, 2, gl.FLOAT, false, VERTEX_STRIDE, base + 16);
          gl.vertexAttribPointer(4, 2, gl.SHORT, false, VERTEX_STRIDE, base + 24);
          gl.drawElements(gl.TRIANGLES, ints[o + 2], ints[o + 5] === 1 ? gl.UNSIGNED_INT : gl.UNSIGNED_SHORT, ints[o + 4]);
          n++;
          verts += ints[o + 2];
        }
        item.draws = n;
        item.vertices = verts;
      },
    };
    return item;
  }

  // ---------------------------------------------------------------- composing into the game's target
  const nearest = gl.createSampler();
  for (const [k, v] of [[gl.TEXTURE_MIN_FILTER, gl.NEAREST], [gl.TEXTURE_MAG_FILTER, gl.NEAREST], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE],
    [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE], [gl.TEXTURE_COMPARE_MODE, gl.NONE]]) gl.samplerParameteri(nearest, k, v);
  let compose = null;
  function composeProgram() {
    if (compose) return compose;
    const vs = gl.createShader(gl.VERTEX_SHADER);
    gl.shaderSource(vs, COMPOSE_VS);
    gl.compileShader(vs);
    const fs = gl.createShader(gl.FRAGMENT_SHADER);
    gl.shaderSource(fs, COMPOSE_FS);
    gl.compileShader(fs);
    const prog = gl.createProgram();
    gl.attachShader(prog, vs);
    gl.attachShader(prog, fs);
    gl.linkProgram(prog);
    if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) {
      problem('the compose program does not build: ' + (gl.getShaderInfoLog(vs) || '') + (gl.getShaderInfoLog(fs) || '') + (gl.getProgramInfoLog(prog) || ''));
      compose = { ok: false };
      return compose;
    }
    compose = { ok: true, prog, u: {} };
    for (const n of ['uColor', 'uDepth', 'uPackProjInv', 'uGameProj', 'uMode', 'uShowAll']) compose.u[n] = gl.getUniformLocation(prog, n);
    return compose;
  }
  /** debug: 'final' (default), 'colortexN' for a colour buffer, 'depth' for a picture of the depth. */
  function composeInto(frame, debug) {
    const c = composeProgram();
    if (!c.ok) return false;
    const W = rt.width, H = rt.height;
    const target = frame.target || {};
    gl.bindFramebuffer(gl.FRAMEBUFFER, target.fbo || null);
    gl.drawBuffers(target.fbo ? [gl.COLOR_ATTACHMENT0] : [gl.BACK]);
    gl.viewport(0, 0, W, H);
    gl.disable(gl.SCISSOR_TEST);
    gl.disable(gl.CULL_FACE);
    gl.disable(gl.BLEND);
    gl.disable(gl.STENCIL_TEST);
    gl.colorMask(true, true, true, true);
    gl.enable(gl.DEPTH_TEST);
    gl.depthFunc(gl.ALWAYS); // a depth write needs the test on; the pack's picture replaces what is there
    gl.depthMask(true);
    gl.useProgram(c.prog);
    let colorTex = rt.screen.tex;
    let mode = 0;
    let depthTex = rt.depth[1].tex;
    const m = /^colortex(\d+)$/.exec(debug || '');
    if (m && rt.buffer(+m[1])) colorTex = rt.buffer(+m[1]).main;
    if (debug === 'depth') mode = 1;
    const sm = /^shadowcolor([01])$/.exec(debug || '');
    if (sm) colorTex = rt.shadow.color[+sm[1]].tex;
    if (debug === 'shadowdepth') { mode = 2; depthTex = rt.shadow.depth0.tex; }
    gl.activeTexture(gl.TEXTURE0);
    gl.bindTexture(gl.TEXTURE_2D, colorTex);
    gl.bindSampler(0, nearest);
    gl.activeTexture(gl.TEXTURE1);
    gl.bindTexture(gl.TEXTURE_2D, depthTex);
    gl.bindSampler(1, nearest);
    gl.uniform1i(c.u.uColor, 0);
    gl.uniform1i(c.u.uDepth, 1);
    gl.uniformMatrix4fv(c.u.uPackProjInv, false, new Float32Array(rt.state.invProj));
    gl.uniformMatrix4fv(c.u.uGameProj, false, new Float32Array(frame.gameProj));
    gl.uniform1i(c.u.uMode, mode);
    gl.uniform1i(c.u.uShowAll, debug && debug !== 'final' ? 1 : 0);
    gl.bindVertexArray(noVao);
    gl.drawArrays(gl.TRIANGLES, 0, 3);
    gl.bindVertexArray(null);
    gl.bindSampler(0, null);
    gl.bindSampler(1, null);
    gl.activeTexture(gl.TEXTURE0);
    return true;
  }

  // ---------------------------------------------------------------- a frame
  /**
   * frame: what rt.setFrame takes (cameraPos, view, fov, near, far, worldTime, rain, thunder, wetness, skyColor, fogColor,
   * eyeBrightness, atlas, atlasSize, tileSize, atlasMip, lightmap, frame, dt) and
   *   width, height     the size of the game's main target (the pack's buffers follow it)
   *   gameProj          the game's projection matrix (16 numbers, column-major, depth reversed)
   *   target            { fbo } the framebuffer to put the picture in (null: the canvas)
   *   debug             optional: 'colortexN', 'depth', 'shadowcolor0'/'shadowcolor1' or 'shadowdepth' instead of the pack's final picture
   * Returns {ran, reason?, left?, draws, shadowDraws, ms}; ran is false while the programs are still compiling, or when there is no terrain.
   */
  function render(frame, table) {
    const t0 = performance.now();
    const mainEnd = table && table.shadowFrom !== undefined ? Math.min(table.shadowFrom, table.count) : (table ? table.count : 0);
    if (!table || mainEnd === 0) return { ran: false, reason: 'no terrain', draws: 0, ms: 0 };
    const left = rt.compileStep(opts.compileBudgetMs);
    if (left > 0) return { ran: false, reason: 'compiling', left, draws: 0, ms: Math.round(performance.now() - t0) };
    status.ready = true;
    if (frame.width !== rt.width || frame.height !== rt.height) rt.resize(frame.width, frame.height);
    rt.beginFrame(frame);
    // The shadow maps first: every section the game has built within the shadow distance, not only the ones in view (a mountain behind
    // the player still shades what is in front of them). Without such draws, or without a shadow program, nothing is in shadow.
    let shadowDraws = 0;
    if (opts.shadows && rt.hasShadowPass() && table.count > mainEnd) {
      const shadowItem = (layer, ref) => {
        const item = layerItem(table, layer, rt.state.shadowView, mainEnd, table.count);
        item.alphaRef = ref;
        return item;
      };
      const solid = shadowItem(LAYER.SOLID, 0), cutout = shadowItem(LAYER.CUTOUT, opts.alphaRefCutout), water = shadowItem(LAYER.TRANSLUCENT, opts.alphaRefTranslucent);
      if (!rt.drawShadow([solid, cutout], [water], 'terrain (sections in shadow range)')) problem('the shadow pass did not run');
      shadowDraws = solid.draws + cutout.draws + water.draws;
    } else rt.clearShadow();
    rt.runPrepare();
    const view = rt.state.view;
    let draws = 0;
    const geo = (name, layer, o) => {
      const item = layerItem(table, layer, view, 0, mainEnd);
      const ran = rt.drawGeometry(name, [item], Object.assign({ depthTest: true, depthWrite: true }, o));
      if (!ran) problem(name + ' did not run');
      draws += item.draws;
    };
    geo('gbuffers_terrain', LAYER.SOLID, { label: 'terrain (solid)', alphaRef: 0 });
    geo('gbuffers_terrain', LAYER.CUTOUT, { label: 'terrain (cutout)', alphaRef: opts.alphaRefCutout });
    rt.copyDepth(0, 1);
    geo('gbuffers_water', LAYER.TRANSLUCENT, { label: 'terrain (translucent)', alphaRef: opts.alphaRefTranslucent, blend: ['SRC_ALPHA', 'ONE_MINUS_SRC_ALPHA', 'ONE', 'ONE_MINUS_SRC_ALPHA'] });
    rt.copyDepth(1, 2); // no hand yet: depthtex2 equals depthtex1
    rt.runPost();
    const ok = composeInto(frame, frame.debug);
    status.frames++;
    status.draws = draws;
    status.shadowDraws = shadowDraws;
    status.lastMs = Math.round(performance.now() - t0);
    return { ran: ok, reason: ok ? undefined : 'compose failed', draws, shadowDraws, ms: status.lastMs };
  }

  return { render, status, layerItem, composeInto, runtime: rt, LAYER };
}

const ns = (globalThis.VbvPack = globalThis.VbvPack || {});
ns.createGame = createGame;
ns.reversedProjection = reversedProjection;
ns.GAME_VERTEX_STRIDE = VERTEX_STRIDE;
})();

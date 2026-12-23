// VBV shader pack, the game's side: takes the terrain the game has ready to draw for this frame (as a table of buffer handles and
// offsets), draws it through the pack's runtime (runtime.js) in the order a shader pack expects, and puts the result into the
// game's own main render target, with the depth converted to the game's depth, so that what the game draws afterwards (entities,
// particles, the hand, the interface) sits correctly in front of or behind the pack's picture.
//
// The sky (S6a): a pack's sky is a program (gbuffers_skybasic) the game draws over a dome around the camera before anything else;
// Complementary and most others work the colour out from the view direction of each pixel. So when the pack has such a program
// this draws a dome through it (a sphere around the camera, no depth write) and then the pack's picture replaces the whole
// picture, not only where terrain is: the game's own sky is not used. The sun and moon quads, the stars and the clouds of the game
// are not drawn through the pack (a pack that draws its own stars and sun in the sky program does not need them).
//
// The normals (S7a): the game's chunk vertex has no normal, so every face of the terrain would be told it points straight up. Before
// the passes, a small pre-pass works each quad's normal out from its four corners (a vertex shader, transform feedback, no pixels) into
// a scratch buffer with one 4-byte normal per vertex, and the terrain draws read it as the pack's normal attribute.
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

// The normal of a quad from its corners, one instance per quad: the four corners of instance q are the vertices 4q..4q+3 (the
// attribute pointers of the four corners are the same buffer 28 bytes apart, one quad, 112 bytes, per instance). The game's quads
// run counter-clockwise seen from outside, so the cross product of the diagonals points out. Output: the same signed byte normal for
// the four vertices (x, y, z, 0), 16 bytes per quad, which is one 4-byte normal per vertex in vertex order.
const NORMAL_VS = `#version 300 es
layout(location = 0) in vec3 c0;
layout(location = 1) in vec3 c1;
layout(location = 2) in vec3 c2;
layout(location = 3) in vec3 c3;
flat out uvec4 vN;
void main() {
  vec3 n = cross(c2 - c0, c3 - c1);
  float l = length(n);
  n = l > 1e-12 ? n / l : vec3(0.0, 1.0, 0.0);
  ivec3 q = ivec3(round(n * 127.0));
  uint w = uint(q.x & 255) | (uint(q.y & 255) << 8) | (uint(q.z & 255) << 16);
  vN = uvec4(w);
  gl_Position = vec4(0.0, 0.0, 0.0, 1.0);
}`;
const NORMAL_FS = `#version 300 es
precision mediump float;
out vec4 o;
void main() { o = vec4(0.0); }`;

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
  gl_FragDepth = d >= 1.0 ? 0.0 : clamp((c.z / c.w) * 0.5 + 0.5, 0.0, 1.0); // where nothing was drawn: the game's far plane, as its own clear
  if (uMode == 1) fragColor = vec4(vec3(exp(-(-v.z) / 48.0)), 1.0);
  else fragColor = vec4(texture(uColor, vUv).rgb, 1.0);
}`;

function createGame(rt, optsIn) {
  const gl = rt.gl;
  const opts = Object.assign({ alphaRefCutout: 0.5, alphaRefTranslucent: 0.1, compileBudgetMs: 8, shadows: true, sky: true, normals: true }, optsIn || {});
  const status = { problems: [], draws: 0, shadowDraws: 0, sky: false, normals: false, frames: 0, lastMs: 0, ready: false };
  const problem = (s) => { if (!status.problems.includes(s)) status.problems.push(s); };

  // ---------------------------------------------------------------- the terrain
  const vao = gl.createVertexArray();
  gl.bindVertexArray(vao);
  for (const loc of [0, 1, 3, 4]) gl.enableVertexAttribArray(loc);
  gl.bindVertexArray(null);
  const noVao = gl.createVertexArray();
  // Normal matrices of the frame's two camera views, reused for every section draw (see runtime setSectionModelView).
  const mainViewNormal = new Float64Array(9);
  const shadowViewNormal = new Float64Array(9);

  /** One item per layer: the runtime calls draw() once, and it draws every section of the layer among the draws from..to of the table.
   *  An optional out object lets the game reuse the item and its matrix across frames. */
  function layerItem(table, layer, view, from, to, out, viewInv, viewNormal) {
    const first = from === undefined ? 0 : from;
    const last = to === undefined ? table.count : to;
    let item = out;
    if (!item) {
      item = {
        draws: 0, vertices: 0, table: null, layer: 0, view: null, first: 0, last: 0, mv: new Float64Array(16),
        viewInv: null, viewNormal: null,
        draw(ctx) {
          const table = item.table, layer = item.layer, view = item.view, first = item.first, last = item.last, mv = item.mv;
          const viewInv = item.viewInv, viewNormal = item.viewNormal;
          const section = !!(viewInv && viewNormal && ctx.setSectionModelView);
          const ints = table.ints, floats = table.floats;
          let n = 0, verts = 0, vboNow = -1, iboNow = -1, normalsNow = false;
          gl.bindVertexArray(vao);
          for (let i = first; i < last; i++) {
            const o = i * INTS;
            if (ints[o + 6] !== layer) continue;
            const f = i * FLOATS;
            if (section) ctx.setSectionModelView(view, viewInv, viewNormal, floats[f], floats[f + 1], floats[f + 2]);
            else {
              M.setTranslateMul(mv, view, floats[f], floats[f + 1], floats[f + 2]);
              ctx.setModelView(mv);
            }
            if (ints[o] !== vboNow) { vboNow = ints[o]; gl.bindBuffer(gl.ARRAY_BUFFER, table.vbos[vboNow]); }
            if (ints[o + 1] !== iboNow) { iboNow = ints[o + 1]; gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, table.ibos[iboNow]); }
            // no base-vertex draw in WebGL 2: the vertex pointers start at the section's own first vertex instead
            const base = ints[o + 3] * VERTEX_STRIDE;
            gl.vertexAttribPointer(0, 3, gl.FLOAT, false, VERTEX_STRIDE, base);
            gl.vertexAttribPointer(1, 4, gl.UNSIGNED_BYTE, true, VERTEX_STRIDE, base + 12);
            gl.vertexAttribPointer(3, 2, gl.FLOAT, false, VERTEX_STRIDE, base + 16);
            gl.vertexAttribPointer(4, 2, gl.SHORT, false, VERTEX_STRIDE, base + 24);
            // the normal comes from the scratch buffer of the pre-pass (only for the draws it covered); otherwise the runtime's constant
            const nOff = normals.off && i < normals.end ? normals.off[i] : -1;
            if (nOff >= 0) {
              gl.bindBuffer(gl.ARRAY_BUFFER, normals.buf);
              gl.vertexAttribPointer(2, 3, gl.BYTE, true, 4, nOff);
              if (!normalsNow) { gl.enableVertexAttribArray(2); normalsNow = true; }
              vboNow = -1; // the array buffer binding is the scratch buffer now
            } else if (normalsNow) { gl.disableVertexAttribArray(2); normalsNow = false; }
            gl.drawElements(gl.TRIANGLES, ints[o + 2], ints[o + 5] === 1 ? gl.UNSIGNED_INT : gl.UNSIGNED_SHORT, ints[o + 4]);
            n++;
            verts += ints[o + 2];
          }
          if (normalsNow) gl.disableVertexAttribArray(2);
          item.draws = n;
          item.vertices = verts;
        },
      };
    }
    item.table = table; item.layer = layer; item.view = view; item.first = first; item.last = last; item.draws = 0; item.vertices = 0;
    item.viewInv = viewInv || null; item.viewNormal = viewNormal || null;
    item.alphaRef = undefined;
    return item;
  }

  // ---------------------------------------------------------------- the normals
  /** What the draws of this frame read: the scratch buffer, and for each draw of the table the byte offset of its normals (-1: none). */
  const normals = { buf: null, size: 0, off: null, offBuf: null, end: 0, broken: false };
  let normalProg = null;
  function normalProgram() {
    if (normalProg) return normalProg;
    const vs = gl.createShader(gl.VERTEX_SHADER);
    gl.shaderSource(vs, NORMAL_VS);
    gl.compileShader(vs);
    const fs = gl.createShader(gl.FRAGMENT_SHADER);
    gl.shaderSource(fs, NORMAL_FS);
    gl.compileShader(fs);
    const prog = gl.createProgram();
    gl.attachShader(prog, vs);
    gl.attachShader(prog, fs);
    gl.transformFeedbackVaryings(prog, ['vN'], gl.INTERLEAVED_ATTRIBS);
    gl.linkProgram(prog);
    if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) {
      problem('the normals program does not build: ' + (gl.getShaderInfoLog(vs) || '') + (gl.getShaderInfoLog(fs) || '') + (gl.getProgramInfoLog(prog) || ''));
      normalProg = { ok: false };
      return normalProg;
    }
    const tfVao = gl.createVertexArray();
    gl.bindVertexArray(tfVao);
    for (let k = 0; k < 4; k++) { gl.enableVertexAttribArray(k); gl.vertexAttribDivisor(k, 1); }
    gl.bindVertexArray(null);
    normalProg = { ok: true, prog, vao: tfVao, tf: gl.createTransformFeedback() };
    return normalProg;
  }
  /**
   * Works out the normals of the draws from..to of the table into the scratch buffer. A draw of n indices is n / 6 quads (the game's
   * chunk meshes are quads with six indices each); the quad's vertices are in vertex order from the draw's first vertex. Returns false
   * (and leaves no normals, the runtime's constant up) when the pass could not run or the context reported an error.
   */
  function buildNormals(table, from, to) {
    normals.off = null;
    normals.end = 0;
    const np = normalProgram();
    if (!np.ok) return false;
    const ints = table.ints;
    let off = normals.offBuf;
    if (!off || off.length < to) off = normals.offBuf = new Int32Array(Math.max(to, 64, off ? off.length * 2 : 0));
    let total = 0;
    for (let i = from; i < to; i++) {
      const quads = Math.floor(ints[i * INTS + 2] / 6);
      off[i] = quads > 0 ? total : -1;
      total += quads * 16;
    }
    if (total === 0) return false;
    while (gl.getError() !== gl.NO_ERROR) { /* errors of the game's own, not ours */ }
    if (!normals.buf) normals.buf = gl.createBuffer();
    if (total > normals.size) {
      normals.size = Math.max(total, normals.size * 2, 1 << 16);
      gl.bindBuffer(gl.COPY_WRITE_BUFFER, normals.buf);
      gl.bufferData(gl.COPY_WRITE_BUFFER, normals.size, gl.DYNAMIC_COPY);
      gl.bindBuffer(gl.COPY_WRITE_BUFFER, null);
    }
    gl.useProgram(np.prog);
    gl.bindVertexArray(np.vao);
    gl.bindTransformFeedback(gl.TRANSFORM_FEEDBACK, np.tf);
    gl.enable(gl.RASTERIZER_DISCARD);
    let vboNow = -1;
    for (let i = from; i < to; i++) {
      if (off[i] < 0) continue;
      const o = i * INTS;
      const quads = Math.floor(ints[o + 2] / 6);
      if (ints[o] !== vboNow) { vboNow = ints[o]; gl.bindBuffer(gl.ARRAY_BUFFER, table.vbos[vboNow]); }
      const base = ints[o + 3] * VERTEX_STRIDE;
      for (let k = 0; k < 4; k++) gl.vertexAttribPointer(k, 3, gl.FLOAT, false, VERTEX_STRIDE * 4, base + VERTEX_STRIDE * k);
      gl.bindBufferRange(gl.TRANSFORM_FEEDBACK_BUFFER, 0, normals.buf, off[i], quads * 16);
      gl.beginTransformFeedback(gl.POINTS);
      gl.drawArraysInstanced(gl.POINTS, 0, 1, quads);
      gl.endTransformFeedback();
    }
    gl.bindBufferBase(gl.TRANSFORM_FEEDBACK_BUFFER, 0, null);
    gl.bindTransformFeedback(gl.TRANSFORM_FEEDBACK, null);
    gl.disable(gl.RASTERIZER_DISCARD);
    gl.bindVertexArray(null);
    const err = gl.getError();
    if (err !== gl.NO_ERROR) {
      // whatever went wrong (a vertex range the buffer does not have, a driver without transform feedback), the pack goes on with the
      // constant normal and the pass is not tried again
      normals.broken = true;
      problem('the normals pass failed (GL error ' + err + '): the terrain keeps a constant normal');
      return false;
    }
    normals.off = off;
    normals.end = to;
    return true;
  }

  // ---------------------------------------------------------------- the sky
  /** A sphere of radius 1 around the origin, 32 segments by 16 rings, as positions only (the pack's sky program wants nothing else:
   *  the colour is a constant attribute, the normal and the texture coordinates are the runtime's defaults). Made on first use. */
  let sky = null;
  function skyMesh() {
    if (sky) return sky;
    const SEG = 32, RING = 16;
    const pos = new Float32Array((RING + 1) * (SEG + 1) * 3);
    let p = 0;
    for (let r = 0; r <= RING; r++) {
      const lat = Math.PI / 2 - (r / RING) * Math.PI;
      for (let s = 0; s <= SEG; s++) {
        const lon = (s / SEG) * Math.PI * 2;
        pos[p++] = Math.cos(lat) * Math.cos(lon);
        pos[p++] = Math.sin(lat);
        pos[p++] = Math.cos(lat) * Math.sin(lon);
      }
    }
    const idx = new Uint16Array(RING * SEG * 6);
    let q = 0;
    for (let r = 0; r < RING; r++) {
      for (let s = 0; s < SEG; s++) {
        const a = r * (SEG + 1) + s, b = a + SEG + 1;
        idx[q++] = a; idx[q++] = b; idx[q++] = a + 1;
        idx[q++] = a + 1; idx[q++] = b; idx[q++] = b + 1;
      }
    }
    const vbo = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, vbo);
    gl.bufferData(gl.ARRAY_BUFFER, pos, gl.STATIC_DRAW);
    const ibo = gl.createBuffer();
    const skyVao = gl.createVertexArray();
    gl.bindVertexArray(skyVao);
    gl.bindBuffer(gl.ARRAY_BUFFER, vbo);
    gl.enableVertexAttribArray(0);
    gl.vertexAttribPointer(0, 3, gl.FLOAT, false, 12, 0);
    gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, ibo);
    gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, idx, gl.STATIC_DRAW);
    gl.bindVertexArray(null);
    sky = { vao: skyVao, count: idx.length };
    return sky;
  }
  /** The sky as an item for rt.drawGeometry: the dome follows the camera's turning, not its position, and sits well inside the far plane. */
  const skyItemState = { mesh: null, view: null, radius: 16, color: [0, 0, 0], mv: new Float64Array(16) };
  const skyItemObject = {
    draws: 1, vertices: 0,
    draw(ctx) {
      const st = skyItemState;
      gl.bindVertexArray(st.mesh.vao);
      gl.vertexAttrib4f(1, st.color[0], st.color[1], st.color[2], 1);
      const v = st.view, mv = st.mv, r = st.radius;
      for (let c = 0; c < 3; c++) for (let row = 0; row < 4; row++) mv[c * 4 + row] = v[c * 4 + row] * r;
      mv[12] = v[12]; mv[13] = v[13]; mv[14] = v[14]; mv[15] = v[15];
      ctx.setModelView(mv);
      gl.drawElements(gl.TRIANGLES, st.mesh.count, gl.UNSIGNED_SHORT, 0);
    },
  };
  function skyItem(view, far, color) {
    const mesh = skyMesh();
    skyItemState.mesh = mesh;
    skyItemState.view = view;
    skyItemState.radius = Math.max(8, far * 0.8);
    skyItemState.color[0] = color[0]; skyItemState.color[1] = color[1]; skyItemState.color[2] = color[2];
    skyItemObject.vertices = mesh.count;
    return skyItemObject;
  }

  // ---------------------------------------------------------------- composing into the game's target
  const nearest = gl.createSampler();
  for (const [k, v] of [[gl.TEXTURE_MIN_FILTER, gl.NEAREST], [gl.TEXTURE_MAG_FILTER, gl.NEAREST], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE],
    [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE], [gl.TEXTURE_COMPARE_MODE, gl.NONE]]) gl.samplerParameteri(nearest, k, v);
  let compose = null;
  const composeMats = { inv: new Float32Array(16), game: new Float32Array(16) };
  const COMPOSE_DB_OFFSCREEN = [gl.COLOR_ATTACHMENT0];
  const COMPOSE_DB_SCREEN = [gl.BACK];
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
  function composeInto(frame, debug, showAll) {
    const c = composeProgram();
    if (!c.ok) return false;
    const W = rt.width, H = rt.height;
    const target = frame.target || {};
    gl.bindFramebuffer(gl.FRAMEBUFFER, target.fbo || null);
    gl.drawBuffers(target.fbo ? COMPOSE_DB_OFFSCREEN : COMPOSE_DB_SCREEN);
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
    const inv = composeMats.inv, game = composeMats.game;
    inv.set(rt.state.invProj);
    game.set(frame.gameProj);
    gl.uniformMatrix4fv(c.u.uPackProjInv, false, inv);
    gl.uniformMatrix4fv(c.u.uGameProj, false, game);
    gl.uniform1i(c.u.uMode, mode);
    gl.uniform1i(c.u.uShowAll, showAll || (debug && debug !== 'final') ? 1 : 0);
    gl.bindVertexArray(noVao);
    gl.drawArrays(gl.TRIANGLES, 0, 3);
    gl.bindVertexArray(null);
    gl.bindSampler(0, null);
    gl.bindSampler(1, null);
    gl.activeTexture(gl.TEXTURE0);
    return true;
  }

  // One layer item per layer and pass kind, reused every frame so the render makes no new item or matrix objects.
  const mainLayerItems = [null, null, null];
  const shadowLayerItems = [null, null, null];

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
    // count the draws of every layer once, so an empty layer does not set up and run a pass with nothing in it
    const ints = table.ints;
    const mainCounts = [0, 0, 0], shadowCounts = [0, 0, 0];
    for (let i = 0; i < mainEnd; i++) { const l = ints[i * INTS + 6]; if (l >= 0 && l < 3) mainCounts[l]++; }
    for (let i = mainEnd; i < table.count; i++) { const l = ints[i * INTS + 6]; if (l >= 0 && l < 3) shadowCounts[l]++; }
    status.ready = true;
    if (frame.width !== rt.width || frame.height !== rt.height) rt.resize(frame.width, frame.height);
    rt.beginFrame(frame);
    // The normals of the picture's terrain, for the programs that read them (the draws for the shadow maps keep the constant)
    status.normals = false;
    normals.off = null;
    if (frame.normals !== false && opts.normals && !normals.broken && rt.usesAttribute('vbv_Normal')) status.normals = buildNormals(table, 0, mainEnd);
    // The shadow maps first: every section the game has built within the shadow distance, not only the ones in view (a mountain behind
    // the player still shades what is in front of them). Without such draws, or without a shadow program, nothing is in shadow.
    let shadowDraws = 0;
    if (opts.shadows && rt.hasShadowPass() && shadowCounts[0] + shadowCounts[1] + shadowCounts[2] > 0) {
      const sv = rt.state.shadowView, siv = rt.state.invShadowView;
      const shadowAffine = !!(sv && siv && M.isAffine(sv) && M.isAffine(siv));
      if (shadowAffine) M.normalMatrixInto(sv, shadowViewNormal);
      const shadowItem = (layer, ref) => {
        const item = layerItem(table, layer, sv, mainEnd, table.count, shadowLayerItems[layer],
          shadowAffine ? siv : null, shadowAffine ? shadowViewNormal : null);
        item.alphaRef = ref;
        return item;
      };
      const solid = shadowCounts[LAYER.SOLID] ? shadowItem(LAYER.SOLID, 0) : null;
      const cutout = shadowCounts[LAYER.CUTOUT] ? shadowItem(LAYER.CUTOUT, opts.alphaRefCutout) : null;
      const water = shadowCounts[LAYER.TRANSLUCENT] ? shadowItem(LAYER.TRANSLUCENT, opts.alphaRefTranslucent) : null;
      const opaque = [];
      if (solid) opaque.push(solid);
      if (cutout) opaque.push(cutout);
      const translucent = water ? [water] : [];
      if (!rt.drawShadow(opaque, translucent, 'terrain (sections in shadow range)')) problem('the shadow pass did not run');
      shadowDraws = (solid ? solid.draws : 0) + (cutout ? cutout.draws : 0) + (water ? water.draws : 0);
    } else rt.clearShadow();
    rt.runPrepare();
    const view = rt.state.view, viewInv = rt.state.invView;
    const viewAffine = !!(view && viewInv && M.isAffine(view) && M.isAffine(viewInv));
    if (viewAffine) M.normalMatrixInto(view, mainViewNormal);
    // the pack's own sky, behind everything: only when the pack has a sky program (its own or the basic one it falls back to) and
    // the game says so; without one the game's sky stays where the pack draws no terrain
    status.sky = false;
    if (frame.sky !== false && opts.sky && rt.hasGeometry('gbuffers_skybasic')) {
      const sc = frame.skyColor || rt.state.skyColor || [0.47, 0.65, 1.0];
      status.sky = rt.drawGeometry('gbuffers_skybasic', [skyItem(view, rt.state.far, sc)], { depthTest: false, depthWrite: false, cull: false, label: 'sky dome', alphaRef: 0 });
      if (!status.sky) problem('gbuffers_skybasic did not run');
    }
    let draws = 0;
    const geo = (name, layer, o) => {
      if (mainCounts[layer] === 0) return;
      const item = layerItem(table, layer, view, 0, mainEnd, mainLayerItems[layer],
        viewAffine ? viewInv : null, viewAffine ? mainViewNormal : null);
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
    const ok = composeInto(frame, frame.debug, status.sky);
    // The game runs with per-pass error checks off for speed: look once at the end of the frame instead.
    const glErrs = rt.drain ? rt.drain('frame') : [];
    if (glErrs.length) problem('GL error in the frame: ' + glErrs.join(', '));
    status.frames++;
    status.draws = draws;
    status.shadowDraws = shadowDraws;
    status.lastMs = Math.round(performance.now() - t0);
    return { ran: ok, reason: ok ? undefined : 'compose failed', draws, shadowDraws, sky: status.sky, normals: status.normals, ms: status.lastMs };
  }

  return { render, status, layerItem, composeInto, runtime: rt, LAYER, normals };
}

const ns = (globalThis.VbvPack = globalThis.VbvPack || {});
ns.createGame = createGame;
ns.reversedProjection = reversedProjection;
ns.GAME_VERTEX_STRIDE = VERTEX_STRIDE;
})();

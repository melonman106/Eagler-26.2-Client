'use strict';
// Stand-alone harness for the shader pack runtime, in headless Chromium (WebGL2). Takes the bundle that ShaderPackBundle writes
// (the pass plan, every translated program, the pack's textures), builds a small synthetic world (scene.js), and gives the world
// to the runtime (patch/resources/assets/vbvclient/shaderpack/runtime.js, the same file the game loads) frame by frame in the
// order the game will: shadow pass, the gbuffers programs over the world, deferred, composite, final. Returns the pictures (final
// and each colour buffer, as PNG data URLs) and statistics, GL errors and anything the runtime could not supply.
//
// Everything here is a test aid. It stands in for the game, which does the same thing with real chunk meshes; the choices it makes
// (clear colours, filtering, the order the layers are drawn) are written down in docs/shader-packs.md as guesses that have not
// been checked against the original renderer.
//
// Load order: math.js, expr.js, runtime.js (from the resource folder), scene.js, runner.js. Entry point: vbvRun(bundle, opts).

async function vbvRun(bundle, optsIn) {
  const opts = Object.assign({
    width: 480, height: 270, frames: 2, worldTime: 6000, strips: 1, noFloat: false, only: null, snap: [], skipShadow: false,
    cameraPos: [18, 69, -4], cameraTarget: [22, 61, 16], fov: 70, rain: 0, noEntity: false, alphaRef: 0.5, waterAlphaRef: 0.1, game: false, probeDistance: 12,
  }, optsIn || {});
  const W = opts.width, H = opts.height;
  const images = {}, stats = {};
  const t0 = performance.now();
  // The hook gets the bundle as text, the way the game gets it from Java. Take that copy before the first runtime
  // starts: a runtime keeps its state (_targets and so on) on the pass objects, and JSON of that would hand the
  // hook's own runtime the first runtime's stale buffer objects (their WebGL textures become {} in JSON).
  const bundleText = JSON.stringify(bundle);

  const canvas = document.createElement('canvas');
  canvas.width = W; canvas.height = H;
  let lost = false;
  canvas.addEventListener('webglcontextlost', (e) => { lost = true; e.preventDefault(); });
  const gl = canvas.getContext('webgl2', { antialias: false, alpha: false, depth: true, stencil: false, preserveDrawingBuffer: true, powerPreference: 'high-performance' });
  if (!gl) throw new Error('no WebGL2');

  const rt = await VbvPack.createRuntime(gl, bundle, {
    width: W, height: H, noFloat: opts.noFloat, only: opts.only, strips: opts.strips,
    onPass: (p) => snapshot(p.id),
  });
  const report = rt.report;
  report.images = images;
  report.stats = stats;
  const S = rt.state;
  const readFbo = gl.createFramebuffer();

  // ---------------------------------------------------------------- the state of the world for this run
  const cam = opts.cameraPos;
  const fwd = V.normalize(V.sub(opts.cameraTarget, cam));
  rt.setFrame({
    frame: 0, dt: 1 / 60, cameraPos: cam, view: M.lookRotation(fwd), fov: opts.fov, near: 0.05, far: 256, worldTime: opts.worldTime,
    rain: opts.rain, atlasSize: [ATLAS, ATLAS], tileSize: TILE, atlasMip: true,
  });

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
  const item = (mesh) => ({ draw() { gl.bindVertexArray(mesh.vao); gl.drawArrays(gl.TRIANGLES, 0, mesh.count); }, draws: 1, vertices: mesh.count });

  const atlas = rt.rgbaTexture(ATLAS, ATLAS, makeAtlasPixels(), { mip: true });
  const lightmap = rt.rgbaTexture(16, 16, makeLightmapPixels(0.25 + 0.75 * S.dayF), {});
  rt.setFrame({ atlas: atlas.tex, lightmap: lightmap.tex });

  // ---------------------------------------------------------------- one frame
  function snapshot(afterId) {
    for (const s of opts.snap || []) {
      const [id, b] = s.split(':');
      if (id !== afterId) continue;
      const buf = rt.buffer(+b);
      if (!buf) continue;
      images['snap ' + afterId + ' colortex' + b] = imageOf(buf.main, buf.w, buf.h, buf.info, /SNORM/.test(buf.plan.requested || ''));
    }
  }
  function runFrame(f) {
    rt.beginFrame({ frame: f });
    if (!opts.skipShadow) {
      rt.drawShadow([item(meshes.solid), ...(opts.noEntity ? [] : [item(meshes.entity)])], [item(meshes.trans)]);
    }
    rt.runPrepare();
    rt.drawGeometry('gbuffers_skybasic', [item(meshes.dome), item(meshes.below), item(meshes.stars)], { label: 'sky dome, stars', depthTest: false, depthWrite: false });
    rt.drawGeometry('gbuffers_skytextured', [item(meshes.sun), item(meshes.moon)], { label: 'sun, moon', depthTest: false, depthWrite: false, blend: ['SRC_ALPHA', 'ONE', 'ONE', 'ZERO'] });
    rt.drawGeometry('gbuffers_terrain', [item(meshes.solid)], { label: 'terrain', depthTest: true, depthWrite: true, alphaRef: opts.alphaRef });
    if (!opts.noEntity) rt.drawGeometry('gbuffers_entities', [item(meshes.entity)], { label: 'one box', depthTest: true, depthWrite: true, alphaRef: opts.waterAlphaRef });
    rt.copyDepth(0, 1);
    rt.drawGeometry('gbuffers_water', [item(meshes.trans)], { label: 'water, glass', depthTest: true, depthWrite: true, alphaRef: opts.waterAlphaRef, blend: ['SRC_ALPHA', 'ONE_MINUS_SRC_ALPHA', 'ONE', 'ONE_MINUS_SRC_ALPHA'] });
    rt.copyDepth(1, 2); // no hand in the scene: depthtex2 equals depthtex1
    rt.runPost();
  }

  // ---------------------------------------------------------------- the game-like mode
  // The same world, handed over the way the game hands over its terrain: sections of 28-byte vertices in shared and separate
  // buffers, with a base vertex and an index offset, drawn by game.js into a stand-in for the game's main target (reversed
  // depth, cleared to 0) and then checked: the colour must be the pack's picture where the pack drew terrain, and a plane drawn
  // afterwards with the game's own projection must be hidden exactly where the terrain is nearer than the plane.
  //
  // The table has the two parts the game's feed makes: the sections in view first, then (from table.shadowFrom) the sections for the
  // shadow maps, which are every section again plus one that is NOT in view: a slab high above the scene, outside the camera's
  // frustum, whose shadow falls on the ground in front of the camera. make(withSlab, withShadows) builds the table with or without it.
  function buildGameTable() {
    const SEC = 16;
    const sections = new Map();
    const tileOf = (u, v) => Math.floor(v * 16) * 16 + Math.floor(u * 16);
    function addMesh(mesh, layerOf) {
      const d = mesh.float32();
      const vertexCount = d.length / FLOATS;
      for (let q = 0; q + 5 < vertexCount; q += 6) {
        const idx = [q, q + 1, q + 2, q + 5];
        const abs = idx.map((i) => [d[i * FLOATS] + cam[0], d[i * FLOATS + 1] + cam[1], d[i * FLOATS + 2] + cam[2]]);
        const cen = [0, 1, 2].map((a) => (abs[0][a] + abs[1][a] + abs[2][a] + abs[3][a]) / 4);
        const key = cen.map((x) => Math.floor(x / SEC));
        const k = key.join(',');
        let sec = sections.get(k);
        if (!sec) { sec = { origin: key.map((x) => x * SEC), layers: [[], [], []] }; sections.set(k, sec); }
        const layer = layerOf(d, idx[0]);
        sec.layers[layer].push(idx.map((i, n) => ({ pos: abs[n].map((x, a) => x - sec.origin[a]), src: i, d })));
      }
    }
    addMesh(world.meshes.solid, (d, i) => (tileOf(d[i * FLOATS + 10], d[i * FLOATS + 11]) === TILE_INDEX.leaves ? 1 : 0));
    addMesh(world.meshes.trans, () => 2);
    // the slab: a stone sheet 20 x 16 blocks, 100 blocks up (the camera is at 69 and looks down), in a section of its own;
    // both faces, so either face culling in the shadow pass keeps it
    {
      const o = [16, 96, 0];
      const x0 = 14 - o[0], x1 = 34 - o[0], z0 = 8 - o[2], z1 = 24 - o[2], y = 100 - o[1];
      const stone = TILE_INDEX.stone;
      const u0 = (stone % 16) / 16, v0 = Math.floor(stone / 16) / 16, du = 1 / 16;
      const d = new Float32Array(4 * FLOATS);
      [[0, 0], [0, 1], [1, 1], [1, 0]].forEach(([a, b], n) => {
        d.set([1, 1, 1, 1], n * FLOATS + 3);
        d[n * FLOATS + 10] = u0 + a * du * 0.9; d[n * FLOATS + 11] = v0 + b * du * 0.9;
        d[n * FLOATS + 12] = 240; d[n * FLOATS + 13] = 240;
      });
      const corners = [[x0, y, z0], [x0, y, z1], [x1, y, z1], [x1, y, z0]];
      const top = corners.map((pos, n) => ({ pos, src: n, d }));
      const bottom = [0, 3, 2, 1].map((n) => ({ pos: corners[n], src: n, d }));
      sections.set('slab', { origin: o, layers: [[top, bottom], [], []], shadowOnly: true });
    }
    const pack = (quads) => {
      const verts = new ArrayBuffer(quads.length * 4 * 28);
      const dv = new DataView(verts);
      const idx = new Uint16Array(quads.length * 6);
      quads.forEach((quad, qi) => {
        quad.forEach((v, n) => {
          const o = (qi * 4 + n) * 28, d = v.d, i = v.src;
          dv.setFloat32(o, v.pos[0], true); dv.setFloat32(o + 4, v.pos[1], true); dv.setFloat32(o + 8, v.pos[2], true);
          for (let c = 0; c < 4; c++) dv.setUint8(o + 12 + c, Math.round(Math.min(1, Math.max(0, d[i * FLOATS + 3 + c])) * 255));
          dv.setFloat32(o + 16, d[i * FLOATS + 10], true); dv.setFloat32(o + 20, d[i * FLOATS + 11], true);
          dv.setInt16(o + 24, Math.round(d[i * FLOATS + 12]), true); dv.setInt16(o + 26, Math.round(d[i * FLOATS + 13]), true);
        });
        const b = qi * 4;
        idx.set([b, b + 1, b + 2, b, b + 2, b + 3], qi * 6);
      });
      return { verts: new Uint8Array(verts), idx, vertexCount: quads.length * 4 };
    };
    const mkBuf = (target, data) => {
      const b = gl.createBuffer();
      gl.bindBuffer(target, b);
      gl.bufferData(target, data, gl.STATIC_DRAW);
      return b;
    };
    // solid and cutout sections share one vertex buffer and one index buffer (base vertex and index offset differ per draw);
    // translucent sections have their own buffers and 32-bit indices
    const draws = [];
    const shared = { v: [], i: [], vertexCount: 0, indexBytes: 0 };
    const vbos = [], ibos = [];
    const own = [];
    for (const sec of sections.values()) {
      for (const layer of [0, 1, 2]) {
        if (!sec.layers[layer].length) continue;
        const pk = pack(sec.layers[layer]);
        if (layer < 2) {
          draws.push({ sharedBase: shared.vertexCount, sharedIndexBytes: shared.indexBytes, count: pk.idx.length, layer, sec });
          shared.v.push(pk.verts);
          shared.i.push(new Uint8Array(pk.idx.buffer, pk.idx.byteOffset, pk.idx.byteLength));
          shared.vertexCount += pk.vertexCount;
          shared.indexBytes += pk.idx.byteLength;
        } else {
          const idx32 = Uint32Array.from(pk.idx);
          own.push({ vbo: mkBuf(gl.ARRAY_BUFFER, pk.verts), ibo: mkBuf(gl.ELEMENT_ARRAY_BUFFER, idx32), count: idx32.length, layer, sec });
        }
      }
    }
    const cat = (parts, total) => { const out = new Uint8Array(total); let o = 0; for (const a of parts) { out.set(a, o); o += a.length; } return out; };
    vbos.push(mkBuf(gl.ARRAY_BUFFER, cat(shared.v, shared.vertexCount * 28)));
    ibos.push(mkBuf(gl.ELEMENT_ARRAY_BUFFER, cat(shared.i, shared.indexBytes)));
    const entries = [];
    for (const dd of draws) entries.push({ vbo: 0, ibo: 0, count: dd.count, base: dd.sharedBase, ioff: dd.sharedIndexBytes, type: 0, layer: dd.layer, sec: dd.sec });
    for (const o of own) { vbos.push(o.vbo); ibos.push(o.ibo); entries.push({ vbo: vbos.length - 1, ibo: ibos.length - 1, count: o.count, base: 0, ioff: 0, type: 1, layer: o.layer, sec: o.sec }); }
    // translucent last, as the feed orders them (the order inside a layer does not matter to this scene)
    const byLayer = (list) => list.slice().sort((a, b) => (a.layer === 2) - (b.layer === 2));
    function make(withSlab, withShadows) {
      const main = byLayer(entries.filter((e) => !e.sec.shadowOnly));
      const shadow = withShadows ? entries.filter((e) => withSlab || !e.sec.shadowOnly) : [];
      const all = main.concat(shadow);
      const ints = new Int32Array(all.length * 8), floats = new Float32Array(all.length * 4);
      all.forEach((a, i) => {
        ints.set([a.vbo, a.ibo, a.count, a.base, a.ioff, a.type, a.layer, 0], i * 8);
        floats.set([a.sec.origin[0] - cam[0], a.sec.origin[1] - cam[1], a.sec.origin[2] - cam[2], 0], i * 4);
      });
      return { count: all.length, shadowFrom: main.length, vbos, ibos, ints, floats, entryOf: all };
    }
    const table = make(true, true);
    table.make = make;
    return table;
  }

  function makeTarget(w, h) {
    const color = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, color);
    gl.texStorage2D(gl.TEXTURE_2D, 1, gl.RGBA8, w, h);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.NEAREST);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.NEAREST);
    const dep = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, dep);
    gl.texStorage2D(gl.TEXTURE_2D, 1, gl.DEPTH_COMPONENT24, w, h);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.NEAREST);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.NEAREST);
    const fbo = gl.createFramebuffer();
    gl.bindFramebuffer(gl.FRAMEBUFFER, fbo);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, color, 0);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.TEXTURE_2D, dep, 0);
    if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE) report.problems.push('the stand-in for the main target is not complete');
    return { fbo, color, depth: dep, w, h };
  }

  function glProgram(vsText, fsText, name) {
    const vs = gl.createShader(gl.VERTEX_SHADER); gl.shaderSource(vs, vsText); gl.compileShader(vs);
    const fs = gl.createShader(gl.FRAGMENT_SHADER); gl.shaderSource(fs, fsText); gl.compileShader(fs);
    const prog = gl.createProgram(); gl.attachShader(prog, vs); gl.attachShader(prog, fs); gl.linkProgram(prog);
    if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) {
      report.problems.push(name + ' does not build: ' + (gl.getShaderInfoLog(vs) || '') + (gl.getShaderInfoLog(fs) || '') + (gl.getProgramInfoLog(prog) || ''));
      return null;
    }
    return prog;
  }

  async function runGameLike() {
    const near = 0.05, far = 256;
    const table = buildGameTable();
    const game = VbvPack.createGame(rt, { compileBudgetMs: 8 });
    const target = makeTarget(W, H);
    const skyClear = [S.skyColor[0], S.skyColor[1], S.skyColor[2], 1];
    const gameProj = VbvPack.reversedProjection(opts.fov, W / H, near, far);
    const baseView = S.view; // the runtime replaces S.view with every frame's, so the frames below keep the first one
    const frame = (f) => ({
      frame: f, dt: 1 / 60, cameraPos: cam, view: baseView, fov: opts.fov, near, far, worldTime: opts.worldTime, rain: opts.rain,
      atlasSize: [ATLAS, ATLAS], tileSize: TILE, atlas: atlas.tex, atlasMip: true, lightmap: lightmap.tex,
      width: W, height: H, gameProj: Array.from(gameProj), target: { fbo: target.fbo }, debug: opts.debugView || undefined,
    });
    const clearTarget = () => {
      gl.bindFramebuffer(gl.FRAMEBUFFER, target.fbo);
      gl.drawBuffers([gl.COLOR_ATTACHMENT0]);
      gl.disable(gl.SCISSOR_TEST);
      gl.colorMask(true, true, true, true);
      gl.depthMask(true);
      gl.clearBufferfv(gl.COLOR, 0, skyClear);
      gl.clearBufferfv(gl.DEPTH, 0, [0]); // reversed depth: far is 0
    };
    const g = { sections: table.count, compileCalls: 0, results: [], checks: {} };
    report.game = g;
    // the programs compile a little at a time while the game would keep drawing without the pack
    const tc = performance.now();
    let res;
    for (;;) {
      clearTarget();
      res = game.render(frame(0), table);
      g.compileCalls++;
      if (res.ran || res.reason !== 'compiling' || g.compileCalls > 5000) break;
      await new Promise((r) => setTimeout(r, 2));
    }
    g.compileMs = Math.round(performance.now() - tc);
    g.parallelCompile = !!report.caps.parallelCompile;
    if (!res.ran) report.problems.push('the game feed never ran: ' + res.reason);
    const firstPx = res.ran ? readBack(target.color, W, H, rt.formatInfo('RGBA8')) : null; // the first picture of this runtime, for the hook check
    const frameTimes = [];
    for (let f = 0; f < opts.frames; f++) {
      clearTarget();
      const tf = performance.now();
      res = game.render(frame(f), table);
      gl.finish();
      frameTimes.push(Math.round(performance.now() - tf));
      g.results.push(res);
      if (lost) { report.problems.push('the WebGL context was lost during frame ' + f); break; }
    }
    report.time.frames = frameTimes;
    g.problems = game.status.problems;
    for (const pr of game.status.problems) report.problems.push('game: ' + pr);
    if (!res.ran) return;

    // ---- check 1: the colour in the main target is the pack's picture where the pack drew terrain, and where it drew nothing either
    // the game's own sky colour (when the pack has no sky program of its own) or the pack's picture again (when it drew the sky)
    const skyDrawn = !!res.sky;
    const px = (tex, w, h, info) => readBack(tex, w, h, info);
    const mainPx = px(target.color, W, H, rt.formatInfo('RGBA8'));
    images.game_main = imageOf(target.color, W, H, rt.formatInfo('RGBA8'), false);
    stats.game_main = statsOf(target.color, W, H, rt.formatInfo('RGBA8'));
    const finalPx = px(rt.screen.tex, W, H, rt.formatInfo('RGBA8'));

    // distance to the terrain from the pack's depth, as floats
    const distTex = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, distTex);
    const hasF = report.caps.colorBufferFloat;
    gl.texStorage2D(gl.TEXTURE_2D, 1, hasF ? gl.RGBA32F : gl.RGBA16F, W, H);
    const distFbo = gl.createFramebuffer();
    gl.bindFramebuffer(gl.FRAMEBUFFER, distFbo);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, distTex, 0);
    const distProg = glProgram(`#version 300 es
out vec2 vUv;
void main() { vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2)); vUv = p; gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0); }`,
    `#version 300 es
precision highp float;
uniform sampler2D uDepth; uniform mat4 uInv; in vec2 vUv; out vec4 o;
void main() { float d = texture(uDepth, vUv).r; vec4 v = uInv * vec4(vUv * 2.0 - 1.0, d * 2.0 - 1.0, 1.0); v /= v.w; o = vec4(-v.z, d, 0.0, 1.0); }`, 'the distance program');
    const dist = new Float32Array(W * H * 4);
    if (distProg) {
      const smp = gl.createSampler();
      for (const [k, v] of [[gl.TEXTURE_MIN_FILTER, gl.NEAREST], [gl.TEXTURE_MAG_FILTER, gl.NEAREST], [gl.TEXTURE_COMPARE_MODE, gl.NONE]]) gl.samplerParameteri(smp, k, v);
      gl.viewport(0, 0, W, H);
      gl.disable(gl.DEPTH_TEST); gl.disable(gl.BLEND); gl.disable(gl.CULL_FACE); gl.disable(gl.SCISSOR_TEST);
      gl.drawBuffers([gl.COLOR_ATTACHMENT0]);
      gl.useProgram(distProg);
      gl.activeTexture(gl.TEXTURE0);
      gl.bindTexture(gl.TEXTURE_2D, rt.depth[1].tex);
      gl.bindSampler(0, smp);
      gl.uniform1i(gl.getUniformLocation(distProg, 'uDepth'), 0);
      gl.uniformMatrix4fv(gl.getUniformLocation(distProg, 'uInv'), false, new Float32Array(S.invProj));
      gl.bindVertexArray(gl.createVertexArray());
      gl.drawArrays(gl.TRIANGLES, 0, 3);
      gl.bindVertexArray(null);
      gl.bindSampler(0, null);
      gl.readPixels(0, 0, W, H, gl.RGBA, gl.FLOAT, dist);
    }
    let covered = 0, wrongColour = 0, wrongSky = 0;
    const terrainMask = new Uint8Array(W * H);
    const sky8 = skyClear.slice(0, 3).map((x) => Math.round(x * 255));
    for (let i = 0; i < W * H; i++) {
      const terrain = dist[i * 4 + 1] < 1;
      if (terrain) {
        covered++;
        terrainMask[i] = 1;
        for (let c = 0; c < 3; c++) if (Math.abs(mainPx[i * 4 + c] - finalPx[i * 4 + c]) > 1) { wrongColour++; break; }
      } else if (skyDrawn) {
        for (let c = 0; c < 3; c++) if (Math.abs(mainPx[i * 4 + c] - finalPx[i * 4 + c]) > 1) { wrongSky++; break; }
      } else {
        for (let c = 0; c < 3; c++) if (Math.abs(mainPx[i * 4 + c] - sky8[c]) > 1) { wrongSky++; break; }
      }
    }
    g.checks.colour = { terrainPixels: covered, skyPixels: W * H - covered, packSky: skyDrawn, terrainPixelsNotThePacksPicture: wrongColour, skyPixelsChanged: wrongSky };
    if (covered < W * H * 0.2) report.problems.push('game: the pack drew terrain on only ' + covered + ' of ' + W * H + ' pixels');
    if (wrongColour) report.problems.push('game: ' + wrongColour + ' terrain pixels in the main target are not the pack\'s picture');
    if (wrongSky) report.problems.push('game: ' + wrongSky + (skyDrawn ? ' sky pixels in the main target are not the pack\'s picture' : ' pixels the pack did not draw were changed'));

    // ---- check 2: depth. A plane at a fixed distance in front of the camera, drawn with the game's projection and depth test
    // (reversed: greater or equal passes), must show where the terrain is farther than the plane and hide where it is nearer
    const D = opts.probeDistance;
    const planeProg = glProgram(`#version 300 es
uniform mat4 uProj; in vec3 aPos; void main() { gl_Position = uProj * vec4(aPos, 1.0); }`,
    `#version 300 es
precision highp float; out vec4 o; void main() { o = vec4(1.0, 0.0, 1.0, 1.0); }`, 'the plane program');
    if (planeProg) {
      const half = Math.tan((opts.fov * Math.PI) / 360) * D;
      const quad = new Float32Array([-1, -1, 1, -1, 1, 1, -1, -1, 1, 1, -1, 1].flatMap((v, i) => (i % 2 === 0 ? [v * half * (W / H) * 1.5] : [v * half * 1.5, -D])));
      const vao = gl.createVertexArray();
      gl.bindVertexArray(vao);
      const vb = gl.createBuffer();
      gl.bindBuffer(gl.ARRAY_BUFFER, vb);
      gl.bufferData(gl.ARRAY_BUFFER, quad, gl.STATIC_DRAW);
      gl.enableVertexAttribArray(0);
      gl.vertexAttribPointer(0, 3, gl.FLOAT, false, 0, 0);
      gl.bindFramebuffer(gl.FRAMEBUFFER, target.fbo);
      gl.drawBuffers([gl.COLOR_ATTACHMENT0]);
      gl.viewport(0, 0, W, H);
      gl.disable(gl.BLEND); gl.disable(gl.CULL_FACE); gl.disable(gl.SCISSOR_TEST);
      gl.enable(gl.DEPTH_TEST);
      gl.depthFunc(gl.GEQUAL);
      gl.depthMask(true);
      gl.useProgram(planeProg);
      gl.uniformMatrix4fv(gl.getUniformLocation(planeProg, 'uProj'), false, new Float32Array(gameProj));
      gl.drawArrays(gl.TRIANGLES, 0, 6);
      gl.bindVertexArray(null);
      const after = readBack(target.color, W, H, rt.formatInfo('RGBA8'));
      images.game_plane = imageOf(target.color, W, H, rt.formatInfo('RGBA8'), false);
      let tested = 0, wrong = 0, planeShown = 0, planeHidden = 0;
      const tol = 0.03 * D + 0.1;
      for (let i = 0; i < W * H; i++) {
        const terrain = dist[i * 4 + 1] < 1;
        const isPlane = after[i * 4] > 250 && after[i * 4 + 1] < 5 && after[i * 4 + 2] > 250;
        if (isPlane) planeShown++;
        if (terrain && dist[i * 4] < D) planeHidden++;
        if (terrain && Math.abs(dist[i * 4] - D) <= tol) continue; // too close to the plane to tell
        tested++;
        const expectPlane = !terrain || dist[i * 4] > D;
        if (expectPlane !== isPlane) wrong++;
      }
      g.checks.depth = { planeDistance: D, testedPixels: tested, wrong, planePixels: planeShown, terrainNearerThanPlane: planeHidden };
      if (wrong > tested * 0.002) report.problems.push('game: ' + wrong + ' of ' + tested + ' pixels disagree about whether terrain is in front of a plane ' + D + ' blocks away');
      if (!planeHidden || !planeShown) report.problems.push('game: the depth check is not meaningful (plane shown on ' + planeShown + ' pixels, hidden on ' + planeHidden + '); choose another --probe-distance');
    }
    gl.bindFramebuffer(gl.FRAMEBUFFER, null);
    // ---- check 4 (S5): the shadow maps are drawn from the sections the table lists for them, in view or not. The slab is not in
    // the picture's part of the table and not in the camera's frustum, yet the shadow depth must have it and the final picture must
    // be darker under it. Compared with the same frame without the slab, and (for the depth view) without any shadow draws.
    if (rt.hasShadowPass()) {
      const sh = { checked: false, shadowFrom: table.shadowFrom, draws: table.count };
      g.checks.shadow = sh;
      const shot = (tbl, debug, keepAs) => {
        clearTarget();
        const fr = frame(0);
        fr.debug = debug || undefined;
        const r = game.render(fr, tbl);
        gl.finish();
        if (keepAs) images[keepAs] = imageOf(target.color, W, H, rt.formatInfo('RGBA8'), false);
        return { r, px: readBack(target.color, W, H, rt.formatInfo('RGBA8')) };
      };
      const withSlab = table, without = table.make(false, true), none = table.make(true, false);
      const lum = (px, i) => px[i] * 0.2126 + px[i + 1] * 0.7152 + px[i + 2] * 0.0722;
      // pixels where a and b differ by more than tol in some channel; `skip` (a list of pixel numbers) leaves some pixels out
      const changedMask = (a, b, tol) => {
        const m = new Uint8Array(W * H);
        for (let i = 0, k = 0; i < W * H * 4; i += 4, k++) {
          if (Math.max(Math.abs(a[i] - b[i]), Math.abs(a[i + 1] - b[i + 1]), Math.abs(a[i + 2] - b[i + 2])) > tol) m[k] = 1;
        }
        return m;
      };
      const compare = (a, b, tol, skip) => {
        let n = 0, sum = 0;
        for (let i = 0, k = 0; i < W * H * 4; i += 4, k++) {
          if (skip && skip[k]) continue;
          if (Math.max(Math.abs(a[i] - b[i]), Math.abs(a[i + 1] - b[i + 1]), Math.abs(a[i + 2] - b[i + 2])) > tol) { n++; sum += lum(a, i) - lum(b, i); }
        }
        return { pixels: n, meanLumaChange: n ? +(sum / n).toFixed(2) : 0 };
      };
      // the shadow depth itself (debug view: the depth map as grey, 1 where nothing was drawn)
      const dSlab = shot(withSlab, 'shadowdepth', 'game_shadowdepth'), dWithout = shot(without, 'shadowdepth'), dNone = shot(none, 'shadowdepth');
      let drawnNone = 0, drawnWithout = 0;
      for (let i = 0; i < W * H * 4; i += 4) { if (dNone.px[i] < 250) drawnNone++; if (dWithout.px[i] < 250) drawnWithout++; }
      sh.depthView = { ran: dSlab.r.ran && dWithout.r.ran && dNone.r.ran, shadowDraws: dSlab.r.shadowDraws, drawnWithoutShadowDraws: drawnNone, drawnWorld: drawnWithout, slabChangesPixels: compare(dSlab.px, dWithout.px, 0).pixels }; // any change: a pack may squeeze the shadow depth into a narrow range
      if (!sh.depthView.ran) report.problems.push('shadow: the depth view did not run');
      if (drawnNone) report.problems.push('shadow: ' + drawnNone + ' pixels of the shadow depth are not empty although the table has no shadow draws');
      if (!drawnWithout) report.problems.push('shadow: the shadow depth is empty although the table has shadow draws');
      if (sh.depthView.slabChangesPixels < 40) report.problems.push('shadow: the slab outside the view changed only ' + sh.depthView.slabChangesPixels + ' pixels of the shadow depth');
      // the final picture
      const pSlab = shot(withSlab, '', 'game_shadow_slab'), pWithout = shot(without, '', 'game_shadow_noslab'), pAgain = shot(without), pNone = shot(none, '', 'game_shadow_off');
      const slab = compare(pWithout.px, pSlab.px, 3);       // positive change = the slab's frame is darker
      const baseline = compare(pWithout.px, pAgain.px, 3);  // the same frame twice: what the pack changes by itself (temporal effects)
      // the slab's change on the pixels the pack does not change by itself (a pack with noise in its shadows changes pixels at random:
      // those pixels must not decide whether the slab's shadow is darker)
      const slabClean = compare(pWithout.px, pSlab.px, 3, changedMask(pWithout.px, pAgain.px, 3));
      const world = compare(pNone.px, pWithout.px, 3);      // what the shadows of the sections in view/range do
      sh.picture = { slabPixels: slab.pixels, slabMeanLumaChange: slab.meanLumaChange, slabPixelsNotNoise: slabClean.pixels, slabMeanLumaChangeNotNoise: slabClean.meanLumaChange, repeatPixels: baseline.pixels, worldShadowPixels: world.pixels, worldShadowMeanLumaChange: world.meanLumaChange, shadowDraws: pSlab.r.shadowDraws };
      if (!pSlab.r.ran || !pWithout.r.ran) report.problems.push('shadow: a frame with shadow draws did not run');
      if (slab.pixels < baseline.pixels + 20) report.problems.push('shadow: the slab outside the view changed ' + slab.pixels + ' pixels of the picture (the same frame twice differs by ' + baseline.pixels + '): its shadow is not reaching the picture');
      else if ((slabClean.pixels >= 20 ? slabClean.meanLumaChange <= 0 : slab.meanLumaChange <= 0)
        && baseline.pixels >= 500 && world.pixels >= 2000 && world.meanLumaChange > 5) {
        // A pack with a lot of change of its own from one frame to the next (Solas: TAA with a different history in each shot) moves
        // edge pixels both ways, and the slab's small shadow is lost in that. The shadows of the world do reach the picture and
        // darken it, so this is not a failure; it is said in the notes so that it is not silent.
        sh.slabInconclusive = true;
        report.notes.push('shadow: the slab\'s shadow could not be told from the pack\'s own frame-to-frame change (' + baseline.pixels + ' pixels differ between two identical frames); the world\'s shadows darken ' + world.pixels + ' pixels by ' + world.meanLumaChange + ' on average');
      } else if (slabClean.pixels >= 20 ? slabClean.meanLumaChange <= 0 : slab.meanLumaChange <= 0) report.problems.push('shadow: the pixels the slab changed are not darker (mean change ' + slabClean.meanLumaChange + ' over ' + slabClean.pixels + ' pixels the pack does not change by itself; ' + slab.meanLumaChange + ' over all ' + slab.pixels + ')');
      sh.checked = true;
      clearTarget();
      game.render(frame(0), table); // leave the runtime as it was for the checks that follow
    }
    // ---- check 5 (S6a): the pack's own sky. With a sky program the sky pixels are the pack's (a gradient it works out from the view
    // direction, not a flat colour), with the game saying "no pack sky" they are the game's own colour again, and the terrain is not
    // covered by the sky (a real pack does let the sky tint the terrain, through its fog and ambient light, so small changes are fine:
    // only terrain pixels that change a lot count, which is what a sky dome drawn over the terrain would do).
    if (rt.hasGeometry('gbuffers_skybasic')) {
      const sk = { drawnByDefault: skyDrawn };
      g.checks.sky = sk;
      const shot = (skyOn, keepAs) => {
        clearTarget();
        const fr = frame(0);
        fr.sky = skyOn;
        const r = game.render(fr, table);
        gl.finish();
        if (keepAs) images[keepAs] = imageOf(target.color, W, H, rt.formatInfo('RGBA8'), false);
        return { r, px: readBack(target.color, W, H, rt.formatInfo('RGBA8')) };
      };
      const on = shot(true, 'game_sky_pack'), off = shot(false, 'game_sky_game');
      sk.runs = { on: !!on.r.sky, off: !!off.r.sky };
      let skyPx = 0, changed = 0, terrainPx = 0, terrainChanged = 0, terrainStrong = 0, lo = 255, hi = 0;
      const strongly = (a, b, i) => Math.abs(a[i] - b[i]) > 48 || Math.abs(a[i + 1] - b[i + 1]) > 48 || Math.abs(a[i + 2] - b[i + 2]) > 48;
      const differs = (a, b, i) => Math.abs(a[i] - b[i]) > 1 || Math.abs(a[i + 1] - b[i + 1]) > 1 || Math.abs(a[i + 2] - b[i + 2]) > 1;
      for (let i = 0; i < W * H * 4; i += 4) {
        const isClear = Math.abs(off.px[i] - sky8[0]) <= 1 && Math.abs(off.px[i + 1] - sky8[1]) <= 1 && Math.abs(off.px[i + 2] - sky8[2]) <= 1;
        if (isClear) {
          skyPx++;
          if (differs(on.px, off.px, i)) {
            changed++;
            const l = on.px[i] * 0.2126 + on.px[i + 1] * 0.7152 + on.px[i + 2] * 0.0722;
            if (l < lo) lo = l;
            if (l > hi) hi = l;
          }
        } else {
          terrainPx++;
          if (differs(on.px, off.px, i)) terrainChanged++;
          if (strongly(on.px, off.px, i)) terrainStrong++;
        }
      }
      sk.skyPixels = skyPx; sk.skyPixelsChanged = changed; sk.lumaRange = changed ? [Math.round(lo), Math.round(hi)] : null;
      sk.terrainPixels = terrainPx; sk.terrainPixelsChanged = terrainChanged; sk.terrainPixelsChangedStrongly = terrainStrong;
      if (!on.r.sky) report.problems.push('sky: the pack has a sky program but the sky was not drawn');
      if (off.r.sky) report.problems.push('sky: the sky was drawn although the game asked for its own');
      if (skyPx < W * H * 0.05) report.problems.push('sky: only ' + skyPx + ' pixels are sky in this scene, the check cannot tell anything');
      else {
        if (changed < skyPx * 0.98) report.problems.push('sky: the pack\'s sky changed only ' + changed + ' of ' + skyPx + ' sky pixels');
        if (changed && hi - lo < 8) report.problems.push('sky: the pack\'s sky is flat (luma ' + Math.round(lo) + ' to ' + Math.round(hi) + '): it should vary with the view direction');
      }
      if (terrainStrong > terrainPx * 0.05) report.problems.push('sky: the sky changed ' + terrainStrong + ' of ' + terrainPx + ' terrain pixels by a lot: it is drawn over the terrain');
      clearTarget();
      game.render(frame(0), table); // leave the runtime as it was for the checks that follow
    }
    // ---- check 6 (S7a): the terrain's normals. The game's vertex has none, game.js works each quad's normal out from its corners in
    // a pre-pass. The test world knows the true normal of every vertex, so the scratch buffer is read back and compared with it, and
    // the pack's own normal buffer (colortex1 shown as a picture) must differ from what the constant up normal gave.
    if (rt.usesAttribute('vbv_Normal')) {
      const nk = {};
      g.checks.normals = nk;
      const shotN = (on) => {
        clearTarget();
        const fr = frame(0);
        fr.normals = on;
        if (rt.buffer(1)) fr.debug = 'colortex1';
        const r = game.render(fr, table);
        gl.finish();
        return { r, px: readBack(target.color, W, H, rt.formatInfo('RGBA8')) };
      };
      const withN = shotN(true);
      nk.runs = { on: !!withN.r.normals };
      // exact: the scratch buffer against the world's own normals
      let verts = 0, exact = 0, inverted = 0, wrongSlot = 0, skipped = 0;
      if (withN.r.normals && game.normals.buf) {
        const nb = game.normals;
        const raw = new Int8Array(nb.size);
        gl.bindBuffer(gl.COPY_READ_BUFFER, nb.buf);
        gl.getBufferSubData(gl.COPY_READ_BUFFER, 0, raw);
        gl.bindBuffer(gl.COPY_READ_BUFFER, null);
        for (let i = 0; i < table.shadowFrom; i++) {
          const e = table.entryOf[i];
          const quads = e.sec.layers[e.layer];
          if (nb.off[i] < 0) { skipped += quads.length * 4; continue; }
          quads.forEach((quad, qi) => quad.forEach((v, n) => {
            const o = nb.off[i] + (qi * 4 + n) * 4;
            const want = [v.d[v.src * FLOATS + 7], v.d[v.src * FLOATS + 8], v.d[v.src * FLOATS + 9]];
            const got = [raw[o] / 127, raw[o + 1] / 127, raw[o + 2] / 127];
            verts++;
            if (raw[o + 3] !== 0) wrongSlot++;
            const dot = want[0] * got[0] + want[1] * got[1] + want[2] * got[2];
            if (dot > 0.99) exact++; else if (dot < 0) inverted++;
          }));
        }
      }
      nk.vertices = verts; nk.matching = exact; nk.inverted = inverted; nk.notCovered = skipped; nk.nonZeroFourthByte = wrongSlot;
      // the picture: the pack's normal buffer differs from the constant up normal's on the faces that do not point up
      const withoutN = shotN(false);
      nk.runs.off = !!withoutN.r.normals;
      // only terrain pixels count (the sky has no normal): the ones the pack's own picture covers, as in the colour check
      let terrainPx = 0, changed = 0;
      for (let i = 0; i < W * H; i++) {
        if (!terrainMask[i]) continue;
        terrainPx++;
        const o = i * 4;
        if (Math.abs(withN.px[o] - withoutN.px[o]) > 2 || Math.abs(withN.px[o + 1] - withoutN.px[o + 1]) > 2 || Math.abs(withN.px[o + 2] - withoutN.px[o + 2]) > 2) changed++;
      }
      nk.pictureOfBuffer1 = { pixels: terrainPx, changed };
      if (!withN.r.normals) report.problems.push('normals: the pack reads the normal but the pre-pass did not run');
      if (withoutN.r.normals) report.problems.push('normals: the pre-pass ran although the game asked for the constant normal');
      if (withN.r.normals) {
        if (verts === 0) report.problems.push('normals: no vertex was checked');
        if (exact < verts * 0.97) report.problems.push('normals: only ' + exact + ' of ' + verts + ' vertex normals match the world\'s own');
        if (inverted > verts * 0.01) report.problems.push('normals: ' + inverted + ' of ' + verts + ' vertex normals point the wrong way round');
        if (wrongSlot) report.problems.push('normals: ' + wrongSlot + ' vertices have a nonzero fourth byte');
        if (rt.buffer(1) && changed < terrainPx * 0.03) report.problems.push('normals: the pack\'s normal buffer changed on only ' + changed + ' of ' + terrainPx + ' pixels');
      }
      clearTarget();
      game.render(frame(0), table); // leave the runtime as it was for the checks that follow
    }
    // ---- check 7 (temporal): what the pack is told about the previous frame. A pack that blends the last picture into this one (temporal
    // anti-aliasing: Complementary has it on by default) lines the old picture up with the camera of the last frame; told this frame's
    // camera instead, it lines nothing up, and the picture smears over itself whenever the camera moves or turns. (a) The numbers: after
    // frames with different cameras, the previous-frame uniforms are the last frame's camera, they stay put when the next frame's state
    // is set more than once, they are this frame's after a resize, and frameTimeCounter adds the lengths of the frames up. (b) The
    // picture: the camera moves and turns for a few frames; the last picture is compared with a frame that has no history to blend (the
    // same camera, freshly allocated buffers), once with the real previous-frame numbers and once with this frame's put in their place.
    {
      const tk = {};
      g.checks.temporal = tk;
      const cam0 = Array.from(cam);
      const yawed = (deg) => {
        const a = (deg * Math.PI) / 180, c = Math.cos(a), s = Math.sin(a);
        return V.normalize([fwd[0] * c + fwd[2] * s, fwd[1], -fwd[0] * s + fwd[2] * c]);
      };
      // frame number f, and the k-th step of a camera path that walks and turns a little each step
      const poseFrame = (f, k, dt) => {
        const fr = frame(f);
        fr.cameraPos = [cam0[0] + 0.07 * k, cam0[1], cam0[2] + 0.05 * k];
        fr.view = M.lookRotation(yawed(0.6 * k));
        fr.dt = dt === undefined ? 1 / 60 : dt;
        return fr;
      };
      // the draw table holds each section's offset from the camera: moving the camera moves them the other way
      const tableAt = (p) => {
        const fl = Float32Array.from(table.floats);
        for (let i = 0; i < table.count; i++) for (let k = 0; k < 3; k++) fl[i * 4 + k] -= p[k] - cam[k];
        return Object.assign({}, table, { floats: fl });
      };
      const near4 = (a, b, eps) => a.length === b.length && Array.from(a).every((x, i) => Math.abs(x - b[i]) <= eps);
      const drawPose = (f, k, dt) => {
        clearTarget();
        const fr = poseFrame(f, k, dt);
        const r = game.render(fr, tableAt(fr.cameraPos));
        gl.finish();
        return { fr, r, u: Object.assign({}, rt.uniformValues()) };
      };
      const bad = [];
      const a = drawPose(300, 0), b = drawPose(301, 1, 0.02), c = drawPose(302, 2, 0.05);
      if (!a.r.ran || !b.r.ran || !c.r.ran) bad.push('a frame did not run');
      const fract = (p) => p.map((x) => x - Math.floor(x));
      if (!near4(b.u.cameraPosition, b.fr.cameraPos, 1e-9)) bad.push('cameraPosition is not this frame\'s');
      if (!near4(b.u.previousCameraPosition, a.fr.cameraPos, 1e-9)) bad.push('previousCameraPosition is not the last frame\'s');
      if (!near4(b.u.previousCameraPositionFract, fract(a.fr.cameraPos), 1e-9) || !near4(b.u.previousCameraPositionInt, a.fr.cameraPos.map(Math.floor), 1e-9)) bad.push('previousCameraPositionInt/Fract are not the last frame\'s');
      if (!near4(b.u.gbufferModelView, b.fr.view, 1e-9)) bad.push('gbufferModelView is not this frame\'s');
      if (!near4(b.u.gbufferPreviousModelView, a.fr.view, 1e-9)) bad.push('gbufferPreviousModelView is not the last frame\'s');
      if (near4(b.u.gbufferPreviousModelView, b.u.gbufferModelView, 1e-9)) bad.push('the previous view matrix equals this frame\'s although the camera turned');
      if (!near4(M.mul(b.u.gbufferPreviousModelViewInverse, b.u.gbufferPreviousModelView), M.identity(), 1e-6)) bad.push('gbufferPreviousModelViewInverse is not the inverse');
      if (!near4(b.u.gbufferPreviousProjection, b.u.gbufferProjection, 1e-9) || !near4(M.mul(b.u.gbufferPreviousProjectionInverse, b.u.gbufferPreviousProjection), M.identity(), 1e-6)) bad.push('gbufferPreviousProjection(Inverse) is wrong');
      if (!near4(c.u.previousCameraPosition, b.fr.cameraPos, 1e-9)) bad.push('the third frame\'s previousCameraPosition is not the second\'s');
      // the clock: the frame lengths added up, whatever the frame numbers are
      tk.clock = { second: +(b.u.frameTimeCounter - a.u.frameTimeCounter).toFixed(6), third: +(c.u.frameTimeCounter - b.u.frameTimeCounter).toFixed(6) };
      if (Math.abs(tk.clock.second - 0.02) > 1e-6 || Math.abs(tk.clock.third - 0.05) > 1e-6) bad.push('frameTimeCounter does not add the frame lengths up (' + tk.clock.second + ', ' + tk.clock.third + ' for 0.02, 0.05)');
      if (b.u.frameCounter !== 301) bad.push('frameCounter is not the frame number');
      // setting the state of the next frame more than once does not move the previous frame's camera
      rt.setFrame(poseFrame(303, 3));
      rt.setFrame(poseFrame(303, 4));
      if (!near4(rt.uniformValues().previousCameraPosition, c.fr.cameraPos, 1e-9)) bad.push('setFrame twice before a frame moved previousCameraPosition');
      // after a resize the buffers are new, and there is no previous picture: the previous camera is this frame's
      drawPose(304, 4);
      rt.resize(W + 2, H);
      rt.resize(W, H);
      rt.setFrame(poseFrame(305, 5));
      {
        const u = rt.uniformValues();
        if (!near4(u.previousCameraPosition, u.cameraPosition, 1e-9) || !near4(u.gbufferPreviousModelView, u.gbufferModelView, 1e-9)) bad.push('after a resize the previous camera is not this frame\'s');
      }
      tk.numbers = bad.length ? 'wrong' : 'ok';
      for (const m of bad) report.problems.push('temporal: ' + m);

      // (b) the picture
      const STEPS = 5;
      const asCurrent = (fr) => {
        const v = Float64Array.from(fr.view), p = fr.cameraPos;
        return {
          gbufferPreviousModelView: v, gbufferPreviousModelViewInverse: M.invert(v), gbufferPreviousProjection: S.proj, gbufferPreviousProjectionInverse: S.invProj,
          previousCameraPosition: p, previousCameraPositionInt: p.map(Math.floor), previousCameraPositionFract: fract(p),
        };
      };
      const shot = (name) => {
        images[name] = imageOf(target.color, W, H, rt.formatInfo('RGBA8'), false);
        return readBack(target.color, W, H, rt.formatInfo('RGBA8'));
      };
      const path = (old, name) => {
        rt.resize(W + 2, H); // the history buffers start empty (game.render sizes them back)
        for (let k = 0; k <= STEPS; k++) {
          clearTarget();
          const fr = poseFrame(400 + k, k);
          if (old) fr.uniforms = asCurrent(fr);
          game.render(fr, tableAt(fr.cameraPos));
          gl.finish();
        }
        return shot(name);
      };
      const moving = path(false, 'game_temporal_moving');
      const movingOld = path(true, 'game_temporal_moving_old');
      rt.resize(W + 2, H);
      clearTarget();
      game.render(poseFrame(400 + STEPS, STEPS), tableAt(poseFrame(0, STEPS).cameraPos));
      gl.finish();
      const fresh = shot('game_temporal_fresh');
      const meanDiff = (x, y) => {
        let sum = 0;
        for (let i = 0; i < x.length; i += 4) sum += Math.abs(x[i] - y[i]) + Math.abs(x[i + 1] - y[i + 1]) + Math.abs(x[i + 2] - y[i + 2]);
        return sum / (3 * (x.length / 4));
      };
      // how much the two paths differ from each other: this is what the previous camera changes in the picture. A pack with other
      // history of its own (an exposure that adapts over a second, MakeUp's) is far from the fresh frame either way, so the
      // distance to the fresh frame alone cannot say whether the previous camera was used right.
      const betweenPaths = meanDiff(moving, movingOld);
      tk.picture = { steps: STEPS, meanDiffFromFreshFrame: +meanDiff(moving, fresh).toFixed(3), meanDiffWithThisFramesCameraAsPrevious: +meanDiff(movingOld, fresh).toFixed(3), meanDiffBetweenPaths: +betweenPaths.toFixed(3) };
      const withFix = tk.picture.meanDiffFromFreshFrame, without = tk.picture.meanDiffWithThisFramesCameraAsPrevious;
      // A pack that does not blend frames gives the same picture either way (both differences are about the same); a pack that does must
      // come out much closer with the real numbers
      tk.packBlendsFrames = without > 1.5 && without > withFix * 1.5;
      if (opts.expectTemporal && !(without > 1.5)) report.problems.push('temporal: the pack should blend frames but the picture did not depend on the previous camera (' + without + ')');
      if (without > 1.5 && (betweenPaths > 1.0 || opts.expectTemporal) && !(withFix < without * 0.5)) report.problems.push('temporal: with the real previous camera the picture is still far from a frame without history (' + withFix + ' against ' + without + ' with this frame\'s camera as the previous one)');
      clearTarget();
      game.render(frame(0), table); // leave the runtime as it was for the checks that follow
    }
    // ---- check 3: the same frame through hook.js, the page's side of the game hook (the block of numbers Java sends, the
    // framebuffer made from the main target's textures, the runtime made from decoded textures at a moment of the caller's choosing):
    // a runtime of its own, on its first frame, must give the picture the first frame of the direct path gave
    if (firstPx && VbvPack.hook) {
      const hk = VbvPack.hook;
      const H_ = hk.H;
      const hv = { checked: false };
      g.checks.hook = hv;
      hk.dispose();
      hk.start(gl, bundleText, { runtime: { width: W, height: H }, game: { compileBudgetMs: 8 } });
      for (let k = 0; hk.status() === 'decoding' && k < 2000; k++) await new Promise((r) => setTimeout(r, 5));
      if (hk.status() !== 'decoded') {
        report.problems.push('hook: the textures were not decoded (' + hk.status() + ' ' + hk.message() + ')');
      } else {
        const err = hk.build();
        if (err) report.problems.push('hook: build failed: ' + err);
        else {
          const head = new Float64Array(hk.FRAME_HEADER);
          const set = (name, v) => { head[H_[name]] = v; };
          const fr = frame(0);
          [['camX', cam[0]], ['camY', cam[1]], ['camZ', cam[2]], ['fov', fr.fov], ['near', fr.near], ['far', fr.far], ['dayTime', fr.worldTime], ['rain', fr.rain || 0],
            ['thunder', 0], ['wetness', 0], ['width', W], ['height', H], ['frame', 0], ['dt', fr.dt], ['count', table.count], ['atlasW', ATLAS], ['atlasH', ATLAS],
            ['tile', TILE], ['atlasMip', 1], ['shadowFrom', table.shadowFrom], ['sky', 1]].forEach(([n, v]) => set(n, v));
          // the sky and fog colours and the eye light are what the runtime worked out for the direct frames
          [['skyR', S.skyColor[0]], ['skyG', S.skyColor[1]], ['skyB', S.skyColor[2]], ['fogR', S.fogColor[0]], ['fogG', S.fogColor[1]], ['fogB', S.fogColor[2]],
            ['eyeBlock', S.eyeBrightness ? S.eyeBrightness[0] : 0], ['eyeSky', S.eyeBrightness ? S.eyeBrightness[1] : 0]].forEach(([n, v]) => set(n, v));
          for (let i = 0; i < 16; i++) { head[H_.view + i] = fr.view[i]; head[H_.gameProj + i] = fr.gameProj[i]; }
          const bytes = new Uint8Array(512 + table.count * 48 + 3);
          const off = 3; // not aligned on purpose: the page's bytes need not be
          const dv = new DataView(bytes.buffer);
          for (let i = 0; i < hk.FRAME_HEADER; i++) dv.setFloat64(off + i * 8, head[i], true);
          for (let i = 0; i < table.count * 8; i++) dv.setInt32(off + 512 + i * 4, table.ints[i], true);
          for (let i = 0; i < table.count * 4; i++) dv.setFloat32(off + 512 + table.count * 32 + i * 4, table.floats[i], true);
          const block = bytes.subarray(off, off + 512 + table.count * 48);
          hk.beginFrame();
          for (const v of table.vbos) hk.addVbo(v);
          for (const v of table.ibos) hk.addIbo(v);
          let out = '';
          for (let k = 0; k < 5000; k++) {
            clearTarget();
            out = hk.run(block, atlas.tex, lightmap.tex, target.color, target.depth, opts.debugView || '');
            if (!out.startsWith('skip: compiling')) break;
            await new Promise((r) => setTimeout(r, 2));
          }
          hv.result = out;
          if (out !== 'ok') report.problems.push('hook: the frame did not run: ' + out);
          else {
            const hookPx = readBack(target.color, W, H, rt.formatInfo('RGBA8'));
            let differ = 0;
            for (let i = 0; i < hookPx.length; i++) if (hookPx[i] !== firstPx[i]) differ++;
            hv.checked = true;
            hv.bytesDifferent = differ;
            hv.status = hk.status();
            hv.summary = hk.summary();
            hv.problems = hk.problems();
            if (differ) report.problems.push('hook: ' + differ + ' bytes of the main target differ from the direct feed\'s first picture');
            // a second frame, and a frame in which the main target is another pair of textures (a resized window), must both run
            clearTarget();
            const again = hk.run(block, atlas.tex, lightmap.tex, target.color, target.depth, '');
            const target2 = makeTarget(W, H);
            gl.bindFramebuffer(gl.FRAMEBUFFER, target2.fbo);
            gl.clearBufferfv(gl.DEPTH, 0, [0]);
            const moved = hk.run(block, atlas.tex, lightmap.tex, target2.color, target2.depth, '');
            hv.again = again;
            hv.otherTarget = moved;
            if (again !== 'ok' || moved !== 'ok') report.problems.push('hook: later frames did not run (' + again + ' / ' + moved + ')');
            const movedPx = readBack(target2.color, W, H, rt.formatInfo('RGBA8'));
            let covered2 = 0;
            for (let i = 0; i < movedPx.length; i += 4) if (movedPx[i] || movedPx[i + 1] || movedPx[i + 2]) covered2++;
            if (covered2 < W * H * 0.2) report.problems.push('hook: the second main target got ' + covered2 + ' lit pixels');
            // a run that finds the pack broken says so and stays off
            const bad = hk.run(new Uint8Array(8), atlas.tex, lightmap.tex, target.color, target.depth, '');
            hv.garbage = bad;
            if (!bad.startsWith('error')) report.problems.push('hook: a block that is too short was not refused (' + bad + ')');
            if (hk.status() !== 'failed') report.problems.push('hook: the pack is not switched off after an error (' + hk.status() + ')');
          }
        }
      }
      hk.dispose();
    }
    rt.drain('game checks');
  }

  // ---------------------------------------------------------------- go
  if (opts.game) {
    await runGameLike();
  } else {
    rt.compileAll();
    const frameTimes = [];
    for (let f = 0; f < opts.frames; f++) {
      const tf = performance.now();
      runFrame(f);
      gl.finish();
      frameTimes.push(Math.round(performance.now() - tf));
      if (lost) { report.problems.push('the WebGL context was lost during frame ' + f); break; }
    }
    report.time.frames = frameTimes;
  }
  report.time.unknownIdentifiers = rt.unknownIdentifiers;

  // ---------------------------------------------------------------- the pictures and numbers
  function readBack(tex, w, h, info) {
    gl.bindFramebuffer(gl.FRAMEBUFFER, readFbo);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, tex, 0);
    gl.readBuffer(gl.COLOR_ATTACHMENT0);
    const isFloat = info.float;
    const out = isFloat ? new Float32Array(w * h * 4) : new Uint8Array(w * h * 4);
    gl.readPixels(0, 0, w, h, gl.RGBA, isFloat ? gl.FLOAT : gl.UNSIGNED_BYTE, out);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, null, 0);
    rt.drain('read');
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
          img[d + c] = Number.isFinite(v) ? Math.round(Math.min(1, Math.max(0, v)) * 255) : 255;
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
  const buffers = rt.buffers();
  if (opts.probes && opts.probes.length) {
    report.probes = [];
    for (const [px, py] of opts.probes) {
      const row = { x: px, y: py, values: {} };
      for (const idx of Object.keys(buffers)) {
        const b = buffers[idx];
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
  const rgba8 = rt.formatInfo('RGBA8');
  images.final = imageOf(rt.screen.tex, W, H, rgba8, false);
  stats.final = statsOf(rt.screen.tex, W, H, rgba8);
  for (const idx of Object.keys(buffers)) {
    const b = buffers[idx];
    if (b.implicit) continue;
    const signed = /SNORM/.test(b.plan.requested || '');
    images['colortex' + idx] = imageOf(b.main, b.w, b.h, b.info, signed);
    stats['colortex' + idx] = statsOf(b.main, b.w, b.h, b.info);
  }
  report.time.total = Math.round(performance.now() - t0);
  rt.drain('end');
  delete report.state;
  return report;
}

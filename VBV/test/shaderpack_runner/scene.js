'use strict';
// A small synthetic world for the stand-alone shader pack runner: terrain with a pond, trees and a hut with lights in it, a
// sky dome with stars, a sun and a moon, and one box standing in for a mob. Built from nothing but arithmetic, so the pictures
// do not depend on any game or pack asset. Vertices are camera-relative, the way the game will hand them to the programs.
//
// Vertex layout (28 floats): position 3, colour 4, normal 3, texcoord 2, lightmap 2 (0..240), mc_Entity 4, mc_midTexCoord 2,
// at_tangent 4, at_midBlock 4.

const { M, V } = globalThis.VbvPack;

const FLOATS = 28;
const ATLAS = 256;
const TILE = 16;

// ---- the tiles of the texture atlas ----
const TILES = ['stone', 'grass_top', 'grass_side', 'dirt', 'sand', 'log_side', 'log_top', 'leaves', 'planks', 'glowstone', 'iron',
  'gold', 'water', 'glass', 'torch', 'lava', 'netherrack', 'sea_lantern', 'sun', 'moon', 'entity'];
const TILE_INDEX = {};
TILES.forEach((n, i) => { TILE_INDEX[n] = i; });

function mulberry32(seed) {
  let a = seed >>> 0;
  return function () {
    a = (a + 0x6D2B79F5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** The atlas as RGBA bytes, ATLAS x ATLAS, tiles of 16 pixels. */
function makeAtlasPixels() {
  const px = new Uint8Array(ATLAS * ATLAS * 4);
  const rnd = mulberry32(12345);
  const put = (tile, x, y, r, g, b, a) => {
    const tx = (tile % 16) * TILE + x, ty = Math.floor(tile / 16) * TILE + y;
    const o = (ty * ATLAS + tx) * 4;
    px[o] = Math.max(0, Math.min(255, r));
    px[o + 1] = Math.max(0, Math.min(255, g));
    px[o + 2] = Math.max(0, Math.min(255, b));
    px[o + 3] = a === undefined ? 255 : a;
  };
  const noisy = (tile, base, amp, fn) => {
    for (let y = 0; y < TILE; y++) {
      for (let x = 0; x < TILE; x++) {
        const n = (rnd() - 0.5) * 2 * amp;
        let c = [base[0] + n, base[1] + n, base[2] + n, 255];
        if (fn) c = fn(x, y, c, n) || c;
        put(tile, x, y, c[0], c[1], c[2], c[3]);
      }
    }
  };
  noisy(TILE_INDEX.stone, [125, 125, 125], 14);
  noisy(TILE_INDEX.grass_top, [150, 150, 150], 16); // grey, like the game's: the biome colour comes from the vertex colour
  noisy(TILE_INDEX.dirt, [124, 88, 58], 14);
  noisy(TILE_INDEX.grass_side, [124, 88, 58], 14, (x, y, c, n) => (y < 3 + (x * 7 % 3) ? [96 + n, 150 + n, 58 + n, 255] : null));
  noisy(TILE_INDEX.sand, [219, 207, 163], 8);
  noisy(TILE_INDEX.log_side, [102, 81, 50], 10, (x, y, c, n) => (x % 4 === 0 ? [c[0] - 28, c[1] - 24, c[2] - 18, 255] : null));
  noisy(TILE_INDEX.log_top, [150, 120, 74], 8, (x, y, c) => {
    const d = Math.max(Math.abs(x - 7.5), Math.abs(y - 7.5));
    return d > 6.5 ? [104, 83, 52, 255] : (Math.floor(d) % 2 ? [c[0] - 18, c[1] - 14, c[2] - 10, 255] : null);
  });
  noisy(TILE_INDEX.leaves, [175, 175, 175], 30); // grey too
  noisy(TILE_INDEX.planks, [162, 130, 78], 8, (x, y, c) => (y % 8 === 0 ? [c[0] - 30, c[1] - 26, c[2] - 20, 255] : null));
  noisy(TILE_INDEX.glowstone, [230, 190, 100], 24);
  noisy(TILE_INDEX.iron, [215, 215, 215], 6, (x, y, c) => (x === 0 || y === 0 || x === 15 || y === 15 ? [c[0] - 30, c[1] - 30, c[2] - 30, 255] : null));
  noisy(TILE_INDEX.gold, [246, 208, 61], 8, (x, y, c) => (x === 0 || y === 0 || x === 15 || y === 15 ? [c[0] - 40, c[1] - 40, c[2] - 20, 255] : null));
  noisy(TILE_INDEX.water, [48, 90, 220], 10, (x, y, c) => [c[0], c[1], c[2], 190]);
  noisy(TILE_INDEX.glass, [200, 230, 240], 4, (x, y, c) => (x === 0 || y === 0 || x === 15 || y === 15 ? [230, 245, 250, 255] : [c[0], c[1], c[2], 70]));
  noisy(TILE_INDEX.torch, [240, 190, 80], 20);
  noisy(TILE_INDEX.lava, [230, 90, 20], 40);
  noisy(TILE_INDEX.netherrack, [110, 52, 52], 18);
  noisy(TILE_INDEX.sea_lantern, [200, 225, 220], 14);
  noisy(TILE_INDEX.entity, [170, 90, 90], 10);
  // sun and moon: a soft disc with an opaque core
  for (const [name, col, hard] of [['sun', [255, 245, 200], 1.0], ['moon', [220, 226, 240], 0.8]]) {
    for (let y = 0; y < TILE; y++) {
      for (let x = 0; x < TILE; x++) {
        const d = Math.hypot(x - 7.5, y - 7.5) / 8;
        const a = Math.max(0, Math.min(1, (1 - d) * 4 * hard));
        put(TILE_INDEX[name], x, y, col[0], col[1], col[2], Math.round(a * 255));
      }
    }
  }
  return px;
}

/** The vanilla-style light map: 16 x 16, block light along x, sky light along y, as RGBA bytes. */
function makeLightmapPixels(skyBrightness) {
  const px = new Uint8Array(16 * 16 * 4);
  for (let sky = 0; sky < 16; sky++) {
    for (let block = 0; block < 16; block++) {
      const b = Math.pow(block / 15, 1.6) * 0.95 + 0.05 * (block / 15);
      const s = Math.pow(sky / 15, 1.6) * skyBrightness;
      const r = Math.min(1, b * 1.0 + s * 0.95 + 0.04);
      const g = Math.min(1, b * 0.82 + s * 0.97 + 0.04);
      const bl = Math.min(1, b * 0.55 + s * 1.0 + 0.05);
      const o = (sky * 16 + block) * 4;
      px[o] = Math.round(r * 255); px[o + 1] = Math.round(g * 255); px[o + 2] = Math.round(bl * 255); px[o + 3] = 255;
    }
  }
  return px;
}

// ---- the blocks ----
// kind: solid (opaque terrain), trans (water and glass, drawn with the translucent pass)
function blockTable(ids) {
  const id = (n) => (ids && ids[n] !== undefined ? ids[n] : 0);
  return [
    null,
    { name: 'stone', tiles: ['stone', 'stone', 'stone'], kind: 'solid', id: id('stone') },
    { name: 'grass_block', tiles: ['grass_top', 'dirt', 'grass_side'], kind: 'solid', id: id('grass_block'), tint: [0.55, 0.78, 0.36], tintTop: true },
    { name: 'dirt', tiles: ['dirt', 'dirt', 'dirt'], kind: 'solid', id: id('dirt') },
    { name: 'sand', tiles: ['sand', 'sand', 'sand'], kind: 'solid', id: id('sand') },
    { name: 'oak_log', tiles: ['log_top', 'log_top', 'log_side'], kind: 'solid', id: id('oak_log') },
    { name: 'oak_leaves', tiles: ['leaves', 'leaves', 'leaves'], kind: 'solid', id: id('oak_leaves'), tint: [0.45, 0.74, 0.28], tintAll: true },
    { name: 'oak_planks', tiles: ['planks', 'planks', 'planks'], kind: 'solid', id: id('oak_planks') },
    { name: 'glowstone', tiles: ['glowstone', 'glowstone', 'glowstone'], kind: 'solid', id: id('glowstone'), light: 15 },
    { name: 'iron_block', tiles: ['iron', 'iron', 'iron'], kind: 'solid', id: id('iron_block') },
    { name: 'gold_block', tiles: ['gold', 'gold', 'gold'], kind: 'solid', id: id('gold_block') },
    { name: 'water', tiles: ['water', 'water', 'water'], kind: 'trans', id: id('water'), tint: [0.25, 0.45, 1.0], tintAll: true },
    { name: 'glass', tiles: ['glass', 'glass', 'glass'], kind: 'trans', id: id('glass') },
    { name: 'lava', tiles: ['lava', 'lava', 'lava'], kind: 'solid', id: id('lava'), light: 15 },
    { name: 'netherrack', tiles: ['netherrack', 'netherrack', 'netherrack'], kind: 'solid', id: id('netherrack') },
    { name: 'sea_lantern', tiles: ['sea_lantern', 'sea_lantern', 'sea_lantern'], kind: 'solid', id: id('sea_lantern'), light: 15 },
  ];
}
const B = { AIR: 0, STONE: 1, GRASS: 2, DIRT: 3, SAND: 4, LOG: 5, LEAVES: 6, PLANKS: 7, GLOWSTONE: 8, IRON: 9, GOLD: 10, WATER: 11, GLASS: 12, LAVA: 13, NETHERRACK: 14, LANTERN: 15 };

const FACES = [
  { n: [0, 1, 0], t: [1, 0, 0], b: [0, 0, -1], shade: 1.0, tile: 0 },
  { n: [0, -1, 0], t: [1, 0, 0], b: [0, 0, 1], shade: 0.5, tile: 1 },
  { n: [1, 0, 0], t: [0, 0, -1], b: [0, 1, 0], shade: 0.6, tile: 2 },
  { n: [-1, 0, 0], t: [0, 0, 1], b: [0, 1, 0], shade: 0.6, tile: 2 },
  { n: [0, 0, 1], t: [1, 0, 0], b: [0, 1, 0], shade: 0.8, tile: 2 },
  { n: [0, 0, -1], t: [-1, 0, 0], b: [0, 1, 0], shade: 0.8, tile: 2 },
];
const CORNERS = [[-1, -1], [1, -1], [1, 1], [-1, 1]];

class MeshBuilder {
  constructor() { this.data = []; }
  get vertexCount() { return this.data.length / FLOATS; }
  vertex(p, c, n, uv, lm, ent, mid, tan, midBlock) {
    this.data.push(p[0], p[1], p[2], c[0], c[1], c[2], c[3], n[0], n[1], n[2], uv[0], uv[1], lm[0], lm[1],
      ent[0], ent[1], ent[2], ent[3], mid[0], mid[1], tan[0], tan[1], tan[2], tan[3], midBlock[0], midBlock[1], midBlock[2], midBlock[3]);
  }
  quad(v0, v1, v2, v3) {
    for (const v of [v0, v1, v2, v0, v2, v3]) this.vertex(...v);
  }
  float32() { return new Float32Array(this.data); }
}

function hash2(x, z, seed) {
  let h = Math.imul(x | 0, 374761393) + Math.imul(z | 0, 668265263) + Math.imul(seed | 0, 2147483647);
  h = Math.imul(h ^ (h >>> 13), 1274126177);
  return ((h ^ (h >>> 16)) >>> 0) / 4294967296;
}
function valueNoise(x, z, seed) {
  const x0 = Math.floor(x), z0 = Math.floor(z);
  const fx = x - x0, fz = z - z0;
  const sx = fx * fx * (3 - 2 * fx), sz = fz * fz * (3 - 2 * fz);
  const a = hash2(x0, z0, seed), b = hash2(x0 + 1, z0, seed), c = hash2(x0, z0 + 1, seed), d = hash2(x0 + 1, z0 + 1, seed);
  return a + (b - a) * sx + (c - a) * sz + (a - b - c + d) * sx * sz;
}

/**
 * Builds the world. Returns {meshes: {solid, trans, entity}, grid info, sun/moon data}. `ids` maps block names to the ids the pack
 * gives them (block.properties), `settings.separateAo` chooses where the ambient occlusion goes (colour alpha or into the colour).
 */
function buildWorld(ids, settings, camera) {
  const NX = 40, NY = 32, NZ = 40, Y0 = 40;
  const table = blockTable(ids);
  const grid = new Uint8Array(NX * NY * NZ);
  const at = (x, y, z) => (x < 0 || y < 0 || z < 0 || x >= NX || y >= NY || z >= NZ ? -1 : grid[(y * NZ + z) * NX + x]);
  const set = (x, y, z, v) => { if (x >= 0 && y >= 0 && z >= 0 && x < NX && y < NY && z < NZ) grid[(y * NZ + z) * NX + x] = v; };
  const WATER_LEVEL = 19; // grid y of the top water block
  const heights = [];
  for (let z = 0; z < NZ; z++) {
    for (let x = 0; x < NX; x++) {
      let h = 23 + Math.round((valueNoise(x / 9, z / 9, 7) - 0.5) * 6 + (valueNoise(x / 4, z / 4, 3) - 0.5) * 2);
      const dpond = Math.hypot(x - 27, z - 14);
      if (dpond < 7) h = Math.min(h, 17 + Math.round(dpond / 3));
      heights.push(h);
      for (let y = 0; y <= h; y++) {
        let b = B.STONE;
        if (y === h) b = h <= WATER_LEVEL + 1 ? B.SAND : B.GRASS;
        else if (y >= h - 3) b = h <= WATER_LEVEL + 1 ? B.SAND : B.DIRT;
        set(x, y, z, b);
      }
      for (let y = h + 1; y <= WATER_LEVEL; y++) set(x, y, z, B.WATER);
    }
  }
  const hAt = (x, z) => heights[z * NX + x];
  // trees
  for (const [tx, tz] of [[8, 22], [31, 28], [16, 31], [34, 6]]) {
    const h = hAt(tx, tz);
    if (h <= WATER_LEVEL + 1) continue;
    for (let y = 1; y <= 4; y++) set(tx, h + y, tz, B.LOG);
    for (let dy = 3; dy <= 6; dy++) {
      const r = dy >= 6 ? 1 : 2;
      for (let dz = -r; dz <= r; dz++) {
        for (let dx = -r; dx <= r; dx++) {
          if (Math.abs(dx) === r && Math.abs(dz) === r && (dy === 6 || hash2(tx + dx, tz + dz + dy, 5) < 0.4)) continue;
          if (at(tx + dx, h + dy, tz + dz) === B.AIR) set(tx + dx, h + dy, tz + dz, B.LEAVES);
        }
      }
    }
  }
  // a hut with a glass window, a glowstone lamp and a sea lantern inside
  const hx = 12, hz = 11, hh = Math.max(hAt(hx, hz), hAt(hx + 4, hz + 4));
  for (let z = 0; z <= 4; z++) {
    for (let x = 0; x <= 4; x++) {
      for (let y = 0; y <= 4; y++) {
        const edge = x === 0 || x === 4 || z === 0 || z === 4;
        const roof = y === 4;
        const floor = y === 0;
        let b = B.AIR;
        if (floor) b = B.PLANKS;
        else if (roof || edge) b = B.PLANKS;
        set(hx + x, hh + y, hz + z, b);
      }
    }
  }
  // the floor rests on the ground: fill under it
  for (let z = 0; z <= 4; z++) {
    for (let x = 0; x <= 4; x++) {
      for (let y = hh - 1; y > 0; y--) {
        const c = at(hx + x, y, hz + z);
        if (c !== B.AIR && c !== B.WATER) break;
        set(hx + x, y, hz + z, B.DIRT);
      }
    }
  }
  for (let y = 1; y <= 3; y++) for (let x = 0; x <= 4; x++) for (let z = 0; z <= 4; z++) if (x > 0 && x < 4 && z > 0 && z < 4) set(hx + x, hh + y, hz + z, B.AIR);
  set(hx + 2, hh + 1, hz, B.AIR); set(hx + 2, hh + 2, hz, B.AIR); // door
  for (const y of [2, 3]) set(hx + 4, hh + y, hz + 2, B.GLASS); // window
  set(hx + 2, hh + 3, hz + 2, B.GLOWSTONE);
  set(hx + 3, hh + 1, hz + 3, B.LANTERN);
  // things on the ground
  const gx = 22, gz = 24;
  set(gx, hAt(gx, gz) + 1, gz, B.GOLD);
  set(gx + 1, hAt(gx + 1, gz) + 1, gz, B.IRON);
  set(gx + 2, hAt(gx + 2, gz) + 1, gz, B.NETHERRACK);
  set(gx + 3, hAt(gx + 3, gz) + 1, gz, B.LAVA);
  set(gx + 3, hAt(gx + 3, gz) + 2, gz, B.GLASS);

  // light: block light from emitters, sky light from the open sky, both spread one step per block through anything not opaque
  const opaque = (v) => v > 0 && table[v].kind === 'solid';
  const blockL = new Uint8Array(NX * NY * NZ), skyL = new Uint8Array(NX * NY * NZ);
  const idx = (x, y, z) => (y * NZ + z) * NX + x;
  const flood = (L, seeds) => {
    const q = seeds.slice();
    for (let h = 0; h < q.length; h++) {
      const [x, y, z] = q[h];
      const v = L[idx(x, y, z)];
      if (v <= 1) continue;
      for (const f of FACES) {
        const nx = x + f.n[0], ny = y + f.n[1], nz = z + f.n[2];
        const nb = at(nx, ny, nz);
        if (nb < 0 || opaque(nb)) continue;
        if (L[idx(nx, ny, nz)] >= v - 1) continue;
        L[idx(nx, ny, nz)] = v - 1;
        q.push([nx, ny, nz]);
      }
    }
  };
  const bSeeds = [], sSeeds = [];
  for (let y = 0; y < NY; y++) for (let z = 0; z < NZ; z++) for (let x = 0; x < NX; x++) {
    const v = grid[idx(x, y, z)];
    if (v > 0 && table[v].light) { blockL[idx(x, y, z)] = table[v].light; bSeeds.push([x, y, z]); }
  }
  for (let z = 0; z < NZ; z++) for (let x = 0; x < NX; x++) {
    for (let y = NY - 1; y >= 0; y--) {
      if (opaque(grid[idx(x, y, z)])) break;
      skyL[idx(x, y, z)] = 15;
      sSeeds.push([x, y, z]);
    }
  }
  flood(blockL, bSeeds);
  flood(skyL, sSeeds);

  const meshes = { solid: new MeshBuilder(), trans: new MeshBuilder(), entity: new MeshBuilder() };
  const separateAo = !!(settings && String(settings.separateAo) === 'true');
  const lightOf = (x, y, z) => {
    if (x < 0 || y < 0 || z < 0 || x >= NX || y >= NY || z >= NZ) return [0, y >= NY ? 15 : 12];
    return [blockL[idx(x, y, z)], skyL[idx(x, y, z)]];
  };
  const cam = camera;
  for (let y = 0; y < NY; y++) {
    for (let z = 0; z < NZ; z++) {
      for (let x = 0; x < NX; x++) {
        const v = grid[idx(x, y, z)];
        if (!v) continue;
        const blk = table[v];
        for (let fi = 0; fi < 6; fi++) {
          const f = FACES[fi];
          const nb = at(x + f.n[0], y + f.n[1], z + f.n[2]);
          let draw;
          if (nb < 0) draw = false;
          else if (blk.kind === 'solid') draw = nb === 0 || table[nb].kind === 'trans';
          else draw = nb === 0 || (v === B.GLASS && nb === B.WATER); // water does not draw against glass, glass does against water
          if (!draw) continue;
          const mesh = blk.kind === 'solid' ? meshes.solid : meshes.trans;
          const tileName = blk.tiles[fi === 0 ? 0 : fi === 1 ? 1 : 2];
          const tile = TILE_INDEX[tileName];
          const col = tile % 16, row = Math.floor(tile / 16);
          const mid = [(col + 0.5) / 16, (row + 0.5) / 16];
          const lm0 = lightOf(x + f.n[0], y + f.n[1], z + f.n[2]);
          const lm = [Math.min(240, lm0[0] * 16), Math.min(240, lm0[1] * 16)];
          const centre = [x + 0.5, y + Y0 + 0.5, z + 0.5];
          const fc = V.add(centre, V.mul(f.n, 0.5));
          const tint = blk.tint && (blk.tintAll || (blk.tintTop && fi === 0)) ? blk.tint : [1, 1, 1];
          const verts = CORNERS.map(([su, sv]) => {
            const p = V.add(fc, V.add(V.mul(f.t, su * 0.5), V.mul(f.b, sv * 0.5)));
            // vertex ambient occlusion from the three neighbours at this corner
            const s1 = opaque(at(x + f.n[0] + f.t[0] * su, y + f.n[1] + f.t[1] * su, z + f.n[2] + f.t[2] * su)) ? 1 : 0;
            const s2 = opaque(at(x + f.n[0] + f.b[0] * sv, y + f.n[1] + f.b[1] * sv, z + f.n[2] + f.b[2] * sv)) ? 1 : 0;
            const c3 = opaque(at(x + f.n[0] + f.t[0] * su + f.b[0] * sv, y + f.n[1] + f.t[1] * su + f.b[1] * sv, z + f.n[2] + f.t[2] * su + f.b[2] * sv)) ? 1 : 0;
            const ao = s1 && s2 ? 0 : 3 - (s1 + s2 + c3);
            const aof = blk.kind === 'solid' ? 0.5 + ao / 6 : 1;
            const u = (su + 1) / 2, vv = 1 - (sv + 1) / 2;
            const c = separateAo ? [tint[0], tint[1], tint[2], aof] : [tint[0] * aof * f.shade, tint[1] * aof * f.shade, tint[2] * aof * f.shade, blk.kind === 'trans' && v === B.WATER ? 0.75 : 1];
            return [
              [p[0] - cam[0], p[1] - cam[1], p[2] - cam[2]], c, f.n,
              [(col + u * 0.998 + 0.001) / 16, (row + vv * 0.998 + 0.001) / 16], lm,
              [blk.id, 0, 0, 0], mid, [f.t[0], f.t[1], f.t[2], 1],
              [(p[0] - centre[0]) * 64, (p[1] - centre[1]) * 64, (p[2] - centre[2]) * 64, blk.light || 0],
            ];
          });
          if (separateAo && blk.kind === 'trans' && v === B.WATER) for (const vt of verts) vt[1][3] = 0.75;
          mesh.quad(verts[0], verts[1], verts[2], verts[3]);
        }
      }
    }
  }

  // one box that stands for a mob, on the ground next to the pond
  const ex = 20.5, ez = 20.5, ey = hAt(20, 20) + 1 + Y0;
  const w = 0.3, ht = 1.8, tile = TILE_INDEX.entity;
  const ecol = tile % 16, erow = Math.floor(tile / 16);
  const half = (a) => Math.abs(a[0]) * w + Math.abs(a[1]) * ht / 2 + Math.abs(a[2]) * w;
  const ecentre = [ex, ey + ht / 2, ez];
  for (const f of FACES) {
    const verts = CORNERS.map(([su, sv]) => {
      const p = V.add(V.add(ecentre, V.mul(f.n, half(f.n))), V.add(V.mul(f.t, su * half(f.t)), V.mul(f.b, sv * half(f.b))));
      const u = (su + 1) / 2, vv = 1 - (sv + 1) / 2;
      return [[p[0] - cam[0], p[1] - cam[1], p[2] - cam[2]], [1, 1, 1, 1], f.n, [(ecol + u) / 16, (erow + vv) / 16], [0, 200],
        [0, 0, 0, 0], [(ecol + 0.5) / 16, (erow + 0.5) / 16], [f.t[0], f.t[1], f.t[2], 1], [0, 0, 0, 0]];
    });
    meshes.entity.quad(verts[0], verts[1], verts[2], verts[3]);
  }
  return { meshes, size: [NX, NY, NZ], y0: Y0, heights, entity: [ex, ey, ez] };
}

/** The sky: a dome (vertex colours from `top` at the zenith to `horizon` at the rim) and some stars (white quads). */
function buildSky(top, horizon) {
  const dome = new MeshBuilder();
  const R = 100, SEG = 24, RINGS = 8;
  const pt = (ring, seg) => {
    const el = (ring / RINGS) * (Math.PI / 2);
    const az = (seg / SEG) * Math.PI * 2;
    const p = [R * Math.cos(el) * Math.cos(az), R * Math.sin(el), R * Math.cos(el) * Math.sin(az)];
    const k = Math.pow(1 - ring / RINGS, 2);
    const c = V.lerp(top, horizon, k);
    return [p, [c[0], c[1], c[2], 1], V.mul(V.normalize(p), -1), [0, 0], [0, 0], [0, 0, 0, 0], [0, 0], [1, 0, 0, 1], [0, 0, 0, 0]];
  };
  for (let r = 0; r < RINGS; r++) {
    for (let s = 0; s < SEG; s++) {
      const a = pt(r, s), b = pt(r, s + 1), c = pt(r + 1, s + 1), d = pt(r + 1, s);
      dome.quad(a, b, c, d);
    }
  }
  // below the horizon: the same horizon colour, so a low camera does not see the clear colour
  const below = new MeshBuilder();
  for (let s = 0; s < SEG; s++) {
    const a = pt(0, s), b = pt(0, s + 1);
    const lo = (p) => [[p[0][0], -R, p[0][2]], p[1], p[2], p[3], p[4], p[5], p[6], p[7], p[8]];
    below.quad(a, lo(a), lo(b), b);
  }
  const stars = new MeshBuilder();
  const rnd = mulberry32(99);
  for (let i = 0; i < 400; i++) {
    const y = rnd() * 1.6 - 0.1;
    const th = rnd() * Math.PI * 2;
    const rr = Math.sqrt(Math.max(0, 1 - y * y));
    let dir = V.normalize([rr * Math.cos(th), y, rr * Math.sin(th)]);
    const t = V.normalize(V.cross(dir, [0, 1, 0.001]));
    const b = V.cross(dir, t);
    const size = 0.25 + rnd() * 0.4;
    const c = V.mul(dir, 95);
    const mk = (su, sv) => {
      const p = V.add(c, V.add(V.mul(t, su * size), V.mul(b, sv * size)));
      return [p, [1, 1, 1, 1], V.mul(dir, -1), [0, 0], [0, 0], [0, 0, 0, 0], [0, 0], [1, 0, 0, 1], [0, 0, 0, 0]];
    };
    stars.quad(mk(-1, -1), mk(1, -1), mk(1, 1), mk(-1, 1));
  }
  return { dome: dome, below: below, stars: stars };
}

/** A quad of the atlas tile `tile` at `dir` (unit vector, camera-relative), `size` blocks across, 100 blocks away. */
function buildSkyQuad(dir, tile, size, tint) {
  const m = new MeshBuilder();
  let up = Math.abs(dir[1]) > 0.99 ? [1, 0, 0] : [0, 1, 0];
  const t = V.normalize(V.cross(up, dir));
  const b = V.cross(dir, t);
  const c = V.mul(dir, 96);
  const col = tile % 16, row = Math.floor(tile / 16);
  const mk = (su, sv) => {
    const p = V.add(c, V.add(V.mul(t, su * size), V.mul(b, sv * size)));
    const u = (su + 1) / 2, v = 1 - (sv + 1) / 2;
    return [p, tint, V.mul(dir, -1), [(col + u) / 16, (row + v) / 16], [0, 0], [0, 0, 0, 0], [(col + 0.5) / 16, (row + 0.5) / 16], [1, 0, 0, 1], [0, 0, 0, 0]];
  };
  m.quad(mk(-1, -1), mk(1, -1), mk(1, 1), mk(-1, 1));
  return m;
}

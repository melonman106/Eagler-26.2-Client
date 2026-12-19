// Small matrix and vector helpers for the shader pack runtime. Matrices are column-major arrays of 16 numbers,
// the way GL wants them: element (row r, column c) is m[c * 4 + r]. No game code, no dependencies.
// Part of the in-page runtime: loaded by script tag (test runner) or by eval (game); exports to globalThis.VbvPack.
(function () {
'use strict';

const M = {
  identity() {
    const m = new Float64Array(16);
    m[0] = m[5] = m[10] = m[15] = 1;
    return m;
  },

  /** a * b */
  mul(a, b) {
    const o = new Float64Array(16);
    for (let c = 0; c < 4; c++) {
      for (let r = 0; r < 4; r++) {
        let s = 0;
        for (let k = 0; k < 4; k++) s += a[k * 4 + r] * b[c * 4 + k];
        o[c * 4 + r] = s;
      }
    }
    return o;
  },

  perspective(fovyRad, aspect, near, far) {
    const f = 1 / Math.tan(fovyRad / 2);
    const m = new Float64Array(16);
    m[0] = f / aspect;
    m[5] = f;
    m[10] = (far + near) / (near - far);
    m[11] = -1;
    m[14] = (2 * far * near) / (near - far);
    return m;
  },

  ortho(l, r, b, t, n, f) {
    const m = M.identity();
    m[0] = 2 / (r - l);
    m[5] = 2 / (t - b);
    m[10] = -2 / (f - n);
    m[12] = -(r + l) / (r - l);
    m[13] = -(t + b) / (t - b);
    m[14] = -(f + n) / (f - n);
    return m;
  },

  translate(x, y, z) {
    const m = M.identity();
    m[12] = x;
    m[13] = y;
    m[14] = z;
    return m;
  },

  scale(x, y, z) {
    const m = M.identity();
    m[0] = x;
    m[5] = y;
    m[10] = z;
    return m;
  },

  rotateX(a) {
    const m = M.identity();
    const c = Math.cos(a), s = Math.sin(a);
    m[5] = c; m[9] = -s; m[6] = s; m[10] = c;
    return m;
  },

  rotateY(a) {
    const m = M.identity();
    const c = Math.cos(a), s = Math.sin(a);
    m[0] = c; m[8] = s; m[2] = -s; m[10] = c;
    return m;
  },

  rotateZ(a) {
    const m = M.identity();
    const c = Math.cos(a), s = Math.sin(a);
    m[0] = c; m[4] = -s; m[1] = s; m[5] = c;
    return m;
  },

  /** Rotation-only view matrix looking along `forward` with +Y up (the camera sits at the origin). */
  lookRotation(forward, up) {
    const f = V.normalize(forward);
    let s = V.cross(f, up || [0, 1, 0]);
    if (V.length(s) < 1e-6) s = [1, 0, 0];
    s = V.normalize(s);
    const u = V.cross(s, f);
    const m = M.identity();
    m[0] = s[0]; m[4] = s[1]; m[8] = s[2];
    m[1] = u[0]; m[5] = u[1]; m[9] = u[2];
    m[2] = -f[0]; m[6] = -f[1]; m[10] = -f[2];
    return m;
  },

  transpose(m) {
    const o = new Float64Array(16);
    for (let c = 0; c < 4; c++) for (let r = 0; r < 4; r++) o[r * 4 + c] = m[c * 4 + r];
    return o;
  },

  /** out = a * translate(x, y, z), with out and a allowed to be different arrays. */
  setTranslateMul(out, a, x, y, z) {
    for (let i = 0; i < 12; i++) out[i] = a[i];
    out[12] = a[0] * x + a[4] * y + a[8] * z + a[12];
    out[13] = a[1] * x + a[5] * y + a[9] * z + a[13];
    out[14] = a[2] * x + a[6] * y + a[10] * z + a[14];
    out[15] = a[3] * x + a[7] * y + a[11] * z + a[15];
    return out;
  },

  /**
   * out = translate(-x, -y, -z) * invBase. When invBase is the inverse of an affine view matrix, this is
   * the inverse of view * translate(x, y, z) without another 4x4 inverse.
   */
  setSectionInverse(out, invBase, x, y, z) {
    for (let i = 0; i < 12; i++) out[i] = invBase[i];
    const w = invBase[15];
    out[12] = invBase[12] - x * w;
    out[13] = invBase[13] - y * w;
    out[14] = invBase[14] - z * w;
    out[15] = w;
    return out;
  },

  /** General 4x4 inverse (cofactor expansion) into inv. Returns the identity for a singular matrix. */
  invertInto(m, inv) {
    inv[0] = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15] + m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10];
    inv[4] = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15] - m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10];
    inv[8] = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15] + m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9];
    inv[12] = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14] - m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9];
    inv[1] = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15] - m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10];
    inv[5] = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15] + m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10];
    inv[9] = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15] - m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9];
    inv[13] = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14] + m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9];
    inv[2] = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15] + m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6];
    inv[6] = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15] - m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6];
    inv[10] = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15] + m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5];
    inv[14] = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14] - m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5];
    inv[3] = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11] - m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6];
    inv[7] = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11] + m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6];
    inv[11] = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11] - m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5];
    inv[15] = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10] + m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5];
    const det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12];
    if (Math.abs(det) < 1e-30) {
      for (let i = 0; i < 16; i++) inv[i] = 0;
      inv[0] = inv[5] = inv[10] = inv[15] = 1;
      return inv;
    }
    for (let i = 0; i < 16; i++) inv[i] /= det;
    return inv;
  },

  /** General 4x4 inverse (cofactor expansion). Returns the identity for a singular matrix. */
  invert(m) {
    return M.invertInto(m, new Float64Array(16));
  },

  /** m * [x, y, z, w] */
  apply(m, p) {
    const x = p[0], y = p[1], z = p[2], w = p.length > 3 ? p[3] : 1;
    return [
      m[0] * x + m[4] * y + m[8] * z + m[12] * w,
      m[1] * x + m[5] * y + m[9] * z + m[13] * w,
      m[2] * x + m[6] * y + m[10] * z + m[14] * w,
      m[3] * x + m[7] * y + m[11] * z + m[15] * w,
    ];
  },

  /** The 3x3 upper-left block, column-major. */
  mat3(m) {
    return new Float64Array([m[0], m[1], m[2], m[4], m[5], m[6], m[8], m[9], m[10]]);
  },

  /** Inverse transpose of the upper-left 3x3 block (what gl_NormalMatrix is) into out. */
  normalMatrixInto(m, out) {
    const a00 = m[0], a10 = m[1], a20 = m[2];
    const a01 = m[4], a11 = m[5], a21 = m[6];
    const a02 = m[8], a12 = m[9], a22 = m[10];
    const c00 = a11 * a22 - a12 * a21;
    const c01 = a12 * a20 - a10 * a22;
    const c02 = a10 * a21 - a11 * a20;
    const c10 = a02 * a21 - a01 * a22;
    const c11 = a00 * a22 - a02 * a20;
    const c12 = a01 * a20 - a00 * a21;
    const c20 = a01 * a12 - a02 * a11;
    const c21 = a02 * a10 - a00 * a12;
    const c22 = a00 * a11 - a01 * a10;
    const det = a00 * c00 + a01 * c01 + a02 * c02;
    if (Math.abs(det) < 1e-30) {
      out[0] = out[4] = out[8] = 1; out[1] = out[2] = out[3] = out[5] = out[6] = out[7] = 0;
      return out;
    }
    const inv = 1 / det;
    out[0] = c00 * inv; out[1] = c10 * inv; out[2] = c20 * inv;
    out[3] = c01 * inv; out[4] = c11 * inv; out[5] = c21 * inv;
    out[6] = c02 * inv; out[7] = c12 * inv; out[8] = c22 * inv;
    return out;
  },

  /** Inverse transpose of the upper-left 3x3 block (what gl_NormalMatrix is). */
  normalMatrix(m) {
    return M.normalMatrixInto(m, new Float64Array(9));
  },

  /** True when m is an affine transform (bottom row 0 0 0 1) within floating-point error. */
  isAffine(m) {
    return Math.abs(m[3]) <= 1e-12 && Math.abs(m[7]) <= 1e-12 && Math.abs(m[11]) <= 1e-12 && Math.abs(m[15] - 1) <= 1e-9;
  },

  /** A mat4 holding only the 3x3 block of m (no translation). */
  mat3Embed(m) {
    const o = M.identity();
    for (let c = 0; c < 3; c++) for (let r = 0; r < 3; r++) o[c * 4 + r] = m[c * 4 + r];
    return o;
  },

  f32(m) {
    return new Float32Array(m);
  },
};

const V = {
  add: (a, b) => [a[0] + b[0], a[1] + b[1], a[2] + b[2]],
  sub: (a, b) => [a[0] - b[0], a[1] - b[1], a[2] - b[2]],
  mul: (a, s) => [a[0] * s, a[1] * s, a[2] * s],
  dot: (a, b) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2],
  cross: (a, b) => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]],
  length: (a) => Math.hypot(a[0], a[1], a[2]),
  normalize(a) {
    const l = Math.hypot(a[0], a[1], a[2]) || 1;
    return [a[0] / l, a[1] / l, a[2] / l];
  },
  lerp: (a, b, t) => [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t],
};

(globalThis.VbvPack = globalThis.VbvPack || {}).M = M;
globalThis.VbvPack.V = V;
})();

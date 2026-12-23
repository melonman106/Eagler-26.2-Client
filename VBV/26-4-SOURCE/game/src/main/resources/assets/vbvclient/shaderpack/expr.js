// The expression language of `uniform.float.NAME = ...` and `variable.float.NAME = ...` lines in shaders.properties, as far as
// the packs use it: numbers, names (with .x/.y/.z/.w, and .col.row for one element of a matrix: gbufferProjection.1.1),
// + - * / %, comparisons, && || !, and the functions if(), in(), smooth(), min, max, clamp, abs, sqrt, floor, ... and the
// vector makers vec2(a, b), vec3(...), vec4(...) for `uniform.vec2.NAME = ...` lines (they give an array of 2, 3 or 4 numbers).
// Booleans are 0 and 1. Names it cannot find evaluate to 0 and are listed in `unknown`.
// The same file runs in the test runner and in the game (the game does not need a Java copy: the pack's uniforms are evaluated
// in the page, next to the programs that use them). Exports to globalThis.VbvPack.
(function () {
'use strict';

const ExprLang = (() => {
  function tokenize(src) {
    const out = [];
    const re = /\s*(?:(\d+\.?\d*(?:[eE][+-]?\d+)?|\.\d+)|([A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z]+|\.\d+\.\d+)?)|(&&|\|\||<=|>=|==|!=|[-+*\/%<>!(),?:]))/y;
    let pos = 0;
    while (pos < src.length) {
      re.lastIndex = pos;
      const m = re.exec(src);
      if (!m) {
        if (/^\s*$/.test(src.slice(pos))) break;
        throw new Error('cannot read "' + src.slice(pos, pos + 12) + '" in: ' + src);
      }
      pos = re.lastIndex;
      if (m[1] !== undefined) out.push({ t: 'num', v: parseFloat(m[1]) });
      else if (m[2] !== undefined) out.push({ t: 'id', v: m[2] });
      else out.push({ t: 'op', v: m[3] });
    }
    return out;
  }

  // precedence climbing; returns a tree of nodes
  function parse(src) {
    const toks = tokenize(src);
    let i = 0;
    const peek = () => toks[i];
    const eat = (v) => {
      const t = toks[i];
      if (!t || t.v !== v) throw new Error('expected ' + v + ' in: ' + src);
      i++;
    };
    function ternary() {
      const c = binary(0);
      if (peek() && peek().t === 'op' && peek().v === '?') {
        i++;
        const a = ternary();
        eat(':');
        const b = ternary();
        return { k: 'fn', name: 'if', args: [c, a, b] };
      }
      return c;
    }
    const LEVELS = [['||'], ['&&'], ['==', '!='], ['<', '>', '<=', '>='], ['+', '-'], ['*', '/', '%']];
    function binary(level) {
      if (level >= LEVELS.length) return unary();
      let left = binary(level + 1);
      while (peek() && peek().t === 'op' && LEVELS[level].includes(peek().v)) {
        const op = toks[i++].v;
        left = { k: 'bin', op, a: left, b: binary(level + 1) };
      }
      return left;
    }
    function unary() {
      const t = peek();
      if (t && t.t === 'op' && (t.v === '-' || t.v === '!' || t.v === '+')) {
        i++;
        return { k: 'un', op: t.v, a: unary() };
      }
      return primary();
    }
    function primary() {
      const t = toks[i++];
      if (!t) throw new Error('unexpected end in: ' + src);
      if (t.t === 'num') return { k: 'num', v: t.v };
      if (t.t === 'op' && t.v === '(') {
        const e = ternary();
        eat(')');
        return e;
      }
      if (t.t === 'id') {
        if (peek() && peek().t === 'op' && peek().v === '(') {
          i++;
          const args = [];
          if (!(peek() && peek().v === ')')) {
            for (;;) {
              args.push(ternary());
              if (peek() && peek().v === ',') { i++; continue; }
              break;
            }
          }
          eat(')');
          return { k: 'fn', name: t.v, args };
        }
        return { k: 'id', name: t.v };
      }
      throw new Error('unexpected ' + t.v + ' in: ' + src);
    }
    const tree = ternary();
    if (i < toks.length) throw new Error('trailing "' + toks[i].v + '" in: ' + src);
    return tree;
  }

  function fill(a, n) {
    const out = [];
    for (const x of a) if (Array.isArray(x)) out.push(...x); else out.push(x);
    if (out.length === 1) while (out.length < n) out.push(out[0]);
    while (out.length < n) out.push(0);
    return out.slice(0, n);
  }

  const FN = {
    sin: Math.sin, cos: Math.cos, tan: Math.tan, asin: Math.asin, acos: Math.acos, atan: Math.atan,
    sqrt: Math.sqrt, abs: Math.abs, floor: Math.floor, ceil: Math.ceil, exp: Math.exp, log: Math.log,
    round: Math.round, signum: Math.sign, log10: Math.log10,
    frac: (x) => x - Math.floor(x), fract: (x) => x - Math.floor(x),
    toRad: (x) => (x * Math.PI) / 180, toDeg: (x) => (x * 180) / Math.PI,
    min: (...a) => Math.min(...a), max: (...a) => Math.max(...a),
    clamp: (x, a, b) => Math.min(Math.max(x, a), b),
    lerp: (a, b, t) => a + (b - a) * t,
    pow: Math.pow, atan2: Math.atan2, fmod: (a, b) => a % b,
    // vector makers: a single value fills every slot, like GLSL
    vec2: (...a) => fill(a, 2), vec3: (...a) => fill(a, 3), vec4: (...a) => fill(a, 4),
    ivec2: (...a) => fill(a, 2).map(Math.trunc), ivec3: (...a) => fill(a, 3).map(Math.trunc), ivec4: (...a) => fill(a, 4).map(Math.trunc),
    equals: (a, b, eps) => (Math.abs(a - b) <= eps ? 1 : 0),
    between: (x, a, b) => (x >= a && x <= b ? 1 : 0),
  };

  /**
   * ctx: { get(name) -> number|undefined, dt, smooth: Map, unknown: Set }
   * Evaluates one tree.
   */
  function evaluate(node, ctx) {
    switch (node.k) {
      case 'num': return node.v;
      case 'id': {
        const v = ctx.get(node.name);
        if (v === undefined || v === null) {
          ctx.unknown.add(node.name);
          return 0;
        }
        return typeof v === 'boolean' ? (v ? 1 : 0) : v;
      }
      case 'un': {
        const a = evaluate(node.a, ctx);
        return node.op === '-' ? -a : node.op === '!' ? (a ? 0 : 1) : a;
      }
      case 'bin': {
        // && and || short-circuit like the original
        if (node.op === '&&') return evaluate(node.a, ctx) && evaluate(node.b, ctx) ? 1 : 0;
        if (node.op === '||') return evaluate(node.a, ctx) || evaluate(node.b, ctx) ? 1 : 0;
        const a = evaluate(node.a, ctx), b = evaluate(node.b, ctx);
        switch (node.op) {
          case '+': return a + b;
          case '-': return a - b;
          case '*': return a * b;
          case '/': return b === 0 ? 0 : a / b;
          case '%': return b === 0 ? 0 : a % b;
          case '<': return a < b ? 1 : 0;
          case '>': return a > b ? 1 : 0;
          case '<=': return a <= b ? 1 : 0;
          case '>=': return a >= b ? 1 : 0;
          case '==': return a === b ? 1 : 0;
          case '!=': return a !== b ? 1 : 0;
          default: throw new Error('operator ' + node.op);
        }
      }
      case 'fn': {
        const n = node.name;
        if (n === 'if') {
          // if(c1, v1, c2, v2, ..., else)
          const a = node.args;
          let k = 0;
          for (; k + 1 < a.length; k += 2) if (evaluate(a[k], ctx)) return evaluate(a[k + 1], ctx);
          return k < a.length ? evaluate(a[k], ctx) : 0;
        }
        if (n === 'in') {
          const x = evaluate(node.args[0], ctx);
          for (let k = 1; k < node.args.length; k++) if (evaluate(node.args[k], ctx) === x) return 1;
          return 0;
        }
        if (n === 'smooth') {
          // smooth([id,] value, fadeUp [, fadeDown]): an exponential approach, with the first value taken as it is
          const a = node.args;
          const hasId = a.length >= 4;
          const id = hasId ? evaluate(a[0], ctx) : 'x' + (node.sid || (node.sid = Math.random()));
          const off = hasId ? 1 : 0;
          const x = evaluate(a[off], ctx);
          const up = evaluate(a[off + 1], ctx);
          const down = a.length > off + 2 ? evaluate(a[off + 2], ctx) : up;
          const prev = ctx.smooth.get(id);
          if (prev === undefined) {
            ctx.smooth.set(id, x);
            return x;
          }
          const tc = x > prev ? up : down;
          const k = tc <= 0 ? 1 : 1 - Math.exp(-ctx.dt / tc);
          const v = prev + (x - prev) * k;
          ctx.smooth.set(id, v);
          return v;
        }
        const f = FN[n];
        if (!f) {
          ctx.unknown.add(n + '()');
          return 0;
        }
        return f(...node.args.map((x) => evaluate(x, ctx)));
      }
      default: throw new Error('node ' + node.k);
    }
  }

  return { parse, evaluate };
})();

(globalThis.VbvPack = globalThis.VbvPack || {}).ExprLang = ExprLang;
})();

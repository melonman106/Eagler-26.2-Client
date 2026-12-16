// Checks the expression language of the custom uniforms in shaders.properties (expr.js): numbers, names with .x / .col.row,
// operators, if(), in(), smooth(), the vector makers vec2/vec3/vec4 and what happens with names and functions it does not know.
//   node expr_test.js
'use strict';
const fs = require('fs');
const path = require('path');

const root = path.join(__dirname, '..', '..', 'patch', 'resources', 'assets', 'vbvclient', 'shaderpack');
globalThis.VbvPack = {};
for (const f of ['math.js', 'expr.js']) (0, eval)(fs.readFileSync(path.join(root, f), 'utf8'));
const E = globalThis.VbvPack.ExprLang;

let checks = 0, failures = 0;
function check(ok, what) {
  checks++;
  if (!ok) {
    failures++;
    console.log('FAIL: ' + what);
  }
}

function run(src, vars) {
  const unknown = new Set();
  const ctx = { get: (n) => (vars || {})[n], unknown, smooth: new Map(), dt: 0.05 };
  const value = E.evaluate(E.parse(src), ctx);
  return { value, unknown };
}
const val = (src, vars) => run(src, vars).value;
const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);

// plain numbers and operators
check(val('1 + 2 * 3') === 7, 'precedence of * over +');
check(val('(1 + 2) * 3') === 9, 'brackets');
check(val('10 % 4') === 2, 'modulo');
check(val('1.0 / 0.0') === 0, 'division by zero gives 0, not Infinity');
check(val('-3 + 5') === 2, 'unary minus');
check(val('1 < 2 && 2 < 3') === 1 && val('1 < 2 && 3 < 2') === 0, '&& on comparisons');
check(val('!0') === 1 && val('!5') === 0, '! on numbers');
check(val('2 > 1 ? 7 : 9') === 7 && val('2 < 1 ? 7 : 9') === 9, 'the ?: form');
check(val('.5 + 1e1') === 10.5, 'numbers written as .5 and 1e1');

// if() with several conditions, the way MakeUp writes its TAA offsets
const table = 'if(n == 0, 0.5, n == 1, -0.5, n == 2, 0.25, 0.0)';
check(val(table, { n: 0 }) === 0.5 && val(table, { n: 1 }) === -0.5 && val(table, { n: 2 }) === 0.25, 'if() picks the first true condition');
check(val(table, { n: 7 }) === 0, 'if() falls to the last value when nothing matched');
check(val('in(3, 1, 2, 3)') === 1 && val('in(4, 1, 2, 3)') === 0, 'in()');
check(val('clamp(5, 0, 1)') === 1 && val('min(2, 3)') === 2 && val('max(2, 3)') === 3, 'clamp, min, max');
check(Math.abs(val('toRad(180)') - Math.PI) < 1e-9, 'toRad');

// names: plain, with a component, and a matrix element
check(val('a * 2', { a: 4 }) === 8, 'a name');
check(val('v.y', { 'v.y': 3 }) === 3, 'a name with a component');
check(val('gbufferProjection.1.1', { 'gbufferProjection.1.1': 1.5 }) === 1.5, 'the .col.row element is read as one name');
check(val('1.0 / atan(1.0 / gbufferProjection.1.1) * 0.5', { 'gbufferProjection.1.1': 1.0 }) > 0, 'the FOV line of MakeUp reads');
{
  // the way the pack's own line is written, the result has to be the same as with the parts spelled out
  const r = run('x.1.0 + x.2.3', { 'x.1.0': 4, 'x.2.3': 5 });
  check(r.value === 9, 'two matrix elements added: ' + r.value);
}
{
  const r = run('nothere + 1');
  check(r.value === 1 && r.unknown.has('nothere'), 'an unknown name is 0 and is listed');
  const f = run('nofunction(1)');
  check(f.value === 0 && f.unknown.has('nofunction()'), 'an unknown function is 0 and is listed');
}

// vector makers
check(same(val('vec2(1, 2)'), [1, 2]), 'vec2(1, 2)');
check(same(val('vec3(1, 2, 3)'), [1, 2, 3]), 'vec3(1, 2, 3)');
check(same(val('vec4(1, 2, 3, 4)'), [1, 2, 3, 4]), 'vec4(1, 2, 3, 4)');
check(same(val('vec2(7)'), [7, 7]), 'one number fills the vector');
check(same(val('vec3(vec2(1, 2), 3)'), [1, 2, 3]), 'a vector inside a vector');
check(same(val('vec2(a * 2, if(b == 1, 0.5, -0.5))', { a: 3, b: 1 }), [6, 0.5]), 'vec2 of an expression and an if()');
check(same(val('ivec2(1.7, -2.7)'), [1, -2]), 'ivec2 cuts the fraction');
{
  // the whole MakeUp offset line (two if() tables in brackets, times a pixel size): the picture of what the pack wrote
  const src = 'vec2((if(n == 0, 0.5, n == 1, -0.5, 0.0)) * px, (if(n == 0, 0.5, n == 1, 0.5, 0.0)) * py)';
  check(same(val(src, { n: 0, px: 0.01, py: 0.02 }), [0.005, 0.01]), 'the MakeUp offset shape, frame 0');
  check(same(val(src, { n: 1, px: 0.01, py: 0.02 }), [-0.005, 0.01]), 'the MakeUp offset shape, frame 1');
  check(same(val(src, { n: 5, px: 0.01, py: 0.02 }), [0, 0]), 'the MakeUp offset shape, no match');
}

// smooth(): the first value is taken as it is, then it follows with the fade time given
{
  let x = 0;
  const ctx = { get: (n) => (n === 'x' ? x : undefined), unknown: new Set(), smooth: new Map(), dt: 0.1 };
  const tree = E.parse('smooth(7, x, 1.0, 1.0)');
  check(E.evaluate(tree, ctx) === 0, 'smooth starts at the first value');
  x = 1;
  const v = E.evaluate(tree, ctx);
  check(Math.abs(v - (1 - Math.exp(-0.1))) < 1e-9, 'smooth follows a step with its fade time: ' + v);
  const other = E.parse('smooth(8, x, 1.0, 1.0)');
  check(E.evaluate(other, ctx) === 1, 'a second smooth with its own id starts on its own');
}

// things that must not parse
for (const bad of ['1 +', '(1', '1 2', 'a b']) {
  let threw = false;
  try { E.parse(bad); } catch (e) { threw = true; }
  check(threw, 'does not parse: ' + bad);
}

console.log(checks + ' checks, ' + failures + ' failed');
process.exit(failures ? 1 : 0);

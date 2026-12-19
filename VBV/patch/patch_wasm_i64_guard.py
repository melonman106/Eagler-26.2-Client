#!/usr/bin/env python3
"""Install final JS-side guards for TeaVM WASM-GC i64 boundaries."""
from pathlib import Path
import json
import sys

ROOT = Path(sys.argv[1]).resolve()
PACKAGER = ROOT / "wasm-toolchain" / "build-single-html.js"
if not PACKAGER.is_file():
    raise SystemExit(f"::error::WASM single-HTML packager is missing: {PACKAGER}")

text = PACKAGER.read_text(encoding="utf-8")
marker = "VBV_WASM_I64_EXPORT_GUARD_V1"
if marker in text:
    print("[VBV i64 guard] already installed")
    raise SystemExit(0)

needle = "const output = path.resolve(repo, valueAfter("
pos = text.find(needle)
if pos < 0:
    raise SystemExit("::error::Could not find the u2 single-HTML output declaration")

guard = r'''/* VBV_WASM_I64_EXPORT_GUARD_V1 */
function vbvWrapWasmInstance(instance) {
  if (!instance || !instance.exports || instance.__vbvI64GuardWrapped) return instance;
  // Every exported function is called on the hot path (Java operations, array helpers, GL glue), so the wrapper
  // keeps the normal call free of rest arrays, Reflect.apply and Proxy or Map lookups: fixed arities call the
  // export directly, and only a TypeError that mentions BigInt/i64 runs the recovery search below.
  function recover(fn, self, args, error) {
    const message = String(error && error.message || error);
    if (!(error instanceof TypeError) || !/(?:BigInt|i64)/i.test(message)) throw error;
    const numeric = [];
    for (let index = 0; index < args.length && numeric.length < 8; ++index) {
      if (typeof args[index] === "number" && Number.isSafeInteger(args[index])) numeric.push(index);
    }
    if (!numeric.length) throw error;
    const limit = numeric.length;
    const count = 1 << limit;
    for (let mask = 1; mask < count; ++mask) {
      const candidate = Array.prototype.slice.call(args);
      for (let bit = 0; bit < limit; ++bit) {
        if (mask & (1 << bit)) candidate[numeric[bit]] = BigInt(candidate[numeric[bit]]);
      }
      try { return fn.apply(self, candidate); }
      catch (_) {}
    }
    throw error;
  }
  function wrapExport(fn) {
    return function(a0, a1, a2, a3, a4, a5) {
      try {
        switch (arguments.length) {
          case 0: return fn.call(this);
          case 1: return fn.call(this, a0);
          case 2: return fn.call(this, a0, a1);
          case 3: return fn.call(this, a0, a1, a2);
          case 4: return fn.call(this, a0, a1, a2, a3);
          case 5: return fn.call(this, a0, a1, a2, a3, a4);
          case 6: return fn.call(this, a0, a1, a2, a3, a4, a5);
          default: return fn.apply(this, arguments);
        }
      } catch (error) {
        return recover(fn, this, arguments, error);
      }
    };
  }
  // One plain object of wrapped exports built at instantiation: reads no longer go through an exports Proxy and
  // a Map on every call. The instance Proxy only answers `exports`; every other property passes through.
  const source = instance.exports;
  const wrappedExports = Object.create(null);
  for (const key of Object.getOwnPropertyNames(source)) {
    const value = source[key];
    wrappedExports[key] = typeof value === "function" ? wrapExport(value) : value;
  }
  Object.defineProperty(instance, "__vbvI64GuardWrapped", { value: true });
  return new Proxy(instance, {
    get(target, property, receiver) {
      if (property === "exports") return wrappedExports;
      return Reflect.get(target, property, receiver);
    }
  });
}

/* VBV_WASM_GC_TABLE_I64_GET_BRIDGE_V1
 *
 * WASM-GC tables with a 64-bit address type require WebAssembly.Table#get()
 * to receive a BigInt. TeaVM's generated async continuation path can hand the
 * table accessor a safe JS Number (for example continuation index 1). Chrome
 * then throws "Cannot convert 1 to a BigInt" before the WASM function runs.
 *
 * Retry only a safe integer after the native Number call rejects. This keeps
 * normal Number-indexed tables unchanged and only activates the BigInt ABI
 * when the browser proves that the table requires it.
 */
const vbvNativeTableGet = WebAssembly.Table.prototype.get;
WebAssembly.Table.prototype.get = function(index) {
  try {
    return vbvNativeTableGet.call(this, index);
  } catch (error) {
    const message = String(error && error.message || error);
    if (error instanceof TypeError && typeof index === "number" &&
        Number.isSafeInteger(index) && /BigInt|bigint/i.test(message)) {
      return vbvNativeTableGet.call(this, BigInt(index));
    }
    throw error;
  }
}

const vbvNativeInstance = WebAssembly.Instance;
WebAssembly.Instance = new Proxy(vbvNativeInstance, {
  construct(target, args) { return vbvWrapWasmInstance(Reflect.construct(target, args)); },
  apply(target, thisArg, args) { return vbvWrapWasmInstance(Reflect.apply(target, thisArg, args)); }
});

const vbvNativeInstantiate = WebAssembly.instantiate;
WebAssembly.instantiate = async function(...args) {
  const result = await vbvNativeInstantiate.apply(this, args);
  if (result && result.instance) result.instance = vbvWrapWasmInstance(result.instance);
  return result;
};

const vbvNativeInstantiateStreaming = WebAssembly.instantiateStreaming;
if (typeof vbvNativeInstantiateStreaming === "function") {
  WebAssembly.instantiateStreaming = async function(...args) {
    const result = await vbvNativeInstantiateStreaming.apply(this, args);
    if (result && result.instance) result.instance = vbvWrapWasmInstance(result.instance);
    return result;
  };
}
'''

patch = r'''/* VBV WASM i64 guard packager hook */
const vbvI64GuardScript = __VBV_I64_GUARD_JSON__;
const vbvOriginalWriteFileSyncI64Guard = fs.writeFileSync;
fs.writeFileSync = function(file, data, ...args) {
  if (path.resolve(String(file)) === output) {
    let html = Buffer.isBuffer(data) ? data.toString("utf8") : String(data);
    if (!html.includes("VBV_WASM_I64_EXPORT_GUARD_V1")) {
      const head = html.lastIndexOf("</head>");
      if (head < 0) throw new Error("VBV i64 guard: standalone HTML has no closing </head> tag");
      html = html.slice(0, head) + "<script>" + vbvI64GuardScript + "</script>" + html.slice(head);
    }
    data = Buffer.from(html, "utf8");
  }
  return vbvOriginalWriteFileSyncI64Guard.call(fs, file, data, ...args);
};
'''.replace("__VBV_I64_GUARD_JSON__", json.dumps(guard))

text = text[:pos] + patch + text[pos:]
PACKAGER.write_text(text, encoding="utf-8")
print("[VBV i64 guard] installed final HTML WASM export + WASM-GC table i64 boundary guards")

#!/usr/bin/env python3
"""Install final JS-side guards for TeaVM WASM-GC i64 boundaries.

The guard script lives in wasm_i64_guard.js so the split web build
(patch_split_web.js) injects the same guards into the hosted index.html.
"""
from pathlib import Path
import json
import sys

ROOT = Path(sys.argv[1]).resolve()
PACKAGER = ROOT / "wasm-toolchain" / "build-single-html.js"
GUARD_SCRIPT = Path(__file__).resolve().parent / "wasm_i64_guard.js"
if not PACKAGER.is_file():
    raise SystemExit(f"::error::WASM single-HTML packager is missing: {PACKAGER}")
if not GUARD_SCRIPT.is_file():
    raise SystemExit(f"::error::VBV i64 guard script is missing: {GUARD_SCRIPT}")

text = PACKAGER.read_text(encoding="utf-8")
marker = "/* VBV WASM i64 guard packager hook */"
if marker in text:
    print("[VBV i64 guard] already installed")
    raise SystemExit(0)

needle = "const output = path.resolve(repo, valueAfter("
pos = text.find(needle)
if pos < 0:
    raise SystemExit("::error::Could not find the u2 single-HTML output declaration")

guard = GUARD_SCRIPT.read_text(encoding="utf-8")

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

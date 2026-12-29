#!/usr/bin/env python3
"""Patch the u2 standalone HTML build for low-memory browsers.

The u2 workspace assembles the final single-HTML WASM bootstrap from generated
assets. Patch the single-HTML packager so the generated HTML is rewritten
immediately before it is written, then fail closed if the expected bootstrap
cannot be patched.

The runtime transforms live in vbv_runtime_patch.js. The file is embedded into
wasm-toolchain/build-single-html.js here, and the split web build applies the
same transforms to index.html and classes.wasm-runtime.js through
patch_split_web.js.
"""
from pathlib import Path
import json
import sys

ROOT = Path(sys.argv[1]).resolve()
TOOLCHAIN = ROOT / "wasm-toolchain"
PACKAGER = TOOLCHAIN / "build-single-html.js"
PATCH_DIR = Path(__file__).resolve().parent
STORAGE_SCRIPT = PATCH_DIR / "storage_manager.js"
RUNTIME_PATCH_SCRIPT = PATCH_DIR / "vbv_runtime_patch.js"
for required in (STORAGE_SCRIPT, RUNTIME_PATCH_SCRIPT):
    if not required.is_file():
        raise SystemExit(f"::error::VBV runtime patch script is missing: {required}")
STORAGE_SCRIPT_TEXT = STORAGE_SCRIPT.read_text(encoding="utf-8")
RUNTIME_PATCH_TEXT = RUNTIME_PATCH_SCRIPT.read_text(encoding="utf-8").rstrip("\n")

if not TOOLCHAIN.is_dir():
    raise SystemExit(f"::error::WASM toolchain directory is missing: {TOOLCHAIN}")
if not PACKAGER.is_file():
    raise SystemExit(f"::error::u2 single-HTML packager is missing: {PACKAGER}")

text = PACKAGER.read_text(encoding="utf-8")
marker = "/* VBV low-memory standalone HTML patch */"

if marker not in text:
    needle = "const output = path.resolve(repo, valueAfter("
    pos = text.find(needle)
    if pos < 0:
        raise SystemExit("::error::Could not find the u2 single-HTML output declaration in build-single-html.js")

    hook = r'''
const vbvStorageScriptForHook = __VBV_STORAGE_SCRIPT_JSON__;
const vbvOriginalWriteFileSync = fs.writeFileSync;
fs.writeFileSync = function(file, data, ...args) {
  if (path.resolve(String(file)) === output) {
    data = Buffer.from(vbvPatchHtml(data, { storageScript: vbvStorageScriptForHook }), "utf8");
  }
  return vbvOriginalWriteFileSync.call(fs, file, data, ...args);
};

'''
    patch = marker + "\n" + RUNTIME_PATCH_TEXT + "\n" + hook
    patch = patch.replace("__VBV_STORAGE_SCRIPT_JSON__", json.dumps(STORAGE_SCRIPT_TEXT))
    if "__VBV_STORAGE_SCRIPT_JSON__" in patch:
        raise SystemExit("::error::VBV storage manager script placeholder was not replaced")
    text = text[:pos] + patch + text[pos:]
    PACKAGER.write_text(text, encoding="utf-8")
    print(f"[VBV runtime] installed standalone packager hook: {PACKAGER}")
else:
    print(f"[VBV runtime] standalone packager hook already installed: {PACKAGER}")

print("[VBV runtime] worker startup patch installed; the integrated-server worker is on by default (compiled on the first world launch), mesh workers are opt-in with ?workers, ?singlethread turns every worker off.")

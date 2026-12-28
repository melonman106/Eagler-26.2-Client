#!/usr/bin/env python3
"""Keep the single-file Wasm payload until the main module has instantiated.

The 26.4.1 packager removes the inline Wasm payload right after the module
compiles. If the compile-once instantiate then rejects (for example a broken
Java-to-JavaScript binding), the shell falls back to TeaVM.wasmGC.load, which
needs the cached payload again, and it fails with "single-file payload already
released or missing: eag-inline-wasm-br". Remove that early release from the
packager and call the release only on the successful load path, right before
the shell sets window.__loaded = true. The guarded release call that the VBV
write hook makes after the on-demand server compile stays in place.

The shell call is guarded with typeof because deploy_wasm_web.sh copies the
shell to target_teavm_wasm_gc/build/web/index.html, which has no single-file
prelude that defines the release function.

The stage checks both files before writing either one, is idempotent and
fails closed when the expected markers are missing or appear more than once.
"""
from pathlib import Path
import re
import sys

ROOT = Path(sys.argv[1]).resolve()
PACKAGER = ROOT / "wasm-toolchain" / "build-single-html.js"
SHELL = ROOT / "target_teavm_wasm_gc" / "src" / "web" / "index.html"

for target in (PACKAGER, SHELL):
    if not target.is_file():
        raise SystemExit(f"::error::Inline WASM release patch target is missing: {target}")

# 1. Drop the packager's early release injection.
packager = PACKAGER.read_text(encoding="utf-8")
early = re.compile(
    r'\n?html = html\.replace\(\n'
    r'  "window\.__eaglerWasmModule = module;",\n'
    r'  "window\.__eaglerWasmModule = module;\\n(?:\\t)+window\.__eagReleaseInlineWasm\(\);",?\n'
    r'\);'
)
matches = early.findall(packager)
if len(matches) > 1:
    raise SystemExit(f"::error::Expected at most one early inline WASM release in {PACKAGER}; found {len(matches)}")
new_packager = early.sub("", packager, count=1) if matches else packager
calls = new_packager.count("__eagReleaseInlineWasm();")
if calls != 1:
    raise SystemExit(
        f"::error::Expected one guarded inline WASM release call in {PACKAGER} after the on-demand server compile; found {calls}"
    )

# 2. Release the inline Wasm on the successful load path only, before __loaded is set.
html = SHELL.read_text(encoding="utf-8")
marker = "window.__loaded = true;"
if html.count(marker) != 1:
    raise SystemExit(f"::error::Expected one {marker} in {SHELL}; found {html.count(marker)}")
release = "window.__eagReleaseInlineWasm();"
if html.count(release) > 1:
    raise SystemExit(f"::error::Expected at most one {release} in {SHELL}; found {html.count(release)}")
new_html = html
if html.count(release) == 0:
    at = html.index(marker)
    line_start = html.rfind("\n", 0, at) + 1
    indent = html[line_start:at]
    if indent.strip():
        raise SystemExit(f"::error::{marker} in {SHELL} does not start its own line")
    new_html = (html[:line_start] + indent
                + 'if (typeof window.__eagReleaseInlineWasm === "function") window.__eagReleaseInlineWasm();\n'
                + html[line_start:])
if new_html.index(release) > new_html.index(marker):
    raise SystemExit(f"::error::{release} must come before {marker} in {SHELL}")

# 3. Write both files only after all checks have passed.
if new_packager != packager:
    PACKAGER.write_text(new_packager, encoding="utf-8")
    print(f"[VBV runtime] removed the early inline WASM release from {PACKAGER}")
if new_html != html:
    SHELL.write_text(new_html, encoding="utf-8")
    print(f"[VBV runtime] added the guarded inline WASM release before the loaded marker in {SHELL}")
print("[VBV runtime] inline WASM release stays on the successful post-instantiation path")

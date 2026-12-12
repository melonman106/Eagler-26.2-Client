#!/usr/bin/env bash
# Translates shader pack programs to GLSL ES 3.00 and compiles and links every one in headless Chromium (WebGL2), so that
# "the translator's output is accepted by a real WebGL2 shader compiler" is a check and not a hope. Errors are shown with the
# pack file and line they came from. It cannot draw anything or say how the pack looks.
#
#   bash VBV/test/run-shaderpack-gl-check.sh                       # the demo pack in VBV/examples/shaderpacks
#   SHADERPACK_ZIP=/path/to/pack.zip bash VBV/test/run-shaderpack-gl-check.sh
#   VARIANTS=default,profiles,sweep,random:1:25:40 ...             # more option combinations (see ShaderPackDump)
#   DUMP_ARGS="--screens-only" VARIANTS=default,profiles,sweep ... # sweep only the options on the pack's settings screens
#
# Needs Java 17+, Python 3 and Playwright for Python with Chromium (pip install playwright; playwright install chromium).
# Exit status: 0 all programs compile and link, 1 some do not, 2 the browser could not be started.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../src/main/java/com/melonman106/vbvclient/shaderpack"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
unset JAVA_TOOL_OPTIONS

zip="${SHADERPACK_ZIP:-}"
if [ -z "$zip" ]; then
  zip="$out/demo.zip"
  python3 - "$here/../examples/shaderpacks/vbv_demo_shaders" "$zip" <<'PY'
import sys, zipfile
from pathlib import Path
root, target = Path(sys.argv[1]), sys.argv[2]
with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as z:
    for p in sorted((root / "shaders").rglob("*")):
        if p.is_file():
            z.write(p, p.relative_to(root).as_posix())
PY
fi

files=("$src"/*.java "$src"/glsl/*.java "$src"/plan/*.java "$here"/com/melonman106/vbvclient/shaderpack/ShaderPackDump.java)
javac -Xlint:all,-classfile,-processing -d "$out/classes" "${files[@]}"
java -Xmx2g -cp "$out/classes" com.melonman106.vbvclient.shaderpack.ShaderPackDump "$zip" "$out/programs.ndjson" \
  --variants "${VARIANTS:-default,profiles}" ${DUMP_ARGS:-}
python3 "$here/shaderpack_gl_check.py" "$out/programs.ndjson" ${CHECK_ARGS:-}

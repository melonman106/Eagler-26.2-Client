#!/usr/bin/env bash
# Draws a small synthetic world through a shader pack's own programs in headless Chromium (WebGL2), following the pass plan, and
# saves the final picture and every colour buffer as PNG files. It shows that the chain runs end to end and what it draws; it
# is not the game, and a picture that looks right here is not a promise that it looks right there.
#
#   bash VBV/test/run-shaderpack-scene.sh                          # the demo pack in VBV/examples/shaderpacks, pictures in a temp folder
#   SHADERPACK_ZIP=/path/to/pack.zip OUT=/some/folder bash VBV/test/run-shaderpack-scene.sh
#   SHADERPACK_DIR=VBV/examples/shaderpacks/vbv_demo_shadows SCENE_ARGS="--game" bash VBV/test/run-shaderpack-scene.sh   # a pack with shadows
#   SCENE_ARGS="--time 13000 --frames 3" BUNDLE_ARGS="--set SOME_OPTION=VALUE" ...
#
# SCENE_ARGS go to shaderpack_scene.py (--width, --height, --frames, --time, --strips, --only, --snap, --no-float ...),
# BUNDLE_ARGS to ShaderPackBundle (--dim, --set, --profile, --caps).
# Needs Java 17+, Python 3 and Playwright for Python with Chromium. Exit status: 0 fine, 1 a problem was found, 2 no browser.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../src/main/java/com/melonman106/vbvclient/shaderpack"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
unset JAVA_TOOL_OPTIONS

zip="${SHADERPACK_ZIP:-}"
if [ -z "$zip" ]; then
  zip="$work/demo.zip"
  python3 - "${SHADERPACK_DIR:-$here/../examples/shaderpacks/vbv_demo_shaders}" "$zip" <<'PY'
import sys, zipfile
from pathlib import Path
root, target = Path(sys.argv[1]), sys.argv[2]
with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as z:
    for p in sorted((root / "shaders").rglob("*")):
        if p.is_file():
            z.write(p, p.relative_to(root).as_posix())
PY
fi
out="${OUT:-$work/pictures}"

files=("$src"/*.java "$src"/glsl/*.java "$src"/plan/*.java "$here"/com/melonman106/vbvclient/shaderpack/ShaderPackDump.java "$here"/com/melonman106/vbvclient/shaderpack/ShaderPackBundle.java)
javac -Xlint:all,-classfile,-processing -d "$work/classes" "${files[@]}"
java -Xmx2g -cp "$work/classes" com.melonman106.vbvclient.shaderpack.ShaderPackBundle "$zip" "$work/bundle.json" ${BUNDLE_ARGS:-}
set +e
python3 "$here/shaderpack_scene.py" "$work/bundle.json" "$out" ${SCENE_ARGS:-}
status=$?
set -e
if [ -z "${OUT:-}" ] && [ "$status" -ne 2 ]; then
  echo "(pictures were in a temporary folder; set OUT=/some/folder to keep them)"
fi
exit "$status"

#!/usr/bin/env bash
# Compiles and runs the plain-JVM checks for the shader pack code: the reader (zip, #if expressions, includes, options,
# shaders.properties, id lists, program lookup), the GLSL translator (preprocessor, type reader, renaming) and the pass plan
# (buffers, formats, pass order), and the JSON the runtime is made from (PackBundle). Everything under shaderpack/ must stay free of game imports and of Gson.
# A real pack can be checked too: SHADERPACK_ZIP=/path/to/pack.zip bash VBV/test/run-shaderpack-core-tests.sh
# (it only has to read, translate and plan without problems; nothing from it is stored). Without it those checks are skipped.
# The demo pack in VBV/examples/shaderpacks is always translated.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../src/main/java/com/melonman106/vbvclient/shaderpack"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
unset JAVA_TOOL_OPTIONS

if grep -ln "^import \(net\.\|com\.mojang\|com\.google\|org\.\)" "$src"/*.java "$src"/glsl/*.java "$src"/plan/*.java; then
  echo "the shaderpack package must not import game or library classes" >&2
  exit 1
fi

files=("$src"/*.java "$src"/glsl/*.java "$src"/plan/*.java)
for extra in "$here"/com/melonman106/vbvclient/shaderpack/*.java; do files+=("$extra"); done
javac -Xlint:all,-classfile,-processing -d "$out" "${files[@]}"
props=("-Dvbv.demopack=$here/../examples/shaderpacks/vbv_demo_shaders")
if [ -n "${SHADERPACK_ZIP:-}" ]; then props+=("-Dvbv.shaderpack=$SHADERPACK_ZIP"); fi
java -Xmx768m "${props[@]}" -cp "$out" com.melonman106.vbvclient.shaderpack.ShaderPackCoreTests
java -Xmx768m "${props[@]}" -cp "$out" com.melonman106.vbvclient.shaderpack.GlslTranslatorTests
java -Xmx768m "${props[@]}" -cp "$out" com.melonman106.vbvclient.shaderpack.PassPlanTests
java -Xmx768m "${props[@]}" -cp "$out" com.melonman106.vbvclient.shaderpack.PackBundleTests

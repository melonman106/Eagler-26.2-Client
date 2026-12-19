#!/usr/bin/env bash
# Compiles and runs the plain-JVM checks for the shader pack code: the reader (zip, #if expressions, includes, options,
# shaders.properties, id lists, program lookup), the GLSL translator (preprocessor, type reader, renaming) and the pass plan
# (buffers, formats, pass order), the JSON the runtime is made from (PackBundle), the per-frame block the game hands the page (FrameBlob, also read back with hook.js when node is there) and the terrain feed (VBVShaderPackFeed, with stand-ins for the game's types). Everything under shaderpack/ must stay free of game imports and of Gson.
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
# the per-frame block of numbers: the Java encoder against hook.js (needs node; the CI job has it)
emit="$out/blob"
java -cp "$out" com.melonman106.vbvclient.shaderpack.FrameBlobTests --emit "$emit"
if command -v node >/dev/null 2>&1; then
  node "$here/shaderpack_runner/blob_test.js" "$emit"
  # the expression language of the custom uniforms (shaders.properties), no Java needed
  node "$here/shaderpack_runner/expr_test.js"
  # the per-section view inverse and normal-matrix fast path, no Java needed
  node "$here/shaderpack_runner/math_test.js"
else
  echo "node is not installed: the Java/JavaScript block check and the expression checks were skipped"
fi
# the terrain feed (what the game reports for each chunk draw, and the table the page gets): the real source file, with stand-ins
# for the game's and the browser's types (test/feed_stubs), on a plain JVM
feed_out="$out/feed"
mkdir -p "$feed_out"
vbv="$here/../src/main/java/com/melonman106/vbvclient"
feed_files=("$vbv/VBVShaderPackFeed.java" "$vbv/VBVGlBridge.java" "$src/FrameBlob.java" "$here/com/melonman106/vbvclient/VBVShaderPackFeedTests.java")
while IFS= read -r stub; do feed_files+=("$stub"); done < <(find "$here/feed_stubs" -name '*.java' | sort)
javac -Xlint:all,-classfile,-processing -d "$feed_out" "${feed_files[@]}"
java -cp "$feed_out" com.melonman106.vbvclient.VBVShaderPackFeedTests

#!/usr/bin/env bash
# Compiles and runs the plain-JVM checks for the shader pack reader (zip, #if expressions, includes, options,
# shaders.properties, id lists, program lookup). Everything under shaderpack/ must stay free of game imports and of Gson.
# A real pack can be checked too: SHADERPACK_ZIP=/path/to/pack.zip bash VBV/test/run-shaderpack-core-tests.sh
# (it only has to read without problems; nothing from it is stored). Without it those checks are skipped.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../src/main/java/com/melonman106/vbvclient/shaderpack"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
unset JAVA_TOOL_OPTIONS

if grep -ln "^import \(net\.\|com\.mojang\|com\.google\|org\.\)" "$src"/*.java; then
  echo "the shaderpack package must not import game or library classes" >&2
  exit 1
fi

files=("$src"/*.java)
for extra in "$here"/com/melonman106/vbvclient/shaderpack/*.java; do files+=("$extra"); done
javac -Xlint:all,-classfile,-processing -d "$out" "${files[@]}"
props=()
if [ -n "${SHADERPACK_ZIP:-}" ]; then props+=("-Dvbv.shaderpack=$SHADERPACK_ZIP"); fi
java -Xmx768m "${props[@]}" -cp "$out" com.melonman106.vbvclient.shaderpack.ShaderPackCoreTests

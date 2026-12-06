#!/usr/bin/env bash
# Runs the injected WebGL2 shader translator over the cloud shader, so the real entry point (not only
# VBVCloudShader) is covered. Needs the generated Eagler tree: run it after the injection step.
#
#   bash VBV/test/run-cloud-translator-tests.sh eaglercraft-u2
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
tree="${1:-}"
translator="${tree:+$tree/platform-teavm/src/main/java/net/lax1dude/eaglercraft/v1_8/internal/webgl2/WebGL2ShaderTranslator.java}"
shader="${tree:+$tree/game/src/main/resources/assets/minecraft/shaders/core/rendertype_clouds.vsh}"
if [ -z "$tree" ] || [ ! -f "$translator" ] || [ ! -f "$shader" ]; then
  echo "usage: bash VBV/test/run-cloud-translator-tests.sh <injected eaglercraft tree>" >&2
  exit 2
fi
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
unset JAVA_TOOL_OPTIONS

mkdir -p "$out/src/com/mojang/blaze3d/shaders"
cat > "$out/src/com/mojang/blaze3d/shaders/ShaderType.java" <<'EOF'
package com.mojang.blaze3d.shaders;

/** Minimal stand-in for the game enum the upstream translator imports. */
public enum ShaderType {
	VERTEX,
	FRAGMENT
}
EOF

javac -Xlint:all,-classfile -d "$out/classes" \
  "$out/src/com/mojang/blaze3d/shaders/ShaderType.java" \
  "$translator" \
  "$here/../src/main/java/com/melonman106/vbvclient/VBVCloudShader.java" \
  "$here/com/melonman106/vbvclient/cloud/WebGL2CloudTranslatorTests.java"
java -Xmx256m -cp "$out/classes" com.melonman106.vbvclient.cloud.WebGL2CloudTranslatorTests "$shader"

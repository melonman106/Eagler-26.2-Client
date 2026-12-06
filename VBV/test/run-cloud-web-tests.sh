#!/usr/bin/env bash
# Compiles and runs the game-free WebGL2 cloud-shader rewrite checks (no Minecraft classes needed).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../src/main/java/com/melonman106/vbvclient"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
unset JAVA_TOOL_OPTIONS

javac -Xlint:all,-classfile -d "$out" \
  "$src/VBVCloudShader.java" \
  "$here/com/melonman106/vbvclient/cloud/CloudShaderTests.java"
java -Xmx256m -cp "$out" com.melonman106.vbvclient.cloud.CloudShaderTests

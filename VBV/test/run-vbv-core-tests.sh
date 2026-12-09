#!/usr/bin/env bash
# Compiles and runs the plain-JVM checks for the game-free cores (frame budget, heap fit, settings text; no Minecraft classes needed).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../src/main/java/com/melonman106/vbvclient"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
unset JAVA_TOOL_OPTIONS

javac -Xlint:all,-classfile -d "$out" \
  "$src/VBVFrameBudget.java" "$src/VBVHeapPlan.java" "$src/VBVMemoryPolicy.java" "$src/VBVConfigText.java" \
  "$here/com/melonman106/vbvclient/PerfCoreTests.java"
java -Xmx256m -cp "$out" com.melonman106.vbvclient.PerfCoreTests

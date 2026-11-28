#!/usr/bin/env bash
# Compiles and runs the plain-JVM checks for the custom sky properties parser (VBVSky).
# VBVSky has no game imports and needs no libraries beyond the JDK.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../src/main/java/com/melonman106/vbvclient"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
unset JAVA_TOOL_OPTIONS

javac -Xlint:all,-classfile,-processing -d "$out" \
  "$src/VBVSky.java" \
  "$here/com/melonman106/vbvclient/sky/SkySelfTest.java"
java -Xmx256m -cp "$out" com.melonman106.vbvclient.sky.SkySelfTest

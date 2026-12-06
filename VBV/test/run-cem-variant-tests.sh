#!/usr/bin/env bash
# Compiles and runs the plain-JVM checks for OptiFine CEM/random-entity variant rules.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../src/main/java/com/melonman106/vbvclient"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
unset JAVA_TOOL_OPTIONS

javac -Xlint:all,-classfile -d "$out" \
  "$src/VBVCemVariants.java" \
  "$here/com/melonman106/vbvclient/CemVariantTests.java"
java -Xmx128m -cp "$out" com.melonman106.vbvclient.CemVariantTests

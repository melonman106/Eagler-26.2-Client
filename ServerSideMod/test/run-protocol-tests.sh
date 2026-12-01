#!/usr/bin/env bash
# Compiles and runs the plain-JVM checks for the server mod's protocol and config code (no game or Fabric classes).
# Needs only a JDK 25 (or newer) on PATH, or JAVA_HOME set to one.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../src/main/java/com/melonman106/vbv/serverside/protocol"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
unset JAVA_TOOL_OPTIONS

javac -Xlint:all -d "$out" "$src"/*.java "$here"/com/melonman106/vbv/serverside/*.java
java -Xmx256m -cp "$out" com.melonman106.vbv.serverside.ProtocolSelfTest

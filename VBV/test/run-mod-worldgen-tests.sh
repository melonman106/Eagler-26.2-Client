#!/usr/bin/env bash
# Compiles and runs the plain-JVM checks for mod worldgen: the rule merge, the biome/replace matching and the ore
# placement maths. No game classes are needed, so this runs without the Eaglercraft source.
# Gson: set GSON_JAR, or have a gson-*.jar in ~/.m2, /opt/apache-maven*/lib or the Gradle cache.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../src/main/java/com/melonman106/vbvclient/mods"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
unset JAVA_TOOL_OPTIONS

gson="${GSON_JAR:-}"
if [ -z "$gson" ]; then
  gson="$(find ~/.m2 /opt/apache-maven*/lib ~/.gradle /usr/share/java -name 'gson-*.jar' 2>/dev/null | grep -v sources | sort | tail -n 1 || true)"
fi
if [ -z "$gson" ] || [ ! -f "$gson" ]; then
  echo "Gson jar not found. Set GSON_JAR=/path/to/gson.jar" >&2
  exit 2
fi

javac -Xlint:all,-classfile -cp "$gson" -d "$out" \
  "$src/ModWorldgen.java" "$src/ModWorldgenRules.java" \
  "$here/com/melonman106/vbvclient/mods/ModWorldgenRulesTests.java"
java -Xmx256m -cp "$out:$gson" com.melonman106.vbvclient.mods.ModWorldgenRulesTests

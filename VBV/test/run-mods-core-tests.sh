#!/usr/bin/env bash
# Compiles and runs the plain-JVM checks for the importable-mods core (no game classes needed).
# Every class under mods/ listed in PURE must stay free of game imports (Gson is the only library they use).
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

PURE=(ModVersion FabricFaker CommandGuard ModEvents EventDispatcher ModManifest ModContent ModItems ModPackage ModAssets ModModels ModProjectiles ModFiles ModStore ModView ModFolderSource ModFolderSync ModServers ModsList RequiredMods ModTools ModArmor ModTags ModLoot ModSpawns ModRender ModInterop ModMapData ModServerMessages ModAudit ModBundle ModEntities ModWorldgen ModWorldgenRules ModType ModLua)
files=()
for name in "${PURE[@]}"; do files+=("$src/$name.java"); done
for extra in "$here"/com/melonman106/vbvclient/mods/*.java; do files+=("$extra"); done
javac -Xlint:all,-classfile -cp "$gson" -d "$out" "${files[@]}"
examples=""
if command -v python3 >/dev/null 2>&1; then
  examples="$out/examples"
  python3 "$here/../examples/build_example_mods.py" "$examples" >/dev/null
fi
# The built-example checks are optional: they only run while artifacts/ has the built mods.
slime=()
if [ -d "$here/../../artifacts/slime_mod" ]; then
  slime=("-Dvbv.slime=$here/../../artifacts")
fi
# The zip is checked in at the repository root, so CI runs these too; a build tree with
# its own artifacts/ directory takes precedence over it.
critical_strike=()
if [ -f "$here/../../artifacts/critical_strike.zip" ]; then
  critical_strike=("-Dvbv.criticalstrike=$here/../../artifacts")
elif [ -f "$here/../../critical_strike.zip" ]; then
  critical_strike=("-Dvbv.criticalstrike=$here/../..")
fi
java -Xmx512m -Dvbv.examples="$examples" "${slime[@]}" "${critical_strike[@]}" -cp "$out:$gson" com.melonman106.vbvclient.mods.ModsCoreSelfTest

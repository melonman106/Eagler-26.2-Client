#!/usr/bin/env bash
# Compiles and runs the plain-JVM checks for the Respackopts core (JSON5, conditions, options, .rpo rules).
# The classes under rpo/ listed in PURE must stay free of game imports. They use Gson and, for version() in conditions,
# mods/ModVersion. Gson: set GSON_JAR, or have a gson-*.jar in ~/.m2, /opt/apache-maven*/lib or the Gradle cache.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../src/main/java/com/melonman106/vbvclient"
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

PURE=(Json5 RpoScript RpoConfig RpoValues RpoRules RpoPack RpoLabels)
files=("$src/mods/ModVersion.java")
for name in "${PURE[@]}"; do files+=("$src/rpo/$name.java"); done
for extra in "$here"/com/melonman106/vbvclient/rpo/*.java; do files+=("$extra"); done
javac -Xlint:all,-classfile,-processing -cp "$gson" -d "$out" "${files[@]}"
java -Xmx256m -Drpo.demo="$here/../examples/packs/respackopts_demo" -cp "$out:$gson" com.melonman106.vbvclient.rpo.RpoCoreTests

# The example pack builder: the zip must hold the text files and every texture the .rpo rules are about.
python3 -I "$here/../examples/build_example_packs.py" "$out/packs" > /dev/null
python3 -I - "$out/packs/respackopts_demo.zip" <<'PY'
import sys, zipfile
z = zipfile.ZipFile(sys.argv[1])
names = set(z.namelist())
need = {"pack.mcmeta", "pack.png", "respackopts.json5", "assets/minecraft/lang/en_us.json"} | {
    "assets/minecraft/textures/item/" + n + ".png" for n in ("diamond", "emerald", "emerald_red", "gold_ingot")}
missing = sorted(need - names)
assert not missing, "example pack zip lacks: " + ", ".join(missing)
for n in names:
    if n.endswith(".png"):
        assert z.read(n)[:8] == b"\x89PNG\r\n\x1a\n", n + " is not a PNG"
assert z.testzip() is None
print("example pack zip ok:", len(names), "files")
PY

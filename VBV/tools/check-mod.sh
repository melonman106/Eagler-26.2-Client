#!/usr/bin/env bash
# Checks one or more mod .zip files with the same reader the game uses.
#
# Usage:  VBV/tools/check-mod.sh path/to/mod.zip [more.zip ...]
#
# It compiles only the game-free mods core (no Minecraft classes), so it runs anywhere a JDK 17+ is
# installed. Exit status is 0 when every mod would load, 1 when one would not.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../src/main/java/com/melonman106/vbvclient/mods"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
unset JAVA_TOOL_OPTIONS

if [ "$#" -eq 0 ]; then
  echo "usage: $0 <mod.zip> [more.zip ...]" >&2
  exit 2
fi

gson="${GSON_JAR:-}"
if [ -z "$gson" ]; then
  gson="$(find ~/.m2 /opt/apache-maven*/lib ~/.gradle /usr/share/java -name 'gson-*.jar' 2>/dev/null | grep -v sources | sort | tail -n 1 || true)"
fi
if [ -z "$gson" ] || [ ! -f "$gson" ]; then
  echo "Gson jar not found. Set GSON_JAR=/path/to/gson.jar" >&2
  exit 2
fi

# The readers the game uses, plus the audit itself; nothing here imports a game class.
PURE=(ModVersion FabricFaker CommandGuard ModEvents EventDispatcher ModManifest ModContent ModItems ModPackage
  ModAssets ModModels ModProjectiles ModFiles ModStore ModView ModFolderSource ModFolderSync ModServers ModsList
  RequiredMods ModTools ModArmor ModTags ModLoot ModSpawns ModRender ModEntities ModWorldgen ModInterop ModMapData
  ModServerMessages ModAudit ModType ModLua)
files=()
for name in "${PURE[@]}"; do files+=("$src/$name.java"); done
javac -nowarn -cp "$gson" -d "$out" "${files[@]}"

cat > "$out/CheckMain.java" <<'JAVA'
import com.melonman106.vbvclient.mods.ModAudit;
import java.nio.file.Files;
import java.nio.file.Path;

public final class CheckMain {
    public static void main(String[] args) throws Exception {
        int refused = 0;
        for (String name : args) {
            ModAudit.Check check = ModAudit.check(Files.readAllBytes(Path.of(name)));
            System.out.println("== " + name + " ==");
            System.out.print(check.text());
            System.out.println();
            if (!check.ok()) refused++;
        }
        System.exit(refused == 0 ? 0 : 1);
    }
}
JAVA
javac -nowarn -cp "$out:$gson" -d "$out" "$out/CheckMain.java"
java -cp "$out:$gson" CheckMain "$@"

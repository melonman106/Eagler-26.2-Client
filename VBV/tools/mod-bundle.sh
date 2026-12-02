#!/usr/bin/env bash
# Builds, links and checks .vbvpack mod packs with the same game-free reader the client uses.
#
# Usage:
#   VBV/tools/mod-bundle.sh create out.vbvpack "Pack name" mod1.zip [mod2.zip ...]
#   VBV/tools/mod-bundle.sh link out.vbvpack
#   VBV/tools/mod-bundle.sh check out.vbvpack | vbvmods:...
#
# A pack records each mod's id, name, version, byte size and SHA-256. Pass --url URL before a zip
# to add an HTTPS download to that member:  create out.vbvpack "Camp" --url https://... a.zip
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../src/main/java/com/melonman106/vbvclient/mods"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
unset JAVA_TOOL_OPTIONS

if [ "$#" -eq 0 ]; then
  echo "usage: $0 create <out.vbvpack> <name> [--url URL] <mod.zip>... | link <pack> | check <pack|link>" >&2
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

# Only the classes the pack format needs; none of them imports a game class.
javac -nowarn -cp "$gson" -d "$out" \
  "$src/ModVersion.java" "$src/FabricFaker.java" "$src/CommandGuard.java" "$src/ModManifest.java" "$src/ModBundle.java"

cat > "$out/BundleMain.java" <<'JAVA'
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.melonman106.vbvclient.mods.ModBundle;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class BundleMain {
    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("usage: create <out.vbvpack> <name> [--url URL] <mod.zip>... | link <pack> | check <pack|link>");
            System.exit(2);
        }
        switch (args[0]) {
            case "create" -> create(args);
            case "link" -> link(args);
            case "check" -> check(args);
            default -> {
                System.err.println("unknown command: " + args[0]);
                System.exit(2);
            }
        }
    }

    private static void create(String[] args) throws Exception {
        Path out = Path.of(args[1]);
        String name = args[2];
        List<ModBundle.Member> members = new ArrayList<>();
        String url = "";
        for (int i = 3; i < args.length; i++) {
            if (args[i].equals("--url")) {
                if (i + 1 >= args.length) throw new IllegalArgumentException("--url needs an address");
                url = args[++i];
                continue;
            }
            byte[] zip = Files.readAllBytes(Path.of(args[i]));
            String id = slug(Path.of(args[i]).getFileName().toString());
            String version = "1.0.0";
            String display = id;
            byte[] info = entry(zip, "info.json");
            if (info == null) info = entry(zip, "fabric.mod.json");
            if (info != null) {
                try {
                    JsonElement parsed = JsonParser.parseString(new String(info, StandardCharsets.UTF_8));
                    if (parsed.isJsonObject()) {
                        JsonObject object = parsed.getAsJsonObject();
                        if (object.has("id")) id = object.get("id").getAsString();
                        if (object.has("version")) version = object.get("version").getAsString();
                        if (object.has("name")) display = object.get("name").getAsString();
                    }
                } catch (RuntimeException ignored) {
                    // the pack check will name the unreadable manifest; the file name keeps the entry usable
                }
            }
            members.add(new ModBundle.Member(id, display, version, ModBundle.sha256(zip), zip.length, url));
            url = "";
        }
        ModBundle.Bundle bundle = ModBundle.create(name, "", members);
        for (String warning : bundle.warnings()) System.err.println("note: " + warning);
        if (!bundle.ok()) {
            System.err.println("pack not written:");
            for (String problem : bundle.problems()) System.err.println("  - " + problem);
            System.exit(1);
        }
        Files.writeString(out, ModBundle.toJson(bundle), StandardCharsets.UTF_8);
        System.out.print(ModBundle.text(bundle));
        System.out.println("written: " + out);
        String link = ModBundle.link(bundle);
        if (link != null) System.out.println("link length: " + link.length() + " characters (run 'link " + out + "' to print it)");
    }

    private static void link(String[] args) throws Exception {
        ModBundle.Bundle bundle = ModBundle.parse(Files.readString(Path.of(args[1]), StandardCharsets.UTF_8));
        if (!bundle.ok()) {
            for (String problem : bundle.problems()) System.err.println("  - " + problem);
            System.exit(1);
        }
        String link = ModBundle.link(bundle);
        if (link == null) {
            System.err.println("This pack is too large for a link; share the .vbvpack file.");
            System.exit(1);
        }
        System.out.println(link);
    }

    private static void check(String[] args) throws Exception {
        String text;
        if (args[1].startsWith(ModBundle.PREFIX)) {
            text = args[1];
        } else {
            try {
                text = Files.readString(Path.of(args[1]), StandardCharsets.UTF_8);
            } catch (java.io.IOException ex) {
                System.err.println("Not a .vbvpack file or a vbvmods: link: " + args[1]);
                System.exit(2);
                return;
            }
        }
        String trimmed = text.trim();
        if (!trimmed.startsWith(ModBundle.PREFIX) && !trimmed.startsWith("{")) {
            System.err.println("Not a .vbvpack file or a vbvmods: link: " + args[1]);
            System.exit(2);
        }
        ModBundle.Bundle bundle = trimmed.startsWith(ModBundle.PREFIX) ? ModBundle.fromLink(trimmed) : ModBundle.parse(trimmed);
        System.out.print(ModBundle.text(bundle));
        if (!bundle.problems().isEmpty()) {
            System.out.println("NOT USABLE:");
            for (String problem : bundle.problems()) System.out.println("  - " + problem);
        }
        if (!bundle.warnings().isEmpty()) {
            System.out.println("Notes:");
            for (String warning : bundle.warnings()) System.out.println("  - " + warning);
        }
        if (bundle.ok()) System.out.println("OK: the client can read this pack.");
        System.exit(bundle.ok() ? 0 : 1);
    }

    private static byte[] entry(byte[] zip, String wanted) {
        try (ZipInputStream in = new ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String path = entry.getName().replace('\\', '/');
                if (path.equals(wanted) || path.endsWith("/" + wanted)) {
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = in.read(buffer)) > 0) bytes.write(buffer, 0, read);
                    return bytes.toByteArray();
                }
            }
        } catch (Exception ignored) {
            // not a zip: the member is still recorded, and check will show what is wrong
        }
        return null;
    }

    private static String slug(String file) {
        String name = file.toLowerCase(java.util.Locale.ROOT).replaceAll("\\.zip$", "").replaceAll("[^a-z0-9_-]+", "_");
        if (!name.matches("[a-z].*")) name = "mod_" + name;
        return name.isEmpty() ? "mod" : name;
    }
}
JAVA
javac -nowarn -cp "$out:$gson" -d "$out" "$out/BundleMain.java"
java -cp "$out:$gson" BundleMain "$@"

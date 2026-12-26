package com.melonman106.vbvclient.mods;

import static com.melonman106.vbvclient.mods.TestKit.any;
import static com.melonman106.vbvclient.mods.TestKit.bytes;
import static com.melonman106.vbvclient.mods.TestKit.check;
import static com.melonman106.vbvclient.mods.TestKit.goodMod;
import static com.melonman106.vbvclient.mods.TestKit.png;
import static com.melonman106.vbvclient.mods.TestKit.read;
import static com.melonman106.vbvclient.mods.TestKit.zip;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Checks for the second mod type: Lua (Zeus) mods next to VBV mods in the plain-JVM mods core. Lua mods are
 * imported, stored, listed and checked; their scripts do not run in this client version yet.
 */
final class LuaModTests {
    private LuaModTests() {}

    private static final String META = "{\"id\":\"lua_demo\",\"name\":\"Eagler Litematica\",\"version\":\"1.9.3\","
        + "\"description\":\"Build from schematics.\",\"authors\":[\"Markrules69\"],\"icon\":\"icon.png\",\"main\":\"main.lua\","
        + "\"api\":1,\"minecraft\":[\"26.*\"],\"permissions\":[\"commands\",\"gl\"],\"license\":\"MIT\"}";
    private static final String MAIN = "local config = require(\"lib.config\")\n"
        + "local function draw()\n    gl.clearColor(0, 0, 0, 1)\nend\n"
        + "commands.register(\"lm\", function() end)\n";

    static void run() {
        types();
        metadata();
        zips();
        store();
        view();
        audit();
        folder();
    }

    private static Map<String, byte[]> goodLua(String id) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("metadata.json", bytes(META.replace("\"lua_demo\"", "\"" + id + "\"")));
        files.put("icon.png", png(64, 64));
        files.put("main.lua", bytes(MAIN));
        files.put("lib/config.lua", bytes("return { LAYER_MODES = { \"all\", \"single\" } }\n"));
        files.put("pack/Texture-Pack.zip", zip(Map.of("pack.mcmeta", bytes("{}"))));
        files.put("README.md", bytes("# docs"));
        files.put("screenshots/01.webp", bytes("xx"));
        return files;
    }

    private static Map<String, byte[]> withMeta(String meta) {
        Map<String, byte[]> files = goodLua("lua_demo");
        files.put("metadata.json", bytes(meta));
        return files;
    }

    private static ModStore newStore(TestKit.MemoryFiles files) {
        return new ModStore(files, id -> id.equals("vbvclient") ? "2.0.0" : null);
    }

    private static ModStore.Installed only(ModStore store, String id) {
        for (ModStore.Installed mod : store.installed()) if (mod.id().equals(id)) return mod;
        throw new IllegalStateException("not stored: " + id);
    }

    private static List<String> texts(List<ModView.Line> lines) {
        List<String> out = new ArrayList<>();
        for (ModView.Line line : lines) out.add(line.text());
        return out;
    }

    static void types() {
        check(ModType.of(ModManifest.Format.VBV) == ModType.VBV && ModType.of(ModManifest.Format.FABRIC) == ModType.VBV
            && ModType.of(ModManifest.Format.LUA) == ModType.LUA, "manifest formats map to mod types");
        check(ModType.LUA.label.contains("Lua") && !ModType.VBV.label.isEmpty(), "every mod type has a label");
        check(read(goodLua("lua_demo")).type() == ModType.LUA && read(goodMod("ruby_tools")).type() == ModType.VBV,
            "a package knows its mod type");
    }

    static void metadata() {
        ModManifest.Result minimal = ModManifest.parse(ModManifest.Format.LUA,
            "{\"id\":\"lua_demo\",\"name\":\"Lua Demo\",\"version\":\"1.0.0\"}");
        check(minimal.ok(), "a minimal metadata.json is accepted: " + minimal.problems());
        ModManifest m = minimal.manifest();
        check(m.format == ModManifest.Format.LUA && m.id.equals("lua_demo") && "icon.png".equals(m.icon),
            "Lua defaults: format, id, icon.png");
        check(m.permissions.isEmpty() && m.survival && !m.multiplayer && m.dependencies.isEmpty() && !m.hasJavaCode
            && m.description.isEmpty(), "Lua defaults: permissions, survival, multiplayer, no dependencies");

        ModManifest.Result full = ModManifest.parse(ModManifest.Format.LUA, META);
        check(full.ok() && full.manifest().permissions.equals(List.of("commands", "gl"))
            && full.manifest().authors.equals(List.of("Markrules69")), "metadata.json permissions and authors: " + full.problems() + " " + full.warnings());
        check(full.manifest().description.equals("Build from schematics.") && full.manifest().version.equals("1.9.3"),
            "metadata.json description and version");

        ModManifest.Result empty = ModManifest.parse(ModManifest.Format.LUA, "{}");
        check(!empty.ok() && empty.problems().size() == 3, "id, name and version are required in metadata.json: " + empty.problems());
        ModManifest.Result reserved = ModManifest.parse(ModManifest.Format.LUA,
            "{\"id\":\"vbvclient\",\"name\":\"X\",\"version\":\"1.0.0\"}");
        check(!reserved.ok() && any(reserved.problems(), "reserved"), "reserved ids are refused for Lua mods too");
        ModManifest.Result bad = ModManifest.parse(ModManifest.Format.LUA, "not json");
        check(!bad.ok() && any(bad.problems(), "not valid JSON"), "broken metadata.json says so: " + bad.problems());
        ModManifest.Result list = ModManifest.parse(ModManifest.Format.LUA, "[]");
        check(!list.ok() && any(list.problems(), "JSON object"), "metadata.json must be an object");
        ModManifest.Result badPerms = ModManifest.parse(ModManifest.Format.LUA,
            "{\"id\":\"lua_demo\",\"name\":\"Lua Demo\",\"version\":\"1.0.0\",\"permissions\":\"gl\"}");
        check(!badPerms.ok() && any(badPerms.problems(), "permissions"), "permissions must be a list");
        ModManifest.Result unknown = ModManifest.parse(ModManifest.Format.LUA,
            "{\"id\":\"lua_demo\",\"name\":\"Lua Demo\",\"version\":\"1.0.0\",\"permissions\":[\"gizmo\",\"gl\"]}");
        check(unknown.ok() && unknown.manifest().permissions.equals(List.of("gl")) && any(unknown.warnings(), "unknown permission"),
            "an unknown permission warns and keeps the known ones: " + unknown.warnings());
        ModManifest.Result longName = ModManifest.parse(ModManifest.Format.LUA,
            "{\"id\":\"lua_demo\",\"name\":\"" + "n".repeat(60) + "\",\"version\":\"1.0.0\"}");
        check(longName.ok() && longName.manifest().name.length() == 48 && any(longName.warnings(), "shortened"),
            "a long Lua mod name is shortened with a warning");
    }

    static void zips() {
        Map<String, byte[]> files = goodLua("lua_demo");
        ModPackage pkg = read(files);
        check(pkg.ok(), "a good Lua mod is accepted: " + pkg.problems);
        check(pkg.type() == ModType.LUA && pkg.lua != null, "package is a Lua mod with details");
        ModLua lua = pkg.lua;
        check(lua.api == 1 && lua.main.equals("main.lua"), "API 1 and main.lua: " + lua.api + " " + lua.main);
        check(lua.scripts.equals(List.of("main.lua", "lib/config.lua")), "main script first, then lib scripts: " + lua.scripts);
        check(lua.scriptBytes == MAIN.length() + "return { LAYER_MODES = { \"all\", \"single\" } }\n".length(), "script bytes counted: " + lua.scriptBytes);
        check(lua.packs.equals(List.of("pack/Texture-Pack.zip")) && lua.packBytes > 0, "bundled pack found: " + lua.packs);
        check(lua.minecraft.equals(List.of("26.*")) && lua.license.equals("MIT"), "minecraft patterns and licence read");
        check(lua.ignoredFiles == 2, "docs and screenshots are left out and counted: " + lua.ignoredFiles);
        check(pkg.files.containsKey("metadata.json") && pkg.files.containsKey("icon.png") && pkg.files.containsKey("lib/config.lua")
            && pkg.files.containsKey("pack/Texture-Pack.zip") && !pkg.files.containsKey("README.md")
            && !pkg.files.containsKey("screenshots/01.webp"), "kept Lua files: " + pkg.files.keySet());
        check(pkg.icon != null && pkg.kinds.equals(List.of("lua")) && pkg.items.isEmpty() && pkg.events.isEmpty(),
            "icon read, kind lua, no JSON content");
        check(pkg.warnings.isEmpty(), "a tidy Lua mod has no warnings: " + pkg.warnings);

        Map<String, byte[]> wrapped = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> e : files.entrySet()) wrapped.put("eagler-litematica-1.9.3/" + e.getKey(), e.getValue());
        ModPackage unwrapped = read(wrapped);
        check(unwrapped.ok() && unwrapped.type() == ModType.LUA && unwrapped.lua != null && unwrapped.lua.ignoredFiles == 2,
            "a Lua zip with one wrapper folder is accepted: " + unwrapped.problems);

        Map<String, byte[]> noMain = goodLua("lua_demo");
        noMain.remove("main.lua");
        ModPackage missing = read(noMain);
        check(!missing.ok() && any(missing.problems, "main script \"main.lua\" is missing"),
            "a missing main script is a problem: " + missing.problems);

        Map<String, byte[]> emptyMain = goodLua("lua_demo");
        emptyMain.put("main.lua", bytes(" \n"));
        ModPackage empty = read(emptyMain);
        check(!empty.ok() && any(empty.problems, "is empty"), "an empty main script is a problem: " + empty.problems);

        check(any(read(withMeta(META.replace("\"main\":\"main.lua\"", "\"main\":\"../evil.lua\""))).problems, "relative .lua path"),
            "main may not leave the zip");
        Map<String, byte[]> renamedMap = withMeta(META.replace("\"main\":\"main.lua\"", "\"main\":\"start.lua\""));
        renamedMap.put("start.lua", bytes("-- start\n"));
        ModPackage renamed = read(renamedMap);
        check(renamed.ok() && renamed.lua.main.equals("start.lua") && renamed.lua.scripts.get(0).equals("start.lua"),
            "metadata can name another main script: " + renamed.problems);

        check(any(read(withMeta(META.replace("\"api\":1", "\"api\":2"))).problems, "API 2"), "a newer Zeus API is refused");
        check(any(read(withMeta(META.replace("\"api\":1", "\"api\":\"one\""))).problems, "whole number"),
            "a non-number api is refused");
        ModPackage noApi = read(withMeta(META.replace(",\"api\":1", "")));
        check(noApi.ok() && noApi.lua.api == 1, "api is optional and defaults to 1: " + noApi.problems);

        Map<String, byte[]> missingLib = goodLua("lua_demo");
        missingLib.put("main.lua", bytes("local a = require(\"lib.nothere\")\nlocal b = require 'lib.also_missing'\nlocal gl = gl\n"));
        ModPackage req = read(missingLib);
        check(req.ok() && any(req.warnings, "lib/nothere.lua") && any(req.warnings, "lib/also_missing.lua"),
            "a require() of a missing file is a warning: " + req.warnings);
        check(!any(req.warnings, "lib.config.lua"), "resolved requires do not warn");

        ModPackage oldMc = read(withMeta(META.replace("\"26.*\"", "\"1.8.x\"")));
        check(oldMc.ok() && any(oldMc.warnings, "1.8.x") && any(oldMc.warnings, "26.2"),
            "another Minecraft version only warns: " + oldMc.warnings);
        ModPackage badMc = read(withMeta(META.replace("\"26.*\"", "\"not a version!\"")));
        check(!badMc.ok() && any(badMc.problems, "version patterns"), "a bad minecraft pattern is a problem: " + badMc.problems);
        check(ModLua.matchesVersion("26.*", "26.2") && ModLua.matchesVersion("26.x", "26.4.1")
            && ModLua.matchesVersion("*", "26.2") && !ModLua.matchesVersion("1.8.x", "26.2")
            && !ModLua.matchesVersion("26.3", "26.2"), "Minecraft version patterns: *, ?, x");

        Map<String, byte[]> both = goodMod("ruby_tools");
        both.put("metadata.json", bytes(META));
        ModPackage vbv = read(both);
        check(vbv.ok() && vbv.type() == ModType.VBV && vbv.lua == null && any(vbv.warnings, "Both metadata.json")
            && !any(vbv.warnings, "Both info.json and fabric.mod.json"), "info.json wins when metadata.json is also there: " + vbv.warnings);

        ModPackage none = read(Map.of("README.md", bytes("hi")));
        check(!none.ok() && any(none.problems, "There is no info.json, fabric.mod.json or metadata.json"),
            "the missing-manifest message names all three files: " + none.problems);
        ModPackage badMeta = read(Map.of("metadata.json", bytes("{}")));
        check(!badMeta.ok() && badMeta.manifest == null, "a metadata.json without id, name and version is refused");
        ModPackage garbage = read(Map.of("metadata.json", bytes("not json")));
        check(!garbage.ok() && any(garbage.problems, "metadata.json is not valid JSON"), "garbage metadata.json says so: " + garbage.problems);
    }

    static void store() {
        TestKit.MemoryFiles files = new TestKit.MemoryFiles();
        ModStore store = newStore(files);
        check(store.install(zip(goodMod("ruby_tools"))).ok() && store.install(zip(goodLua("lua_demo"))).ok(),
            "a VBV mod and a Lua mod install side by side");
        check(store.installed().size() == 2, "both mods are listed");
        ModStore.Installed lua = only(store, "lua_demo");
        check(lua.enabled() && lua.pkg().type() == ModType.LUA && lua.pkg().lua != null, "a Lua mod is stored with its details");

        ModStore.Plan plan = store.plan();
        check(plan.active().size() == 1 && plan.active().get(0).manifest.id.equals("ruby_tools"),
            "only the VBV mod is active: " + plan.active());
        check(plan.isUnsupported("lua_demo") && !plan.isActive("lua_demo") && plan.isActive("ruby_tools"),
            "the Lua mod is kept but marked as not run, not blocked: " + plan.unsupported() + " " + plan.blocked());
        check(!plan.blocked().containsKey("lua_demo"), "a Lua mod is not reported as a load failure");

        store.setEnabled("lua_demo", false);
        ModStore.Plan off = store.plan();
        check(off.blocked().get("lua_demo").equals(List.of("Turned off.")) && !off.isUnsupported("lua_demo"),
            "a turned-off Lua mod says turned off: " + off.blocked());
        store.setEnabled("lua_demo", true);

        ModStore.Applied applied = store.apply(store.plan());
        check(applied.problems().isEmpty() && applied.mods().size() == 1 && applied.mods().get(0).manifest.id.equals("ruby_tools"),
            "apply publishes only the VBV mod: " + applied.problems());
        boolean published = false;
        for (String key : files.map.keySet()) {
            if (key.startsWith("applied/") && key.contains("lua_demo")) published = true;
        }
        check(!published, "no applied copy of the Lua mod is published: " + files.map.keySet());

        check(!store.install(zip(goodLua("vbvclient"))).ok(), "a Lua mod cannot take a reserved id");
        Map<String, byte[]> noMain = Map.of("metadata.json", bytes("{\"id\":\"lua_demo\",\"name\":\"Lua Demo\",\"version\":\"1.0.0\"}"));
        check(!store.install(zip(noMain)).ok(), "a Lua mod without main.lua is refused at import");
        check(store.remove("lua_demo") && !store.hasMod("lua_demo") && store.installed().size() == 1, "a Lua mod can be removed");
    }

    static void view() {
        TestKit.MemoryFiles files = new TestKit.MemoryFiles();
        ModStore store = newStore(files);
        store.install(zip(goodLua("lua_demo")));
        ModStore.Installed lua = only(store, "lua_demo");
        ModStore.Plan plan = store.plan();
        Map<String, Long> loaded = Map.of();
        check(ModView.status(lua, plan, loaded) == ModView.Status.UNSUPPORTED, "an enabled Lua mod is marked as not run");

        List<ModView.Line> lines = ModView.details(lua, plan, loaded);
        List<String> texts = texts(lines);
        check(lines.get(0).tone() == ModView.Tone.WARN && lines.get(0).text().contains("Lua mod"),
            "the Lua status sentence leads: " + texts.get(0));
        check(any(texts, "Type: Lua mod (Zeus)"), "details say it is a Lua mod");
        check(any(texts, "Zeus mod API: 1") && any(texts, "Main script: main.lua"), "details show the API and main script");
        check(any(texts, "Scripts: 2 Lua files") && any(texts, "For Minecraft: 26.*") && any(texts, "License: MIT"),
            "details show scripts, game version and licence");
        check(any(texts, "Bundled texture pack: pack/Texture-Pack.zip") && any(texts, "Left out: 2 files"),
            "details show the pack and what was left out");
        check(any(texts, "do not run in this client version yet") && !any(texts, ModLua.NOT_RUN),
            "the not-run fact is said once when the mod is enabled");
        check(!any(texts, "Why it is not loaded") && !any(texts, "No items.") && !any(texts, "textures and language files are still applied")
            && !any(texts, "Made as a") && !any(texts, "the author's setting"), "Lua details do not use the VBV wording");
        check(any(texts, "Survival: yes   Multiplayer: no (defaults; metadata.json may set these)"), "Lua survival and multiplayer are named as defaults");
        check(any(texts, "Uses gl and commands; declares commands and gl."), "permissions are read from the Lua scripts: " + texts);

        List<String> server = texts(ModView.serverLines(ModServers.defaultFor(false), false, true));
        check(server.get(1).equals(ModServers.describe(ModServers.defaultFor(false)) + " (the mod's default)"),
            "Lua server rule says it is the mod's default: " + server.get(1));
        check(any(server, "whether this mod is named in the mods list") && !any(server, "Items and blocks"),
            "Lua server lines do not talk about items and blocks: " + server);
        check(texts(ModView.serverLines(ModServers.defaultFor(true), false)).get(1).endsWith("(the author's setting)"),
            "the VBV server line still says author's setting");
        check(ModView.summary(List.of(lua), plan, loaded).equals("1 mod imported, 0 loaded now"),
            "the summary counts it as imported, not loaded: " + ModView.summary(List.of(lua), plan, loaded));

        store.setEnabled("lua_demo", false);
        check(ModView.status(only(store, "lua_demo"), store.plan(), loaded) == ModView.Status.DISABLED,
            "a turned-off Lua mod is disabled");
        check(any(texts(ModView.details(only(store, "lua_demo"), store.plan(), loaded)), ModLua.NOT_RUN),
            "a turned-off Lua mod still says its scripts do not run");
        store.setEnabled("lua_demo", true);
        store.setSafeMode(true);
        check(ModView.status(only(store, "lua_demo"), store.plan(), loaded) == ModView.Status.SAFE_MODE,
            "safe mode wins over the Lua status");
        store.setSafeMode(false);

        // Undeclared permissions, without the VBV "still loads" wording.
        TestKit.MemoryFiles files2 = new TestKit.MemoryFiles();
        ModStore store2 = newStore(files2);
        store2.install(zip(withMeta(META.replace("\"permissions\":[\"commands\",\"gl\"]", "\"permissions\":[]"))));
        List<String> undeclared = texts(ModView.details(only(store2, "lua_demo"), store2.plan(), loaded));
        check(any(undeclared, "Undeclared: gl, commands. Declaring them only makes this visible"),
            "Lua undeclared permissions do not say the mod still loads: " + undeclared);
        check(any(undeclared, "Uses gl and commands; declares none."), "Lua undeclared permissions list both uses");
        check(!any(undeclared, "The mod still loads"), "Lua details never say the mod still loads");

        // A VBV mod keeps its old wording: one "Made as a ..." line, no "Type:" line.
        ModStore store3 = newStore(new TestKit.MemoryFiles());
        store3.install(zip(goodMod("ruby_tools")));
        List<String> vbv = texts(ModView.details(only(store3, "ruby_tools"), store3.plan(), loaded));
        check(any(vbv, "Made as a VBV mod (info.json)") && !any(vbv, "Type:") && any(vbv, "(the author's setting)"),
            "VBV details do not repeat the type: " + vbv);
    }

    static void audit() {
        ModPackage pkg = read(goodLua("lua_demo"));
        ModAudit.Permissions perms = ModAudit.permissions(pkg);
        check(perms.used().equals(List.of("gl", "commands")) && perms.declaresEverything(),
            "Lua scripts show gl and commands as used: " + perms.used());
        Map<String, byte[]> undeclaredMap = withMeta(META.replace("\"permissions\":[\"commands\",\"gl\"]", "\"permissions\":[]"));
        ModAudit.Permissions undeclared = ModAudit.permissions(read(undeclaredMap));
        check(undeclared.undeclared().equals(List.of("gl", "commands")),
            "undeclared Lua permissions are listed: " + undeclared.undeclared());

        ModAudit.Check check = ModAudit.check(zip(goodLua("lua_demo")));
        check(check.ok() && check.lua(), "the checker accepts a good Lua mod: " + check.text());
        check(check.text().contains("accepts and keeps it") && !check.text().contains("would load it"),
            "the Lua report says it is not run: " + check.text());
        check(any(check.notes(), "Type: Lua mod (Zeus), API 1, main script main.lua, 2 Lua files")
            && any(check.notes(), "Content: Lua scripts"), "the Lua report has type notes: " + check.notes());
        check(any(check.warnings(), ModLua.NOT_RUN), "the Lua report warns that scripts do not run: " + check.warnings());

        ModAudit.Check noPerms = ModAudit.check(zip(undeclaredMap));
        check(noPerms.ok() && any(noPerms.warnings(), "does not declare \"permissions\""), "undeclared permissions warn in the report");
        Map<String, byte[]> noIcon = goodLua("lua_demo");
        noIcon.remove("icon.png");
        ModAudit.Check noIconCheck = ModAudit.check(zip(noIcon));
        check(noIconCheck.ok() && any(noIconCheck.warnings(), "icon \"icon.png\" is missing") && !any(noIconCheck.warnings(), "No usable"),
            "a missing Lua icon warns about icon.png once: " + noIconCheck.warnings());
        Map<String, byte[]> noIcon2 = goodLua("lua_demo");
        noIcon2.put("icon.png", bytes("not an image"));
        ModAudit.Check badIconCheck = ModAudit.check(zip(noIcon2));
        check(badIconCheck.ok() && any(badIconCheck.warnings(), "not a PNG image") && !any(badIconCheck.warnings(), "No usable"),
            "an unusable Lua icon is reported once: " + badIconCheck.warnings());
        check(!any(noIconCheck.warnings(), "No usable") && any(noIconCheck.warnings(), "icon \"icon.png\" is missing"),
            "a missing Lua icon is reported once by the reader: " + noIconCheck.warnings());
        Map<String, byte[]> broken = goodLua("lua_demo");
        broken.remove("main.lua");
        ModAudit.Check brokenCheck = ModAudit.check(zip(broken));
        check(!brokenCheck.ok() && brokenCheck.text().contains("NOT LOADABLE"),
            "a broken Lua mod is not loadable: " + brokenCheck.text());
    }

    /** A Mods folder with one Lua zip, in memory. */
    private static final class SimpleFolder implements ModFolderSource {
        private String name = "";
        private byte[] bytes = new byte[0];
        private long modified;

        void put(String name, byte[] bytes, long modified) {
            this.name = name;
            this.bytes = bytes;
            this.modified = modified;
        }

        @Override public String state() { return READY; }
        @Override public String folderName() { return "Storage"; }
        @Override public String error() { return ""; }
        @Override public int count() { return name.isEmpty() ? 0 : 1; }
        @Override public String name(int i) { return name; }
        @Override public long size(int i) { return bytes.length; }
        @Override public long modified(int i) { return modified; }
        @Override public boolean tooBig(int i) { return false; }
        @Override public byte[] bytes(int i) { return bytes; }
    }

    static void folder() {
        TestKit.MemoryFiles files = new TestKit.MemoryFiles();
        ModStore store = newStore(files);
        SimpleFolder folder = new SimpleFolder();
        folder.put("lua_demo.zip", zip(goodLua("lua_demo")), 100);
        ModFolderSync.Result result = ModFolderSync.run(store, folder);
        check(result.added().equals(List.of("lua_demo")) && store.hasMod("lua_demo"),
            "folder sync picks up a Lua mod: " + result.added() + " " + result.problems());
        ModStore.Installed lua = only(store, "lua_demo");
        check(lua.pkg().type() == ModType.LUA && store.plan().isUnsupported("lua_demo") && !store.plan().isActive("lua_demo"),
            "a folder Lua mod is kept and marked as not run like an imported one: " + store.plan().unsupported());
    }
}

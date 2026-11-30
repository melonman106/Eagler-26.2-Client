package com.melonman106.vbvclient.mods;

import static com.melonman106.vbvclient.mods.TestKit.any;
import static com.melonman106.vbvclient.mods.TestKit.bytes;
import static com.melonman106.vbvclient.mods.TestKit.check;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Per-server rules, the mods list a server is sent, and the Forge, NeoForge and Quilt fakes. */
final class ServerTests {
    private ServerTests() {}

    static void run() {
        addresses();
        rules();
        storedRules();
        loaderFakes();
        modsList();
        modsListLimits();
        view();
    }

    private static ModPackage mod(String id, boolean multiplayer, String extra) {
        Map<String, byte[]> files = TestKit.goodMod(id);
        files.put("info.json", bytes("{\"schema\":1,\"id\":\"" + id + "\",\"name\":\"Mod " + id + "\",\"version\":\"1.2.3\",\"description\":\"d\","
            + "\"authors\":[\"Example Author\"],\"provides\":[\"item\"],\"survival\":true,\"multiplayer\":" + multiplayer + extra + "}"));
        ModPackage pkg = TestKit.read(files);
        check(pkg.problems.isEmpty(), "test mod " + id + " reads: " + pkg.problems);
        return pkg;
    }

    private static void addresses() {
        check(ModServers.normalise("  Play.Example.COM  ").equals("play.example.com"), "lower case and trimmed");
        check(ModServers.normalise("wss://play.example.com").equals("play.example.com"), "wss:// is dropped");
        check(ModServers.normalise("ws://play.example.com/").equals("play.example.com"), "ws:// and the trailing slash are dropped");
        check(ModServers.normalise("wss://play.example.com:443").equals("play.example.com"), "the default port of wss is dropped");
        check(ModServers.normalise("ws://play.example.com:80/lobby").equals("play.example.com/lobby"), "the default port of ws is dropped, the path stays");
        check(ModServers.normalise("wss://play.example.com:8443").equals("play.example.com:8443"), "another port stays");
        check(ModServers.normalise("play.example.com:443").equals("play.example.com:443"), "without a scheme no port is dropped");
        check(ModServers.normalise("https://a.b").equals("a.b") && ModServers.normalise("http://a.b:80").equals("a.b"), "http and https too");
        check(ModServers.normalise("").isEmpty() && ModServers.normalise(null).isEmpty() && ModServers.normalise("   ").isEmpty(), "empty is not an address");
        check(ModServers.normalise("play example.com").isEmpty(), "spaces are not allowed inside an address");
        check(ModServers.normalise("ftp://example.com").isEmpty(), "an unknown scheme is not an address");
        check(ModServers.normalise("wss:///x").isEmpty() && ModServers.normalise("/x").isEmpty(), "no host, no address");
        check(ModServers.normalise("a".repeat(ModServers.MAX_ADDRESS + 1)).isEmpty(), "too long is not an address");
        check(ModServers.normalise("a\u0001b").isEmpty(), "control characters are not allowed");

        check(ModServers.sameServer("play.example.com", "wss://play.example.com"), "a plain host matches the same host with a scheme");
        check(ModServers.sameServer("wss://Play.Example.com/", "play.example.com"), "scheme and case do not matter on either side");
        check(ModServers.sameServer("play.example.com", "play.example.com:25565"), "a host with no port matches any port");
        check(ModServers.sameServer("play.example.com", "ws://play.example.com:8080/lobby"), "...and any path");
        check(!ModServers.sameServer("play.example.com:25565", "play.example.com:25566"), "a rule with a port needs that port");
        check(ModServers.sameServer("play.example.com:25565", "play.example.com:25565"), "same port matches");
        check(!ModServers.sameServer("play.example.com:25565", "play.example.com"), "a rule with a port does not match the bare host");
        check(!ModServers.sameServer("play.example.com", "play.example.org"), "another host does not match");
        check(!ModServers.sameServer("example.com", "play.example.com"), "a parent domain does not match a subdomain");
        check(!ModServers.sameServer("play.example.com/lobby", "play.example.com/other"), "a rule with a path needs that path");
        check(!ModServers.sameServer("", "play.example.com") && !ModServers.sameServer("play.example.com", ""), "nothing matches an empty address");
        check(ModServers.sameServer("[::1]", "[::1]:25565"), "an IPv6 host with no port matches any port");
        check(ModServers.sameServer("127.0.0.1", "127.0.0.1:25565"), "an IPv4 host too");
    }

    private static void rules() {
        check(ModServers.defaultFor(true).mode() == ModServers.Mode.ALL && ModServers.defaultFor(false).mode() == ModServers.Mode.OFF, "the author's setting is the default");
        String server = "wss://play.example.com";
        check(ModServers.allowed(ModServers.Rule.all(), server), "all: allowed");
        check(!ModServers.allowed(ModServers.Rule.off(), server), "off: not allowed on a server");
        check(ModServers.allowed(ModServers.Rule.off(), "") && ModServers.allowed(ModServers.Rule.off(), null), "off: no server means singleplayer, which is always allowed");
        check(ModServers.allowed(ModServers.Rule.listed(List.of()), null), "an empty list is still fine in singleplayer");
        ModServers.Rule listed = ModServers.Rule.listed(List.of("play.example.com", "other.net:25570"));
        check(ModServers.allowed(listed, server) && ModServers.allowed(listed, "other.net:25570"), "listed: the listed servers are allowed");
        check(!ModServers.allowed(listed, "other.net") && !ModServers.allowed(listed, "evil.example"), "listed: the others are not");
        check(!ModServers.allowed(ModServers.Rule.listed(List.of()), server), "an empty list allows no server");

        ModServers.Rule rule = ModServers.Rule.off().withServer("WSS://Play.Example.com/");
        check(rule.mode() == ModServers.Mode.LISTED && rule.servers().equals(List.of("play.example.com")), "withServer lists the server, normalised, and switches to listed: " + rule);
        check(rule.withServer("play.example.com").servers().size() == 1, "adding the same server twice keeps one");
        check(rule.withServer("not an address").equals(rule), "an invalid address changes nothing");
        check(rule.withServer("b.net").servers().equals(List.of("play.example.com", "b.net")), "servers keep the order they were added in");
        check(rule.withoutServer("PLAY.example.com").servers().isEmpty() && rule.withoutServer("PLAY.example.com").mode() == ModServers.Mode.LISTED, "removing the last server leaves an empty listed rule");
        check(ModServers.Rule.all().withServer("a.net").servers().equals(List.of("a.net")), "adding a server to 'all' starts a list with only that one");
        ModServers.Rule full = ModServers.Rule.listed(List.of());
        for (int i = 0; i < ModServers.MAX_SERVERS + 5; i++) full = full.withServer("h" + i + ".net");
        check(full.servers().size() == ModServers.MAX_SERVERS, "the list is capped at " + ModServers.MAX_SERVERS);
        try {
            ModServers.Rule.listed(List.of("a")).servers().add("b");
            check(false, "the list of a rule cannot be changed");
        } catch (UnsupportedOperationException expected) {
            check(true, "the list of a rule cannot be changed");
        }
        check(ModServers.describe(ModServers.Rule.off()).startsWith("Off"), "describe: off");
        check(ModServers.describe(ModServers.Rule.all()).equals("Every server"), "describe: all");
        check(ModServers.describe(listed).equals("Only play.example.com, other.net:25570"), "describe: listed " + ModServers.describe(listed));
        check(ModServers.describe(ModServers.Rule.listed(List.of())).contains("none"), "describe: an empty list says none");
    }

    private static void storedRules() {
        TestKit.MemoryFiles memory = new TestKit.MemoryFiles();
        ModStore store = new ModStore(memory, id -> null);
        check(store.install(TestKit.zip(modFiles("open_mod", true, ""))).ok() && store.install(TestKit.zip(modFiles("closed_mod", false, ""))).ok(), "(two mods installed)");
        ModManifest open = manifestOf(store, "open_mod");
        ModManifest closed = manifestOf(store, "closed_mod");
        check(store.serverRule(open).mode() == ModServers.Mode.ALL && store.serverRule(closed).mode() == ModServers.Mode.OFF, "no stored rule: the author's setting applies");
        check(store.storedServerRule("open_mod") == null, "nothing is stored until the player sets a rule");
        check(!memory.map.containsKey(ModStore.FOLDER + "/state.json") || !new String(memory.map.get(ModStore.FOLDER + "/state.json"), StandardCharsets.UTF_8).contains("servers"), "and nothing is written for it");

        check(store.setServerRule("closed_mod", ModServers.Rule.listed(List.of("play.example.com", "b.net"))), "(set a listed rule)");
        ModServers.Rule rule = store.serverRule(closed);
        check(rule.mode() == ModServers.Mode.LISTED && rule.servers().equals(List.of("play.example.com", "b.net")), "a listed rule is stored: " + rule);
        check(store.storedServerRule("open_mod") == null, "the other mod is untouched");
        check(store.setServerRule("open_mod", ModServers.Rule.off()) && store.serverRule(open).mode() == ModServers.Mode.OFF, "the player can switch an author-allowed mod off");
        check(store.setServerRule("open_mod", ModServers.Rule.all()) && store.serverRule(open).mode() == ModServers.Mode.ALL && store.storedServerRule("open_mod") != null, "...or set 'all' explicitly");
        check(new ModStore(memory, id -> null).serverRule(closed).servers().size() == 2, "rules survive a new store over the same files");

        // A setting survives the mod being replaced by a newer file, but not its removal.
        check(store.install(TestKit.zip(modFiles("closed_mod", false, ""))).ok(), "(replaced)");
        check(store.serverRule(manifestOf(store, "closed_mod")).mode() == ModServers.Mode.LISTED, "a replaced mod keeps its rule");
        check(store.setEnabled("closed_mod", false) && store.serverRule(manifestOf(store, "closed_mod")).mode() == ModServers.Mode.LISTED, "turning a mod off keeps its rule");
        check(store.clearServerRule("closed_mod") && store.serverRule(manifestOf(store, "closed_mod")).mode() == ModServers.Mode.OFF, "clearing goes back to the author's setting");
        check(store.clearServerRule("closed_mod") && store.clearServerRule("never_there"), "clearing a rule that is not there is fine");
        check(store.setServerRule("closed_mod", ModServers.Rule.all()), "(set again)");
        check(store.remove("closed_mod"), "(removed)");
        check(store.installFromFolder(TestKit.zip(modFiles("closed_mod", false, "")), "x.zip", 1, 1).ok() && store.storedServerRule("closed_mod") == null, "a removed mod's rule is gone");

        check(!store.setServerRule("Bad Id!", ModServers.Rule.all()), "a rule for an invalid id is refused");

        // Damaged state is ignored, never an error.
        memory.map.put(ModStore.FOLDER + "/state.json", bytes("{\"servers\":5}"));
        check(store.storedServerRule("open_mod") == null, "a servers section of the wrong kind is ignored");
        memory.map.put(ModStore.FOLDER + "/state.json", bytes("{\"servers\":{\"open_mod\":{\"mode\":\"sometimes\"},\"closed_mod\":\"x\"}}"));
        check(store.storedServerRule("open_mod") == null && store.storedServerRule("closed_mod") == null, "an unknown mode or a wrong entry is ignored");
        memory.map.put(ModStore.FOLDER + "/state.json", bytes("{\"servers\":{\"open_mod\":{\"mode\":\"listed\",\"servers\":[\"A.NET\",\"a.net\",5,\"bad address\",\"wss://c.net/\"]}}}"));
        check(store.storedServerRule("open_mod").servers().equals(List.of("a.net", "c.net")), "stored addresses are cleaned: " + store.storedServerRule("open_mod").servers());
        memory.map.put(ModStore.FOLDER + "/state.json", bytes("{\"servers\":{\"open_mod\":{\"mode\":\"listed\"}}}"));
        check(store.storedServerRule("open_mod").servers().isEmpty() && store.storedServerRule("open_mod").mode() == ModServers.Mode.LISTED, "a listed rule without servers is an empty list");
    }

    private static Map<String, byte[]> modFiles(String id, boolean multiplayer, String extra) {
        Map<String, byte[]> files = TestKit.goodMod(id);
        files.put("info.json", bytes("{\"schema\":1,\"id\":\"" + id + "\",\"name\":\"Mod " + id + "\",\"version\":\"1.2.3\",\"description\":\"d\","
            + "\"authors\":[\"Example Author\"],\"provides\":[\"item\"],\"survival\":true,\"multiplayer\":" + multiplayer + extra + "}"));
        return files;
    }

    private static ModManifest manifestOf(ModStore store, String id) {
        for (ModStore.Installed installed : store.installed()) if (installed.id().equals(id)) return installed.pkg().manifest;
        throw new IllegalStateException("not stored: " + id);
    }

    private static void loaderFakes() {
        for (String id : List.of("forge", "neoforge", "quilt_loader", "quilted_fabric_api")) {
            FabricFaker.Provided p = FabricFaker.find(id);
            check(p != null && p.backing() == FabricFaker.Backing.FAKED && p.name().contains("faked"), id + " is provided and labelled as faked");
            check(FabricFaker.isReserved(id), id + " cannot be used as a mod id");
        }
        check(FabricFaker.normalise("MinecraftForge").equals("forge") && FabricFaker.normalise("neo-forge").equals("neoforge"), "Forge and NeoForge spellings");
        check(FabricFaker.normalise("quilt-loader").equals("quilt_loader") && FabricFaker.normalise("qsl").equals("quilted_fabric_api"), "Quilt spellings");
        check(FabricFaker.isLoader("fabric-loader") && FabricFaker.isLoader("Forge") && FabricFaker.isLoader("neoforge") && FabricFaker.isLoader("quilt-loader"), "loaders are recognised");
        check(!FabricFaker.isLoader("fabric-api") && !FabricFaker.isLoader("minecraft") && !FabricFaker.isLoader("some_mod"), "...and nothing else is");
        Map<String, String> realistic = Map.of("forge", ">=47", "neoforge", ">=21", "quilt_loader", ">=0.20");
        for (Map.Entry<String, String> want : realistic.entrySet()) {
            String id = want.getKey();
            FabricFaker.Resolution r = FabricFaker.resolve(List.of(new FabricFaker.Dependency(id, ModVersion.Range.parse(want.getValue()), FabricFaker.Kind.REQUIRES)), v -> null);
            check(r.ok() && r.faked().contains(id) && r.warnings().isEmpty(), id + " " + want.getValue() + " is accepted without a warning and reported as faked: " + r);
        }
        FabricFaker.Resolution quiltAsForge = FabricFaker.resolve(List.of(new FabricFaker.Dependency("quilt_loader", ModVersion.Range.parse(">=47"), FabricFaker.Kind.REQUIRES)), v -> null);
        check(quiltAsForge.ok() && !quiltAsForge.warnings().isEmpty(), "a range Quilt's placeholder cannot meet is accepted, with a warning");
        FabricFaker.Resolution odd = FabricFaker.resolve(List.of(new FabricFaker.Dependency("forge", ModVersion.Range.parse("<1.0"), FabricFaker.Kind.REQUIRES)), v -> null);
        check(odd.ok() && !odd.warnings().isEmpty(), "a range the placeholder cannot meet is still accepted, with a warning");
        FabricFaker.Resolution conflicts = FabricFaker.resolve(List.of(new FabricFaker.Dependency("forge", ModVersion.Range.any(), FabricFaker.Kind.CONFLICTS)), v -> null);
        check(conflicts.ok() && conflicts.faked().isEmpty(), "a conflict with a faked loader never triggers");

        ModPackage forgeMod = mod("forge_user", true, ",\"requires\":{\"forge\":\">=47\",\"minecraft\":\"*\"}");
        check(forgeMod.manifest.dependencies.stream().anyMatch(d -> d.id().equals("forge")), "info.json can name forge");
        TestKit.MemoryFiles memory = new TestKit.MemoryFiles();
        ModStore store = new ModStore(memory, id -> null);
        check(store.install(TestKit.zip(modFiles("forge_user", true, ",\"requires\":{\"neoforge\":\">=21\"}"))).ok(), "a mod that requires neoforge installs");
        check(store.plan().active().size() == 1, "and loads: " + store.plan().blocked());
        check(store.plan().resolutions().get("forge_user").faked().contains("neoforge"), "and the plan says neoforge was faked");
        ModPackage fabricJson = TestKit.read(fabricMod("fab_user", "\"quilt_loader\":\"*\",\"forge\":\"*\""));
        check(fabricJson.problems.isEmpty() && fabricJson.manifest.dependencies.size() == 2, "a fabric.mod.json can depend on them too: " + fabricJson.problems);
    }

    private static Map<String, byte[]> fabricMod(String id, String depends) {
        Map<String, byte[]> files = TestKit.goodMod(id);
        files.remove("info.json");
        files.put("fabric.mod.json", bytes("{\"schemaVersion\":1,\"id\":\"" + id + "\",\"version\":\"1.0.0\",\"name\":\"Fab\",\"depends\":{" + depends + "}}"));
        return files;
    }

    private static ModsList.Input input(String address, List<ModPackage> loaded, Set<String> off, Map<String, ModServers.Rule> rules) {
        return new ModsList.Input(address, "2.0.0", "26.2", loaded, id -> !off.contains(id),
            manifest -> rules.getOrDefault(manifest.id, ModServers.defaultFor(manifest.multiplayer)));
    }

    private static List<String> ids(ModsList.Result result) {
        List<String> ids = new ArrayList<>();
        for (ModsList.Entry entry : result.entries()) ids.add(entry.id());
        return ids;
    }

    private static void modsList() {
        ModPackage a = mod("alpha", true, "");
        ModPackage b = mod("bravo", true, "");
        ModPackage c = mod("charlie", false, "");
        List<ModPackage> loaded = List.of(c, b, a);

        ModsList.Result all = ModsList.build(input("wss://play.example.com", loaded, Set.of(), Map.of()));
        check(ids(all).equals(List.of("minecraft", "fabricloader", "fabric-api", "vbvclient", "alpha", "bravo")), "core entries first, then allowed mods by id: " + ids(all));
        check(all.leftOut().equals(Map.of("charlie", "not allowed on this server")), "a mod the author did not allow in multiplayer is left out: " + all.leftOut());
        check(!all.truncated(), "nothing was cut");

        JsonObject json = JsonParser.parseString(all.json()).getAsJsonObject();
        check(json.get("format").getAsInt() == 1 && json.get("client").getAsString().equals("vbvclient") && json.get("clientVersion").getAsString().equals("2.0.0")
            && json.get("minecraft").getAsString().equals("26.2"), "the header: " + all.json());
        JsonArray mods = json.getAsJsonArray("mods");
        check(mods.size() == 6, "six entries in the text");
        JsonObject loader = mods.get(1).getAsJsonObject();
        check(loader.get("id").getAsString().equals("fabricloader") && loader.get("emulated").getAsBoolean() && loader.get("backing").getAsString().equals("faked")
            && loader.get("kind").getAsString().equals("loader") && loader.get("version").getAsString().equals(FabricFaker.LOADER_VERSION), "the loader is listed and marked emulated: " + loader);
        JsonObject api = mods.get(2).getAsJsonObject();
        check(api.get("id").getAsString().equals("fabric-api") && api.get("emulated").getAsBoolean() && api.get("backing").getAsString().equals("partial")
            && api.get("kind").getAsString().equals("api"), "Fabric API is listed and marked emulated, partly backed: " + api);
        JsonObject client = mods.get(3).getAsJsonObject();
        check(client.get("id").getAsString().equals("vbvclient") && client.get("kind").getAsString().equals("client") && !client.has("emulated"), "this client is listed and is not marked emulated");
        JsonObject game = mods.get(0).getAsJsonObject();
        check(game.get("kind").getAsString().equals("game") && game.get("version").getAsString().equals("26.2") && !game.has("emulated"), "the game is listed");
        JsonObject alpha = mods.get(4).getAsJsonObject();
        check(alpha.get("id").getAsString().equals("alpha") && alpha.get("name").getAsString().equals("Mod alpha") && alpha.get("version").getAsString().equals("1.2.3")
            && alpha.get("kind").getAsString().equals("mod") && !alpha.has("emulated"), "an imported mod: " + alpha);

        // A mod that is turned off is not in the list, even though it is still loaded this session.
        ModsList.Result off = ModsList.build(input("wss://play.example.com", loaded, Set.of("alpha"), Map.of()));
        check(ids(off).equals(List.of("minecraft", "fabricloader", "fabric-api", "vbvclient", "bravo")) && off.leftOut().get("alpha").equals("turned off"), "a disabled mod is not sent: " + ids(off));
        check(!off.json().contains("\"alpha\""), "...and its id is nowhere in the text");

        // The loader and Fabric API are in the list even when there are no imported mods.
        ModsList.Result none = ModsList.build(input("wss://play.example.com", List.of(), Set.of(), Map.of()));
        check(ids(none).equals(List.of("minecraft", "fabricloader", "fabric-api", "vbvclient")), "no mods: still the game, loader, Fabric API and this client");

        // Per-server rules.
        Map<String, ModServers.Rule> rules = Map.of(
            "alpha", ModServers.Rule.listed(List.of("play.example.com")),
            "bravo", ModServers.Rule.off(),
            "charlie", ModServers.Rule.listed(List.of("other.net")));
        ModsList.Result serverOne = ModsList.build(input("wss://play.example.com", loaded, Set.of(), rules));
        check(ids(serverOne).equals(List.of("minecraft", "fabricloader", "fabric-api", "vbvclient", "alpha")), "server one is told about alpha only: " + ids(serverOne));
        ModsList.Result serverTwo = ModsList.build(input("other.net:25570", loaded, Set.of(), rules));
        check(ids(serverTwo).equals(List.of("minecraft", "fabricloader", "fabric-api", "vbvclient", "charlie")), "another server is told about charlie only: " + ids(serverTwo));
        check(serverTwo.leftOut().keySet().equals(Set.of("alpha", "bravo")), "and the others are left out: " + serverTwo.leftOut());

        // The mods an included mod names are reported as emulated, once.
        ModPackage needsForge = mod("needs_forge", true, ",\"requires\":{\"forge\":\">=47\",\"fabric-item-api-v1\":\"*\",\"fabric-api\":\"*\",\"minecraft\":\"*\"},\"conflicts\":{\"quilt_loader\":\"*\"}");
        ModPackage alsoForge = mod("also_forge", true, ",\"requires\":{\"forge\":\"*\",\"neoforge\":\"*\"}");
        ModsList.Result extra = ModsList.build(input("a.net", List.of(needsForge, alsoForge), Set.of(), Map.of()));
        check(ids(extra).equals(List.of("minecraft", "fabricloader", "fabric-api", "vbvclient", "also_forge", "needs_forge", "fabric-item-api-v1", "forge", "neoforge")),
            "emulated dependencies follow the mods, sorted, with no repeats and no conflicts: " + ids(extra));
        for (ModsList.Entry entry : extra.entries()) {
            if (entry.id().equals("forge") || entry.id().equals("neoforge")) {
                check(entry.emulated() && entry.kind().equals("loader") && entry.backing().equals("faked"), entry.id() + " is a faked loader");
            }
            if (entry.id().equals("fabric-item-api-v1")) check(entry.emulated() && entry.kind().equals("api") && entry.backing().equals("partial"), "a Fabric API module is emulated, partial");
        }
        ModsList.Result hidden = ModsList.build(input("a.net", List.of(needsForge), Set.of("needs_forge"), Map.of()));
        check(!ids(hidden).contains("forge") && !ids(hidden).contains("fabric-item-api-v1"), "a mod that is left out does not bring its emulated dependencies along");

        // No server: the list can still be built (a preview) and every enabled mod is allowed.
        ModsList.Result preview = ModsList.build(input("", loaded, Set.of(), Map.of()));
        check(ids(preview).contains("charlie"), "with no address nothing is left out for the rule");
    }

    private static void modsListLimits() {
        List<ModPackage> many = new ArrayList<>();
        for (int i = 0; i < 400; i++) many.add(mod(String.format("many_%03d", i), true, ""));
        ModsList.Result big = ModsList.build(input("a.net", many, Set.of(), Map.of()));
        int size = big.json().getBytes(StandardCharsets.UTF_8).length;
        check(size <= ModsList.MAX_BYTES, "a long list is cut to " + ModsList.MAX_BYTES + " bytes (got " + size + ")");
        check(big.truncated() && JsonParser.parseString(big.json()).getAsJsonObject().get("truncated").getAsBoolean(), "and says it was cut");
        check(ids(big).subList(0, 4).equals(List.of("minecraft", "fabricloader", "fabric-api", "vbvclient")), "the core entries are never cut");
        check(big.entries().size() > 100 && big.entries().size() < 404, "a good part of the list is kept: " + big.entries().size());
        check(ids(big).contains("many_000") && !ids(big).contains("many_399"), "the cut is from the end");
        check(size < 32767 - 10, "always below what a vanilla server accepts in a custom payload");
        JsonObject parsed = JsonParser.parseString(big.json()).getAsJsonObject();
        check(parsed.getAsJsonArray("mods").size() == big.entries().size(), "the text and the entries agree");

        // Names with unusual characters stay valid JSON.
        Map<String, byte[]> files = TestKit.goodMod("quoted");
        files.put("info.json", bytes("{\"schema\":1,\"id\":\"quoted\",\"name\":\"A \\\"quoted\\\" \\u00e9 name\",\"version\":\"1.0.0\",\"description\":\"d\",\"authors\":[],\"provides\":[\"item\"],\"survival\":true,\"multiplayer\":true}"));
        ModsList.Result quoted = ModsList.build(input("a.net", List.of(TestKit.read(files)), Set.of(), Map.of()));
        check(JsonParser.parseString(quoted.json()).getAsJsonObject().getAsJsonArray("mods").get(4).getAsJsonObject().get("name").getAsString().contains("\"quoted\""), "quotes in a name are escaped");
        check(any(List.of(quoted.json()), "\"emulated\":true"), "the text carries the emulated flag");
    }

    private static void view() {
        List<ModView.Line> author = ModView.serverLines(ModServers.Rule.all(), false);
        check(author.get(0).text().equals("Servers") && author.get(0).tone() == ModView.Tone.HEADING, "servers section heading");
        check(author.get(1).text().equals("Every server (the author's setting)"), "default rule line: " + author.get(1).text());
        check(ModView.serverLines(ModServers.Rule.off(), true).get(1).text().equals("Off (no server) (your setting)"), "custom rule line");
        check(ModView.serverLines(ModServers.Rule.listed(List.of()), true).get(1).tone() == ModView.Tone.WARN, "an empty list is a warning");
        check(any(texts(author), "cannot switch them per server") && any(texts(author), "singleplayer"), "the section says what the rule can and cannot do");
    }

    private static List<String> texts(List<ModView.Line> lines) {
        List<String> out = new ArrayList<>();
        for (ModView.Line line : lines) out.add(line.text());
        return out;
    }
}

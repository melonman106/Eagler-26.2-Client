package com.melonman106.vbv.serverside;

import com.melonman106.vbv.serverside.protocol.Config;
import com.melonman106.vbv.serverside.protocol.DungeonBalance;
import com.melonman106.vbv.serverside.protocol.DungeonLayout;
import com.melonman106.vbv.serverside.protocol.DungeonLedger;
import com.melonman106.vbv.serverside.protocol.DungeonShop;
import com.melonman106.vbv.serverside.protocol.DungeonTitles;
import com.melonman106.vbv.serverside.protocol.Json;
import com.melonman106.vbv.serverside.protocol.ModDataMessage;
import com.melonman106.vbv.serverside.protocol.ModsCheck;
import com.melonman106.vbv.serverside.protocol.ModsList;
import com.melonman106.vbv.serverside.protocol.RequiredModsMessage;
import com.melonman106.vbv.serverside.protocol.Requirement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Checks for the parts of the server mod that use no game classes: the JSON reader, the client's mods list, the
 * config and its limits, the required-mods message and the version rules. Run by {@code test/run-protocol-tests.sh}.
 */
final class ProtocolSelfTest {
    private static int checks;
    private static int failed;

    private ProtocolSelfTest() {}

    public static void main(String[] args) {
        json();
        modsList();
        requirements();
        requiredMessage();
        versions();
        checks();
        config();
        modData();
        DungeonProtocolTests.run();
        System.out.println(checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failed++;
            System.out.println("FAIL: " + what);
        }
    }

    // ---- JSON ----

    private static void json() {
        Map<String, Object> object = Json.asObject(Json.parse(
            "{\"a\":1,\"b\":[true,false,null,\"x\\u00e9\"],\"c\":{\"d\":-2.5e3}}"));
        check(object != null && Json.integer(object.get("a"), 0) == 1, "a number is read");
        List<Object> b = Json.asArray(object.get("b"));
        check(b != null && b.size() == 4 && Boolean.TRUE.equals(b.get(0)) && b.get(2) == null, "an array is read");
        check("xé".equals(b.get(3)), "a \\u escape is read");
        Map<String, Object> c = Json.asObject(object.get("c"));
        check(c != null && Json.integer(c.get("d"), 0) == -2500, "a signed fraction with an exponent is read");
        check(Json.integer(1.5, -1) == -1, "a fraction is not a whole number");

        check(throwsParse("{\"a\":1} trailing"), "text after the value is rejected");
        check(throwsParse("{\"a\":}"), "a missing value is rejected");
        check(throwsParse("[1,2"), "an unfinished array is rejected");
        check(throwsParse("\"" + "x".repeat(Json.MAX_TEXT) + "\""), "text longer than the limit is rejected");
        check(throwsParse("[".repeat(40) + "]".repeat(40)), "deep nesting is rejected");

        check(Json.trim("  a\u0001b  ", 10).equals("ab"), "control characters are dropped");
        check(Json.trim("abcdef", 3).equals("abc"), "text is cut to the limit");
        check(Json.write(object).contains("\"a\":1"), "the writer writes keys and values");
        Object round = Json.parse(Json.write(object));
        check(Json.asArray(Json.asObject(round).get("b")).size() == 4, "the writer's text reads back");
    }

    private static boolean throwsParse(String text) {
        try {
            Json.parse(text);
            return false;
        } catch (RuntimeException ex) {
            return true;
        }
    }

    // ---- the client's mods list ----

    private static final String SAMPLE_LIST = """
        {"format":1,"client":"vbvclient","clientVersion":"2.0.0","minecraft":"26.2",
         "mods":[
          {"id":"minecraft","name":"Minecraft","version":"26.2","kind":"game"},
          {"id":"fabricloader","name":"Fabric Loader (faked)","version":"0.16.14","kind":"loader","emulated":true,"backing":"faked"},
          {"id":"fabric-api","name":"Fabric API (faked)","version":"0.121.0+26.2","kind":"api","emulated":true,"backing":"partial"},
          {"id":"vbvclient","name":"ViaBackportVisuals Client","version":"2.0.0","kind":"client"},
          {"id":"critical_strike","name":"Critical Strike","version":"1.0.6","kind":"mod"}]}
        """;

    private static void modsList() {
        ModsList.Result list = ModsList.parse(SAMPLE_LIST);
        check(list.ok(), "the sample list is accepted: " + list.problems());
        check(list.entries().size() == 5, "the sample list has five entries");
        check("1.0.6".equals(list.versions().get("critical_strike")), "the mods are mapped by id and keep their version");
        check(list.entries().get(2).emulated() && "partial".equals(list.entries().get(2).backing()), "the emulated Fabric API entry keeps its backing");
        check("vbvclient".equals(list.client()) && "26.2".equals(list.minecraft()), "the client and game are read");
        check(!list.truncated(), "a full list is not truncated");

        ModsList.Result format = ModsList.parse(SAMPLE_LIST.replace("\"format\":1", "\"format\":2"));
        check(!format.ok(), "another format is refused");

        ModsList.Result twice = ModsList.parse(SAMPLE_LIST.replace("\"id\":\"critical_strike\"", "\"id\":\"vbvclient\""));
        check(!twice.ok(), "a repeated id is refused");

        ModsList.Result namespaced = ModsList.parse(SAMPLE_LIST.replace("\"id\":\"critical_strike\"", "\"id\":\"vbv:critical_strike\""));
        check(!namespaced.ok(), "a namespaced id is refused");

        ModsList.Result noList = ModsList.parse("{\"format\":1,\"client\":\"vbvclient\"}");
        check(!noList.ok(), "a message without a mods list is refused");

        ModsList.Result kind = ModsList.parse(SAMPLE_LIST.replace("\"kind\":\"mod\"", "\"kind\":\"magic\""));
        check(!kind.ok(), "an unknown kind is refused");

        ModsList.Result truncated = ModsList.parse(SAMPLE_LIST.replace("\"minecraft\":\"26.2\"", "\"minecraft\":\"26.2\",\"truncated\":true"));
        check(truncated.ok() && truncated.truncated(), "the truncated flag is read");

        check(!ModsList.parse("not json").ok(), "broken JSON is refused");
    }

    // ---- requirements ----

    private static final String VALID_REQUIREMENT = """
        {"id":"critical_strike","name":"Critical Strike","version":">=1.0.0",
         "url":"https://packs.example.com/critical_strike-1.0.6.zip",
         "sha256":"0123456789ABCDEF0123456789abcdef0123456789abcdef0123456789abcdef","size":48213}
        """;

    private static void requirements() {
        Requirement.Parsed parsed = Requirement.parse(Json.parse(VALID_REQUIREMENT), "mods[0]");
        check(parsed.problems().isEmpty(), "the sample requirement is accepted: " + parsed.problems());
        Requirement requirement = parsed.requirement();
        check(requirement != null && requirement.id().equals("critical_strike"), "the id is kept");
        check(requirement.sha256().equals(requirement.sha256().toLowerCase(java.util.Locale.ROOT)), "the hash is lower-cased");
        check(requirement.size() == 48213L, "the size is kept");

        check(hasProblem(VALID_REQUIREMENT.replace("https://", "http://")), "a non-HTTPS download is refused");
        check(hasProblem(VALID_REQUIREMENT.replace("packs.example.com", "localhost")), "a host without a dot is refused");
        check(hasProblem(VALID_REQUIREMENT.replace("sha256\":\"0123", "sha256\":\"01")), "a short hash is refused");
        check(hasProblem(VALID_REQUIREMENT.replace("\"size\":48213", "\"size\":0")), "a zero size is refused");
        check(hasProblem(VALID_REQUIREMENT.replace("\"size\":48213", "\"size\":" + (Requirement.MAX_SIZE + 1))), "an oversized download is refused");
        check(hasProblem(VALID_REQUIREMENT.replace("\"id\":\"critical_strike\"", "\"id\":\"vbvclient:critical_strike\"")), "a namespaced requirement id is refused");

        Requirement.Parsed defaulted = Requirement.parse(Json.parse(
            "{\"id\":\"arena_pack\",\"url\":\"https://a.example/x.zip\",\"sha256\":\"" + "a".repeat(64) + "\",\"size\":1}"), "mods[1]");
        check(defaulted.problems().isEmpty(), "name and version are optional: " + defaulted.problems());
        check(defaulted.requirement().name().equals("arena_pack") && defaulted.requirement().version().equals("*"), "name defaults to the id and version to *");

        List<Requirement> many = new ArrayList<>();
        for (int i = 0; i < Requirement.MAX_MODS + 1; i++) many.add(requirement);
        check(!Requirement.validate(many).isEmpty(), "more than the client's maximum is refused");

        check(!Requirement.validate(List.of(requirement, requirement)).isEmpty(), "the same id twice is refused");
    }

    private static boolean hasProblem(String json) {
        return !Requirement.parse(Json.parse(json), "mods[0]").problems().isEmpty();
    }

    // ---- the message the client reads ----

    private static void requiredMessage() {
        Requirement first = Requirement.parse(Json.parse(VALID_REQUIREMENT), "mods[0]").requirement();
        Requirement second = Requirement.parse(Json.parse(VALID_REQUIREMENT
            .replace("critical_strike", "arena_pack")
            .replace("\"url\":\"https://packs.example.com/critical_strike-1.0.6.zip\"", "\"url\":\"https://a.example/arena.zip\"")), "mods[1]").requirement();
        String json = RequiredModsMessage.build("  This server uses the Arena weapon pack.  ", List.of(first, second));
        Map<String, Object> root = Json.asObject(Json.parse(json));
        check(Json.integer(root.get("format"), 0) == RequiredModsMessage.FORMAT, "the message is format 1");
        check("This server uses the Arena weapon pack.".equals(root.get("message")), "the message text is trimmed");
        List<Object> mods = Json.asArray(root.get("mods"));
        check(mods.size() == 2, "both mods are in the message");
        Map<String, Object> entry = Json.asObject(mods.get(0));
        check("critical_strike".equals(entry.get("id")) && "Critical Strike".equals(entry.get("name")), "id and name are written");
        check(">=1.0.0".equals(entry.get("version")) && "48213".equals(Json.write(entry.get("size"))), "version and size are written");
        check("https://packs.example.com/critical_strike-1.0.6.zip".equals(entry.get("url")), "the url is written");
        check("1.0.6".equals(Json.asObject(mods.get(1)).get("version")) || ">=1.0.0".equals(Json.asObject(mods.get(1)).get("version")), "the second entry is written");

        String longText = "x".repeat(400);
        String cut = RequiredModsMessage.build(longText, List.of(first));
        check(String.valueOf(Json.asObject(Json.parse(cut)).get("message")).length() == RequiredModsMessage.MAX_MESSAGE, "a long message is cut to the client's limit");
    }

    // ---- version ranges ----

    private static void versions() {
        check(matches(">=1.2.0", "1.2.0") && !matches(">=1.2.0", "1.1.9"), ">=");
        check(matches(">1.2.0", "1.2.1") && !matches(">1.2.0", "1.2.0"), ">");
        check(matches("<=1.2", "1.2.0") && !matches("<=1.2", "1.2.1"), "<=");
        check(matches("1.2.x", "1.2.9") && !matches("1.2.x", "1.3.0"), "a wildcard");
        check(matches("~1.2", "1.2.9") && !matches("~1.2", "1.3.0"), "~ keeps the minor");
        check(matches("^1.2", "1.9.0") && !matches("^1.2", "2.0.0"), "^ keeps the major");
        check(matches(">=1.0 <2.0", "1.5") && !matches(">=1.0 <2.0", "2.0"), "two comparators must both hold");
        check(matches("1.0 || 2.0", "2.0") && !matches("1.0 || 2.0", "3.0"), "alternatives");
        check(matches("*", "0.121.0+26.2"), "* matches the emulated Fabric API version");
        check(matches("*", "anything"), "* matches a name that is not a number");
        check(matches("beta", "beta") && !matches("beta", "beta2"), "a name only matches itself");
        check(!matches(">=2", "1.0"), "a lower version does not satisfy the range");
    }

    private static boolean matches(String range, String version) {
        return com.melonman106.vbv.serverside.protocol.ModVersion.Range.parse(range)
            .matches(com.melonman106.vbv.serverside.protocol.ModVersion.parse(version));
    }

    // ---- the check ----

    private static void checks() {
        Requirement requirement = Requirement.parse(Json.parse(VALID_REQUIREMENT), "mods[0]").requirement();
        ModsList.Result list = ModsList.parse(SAMPLE_LIST);

        check(ModsCheck.satisfied(List.of(requirement), list), "critical_strike 1.0.6 satisfies >=1.0.0");
        check(!ModsCheck.satisfied(List.of(requirement), null), "no list means missing");
        check(ModsCheck.check(List.of(requirement), null).get(0).detail().contains("no mods list"), "the reason says no list arrived");

        ModsList.Result without = ModsList.parse(SAMPLE_LIST.replace("\"id\":\"critical_strike\"", "\"id\":\"other_pack\""));
        ModsCheck.Missing missing = ModsCheck.check(List.of(requirement), without).get(0);
        check(missing.detail().contains("not installed"), "a missing mod says so: " + missing.detail());
        check(missing.label().contains("Critical Strike") && missing.label().contains("critical_strike"), "the label names the mod");

        ModsList.Result old = ModsList.parse(SAMPLE_LIST.replace("\"version\":\"1.0.6\"", "\"version\":\"0.9.0\""));
        ModsCheck.Missing outdated = ModsCheck.check(List.of(requirement), old).get(0);
        check(outdated.detail().contains("needs >=1.0.0") && outdated.detail().contains("0.9.0"), "an old version says what is needed: " + outdated.detail());

        Requirement api = Requirement.parse(Json.parse(VALID_REQUIREMENT
            .replace("critical_strike", "fabric-api")
            .replace(">=1.0.0", ">=0.100.0")), "mods[0]").requirement();
        check(ModsCheck.satisfied(List.of(api), list), "the emulated Fabric API entry satisfies a Fabric API requirement");
        check(ModsCheck.summary(List.of(missing)).contains("critical_strike"), "the summary names the ids");
    }

    // ---- server to mod messages ----

    private static void modData() {
        Map<String, Object> hud = Json.asObject(Json.parse(
            ModDataMessage.hud("ruby_tools", "QUEST", List.of("Bring 3 rubies"))));
        check(hud != null && Json.integer(hud.get("format"), 0) == 1, "a mod_data message carries format 1");
        check("ruby_tools".equals(hud.get("mod")) && "hud".equals(hud.get("type")), "a hud message names its mod and type");
        check("QUEST".equals(hud.get("title")) && Json.asArray(hud.get("lines")).equals(List.of("Bring 3 rubies")),
            "a hud message carries its title and lines");
        check(throwsBad(() -> ModDataMessage.hud("ruby_tools", "  ", List.of("x"))), "an empty title is refused");
        check(throwsBad(() -> ModDataMessage.hud("ruby_tools", "Q",
            List.of("1", "2", "3", "4", "5", "6", "7", "8", "9"))), "a ninth hud line is refused");
        check(throwsBad(() -> ModDataMessage.hud("Bad Id", "Q", List.of("x"))), "a bad mod id is refused");

        Map<String, Object> message = Json.asObject(Json.parse(ModDataMessage.message("ruby_tools", "The gate opens.", true)));
        check(Boolean.TRUE.equals(message.get("actionbar")) && "The gate opens.".equals(message.get("text")),
            "an action-bar message carries its flag");
        check(throwsBad(() -> ModDataMessage.message("ruby_tools", "   ", false)), "an empty message is refused");

        Map<String, Object> channel = Json.asObject(Json.parse(ModDataMessage.channel("ruby_tools", "Boss_Phase", "2")));
        check("boss_phase".equals(channel.get("channel")) && "2".equals(channel.get("value")),
            "a channel is lowercased and carries its value");
        check(throwsBad(() -> ModDataMessage.channel("ruby_tools", "not a channel", null)), "a bad channel is refused");

        Map<String, Object> palette = Json.asObject(Json.parse(ModDataMessage.palette("worldmap", List.of("#7A7A7A", "#8b5a2b"))));
        check(Json.asArray(palette.get("colors")).equals(List.of("#7a7a7a", "#8b5a2b")), "palette colours are lowercased");
        check(throwsBad(() -> ModDataMessage.palette("worldmap", List.of("red"))), "a palette colour must be #RRGGBB");

        int[] indices = new int[ModDataMessage.CELLS];
        for (int i = 0; i < indices.length; i++) indices[i] = i % 64;
        String cells = ModDataMessage.cells(indices);
        check(cells.length() == ModDataMessage.CELLS && cells.charAt(0) == 'A' && cells.charAt(255) == '_',
            "cells cover index 0-63 across the whole chunk");
        check(throwsBad(() -> ModDataMessage.cells(new int[10])), "a short cell array is refused");

        Map<String, Object> chunks = Json.asObject(Json.parse(ModDataMessage.chunks("worldmap", List.of(
            new ModDataMessage.Chunk(0, 0, cells, "overworld"), new ModDataMessage.Chunk(-3, 7, cells, "the_nether")))));
        List<Object> list = Json.asArray(chunks.get("chunks"));
        check(list != null && list.size() == 2, "a chunk batch keeps both chunks");
        Map<String, Object> first = Json.asObject(list.get(0));
        check("minecraft:overworld".equals(first.get("d")) && cells.equals(first.get("c")), "a chunk names its dimension");
        Map<String, Object> second = Json.asObject(list.get(1));
        check("minecraft:the_nether".equals(second.get("d")) && Json.integer(second.get("x"), 0) == -3, "a chunk keeps its coordinates");
        check(throwsBad(() -> ModDataMessage.chunks("worldmap", List.of(
            new ModDataMessage.Chunk(0, 0, "short", null)))), "a short chunk is refused");
        check(throwsBad(() -> ModDataMessage.chunks("worldmap", List.of(
            new ModDataMessage.Chunk(0, 0, cells, "Not A Dimension")))), "a bad dimension is refused");

        Map<String, Object> clear = Json.asObject(Json.parse(ModDataMessage.clear("ruby_tools")));
        check("clear".equals(clear.get("type")) && clear.size() == 3, "a clear message has only format, mod and type");
    }

    private static boolean throwsBad(Runnable action) {
        try {
            action.run();
            return false;
        } catch (IllegalArgumentException expected) {
            return true;
        }
    }

    // ---- config ----

    private static void config() {
        Config defaults = Config.parse(Config.defaults());
        check(defaults.problems.isEmpty(), "the default config is valid: " + defaults.problems);
        check(defaults.mods.isEmpty() && !defaults.enforce, "the default config requires nothing");
        check(defaults.message.equals(Config.DEFAULT_MESSAGE), "the default config has the standard message");
        check(defaults.modsListTimeoutSeconds == 5, "the default mods-list timeout");
        check(defaults.allowClientsWithoutRegistrySync, "clients without registry sync are allowed by default");

        String one = """
            {"message":"Pack night","enforce":true,"modsListTimeoutSeconds":0,
             "mods":[%s]}
            """.formatted(VALID_REQUIREMENT);
        Config loaded = Config.parse(one);
        check(loaded.problems.isEmpty(), "a valid config loads: " + loaded.problems);
        check(loaded.mods.size() == 1 && loaded.enforce, "the config's mod and flag are read");
        check(loaded.message.equals("Pack night"), "the message is read");
        check(loaded.modsListTimeoutSeconds == 1, "the timeout is clamped");

        Config strict = Config.parse("{\"allowClientsWithoutRegistrySync\":false,\"mods\":[]}");
        check(!strict.allowClientsWithoutRegistrySync, "the registry-sync switch can be turned off");

        Config broken = Config.parse("""
            {"mods":[%s,{"id":"bad id","url":"http://x.example/a.zip","sha256":"nope","size":0}]}
            """.formatted(VALID_REQUIREMENT));
        check(broken.mods.size() == 1 && !broken.problems.isEmpty(), "a broken entry is skipped and reported");

        Config notJson = Config.parse("{not json");
        check(notJson.mods.isEmpty() && !notJson.problems.isEmpty(), "broken JSON gives an empty config and a problem");

        Config noList = Config.parse("{\"enforce\":true}");
        check(noList.mods.isEmpty() && !noList.problems.isEmpty(), "a config without a mods list is reported");
    }

}

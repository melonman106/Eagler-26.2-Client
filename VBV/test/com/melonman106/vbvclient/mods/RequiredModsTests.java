package com.melonman106.vbvclient.mods;

import static com.melonman106.vbvclient.mods.TestKit.check;

import java.util.List;
import java.util.Map;

/** The server-required-mods message: what it accepts, and what each entry needs. */
final class RequiredModsTests {
    private static final String HASH = "a".repeat(64);
    private static final String URL = "https://example.com/packs/test_mod.zip";

    private RequiredModsTests() {}

    static void run() {
        parsing();
        checking();
    }

    private static String json(String mods) {
        return "{\"format\":1,\"mods\":[" + mods + "]}";
    }

    private static String mod(String id, String version, String url, String hash, long size) {
        return "{\"id\":\"" + id + "\",\"version\":\"" + version + "\",\"url\":\"" + url + "\",\"sha256\":\"" + hash + "\",\"size\":" + size + "}";
    }

    private static void parsing() {
        String bare = "{\"id\":\"test_mod\",\"version\":\">=1.0\",\"url\":\"" + URL + "\",\"sha256\":\"" + HASH.toUpperCase() + "\",\"size\":1234}";
        RequiredMods.Result ok = RequiredMods.parse(json(bare));
        check(ok.ok() && ok.entries().size() == 1, "required mods: a valid entry is accepted: " + ok.problems());
        RequiredMods.Entry entry = ok.entries().get(0);
        check(entry.name().equals("test_mod"), "required mods: the name defaults to the id");
        check(entry.sha256().equals(HASH), "required mods: the hash is normalised to lower case");
        check(entry.size() == 1234L, "required mods: the size is kept");

        RequiredMods.Result named = RequiredMods.parse("{\"format\":1,\"message\":\"Install the PvP pack.\",\"mods\":["
            + "{\"id\":\"test_mod\",\"name\":\"Test Pack\",\"url\":\"" + URL + "\",\"sha256\":\"" + HASH + "\",\"size\":1}]}");
        check(named.ok() && named.entries().get(0).name().equals("Test Pack"), "required mods: a name is used when given");
        check(named.message().equals("Install the PvP pack."), "required mods: the message is kept");

        check(!RequiredMods.parse("not json").ok(), "required mods: invalid JSON is refused");
        check(!RequiredMods.parse("[]").ok(), "required mods: a JSON array is refused");
        check(!RequiredMods.parse("{\"format\":2,\"mods\":[]}").ok(), "required mods: another format is refused");
        check(!RequiredMods.parse("{\"format\":1}").ok(), "required mods: a missing mods list is refused");
        check(!RequiredMods.parse(json(mod("test_mod", "1", "http://example.com/a.zip", HASH, 1))).ok(),
            "required mods: an http download is refused");
        check(!RequiredMods.parse(json(mod("test_mod", "1", "https:///a.zip", HASH, 1))).ok(),
            "required mods: a URL without a host is refused");
        check(!RequiredMods.parse(json(mod("test_mod", "1", "https://user:pass@example.com/a.zip", HASH, 1))).ok(),
            "required mods: credentials in the URL are refused");
        check(!RequiredMods.parse(json(mod("test_mod", "1", URL, "abc", 1))).ok(), "required mods: a short hash is refused");
        check(!RequiredMods.parse(json(mod("Test_Mod", "1", URL, HASH, 1))).ok(), "required mods: an invalid id is refused");
        check(!RequiredMods.parse(json(mod("vbv:test_mod", "1", URL, HASH, 1))).ok(),
            "required mods: an id with a namespace is refused (ids are exact, with no prefix)");
        check(!RequiredMods.parse(json(mod("vbvclient:test_mod", "1", URL, HASH, 1))).ok(),
            "required mods: the client id is not a prefix for mod ids");
        check(!RequiredMods.parse(json(mod("test_mod", "1", URL, HASH, 0))).ok(), "required mods: a zero size is refused");
        check(!RequiredMods.parse(json(mod("test_mod", "1", URL, HASH, RequiredMods.MAX_SIZE + 1))).ok(),
            "required mods: a mod over 24 MiB is refused");
        check(!RequiredMods.parse(json(mod("test_mod", "1", URL, HASH, 1) + "," + mod("test_mod", "2", URL, HASH, 1))).ok(),
            "required mods: a duplicate id is refused");
        check(!RequiredMods.parse(json(mod("test_mod_1", "1", URL, HASH, 20L * 1024 * 1024) + ","
            + mod("test_mod_2", "1", URL, HASH, 20L * 1024 * 1024) + ","
            + mod("test_mod_3", "1", URL, HASH, 20L * 1024 * 1024) + ","
            + mod("test_mod_4", "1", URL, HASH, 20L * 1024 * 1024) + ","
            + mod("test_mod_5", "1", URL, HASH, 20L * 1024 * 1024))).ok(),
            "required mods: more than 96 MiB in total is refused");

        StringBuilder many = new StringBuilder();
        for (int i = 0; i < RequiredMods.MAX_MODS + 1; i++) {
            if (i > 0) many.append(',');
            many.append(mod("test_mod_" + i, "1", URL, HASH, 1));
        }
        check(!RequiredMods.parse(json(many.toString())).ok(), "required mods: more than 16 entries is refused");
    }

    private static void checking() {
        RequiredMods.Result result = RequiredMods.parse(json(mod("test_mod", ">=1.0 <2.0", URL, HASH, 100)));
        check(result.ok(), "required mods: the check fixture parses: " + result.problems());

        List<RequiredMods.Check> present = RequiredMods.check(result, Map.of("test_mod", "1.2.0"), Map.of());
        check(present.get(0).state() == RequiredMods.State.PRESENT, "required mods: a listed matching version is present");
        check(RequiredMods.satisfied(present), "required mods: a present list is satisfied");

        List<RequiredMods.Check> missing = RequiredMods.check(result, Map.of(), Map.of());
        check(missing.get(0).state() == RequiredMods.State.MISSING && missing.get(0).needsDownload(),
            "required mods: an absent mod is missing and downloaded");
        List<RequiredMods.Check> namespaced = RequiredMods.check(result, Map.of("vbv:test_mod", "1.2.0"), Map.of());
        check(namespaced.get(0).state() == RequiredMods.State.MISSING,
            "required mods: ids are matched exactly, never with a vbv: or vbvclient: prefix");
        check(!RequiredMods.satisfied(missing), "required mods: a missing mod is not satisfied");
        check(RequiredMods.downloadBytes(missing) == 100L, "required mods: the download size is counted");

        List<RequiredMods.Check> outdated = RequiredMods.check(result, Map.of(), Map.of("test_mod", "2.1.0"));
        check(outdated.get(0).state() == RequiredMods.State.OUTDATED && outdated.get(0).needsDownload(),
            "required mods: an installed but incompatible version is outdated");
        check(outdated.get(0).detail().contains(">=1.0 <2.0"), "required mods: the detail names the wanted range");

        List<RequiredMods.Check> inactive = RequiredMods.check(result, Map.of(), Map.of("test_mod", "1.5.0"));
        check(inactive.get(0).state() == RequiredMods.State.NOT_ACTIVE && !inactive.get(0).needsDownload(),
            "required mods: installed but not listed is not active and is not downloaded again");

        RequiredMods.Result exact = RequiredMods.parse(json(mod("test_mod", "1.0.6", URL, HASH, 1)));
        check(RequiredMods.check(exact, Map.of("test_mod", "1.0.6"), Map.of()).get(0).state() == RequiredMods.State.PRESENT,
            "required mods: an exact version matches");
        check(RequiredMods.check(exact, Map.of("test_mod", "1.0.7"), Map.of()).get(0).state() == RequiredMods.State.MISSING,
            "required mods: a different exact version does not match (and was never installed)");
    }
}

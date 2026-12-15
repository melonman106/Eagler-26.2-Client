package com.melonman106.vbvclient.mods;

import java.util.List;
import java.util.Map;

/** Plain-JVM checks for the mod worldgen rules and placement. No game classes are used. */
public final class ModWorldgenRulesTests {
    private static int checks;

    public static void main(String[] args) {
        merge();
        matching();
        placement();
        System.out.println("ModWorldgenRulesTests: " + checks + " checks passed");
    }

    private static void merge() {
        String json = """
            { "ores": [
                { "block": "ruby_ore", "replace": ["#minecraft:stone_ore_replaceables"], "size": 3,
                  "per_chunk": 2, "y": [-16, 16], "biomes": ["minecraft:plains"] },
                { "block": "ruby_ore", "replace": ["minecraft:deepslate"], "size": 2,
                  "per_chunk": 1, "y": [-48, -16], "biomes": ["#minecraft:is_overworld"] },
                { "block": "sapphire_ore", "size": 4, "per_chunk": 1 }
            ], "patches": [] }
            """;
        ModWorldgen.Result result = ModWorldgen.parse("testmod", json);
        expect(result.problems().isEmpty(), "the example worldgen.json parses without problems");
        Map<String, ModWorldgenRules.Rule> rules = ModWorldgenRules.byBlock(result.worldgen());
        expect(rules.size() == 2, "two block ids become two rules");
        ModWorldgenRules.Rule ruby = rules.get("testmod:ruby_ore");
        expect(ruby != null, "the namespaced ruby ore has a rule");
        expect(ruby.replace().equals(List.of("#minecraft:stone_ore_replaceables", "minecraft:deepslate")),
            "two rules for one block share their replace lists");
        expect(ruby.biomes().equals(List.of("minecraft:plains", "#minecraft:is_overworld")),
            "two rules for one block share their biome lists");
        ModWorldgenRules.Rule sapphire = rules.get("testmod:sapphire_ore");
        expect(sapphire != null
                && sapphire.biomes().equals(List.of("#minecraft:is_overworld"))
                && sapphire.replace().equals(List.of("#minecraft:stone_ore_replaceables")),
            "a rule with no lists takes the documented defaults");
        expect(ModWorldgenRules.byBlock(null).isEmpty(), "a missing definition has no rules");
    }

    private static void matching() {
        expect(ModWorldgenRules.matches(List.of(), "minecraft:plains", null), "an empty list matches everything");
        expect(ModWorldgenRules.matches(null, "minecraft:plains", null), "a null list matches everything");
        expect(ModWorldgenRules.matches(List.of("minecraft:plains"), "minecraft:plains", null), "an id matches itself");
        expect(!ModWorldgenRules.matches(List.of("minecraft:plains"), "minecraft:desert", null),
            "a different id does not match");
        expect(ModWorldgenRules.matches(List.of("#minecraft:is_overworld"), "minecraft:plains", tag -> tag.equals("minecraft:is_overworld")),
            "a tag entry asks the tag test without the leading #");
        expect(!ModWorldgenRules.matches(List.of("#minecraft:is_overworld"), "minecraft:plains", tag -> {
            throw new IllegalStateException("bad tag");
        }), "a throwing tag test does not match and does not escape");
        expect(ModWorldgenRules.matches(List.of("#bad"), "minecraft:plains", tag -> true),
            "a tag entry that the test accepts matches");
        expect(!ModWorldgenRules.matches(List.of("#a", "minecraft:desert"), "minecraft:plains", tag -> false),
            "no entry matching means no match");
    }

    private static void placement() {
        String json = """
            { "ores": [ { "block": "ruby_ore", "size": 5, "per_chunk": 2, "y": [-8, 8] } ], "patches": [] }
            """;
        ModWorldgen.Def def = ModWorldgen.parse("testmod", json).worldgen();
        List<ModWorldgen.Placement> first = ModWorldgen.place(def, 424242L, 7, -3);
        List<ModWorldgen.Placement> again = ModWorldgen.place(def, 424242L, 7, -3);
        expect(!first.isEmpty(), "the ore rules place blocks");
        expect(first.equals(again), "the same seed and chunk place the same blocks");
        boolean inBounds = true;
        for (ModWorldgen.Placement spot : first) {
            if (spot.x() < 0 || spot.x() > 15 || spot.z() < 0 || spot.z() > 15 || spot.y() < -8 || spot.y() > 8) {
                inBounds = false;
            }
        }
        expect(inBounds, "every placement stays inside the chunk and the y range");
        expect(ModWorldgen.place(def, 424242L, 8, -3) != null, "a different chunk is answered too");

        ModWorldgen.Def none = ModWorldgen.parse("testmod",
            "{ \"ores\": [ { \"block\": \"ruby_ore\", \"per_chunk\": 0 } ], \"patches\": [] }").worldgen();
        expect(ModWorldgen.place(none, 1L, 0, 0).isEmpty(), "per_chunk 0 places nothing");
        expect(ModWorldgen.place(null, 1L, 0, 0).isEmpty(), "a missing definition places nothing");
    }

    private static void expect(boolean value, String what) {
        checks++;
        if (!value) throw new AssertionError("failed: " + what);
    }
}

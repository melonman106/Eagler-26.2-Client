package com.melonman106.vbvclient.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The optional {@code tool} object of an item in {@code items.json}: what turns a plain item into a pickaxe, axe,
 * shovel or hoe that mines at a speed and harvests the blocks it should.
 *
 * <pre>{@code
 * { "id": "ruby_pickaxe", "durability": 1800, "attack_damage": 3,
 *   "tool": { "type": "pickaxe", "tier": "diamond", "speed": 8,
 *             "correct_for": ["#minecraft:mineable/pickaxe"], "damage_per_block": 1 } }
 * }</pre>
 *
 * <p>The tier decides which blocks that need a better tool still drop (the vanilla {@code needs_*_tool} tags); the
 * {@code correct_for} list is what the tool is fast on and what it harvests correctly. No game classes are used here, so
 * a plain-JVM test can read the file.</p>
 */
public final class ModTools {
    public static final List<String> TYPES = List.of("pickaxe", "axe", "shovel", "hoe", "shears", "sword");
    /** Vanilla tiers, lowest first. The number is the harvest level the {@code needs_*_tool} tags compare against. */
    public static final List<String> TIERS = List.of("wood", "gold", "stone", "iron", "diamond", "netherite");
    public static final int MAX_CORRECT_FOR = 32;

    private static final Pattern LOCATION = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");
    private static final Set<String> KNOWN = Set.of("type", "tier", "speed", "correct_for", "damage_per_block");

    /**
     * One tool. {@code correctFor} holds full ids or {@code #tag}s; {@code speed} is the mining multiplier (1 is by
     * hand, 8 is a diamond pickaxe).
     */
    public record Def(String type, String tier, float speed, List<String> correctFor, int damagePerBlock) {
        /** The harvest level: wood and gold 0, stone 1, iron 2, diamond 3, netherite 4. */
        public int harvestLevel() {
            switch (tier) {
                case "stone": return 1;
                case "iron": return 2;
                case "diamond": return 3;
                case "netherite": return 4;
                default: return 0;
            }
        }

        /** True when the item can be used as a weapon of this type (only a sword adds sweeping). */
        public boolean isSword() { return "sword".equals(type); }

        /** The vanilla block tag this type is fast on, unless the mod named its own list. */
        public String defaultTag() { return "#minecraft:mineable/" + type; }
    }

    private ModTools() {}

    /** Reads one item's {@code tool} object; returns null and fills {@code problems} when it is not usable. */
    static Def parse(String modId, JsonObject object, String where, List<String> problems, List<String> warnings) {
        for (String key : object.keySet()) {
            if (!KNOWN.contains(key)) warnings.add(where + ": unknown tool field \"" + key + "\" is ignored.");
        }
        String type = text(object, "type", where, problems);
        if (type == null) return null;
        type = type.toLowerCase(Locale.ROOT);
        if (!TYPES.contains(type)) {
            problems.add(where + ": tool.type must be one of " + String.join(", ", TYPES) + ".");
            return null;
        }
        String tier = text(object, "tier", where, problems);
        if (tier == null) tier = "iron";
        tier = tier.toLowerCase(Locale.ROOT);
        if (!TIERS.contains(tier)) {
            problems.add(where + ": tool.tier must be one of " + String.join(", ", TIERS) + ".");
            return null;
        }
        Double speed = number(object, "speed", where, 0.1, 100, problems);
        float miningSpeed = speed == null ? defaultSpeed(type, tier) : speed.floatValue();
        int damagePerBlock = integer(object, "damage_per_block", where, 1, 0, 100, problems);

        List<String> correctFor = new ArrayList<>();
        JsonElement list = object.get("correct_for");
        if (list == null || list.isJsonNull()) {
            correctFor.add("#minecraft:mineable/" + type);
        } else if (!list.isJsonArray()) {
            problems.add(where + ": tool.correct_for must be a list of block ids or #tags.");
            return null;
        } else {
            JsonArray array = list.getAsJsonArray();
            if (array.isEmpty() || array.size() > MAX_CORRECT_FOR) {
                problems.add(where + ": tool.correct_for must list 1-" + MAX_CORRECT_FOR + " block ids or #tags.");
                return null;
            }
            for (JsonElement entry : array) {
                String value = entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString() ? entry.getAsString().trim() : null;
                if (!valid(value)) {
                    problems.add(where + ": tool.correct_for entry " + entry + " is not a block id or #tag.");
                    return null;
                }
                correctFor.add(qualifyTag(value));
            }
        }
        return new Def(type, tier, miningSpeed, Collections.unmodifiableList(correctFor), damagePerBlock);
    }

    /** A sensible default speed per type and tier, so a mod can leave {@code speed} out. */
    static float defaultSpeed(String type, String tier) {
        float base;
        switch (type) {
            case "axe": base = 3.0F; break;
            case "shovel": base = 3.5F; break;
            case "hoe": base = 2.0F; break;
            case "shears": base = 5.0F; break;
            case "sword": base = 1.5F; break;
            default: base = 3.5F; break;
        }
        switch (tier) {
            case "wood": case "gold": return base;
            case "stone": return base * 2.0F;
            case "iron": return base * 3.0F;
            case "diamond": return base * 4.0F;
            default: return base * 4.5F;
        }
    }

    /** True for a valid block id or {@code #tag}; a bare tag gets the minecraft namespace. */
    private static boolean valid(String value) {
        if (value == null) return false;
        String text = value.startsWith("#") ? value.substring(1) : value;
        return LOCATION.matcher(text).matches();
    }

    private static String qualifyTag(String value) {
        if (!value.startsWith("#")) return value;
        String text = value.substring(1);
        return text.contains(":") ? value : "#minecraft:" + text;
    }

    private static String text(JsonObject object, String key, String where, List<String> problems) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) {
            problems.add(where + ": tool." + key + " is required.");
            return null;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            problems.add(where + ": tool." + key + " must be text.");
            return null;
        }
        return element.getAsString().trim();
    }

    private static Double number(JsonObject object, String key, String where, double min, double max, List<String> problems) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) return null;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            problems.add(where + ": tool." + key + " must be a number.");
            return null;
        }
        double value = element.getAsDouble();
        if (Double.isNaN(value) || value < min || value > max) {
            problems.add(where + ": tool." + key + " must be between " + min + " and " + max + ".");
            return null;
        }
        return value;
    }

    private static int integer(JsonObject object, String key, String where, int fallback, int min, int max, List<String> problems) {
        Double value = number(object, key, where, min, max, problems);
        if (value == null) return fallback;
        if (value != Math.rint(value)) {
            problems.add(where + ": tool." + key + " must be a whole number.");
            return fallback;
        }
        return value.intValue();
    }
}

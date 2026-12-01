package com.melonman106.vbvclient.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A mod's optional {@code spawns.json}: rules that add a mod mob to a biome's spawn list, take a vanilla mob out of it,
 * or change its weight.
 *
 * <pre>{@code
 * { "spawns": [
 *   { "mob": "minecraft:zombie", "mode": "remove", "biomes": ["minecraft:desert"] },
 *   { "mob": "minecraft:pig", "mode": "set_weight", "weight": 30, "biomes": ["#minecraft:is_forest"] },
 *   { "mob": "rpg:ember_hound", "weight": 8, "group": [1, 3], "biomes": ["minecraft:desert"],
 *     "if": { "light_max": 7, "block_below": ["minecraft:sand"] } }
 * ] }
 * }</pre>
 *
 * <p>The list a biome hands the natural spawner is adjusted in one place, with {@link #apply}. The conditions in
 * {@code if} are checked where the mob is placed, so a rule can keep a mob to the dark or to sand. No game classes are
 * used here, so a plain-JVM test can exercise the whole transform.</p>
 */
public final class ModSpawns {
    public static final int MAX_RULES = 256;
    public static final List<String> MODES = List.of("add", "remove", "set_weight");

    private static final Pattern LOCATION = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");
    private static final Set<String> KNOWN = Set.of("mob", "mode", "biomes", "weight", "group", "if");

    /** One vanilla spawn entry, as the game's weighted list holds it. */
    public record Entry(String mob, int weight) {}

    /** The placement conditions of a rule; a field left out is not checked. */
    public record Placement(Integer lightMax, Integer yMin, Integer yMax, List<String> blockBelow, String time) {}

    /** One rule. {@code biomes} holds full ids or {@code #tag}s; {@code group} is [min, max]. */
    public record Rule(String modId, String mob, String mode, List<String> biomes, int weight, int groupMin, int groupMax,
                       Placement placement) {}

    public record Result(List<Rule> rules, List<String> problems, List<String> warnings) {}

    private ModSpawns() {}

    public static Result parse(String modId, String json) {
        List<String> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<Rule> rules = new ArrayList<>();
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                problems.add("spawns.json must be a JSON object ({ ... }).");
                return new Result(rules, problems, warnings);
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException ex) {
            problems.add("spawns.json is not valid JSON: " + firstLine(ex.getMessage()));
            return new Result(rules, problems, warnings);
        }
        for (String key : root.keySet()) {
            if (!key.equals("spawns")) warnings.add("spawns.json: unknown field \"" + key + "\" is ignored.");
        }
        JsonElement list = root.get("spawns");
        if (list == null || list.isJsonNull()) return new Result(rules, problems, warnings);
        if (!list.isJsonArray()) {
            problems.add("spawns.json: \"spawns\" must be a list.");
            return new Result(rules, problems, warnings);
        }
        JsonArray array = list.getAsJsonArray();
        if (array.size() > MAX_RULES) {
            problems.add("spawns.json lists " + array.size() + " rules; the limit is " + MAX_RULES + ".");
            return new Result(rules, problems, warnings);
        }
        for (int index = 0; index < array.size(); index++) {
            String where = "spawns.json entry " + (index + 1);
            if (!array.get(index).isJsonObject()) {
                problems.add(where + " must be an object ({ ... }).");
                continue;
            }
            JsonObject object = array.get(index).getAsJsonObject();
            for (String key : object.keySet()) {
                if (!KNOWN.contains(key)) warnings.add(where + ": unknown field \"" + key + "\" is ignored.");
            }
            String mob = location(object.get("mob"));
            if (mob == null) {
                problems.add(where + ": \"mob\" must be an entity id such as minecraft:zombie.");
                continue;
            }
            if (!mob.contains(":")) mob = modId + ":" + mob;
            String mode = text(object, "mode");
            if (mode == null) mode = "add";
            mode = mode.toLowerCase(Locale.ROOT);
            if (!MODES.contains(mode)) {
                problems.add(where + ": mode must be one of " + String.join(", ", MODES) + ".");
                continue;
            }
            List<String> biomes = locations(object.get("biomes"), "minecraft");
            if (biomes == null || biomes.isEmpty()) {
                problems.add(where + ": \"biomes\" must list at least one biome id or #tag.");
                continue;
            }
            Double weightValue = number(object, "weight", where, 1, 1000, problems);
            int weight = weightValue == null ? 10 : (int) Math.round(weightValue);
            if ("set_weight".equals(mode) && weightValue == null) {
                problems.add(where + ": mode set_weight needs a \"weight\" from 1 to 1000.");
                continue;
            }
            int groupMin = 1;
            int groupMax = 3;
            JsonElement group = object.get("group");
            if (group != null && !group.isJsonNull()) {
                if (!group.isJsonArray() || group.getAsJsonArray().size() != 2
                    || !group.getAsJsonArray().get(0).isJsonPrimitive()
                    || !group.getAsJsonArray().get(1).isJsonPrimitive()) {
                    problems.add(where + ": \"group\" must be [min, max].");
                    continue;
                }
                groupMin = group.getAsJsonArray().get(0).getAsInt();
                groupMax = group.getAsJsonArray().get(1).getAsInt();
                if (groupMin < 1 || groupMax < groupMin || groupMax > 32) {
                    problems.add(where + ": \"group\" must be [min, max] with 1 <= min <= max <= 32.");
                    continue;
                }
            }
            Placement placement = placement(object.get("if"), modId, where, problems, warnings);
            if (placement == null) continue;
            rules.add(new Rule(modId, mob, mode, biomes, weight, groupMin, groupMax, placement));
        }
        return new Result(rules, problems, warnings);
    }

    private static Placement placement(JsonElement element, String modId, String where, List<String> problems, List<String> warnings) {
        if (element == null || element.isJsonNull()) return new Placement(null, null, null, List.of(), null);
        if (!element.isJsonObject()) {
            problems.add(where + ": \"if\" must be an object.");
            return null;
        }
        JsonObject object = element.getAsJsonObject();
        for (String key : object.keySet()) {
            if (!Set.of("light_max", "y_min", "y_max", "block_below", "time").contains(key)) {
                problems.add(where + ": unknown spawn condition \"" + key + "\" (allowed: light_max, y_min, y_max, block_below, time).");
                return null;
            }
        }
        Double light = number(object, "light_max", where, 0, 15, problems);
        Double yMin = number(object, "y_min", where, -2048, 2048, problems);
        Double yMax = number(object, "y_max", where, -2048, 2048, problems);
        List<String> below = object.has("block_below") ? locations(object.get("block_below"), modId) : List.of();
        if (below == null) {
            problems.add(where + ": block_below must be a block id, a #tag, or a list of them.");
            return null;
        }
        String time = text(object, "time");
        if (time != null && !"day".equals(time) && !"night".equals(time)) {
            problems.add(where + ": time must be \"day\" or \"night\".");
            return null;
        }
        return new Placement(light == null ? null : (int) Math.round(light),
            yMin == null ? null : (int) Math.round(yMin), yMax == null ? null : (int) Math.round(yMax), below, time);
    }

    /**
     * The adjusted spawn list for one biome and one mob category. {@code vanilla} is the game's own list, in its own
     * order; rules run in load order. A {@code remove} drops every entry of that mob, {@code set_weight} changes the
     * weight of existing entries (and adds one when the mob is not there yet), {@code add} appends.
     */
    public static List<Entry> apply(List<Rule> rules, String biomeId, List<Entry> vanilla) {
        if (rules.isEmpty()) return vanilla;
        List<Entry> out = new ArrayList<>(vanilla);
        for (Rule rule : rules) {
            if (!mentions(rule.biomes(), biomeId)) continue;
            switch (rule.mode()) {
                case "remove": {
                    out.removeIf(entry -> entry.mob().equals(rule.mob()));
                    break;
                }
                case "set_weight": {
                    boolean found = false;
                    for (int i = 0; i < out.size(); i++) {
                        if (!out.get(i).mob().equals(rule.mob())) continue;
                        out.set(i, new Entry(rule.mob(), rule.weight()));
                        found = true;
                    }
                    if (!found) out.add(new Entry(rule.mob(), rule.weight()));
                    break;
                }
                default: {
                    boolean found = false;
                    for (Entry entry : out) if (entry.mob().equals(rule.mob())) found = true;
                    if (!found) out.add(new Entry(rule.mob(), rule.weight()));
                    break;
                }
            }
        }
        return Collections.unmodifiableList(out);
    }

    /** The placement rule for a mob in a biome, or null when the mob has no rule there (the game's own check applies). */
    public static Rule placementFor(List<Rule> rules, String mob, String biomeId) {
        for (Rule rule : rules) {
            if (!rule.mob().equals(mob) || !"add".equals(rule.mode())) continue;
            if (mentions(rule.biomes(), biomeId)) return rule;
        }
        return null;
    }

    private static boolean mentions(List<String> biomes, String id) {
        for (String biome : biomes) {
            if (biome.startsWith("#")) {
                if (Matches.biome(biome.substring(1), id)) return true;
            } else if (biome.equals(id)) {
                return true;
            }
        }
        return false;
    }

    /** Biome group matching: {@code is_forest} and friends, kept tiny because the game's tag lookup is not available here. */
    static final class Matches {
        private static final Map<String, Set<String>> GROUPS = new LinkedHashMap<>();

        static {
            GROUPS.put("minecraft:is_forest", Set.of("minecraft:forest", "minecraft:birch_forest", "minecraft:dark_forest",
                "minecraft:flower_forest", "minecraft:taiga", "minecraft:old_growth_birch_forest", "minecraft:old_growth_pine_taiga",
                "minecraft:old_growth_spruce_taiga", "minecraft:grove"));
            GROUPS.put("minecraft:is_overworld", Set.of("minecraft:plains", "minecraft:forest", "minecraft:desert",
                "minecraft:taiga", "minecraft:swamp", "minecraft:jungle", "minecraft:savanna", "minecraft:badlands",
                "minecraft:birch_forest", "minecraft:dark_forest", "minecraft:flower_forest", "minecraft:old_growth_birch_forest",
                "minecraft:old_growth_pine_taiga", "minecraft:old_growth_spruce_taiga", "minecraft:grove", "minecraft:snowy_plains",
                "minecraft:ice_spikes", "minecraft:beach", "minecraft:stony_shore", "minecraft:windswept_hills",
                "minecraft:windswept_gravelly_hills", "minecraft:windswept_forest", "minecraft:snowy_taiga", "minecraft:snowy_beach",
                "minecraft:meadow", "minecraft:cherry_grove", "minecraft:mushroom_fields", "minecraft:dripstone_caves",
                "minecraft:lush_caves", "minecraft:deep_dark", "minecraft:river", "minecraft:frozen_river", "minecraft:mangrove_swamp"));
            GROUPS.put("minecraft:is_badlands", Set.of("minecraft:badlands", "minecraft:eroded_badlands", "minecraft:wooded_badlands"));
            GROUPS.put("minecraft:is_jungle", Set.of("minecraft:jungle", "minecraft:sparse_jungle", "minecraft:bamboo_jungle"));
            GROUPS.put("minecraft:is_savanna", Set.of("minecraft:savanna", "minecraft:savanna_plateau", "minecraft:windswept_savanna"));
            GROUPS.put("minecraft:is_nether", Set.of("minecraft:nether_wastes", "minecraft:soul_sand_valley",
                "minecraft:crimson_forest", "minecraft:warped_forest", "minecraft:basalt_deltas"));
            GROUPS.put("minecraft:is_end", Set.of("minecraft:the_end", "minecraft:end_highlands", "minecraft:end_midlands",
                "minecraft:small_end_islands", "minecraft:end_barrens"));
            GROUPS.put("minecraft:is_mountain", Set.of("minecraft:windswept_hills", "minecraft:windswept_gravelly_hills",
                "minecraft:windswept_forest", "minecraft:jagged_peaks", "minecraft:frozen_peaks", "minecraft:stony_peaks",
                "minecraft:meadow", "minecraft:grove", "minecraft:snowy_slopes", "minecraft:cherry_grove"));
        }

        static boolean biome(String tag, String id) {
            Set<String> members = GROUPS.get(tag);
            if (members != null) return members.contains(id);
            return false;
        }
    }

    private static List<String> locations(JsonElement element, String namespace) {
        if (element == null || element.isJsonNull()) return List.of();
        List<JsonElement> values = new ArrayList<>();
        if (element.isJsonArray()) element.getAsJsonArray().forEach(values::add);
        else values.add(element);
        if (values.isEmpty() || values.size() > 64) return null;
        List<String> out = new ArrayList<>();
        for (JsonElement value : values) {
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) return null;
            String id = value.getAsString().trim().toLowerCase(Locale.ROOT);
            if (id.startsWith("#")) {
                String tag = id.substring(1);
                if (!LOCATION.matcher(tag).matches()) return null;
                out.add("#" + (tag.contains(":") ? tag : namespace + ":" + tag));
            } else {
                if (!LOCATION.matcher(id).matches()) return null;
                out.add(id.contains(":") ? id : namespace + ":" + id);
            }
        }
        return Collections.unmodifiableList(out);
    }

    private static String location(JsonElement element) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return null;
        String value = element.getAsString().trim().toLowerCase(Locale.ROOT);
        return LOCATION.matcher(value).matches() ? value : null;
    }

    private static String text(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return null;
        return element.getAsString().trim();
    }

    private static Double number(JsonObject object, String key, String where, double min, double max, List<String> problems) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) return null;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            problems.add(where + ": \"" + key + "\" must be a number.");
            return null;
        }
        double value = element.getAsDouble();
        if (Double.isNaN(value) || value < min || value > max) {
            problems.add(where + ": \"" + key + "\" must be between " + min + " and " + max + ".");
            return null;
        }
        return value;
    }

    private static String firstLine(String message) {
        if (message == null) return "unreadable";
        int end = message.indexOf('\n');
        String line = end >= 0 ? message.substring(0, end) : message;
        return line.length() > 160 ? line.substring(0, 160) + "..." : line;
    }
}

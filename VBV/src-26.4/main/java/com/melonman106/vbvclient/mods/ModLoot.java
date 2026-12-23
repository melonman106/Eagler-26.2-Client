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
 * A mod's optional {@code loot.json}: extra loot pools for a vanilla table (a dungeon chest, a mob's drops, a block's
 * drops) or pools for the mod's own table.
 *
 * <pre>{@code
 * { "loot": [
 *   { "table": "minecraft:chests/simple_dungeon",
 *     "pool": { "rolls": 1, "entries": [ { "type": "minecraft:item", "name": "ruby_tools:ruby", "weight": 5 } ] } }
 * ] }
 * }</pre>
 *
 * <p>The pool is an ordinary Minecraft loot-pool JSON object and the game's own codec reads it. Because a loot function
 * can carry a text component with a click event, the raw JSON is checked against a whitelist of entry types, functions
 * and conditions first. A pool using anything else is dropped with a message, so loot never needs the commands switch
 * and can never carry a command.</p>
 *
 * <p>No game classes are used here, so a plain-JVM test can read the file.</p>
 */
public final class ModLoot {
    public static final int MAX_POOLS = 128;
    public static final int MAX_ENTRIES = 32;
    public static final List<String> ENTRY_TYPES = List.of("minecraft:item", "minecraft:tag", "minecraft:empty");
    public static final List<String> FUNCTIONS = List.of("minecraft:set_count", "minecraft:set_damage",
        "minecraft:enchant_randomly", "minecraft:enchant_with_levels", "minecraft:apply_bonus",
        "minecraft:explosion_decay", "minecraft:furnace_smelt", "minecraft:limit_count");
    public static final List<String> CONDITIONS = List.of("minecraft:random_chance", "minecraft:killed_by_player",
        "minecraft:inverted", "minecraft:any_of", "minecraft:all_of", "minecraft:survives_explosion", "minecraft:match_tool");

    private static final Pattern LOCATION = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");
    private static final Set<String> KNOWN = Set.of("loot");

    /** One pool for a table; {@code pool} is the raw JSON the game decodes. */
    public record Pool(String table, JsonObject pool) {}

    public record Result(List<Pool> pools, List<String> problems, List<String> warnings) {}

    private ModLoot() {}

    public static Result parse(String modId, String json) {
        List<String> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<Pool> pools = new ArrayList<>();
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                problems.add("loot.json must be a JSON object ({ ... }).");
                return new Result(pools, problems, warnings);
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException ex) {
            problems.add("loot.json is not valid JSON: " + firstLine(ex.getMessage()));
            return new Result(pools, problems, warnings);
        }
        for (String key : root.keySet()) {
            if (!KNOWN.contains(key)) warnings.add("loot.json: unknown field \"" + key + "\" is ignored.");
        }
        JsonElement list = root.get("loot");
        if (list == null || list.isJsonNull()) return new Result(pools, problems, warnings);
        if (!list.isJsonArray()) {
            problems.add("loot.json: \"loot\" must be a list.");
            return new Result(pools, problems, warnings);
        }
        JsonArray array = list.getAsJsonArray();
        if (array.size() > MAX_POOLS) {
            problems.add("loot.json lists " + array.size() + " pools; the limit is " + MAX_POOLS + ".");
            return new Result(pools, problems, warnings);
        }
        for (int index = 0; index < array.size(); index++) {
            String where = "loot.json entry " + (index + 1);
            if (!array.get(index).isJsonObject()) {
                problems.add(where + " must be an object ({ ... }).");
                continue;
            }
            JsonObject object = array.get(index).getAsJsonObject();
            for (String key : object.keySet()) {
                if (!key.equals("table") && !key.equals("pool")) warnings.add(where + ": unknown field \"" + key + "\" is ignored.");
            }
            String table = location(object.get("table"));
            if (table == null) {
                problems.add(where + ": \"table\" must be a loot table id such as minecraft:chests/simple_dungeon.");
                continue;
            }
            if (!table.contains(":")) table = "minecraft:" + table;
            if (!table.startsWith(modId + ":") && !table.startsWith("minecraft:")) {
                // Another imported mod's table is fine (it may be a dependency); an unknown namespace may not exist.
                warnings.add(where + ": table \"" + table + "\" is not this mod's or the game's; it only works if that mod is installed.");
            }
            JsonElement poolElement = object.get("pool");
            if (poolElement == null || !poolElement.isJsonObject()) {
                problems.add(where + ": \"pool\" must be a loot pool object.");
                continue;
            }
            List<String> poolProblems = new ArrayList<>();
            if (!checkPool(poolElement.getAsJsonObject(), where, poolProblems)) {
                problems.addAll(poolProblems);
                continue;
            }
            pools.add(new Pool(table, poolElement.getAsJsonObject()));
        }
        return new Result(pools, problems, warnings);
    }

    /**
     * The pools grouped by loot table, in load order. A game-side hook asks for one table and appends the pools; this
     * is the shape the hook needs, and a plain-JVM test can check the grouping without the game's codec.
     */
    public static Map<String, List<JsonObject>> byTable(List<Pool> pools) {
        Map<String, List<JsonObject>> out = new LinkedHashMap<>();
        for (Pool pool : pools) out.computeIfAbsent(pool.table(), key -> new ArrayList<>()).add(pool.pool());
        return Collections.unmodifiableMap(out);
    }

    /** Checks a pool against the whitelist; returns false and fills {@code problems} when something is not allowed. */
    private static boolean checkPool(JsonObject pool, String where, List<String> problems) {
        boolean ok = true;
        JsonElement entries = pool.get("entries");
        if (entries == null || !entries.isJsonArray() || entries.getAsJsonArray().isEmpty()) {
            problems.add(where + ": the pool needs a non-empty \"entries\" list.");
            return false;
        }
        if (entries.getAsJsonArray().size() > MAX_ENTRIES) {
            problems.add(where + ": at most " + MAX_ENTRIES + " entries per pool.");
            return false;
        }
        for (JsonElement entry : entries.getAsJsonArray()) {
            ok &= checkEntry(entry, where, problems);
        }
        JsonElement conditions = pool.get("conditions");
        if (conditions != null && !conditions.isJsonNull()) {
            ok &= checkConditions(conditions, where, problems);
        }
        for (String key : pool.keySet()) {
            if (!Set.of("rolls", "bonus_rolls", "entries", "conditions", "functions").contains(key)) {
                problems.add(where + ": the pool uses \"" + key + "\", which is not allowed.");
                ok = false;
            }
        }
        return ok;
    }

    private static boolean checkEntry(JsonElement element, String where, List<String> problems) {
        if (!element.isJsonObject()) {
            problems.add(where + ": every entry must be an object.");
            return false;
        }
        JsonObject entry = element.getAsJsonObject();
        JsonElement type = entry.get("type");
        if (type == null || !type.isJsonPrimitive() || !type.getAsJsonPrimitive().isString()
            || !ENTRY_TYPES.contains(type.getAsString())) {
            problems.add(where + ": entry type must be one of " + String.join(", ", ENTRY_TYPES) + ".");
            return false;
        }
        boolean ok = true;
        JsonElement children = entry.get("children");
        if (children != null && !children.isJsonNull()) {
            if (!children.isJsonArray()) {
                problems.add(where + ": \"children\" must be a list.");
                return false;
            }
            for (JsonElement child : children.getAsJsonArray()) ok &= checkEntry(child, where, problems);
        }
        JsonElement functions = entry.get("functions");
        if (functions != null && !functions.isJsonNull()) {
            if (!functions.isJsonArray()) {
                problems.add(where + ": \"functions\" must be a list.");
                return false;
            }
            for (JsonElement function : functions.getAsJsonArray()) {
                if (!function.isJsonObject()) {
                    problems.add(where + ": every function must be an object.");
                    ok = false;
                    continue;
                }
                JsonElement name = function.getAsJsonObject().get("function");
                if (name == null || !name.isJsonPrimitive() || !name.getAsJsonPrimitive().isString()
                    || !FUNCTIONS.contains(name.getAsString())) {
                    problems.add(where + ": function " + name + " is not allowed (allowed: " + String.join(", ", FUNCTIONS) + ").");
                    ok = false;
                }
            }
        }
        JsonElement conditions = entry.get("conditions");
        if (conditions != null && !conditions.isJsonNull()) ok &= checkConditions(conditions, where, problems);
        return ok;
    }

    private static boolean checkConditions(JsonElement element, String where, List<String> problems) {
        if (!element.isJsonArray()) {
            problems.add(where + ": \"conditions\" must be a list.");
            return false;
        }
        boolean ok = true;
        for (JsonElement condition : element.getAsJsonArray()) {
            if (!condition.isJsonObject()) {
                problems.add(where + ": every condition must be an object.");
                ok = false;
                continue;
            }
            JsonObject object = condition.getAsJsonObject();
            JsonElement name = object.get("condition");
            if (name == null || !name.isJsonPrimitive() || !name.getAsJsonPrimitive().isString()
                || !CONDITIONS.contains(name.getAsString())) {
                problems.add(where + ": condition " + name + " is not allowed (allowed: " + String.join(", ", CONDITIONS) + ").");
                ok = false;
                continue;
            }
            String kind = name.getAsString();
            if (kind.endsWith("any_of") || kind.endsWith("all_of")) {
                JsonElement terms = object.get("terms");
                if (terms == null) {
                    problems.add(where + ": " + kind + " needs \"terms\".");
                    ok = false;
                } else {
                    ok &= checkConditions(terms, where, problems);
                }
            } else if (kind.endsWith("inverted")) {
                JsonElement term = object.get("term");
                if (term == null) {
                    problems.add(where + ": inverted needs \"term\".");
                    ok = false;
                } else {
                    JsonArray single = new JsonArray();
                    single.add(term);
                    ok &= checkConditions(single, where, problems);
                }
            } else if (kind.endsWith("match_tool")) {
                JsonElement predicate = object.get("predicate");
                if (predicate != null && predicate.isJsonObject()) {
                    for (String key : predicate.getAsJsonObject().keySet()) {
                        if (!key.equals("items") && !key.equals("tag") && !key.equals("count") && !key.equals("durability")) {
                            problems.add(where + ": match_tool predicate \"" + key + "\" is not allowed.");
                            ok = false;
                        }
                    }
                }
            }
        }
        return ok;
    }

    /** The pools a table gets, in load order. */
    public static List<JsonObject> poolsFor(List<Pool> pools, String table) {
        List<JsonObject> out = new ArrayList<>();
        for (Pool pool : pools) if (pool.table().equals(table)) out.add(pool.pool());
        return Collections.unmodifiableList(out);
    }

    /** Every table a mod adds pools to (for the details page). */
    public static Map<String, Integer> tables(List<Pool> pools) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Pool pool : pools) out.merge(pool.table(), 1, Integer::sum);
        return Collections.unmodifiableMap(out);
    }

    private static String location(JsonElement element) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return null;
        String value = element.getAsString().trim().toLowerCase(Locale.ROOT);
        return LOCATION.matcher(value).matches() ? value : null;
    }

    private static String firstLine(String message) {
        if (message == null) return "unreadable";
        int end = message.indexOf('\n');
        String line = end >= 0 ? message.substring(0, end) : message;
        return line.length() > 160 ? line.substring(0, 160) + "..." : line;
    }
}

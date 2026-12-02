package com.melonman106.vbvclient.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A mod's optional {@code worldgen.json}: ores and plant patches for newly generated chunks.
 *
 * <pre>{@code
 * { "ores": [ { "block": "ruby_ore", "replace": ["#minecraft:stone_ore_replaceables"], "size": 6,
 *               "per_chunk": 4, "y": [-48, 32], "biomes": ["#minecraft:is_overworld"] } ],
 *   "patches": [ { "block": "ruby_flower", "on": ["minecraft:grass_block"], "per_chunk": 0.15,
 *                  "tries": 24, "spread": 6, "biomes": ["minecraft:plains"] } ] }
 * }</pre>
 *
 * <p><b>Status:</b> the file is read, checked and shown, and {@link #place(Def, long, int, int)} computes the ore
 * positions deterministically so the maths is testable, but this client does not hook the chunk generator yet: a world
 * generated here is unchanged. Plant patches are parsed only, because placing them needs the world's height map, which
 * is game-side.</p>
 *
 * <p>No game classes are used here, so a plain-JVM test can read the file and check the placement.</p>
 */
public final class ModWorldgen {
    public static final int MAX_ORES = 64;
    public static final int MAX_PATCHES = 128;
    public static final int MAX_PLACEMENTS = 2048;

    private static final Pattern LOCATION = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");
    private static final Set<String> ORE_KEYS = Set.of("block", "replace", "size", "per_chunk", "y", "biomes", "dimension");
    private static final Set<String> PATCH_KEYS = Set.of("block", "on", "per_chunk", "tries", "spread", "biomes", "dimension");

    /** One ore rule. A vein emits up to {@code size} blocks, {@code perChunk} veins a chunk, inside {@code y}. */
    public record Ore(String block, List<String> replace, int size, int perChunk, int yMin, int yMax, List<String> biomes) {}

    /** One plant patch rule; placement needs the game's height map, so only the shape is read for now. */
    public record Patch(String block, List<String> on, double perChunk, int tries, int spread, List<String> biomes) {}

    public record Def(List<Ore> ores, List<Patch> patches) {
        public boolean isEmpty() {
            return ores.isEmpty() && patches.isEmpty();
        }
    }

    public record Result(Def worldgen, List<String> problems, List<String> warnings) {}

    /** One block position the ore rules would place, ready for a game-side hook. */
    public record Placement(String block, int x, int y, int z) {}

    private ModWorldgen() {}

    public static Result parse(String modId, String json) {
        List<String> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<Ore> ores = new ArrayList<>();
        List<Patch> patches = new ArrayList<>();
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                problems.add("worldgen.json must be a JSON object ({ ... }).");
                return new Result(new Def(ores, patches), problems, warnings);
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException ex) {
            problems.add("worldgen.json is not valid JSON: " + firstLine(ex.getMessage()));
            return new Result(new Def(ores, patches), problems, warnings);
        }
        for (String key : root.keySet()) {
            if (!key.equals("ores") && !key.equals("patches")) warnings.add("worldgen.json: unknown field \"" + key + "\" is ignored.");
        }
        JsonArray oreArray = array(root.get("ores"));
        if (oreArray == null) {
            problems.add("worldgen.json: \"ores\" must be a list.");
            return new Result(new Def(ores, patches), problems, warnings);
        }
        if (oreArray.size() > MAX_ORES) {
            problems.add("worldgen.json lists " + oreArray.size() + " ore rules; the limit is " + MAX_ORES + ".");
            return new Result(new Def(ores, patches), problems, warnings);
        }
        for (int index = 0; index < oreArray.size(); index++) {
            String where = "worldgen.json ore " + (index + 1);
            JsonObject object = object(oreArray.get(index), where, problems);
            if (object == null) continue;
            for (String key : object.keySet()) {
                if (!ORE_KEYS.contains(key)) warnings.add(where + ": unknown field \"" + key + "\" is ignored.");
            }
            String block = location(object.get("block"), modId);
            if (block == null) {
                problems.add(where + ": \"block\" must be a block id such as ruby_ore.");
                continue;
            }
            List<String> replace = locations(object.get("replace"), modId, List.of("#minecraft:stone_ore_replaceables"), where, problems);
            if (replace == null) continue;
            int size = integer(object.get("size"), 6, 1, 64, where, "\"size\"", problems);
            int perChunk = integer(object.get("per_chunk"), 4, 0, 32, where, "\"per_chunk\"", problems);
            if (size < 0 || perChunk < 0) continue;
            int yMin = -48;
            int yMax = 32;
            JsonElement y = object.get("y");
            if (y != null && !y.isJsonNull()) {
                if (!y.isJsonArray() || y.getAsJsonArray().size() != 2
                    || !y.getAsJsonArray().get(0).isJsonPrimitive() || !y.getAsJsonArray().get(1).isJsonPrimitive()) {
                    problems.add(where + ": \"y\" must be [min, max].");
                    continue;
                }
                try {
                    yMin = y.getAsJsonArray().get(0).getAsInt();
                    yMax = y.getAsJsonArray().get(1).getAsInt();
                } catch (RuntimeException ex) {
                    problems.add(where + ": \"y\" must be [min, max] whole numbers.");
                    continue;
                }
                if (yMin < -2048 || yMax > 2048 || yMin > yMax) {
                    problems.add(where + ": \"y\" must be [min, max] with -2048 <= min <= max <= 2048.");
                    continue;
                }
            }
            List<String> biomes = locations(object.get("biomes"), modId, List.of("#minecraft:is_overworld"), where, problems);
            if (biomes == null) continue;
            ores.add(new Ore(block, replace, size, perChunk, yMin, yMax, biomes));
        }
        JsonArray patchArray = array(root.get("patches"));
        if (patchArray == null) {
            problems.add("worldgen.json: \"patches\" must be a list.");
            return new Result(new Def(ores, patches), problems, warnings);
        }
        if (patchArray.size() > MAX_PATCHES) {
            problems.add("worldgen.json lists " + patchArray.size() + " patch rules; the limit is " + MAX_PATCHES + ".");
            return new Result(new Def(ores, patches), problems, warnings);
        }
        for (int index = 0; index < patchArray.size(); index++) {
            String where = "worldgen.json patch " + (index + 1);
            JsonObject object = object(patchArray.get(index), where, problems);
            if (object == null) continue;
            for (String key : object.keySet()) {
                if (!PATCH_KEYS.contains(key)) warnings.add(where + ": unknown field \"" + key + "\" is ignored.");
            }
            String block = location(object.get("block"), modId);
            if (block == null) {
                problems.add(where + ": \"block\" must be a block id such as ruby_flower.");
                continue;
            }
            List<String> on = locations(object.get("on"), modId, List.of("minecraft:grass_block"), where, problems);
            if (on == null) continue;
            double perChunk = decimal(object.get("per_chunk"), 0.15D, 0.0D, 16.0D, where, "\"per_chunk\"", problems);
            int tries = integer(object.get("tries"), 24, 1, 128, where, "\"tries\"", problems);
            int spread = integer(object.get("spread"), 6, 1, 16, where, "\"spread\"", problems);
            if (Double.isNaN(perChunk) || tries < 0 || spread < 0) continue;
            List<String> biomes = locations(object.get("biomes"), modId, List.of("#minecraft:is_overworld"), where, problems);
            if (biomes == null) continue;
            patches.add(new Patch(block, on, perChunk, tries, spread, biomes));
        }
        return new Result(new Def(Collections.unmodifiableList(ores), Collections.unmodifiableList(patches)),
            problems, warnings);
    }

    /**
     * The ore positions for one chunk, in block coordinates. Deterministic from the world seed and the chunk, so the
     * same chunk always gets the same ore and a game-side hook can be checked against this in a test. Positions are
     * clamped to the chunk (x and z are 0-15 here; add {@code chunkX * 16} for world coordinates) and to the rule's
     * {@code y}. Biomes are not checked here: the caller knows the chunk's biome and its tags.
     */
    public static List<Placement> place(Def def, long seed, int chunkX, int chunkZ) {
        List<Placement> out = new ArrayList<>();
        if (def == null) return out;
        for (int ruleIndex = 0; ruleIndex < def.ores().size(); ruleIndex++) {
            Ore ore = def.ores().get(ruleIndex);
            for (int vein = 0; vein < ore.perChunk(); vein++) {
                Rng rng = new Rng(seed, chunkX, chunkZ, ruleIndex, vein);
                int x = rng.nextInt(16);
                int z = rng.nextInt(16);
                int y = ore.yMin() + rng.nextInt(Math.max(1, ore.yMax() - ore.yMin() + 1));
                Set<Long> seen = new HashSet<>();
                for (int step = 0; step < ore.size(); step++) {
                    int px = clamp(x, 0, 15);
                    int pz = clamp(z, 0, 15);
                    int py = clamp(y, ore.yMin(), ore.yMax());
                    long key = ((long) px << 42) | ((long) py << 21) | pz;
                    if (seen.add(key)) out.add(new Placement(ore.block(), px, py, pz));
                    if (out.size() >= MAX_PLACEMENTS) return Collections.unmodifiableList(out);
                    x += rng.nextInt(3) - 1;
                    y += rng.nextInt(3) - 1;
                    z += rng.nextInt(3) - 1;
                }
            }
        }
        return Collections.unmodifiableList(out);
    }

    // ---- helpers ----

    /** SplitMix64, so placement is identical on every JVM and needs no game classes. */
    private static final class Rng {
        private long state;

        Rng(long seed, int chunkX, int chunkZ, int rule, int vein) {
            long value = seed;
            value ^= 0x9E3779B97F4A7C15L * (chunkX + 1L);
            value ^= 0xC2B2AE3D27D4EB4FL * (chunkZ + 1L);
            value ^= 0x165667B19E3779F9L * (rule + 1L);
            value ^= 0x27D4EB2F165667C5L * (vein + 1L);
            state = value;
        }

        long nextLong() {
            state += 0x9E3779B97F4A7C15L;
            long z = state;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            return z ^ (z >>> 31);
        }

        int nextInt(int bound) {
            return (int) Math.floorMod(nextLong(), (long) Math.max(1, bound));
        }
    }

    private static int clamp(int value, int min, int max) {
        return value < min ? min : (value > max ? max : value);
    }

    private static JsonArray array(JsonElement element) {
        return element == null || element.isJsonNull() ? new JsonArray() : (element.isJsonArray() ? element.getAsJsonArray() : null);
    }

    private static JsonObject object(JsonElement element, String where, List<String> problems) {
        if (element != null && element.isJsonObject()) return element.getAsJsonObject();
        problems.add(where + " must be an object ({ ... }).");
        return null;
    }

    private static String location(JsonElement element, String modId) {
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return null;
        String id = element.getAsString().trim().toLowerCase(Locale.ROOT);
        if (!LOCATION.matcher(id).matches()) return null;
        return id.contains(":") ? id : modId + ":" + id;
    }

    private static List<String> locations(JsonElement element, String modId, List<String> fallback, String where, List<String> problems) {
        if (element == null || element.isJsonNull()) return fallback;
        List<JsonElement> values = new ArrayList<>();
        if (element.isJsonArray()) {
            for (JsonElement value : element.getAsJsonArray()) values.add(value);
        } else {
            values.add(element);
        }
        if (values.isEmpty()) {
            problems.add(where + ": the list must not be empty.");
            return null;
        }
        List<String> out = new ArrayList<>();
        for (JsonElement value : values) {
            if (value == null || value.isJsonNull() || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                problems.add(where + ": " + value + " is not an id or #tag.");
                return null;
            }
            String raw = value.getAsString().trim().toLowerCase(Locale.ROOT);
            boolean tag = raw.startsWith("#");
            String bare = tag ? raw.substring(1) : raw;
            if (!LOCATION.matcher(bare).matches()) {
                problems.add(where + ": " + value + " is not an id or #tag.");
                return null;
            }
            String id = locationText(bare, modId);
            out.add(tag ? "#" + id : id);
        }
        return out;
    }

    private static String locationText(String id, String modId) {
        return id.contains(":") ? id : modId + ":" + id;
    }

    private static int integer(JsonElement element, int fallback, int min, int max, String where, String field, List<String> problems) {
        if (element == null || element.isJsonNull()) return fallback;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            problems.add(where + ": " + field + " must be a whole number from " + min + " to " + max + ".");
            return -1;
        }
        double value = element.getAsDouble();
        if (!Double.isFinite(value) || value < min || value > max || value != Math.rint(value)) {
            problems.add(where + ": " + field + " must be a whole number from " + min + " to " + max + ".");
            return -1;
        }
        return (int) value;
    }

    private static double decimal(JsonElement element, double fallback, double min, double max, String where, String field, List<String> problems) {
        if (element == null || element.isJsonNull()) return fallback;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            problems.add(where + ": " + field + " must be a number from " + min + " to " + max + ".");
            return Double.NaN;
        }
        double value = element.getAsDouble();
        if (!Double.isFinite(value) || value < min || value > max) {
            problems.add(where + ": " + field + " must be between " + min + " and " + max + ".");
            return Double.NaN;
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

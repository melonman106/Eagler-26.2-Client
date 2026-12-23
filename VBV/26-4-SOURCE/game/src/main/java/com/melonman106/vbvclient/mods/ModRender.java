package com.melonman106.vbvclient.mods;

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
 * A mod's optional {@code render.json}: the few things a data-only mod may change about how the game is drawn.
 *
 * <pre>{@code
 * { "tints": { "ruby_ore": "#E0115F" },
 *   "sky": { "minecraft:overworld": { "sky": "#6A5ACD", "fog": "#C8B6FF" } } }
 * }</pre>
 *
 * <p>Block tints use the block model's tint index 0, exactly like a resource pack's {@code blockstates} tint. Sky and
 * fog colours replace the dimension's own while the player is in it. Nothing here can change chunk meshing, lighting or
 * shaders; a mod that needs that is not a data mod.</p>
 *
 * <p>No game classes are used here, so a plain-JVM test can read the file.</p>
 */
public final class ModRender {
    public static final int MAX_TINTS = 128;
    public static final int MAX_DIMENSIONS = 16;

    private static final Pattern LOCATION = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");
    private static final Set<String> KNOWN = Set.of("tints", "sky", "fog_near", "fog_far");

    /** One dimension's colours; a null component keeps the game's own colour. */
    public record Sky(int skyColor, int fogColor) {}

    public record Def(Map<String, Integer> tints, Map<String, Sky> skies, Double fogNear, Double fogFar) {
        public boolean isEmpty() { return tints.isEmpty() && skies.isEmpty() && fogNear == null && fogFar == null; }
    }

    public record Result(Def render, List<String> problems, List<String> warnings) {}

    private ModRender() {}

    public static Result parse(String modId, String json) {
        List<String> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Map<String, Integer> tints = new LinkedHashMap<>();
        Map<String, Sky> skies = new LinkedHashMap<>();
        Double fogNear = null;
        Double fogFar = null;
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                problems.add("render.json must be a JSON object ({ ... }).");
                return new Result(new Def(tints, skies, null, null), problems, warnings);
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException ex) {
            problems.add("render.json is not valid JSON: " + firstLine(ex.getMessage()));
            return new Result(new Def(tints, skies, null, null), problems, warnings);
        }
        for (String key : root.keySet()) {
            if (!KNOWN.contains(key)) warnings.add("render.json: unknown field \"" + key + "\" is ignored.");
        }
        JsonElement tintElement = root.get("tints");
        if (tintElement != null && !tintElement.isJsonNull()) {
            if (!tintElement.isJsonObject()) {
                problems.add("render.json: \"tints\" must be an object of block id to colour.");
            } else if (tintElement.getAsJsonObject().size() > MAX_TINTS) {
                problems.add("render.json lists " + tintElement.getAsJsonObject().size() + " tints; the limit is " + MAX_TINTS + ".");
            } else {
                for (Map.Entry<String, JsonElement> entry : tintElement.getAsJsonObject().entrySet()) {
                    String block = blockId(entry.getKey(), modId);
                    if (block == null) {
                        problems.add("render.json tint \"" + entry.getKey() + "\" is not a block id.");
                        continue;
                    }
                    Integer color = color(entry.getValue());
                    if (color == null) {
                        problems.add("render.json tint \"" + entry.getKey() + "\" must be a colour such as \"#E0115F\".");
                        continue;
                    }
                    tints.put(block, color);
                }
            }
        }
        JsonElement skyElement = root.get("sky");
        if (skyElement != null && !skyElement.isJsonNull()) {
            if (!skyElement.isJsonObject()) {
                problems.add("render.json: \"sky\" must be an object of dimension id to {\"sky\": ..., \"fog\": ...}.");
            } else if (skyElement.getAsJsonObject().size() > MAX_DIMENSIONS) {
                problems.add("render.json lists " + skyElement.getAsJsonObject().size() + " dimensions; the limit is " + MAX_DIMENSIONS + ".");
            } else {
                for (Map.Entry<String, JsonElement> entry : skyElement.getAsJsonObject().entrySet()) {
                    String dimension = location(entry.getKey(), "minecraft");
                    if (dimension == null) {
                        problems.add("render.json sky \"" + entry.getKey() + "\" is not a dimension id.");
                        continue;
                    }
                    if (!entry.getValue().isJsonObject()) {
                        problems.add("render.json sky \"" + entry.getKey() + "\" must be an object with \"sky\" and/or \"fog\".");
                        continue;
                    }
                    JsonObject object = entry.getValue().getAsJsonObject();
                    Integer sky = null;
                    Integer fog = null;
                    if (object.has("sky")) {
                        sky = color(object.get("sky"));
                        if (sky == null) {
                            problems.add("render.json sky \"" + entry.getKey() + "\": sky must be a colour such as \"#6A5ACD\".");
                            continue;
                        }
                    }
                    if (object.has("fog")) {
                        fog = color(object.get("fog"));
                        if (fog == null) {
                            problems.add("render.json sky \"" + entry.getKey() + "\": fog must be a colour such as \"#C8B6FF\".");
                            continue;
                        }
                    }
                    if (sky == null && fog == null) {
                        problems.add("render.json sky \"" + entry.getKey() + "\" needs \"sky\" and/or \"fog\".");
                        continue;
                    }
                    skies.put(dimension, new Sky(sky == null ? -1 : sky, fog == null ? -1 : fog));
                }
            }
        }
        JsonElement near = root.get("fog_near");
        if (near != null && !near.isJsonNull()) {
            if (!near.isJsonPrimitive() || !near.getAsJsonPrimitive().isNumber()) {
                problems.add("render.json: \"fog_near\" must be a number.");
            } else {
                double value = near.getAsDouble();
                if (value < 0 || value > 1024) problems.add("render.json: \"fog_near\" must be between 0 and 1024.");
                else fogNear = value;
            }
        }
        JsonElement far = root.get("fog_far");
        if (far != null && !far.isJsonNull()) {
            if (!far.isJsonPrimitive() || !far.getAsJsonPrimitive().isNumber()) {
                problems.add("render.json: \"fog_far\" must be a number.");
            } else {
                double value = far.getAsDouble();
                if (value < 32 || value > 1024) problems.add("render.json: \"fog_far\" must be between 32 and 1024.");
                else fogFar = value;
            }
        }
        if (fogNear != null && fogFar != null && fogNear >= fogFar) {
            problems.add("render.json: \"fog_near\" must be smaller than \"fog_far\".");
        }
        return new Result(new Def(Collections.unmodifiableMap(tints), Collections.unmodifiableMap(skies), fogNear, fogFar),
            problems, warnings);
    }

    /** A colour as 0xRRGGBB from {@code "#RRGGBB"}, {@code "RRGGBB"} or a number, or null. */
    static Integer color(JsonElement element) {
        if (element == null || element.isJsonNull()) return null;
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()) {
            double value = element.getAsDouble();
            return value >= 0 && value <= 0xFFFFFF ? (int) value : null;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return null;
        String value = element.getAsString().trim();
        if (value.startsWith("#")) value = value.substring(1);
        if (value.startsWith("0x") || value.startsWith("0X")) value = value.substring(2);
        if (!value.matches("[0-9a-fA-F]{6}")) return null;
        return Integer.parseInt(value, 16);
    }

    private static String blockId(String value, String modId) {
        String id = location(value, modId);
        return id;
    }

    private static String location(String value, String namespace) {
        if (value == null) return null;
        String text = value.trim().toLowerCase(Locale.ROOT);
        if (!LOCATION.matcher(text).matches()) return null;
        return text.contains(":") ? text : namespace + ":" + text;
    }

    private static String firstLine(String message) {
        if (message == null) return "unreadable";
        int end = message.indexOf('\n');
        String line = end >= 0 ? message.substring(0, end) : message;
        return line.length() > 160 ? line.substring(0, 160) + "..." : line;
    }
}

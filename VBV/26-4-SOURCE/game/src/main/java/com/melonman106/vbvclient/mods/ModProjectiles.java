package com.melonman106.vbvclient.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The projectile definitions in a mod's optional {@code projectiles.json}. An entry turns one of the mod's items into
 * a throwable: using it spawns a vanilla projectile entity (so no new entity type has to exist on the server), set up
 * with the speed, damage and knockback the mod asks for. The item keeps its own texture and model, and for snowballs,
 * eggs and experience bottles the thrown entity shows that item.
 *
 * <p>Fields: {@code id}, {@code item} (an item from the mod's items.json), {@code entity} (snowball, egg,
 * experience_bottle, arrow or spectral_arrow; default snowball), {@code speed} (0.1-10, default 1.5), {@code damage}
 * (0-1000, default 0), {@code knockback} (0-5, default 0), {@code ignite} (seconds, 0-1000) and {@code crit}. No game
 * classes are used here, so a plain-JVM test can read the file.</p>
 */
public final class ModProjectiles {
    public static final int MAX_PROJECTILES = 64;
    public static final List<String> ENTITIES = List.of("snowball", "egg", "experience_bottle", "arrow", "spectral_arrow");

    private static final Pattern ID = Pattern.compile("[a-z0-9_]{1,64}");
    private static final Set<String> KNOWN = Set.of("id", "item", "entity", "speed", "damage", "knockback", "ignite", "crit");

    /** One throwable item. {@code item} is a local path inside the mod (the mod's own item id). */
    public record Def(String id, String item, String entity, float speed, float damage, double knockback, int ignite, boolean crit) {}

    public record Result(List<Def> projectiles, List<String> problems, List<String> warnings) {}

    public static Result parse(String modId, String json) {
        List<Def> projectiles = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (JsonParseException | IllegalStateException ex) {
            problems.add("projectiles.json is not valid JSON: " + firstLine(ex.getMessage()));
            return new Result(projectiles, problems, warnings);
        }
        JsonArray list;
        if (root.isJsonObject() && root.getAsJsonObject().has("projectiles") && root.getAsJsonObject().get("projectiles").isJsonArray()) {
            list = root.getAsJsonObject().getAsJsonArray("projectiles");
        } else if (root.isJsonArray()) {
            list = root.getAsJsonArray();
        } else {
            problems.add("projectiles.json must look like {\"projectiles\": [ ... ]}.");
            return new Result(projectiles, problems, warnings);
        }
        if (list.size() > MAX_PROJECTILES) {
            problems.add("projectiles.json lists " + list.size() + " projectiles; the limit is " + MAX_PROJECTILES + ".");
            return new Result(projectiles, problems, warnings);
        }

        Set<String> ids = new HashSet<>();
        Set<String> items = new HashSet<>();
        for (int index = 0; index < list.size(); index++) {
            JsonElement entry = list.get(index);
            String where = "projectiles.json entry " + (index + 1);
            if (!entry.isJsonObject()) {
                problems.add(where + " must be an object ({ ... }).");
                continue;
            }
            JsonObject object = entry.getAsJsonObject();
            String id = text(object, "id", where, problems);
            if (id == null) continue;
            where = "projectile \"" + id + "\"";
            if (!ID.matcher(id).matches()) {
                problems.add(where + ": the id must be 1-64 characters of lowercase letters, digits and _.");
                continue;
            }
            if (!ids.add(id)) {
                problems.add(where + ": this id is listed twice.");
                continue;
            }
            int before = problems.size();
            for (String key : object.keySet()) {
                if (!KNOWN.contains(key)) warnings.add(where + ": unknown field \"" + key + "\" is ignored.");
            }

            String item = text(object, "item", where, problems);
            if (item == null) continue;
            if (!ID.matcher(item).matches()) {
                problems.add(where + ": item must be the id of an item in this mod's items.json.");
                continue;
            }
            if (!items.add(item)) {
                problems.add(where + ": item \"" + item + "\" is already a projectile.");
                continue;
            }

            String entity = text(object, "entity", where, problems);
            if (entity == null) entity = "snowball";
            if (entity.toLowerCase(Locale.ROOT).startsWith("minecraft:")) entity = entity.substring("minecraft:".length());
            entity = entity.toLowerCase(Locale.ROOT);
            if (!ENTITIES.contains(entity)) {
                problems.add(where + ": entity must be one of " + String.join(", ", ENTITIES) + ".");
                continue;
            }

            Double speed = number(object, "speed", where, 0.1, 10, problems);
            Double damage = number(object, "damage", where, 0, 1000, problems);
            Double knockback = number(object, "knockback", where, 0, 5, problems);
            int ignite = integer(object, "ignite", where, 0, 0, 1000, problems);
            boolean crit = flag(object, "crit", where, problems);
            if (problems.size() == before) {
                projectiles.add(new Def(id, item, entity, speed == null ? 1.5F : speed.floatValue(),
                    damage == null ? 0.0F : damage.floatValue(), knockback == null ? 0.0 : knockback, ignite, crit));
            }
        }
        return new Result(projectiles, problems, warnings);
    }

    private static String firstLine(String message) {
        if (message == null) return "unreadable";
        int end = message.indexOf('\n');
        String line = end >= 0 ? message.substring(0, end) : message;
        return line.length() > 160 ? line.substring(0, 160) + "..." : line;
    }

    private static String text(JsonObject object, String key, String where, List<String> problems) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) {
            if (key.equals("id") || key.equals("item")) problems.add(where + ": \"" + key + "\" is required.");
            return null;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            problems.add(where + ": \"" + key + "\" must be text.");
            return null;
        }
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
            problems.add(where + ": \"" + key + "\" must be between " + trim(min) + " and " + trim(max) + ".");
            return null;
        }
        return value;
    }

    private static int integer(JsonObject object, String key, String where, int fallback, int min, int max, List<String> problems) {
        Double value = number(object, key, where, min, max, problems);
        if (value == null) return fallback;
        if (value != Math.rint(value)) {
            problems.add(where + ": \"" + key + "\" must be a whole number.");
            return fallback;
        }
        return value.intValue();
    }

    private static boolean flag(JsonObject object, String key, String where, List<String> problems) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) return false;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            problems.add(where + ": \"" + key + "\" must be true or false.");
            return false;
        }
        return element.getAsBoolean();
    }

    private static String trim(double value) {
        return value == Math.rint(value) ? Long.toString((long) value) : Double.toString(value);
    }
}

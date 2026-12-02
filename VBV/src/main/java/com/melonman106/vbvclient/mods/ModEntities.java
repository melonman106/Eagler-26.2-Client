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
 * A mod's optional {@code entities.json}: the definition of a mob (stats, look, goals, drops, spawn egg).
 *
 * <pre>{@code
 * { "entities": [ {
 *   "id": "ember_hound", "name": "Ember Hound", "category": "monster", "body": "quadruped",
 *   "texture": "entity/ember_hound", "size": { "width": 0.6, "height": 0.85 },
 *   "attributes": { "health": 20, "attack_damage": 4, "speed": 0.3, "follow_range": 24 },
 *   "goals": [ "float", { "melee_attack": { "speed": 1.2 } }, { "wander": { "speed": 0.8 } },
 *              "look_at_player", "random_look" ],
 *   "targets": [ "hurt_by", { "nearest": ["minecraft:player"] } ],
 *   "flags": { "fire_immune": true },
 *   "sounds": { "ambient": "minecraft:entity.wolf.growl" },
 *   "spawn_egg": { "base": "#7A2E1B", "spots": "#F2A33A" }
 * } ] }
 * }</pre>
 *
 * <p><b>Status:</b> the file is read, checked and shown on the details page, but this client cannot register a new
 * entity type with the game's registry yet, so a mob defined here does not spawn. The parser is kept in the game-free
 * core like the rest, so the format is fixed and tested before the registry work lands.</p>
 *
 * <p>No game classes are used here, so a plain-JVM test can read the file.</p>
 */
public final class ModEntities {
    public static final int MAX_ENTITIES = 64;
    public static final List<String> BODIES = List.of("humanoid", "quadruped", "spider");
    public static final List<String> CATEGORIES = List.of("monster", "creature", "ambient");
    public static final List<String> GOALS = List.of("float", "melee_attack", "wander", "look_at_player",
        "random_look", "panic", "tempt", "avoid");

    private static final Pattern LOCATION = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");
    private static final Set<String> KNOWN = Set.of("id", "name", "category", "body", "texture", "scale", "size",
        "attributes", "goals", "targets", "flags", "sounds", "spawn_egg");

    /** A goal; the fields it does not use are 0/empty. */
    public record Goal(String type, double speed, List<String> items, List<String> entities, double distance) {}

    /** A target selector: {@code hurt_by}, or {@code nearest} with the entity ids it looks for. */
    public record Target(String type, List<String> entities) {}

    public record Flags(boolean fireImmune, boolean burnsInDaylight) {}

    /** Sound ids, or "" when the mod left one to the game. */
    public record Sounds(String ambient, String hurt, String death) {}

    public record SpawnEgg(int base, int spots) {}

    public record Def(String id, String name, String category, String body, String texture, double scale,
                      double width, double height, double health, double attackDamage, double speed,
                      double followRange, double armor, double knockbackResistance, List<Goal> goals,
                      List<Target> targets, Flags flags, Sounds sounds, SpawnEgg egg) {
        /** The texture file this mob needs, or null when it names another namespace's texture. */
        public String textureFile(String modId) {
            return ModEntities.textureFile(modId, this);
        }
    }

    public record Result(List<Def> entities, List<String> problems, List<String> warnings) {}

    private ModEntities() {}

    public static Result parse(String modId, String json) {
        List<String> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<Def> entities = new ArrayList<>();
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                problems.add("entities.json must be a JSON object ({ ... }).");
                return new Result(entities, problems, warnings);
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException ex) {
            problems.add("entities.json is not valid JSON: " + firstLine(ex.getMessage()));
            return new Result(entities, problems, warnings);
        }
        for (String key : root.keySet()) {
            if (!key.equals("entities")) warnings.add("entities.json: unknown field \"" + key + "\" is ignored.");
        }
        JsonElement list = root.get("entities");
        if (list == null || list.isJsonNull()) return new Result(entities, problems, warnings);
        if (!list.isJsonArray()) {
            problems.add("entities.json: \"entities\" must be a list.");
            return new Result(entities, problems, warnings);
        }
        JsonArray array = list.getAsJsonArray();
        if (array.size() > MAX_ENTITIES) {
            problems.add("entities.json lists " + array.size() + " mobs; the limit is " + MAX_ENTITIES + ".");
            return new Result(entities, problems, warnings);
        }
        Set<String> ids = new java.util.HashSet<>();
        for (int index = 0; index < array.size(); index++) {
            String where = "entities.json entry " + (index + 1);
            if (!array.get(index).isJsonObject()) {
                problems.add(where + " must be an object ({ ... }).");
                continue;
            }
            JsonObject object = array.get(index).getAsJsonObject();
            for (String key : object.keySet()) {
                if (!KNOWN.contains(key)) warnings.add(where + ": unknown field \"" + key + "\" is ignored.");
            }
            String rawId = text(object.get("id"), 64).toLowerCase(Locale.ROOT);
            if (!ModManifest.ID.matcher(rawId).matches()) {
                problems.add(where + ": \"id\" must be a local id such as ember_hound.");
                continue;
            }
            String id = rawId;
            if (!ids.add(id)) {
                problems.add(where + ": the id \"" + id + "\" appears twice.");
                continue;
            }
            String name = text(object.get("name"), 48);
            if (name.isEmpty()) name = id;
            String category = text(object.get("category"), 16).toLowerCase(Locale.ROOT);
            if (category.isEmpty()) category = "creature";
            if (!CATEGORIES.contains(category)) {
                problems.add(where + ": \"category\" must be one of " + String.join(", ", CATEGORIES) + ".");
                continue;
            }
            String body = text(object.get("body"), 16).toLowerCase(Locale.ROOT);
            if (body.isEmpty()) body = "quadruped";
            if (!BODIES.contains(body)) {
                problems.add(where + ": \"body\" must be one of " + String.join(", ", BODIES) + ".");
                continue;
            }
            String texture = text(object.get("texture"), 120).toLowerCase(Locale.ROOT);
            if (texture.isEmpty()) texture = "entity/" + id;
            if (!LOCATION.matcher(texture).matches()) {
                problems.add(where + ": \"texture\" must be a path such as entity/ember_hound.");
                continue;
            }
            double scale = number(object.get("scale"), 1.0D, 0.1D, 4.0D, where, "\"scale\"", problems);
            if (Double.isNaN(scale)) continue;
            double width = 0.6D;
            double height = 1.8D;
            JsonElement size = object.get("size");
            if (size != null && !size.isJsonNull()) {
                if (!size.isJsonObject()) {
                    problems.add(where + ": \"size\" must be { \"width\": ..., \"height\": ... }.");
                    continue;
                }
                JsonObject box = size.getAsJsonObject();
                for (String key : box.keySet()) {
                    if (!key.equals("width") && !key.equals("height")) warnings.add(where + ": unknown size field \"" + key + "\" is ignored.");
                }
                width = number(box.get("width"), width, 0.1D, 4.0D, where, "\"size.width\"", problems);
                height = number(box.get("height"), height, 0.1D, 8.0D, where, "\"size.height\"", problems);
                if (Double.isNaN(width) || Double.isNaN(height)) continue;
            }
            double health = 20.0D;
            double damage = 2.0D;
            double speed = 0.3D;
            double follow = 16.0D;
            double armor = 0.0D;
            double knockback = 0.0D;
            JsonElement attributes = object.get("attributes");
            if (attributes != null && !attributes.isJsonNull()) {
                if (!attributes.isJsonObject()) {
                    problems.add(where + ": \"attributes\" must be an object.");
                    continue;
                }
                JsonObject values = attributes.getAsJsonObject();
                for (String key : values.keySet()) {
                    if (!Set.of("health", "attack_damage", "speed", "follow_range", "armor", "knockback_resistance").contains(key)) {
                        warnings.add(where + ": unknown attribute \"" + key + "\" is ignored.");
                    }
                }
                health = number(values.get("health"), health, 1.0D, 1024.0D, where, "\"health\"", problems);
                damage = number(values.get("attack_damage"), damage, 0.0D, 2048.0D, where, "\"attack_damage\"", problems);
                speed = number(values.get("speed"), speed, 0.0D, 2.0D, where, "\"speed\"", problems);
                follow = number(values.get("follow_range"), follow, 0.0D, 128.0D, where, "\"follow_range\"", problems);
                armor = number(values.get("armor"), armor, 0.0D, 30.0D, where, "\"armor\"", problems);
                knockback = number(values.get("knockback_resistance"), knockback, 0.0D, 1.0D, where, "\"knockback_resistance\"", problems);
                if (Double.isNaN(health) || Double.isNaN(damage) || Double.isNaN(speed) || Double.isNaN(follow)
                    || Double.isNaN(armor) || Double.isNaN(knockback)) continue;
            }
            List<Goal> goals = goals(object.get("goals"), where, problems);
            if (goals == null) continue;
            List<Target> targets = targets(object.get("targets"), where, problems);
            if (targets == null) continue;
            Flags flags = flags(object.get("flags"), where, problems);
            if (flags == null) continue;
            Sounds sounds = sounds(object.get("sounds"), where, problems);
            if (sounds == null) continue;
            SpawnEgg egg = egg(object.get("spawn_egg"), where, problems);
            if (egg == null) continue;
            entities.add(new Def(id, name, category, body, texture, scale, width, height, health, damage, speed,
                follow, armor, knockback, goals, targets, flags, sounds, egg));
        }
        return new Result(Collections.unmodifiableList(entities), problems, warnings);
    }

    /** The texture a mob needs, or null when it names a texture this mod does not own. */
    static String textureFile(String modId, Def def) {
        String texture = def.texture();
        int colon = texture.indexOf(':');
        if (colon > 0) {
            if (!texture.substring(0, colon).equals(modId)) return null;
            texture = texture.substring(colon + 1);
        }
        if (texture.startsWith("textures/")) texture = texture.substring("textures/".length());
        if (!texture.startsWith("entity/")) texture = "entity/" + texture;
        return "assets/" + modId + "/textures/" + texture + ".png";
    }

    // ---- pieces ----

    private static List<Goal> goals(JsonElement element, String where, List<String> problems) {
        List<Goal> out = new ArrayList<>();
        if (element == null || element.isJsonNull()) return out;
        if (!element.isJsonArray()) {
            problems.add(where + ": \"goals\" must be a list.");
            return null;
        }
        for (JsonElement entry : element.getAsJsonArray()) {
            String type;
            JsonObject params = null;
            if (entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()) {
                type = entry.getAsString().toLowerCase(Locale.ROOT);
            } else if (entry.isJsonObject()) {
                JsonObject object = entry.getAsJsonObject();
                if (object.size() != 1) {
                    problems.add(where + ": a goal object names exactly one goal.");
                    return null;
                }
                type = object.keySet().iterator().next().toLowerCase(Locale.ROOT);
                JsonElement value = object.get(type);
                if (value != null && !value.isJsonNull()) {
                    if (!value.isJsonObject()) {
                        problems.add(where + ": the value of goal \"" + type + "\" must be an object.");
                        return null;
                    }
                    params = value.getAsJsonObject();
                }
            } else {
                problems.add(where + ": every goal must be a name or an object with one goal.");
                return null;
            }
            if (!GOALS.contains(type)) {
                problems.add(where + ": unknown goal \"" + type + "\" (allowed: " + String.join(", ", GOALS) + ").");
                return null;
            }
            double speed = 1.0D;
            double distance = 8.0D;
            List<String> items = List.of();
            List<String> entities = List.of();
            if (params != null) {
                for (String key : params.keySet()) {
                    if (!Set.of("speed", "items", "entities", "distance").contains(key)) {
                        problems.add(where + ": unknown goal setting \"" + key + "\".");
                        return null;
                    }
                }
                speed = number(params.get("speed"), speed, 0.0D, 10.0D, where, "goal speed", problems);
                distance = number(params.get("distance"), distance, 1.0D, 64.0D, where, "goal distance", problems);
                if (Double.isNaN(speed) || Double.isNaN(distance)) return null;
                items = locations(params.get("items"), where, "goal items", problems);
                entities = locations(params.get("entities"), where, "goal entities", problems);
                if (items == null || entities == null) return null;
            }
            out.add(new Goal(type, speed, items, entities, distance));
        }
        return out;
    }

    private static List<Target> targets(JsonElement element, String where, List<String> problems) {
        List<Target> out = new ArrayList<>();
        if (element == null || element.isJsonNull()) return out;
        if (!element.isJsonArray()) {
            problems.add(where + ": \"targets\" must be a list.");
            return null;
        }
        for (JsonElement entry : element.getAsJsonArray()) {
            if (entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()) {
                String type = entry.getAsString().toLowerCase(Locale.ROOT);
                if (!type.equals("hurt_by")) {
                    problems.add(where + ": unknown target \"" + type + "\" (use hurt_by or { \"nearest\": [...] }).");
                    return null;
                }
                out.add(new Target(type, List.of()));
            } else if (entry.isJsonObject()) {
                JsonObject object = entry.getAsJsonObject();
                if (object.size() != 1 || !object.has("nearest")) {
                    problems.add(where + ": a target object must be { \"nearest\": [entity ids] }.");
                    return null;
                }
                List<String> entities = locations(object.get("nearest"), where, "nearest", problems);
                if (entities == null) return null;
                if (entities.isEmpty()) {
                    problems.add(where + ": { \"nearest\" } needs at least one entity id.");
                    return null;
                }
                out.add(new Target("nearest", entities));
            } else {
                problems.add(where + ": every target must be a name or an object.");
                return null;
            }
        }
        return out;
    }

    private static Flags flags(JsonElement element, String where, List<String> problems) {
        if (element == null || element.isJsonNull()) return new Flags(false, false);
        if (!element.isJsonObject()) {
            problems.add(where + ": \"flags\" must be an object.");
            return null;
        }
        JsonObject object = element.getAsJsonObject();
        for (String key : object.keySet()) {
            if (!key.equals("fire_immune") && !key.equals("burns_in_daylight")) {
                problems.add(where + ": unknown flag \"" + key + "\" (allowed: fire_immune, burns_in_daylight).");
                return null;
            }
        }
        Boolean fire = flag(object, "fire_immune", where, problems);
        Boolean burns = flag(object, "burns_in_daylight", where, problems);
        if (fire == null || burns == null) return null;
        return new Flags(fire, burns);
    }

    /** The flag's value, or null when it is not a boolean (the problem is recorded). */
    private static Boolean flag(JsonObject object, String key, String where, List<String> problems) {
        JsonElement value = object.get(key);
        if (value == null || value.isJsonNull()) return Boolean.FALSE;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
            problems.add(where + ": \"" + key + "\" must be true or false.");
            return null;
        }
        return value.getAsBoolean();
    }

    private static Sounds sounds(JsonElement element, String where, List<String> problems) {
        if (element == null || element.isJsonNull()) return new Sounds("", "", "");
        if (!element.isJsonObject()) {
            problems.add(where + ": \"sounds\" must be an object.");
            return null;
        }
        JsonObject object = element.getAsJsonObject();
        for (String key : object.keySet()) {
            if (!Set.of("ambient", "hurt", "death").contains(key)) {
                problems.add(where + ": unknown sound \"" + key + "\" (allowed: ambient, hurt, death).");
                return null;
            }
        }
        String ambient = sound(object, "ambient", where, problems);
        String hurt = sound(object, "hurt", where, problems);
        String death = sound(object, "death", where, problems);
        if (ambient == null || hurt == null || death == null) return null;
        return new Sounds(ambient, hurt, death);
    }

    private static String sound(JsonObject object, String key, String where, List<String> problems) {
        JsonElement value = object.get(key);
        if (value == null || value.isJsonNull()) return "";
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || !LOCATION.matcher(value.getAsString()).matches()) {
            problems.add(where + ": sound \"" + key + "\" must be an id such as minecraft:entity.wolf.growl.");
            return null;
        }
        return value.getAsString();
    }

    private static SpawnEgg egg(JsonElement element, String where, List<String> problems) {
        if (element == null || element.isJsonNull()) return new SpawnEgg(0x7A2E1B, 0xF2A33A);
        if (!element.isJsonObject()) {
            problems.add(where + ": \"spawn_egg\" must be { \"base\": \"#RRGGBB\", \"spots\": \"#RRGGBB\" }.");
            return null;
        }
        JsonObject object = element.getAsJsonObject();
        Integer base = ModRender.color(object.get("base"));
        Integer spots = ModRender.color(object.get("spots"));
        if (base == null || spots == null) {
            problems.add(where + ": \"spawn_egg\" needs \"base\" and \"spots\" colours such as \"#7A2E1B\".");
            return null;
        }
        return new SpawnEgg(base, spots);
    }

    private static List<String> locations(JsonElement element, String where, String what, List<String> problems) {
        List<String> out = new ArrayList<>();
        if (element == null || element.isJsonNull()) return out;
        List<JsonElement> values = new ArrayList<>();
        if (element.isJsonArray()) {
            for (JsonElement value : element.getAsJsonArray()) values.add(value);
        } else {
            values.add(element);
        }
        for (JsonElement value : values) {
            if (value == null || value.isJsonNull() || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                problems.add(where + ": " + what + " must be ids such as minecraft:player.");
                return null;
            }
            String raw = value.getAsString().trim().toLowerCase(Locale.ROOT);
            boolean tag = raw.startsWith("#");
            String id = tag ? raw.substring(1) : raw;
            if (!LOCATION.matcher(id).matches()) {
                problems.add(where + ": " + what + " must be ids such as minecraft:player.");
                return null;
            }
            out.add(tag ? "#" + id : id);
        }
        return out;
    }

    private static double number(JsonElement element, double fallback, double min, double max, String where,
                                 String field, List<String> problems) {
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

    private static String text(JsonElement element, int max) {
        String value = element == null || element.isJsonNull() || !element.isJsonPrimitive()
            ? "" : element.getAsString().trim();
        return value.length() > max ? value.substring(0, max) : value;
    }

    private static String firstLine(String message) {
        if (message == null) return "unreadable";
        int end = message.indexOf('\n');
        String line = end >= 0 ? message.substring(0, end) : message;
        return line.length() > 160 ? line.substring(0, 160) + "..." : line;
    }
}

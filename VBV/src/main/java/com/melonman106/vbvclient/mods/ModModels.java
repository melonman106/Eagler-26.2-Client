package com.melonman106.vbvclient.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The conditional item models in a mod's optional {@code models.json}: the part of OptiFine's custom item textures that
 * a data-only mod can use. A rule names an item (a mod's own or a vanilla one), a model from the mod's assets, and
 * optionally a custom-name pattern and a durability range; the first matching rule changes which model the game draws.
 *
 * <p>The model is an ordinary item model file under {@code assets/<namespace>/models/<path>.json}, so a mod can also
 * replace a vanilla model by shipping {@code assets/minecraft/models/item/...} without a rule. No game classes are
 * used here, so a plain-JVM test can read the file.</p>
 */
public final class ModModels {
    public static final int MAX_RULES = 64;
    public static final String ANY_ITEM = "*";

    private static final Pattern LOCATION = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");
    private static final Set<String> KNOWN_RULE = Set.of("item", "model", "when");
    private static final Set<String> KNOWN_WHEN = Set.of("name", "damage");

    /** One rule. {@code name} is null when the rule does not check the custom name; the damage values are fractions. */
    public record Rule(String item, String model, String name, double minDamage, double maxDamage) {
        public boolean matches(String itemId, String customName, double damageFraction) {
            if (!ANY_ITEM.equals(item) && !item.equals(itemId)) return false;
            if (name != null && (customName == null || !glob(name, customName))) return false;
            return damageFraction >= minDamage - 1.0E-6 && damageFraction <= maxDamage + 1.0E-6;
        }
    }

    public record Result(List<Rule> rules, List<String> problems, List<String> warnings) {}

    public static Result parse(String modId, String json) {
        List<Rule> rules = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (JsonParseException | IllegalStateException ex) {
            problems.add("models.json is not valid JSON: " + firstLine(ex.getMessage()));
            return new Result(rules, problems, warnings);
        }
        JsonArray list;
        if (root.isJsonObject() && root.getAsJsonObject().has("item_models") && root.getAsJsonObject().get("item_models").isJsonArray()) {
            list = root.getAsJsonObject().getAsJsonArray("item_models");
        } else if (root.isJsonArray()) {
            list = root.getAsJsonArray();
        } else {
            problems.add("models.json must look like {\"item_models\": [ ... ]}.");
            return new Result(rules, problems, warnings);
        }
        if (list.size() > MAX_RULES) {
            problems.add("models.json lists " + list.size() + " rules; the limit is " + MAX_RULES + ".");
            return new Result(rules, problems, warnings);
        }
        for (int index = 0; index < list.size(); index++) {
            String where = "models.json rule " + (index + 1);
            if (!list.get(index).isJsonObject()) {
                problems.add(where + " must be an object ({ ... }).");
                continue;
            }
            JsonObject object = list.get(index).getAsJsonObject();
            for (String key : object.keySet()) {
                if (!KNOWN_RULE.contains(key)) warnings.add(where + ": unknown field \"" + key + "\" is ignored.");
            }
            String item = text(object, "item", where, problems);
            String model = text(object, "model", where, problems);
            if (item == null || model == null) continue;
            item = item.trim();
            if (ANY_ITEM.equals(item)) {
                // any item
            } else if (LOCATION.matcher(item).matches()) {
                if (!item.contains(":")) item = modId + ":" + item;
            } else {
                problems.add(where + ": item must be an id such as minecraft:diamond_sword, or \"*\".");
                continue;
            }
            if (!LOCATION.matcher(model).matches()) {
                problems.add(where + ": model must be an id such as " + modId + ":item/ruby_sword.");
                continue;
            }
            if (!model.contains(":")) model = modId + ":" + model;

            String name = null;
            double minDamage = 0.0;
            double maxDamage = 1.0;
            JsonElement when = object.get("when");
            if (when != null && !when.isJsonNull()) {
                if (!when.isJsonObject()) {
                    problems.add(where + ": when must be an object such as {\"name\": \"*Ruby*\"}.");
                    continue;
                }
                JsonObject condition = when.getAsJsonObject();
                for (String key : condition.keySet()) {
                    if (!KNOWN_WHEN.contains(key)) warnings.add(where + ": unknown condition \"" + key + "\" is ignored.");
                }
                if (condition.has("name")) {
                    JsonElement value = condition.get("name");
                    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                        problems.add(where + ": when.name must be text with * and ? wildcards.");
                        continue;
                    }
                    name = value.getAsString().trim();
                    if (name.isEmpty() || name.length() > 64) {
                        problems.add(where + ": when.name must be 1-64 characters.");
                        continue;
                    }
                    if (name.chars().anyMatch(c -> c < 32)) {
                        problems.add(where + ": when.name must not contain control characters.");
                        continue;
                    }
                }
                if (condition.has("damage")) {
                    JsonElement value = condition.get("damage");
                    if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
                        double max = value.getAsDouble();
                        if (max < 0.0 || max > 1.0) {
                            problems.add(where + ": when.damage must be a fraction from 0 to 1.");
                            continue;
                        }
                        maxDamage = max;
                    } else if (value.isJsonArray() && value.getAsJsonArray().size() == 2) {
                        JsonArray range = value.getAsJsonArray();
                        if (!range.get(0).isJsonPrimitive() || !range.get(0).getAsJsonPrimitive().isNumber()
                            || !range.get(1).isJsonPrimitive() || !range.get(1).getAsJsonPrimitive().isNumber()) {
                            problems.add(where + ": when.damage must be [min, max] fractions.");
                            continue;
                        }
                        minDamage = range.get(0).getAsDouble();
                        maxDamage = range.get(1).getAsDouble();
                        if (minDamage < 0.0 || maxDamage > 1.0 || minDamage > maxDamage) {
                            problems.add(where + ": when.damage must be [min, max] fractions from 0 to 1, with min <= max.");
                            continue;
                        }
                    } else {
                        problems.add(where + ": when.damage must be a fraction from 0 to 1, or [min, max].");
                        continue;
                    }
                }
            }
            rules.add(new Rule(item, model, name, minDamage, maxDamage));
        }
        return new Result(rules, problems, warnings);
    }

    /** True when the whole text matches a pattern with {@code *} (any run) and {@code ?} (one character), ignoring case. */
    public static boolean glob(String pattern, String text) {
        int p = 0;
        int t = 0;
        int star = -1;
        int match = 0;
        while (t < text.length()) {
            if (p < pattern.length()
                && (pattern.charAt(p) == '?' || Character.toLowerCase(pattern.charAt(p)) == Character.toLowerCase(text.charAt(t)))) {
                p++;
                t++;
            } else if (p < pattern.length() && pattern.charAt(p) == '*') {
                star = p++;
                match = t;
            } else if (star >= 0) {
                p = star + 1;
                t = ++match;
            } else {
                return false;
            }
        }
        while (p < pattern.length() && pattern.charAt(p) == '*') p++;
        return p == pattern.length();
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
            problems.add(where + ": \"" + key + "\" is required.");
            return null;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            problems.add(where + ": \"" + key + "\" must be text.");
            return null;
        }
        return element.getAsString();
    }
}

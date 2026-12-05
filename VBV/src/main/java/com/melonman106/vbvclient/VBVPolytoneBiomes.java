package com.melonman106.vbvclient;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Polytone {@code biome_modifiers}: per-biome environment attribute overrides.
 *
 * <p>Modern packs use {@code attributes_modifiers.base} with the 26.x environment attribute names,
 * for example {@code minecraft:visual/sky_color}, {@code visual/fog_color},
 * {@code visual/cloud_color} and the two fog distances. Each value is either a constant, a colour
 * expression/colormap reference, or a number expression. This class is game-free so the parser can
 * be tested on a plain JVM; the world-side evaluation lives in {@code VBVPolytone}.</p>
 */
public final class VBVPolytoneBiomes {
    private VBVPolytoneBiomes() {}

    /** One attribute override. */
    public static final class Modifier {
        public final String argument;
        public final String modifier;

        Modifier(String argument, String modifier) {
            this.argument = argument;
            this.modifier = modifier == null ? "override" : modifier.toLowerCase(Locale.ROOT);
        }
    }

    /** One biome modifier file. */
    public static final class Rule {
        public String id;
        public final List<String> targets = new ArrayList<>();
        /** Normalized attribute names ({@code visual/fog_color}) to overrides, in file order. */
        public final Map<String, List<Modifier>> attributes = new LinkedHashMap<>();

        public List<Modifier> get(String attribute) {
            return attributes.getOrDefault(normalize(attribute), List.of());
        }
    }

    public static Rule parse(String path, JsonObject json) {
        String id = VBVPolytoneCore.fileId(path);
        if (id == null || json == null) return null;
        Rule rule = new Rule();
        rule.id = id;
        for (String target : strings(json.get("targets"))) {
            String normalized = VBVPolytoneCore.id(target);
            if (normalized != null) rule.targets.add(normalized);
        }
        JsonObject groups = object(json, "attributes_modifiers");
        if (groups == null) groups = object(json, "attributes");
        if (groups == null) return rule;
        for (Map.Entry<String, JsonElement> group : groups.entrySet()) {
            String groupName = key(group.getKey());
            if (!groupName.equals("base") && !groupName.equals("attributes")
                && !groupName.equals("post_process") && !groupName.equals("postprocess")) {
                continue;
            }
            if (group.getValue() == null || !group.getValue().isJsonObject()) continue;
            for (Map.Entry<String, JsonElement> entry : group.getValue().getAsJsonObject().entrySet()) {
                String attribute = normalize(entry.getKey());
                if (attribute == null) continue;
                List<Modifier> list = rule.attributes.computeIfAbsent(attribute, ignored -> new ArrayList<>());
                JsonElement value = entry.getValue();
                if (value == null || value.isJsonNull()) continue;
                if (value.isJsonPrimitive()) {
                    list.add(new Modifier(value.getAsString(), "override"));
                } else if (value.isJsonObject()) {
                    JsonObject object = value.getAsJsonObject();
                    JsonElement argument = object.get("argument");
                    if (argument == null || !argument.isJsonPrimitive()) continue;
                    String modifier = string(object, "modifier");
                    list.add(new Modifier(argument.getAsString(), modifier));
                }
            }
        }
        return rule;
    }

    /** Normalizes {@code minecraft:visual/fog_color} and {@code visual/fog_color}. */
    public static String normalize(String attribute) {
        if (attribute == null) return null;
        String text = attribute.trim().toLowerCase(Locale.ROOT);
        if (text.isEmpty()) return null;
        int colon = text.indexOf(':');
        if (colon >= 0) {
            String namespace = text.substring(0, colon);
            if (!namespace.equals("minecraft")) return text; // a modded attribute we cannot apply
            text = text.substring(colon + 1);
        }
        return text;
    }

    /** Attributes this client can replace with a colour. */
    public static boolean isColor(String attribute) {
        return switch (normalize(attribute)) {
            case "visual/fog_color", "visual/sky_color", "visual/water_fog_color",
                 "visual/cloud_color", "visual/sky_light_color", "visual/sunrise_sunset_color" -> true;
            default -> false;
        };
    }

    /** Attributes this client can replace with a number. */
    public static boolean isNumber(String attribute) {
        return switch (normalize(attribute)) {
            case "visual/fog_start_distance", "visual/fog_end_distance",
                 "visual/water_fog_start_distance", "visual/water_fog_end_distance",
                 "visual/sky_light_factor", "visual/cloud_height" -> true;
            default -> false;
        };
    }

    static List<String> strings(JsonElement element) {
        List<String> out = new ArrayList<>();
        if (element == null) return out;
        if (element.isJsonArray()) {
            for (JsonElement entry : element.getAsJsonArray()) {
                if (entry != null && entry.isJsonPrimitive()) out.add(entry.getAsString());
            }
        } else if (element.isJsonPrimitive()) {
            out.add(element.getAsString());
        }
        return out;
    }

    /** Whether a dimension rule removes {@code attribute} for this dimension and weather. */
    public static boolean removes(Collection<String> targets, Set<String> rainRemoved,
                                  Set<String> thunderRemoved, String dimension,
                                  boolean rain, boolean thunder, String attribute) {
        if (targets == null || dimension == null || attribute == null || !targets.contains(dimension)) return false;
        if (thunder && thunderRemoved != null && thunderRemoved.contains(attribute)) return true;
        return rain && rainRemoved != null && rainRemoved.contains(attribute);
    }

    /**
     * The attributes a dimension modifier's {@code rain} or {@code thunder} group removes. The
     * game-side weather hook uses this to skip vanilla's weather layer for them.
     */
    public static Set<String> removed(JsonObject modifiers, String group) {
        Set<String> out = new LinkedHashSet<>();
        JsonObject values = object(modifiers, group);
        if (values == null) return out;
        for (Map.Entry<String, JsonElement> entry : values.entrySet()) {
            String name = normalize(entry.getKey());
            if (name == null || entry.getValue() == null) continue;
            JsonElement value = entry.getValue();
            String argument = null;
            if (value.isJsonPrimitive()) {
                argument = value.getAsString();
            } else if (value.isJsonObject()) {
                JsonElement nested = value.getAsJsonObject().get("argument");
                if (nested != null && nested.isJsonPrimitive()) argument = nested.getAsString();
            }
            if (argument != null && "remove".equals(argument.trim().toLowerCase(Locale.ROOT))) out.add(name);
        }
        return out;
    }

    private static JsonObject object(JsonObject json, String key) {
        JsonElement element = json == null ? null : json.get(key);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static String string(JsonObject json, String key) {
        JsonElement element = json == null ? null : json.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : "";
    }

    private static String key(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}

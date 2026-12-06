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
 * Polytone {@code biome_modifiers} and {@code dimension_modifiers} environment attribute
 * overrides.
 *
 * <p>Modern packs use {@code attributes_modifiers} with the 26.x environment attribute names, for
 * example {@code minecraft:visual/sky_color}, {@code visual/fog_color} and the two fog distances.
 * Biome modifiers use the {@code base} and {@code post_process} groups; dimension modifiers also
 * use {@code rain}, {@code thunder} and {@code post_process}. Each value is a constant, a colour
 * expression/colormap reference, a number expression, or a modifier object with an
 * {@code argument} and a {@code modifier}. This class is game-free so the parser can be tested on
 * a plain JVM; the world-side evaluation lives in {@code VBVPolytone}.</p>
 */
public final class VBVPolytoneBiomes {
    /** Guards a pack that tries to make the scan allocate without bound. */
    public static final int MAX_TARGETS = 256;
    public static final int MAX_MODIFIERS = 1024;
    private static final Set<String> GROUPS = Set.of("base", "rain", "thunder", "post_process");

    private VBVPolytoneBiomes() {}

    /** One attribute override. */
    public static final class Modifier {
        public final String argument;
        public final String modifier;
        /** {@code true} when the value is the literal {@code REMOVE}. */
        public final boolean remove;

        Modifier(String argument, String modifier) {
            this.argument = argument;
            String operation = modifier == null || modifier.isBlank()
                ? "override" : modifier.toLowerCase(Locale.ROOT);
            // Polytone writes REMOVE as the value or as the argument; both mean the same thing.
            this.remove = "remove".equals(operation)
                || (argument != null && "remove".equalsIgnoreCase(argument.trim()));
            this.modifier = remove ? "remove" : operation;
        }
    }

    /** One biome/dimension modifier file. */
    public static final class Rule {
        public String id;
        public final List<String> targets = new ArrayList<>();
        /** Group name ({@code base}, {@code rain}, {@code thunder}, {@code post_process}) to
         * normalized attribute names and their overrides, in file order. */
        public final Map<String, Map<String, List<Modifier>>> groups = new LinkedHashMap<>();

        /** Base-group modifiers for {@code attribute}; kept for the biome call sites. */
        public List<Modifier> get(String attribute) {
            return get("base", attribute);
        }

        public List<Modifier> get(String group, String attribute) {
            Map<String, List<Modifier>> values = groups.get(VBVPolytoneBiomes.group(group));
            if (values == null) return List.of();
            return values.getOrDefault(normalize(attribute), List.of());
        }

        /** The attributes in one group, in file order. */
        public Map<String, List<Modifier>> group(String group) {
            return groups.getOrDefault(VBVPolytoneBiomes.group(group), Map.of());
        }
    }

    public static Rule parse(String path, JsonObject json) {
        String id = VBVPolytoneCore.fileId(path);
        if (id == null || json == null) return null;
        Rule rule = new Rule();
        rule.id = id;
        for (String target : strings(json.get("targets"))) {
            if (rule.targets.size() >= MAX_TARGETS) break;
            String normalized = VBVPolytoneCore.id(target);
            if (normalized != null) rule.targets.add(normalized);
        }
        if (rule.targets.isEmpty()) {
            // Polytone targets the file name by default: biome_modifiers/snowy.json -> minecraft:snowy
            rule.targets.add(id);
        }
        JsonObject modifiers = object(json, "attributes_modifiers");
        if (modifiers == null) modifiers = object(json, "attributes");
        rule.groups.putAll(parseGroups(modifiers));
        return rule;
    }

    /**
     * Reads an {@code attributes_modifiers} object. A dimension modifier groups its values under
     * {@code base}/{@code rain}/{@code thunder}/{@code post_process}; a biome modifier may use
     * {@code base}/{@code post_process} or put the attributes at the top level.
     */
    public static Map<String, Map<String, List<Modifier>>> parseGroups(JsonObject modifiers) {
        Map<String, Map<String, List<Modifier>>> out = new LinkedHashMap<>();
        if (modifiers == null) return out;
        boolean grouped = false;
        for (String key : modifiers.keySet()) {
            String name = key(key).replace('-', '_');
            // An attribute key also normalizes to "base", so test the raw group names here.
            if (name.equals("base") || name.equals("rain") || name.equals("thunder")
                || name.equals("post_process") || name.equals("postprocess")
                || name.equals("attributes")) {
                grouped = true;
                break;
            }
        }
        if (!grouped) {
            parseAttributes(out, "base", modifiers);
            return out;
        }
        for (Map.Entry<String, JsonElement> entry : modifiers.entrySet()) {
            String name = group(entry.getKey());
            if (!GROUPS.contains(name)) name = "base";
            JsonElement value = entry.getValue();
            if (value == null || !value.isJsonObject()) continue;
            parseAttributes(out, name, value.getAsJsonObject());
        }
        return out;
    }

    private static void parseAttributes(Map<String, Map<String, List<Modifier>>> out,
                                        String group, JsonObject values) {
        Map<String, List<Modifier>> attributes = out.computeIfAbsent(group, ignored -> new LinkedHashMap<>());
        for (Map.Entry<String, JsonElement> entry : values.entrySet()) {
            String attribute = normalize(entry.getKey());
            if (attribute == null) continue;
            List<Modifier> list = attributes.computeIfAbsent(attribute, ignored -> new ArrayList<>());
            JsonElement value = entry.getValue();
            if (value == null || value.isJsonNull()) continue;
            if (value.isJsonPrimitive()) {
                if (list.size() < MAX_MODIFIERS) list.add(new Modifier(value.getAsString(), "override"));
            } else if (value.isJsonObject()) {
                JsonObject object = value.getAsJsonObject();
                JsonElement argument = object.get("argument");
                if (argument == null || !argument.isJsonPrimitive()) {
                    // Alpha blends and boolean modifiers use object arguments this client does not
                    // evaluate; keeping a placeholder would apply the wrong value.
                    continue;
                }
                if (list.size() >= MAX_MODIFIERS) continue;
                list.add(new Modifier(argument.getAsString(), string(object, "modifier")));
            }
        }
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

    /** Normalizes a group name; unknown names become {@code base}. */
    public static String group(String name) {
        String key = key(name).replace('-', '_');
        if (key.equals("attributes") || key.equals("attribute")) key = "base";
        if (key.equals("postprocess")) key = "post_process";
        return GROUPS.contains(key) ? key : "base";
    }

    /** Attributes this client can replace with a colour. */
    public static boolean isColor(String attribute) {
        return switch (normalize(attribute)) {
            case "visual/fog_color", "visual/sky_color", "visual/water_fog_color",
                 "visual/cloud_color", "visual/sky_light_color", "visual/sunrise_sunset_color",
                 "visual/block_light_tint", "visual/night_vision_color",
                 "visual/ambient_light_color" -> true;
            default -> false;
        };
    }

    /** Attributes this client can replace with a number. */
    public static boolean isNumber(String attribute) {
        return switch (normalize(attribute)) {
            case "visual/fog_start_distance", "visual/fog_end_distance",
                 "visual/water_fog_start_distance", "visual/water_fog_end_distance",
                 "visual/sky_light_factor", "visual/cloud_height", "visual/sun_angle",
                 "visual/moon_angle", "visual/star_angle", "visual/star_brightness",
                 "gameplay/sky_light_level" -> true;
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
        for (Map.Entry<String, List<Modifier>> entry
            : parseGroups(modifiers).getOrDefault(group(group), Map.of()).entrySet()) {
            for (Modifier modifier : entry.getValue()) {
                if (modifier.remove) {
                    out.add(entry.getKey());
                    break;
                }
            }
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

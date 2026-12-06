package com.melonman106.vbvclient;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Polytone's pack-level metadata: config entries and conditional pack overlays.
 *
 * <p>Polytone's {@code config_entries} define string, number or boolean options per pack. Its
 * {@code pack.mcmeta} overlays can carry a {@code polytone_condition}; those overlays use
 * {@code formats: [0, 0]} so vanilla never selects them. A pack like Visual Effects+ puts almost
 * every effect in such overlays, which is why it looked empty without this support.</p>
 *
 * <p>This class is deliberately game-free so the parser can be tested on a plain JVM.</p>
 */
public final class VBVPolytoneMeta {
    public static final int STRING = 0;
    public static final int NUMBER = 1;
    public static final int BOOLEAN = 2;
    /** Bounds for a pack that tries to make the config list unbounded. */
    public static final int MAX_ENTRIES = 256;
    public static final int MAX_ALLOWED_VALUES = 128;
    private static final int MAX_VALUE_LENGTH = 512;

    private static final Map<String, ConfigEntry> CONFIGS = new LinkedHashMap<>();
    private static final Map<String, String> VALUES = new LinkedHashMap<>();

    private VBVPolytoneMeta() {}

    /** One {@code config_entries/<name>.json} option. */
    public static final class ConfigEntry {
        public final String id;
        public final int type;
        public final String defaultValue;
        public final List<String> allowed;
        public final double min;
        public final double max;
        public final double step;

        ConfigEntry(String id, int type, String defaultValue, List<String> allowed,
                    double min, double max, double step) {
            this.id = id;
            this.type = type;
            this.defaultValue = defaultValue;
            this.allowed = List.copyOf(allowed);
            this.min = min;
            this.max = max;
            this.step = step;
        }
    }

    /** Reads one config entry. {@code path} is the file id, e.g. {@code davidparticles:birds}. */
    public static ConfigEntry parseConfig(String path, JsonObject json) {
        String id = VBVPolytoneCore.fileId(path);
        if (id == null || json == null) return null;
        JsonElement value = json.get("default_value");
        int type = STRING;
        String defaultValue = "";
        if (value != null && value.isJsonPrimitive()) {
            if (value.getAsJsonPrimitive().isBoolean()) {
                type = BOOLEAN;
                defaultValue = Boolean.toString(value.getAsBoolean());
            } else if (value.getAsJsonPrimitive().isNumber()) {
                type = NUMBER;
                defaultValue = trimNumber(value.getAsDouble());
            } else {
                defaultValue = value.getAsString();
            }
        }
        List<String> allowed = new ArrayList<>();
        JsonElement options = json.get("allowed_values");
        if (options != null && options.isJsonArray()) {
            for (JsonElement option : options.getAsJsonArray()) {
                if (allowed.size() >= MAX_ALLOWED_VALUES) break;
                if (option != null && option.isJsonPrimitive()) allowed.add(trim(option.getAsString()));
            }
        }
        if ("boolean".equalsIgnoreCase(str(json, "type"))) type = BOOLEAN;
        return new ConfigEntry(id, type, defaultValue, allowed,
            number(json, "min", 0.0D), number(json, "max", 1.0D), number(json, "step", 0.1D));
    }

    /**
     * Registers an entry's default. Saved values win; an existing entry is kept so two packs
     * defining the same id cannot overwrite each other's type.
     */
    public static ConfigEntry register(ConfigEntry entry) {
        if (entry == null) return null;
        if (!CONFIGS.containsKey(entry.id) && CONFIGS.size() >= MAX_ENTRIES) return null;
        ConfigEntry previous = CONFIGS.putIfAbsent(entry.id, entry);
        if (previous == null) {
            VALUES.putIfAbsent(entry.id, entry.defaultValue);
            return entry;
        }
        return previous;
    }

    /** Restores a value saved by the client. */
    public static void restore(String id, String value) {
        if (id != null && value != null) VALUES.put(id, trim(value));
    }

    /** All registered entries, in file order. */
    public static List<ConfigEntry> entries() {
        return List.copyOf(CONFIGS.values());
    }

    public static ConfigEntry entry(String id) {
        return CONFIGS.get(id);
    }

    public static String value(String id) {
        String value = VALUES.get(id);
        if (value != null) return value;
        ConfigEntry entry = CONFIGS.get(id);
        return entry == null ? "" : entry.defaultValue;
    }

    public static void set(String id, String value) {
        if (id != null && value != null) VALUES.put(id, trim(value));
    }

    /** A value with surrounding space removed and the pack's maximum length applied. */
    private static String trim(String value) {
        String text = value == null ? "" : value.trim();
        return text.length() > MAX_VALUE_LENGTH ? text.substring(0, MAX_VALUE_LENGTH) : text;
    }

    /** The next allowed value for a string config, wrapping around. */
    public static String cycle(String id) {
        ConfigEntry entry = CONFIGS.get(id);
        if (entry == null || entry.allowed.isEmpty()) return value(id);
        int index = entry.allowed.indexOf(value(id));
        return entry.allowed.get((index + 1) % entry.allowed.size());
    }

    public static VBVPolytoneExpr.Val valueAsVal(String id) {
        ConfigEntry entry = CONFIGS.get(id);
        String value = value(id);
        if (entry != null) {
            if (entry.type == NUMBER) {
                try {
                    return VBVPolytoneExpr.Val.number(Double.parseDouble(value));
                } catch (RuntimeException ignored) {
                    return VBVPolytoneExpr.Val.number(0.0D);
                }
            }
            if (entry.type == BOOLEAN) {
                return VBVPolytoneExpr.Val.bool("true".equalsIgnoreCase(value));
            }
        }
        return VBVPolytoneExpr.Val.string(value);
    }

    /** True when a config is enabled: not OFF, false or zero. */
    public static boolean enabled(String id) {
        String value = value(id).trim();
        if (value.isEmpty()) return false;
        String key = value.toLowerCase(Locale.ROOT);
        return !(key.equals("false") || key.equals("off") || key.equals("0")
            || key.contains("\u00a7coff") || key.equals("vanilla"));
    }

    // ------------------------------------------------------------------------------------------------
    // Conditional overlays.

    /** Evaluates one {@code polytone_condition}: a JSON object or an expression string. */
    public static boolean condition(JsonElement condition) {
        if (condition == null || condition.isJsonNull()) return false;
        if (condition.isJsonPrimitive()) {
            if (condition.getAsJsonPrimitive().isBoolean()) return condition.getAsBoolean();
            if (condition.getAsJsonPrimitive().isNumber()) return condition.getAsDouble() != 0.0D;
            return evalCondition(condition.getAsString());
        }
        if (!condition.isJsonObject()) return false;
        JsonObject object = condition.getAsJsonObject();
        JsonElement expression = object.get("expression");
        if (expression != null && expression.isJsonPrimitive() && expression.getAsJsonPrimitive().isString()) {
            return evalCondition(expression.getAsString());
        }
        JsonElement configs = object.get("require_config");
        if (configs != null) {
            if (configs.isJsonArray()) {
                for (JsonElement entry : configs.getAsJsonArray()) {
                    if (!enabled(entry.getAsString())) return false;
                }
            } else if (!enabled(configs.getAsString())) {
                return false;
            }
        }
        JsonElement mods = object.get("require_mods");
        if (mods != null) {
            // This client is not Fabric/NeoForge. Only built-in "minecraft" is present.
            for (String mod : asStrings(mods)) {
                if (!loaded(mod)) return false;
            }
        }
        return true;
    }

    private static boolean evalCondition(String text) {
        VBVPolytoneExpr.Program program = VBVPolytoneExpr.compileOrNull(text);
        if (program == null) return false;
        try {
            VBVPolytoneExpr.BaseContext context = new VBVPolytoneExpr.BaseContext() {
                @Override
                public VBVPolytoneExpr.Val function(String name, List<VBVPolytoneExpr.Val> args) {
                    String key = key(name);
                    if (key.equals("config") || key.equals("condition")) {
                        if (args == null || args.isEmpty()) return VBVPolytoneExpr.Val.string("");
                        String id = VBVPolytoneCore.id(args.get(0).string());
                        if (id == null) return VBVPolytoneExpr.Val.string("");
                        return valueAsVal(id);
                    }
                    if (key.equals("modloaded")) {
                        if (args == null || args.isEmpty()) return VBVPolytoneExpr.Val.bool(false);
                        return VBVPolytoneExpr.Val.bool(loaded(args.get(0).string()));
                    }
                    return super.function(name, args);
                }
            };
            return program.eval(context).truthy();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /**
     * Overlay directories selected by {@code polytone_condition}. Vanilla-format overlays are not
     * touched; {@code Pack} already handles those.
     */
    public static List<String> activeOverlays(JsonObject packMeta) {
        List<String> out = new ArrayList<>();
        if (packMeta == null) return out;
        JsonElement overlays = packMeta.get("overlays");
        if (overlays == null || !overlays.isJsonObject()) return out;
        JsonElement entries = overlays.getAsJsonObject().get("entries");
        if (entries == null || !entries.isJsonArray()) return out;
        for (JsonElement element : entries.getAsJsonArray()) {
            if (element == null || !element.isJsonObject()) continue;
            JsonObject entry = element.getAsJsonObject();
            JsonElement condition = entry.get("polytone_condition");
            if (condition == null) continue;
            if (!condition(condition)) continue;
            JsonElement directory = entry.get("directory");
            if (directory != null && directory.isJsonPrimitive() && directory.getAsJsonPrimitive().isString()) {
                String dir = directory.getAsString();
                if (VBVPolytoneCore.id(dir) != null) out.add(dir);
            }
        }
        return out;
    }

    /** The {@code polytone} block of pack.mcmeta (title and content), or null. */
    public static JsonObject packInfo(JsonObject packMeta) {
        JsonElement element = packMeta == null ? null : packMeta.get("polytone");
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static List<String> asStrings(JsonElement element) {
        List<String> out = new ArrayList<>();
        if (element == null) return out;
        if (element.isJsonArray()) {
            for (JsonElement entry : element.getAsJsonArray()) {
                if (entry.isJsonPrimitive()) out.add(entry.getAsString());
                else if (entry.isJsonObject()) {
                    JsonElement mod = entry.getAsJsonObject().get("mod");
                    if (mod != null && mod.isJsonPrimitive()) out.add(mod.getAsString());
                }
            }
        } else if (element.isJsonPrimitive()) {
            out.add(element.getAsString());
        }
        return out;
    }

    private static String trimNumber(double value) {
        if (value == Math.rint(value) && Math.abs(value) < 1.0E15D) return Long.toString((long) value);
        return Double.toString(value);
    }

    private static double number(JsonObject json, String key, double fallback) {
        JsonElement value = json.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return fallback;
        return value.getAsDouble();
    }

    private static String str(JsonObject json, String key) {
        JsonElement value = json.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private static String key(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Mod ids this client answers yes to. Polytone is built into the client rather than installed
     * as a Fabric mod, but a pack's {@code modloaded('polytone')} condition is asking whether the
     * feature exists, and here it does. OptiFine is deliberately not claimed: this client reads
     * some OptiFine formats but is not OptiFine, and packs take very different shader paths for it.
     */
    public static boolean loaded(String mod) {
        String id = key(mod);
        int colon = id.indexOf(':');
        if (colon >= 0) id = id.substring(colon + 1);
        return id.equals("minecraft") || id.equals("eaglercraft") || id.equals("polytone");
    }
}

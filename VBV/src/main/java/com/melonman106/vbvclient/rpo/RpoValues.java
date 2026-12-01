package com.melonman106.vbvclient.rpo;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The player's choices for one pack: a value for every option of an {@link RpoConfig}, defaults where nothing was chosen.
 * Values are checked on the way in (numbers are held to their range, a choice must be one of the pack's choices, texts
 * are cut at {@link RpoConfig#MAX_TEXT}), so a damaged or out-of-date saved file can never produce a value the pack
 * does not allow.
 *
 * <p>Saved form: {@code {"format":1,"values":{"someCategory.someOption":true}}}, holding only what differs from the default.
 * Plain Java; the browser storage that holds the text is the caller's business.</p>
 */
public final class RpoValues {
    public static final int FORMAT = 1;
    private final RpoConfig config;
    private final Map<String, Object> chosen = new LinkedHashMap<>();

    public RpoValues(RpoConfig config) {
        this.config = config;
    }

    public RpoConfig config() {
        return config;
    }

    /** The current value (Boolean, Double or String) of an option, or null when there is no such option. */
    public Object get(String path) {
        RpoConfig.Entry entry = config.find(path);
        if (entry == null || entry.type() == RpoConfig.Type.CATEGORY) return null;
        Object value = chosen.get(path);
        return value != null ? value : entry.defaultValue();
    }

    public boolean isDefault(String path) {
        RpoConfig.Entry entry = config.find(path);
        return entry == null || !chosen.containsKey(path) || sameAsDefault(entry, chosen.get(path));
    }

    private static boolean sameAsDefault(RpoConfig.Entry entry, Object value) {
        return value.equals(entry.defaultValue());
    }

    /** True when nothing differs from the defaults. */
    public boolean allDefault() {
        for (RpoConfig.Entry entry : config.leaves()) if (!isDefault(entry.path())) return false;
        return true;
    }

    /**
     * Sets an option. The value is turned into what the option holds: a Boolean for a toggle, a Number for a number or
     * slider (clamped, and rounded for whole-number options), a String for a text or a choice (a choice must be one of
     * the pack's). Returns false and changes nothing when the option is unknown or the value does not fit.
     */
    public boolean set(String path, Object value) {
        RpoConfig.Entry entry = config.find(path);
        if (entry == null || value == null) return false;
        Object clean = clean(entry, value);
        if (clean == null) return false;
        if (clean.equals(entry.defaultValue())) chosen.remove(path);
        else chosen.put(path, clean);
        return true;
    }

    /** Puts one option back to its default. */
    public void reset(String path) {
        chosen.remove(path);
    }

    /** Puts every option back to its default. */
    public void resetAll() {
        chosen.clear();
    }

    static Object clean(RpoConfig.Entry entry, Object value) {
        switch (entry.type()) {
            case BOOLEAN:
                return value instanceof Boolean ? value : null;
            case NUMBER:
            case INTEGER: {
                if (!(value instanceof Number)) return null;
                double d = ((Number) value).doubleValue();
                if (Double.isNaN(d) || Double.isInfinite(d)) return null;
                if (entry.type() == RpoConfig.Type.INTEGER) d = Math.rint(d);
                return RpoConfig.clamp(d, entry.min(), entry.max());
            }
            case STRING:
                return value instanceof String ? RpoConfig.limit((String) value) : null;
            case ENUM:
                return value instanceof String && entry.values().contains(value) ? value : null;
            default:
                return null;
        }
    }

    /**
     * A number typed by the player, or null when the text is not one. Only digits, a sign, a point and an exponent are
     * accepted, so Java's own extras ("NaN", "Infinity", "0x10", "1d") never get through.
     */
    public static Double parseNumber(String text) {
        if (text == null) return null;
        String t = text.trim();
        if (t.isEmpty() || t.length() > 30) return null;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '+' || c == 'e' || c == 'E';
            if (!ok) return null;
        }
        try {
            double d = Double.parseDouble(t);
            return Double.isNaN(d) || Double.isInfinite(d) ? null : d;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The next choice of an enum option (wrapping round), or the one before. */
    public String cycle(String path, int direction) {
        RpoConfig.Entry entry = config.find(path);
        if (entry == null || entry.type() != RpoConfig.Type.ENUM) return null;
        List<String> values = entry.values();
        int at = values.indexOf((String) get(path));
        int next = Math.floorMod(at + (direction < 0 ? -1 : 1), values.size());
        set(path, values.get(next));
        return values.get(next);
    }

    // ---- saved form ----

    public String toJson() {
        JsonObject values = new JsonObject();
        for (Map.Entry<String, Object> e : chosen.entrySet()) {
            Object v = e.getValue();
            if (v instanceof Boolean) values.addProperty(e.getKey(), (Boolean) v);
            else if (v instanceof Number) values.addProperty(e.getKey(), (Number) v);
            else values.addProperty(e.getKey(), (String) v);
        }
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT);
        root.add("values", values);
        return root.toString();
    }

    /** Reads saved values; anything unreadable, unknown or out of range is dropped. Never throws. */
    public static RpoValues fromJson(RpoConfig config, String json) {
        RpoValues values = new RpoValues(config);
        if (json == null) return values;
        try {
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonObject()) return values;
            values.readObject(root.getAsJsonObject().get("values"));
        } catch (RuntimeException e) {
            // damaged file: use the defaults
        }
        return values;
    }

    private void readObject(JsonElement element) {
        if (element == null || !element.isJsonObject()) return;
        for (Map.Entry<String, JsonElement> member : element.getAsJsonObject().entrySet()) {
            RpoConfig.Entry entry = config.find(member.getKey());
            if (entry != null) setFromJson(entry, member.getValue());
        }
    }

    private boolean setFromJson(RpoConfig.Entry entry, JsonElement value) {
        if (!value.isJsonPrimitive()) return false;
        JsonPrimitive p = value.getAsJsonPrimitive();
        Object raw = p.isBoolean() ? (Object) p.getAsBoolean() : p.isNumber() ? (Object) p.getAsDouble() : p.getAsString();
        return set(entry.path(), raw);
    }

    // ---- presets ----

    /**
     * Applies a preset: an object shaped like {@code conf} holding only the values it sets. Entries the preset does not
     * mention keep their value. Returns how many of its values were skipped because they match no option or do not fit
     * (the Respackopts docs warn that a typo in a preset is skipped silently; here the caller can say so).
     */
    public int applyPreset(JsonObject preset) {
        int[] skipped = {0};
        applyPreset(preset, "", skipped);
        return skipped[0];
    }

    private void applyPreset(JsonObject object, String prefix, int[] skipped) {
        for (Map.Entry<String, JsonElement> member : object.entrySet()) {
            String path = prefix + member.getKey();
            RpoConfig.Entry entry = config.find(path);
            if (entry == null) {
                skipped[0]++;
            } else if (entry.type() == RpoConfig.Type.CATEGORY) {
                if (member.getValue().isJsonObject()) applyPreset(member.getValue().getAsJsonObject(), path + ".", skipped);
                else skipped[0]++;
            } else if (!setFromJson(entry, member.getValue())) {
                skipped[0]++;
            }
        }
    }

    // ---- what scripts see ----

    /** The options as a tree a script can read: {@code a.b.c} reaches the option at path "a.b.c". */
    public RpoScript.Category tree() {
        return build(config.entries());
    }

    private RpoScript.Category build(List<RpoConfig.Entry> list) {
        RpoScript.Category category = new RpoScript.Category();
        for (RpoConfig.Entry entry : list) {
            if (entry.type() == RpoConfig.Type.CATEGORY) {
                category.put(entry.name(), build(entry.children()));
            } else if (entry.type() == RpoConfig.Type.ENUM) {
                List<String> choices = entry.values();
                int selected = Math.max(0, choices.indexOf((String) get(entry.path())));
                category.put(entry.name(), new RpoScript.EnumOption(choices, selected, selected));
            } else {
                category.put(entry.name(), get(entry.path()));
            }
        }
        return category;
    }

    /** Boolean options become Booleans, numbers Doubles and texts Strings, as the scripts expect. */
    public RpoScript.Env env(final java.util.function.Function<String, String> versionOf, final int[] today, final int[] now) {
        final RpoScript.Category root = tree();
        final String packId = config.id();
        return new RpoScript.Env() {
            @Override
            public Object lookup(String name) {
                Object own = root.get(name);
                if (own != null) return own;
                return name.equals(packId) ? root : null;
            }

            @Override
            public String versionOf(String id) {
                return versionOf == null ? null : versionOf.apply(id);
            }

            @Override
            public int[] today() {
                return today;
            }

            @Override
            public int[] now() {
                return now;
            }
        };
    }
}

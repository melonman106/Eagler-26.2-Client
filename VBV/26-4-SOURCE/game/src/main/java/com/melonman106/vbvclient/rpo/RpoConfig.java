package com.melonman106.vbvclient.rpo;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a pack's {@code respackopts.json5} says: its id, format version, capabilities and the options in {@code conf}.
 *
 * <p>Option kinds (from the Respackopts docs): {@code true}/{@code false} is a toggle, a plain number is a number box, a
 * text is a text box, a list of texts is a choice of one, an object with {@code min}, {@code default} and {@code max} is a
 * slider, an object with {@code type} is an advanced entry ({@code boolean}, {@code string}/{@code text},
 * {@code number}, {@code integer}, {@code enum}; with {@code default}, {@code min}, {@code max}, {@code values} and
 * {@code reloadType}), and any other object is a category holding more entries. Entries that cannot be read are left out
 * and listed in {@link #problems()}; nothing here throws on a bad entry, only on a file that is not a usable
 * description at all.</p>
 */
public final class RpoConfig {
    public static final int MAX_ENTRIES = 500;
    public static final int MAX_DEPTH = 8;
    public static final int MAX_TEXT = 200;
    /** Formats older than this used a different condition language (JSON graphs); they are not supported. */
    public static final int MIN_FORMAT = 8;

    public enum Type { BOOLEAN, NUMBER, INTEGER, STRING, ENUM, CATEGORY }

    public static final class Entry {
        private final String name;
        private final String path;
        private final Type type;
        private final Object defaultValue;
        private final Double min;
        private final Double max;
        private final List<String> values;
        private final boolean reloadsResources;
        private final List<Entry> children;

        Entry(String name, String path, Type type, Object defaultValue, Double min, Double max, List<String> values,
              boolean reloadsResources, List<Entry> children) {
            this.name = name;
            this.path = path;
            this.type = type;
            this.defaultValue = defaultValue;
            this.min = min;
            this.max = max;
            this.values = values;
            this.reloadsResources = reloadsResources;
            this.children = children;
        }

        /** The name as written in the pack, e.g. "alternativePickaxe". */
        public String name() { return name; }

        /** The name with its categories in front, e.g. "someCategory.someOption". */
        public String path() { return path; }

        public Type type() { return type; }

        /** Boolean, Double or String; null for a category. */
        public Object defaultValue() { return defaultValue; }

        public Double min() { return min; }

        public Double max() { return max; }

        /** True when both bounds are given, which is what makes a number a slider. */
        public boolean isSlider() { return min != null && max != null && (type == Type.NUMBER || type == Type.INTEGER); }

        public List<String> values() { return values; }

        /** False only for entries marked {@code reloadType: "Simple"}. */
        public boolean reloadsResources() { return reloadsResources; }

        public List<Entry> children() { return children; }
    }

    private final String id;
    private final int version;
    private final Set<String> capabilities;
    private final List<Entry> entries;
    private final List<String> problems;

    private RpoConfig(String id, int version, Set<String> capabilities, List<Entry> entries, List<String> problems) {
        this.id = id;
        this.version = version;
        this.capabilities = capabilities;
        this.entries = entries;
        this.problems = problems;
    }

    public String id() { return id; }

    public int version() { return version; }

    public Set<String> capabilities() { return capabilities; }

    /** The top-level entries and categories in the order the pack lists them. */
    public List<Entry> entries() { return entries; }

    /** Things in the file that were skipped, in plain words. */
    public List<String> problems() { return problems; }

    public Entry find(String path) {
        return find(entries, path);
    }

    private static Entry find(List<Entry> list, String path) {
        for (Entry entry : list) {
            if (entry.path.equals(path)) return entry;
            if (entry.type == Type.CATEGORY && path.startsWith(entry.path + ".")) {
                Entry found = find(entry.children, path);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** Every entry that holds a value (no categories), in order. */
    public List<Entry> leaves() {
        List<Entry> out = new ArrayList<>();
        collect(entries, out);
        return out;
    }

    private static void collect(List<Entry> list, List<Entry> out) {
        for (Entry entry : list) {
            if (entry.type == Type.CATEGORY) collect(entry.children, out);
            else out.add(entry);
        }
    }

    // ---- reading ----

    /** Reads the root object of a {@code respackopts.json5}. Throws only when there is no usable id or format version. */
    public static RpoConfig parse(JsonObject root) throws Json5.ParseException {
        List<String> problems = new ArrayList<>();
        String id = text(root.get("id"));
        if (id == null || !validId(id)) throw new Json5.ParseException("the pack needs an \"id\" of letters, digits and _ (starting with a letter)", 1);
        JsonElement versionElement = root.get("version");
        if (versionElement == null || !versionElement.isJsonPrimitive() || !versionElement.getAsJsonPrimitive().isNumber()) {
            throw new Json5.ParseException("the pack needs a numeric \"version\" (the Respackopts format version)", 1);
        }
        int version = versionElement.getAsInt();

        Set<String> capabilities = new LinkedHashSet<>();
        JsonElement caps = root.get("capabilities");
        if (caps != null && caps.isJsonArray()) {
            for (JsonElement cap : caps.getAsJsonArray()) {
                String name = text(cap);
                if (name != null && capabilities.size() < 32) capabilities.add(name);
            }
        }

        List<Entry> entries = new ArrayList<>();
        JsonElement conf = root.get("conf");
        if (conf != null) {
            if (conf.isJsonObject()) {
                int[] count = {0};
                readCategory(conf.getAsJsonObject(), "", 1, entries, problems, count);
            } else {
                problems.add("\"conf\" must be an object, so the pack has no options");
            }
        }
        return new RpoConfig(id, version, Collections.unmodifiableSet(capabilities), Collections.unmodifiableList(entries), Collections.unmodifiableList(problems));
    }

    static boolean validId(String id) {
        if (id.isEmpty() || id.length() > 64 || !Character.isLetter(id.charAt(0))) return false;
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            if (!(c == '_' || (c < 128 && Character.isLetterOrDigit(c)))) return false;
        }
        return true;
    }

    static boolean validName(String name) {
        if (name.isEmpty() || name.length() > 64) return false;
        char first = name.charAt(0);
        if (!(first == '_' || (first < 128 && Character.isLetter(first)))) return false;
        for (int i = 1; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!(c == '_' || (c < 128 && Character.isLetterOrDigit(c)))) return false;
        }
        return true;
    }

    private static String text(JsonElement e) {
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() ? e.getAsString() : null;
    }

    private static void readCategory(JsonObject object, String prefix, int depth, List<Entry> out, List<String> problems, int[] count) {
        for (Map.Entry<String, JsonElement> member : object.entrySet()) {
            String name = member.getKey();
            String path = prefix + name;
            if (!validName(name)) {
                problems.add("'" + path + "' is skipped: names are letters, digits and _ and cannot start with a digit");
                continue;
            }
            if (count[0] >= MAX_ENTRIES) {
                problems.add("'" + path + "' and the entries after it are skipped: at most " + MAX_ENTRIES + " entries are read");
                return;
            }
            Entry entry = readEntry(name, path, member.getValue(), depth, problems, count);
            if (entry != null) {
                count[0]++;
                out.add(entry);
            }
        }
    }

    private static Entry readEntry(String name, String path, JsonElement value, int depth, List<String> problems, int[] count) {
        if (value.isJsonPrimitive()) {
            JsonPrimitive p = value.getAsJsonPrimitive();
            if (p.isBoolean()) return leaf(name, path, Type.BOOLEAN, p.getAsBoolean(), null, null, null, true);
            if (p.isNumber()) return leaf(name, path, Type.NUMBER, p.getAsDouble(), null, null, null, true);
            return leaf(name, path, Type.STRING, limit(p.getAsString()), null, null, null, true);
        }
        if (value.isJsonArray()) {
            List<String> values = enumValues(value.getAsJsonArray());
            if (values == null) {
                problems.add("'" + path + "' is skipped: a list of choices must hold different, non-empty texts");
                return null;
            }
            return leaf(name, path, Type.ENUM, values.get(0), null, null, values, true);
        }
        if (!value.isJsonObject()) {
            problems.add("'" + path + "' is skipped: it is not a toggle, number, text, list or category");
            return null;
        }
        JsonObject object = value.getAsJsonObject();
        if (object.has("type")) return advanced(name, path, object, problems);
        if (looksLikeSlider(object)) return slider(name, path, object, problems);
        if (depth >= MAX_DEPTH) {
            problems.add("'" + path + "' is skipped: categories are nested too deeply");
            return null;
        }
        List<Entry> children = new ArrayList<>();
        readCategory(object, path + ".", depth + 1, children, problems, count);
        return new Entry(name, path, Type.CATEGORY, null, null, null, null, true, Collections.unmodifiableList(children));
    }

    private static boolean looksLikeSlider(JsonObject object) {
        if (!object.has("default") || !isNumber(object.get("default"))) return false;
        for (String key : object.keySet()) {
            if (!key.equals("min") && !key.equals("default") && !key.equals("max")) return false;
        }
        return true;
    }

    private static boolean isNumber(JsonElement e) {
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber();
    }

    private static Entry slider(String name, String path, JsonObject object, List<String> problems) {
        Double min = isNumber(object.get("min")) ? object.get("min").getAsDouble() : null;
        Double max = isNumber(object.get("max")) ? object.get("max").getAsDouble() : null;
        double def = object.get("default").getAsDouble();
        if (min != null && max != null && min > max) {
            problems.add("'" + path + "' is skipped: its minimum is above its maximum");
            return null;
        }
        boolean whole = isWhole(def) && (min == null || isWhole(min)) && (max == null || isWhole(max));
        return leaf(name, path, whole ? Type.INTEGER : Type.NUMBER, clamp(def, min, max), min, max, null, true);
    }

    private static boolean isWhole(double d) {
        return d == Math.rint(d);
    }

    private static Entry advanced(String name, String path, JsonObject object, List<String> problems) {
        String kind = text(object.get("type"));
        if (kind == null) {
            problems.add("'" + path + "' is skipped: \"type\" must be text");
            return null;
        }
        boolean reload = true;
        String reloadType = text(object.get("reloadType"));
        if (reloadType != null && reloadType.equalsIgnoreCase("Simple")) reload = false;
        JsonElement def = object.get("default");
        Double min = isNumber(object.get("min")) ? object.get("min").getAsDouble() : null;
        Double max = isNumber(object.get("max")) ? object.get("max").getAsDouble() : null;
        switch (kind.toLowerCase(java.util.Locale.ROOT)) {
            case "boolean": {
                boolean value = def != null && def.isJsonPrimitive() && def.getAsJsonPrimitive().isBoolean() && def.getAsBoolean();
                return leaf(name, path, Type.BOOLEAN, value, null, null, null, reload);
            }
            case "string":
            case "text": {
                String value = text(def);
                return leaf(name, path, Type.STRING, value == null ? "" : limit(value), null, null, null, reload);
            }
            case "number":
            case "integer": {
                boolean integer = kind.equalsIgnoreCase("integer");
                if (min != null && max != null && min > max) {
                    problems.add("'" + path + "' is skipped: its minimum is above its maximum");
                    return null;
                }
                double value = isNumber(def) ? def.getAsDouble() : (min != null ? min : 0);
                if (integer) {
                    value = Math.rint(value);
                    if (min != null) min = Math.ceil(min);
                    if (max != null) max = Math.floor(max);
                }
                return leaf(name, path, integer ? Type.INTEGER : Type.NUMBER, clamp(value, min, max), min, max, null, reload);
            }
            case "enum": {
                JsonElement values = object.get("values");
                List<String> list = values != null && values.isJsonArray() ? enumValues(values.getAsJsonArray()) : null;
                if (list == null) {
                    problems.add("'" + path + "' is skipped: an enum needs \"values\", a list of different, non-empty texts");
                    return null;
                }
                String chosen = text(def);
                return leaf(name, path, Type.ENUM, chosen != null && list.contains(chosen) ? chosen : list.get(0), null, null, list, reload);
            }
            default:
                problems.add("'" + path + "' is skipped: the type '" + kind + "' is not supported");
                return null;
        }
    }

    private static List<String> enumValues(JsonArray array) {
        List<String> values = new ArrayList<>();
        if (array.size() == 0 || array.size() > 64) return null;
        for (JsonElement e : array) {
            String value = text(e);
            if (value == null || value.isEmpty() || value.length() > 64 || values.contains(value)) return null;
            values.add(value);
        }
        return Collections.unmodifiableList(values);
    }

    private static Entry leaf(String name, String path, Type type, Object def, Double min, Double max, List<String> values, boolean reload) {
        return new Entry(name, path, type, def, min, max, values, reload, null);
    }

    static double clamp(double value, Double min, Double max) {
        if (min != null && value < min) value = min;
        if (max != null && value > max) value = max;
        return value;
    }

    static String limit(String text) {
        return text.length() <= MAX_TEXT ? text : text.substring(0, MAX_TEXT);
    }
}

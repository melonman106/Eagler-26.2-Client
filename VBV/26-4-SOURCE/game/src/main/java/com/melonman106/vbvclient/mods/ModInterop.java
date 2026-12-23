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
 * A mod's optional {@code interop.json}: how two imported mods talk to each other without either of them running code.
 *
 * <pre>{@code
 * { "provide": { "tags":   { "gems": ["ruby", "ruby_shard"] },
 *                "values": { "gem_power": 4, "greeting": "hello", "hard_mode": true } },
 *   "listen":  [ { "channel": "gem_used", "do": [ { "message": "{value} hums." } ] } ],
 *   "send":    [ { "on": "item_use", "target": "ruby", "channel": "gem_used", "value": "ruby" } ] }
 * }</pre>
 *
 * <p>Three kinds of interaction, all of them declarative:</p>
 * <ul>
 *   <li><b>Tags.</b> {@code provide.tags} adds members to {@code #vbvinterop:<name>}, so several mods can contribute to
 *       one group ({@code #vbvinterop:gems}) and any mod's event, condition or entity rule can name it.</li>
 *   <li><b>Values.</b> {@code provide.values} publishes a number, text or flag under {@code <mod>:<key>}; another mod can
 *       read it in an event condition ({@code if.value}) or write it with the {@code set_value} / {@code add_value}
 *       actions. A mod may only write its own values.</li>
 *   <li><b>Channels.</b> {@code send} attaches a channel to an ordinary event rule; {@code listen} runs its actions when
 *       that channel fires. A channel can also be raised by a server (see {@link ModServerMessages}).</li>
 * </ul>
 *
 * <p>Listening and sending are sugar over {@code events.json}: they become ordinary event bindings (on
 * {@code interop_message}), so they get cooldowns, conditions, the per-tick budget and the commands switch for free.
 * A mod that needs another mod should name it in {@code info.json} {@code requires}, which already blocks it when the
 * other mod is missing.</p>
 *
 * <p>No game classes are used here, so a plain-JVM test can read the file.</p>
 */
public final class ModInterop {
    public static final int MAX_TAGS = 32;
    public static final int MAX_MEMBERS = 256;
    public static final int MAX_VALUES = 64;
    public static final int MAX_LISTEN = 32;
    public static final int MAX_SEND = 32;
    public static final String SELF = "self";

    private static final Pattern NAME = Pattern.compile("[a-z0-9_]{1,48}");
    private static final Pattern CHANNEL = Pattern.compile("[a-z0-9_./:-]{1,64}");
    private static final Pattern LOCATION = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");
    private static final Set<String> KNOWN = Set.of("provide", "listen", "send");

    /** A mod's number, text or flag, addressed as {@code <mod>:<key>}. */
    public record Value(String key, String modId, double number, String text, boolean flag, char type) {
        public boolean isNumber() { return type == 'n'; }
        public boolean isText() { return type == 't'; }
        public boolean isFlag() { return type == 'b'; }

        /** The value as text, for a message. */
        public String asText() {
            if (isText()) return text;
            if (isFlag()) return flag ? "true" : "false";
            return number == Math.rint(number) ? Long.toString((long) number) : Double.toString(number);
        }
    }

    /** One member a mod adds to a {@code #vbvinterop:<tag>}. */
    public record Contribution(String kind, String tag, String member) {}

    /** Everything a mod's interop.json says. */
    public record Def(List<Contribution> contributions, List<Value> values, List<ModEvents.Binding> bindings) {}

    public record Result(Def interop, List<String> problems, List<String> warnings) {}

    private ModInterop() {}

    public static Result parse(String modId, String json) {
        List<String> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<Contribution> contributions = new ArrayList<>();
        List<Value> values = new ArrayList<>();
        List<ModEvents.Binding> bindings = new ArrayList<>();
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                problems.add("interop.json must be a JSON object ({ ... }).");
                return new Result(new Def(contributions, values, bindings), problems, warnings);
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException ex) {
            problems.add("interop.json is not valid JSON: " + firstLine(ex.getMessage()));
            return new Result(new Def(contributions, values, bindings), problems, warnings);
        }
        for (String key : root.keySet()) {
            if (!KNOWN.contains(key)) warnings.add("interop.json: unknown field \"" + key + "\" is ignored.");
        }

        JsonElement provide = root.get("provide");
        if (provide != null && !provide.isJsonNull()) {
            if (!provide.isJsonObject()) {
                problems.add("interop.json: \"provide\" must be an object.");
            } else {
                JsonObject object = provide.getAsJsonObject();
                for (String key : object.keySet()) {
                    if (!key.equals("tags") && !key.equals("values")) warnings.add("interop.json provide: unknown field \"" + key + "\" is ignored.");
                }
                tags(modId, object.get("tags"), contributions, problems, warnings);
                values(modId, object.get("values"), values, problems, warnings);
            }
        }

        // Listening and sending are ordinary event rules on interop_message, so they inherit every event feature.
        JsonArray listen = rules("listen", root.get("listen"), "interop_message", modId, problems, warnings);
        JsonArray send = rules("send", root.get("send"), null, modId, problems, warnings);
        for (JsonElement entry : listen) {
            ModEvents.Result parsed = ModEvents.parse(modId, wrap(entry));
            problems.addAll(parsed.problems());
            warnings.addAll(parsed.warnings());
            for (ModEvents.Binding binding : parsed.bindings()) bindings.add(binding);
        }
        for (JsonElement entry : send) {
            ModEvents.Result parsed = ModEvents.parse(modId, wrap(entry));
            problems.addAll(parsed.problems());
            warnings.addAll(parsed.warnings());
            for (ModEvents.Binding binding : parsed.bindings()) bindings.add(binding);
        }
        return new Result(new Def(Collections.unmodifiableList(contributions), Collections.unmodifiableList(values),
            Collections.unmodifiableList(bindings)), problems, warnings);
    }

    // ---- provide.tags ----

    private static void tags(String modId, JsonElement element, List<Contribution> out, List<String> problems, List<String> warnings) {
        if (element == null || element.isJsonNull()) return;
        if (!element.isJsonObject()) {
            problems.add("interop.json: provide.tags must be an object of tag name to a list of ids.");
            return;
        }
        JsonObject tags = element.getAsJsonObject();
        if (tags.size() > MAX_TAGS) {
            problems.add("interop.json provides " + tags.size() + " tags; the limit is " + MAX_TAGS + ".");
            return;
        }
        for (Map.Entry<String, JsonElement> entry : tags.entrySet()) {
            String tag = entry.getKey().trim().toLowerCase(Locale.ROOT);
            if (!NAME.matcher(tag).matches()) {
                problems.add("interop.json tag \"" + entry.getKey() + "\" must be 1-48 characters of lowercase letters, digits and _.");
                continue;
            }
            String full = ModTags.INTEROP_NAMESPACE + ":" + tag;
            if (!entry.getValue().isJsonArray()) {
                problems.add("interop.json tag \"" + tag + "\" must be a list of ids.");
                continue;
            }
            JsonArray list = entry.getValue().getAsJsonArray();
            if (list.isEmpty() || list.size() > MAX_MEMBERS) {
                problems.add("interop.json tag \"" + tag + "\" must list 1-" + MAX_MEMBERS + " ids.");
                continue;
            }
            for (JsonElement member : list) {
                String id = member.isJsonPrimitive() && member.getAsJsonPrimitive().isString() ? member.getAsString().trim().toLowerCase(Locale.ROOT) : null;
                if (id == null || !LOCATION.matcher(id).matches()) {
                    problems.add("interop.json tag \"" + tag + "\": " + member + " is not an id such as ruby or minecraft:diamond.");
                    continue;
                }
                out.add(new Contribution("items", full, id.contains(":") ? id : modId + ":" + id));
            }
        }
    }

    // ---- provide.values ----

    private static void values(String modId, JsonElement element, List<Value> out, List<String> problems, List<String> warnings) {
        if (element == null || element.isJsonNull()) return;
        if (!element.isJsonObject()) {
            problems.add("interop.json: provide.values must be an object of a name to a number, text or true/false.");
            return;
        }
        JsonObject values = element.getAsJsonObject();
        if (values.size() > MAX_VALUES) {
            problems.add("interop.json provides " + values.size() + " values; the limit is " + MAX_VALUES + ".");
            return;
        }
        for (Map.Entry<String, JsonElement> entry : values.entrySet()) {
            String name = entry.getKey().trim().toLowerCase(Locale.ROOT);
            if (!NAME.matcher(name).matches()) {
                problems.add("interop.json value \"" + entry.getKey() + "\" must be 1-48 characters of lowercase letters, digits and _.");
                continue;
            }
            JsonElement value = entry.getValue();
            String key = modId + ":" + name;
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
                double number = value.getAsDouble();
                if (Double.isNaN(number) || Double.isInfinite(number) || Math.abs(number) > 1.0E9) {
                    problems.add("interop.json value \"" + name + "\" must be a number between -1000000000 and 1000000000.");
                    continue;
                }
                out.add(new Value(key, modId, number, null, false, 'n'));
            } else if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()) {
                out.add(new Value(key, modId, 0, null, value.getAsBoolean(), 'b'));
            } else if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                String text = value.getAsString();
                if (text.length() > 128) {
                    warnings.add("interop.json value \"" + name + "\" was shortened to 128 characters.");
                    text = text.substring(0, 128);
                }
                out.add(new Value(key, modId, 0, text, false, 't'));
            } else {
                problems.add("interop.json value \"" + name + "\" must be a number, text or true/false.");
            }
        }
    }

    // ---- listen / send ----

    /**
     * Turns {@code listen} entries into event rules on {@code interop_message}, and {@code send} entries into rules for
     * their own event with one {@code interop} action. Returns the rules as a JSON list.
     */
    private static JsonArray rules(String field, JsonElement element, String fixedEvent, String modId,
                                   List<String> problems, List<String> warnings) {
        JsonArray out = new JsonArray();
        if (element == null || element.isJsonNull()) return out;
        if (!element.isJsonArray()) {
            problems.add("interop.json: \"" + field + "\" must be a list.");
            return out;
        }
        JsonArray list = element.getAsJsonArray();
        int limit = Math.max(MAX_LISTEN, MAX_SEND);
        if (list.size() > limit) {
            problems.add("interop.json lists " + list.size() + " " + field + " entries; the limit is " + limit + ".");
            return out;
        }
        for (int index = 0; index < list.size(); index++) {
            String where = "interop.json " + field + " entry " + (index + 1);
            JsonElement entry = list.get(index);
            if (!entry.isJsonObject()) {
                problems.add(where + " must be an object ({ ... }).");
                continue;
            }
            JsonObject object = entry.getAsJsonObject();
            JsonObject rule = new JsonObject();
            if (fixedEvent != null) {
                if (object.has("on")) warnings.add(where + ": \"on\" is ignored; a listener always reacts to its channel.");
                if (object.has("target") && object.has("channel")) warnings.add(where + ": use one of \"target\" and \"channel\" for the channel.");
                String channel = plainText(object, "target");
                if (channel == null) channel = plainText(object, "channel");
                if (channel == null) {
                    problems.add(where + ": needs \"target\" (the channel to listen to).");
                    continue;
                }
                if (!CHANNEL.matcher(channel.trim().toLowerCase(Locale.ROOT)).matches()) {
                    problems.add(where + ": the channel must be 1-64 characters of lowercase letters, digits, _ . - / or :.");
                    continue;
                }
                rule.addProperty("on", fixedEvent);
                rule.addProperty("target", channel.trim().toLowerCase(Locale.ROOT));
                for (String key : new String[] {"cooldown", "if", "do"}) {
                    if (object.has(key)) rule.add(key, object.get(key));
                }
                if (!rule.has("do")) {
                    problems.add(where + ": needs a \"do\" list of actions.");
                    continue;
                }
                out.add(rule);
                continue;
            }

            String on = text(object, "on", where, problems);
            String channel = text(object, "channel", where, problems);
            if (on == null || channel == null) {
                if (on == null) problems.add(where + ": needs \"on\" (the event that sends).");
                if (channel == null) problems.add(where + ": needs \"channel\" (the channel to send).");
                continue;
            }
            if (!CHANNEL.matcher(channel.trim().toLowerCase(Locale.ROOT)).matches()) {
                problems.add(where + ": the channel must be 1-64 characters of lowercase letters, digits, _ . - / or :.");
                continue;
            }
            rule.addProperty("on", on.trim());
            if (object.has("target")) rule.add("target", object.get("target"));
            if (object.has("if")) rule.add("if", object.get("if"));
            if (object.has("cooldown")) rule.add("cooldown", object.get("cooldown"));
            JsonObject action = new JsonObject();
            action.addProperty("interop", channel.trim().toLowerCase(Locale.ROOT));
            if (object.has("value")) action.add("value", object.get("value"));
            JsonArray actions = new JsonArray();
            actions.add(action);
            rule.add("do", actions);
            out.add(rule);
        }
        return out;
    }

    private static String wrap(JsonElement rule) {
        JsonObject root = new JsonObject();
        JsonArray list = new JsonArray();
        list.add(rule);
        root.add("events", list);
        return root.toString();
    }

    /** Text, or null when absent, without reporting anything (a channel may be given as target or channel). */
    private static String plainText(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return null;
        return element.getAsString().trim();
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
        return element.getAsString().trim();
    }

    /** The values every loaded mod provides, by full key ({@code ruby_tools:gem_power}). */
    public static final class Values {
        private final Map<String, Value> values = new LinkedHashMap<>();

        public void putAll(Value value) {
            values.put(value.key().toLowerCase(Locale.ROOT), value);
        }

        public Value get(String key) {
            return key == null ? null : values.get(key.toLowerCase(Locale.ROOT));
        }

        public double number(String key, double fallback) {
            Value value = get(key);
            if (value == null || !value.isNumber()) return fallback;
            return value.number();
        }

        public Map<String, Value> all() {
            return Collections.unmodifiableMap(values);
        }

        public void clear() {
            values.clear();
        }

        public int size() {
            return values.size();
        }
    }

    /** True when a mod may write the value key: only its own ({@code <its id>:...}). */
    public static boolean owns(String modId, String key) {
        if (modId == null || key == null) return false;
        String id = key.trim().toLowerCase(Locale.ROOT);
        if (id.startsWith(SELF + ":")) return true;
        return id.startsWith(modId + ":");
    }

    /** Resolves {@code self:key} to the mod's own full key. */
    public static String resolve(String modId, String key) {
        if (key == null) return null;
        String id = key.trim().toLowerCase(Locale.ROOT);
        return id.startsWith(SELF + ":") ? modId + ":" + id.substring(SELF.length() + 1) : id;
    }

    private static String firstLine(String message) {
        if (message == null) return "unreadable";
        int end = message.indexOf('\n');
        String line = end >= 0 ? message.substring(0, end) : message;
        return line.length() > 160 ? line.substring(0, 160) + "..." : line;
    }
}

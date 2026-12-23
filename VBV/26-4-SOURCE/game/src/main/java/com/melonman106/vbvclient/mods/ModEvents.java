package com.melonman106.vbvclient.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Event bindings read from a mod's {@code events.json}: "when this happens to this thing, if these conditions hold, do
 * these actions". The file is plain data; the client owns the code that performs the actions (see
 * {@link EventDispatcher}). No game classes are used, so the file is parsed by the same plain-JVM checks as the rest of
 * the importer.
 *
 * <p>A file that is not valid JSON, or lists far too much, rejects the mod like the other mod files. A single bad entry
 * is dropped with a message and the rest of the mod still loads.</p>
 */
public final class ModEvents {
    private ModEvents() {}

    public static final int MAX_BINDINGS = 256;
    public static final int MAX_ACTIONS = 8;
    public static final int MAX_MESSAGE = 256;
    public static final int MAX_COOLDOWN = 20 * 60 * 60;
    public static final int MIN_INTERVAL = 10;
    public static final int DEFAULT_INTERVAL = 20;

    private static final Pattern LOCATION = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");

    /** What an event's {@code target} names. A channel is the target of {@code interop_message}. */
    public enum Subject { ITEM, BLOCK, MOB, NONE, CHANNEL }

    public enum Event {
        ITEM_USE("item_use", Subject.ITEM), ITEM_USE_ON_BLOCK("item_use_on_block", Subject.ITEM),
        ITEM_HIT_ENTITY("item_hit_entity", Subject.ITEM), ITEM_FINISH_USING("item_finish_using", Subject.ITEM),
        ITEM_HOLD_TICK("item_hold_tick", Subject.ITEM),
        BLOCK_BREAK("block_break", Subject.BLOCK), BLOCK_PLACE("block_place", Subject.BLOCK),
        BLOCK_USE("block_use", Subject.BLOCK), BLOCK_STEP_ON("block_step_on", Subject.BLOCK),
        BLOCK_RANDOM_TICK("block_random_tick", Subject.BLOCK),
        MOB_SPAWN("mob_spawn", Subject.MOB), MOB_DEATH("mob_death", Subject.MOB), MOB_HURT("mob_hurt", Subject.MOB),
        MOB_ATTACK("mob_attack", Subject.MOB), MOB_TICK("mob_tick", Subject.MOB),
        PROJECTILE_LAUNCH("projectile_launch", Subject.NONE), PROJECTILE_HIT("projectile_hit", Subject.NONE),
        PLAYER_JOIN("player_join", Subject.NONE),
        /** Raised by another imported mod's interop channel, or by a server on {@code vbvclient:mod_data}. */
        INTEROP_MESSAGE("interop_message", Subject.CHANNEL);

        public final String id;
        public final Subject subject;

        Event(String id, Subject subject) {
            this.id = id;
            this.subject = subject;
        }

        /** True for the events the game raises every tick; a binding's {@code interval} spaces them out. */
        public boolean ticking() { return this == ITEM_HOLD_TICK || this == MOB_TICK; }

        public static Event find(String id) {
            if (id == null) return null;
            for (Event event : values()) if (event.id.equals(id)) return event;
            return null;
        }

        public static String names() {
            List<String> names = new ArrayList<>();
            for (Event event : values()) names.add(event.id);
            return String.join(", ", names);
        }
    }

    /** A comparison against an interop value published by any mod ({@code ruby_tools:gem_power}). */
    public record ValueTest(String key, Double atLeast, Double atMost, String equalsText, Boolean isTrue) {}

    /**
     * The conditions that need more than a number or an id. All of them are optional; a null (or empty list) is not
     * checked. {@code extra.entityType} and {@code extra.blockBelow} hold ids or {@code #tag}s.
     */
    public record Extra(Integer lightMax, String blockBelow, Boolean offhand, Boolean inWater, Boolean onGround,
                        List<String> entityType, String hasEffect, ValueTest value) {
        public static final Extra NONE = new Extra(null, null, null, null, null, List.of(), null, null);
    }

    /** All conditions in an {@code if} block must hold. A field left out is not checked. */
    public record Condition(double chance, Boolean sneaking, List<String> dimensions, List<String> biomes, String time,
                            String weather, Integer yMin, Integer yMax, String holding, double healthBelow, Extra extra) {
        public static final Condition NONE = new Condition(1.0, null, List.of(), List.of(), null, null, null, null, null, -1,
            Extra.NONE);
    }

    public enum Kind { COMMAND, EFFECT, GIVE, MESSAGE, SOUND, PARTICLE, DAMAGE_ITEM, CONSUME_ITEM, DAMAGE, VELOCITY,
        HEAL, FEED, CLEAR_EFFECTS, IGNITE, XP, TITLE, COOLDOWN, SET_VALUE, ADD_VALUE, INTEROP }

    /**
     * One thing to do. Which fields mean what depends on {@code kind}: COMMAND {@code text}; EFFECT {@code id},
     * {@code duration}, {@code amplifier}, {@code to}; GIVE {@code id}, {@code amount}; MESSAGE {@code text},
     * {@code flag} (action bar); SOUND {@code id}, {@code volume}, {@code pitch}; PARTICLE {@code id}, {@code amount}
     * (how many), {@code volume} (spread); DAMAGE_ITEM / CONSUME_ITEM {@code amount}; DAMAGE {@code volume} (the damage)
     * and {@code flag} (when true, a fraction of the triggering hit instead of a flat amount); HEAL {@code volume} (hearts)
     * and {@code to}; FEED {@code amount}; CLEAR_EFFECTS {@code id} (or null for every effect) and {@code flag};
     * IGNITE {@code amount} (seconds) and {@code to}; XP {@code amount}; TITLE {@code text} and {@code id} (subtitle);
     * COOLDOWN {@code amount} (ticks); SET_VALUE / ADD_VALUE {@code id} (the key) and {@code volume};
     * INTEROP {@code id} (the channel) and {@code text} (an optional value).
     */
    public record Action(Kind kind, String text, String id, int amount, int duration, int amplifier, float volume,
                         float pitch, boolean flag, String to) {}

    /**
     * One rule. {@code target} is a full id, a {@code #tag}, or null for events with no target; {@code index} is the
     * entry's position in the file, which stays stable so cooldowns can be keyed by it.
     */
    public record Binding(String modId, int index, Event event, String target, int cooldown, int interval,
                          Condition condition, List<Action> actions) {
        public boolean targetIsTag() { return target != null && target.startsWith("#"); }

        /** The same rule with another index, used when interop rules are merged into the mod's event list. */
        public Binding withIndex(int newIndex) {
            return new Binding(modId, newIndex, event, target, cooldown, interval, condition, actions);
        }

        public int commandCount() {
            int count = 0;
            for (Action action : actions) if (action.kind() == Kind.COMMAND) count++;
            return count;
        }
    }

    public record Result(List<Binding> bindings, List<String> problems, List<String> warnings) {}

    /**
     * True when a mod block needs random ticks so its block_random_tick rules can fire. A rule aimed at a #tag counts
     * for every block of the mod, because tags are not loaded yet when blocks are registered.
     */
    public static boolean wantsRandomTicks(List<Binding> bindings, String fullBlockId) {
        for (Binding binding : bindings) {
            if (binding.event() != Event.BLOCK_RANDOM_TICK) continue;
            if (binding.targetIsTag() || fullBlockId.equals(binding.target())) return true;
        }
        return false;
    }

    /** How many command actions the bindings hold. */
    public static int commandCount(List<Binding> bindings) {
        int count = 0;
        for (Binding binding : bindings) count += binding.commandCount();
        return count;
    }

    /** The distinct command texts in the bindings, sorted: what an "Allow commands" switch is tied to. */
    public static List<String> commandTexts(List<Binding> bindings) {
        Set<String> texts = new TreeSet<>();
        for (Binding binding : bindings) {
            for (Action action : binding.actions()) if (action.kind() == Kind.COMMAND) texts.add(action.text());
        }
        return new ArrayList<>(texts);
    }

    public static Result parse(String modId, String json) {
        List<String> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<Binding> bindings = new ArrayList<>();
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                problems.add("events.json must be a JSON object ({ ... }).");
                return new Result(bindings, problems, warnings);
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException ex) {
            problems.add("events.json is not valid JSON: " + firstLine(ex.getMessage()));
            return new Result(bindings, problems, warnings);
        }
        for (String key : root.keySet()) {
            if (!key.equals("events")) warnings.add("events.json: unknown field \"" + key + "\" is ignored.");
        }
        JsonElement list = root.get("events");
        if (list == null || list.isJsonNull()) return new Result(bindings, problems, warnings);
        if (!list.isJsonArray()) {
            problems.add("events.json: \"events\" must be a list.");
            return new Result(bindings, problems, warnings);
        }
        JsonArray array = list.getAsJsonArray();
        if (array.size() > MAX_BINDINGS) {
            problems.add("events.json lists " + array.size() + " events; the limit is " + MAX_BINDINGS + ".");
            return new Result(bindings, problems, warnings);
        }
        for (int index = 0; index < array.size(); index++) {
            String where = "events.json entry " + (index + 1);
            if (!array.get(index).isJsonObject()) {
                warnings.add(where + " must be an object ({ ... }); it was dropped.");
                continue;
            }
            Binding binding = binding(modId, index, where, array.get(index).getAsJsonObject(), warnings);
            if (binding != null) bindings.add(binding);
        }
        return new Result(bindings, problems, warnings);
    }

    // ---- one entry ----

    private static Binding binding(String modId, int index, String where, JsonObject object, List<String> warnings) {
        Event event = Event.find(string(object, "on"));
        if (event == null) {
            warnings.add(where + ": \"on\" must be one of " + Event.names() + "; the entry was dropped.");
            return null;
        }
        where = where + " (" + event.id + ")";
        for (String key : object.keySet()) {
            if (!Set.of("on", "target", "cooldown", "interval", "if", "do").contains(key)) {
                warnings.add(where + ": unknown field \"" + key + "\" is ignored.");
            }
        }

        String target = null;
        if (event.subject == Subject.NONE) {
            if (object.has("target")) warnings.add(where + ": this event has no target, so \"target\" is ignored.");
        } else if (event.subject == Subject.CHANNEL) {
            String channel = string(object, "target");
            if (channel == null || !channel.trim().toLowerCase(java.util.Locale.ROOT).matches("[a-z0-9_./:-]{1,64}")) {
                warnings.add(where + ": \"target\" must be the channel to listen to (1-64 characters: lowercase letters, digits, _ . - / :); the entry was dropped.");
                return null;
            }
            target = channel.trim().toLowerCase(java.util.Locale.ROOT);
        } else {
            target = qualify(location(string(object, "target"), true), modId);
            if (target == null) {
                warnings.add(where + ": \"target\" must be an id such as namespace:name or a #tag; the entry was dropped.");
                return null;
            }
        }

        Integer cooldown = whole(object, "cooldown", 0, MAX_COOLDOWN);
        if (object.has("cooldown") && cooldown == null) {
            warnings.add(where + ": \"cooldown\" must be a whole number of ticks from 0 to " + MAX_COOLDOWN + "; the entry was dropped.");
            return null;
        }
        Integer interval = whole(object, "interval", MIN_INTERVAL, MAX_COOLDOWN);
        if (object.has("interval")) {
            if (!event.ticking()) {
                warnings.add(where + ": \"interval\" only applies to item_hold_tick and mob_tick, so it is ignored.");
                interval = null;
            } else if (interval == null) {
                warnings.add(where + ": \"interval\" must be a whole number of ticks from " + MIN_INTERVAL + " to " + MAX_COOLDOWN + "; the entry was dropped.");
                return null;
            }
        }

        Condition condition = Condition.NONE;
        if (object.has("if")) {
            condition = condition(modId, where, object.get("if"), warnings);
            if (condition == null) return null;
        }

        List<Action> actions = new ArrayList<>();
        JsonElement todo = object.get("do");
        if (todo == null || !todo.isJsonArray() || todo.getAsJsonArray().isEmpty()) {
            warnings.add(where + ": \"do\" must be a list of at least one action; the entry was dropped.");
            return null;
        }
        JsonArray list = todo.getAsJsonArray();
        if (list.size() > MAX_ACTIONS) {
            warnings.add(where + ": \"do\" lists " + list.size() + " actions; the limit is " + MAX_ACTIONS + "; the entry was dropped.");
            return null;
        }
        for (int i = 0; i < list.size(); i++) {
            Action action = action(modId, where + " action " + (i + 1), list.get(i), warnings);
            if (action != null) actions.add(action);
        }
        if (actions.isEmpty()) {
            warnings.add(where + ": none of its actions could be used; the entry was dropped.");
            return null;
        }
        return new Binding(modId, index, event, target, cooldown == null ? 0 : cooldown,
            interval == null ? DEFAULT_INTERVAL : interval, condition, Collections.unmodifiableList(actions));
    }

    // ---- conditions ----

    /** The parsed condition, or null when it is not usable (the whole entry is then dropped rather than fire too often). */
    private static Condition condition(String modId, String where, JsonElement element, List<String> warnings) {
        if (!element.isJsonObject()) {
            warnings.add(where + ": \"if\" must be an object ({ ... }); the entry was dropped.");
            return null;
        }
        JsonObject object = element.getAsJsonObject();
        Set<String> known = Set.of("chance", "sneaking", "dimension", "biome", "time", "weather", "y_min", "y_max", "holding",
            "health_below", "light_max", "block_below", "offhand", "in_water", "on_ground", "entity_type", "has_effect", "value");
        for (String key : object.keySet()) {
            if (!known.contains(key)) {
                warnings.add(where + ": unknown condition \"" + key + "\"; the entry was dropped so it cannot fire more often than intended.");
                return null;
            }
        }
        double chance = 1.0;
        if (object.has("chance")) {
            Double value = number(object, "chance", 0, 1);
            if (value == null) return bad(where, "chance", "a number from 0 to 1", warnings);
            chance = value;
        }
        Boolean sneaking = null;
        if (object.has("sneaking")) {
            JsonElement value = object.get("sneaking");
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) return bad(where, "sneaking", "true or false", warnings);
            sneaking = value.getAsBoolean();
        }
        List<String> dimensions = locations(object, "dimension", false, "minecraft");
        if (dimensions == null) return bad(where, "dimension", "an id or a list of ids", warnings);
        List<String> biomes = locations(object, "biome", true, "minecraft");
        if (biomes == null) return bad(where, "biome", "an id, a #tag, or a list of them", warnings);
        String time = null;
        if (object.has("time")) {
            time = string(object, "time");
            if (!"day".equals(time) && !"night".equals(time)) return bad(where, "time", "\"day\" or \"night\"", warnings);
        }
        String weather = null;
        if (object.has("weather")) {
            weather = string(object, "weather");
            if (!"clear".equals(weather) && !"rain".equals(weather) && !"thunder".equals(weather)) {
                return bad(where, "weather", "\"clear\", \"rain\" or \"thunder\"", warnings);
            }
        }
        Integer yMin = null;
        if (object.has("y_min") && (yMin = whole(object, "y_min", -2048, 2048)) == null) return bad(where, "y_min", "a whole number from -2048 to 2048", warnings);
        Integer yMax = null;
        if (object.has("y_max") && (yMax = whole(object, "y_max", -2048, 2048)) == null) return bad(where, "y_max", "a whole number from -2048 to 2048", warnings);
        String holding = null;
        if (object.has("holding")) {
            holding = qualify(location(string(object, "holding"), true), modId);
            if (holding == null) return bad(where, "holding", "an item id or #tag", warnings);
        }
        double healthBelow = -1;
        if (object.has("health_below")) {
            Double value = number(object, "health_below", 0, 1);
            if (value == null) return bad(where, "health_below", "a fraction from 0 to 1", warnings);
            healthBelow = value;
        }
        Integer lightMax = null;
        if (object.has("light_max") && (lightMax = whole(object, "light_max", 0, 15)) == null) {
            return bad(where, "light_max", "a whole number from 0 to 15", warnings);
        }
        String blockBelow = null;
        if (object.has("block_below")) {
            blockBelow = qualify(location(string(object, "block_below"), true), modId);
            if (blockBelow == null) return bad(where, "block_below", "a block id or #tag", warnings);
        }
        Boolean offhand = null;
        if (object.has("offhand")) {
            JsonElement value = object.get("offhand");
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) return bad(where, "offhand", "true or false", warnings);
            offhand = value.getAsBoolean();
        }
        Boolean inWater = null;
        if (object.has("in_water")) {
            JsonElement value = object.get("in_water");
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) return bad(where, "in_water", "true or false", warnings);
            inWater = value.getAsBoolean();
        }
        Boolean onGround = null;
        if (object.has("on_ground")) {
            JsonElement value = object.get("on_ground");
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) return bad(where, "on_ground", "true or false", warnings);
            onGround = value.getAsBoolean();
        }
        List<String> entityType = locations(object, "entity_type", true, "minecraft");
        if (entityType == null) return bad(where, "entity_type", "an entity id, a #tag, or a list of them", warnings);
        String hasEffect = null;
        if (object.has("has_effect")) {
            hasEffect = qualify(location(string(object, "has_effect"), false), modId);
            if (hasEffect == null) return bad(where, "has_effect", "an effect id", warnings);
        }
        ValueTest valueTest = null;
        if (object.has("value")) {
            JsonElement valueElement = object.get("value");
            if (!valueElement.isJsonObject()) return bad(where, "value", "an object such as {\"key\": \"ruby_tools:gem_power\", \"at_least\": 3}", warnings);
            JsonObject test = valueElement.getAsJsonObject();
            for (String key : test.keySet()) {
                if (!Set.of("key", "at_least", "at_most", "equals", "is_true").contains(key)) {
                    return bad(where, "value", "an object with key and one of at_least, at_most, equals, is_true", warnings);
                }
            }
            String key = string(test, "key");
            if (key == null) return bad(where, "value", "an object with a \"key\" such as ruby_tools:gem_power", warnings);
            Double atLeast = test.has("at_least") ? number(test, "at_least", -1.0E6, 1.0E6) : null;
            Double atMost = test.has("at_most") ? number(test, "at_most", -1.0E6, 1.0E6) : null;
            if ((test.has("at_least") && atLeast == null) || (test.has("at_most") && atMost == null)) {
                return bad(where, "value", "numbers from -1000000 to 1000000", warnings);
            }
            String equalsText = null;
            Boolean isTrue = null;
            if (test.has("equals")) {
                JsonElement equals = test.get("equals");
                if (equals.isJsonPrimitive() && equals.getAsJsonPrimitive().isString()) equalsText = equals.getAsString();
                else if (equals.isJsonPrimitive() && equals.getAsJsonPrimitive().isBoolean()) isTrue = equals.getAsBoolean();
                else return bad(where, "value", "text or true/false for \"equals\"", warnings);
            }
            if (test.has("is_true")) {
                JsonElement flag = test.get("is_true");
                if (!flag.isJsonPrimitive() || !flag.getAsJsonPrimitive().isBoolean()) return bad(where, "value", "true or false for \"is_true\"", warnings);
                isTrue = flag.getAsBoolean();
            }
            if (atLeast == null && atMost == null && equalsText == null && isTrue == null) {
                return bad(where, "value", "an object with one of at_least, at_most, equals, is_true", warnings);
            }
            String full = key.contains(":") ? key.trim().toLowerCase(java.util.Locale.ROOT) : modId + ":" + key.trim().toLowerCase(java.util.Locale.ROOT);
            valueTest = new ValueTest(full, atLeast, atMost, equalsText, isTrue);
        }
        return new Condition(chance, sneaking, dimensions, biomes, time, weather, yMin, yMax, holding, healthBelow,
            new Extra(lightMax, blockBelow, offhand, inWater, onGround, entityType, hasEffect, valueTest));
    }

    /** A value key a mod may write: {@code self:name} becomes {@code <mod>:name}; another mod's key is refused. */
    private static String valueKey(String key, String modId, String where, List<String> warnings) {
        if (key == null) {
            warnings.add(where + ": the value key is required; the action was dropped.");
            return null;
        }
        String id = key.trim().toLowerCase(java.util.Locale.ROOT);
        if (id.startsWith(ModInterop.SELF + ":")) id = modId + ":" + id.substring(ModInterop.SELF.length() + 1);
        if (!id.matches("[a-z0-9_.-]+:[a-z0-9_]{1,48}")) {
            warnings.add(where + ": the value key must be self:name or " + modId + ":name; the action was dropped.");
            return null;
        }
        if (!ModInterop.owns(modId, id)) {
            warnings.add(where + ": a mod may only change its own values, not " + id + "; the action was dropped.");
            return null;
        }
        return id;
    }

    private static Condition bad(String where, String key, String expected, List<String> warnings) {
        warnings.add(where + ": condition \"" + key + "\" must be " + expected + "; the entry was dropped.");
        return null;
    }

    /** A list from one id or an array of ids; empty when the key is absent; null when it is present and wrong. */
    private static List<String> locations(JsonObject object, String key, boolean allowTag, String namespace) {
        List<String> out = new ArrayList<>();
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) return out;
        List<JsonElement> values = new ArrayList<>();
        if (element.isJsonArray()) element.getAsJsonArray().forEach(values::add);
        else values.add(element);
        if (values.isEmpty() || values.size() > 32) return null;
        for (JsonElement value : values) {
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) return null;
            String id = qualify(location(value.getAsString(), allowTag), namespace);
            if (id == null) return null;
            out.add(id);
        }
        return Collections.unmodifiableList(out);
    }

    // ---- actions ----

    private static final List<String> ACTION_KEYS = List.of("command", "effect", "give", "message", "sound", "particle",
        "damage", "damage_item", "consume_item", "velocity", "heal", "feed", "clear_effects", "ignite", "xp", "title",
        "cooldown", "set_value", "add_value", "interop");

    private static Action action(String modId, String where, JsonElement element, List<String> warnings) {
        if (!element.isJsonObject()) {
            warnings.add(where + " must be an object such as {\"command\": \"...\"}; it was dropped.");
            return null;
        }
        JsonObject object = element.getAsJsonObject();
        String key = null;
        for (String candidate : ACTION_KEYS) {
            if (!object.has(candidate)) continue;
            if (key != null) {
                warnings.add(where + " has both \"" + key + "\" and \"" + candidate + "\"; use one action per entry. It was dropped.");
                return null;
            }
            key = candidate;
        }
        if (key == null) {
            warnings.add(where + " needs one of: " + String.join(", ", ACTION_KEYS) + ". It was dropped.");
            return null;
        }
        Set<String> params;
        switch (key) {
            case "effect": params = Set.of("effect", "duration", "amplifier", "to"); break;
            case "give": params = Set.of("give", "count"); break;
            case "message": params = Set.of("message", "actionbar"); break;
            case "sound": params = Set.of("sound", "volume", "pitch", "to"); break;
            case "particle": params = Set.of("particle", "count", "spread", "to"); break;
            case "damage": params = Set.of("damage", "fraction"); break;
            case "velocity": params = Set.of("velocity"); break;
            case "heal": params = Set.of("heal", "to"); break;
            case "feed": params = Set.of("feed"); break;
            case "clear_effects": params = Set.of("clear_effects"); break;
            case "ignite": params = Set.of("ignite", "to"); break;
            case "xp": params = Set.of("xp"); break;
            case "title": params = Set.of("title", "subtitle"); break;
            case "cooldown": params = Set.of("cooldown"); break;
            case "set_value": params = Set.of("set_value", "to"); break;
            case "add_value": params = Set.of("add_value", "by"); break;
            case "interop": params = Set.of("interop", "value"); break;
            default: params = Set.of(key);
        }
        for (String name : object.keySet()) {
            if (!params.contains(name)) warnings.add(where + ": \"" + name + "\" is not used by a \"" + key + "\" action and is ignored.");
        }
        where = where + " (" + key + ")";
        switch (key) {
            case "command": {
                String text = string(object, "command");
                String reason = CommandGuard.check(text);
                if (reason != null) {
                    warnings.add(where + ": " + reason + "; the action was dropped.");
                    return null;
                }
                String clean = text.trim();
                if (clean.startsWith("/")) clean = clean.substring(1).trim();
                return new Action(Kind.COMMAND, clean, null, 0, 0, 0, 0, 0, false, null);
            }
            case "effect": {
                String id = location(string(object, "effect"), false);
                Integer duration = object.has("duration") ? whole(object, "duration", 1, 1_000_000) : Integer.valueOf(200);
                Integer amplifier = object.has("amplifier") ? whole(object, "amplifier", 0, 255) : Integer.valueOf(0);
                String to = object.has("to") ? string(object, "to") : "actor";
                if (id == null || duration == null || amplifier == null || (!"actor".equals(to) && !"other".equals(to))) {
                    warnings.add(where + ": needs an effect id, a duration of 1-1000000 ticks, an amplifier of 0-255 and \"to\" of \"actor\" or \"other\"; the action was dropped.");
                    return null;
                }
                return new Action(Kind.EFFECT, null, qualify(id, modId), 0, duration, amplifier, 0, 0, false, to);
            }
            case "give": {
                String id = location(string(object, "give"), false);
                Integer count = object.has("count") ? whole(object, "count", 1, 64) : Integer.valueOf(1);
                if (id == null || count == null) {
                    warnings.add(where + ": needs an item id and a count of 1-64; the action was dropped.");
                    return null;
                }
                return new Action(Kind.GIVE, null, qualify(id, modId), count, 0, 0, 0, 0, false, null);
            }
            case "message": {
                String text = string(object, "message");
                boolean actionbar = false;
                if (object.has("actionbar")) {
                    JsonElement value = object.get("actionbar");
                    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
                        warnings.add(where + ": \"actionbar\" must be true or false; the action was dropped.");
                        return null;
                    }
                    actionbar = value.getAsBoolean();
                }
                if (text == null || text.isBlank()) {
                    warnings.add(where + ": the message must be text; the action was dropped.");
                    return null;
                }
                StringBuilder clean = new StringBuilder();
                for (int i = 0; i < text.length() && clean.length() < MAX_MESSAGE; i++) {
                    char c = text.charAt(i);
                    clean.append(c < 32 ? ' ' : c);
                }
                return new Action(Kind.MESSAGE, clean.toString(), null, 0, 0, 0, 0, 0, actionbar, null);
            }
            case "sound": {
                String id = location(string(object, "sound"), false);
                Double volume = object.has("volume") ? number(object, "volume", 0, 4) : Double.valueOf(1);
                Double pitch = object.has("pitch") ? number(object, "pitch", 0.5, 2) : Double.valueOf(1);
                String to = object.has("to") ? string(object, "to") : "actor";
                if (id == null || volume == null || pitch == null || (!"actor".equals(to) && !"other".equals(to))) {
                    warnings.add(where + ": needs a sound id, a volume of 0-4, a pitch of 0.5-2 and \"to\" of \"actor\" or \"other\"; the action was dropped.");
                    return null;
                }
                return new Action(Kind.SOUND, null, qualify(id, "minecraft"), 0, 0, 0, volume.floatValue(), pitch.floatValue(), false, to);
            }
            case "particle": {
                String id = location(string(object, "particle"), false);
                Integer count = object.has("count") ? whole(object, "count", 1, 100) : Integer.valueOf(10);
                Double spread = object.has("spread") ? number(object, "spread", 0, 5) : Double.valueOf(0.3);
                String to = object.has("to") ? string(object, "to") : "actor";
                if (id == null || count == null || spread == null || (!"actor".equals(to) && !"other".equals(to))) {
                    warnings.add(where + ": needs a particle id, a count of 1-100, a spread of 0-5 and \"to\" of \"actor\" or \"other\"; the action was dropped.");
                    return null;
                }
                return new Action(Kind.PARTICLE, null, qualify(id, "minecraft"), count, 0, 0, spread.floatValue(), 0, false, to);
            }
            case "velocity": {
                Double multiplier = number(object, "velocity", 0.1, 10);
                if (multiplier == null) {
                    warnings.add(where + ": needs a velocity multiplier from 0.1 to 10; the action was dropped.");
                    return null;
                }
                return new Action(Kind.VELOCITY, null, null, 0, 0, 0, multiplier.floatValue(), 0, false, null);
            }
            case "damage_item": {
                Integer amount = whole(object, "damage_item", 1, 1000);
                if (amount == null) {
                    warnings.add(where + ": must be a whole number from 1 to 1000; the action was dropped.");
                    return null;
                }
                return new Action(Kind.DAMAGE_ITEM, null, null, amount, 0, 0, 0, 0, false, null);
            }
            case "damage": {
                Double amount = number(object, "damage", 0.01, 1000);
                boolean fraction = false;
                if (object.has("fraction")) {
                    JsonElement value = object.get("fraction");
                    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
                        warnings.add(where + ": \"fraction\" must be true or false; the action was dropped.");
                        return null;
                    }
                    fraction = value.getAsBoolean();
                }
                if (amount == null) {
                    warnings.add(where + ": needs a damage amount from 0.01 to 1000; the action was dropped.");
                    return null;
                }
                return new Action(Kind.DAMAGE, null, null, 0, 0, 0, amount.floatValue(), 0, fraction, null);
            }
            case "heal": {
                Double hearts = number(object, "heal", 0.5, 1000);
                String to = object.has("to") ? string(object, "to") : "actor";
                if (hearts == null || (!"actor".equals(to) && !"other".equals(to))) {
                    warnings.add(where + ": needs a heal amount from 0.5 to 1000 and \"to\" of \"actor\" or \"other\"; the action was dropped.");
                    return null;
                }
                return new Action(Kind.HEAL, null, null, 0, 0, 0, hearts.floatValue(), 0, false, to);
            }
            case "feed": {
                Integer points = whole(object, "feed", 1, 20);
                if (points == null) {
                    warnings.add(where + ": needs a food amount from 1 to 20; the action was dropped.");
                    return null;
                }
                return new Action(Kind.FEED, null, null, points, 0, 0, 0, 0, false, null);
            }
            case "clear_effects": {
                JsonElement value = object.get("clear_effects");
                if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()) {
                    if (!value.getAsBoolean()) {
                        warnings.add(where + ": set \"clear_effects\" to true (or an effect id); the action was dropped.");
                        return null;
                    }
                    return new Action(Kind.CLEAR_EFFECTS, null, null, 0, 0, 0, 0, 0, true, null);
                }
                String id = location(value == null ? null : value.getAsString(), false);
                if (id == null) {
                    warnings.add(where + ": needs true (every effect) or an effect id; the action was dropped.");
                    return null;
                }
                return new Action(Kind.CLEAR_EFFECTS, null, qualify(id, modId), 0, 0, 0, 0, 0, false, null);
            }
            case "ignite": {
                Integer seconds = whole(object, "ignite", 1, 1000);
                String to = object.has("to") ? string(object, "to") : "actor";
                if (seconds == null || (!"actor".equals(to) && !"other".equals(to))) {
                    warnings.add(where + ": needs seconds from 1 to 1000 and \"to\" of \"actor\" or \"other\"; the action was dropped.");
                    return null;
                }
                return new Action(Kind.IGNITE, null, null, seconds, 0, 0, 0, 0, false, to);
            }
            case "xp": {
                Integer amount = whole(object, "xp", 1, 10000);
                if (amount == null) {
                    warnings.add(where + ": needs experience from 1 to 10000; the action was dropped.");
                    return null;
                }
                return new Action(Kind.XP, null, null, amount, 0, 0, 0, 0, false, null);
            }
            case "title": {
                String title = string(object, "title");
                String subtitle = object.has("subtitle") ? string(object, "subtitle") : null;
                if (title == null || title.isBlank() || title.length() > MAX_MESSAGE
                    || (subtitle != null && subtitle.length() > MAX_MESSAGE)) {
                    warnings.add(where + ": needs a title (and an optional subtitle) of at most " + MAX_MESSAGE + " characters; the action was dropped.");
                    return null;
                }
                return new Action(Kind.TITLE, title, subtitle, 0, 0, 0, 0, 0, false, null);
            }
            case "cooldown": {
                Integer ticks = whole(object, "cooldown", 1, 20 * 3600);
                if (ticks == null) {
                    warnings.add(where + ": needs a cooldown of 1-" + (20 * 3600) + " ticks; the action was dropped.");
                    return null;
                }
                return new Action(Kind.COOLDOWN, null, null, ticks, 0, 0, 0, 0, false, null);
            }
            case "set_value": {
                String valueKey = valueKey(string(object, "set_value"), modId, where, warnings);
                Double value = object.has("to") ? number(object, "to", -1.0E6, 1.0E6) : null;
                if (valueKey == null || value == null) {
                    if (value == null) warnings.add(where + ": needs \"to\" (the number to store, -1000000 to 1000000); the action was dropped.");
                    return null;
                }
                return new Action(Kind.SET_VALUE, null, valueKey, 0, 0, 0, value.floatValue(), 0, false, null);
            }
            case "add_value": {
                String valueKey = valueKey(string(object, "add_value"), modId, where, warnings);
                Double by = object.has("by") ? number(object, "by", -1.0E6, 1.0E6) : null;
                if (valueKey == null || by == null) {
                    if (by == null) warnings.add(where + ": needs \"by\" (the amount to add, -1000000 to 1000000); the action was dropped.");
                    return null;
                }
                return new Action(Kind.ADD_VALUE, null, valueKey, 0, 0, 0, by.floatValue(), 0, false, null);
            }
            case "interop": {
                String channel = string(object, "interop");
                if (channel == null || !channel.trim().toLowerCase(java.util.Locale.ROOT).matches("[a-z0-9_./:-]{1,64}")) {
                    warnings.add(where + ": needs a channel name of 1-64 characters (lowercase letters, digits, _ . - / :); the action was dropped.");
                    return null;
                }
                String value = object.has("value") ? string(object, "value") : null;
                if (value != null && value.length() > 128) value = value.substring(0, 128);
                return new Action(Kind.INTEROP, value, channel.trim().toLowerCase(java.util.Locale.ROOT), 0, 0, 0, 0, 0, false, null);
            }
            default: {
                Integer amount = whole(object, "consume_item", 1, 64);
                if (amount == null) {
                    warnings.add(where + ": must be a whole number from 1 to 64; the action was dropped.");
                    return null;
                }
                return new Action(Kind.CONSUME_ITEM, null, null, amount, 0, 0, 0, 0, false, null);
            }
        }
    }

    // ---- helpers ----

    /** Adds the namespace to a bare id (a #tag already has one). Passes null through. */
    private static String qualify(String id, String namespace) {
        if (id == null || id.startsWith("#") || id.contains(":")) return id;
        return namespace + ":" + id;
    }

    /** A valid id or (when allowed) {@code #tag}, lowercase, or null. A tag with no namespace gets minecraft:. */
    private static String location(String value, boolean allowTag) {
        if (value == null) return null;
        String text = value.trim();
        boolean tag = text.startsWith("#");
        if (tag) {
            if (!allowTag) return null;
            text = text.substring(1);
        }
        if (!LOCATION.matcher(text).matches()) return null;
        if (tag && !text.contains(":")) text = "minecraft:" + text;
        return tag ? "#" + text : text;
    }

    private static String string(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return null;
        return element.getAsString().trim();
    }

    private static Double number(JsonObject object, String key, double min, double max) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) return null;
        double value = element.getAsDouble();
        if (Double.isNaN(value) || value < min || value > max) return null;
        return value;
    }

    private static Integer whole(JsonObject object, String key, int min, int max) {
        Double value = number(object, key, min, max);
        if (value == null || value != Math.rint(value)) return null;
        return value.intValue();
    }

    private static String firstLine(String message) {
        if (message == null) return "unreadable";
        int end = message.indexOf('\n');
        String line = end >= 0 ? message.substring(0, end) : message;
        return line.length() > 160 ? line.substring(0, 160) + "..." : line;
    }
}

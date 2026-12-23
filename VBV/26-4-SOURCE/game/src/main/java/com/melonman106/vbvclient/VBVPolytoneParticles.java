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
 * Parsed Polytone particle definitions and particle emitters.
 *
 * <p>The pack format is deliberately data-driven: a custom particle has an {@code initializer}
 * (values at spawn), a {@code ticker} (values each tick), movement flags, an optional colour map,
 * nested {@code particle_emitters}, and a texture list in {@code assets/<namespace>/particles/}.
 * Block and entity modifiers attach emitters to a block, block state or entity. This class keeps
 * all of that as compiled {@link VBVPolytoneExpr.Program}s so the game side only has to supply a
 * runtime context.</p>
 */
public final class VBVPolytoneParticles {
    private VBVPolytoneParticles() {}

    /** One custom particle definition. */
    public static final class Definition {
        public String id;
        public boolean gpu;
        public String texture;
        public int frames;
        public String model;
        /** Texture entries from the particle list, or the one explicit texture, in pack order. */
        public final List<String> textures = new ArrayList<>();
        public String colormap;
        public String renderType = "translucent";
        public String rotationMode = "random";
        public String liquidAffinity = "any";
        public boolean hasPhysics;
        public boolean killOnContact;
        public boolean killWhenStill;
        public boolean killWhenNotInView;
        public boolean killBelowHeightmap;
        public boolean randomSprite;
        public boolean lit;
        public boolean sticky;
        public int lightLevel = -1;
        public int limit = 512;
        public int tickRate = 1;
        public double exclusionRadius;
        public double hitboxSize;
        /** Fractions of lifetime spent fading alpha in and out (GPU particle grammar). */
        public double fadeIn;
        public double fadeOut;
        /** One spawn becomes {@code areaCount} quads spread over this box (GPU particle grammar). */
        public double[] areaSize;
        public int areaCount = 1;
        public boolean forceSpawn;
        public double gravity;
        public double[] offset;
        public final Map<String, VBVPolytoneExpr.Program> initializer = new LinkedHashMap<>();
        public final Map<String, VBVPolytoneExpr.Program> ticker = new LinkedHashMap<>();
        public final List<Emitter> emitters = new ArrayList<>();
        public final List<String> sounds = new ArrayList<>();
    }

    /** One particle emitter, used by block/entity rules, nested emitters and particle modifiers. */
    public static final class Emitter {
        public String particle;
        public VBVPolytoneExpr.Program chance;
        public VBVPolytoneExpr.Program count;
        public VBVPolytoneExpr.Program x;
        public VBVPolytoneExpr.Program y;
        public VBVPolytoneExpr.Program z;
        public VBVPolytoneExpr.Program dx;
        public VBVPolytoneExpr.Program dy;
        public VBVPolytoneExpr.Program dz;
        public VBVPolytoneExpr.Program roll;
        public double maxDistance = -1.0D;
        public String spawnLocation = "center";
        public String tickSource = "animate_tick";
        public Predicate predicate;
        public final List<String> biomes = new ArrayList<>();
        public String sound;
        public double soundVolume = 1.0D;
        public double soundPitch = 1.0D;
    }

    /** A block-state predicate: {@code block_match} or {@code blockstate_match}. */
    public static final class Predicate {
        public String type;
        public String block;
        public String stateName;
        public final Map<String, String> properties = new LinkedHashMap<>();

        public boolean isBlockMatch() {
            return "block_match".equals(type);
        }

        public boolean isStateMatch() {
            return "blockstate_match".equals(type);
        }
    }

    /** A block or entity modifier file. */
    public static final class Rule {
        public String id;
        public final List<String> targets = new ArrayList<>();
        /** Block tags from {@code #minecraft:leaves}-style targets, without the leading hash. */
        public final List<String> tags = new ArrayList<>();
        public final List<Emitter> emitters = new ArrayList<>();
        public boolean spawnParticlesOnBreak = true;
    }

    /** A {@code particle_modifiers} file. */
    public static final class ParticleModifier {
        public String id;
        public final List<String> targets = new ArrayList<>();
        public String colormap;
        public VBVPolytoneExpr.Program size;
        public VBVPolytoneExpr.Program red;
        public VBVPolytoneExpr.Program green;
        public VBVPolytoneExpr.Program blue;
        public VBVPolytoneExpr.Program alpha;
        public String filterBlock;
        public int priority;
        public final List<String> requireMods = new ArrayList<>();
    }

    // ------------------------------------------------------------------------------------------------
    // Parsing.

    public static Definition parseDefinition(String path, JsonObject json) {
        String id = VBVPolytoneCore.fileId(path);
        if (id == null || json == null) return null;
        Definition definition = new Definition();
        definition.id = id;
        definition.gpu = "gpu".equalsIgnoreCase(str(json, "type"));
        definition.texture = str(json, "texture");
        definition.frames = integer(json, "frames", 0);
        definition.model = str(json, "model");
        definition.colormap = VBVPolytoneCore.id(str(json, "colormap"));
        String render = str(json, "render_type");
        if (!render.isEmpty()) definition.renderType = render.toLowerCase(Locale.ROOT);
        String rotation = str(json, "rotation_mode");
        if (!rotation.isEmpty()) definition.rotationMode = rotation.toLowerCase(Locale.ROOT);
        String liquid = str(json, "liquid_affinity");
        if (!liquid.isEmpty()) definition.liquidAffinity = liquid.toLowerCase(Locale.ROOT);
        definition.hasPhysics = bool(json, "has_physics", false);
        definition.killOnContact = bool(json, "kill_on_contact", false);
        definition.killWhenStill = bool(json, "kill_when_still", false);
        definition.killWhenNotInView = bool(json, "kill_when_not_in_view", false);
        definition.killBelowHeightmap = bool(json, "kill_below_heightmap", false);
        definition.randomSprite = bool(json, "random_sprite", false);
        definition.lit = bool(json, "lit", false);
        definition.sticky = bool(json, "sticky", false);
        definition.lightLevel = integer(json, "light_level", -1);
        // GPU weather definitions are written to run thousands of quads on the GPU. The CPU
        // fallback needs a higher ceiling than the old 512 so a downpour is not just a handful.
        int defaultLimit = definition.gpu ? 2048 : 512;
        definition.limit = Math.max(1, Math.min(4096, integer(json, "limit", defaultLimit)));
        definition.tickRate = Math.max(1, integer(json, "tick_rate", integer(json, "tick_interval", 1)));
        definition.exclusionRadius = number(json, "exclusion_radius", 0.0D);
        definition.hitboxSize = number(json, "hitbox_size", 0.0D);
        JsonElement fadeElement = json.get("fade");
        if (fadeElement != null && fadeElement.isJsonArray()) {
            JsonArray fade = fadeElement.getAsJsonArray();
            if (fade.size() > 0 && fade.get(0).isJsonPrimitive()) {
                definition.fadeIn = Math.max(0.0D, fade.get(0).getAsDouble());
            }
            if (fade.size() > 1 && fade.get(1).isJsonPrimitive()) {
                definition.fadeOut = Math.max(0.0D, fade.get(1).getAsDouble());
            }
        }
        JsonObject area = object(json, "area");
        if (area != null) {
            definition.areaSize = vector(area.get("size"));
            definition.areaCount = Math.max(1, Math.min(1024, integer(area, "count", 1)));
        }
        definition.forceSpawn = bool(json, "force_spawn", false);
        definition.gravity = number(json, "gravity", 0.0D);
        definition.offset = vector(json.get("offset"));
        JsonObject initializer = object(json, "initializer");
        if (initializer != null) {
            for (Map.Entry<String, JsonElement> entry : initializer.entrySet()) {
                putExpression(definition.initializer, entry.getKey(), entry.getValue());
            }
        }
        JsonObject ticker = object(json, "ticker");
        if (ticker != null) {
            for (Map.Entry<String, JsonElement> entry : ticker.entrySet()) {
                putExpression(definition.ticker, entry.getKey(), entry.getValue());
            }
        }
        for (JsonElement element : array(json, "particle_emitters")) {
            Emitter emitter = parseEmitter(element);
            if (emitter != null) definition.emitters.add(emitter);
        }
        for (JsonElement element : array(json, "sound_emitters")) {
            if (element != null && element.isJsonObject()) {
                String sound = str(element.getAsJsonObject(), "sound");
                if (!sound.isEmpty()) definition.sounds.add(sound);
            }
        }
        return definition;
    }

    public static Rule parseRule(String path, JsonObject json, boolean entity) {
        String id = VBVPolytoneCore.fileId(path);
        if (id == null || json == null) return null;
        Rule rule = new Rule();
        rule.id = id;
        for (String target : strings(json.get("targets"))) {
            if (target.startsWith("#")) {
                String tag = VBVPolytoneCore.id(target.substring(1));
                if (tag != null) rule.tags.add(tag);
                continue;
            }
            String normalized = VBVPolytoneCore.id(target);
            if (normalized != null) rule.targets.add(normalized);
        }
        for (JsonElement element : array(json, entity ? "emitters" : "particle_emitters")) {
            Emitter emitter = parseEmitter(element);
            if (emitter != null) rule.emitters.add(emitter);
        }
        // Some block modifiers name the key "emitters" too.
        if (!entity && rule.emitters.isEmpty()) {
            for (JsonElement element : array(json, "emitters")) {
                Emitter emitter = parseEmitter(element);
                if (emitter != null) rule.emitters.add(emitter);
            }
        }
        rule.spawnParticlesOnBreak = bool(json, "spawn_particles_on_break", true);
        return rule;
    }

    public static ParticleModifier parseModifier(String path, JsonObject json) {
        String id = VBVPolytoneCore.fileId(path);
        if (id == null || json == null) return null;
        ParticleModifier modifier = new ParticleModifier();
        modifier.id = id;
        for (String target : strings(json.get("targets"))) {
            String normalized = VBVPolytoneCore.id(target);
            if (normalized != null) modifier.targets.add(normalized);
        }
        modifier.colormap = VBVPolytoneCore.id(str(json, "colormap"));
        modifier.size = expression(json.get("size"));
        modifier.red = expression(json.get("red"));
        modifier.green = expression(json.get("green"));
        modifier.blue = expression(json.get("blue"));
        modifier.alpha = expression(json.get("alpha"));
        modifier.priority = integer(json, "priority", 0);
        JsonObject filter = object(json, "filter");
        if (filter != null) modifier.filterBlock = VBVPolytoneCore.id(str(filter, "block"));
        modifier.requireMods.addAll(strings(json.get("require_mods")));
        return modifier;
    }

    public static Emitter parseEmitter(JsonElement element) {
        if (element == null || !element.isJsonObject()) return null;
        JsonObject json = element.getAsJsonObject();
        Emitter emitter = new Emitter();
        emitter.particle = VBVPolytoneCore.id(str(json, "particle"));
        if (emitter.particle == null) return null;
        emitter.chance = expression(json.get("chance"));
        emitter.count = expression(json.get("count"));
        emitter.x = expression(json.get("x"));
        emitter.y = expression(json.get("y"));
        emitter.z = expression(json.get("z"));
        emitter.dx = expression(json.get("dx"));
        emitter.dy = expression(json.get("dy"));
        emitter.dz = expression(json.get("dz"));
        emitter.roll = expression(json.get("roll"));
        emitter.maxDistance = number(json, "max_distance", -1.0D);
        String spawn = str(json, "spawn_location");
        if (!spawn.isEmpty()) emitter.spawnLocation = spawn.toLowerCase(Locale.ROOT);
        String tickSource = str(json, "tick_source");
        if (!tickSource.isEmpty()) emitter.tickSource = tickSource.toLowerCase(Locale.ROOT);
        emitter.predicate = parsePredicate(object(json, "state_predicate"));
        emitter.biomes.addAll(strings(json.get("biomes")));
        emitter.sound = VBVPolytoneCore.id(str(json, "sound"));
        emitter.soundVolume = number(json, "volume", number(json, "sound_volume", 1.0D));
        emitter.soundPitch = number(json, "pitch", number(json, "sound_pitch", 1.0D));
        return emitter;
    }

    public static Predicate parsePredicate(JsonObject json) {
        if (json == null) return null;
        String type = str(json, "predicate_type");
        if (type.isEmpty()) type = str(json, "type");
        if (type.isEmpty()) return null;
        Predicate predicate = new Predicate();
        predicate.type = type.toLowerCase(Locale.ROOT);
        String block = str(json, "block");
        if (!block.isEmpty()) predicate.block = VBVPolytoneCore.id(block);
        JsonObject state = object(json, "block_state");
        if (state != null) {
            predicate.stateName = VBVPolytoneCore.id(str(state, "Name"));
            if (predicate.stateName == null) predicate.stateName = VBVPolytoneCore.id(str(state, "name"));
            JsonObject properties = object(state, "Properties");
            if (properties == null) properties = object(state, "properties");
            if (properties != null) {
                for (Map.Entry<String, JsonElement> entry : properties.entrySet()) {
                    if (entry.getValue() != null && entry.getValue().isJsonPrimitive()) {
                        predicate.properties.put(entry.getKey(), entry.getValue().getAsString());
                    }
                }
            }
        }
        return predicate;
    }

    /** The texture entries of an {@code assets/<namespace>/particles/<name>.json} file. */
    public static List<String> parseTextureList(JsonObject json) {
        List<String> out = new ArrayList<>();
        if (json == null) return out;
        for (JsonElement element : array(json, "textures")) {
            if (element == null) continue;
            if (element.isJsonPrimitive()) {
                String texture = element.getAsString();
                if (!texture.isEmpty()) out.add(texture);
            } else if (element.isJsonObject()) {
                JsonObject object = element.getAsJsonObject();
                String texture = str(object, "path");
                if (texture.isEmpty()) texture = str(object, "texture");
                if (texture.isEmpty()) texture = str(object, "name");
                if (!texture.isEmpty()) out.add(texture);
            }
        }
        return out;
    }

    /** A deterministic sprite choice; uses the particle's random value so it stays stable. */
    public static int spriteIndex(int count, double random) {
        if (count <= 1) return 0;
        int index = (int) Math.floor(Math.abs(random) * count);
        return Math.floorMod(index, count);
    }

    // ------------------------------------------------------------------------------------------------
    // Helpers.

    private static void putExpression(Map<String, VBVPolytoneExpr.Program> target, String key, JsonElement value) {
        VBVPolytoneExpr.Program program = expression(value);
        if (program != null) target.put(key.toLowerCase(Locale.ROOT), program);
    }

    static VBVPolytoneExpr.Program expression(JsonElement element) {
        if (element == null || element.isJsonNull()) return null;
        if (element.isJsonPrimitive()) {
            if (element.getAsJsonPrimitive().isNumber()) {
                return VBVPolytoneExpr.compileOrNull(Double.toString(element.getAsDouble()));
            }
            if (element.getAsJsonPrimitive().isBoolean()) {
                return VBVPolytoneExpr.compileOrNull(Boolean.toString(element.getAsBoolean()));
            }
            String text = element.getAsString();
            return text.isEmpty() ? null : VBVPolytoneExpr.compileOrNull(text);
        }
        return null;
    }

    private static double[] vector(JsonElement element) {
        if (element == null || !element.isJsonArray()) return null;
        JsonArray array = element.getAsJsonArray();
        if (array.size() < 3) return null;
        double[] out = new double[3];
        for (int i = 0; i < 3; i++) {
            JsonElement value = array.get(i);
            if (value == null || !value.isJsonPrimitive()) return null;
            out[i] = value.getAsDouble();
        }
        return out;
    }

    private static List<JsonElement> array(JsonObject json, String key) {
        JsonElement element = json == null ? null : json.get(key);
        if (element == null || !element.isJsonArray()) return List.of();
        List<JsonElement> out = new ArrayList<>();
        for (JsonElement entry : element.getAsJsonArray()) out.add(entry);
        return out;
    }

    private static List<String> strings(JsonElement element) {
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

    private static JsonObject object(JsonObject json, String key) {
        JsonElement element = json == null ? null : json.get(key);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static String str(JsonObject json, String key) {
        JsonElement element = json == null ? null : json.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : "";
    }

    private static boolean bool(JsonObject json, String key, boolean fallback) {
        JsonElement element = json == null ? null : json.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) return fallback;
        return element.getAsBoolean();
    }

    private static int integer(JsonObject json, String key, int fallback) {
        JsonElement element = json == null ? null : json.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) return fallback;
        return element.getAsInt();
    }

    private static double number(JsonObject json, String key, double fallback) {
        JsonElement element = json == null ? null : json.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) return fallback;
        return element.getAsDouble();
    }
}

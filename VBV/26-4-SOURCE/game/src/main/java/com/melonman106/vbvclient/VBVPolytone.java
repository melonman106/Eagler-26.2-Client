package com.melonman106.vbvclient;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.RandomSource;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.Vec3;

/**
 * Polytone resource-pack support for the client: overlays, colours, sky/fog attributes and particles.
 *
 * <p>Polytone is a Fabric mod that lets a pack recolour block models and biomes, remap map colours,
 * change the sky and fog and add particles. A Fabric mod cannot run here, so this class reads the
 * pack files itself and applies the parts the client can render:</p>
 *
 * <ul>
 *   <li>conditional overlays and config entries from {@code pack.mcmeta};</li>
 *   <li>{@code polytone/block_modifiers} tint colormaps, block break suppression and block
 *       emitters;</li>
 *   <li>{@code polytone/colormaps} with expressions, nested folders, biome ids and pixels;</li>
 *   <li>{@code colors.json} / {@code color.properties} biome colours and map colours;</li>
 *   <li>{@code polytone/biome_modifiers} sky, fog, cloud and water-fog attributes;</li>
 *   <li>entity emitters plus custom particles, particle modifiers and nested emitters.</li>
 * </ul>
 *
 * <p>Not ported, and reported as such in the config screen and {@code docs/polytone.md}: custom
 * lightmaps and sky textures, post shaders (shader-named overlays are skipped; core shaders in
 * other overlays load through the engine), 3-D/GPU particle
 * models and shader-only effects, particle sounds, GUI edits, item modifiers, dimension and fluid
 * modifiers, legacy block properties and biome-compound colormaps. Tags in biome {@code targets}
 * are also not resolved.</p>
 *
 * <p>Every hook is inert with no Polytone files in the selected packs, and the whole feature has
 * one switch in the Mods screen. The resource scan follows the Polytone wiki's format; the game
 * hooks are installed by {@code patch_polytone_hooks.py} and were checked against the pinned
 * Eagler source, but the result has not been seen in a running client.</p>
 */
public final class VBVPolytone {
    private static final String LOG = "[VBV Polytone] ";
    /** Source PNGs larger than this are rejected before decoding; selected maps are 1200x1200. */
    private static final int MAX_SOURCE_SIDE = 16384;
    private static final long MAX_SOURCE_PIXELS = 32_000_000L;
    /** Colormaps are sampled, not displayed, so a 512px copy keeps their colours and gradients. */
    private static final int MAX_COLORMAP_SIDE = 512;
    private static final long MAX_TOTAL_PIXELS = 20_000_000L;
    private static final int MAX_JSON_BYTES = 1_000_000;
    private static final int MAX_NOTES = 24;
    private static final Map<String, VBVPolytoneExpr.Program> ATTRIBUTE_PROGRAMS = new java.util.HashMap<>();
    /** How many biome-sampled rules may keep a block tint cache; the rest sample without one. */
    private static final int MAX_TINT_CACHES = 16;
    private static final String BLOCK_MODIFIERS = "polytone/block_modifiers/";
    private static final String COLORMAPS = "polytone/colormaps/";
    private static final String CUSTOM_PARTICLES = "polytone/custom_particles/";
    private static final String PARTICLE_MODIFIERS = "polytone/particle_modifiers/";
    private static final String ENTITY_MODIFIERS = "polytone/entity_modifiers/";
    private static final String DIMENSION_MODIFIERS = "polytone/dimension_modifiers/";
    private static final String BIOME_MODIFIERS = "polytone/biome_modifiers/";
    private static final String FLUID_MODIFIERS = "polytone/fluid_modifiers/";
    /** A pack cannot make the fluid table larger than this. */
    private static final int MAX_FLUID_MODIFIERS = 64;
    private static final String CONFIG_ENTRIES = "polytone/config_entries/";

    private static volatile boolean enabled = true;
    private static volatile Data data = Data.EMPTY;
    private static final Map<String, Integer> ACTIVE_PARTICLES = new HashMap<>();
    private static ClientLevel lastLevel;
    private static boolean scannedForLevel;
    /** Overlay directories selected by the last pack metadata read, for the summary. */
    private static volatile int selectedOverlays;

    private VBVPolytone() {}

    // ------------------------------------------------------------------------------------------------
    // Switch and report.

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static void toggle() {
        enabled = !enabled;
    }

    /** What loaded, for the config screen. */
    public static String summary() {
        Data current = data;
        if (!enabled) return "Off. Pack changes are not applied; vanilla colours, particles and sky are used.";
        if (isEmpty(current)) {
            if (!current.notes.isEmpty()) {
                return "Polytone files were found, but none are supported by this port; see the notes below.";
            }
            return "No Polytone files are loaded. Put them under assets/<namespace>/polytone/ in a resource pack and press F3+T.";
        }
        StringBuilder out = new StringBuilder();
        out.append(current.modifiers).append(" block modifier(s), ")
            .append(current.colormaps).append(" colormap(s), ")
            .append(current.colorKeys).append(" colour(s)");
        if (current.particleCount > 0) out.append(", ").append(current.particleCount).append(" particle(s)");
        if (current.emitterCount > 0) out.append(", ").append(current.emitterCount).append(" emitter(s)");
        if (current.biomeModifierCount > 0) out.append(", ").append(current.biomeModifierCount).append(" biome modifier(s)");
        if (!current.dimensionModifiers.isEmpty()) out.append(", ").append(current.dimensionModifiers.size()).append(" dimension modifier(s)");
        if (!current.fluidTints.isEmpty()) out.append(", ").append(current.fluidTints.size()).append(" fluid tint(s)");
        if (current.overlayCount > 0) out.append(", ").append(current.overlayCount).append(" overlay(s)");
        out.append(" loaded from the selected packs.");
        return out.toString();
    }

    private static boolean isEmpty(Data current) {
        return current.modifiers == 0 && current.colormaps == 0 && current.colorKeys == 0
            && current.biomeTints.isEmpty() && current.particles.isEmpty()
            && current.blockEmitters.isEmpty() && current.entityEmitters.isEmpty()
            && current.biomeModifiers.isEmpty() && current.dimensionModifiers.isEmpty()
            && current.fluidTints.isEmpty();
    }

    /** Readable problems from the last reload, newest list; safe to call from the UI thread. */
    public static List<String> notes() {
        return data.notes;
    }

    // ------------------------------------------------------------------------------------------------
    // Config entries.

    /** The pack's config options, in file order. */
    public static List<VBVPolytoneMeta.ConfigEntry> configEntries() {
        return VBVPolytoneMeta.entries();
    }

    public static String configValue(String id) {
        return VBVPolytoneMeta.value(id);
    }

    /** Stores a config value in memory and in the browser's config store. */
    public static void setConfig(String id, String value) {
        VBVPolytoneMeta.ConfigEntry entry = VBVPolytoneMeta.entry(id);
        if (entry == null) return;
        String next = value == null ? entry.defaultValue : value;
        VBVPolytoneMeta.set(id, next);
        VBVConfigStore.writeString("polytone.config." + id, VBVPolytoneMeta.value(id));
    }

    public static void resetConfig(String id) {
        VBVPolytoneMeta.ConfigEntry entry = VBVPolytoneMeta.entry(id);
        if (entry != null) setConfig(id, entry.defaultValue);
    }

    /**
     * Moves a config option one step: booleans toggle, allowed strings cycle, numbers add or
     * subtract their step. Returns true when the value changed; false for a missing option or a
     * read-only string with no allowed values.
     */
    public static boolean stepConfig(String id, int direction) {
        VBVPolytoneMeta.ConfigEntry entry = VBVPolytoneMeta.entry(id);
        if (entry == null) return false;
        String current = VBVPolytoneMeta.value(id);
        String next = current;
        if (entry.type == VBVPolytoneMeta.BOOLEAN) {
            next = "true".equalsIgnoreCase(current) ? "false" : "true";
        } else if (!entry.allowed.isEmpty()) {
            int index = entry.allowed.indexOf(current);
            if (index < 0) index = direction >= 0 ? -1 : 0;
            int size = entry.allowed.size();
            next = entry.allowed.get(Math.floorMod(index + (direction >= 0 ? 1 : -1), size));
        } else if (entry.type == VBVPolytoneMeta.NUMBER) {
            double value;
            try {
                value = Double.parseDouble(current);
            } catch (RuntimeException ignored) {
                value = 0.0D;
            }
            double step = entry.step > 0.0D ? entry.step : 0.1D;
            value += direction >= 0 ? step : -step;
            value = Math.max(entry.min, Math.min(entry.max, value));
            next = numberText(value);
        }
        if (next.equals(current)) return false;
        setConfig(id, next);
        return true;
    }

    private static String numberText(double value) {
        if (value == Math.rint(value) && Math.abs(value) < 1.0E15D) return Long.toString((long) value);
        return Double.toString(Math.round(value * 1.0E6D) / 1.0E6D);
    }

    /**
     * A small self-check that runs in the browser runtime without a world or a pack. It exercises
     * the colour parser, the expression engine, config conditions and the attribute groups, so a
     * build can be checked where no Minecraft client is available here.
     */
    public static String selfTest() {
        int passed = 0;
        List<String> failed = new ArrayList<>();
        try {
            if (VBVPolytoneCore.color("#80FF0000") == 0x80FF0000) passed++;
            else failed.add("ARGB colour");
        } catch (Throwable t) { failed.add("ARGB colour: " + t); }
        try {
            if (VBVPolytoneCore.color("62803d") == 0xFF62803D) passed++;
            else failed.add("RGB colour");
        } catch (Throwable t) { failed.add("RGB colour: " + t); }
        try {
            VBVPolytoneExpr.Program program = VBVPolytoneExpr.compileOrNull("1 + 2 * 3");
            if (program != null && program.eval(new VBVPolytoneExpr.BaseContext() {}).number() == 7.0D) passed++;
            else failed.add("expression arithmetic");
        } catch (Throwable t) { failed.add("expression arithmetic: " + t); }
        try {
            if (VBVPolytoneMeta.loaded("polytone") && VBVPolytoneMeta.loaded("minecraft")
                && !VBVPolytoneMeta.loaded("iris")) passed++;
            else failed.add("modloaded");
        } catch (Throwable t) { failed.add("modloaded: " + t); }
        try {
            JsonObject groups = JsonParser.parseString("{\"rain\":{\"minecraft:visual/sky_color\":\"REMOVE\"}}").getAsJsonObject();
            if (VBVPolytoneBiomes.removed(groups, "rain").contains("visual/sky_color")) passed++;
            else failed.add("rain removal");
        } catch (Throwable t) { failed.add("rain removal: " + t); }
        try {
            JsonObject json = JsonParser.parseString("{\"attributes_modifiers\":{\"base\":{\"minecraft:visual/fog_color\":\"#112233\"},\"thunder\":{\"minecraft:visual/sky_color\":\"REMOVE\"}}}").getAsJsonObject();
            VBVPolytoneBiomes.Rule rule = VBVPolytoneBiomes.parse("test:polytone/biome_modifiers/test.json", json);
            if (rule != null && rule.get("visual/fog_color").size() == 1
                && rule.get("thunder", "visual/sky_color").size() == 1) passed++;
            else failed.add("attribute groups");
        } catch (Throwable t) { failed.add("attribute groups: " + t); }
        try {
            JsonObject json = JsonParser.parseString("{\"attributes_modifiers\":{\"base\":{\"minecraft:visual/cloud_height\":\"70\"}}}").getAsJsonObject();
            DimensionRule rule = parseDimensionRule("test:polytone/dimension_modifiers/overworld.json", json);
            if (rule != null && rule.targets.contains("test:overworld")
                && rule.groups.get("base").get("visual/cloud_height").size() == 1) passed++;
            else failed.add("dimension parse");
        } catch (Throwable t) { failed.add("dimension parse: " + t); }
        try {
            if (applyColor("multiply", 0xFF804020, 0xFF808080) == 0xFF402010
                && applyNumber("add", 2.0D, 3.0D) == 5.0D) passed++;
            else failed.add("attribute operations");
        } catch (Throwable t) { failed.add("attribute operations: " + t); }
        String result = "Self-test: " + passed + "/8 checks passed";
        return failed.isEmpty() ? result : result + "; failed: " + String.join(", ", failed);
    }

    /** Extra lines for the Diagnostics screen. */
    public static String diagnostics() {
        Data current = data;
        StringBuilder out = new StringBuilder("Polytone: ").append(enabled ? "ON" : "OFF").append('\n');
        out.append(summary()).append('\n');
        out.append("Dimension modifiers: ").append(current.dimensionModifiers.size())
            .append(" | fluid tints: ").append(current.fluidTints.size()).append('\n');
        if (!current.notes.isEmpty()) {
            out.append("Polytone notes:\n");
            for (String note : current.notes) out.append("  ").append(note).append('\n');
        }
        List<VBVPolytoneMeta.ConfigEntry> entries = VBVPolytoneMeta.entries();
        if (!entries.isEmpty()) {
            out.append("Config entries:\n");
            int limit = Math.min(entries.size(), 32);
            for (int i = 0; i < limit; i++) {
                VBVPolytoneMeta.ConfigEntry entry = entries.get(i);
                out.append("  ").append(entry.id).append('=').append(VBVPolytoneMeta.value(entry.id)).append('\n');
            }
            if (entries.size() > limit) out.append("  ... ").append(entries.size() - limit).append(" more\n");
        }
        return out.toString();
    }

    // ------------------------------------------------------------------------------------------------
    // Resource reload.

    /**
     * Rescans when a world is first joined. The resource-reload hook normally does this, but a
     * world can be entered before the dispatcher has seen its first reload; this makes the first
     * join use the selected packs' colours too.
     */
    public static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft == null ? null : minecraft.level;
        if (level == null) {
            lastLevel = null;
            scannedForLevel = false;
            return;
        }
        if (scannedForLevel && level == lastLevel) {
            entityTick(level);
            return;
        }
        lastLevel = level;
        scannedForLevel = true;
        ResourceManager manager = minecraft.getResourceManager();
        if (manager != null) reload(manager);
        entityTick(level);
    }

    /**
     * Reads every selected pack's Polytone files. Called from the patched
     * {@code EntityRenderDispatcher.onResourceManagerReload}; a failed scan clears the snapshot so
     * a half-read pack cannot leave stale tints behind, and the next reload rebuilds it.
     */
    public static void reload(ResourceManager manager) {
        if (manager == null) return;
        try {
            Data next = scan(manager);
            data = next;
            VBVPolytoneAtlas.clear();
            ACTIVE_PARTICLES.clear();
            if (isEmpty(next)) {
                log("no supported Polytone files in the selected packs");
            } else {
                log(next.modifiers + " block modifier(s), " + next.colormaps + " colormap(s), "
                    + next.colorKeys + " colour(s)");
            }
            for (String note : next.notes) log(note);
        } catch (Throwable t) {
            data = Data.EMPTY;
            log("the packs could not be read: " + t);
        }
    }

    private static Data scan(ResourceManager manager) throws IOException {
        Map<Identifier, Resource> files = manager.listResources("polytone", id -> true);
        List<Identifier> ids = new ArrayList<>(files.keySet());
        ids.sort(Comparator.comparing(Identifier::toString));
        Set<String> filePaths = new LinkedHashSet<>();
        for (Identifier id : ids) filePaths.add(id.toString());

        List<String> notes = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Identifier id : ids) {
            String legacy = id.getPath();
            if (legacy.startsWith("polytone/block_properties/")) {
                note(notes, seen, "legacy polytone/block_properties is not ported; use polytone/block_modifiers");
            }
        }
        Map<String, Integer> colors = new LinkedHashMap<>();
        Map<String, JsonElement> definitions = new LinkedHashMap<>();
        Map<String, JsonElement> biomeDefinitions = new LinkedHashMap<>();

        // Colours first, then colormap definitions; modifiers can reference any definition.
        for (Identifier id : ids) {
            String path = id.getPath();
            Resource resource = files.get(id);
            if (resource == null) continue;
            try {
                if ("polytone/colors.json".equals(path)) {
                    JsonObject root = object(json(resource));
                    if (root == null) continue;
                    colors.putAll(VBVPolytoneCore.colors(root));
                    biomeDefinitions.putAll(VBVPolytoneCore.biomeColors(root));
                } else if ("polytone/color.properties".equals(path)) {
                    colors.putAll(VBVPolytoneCore.properties(text(resource)));
                } else if (path.startsWith(COLORMAPS) && path.endsWith(".json")) {
                    // Nested colormaps (grass_and_foliage/colormap_foliage_oak) are the normal
                    // Polytone layout; the folder is part of the id, not a reason to skip it.
                    String name = path.substring(COLORMAPS.length(), path.length() - ".json".length());
                    definitions.put(id.getNamespace() + ":" + name, json(resource));
                } else if (path.startsWith(CONFIG_ENTRIES) && path.endsWith(".json")) {
                    VBVPolytoneMeta.ConfigEntry entry = VBVPolytoneMeta.parseConfig(id.toString(), object(json(resource)));
                    if (entry != null) {
                        VBVPolytoneMeta.register(entry);
                        String saved = VBVConfigStore.readString("polytone.config." + entry.id, null);
                        if (saved != null) VBVPolytoneMeta.restore(entry.id, saved);
                    }
                }
            } catch (Throwable t) {
                note(notes, seen, "could not read " + id + ": " + t.getMessage());
            }
        }

        // A standalone colormap may be a PNG with no JSON beside it; register the default
        // temperature/downfall definition so references and biome_colors can find it.
        for (Identifier id : ids) {
            String path = id.getPath();
            if (!path.startsWith(COLORMAPS) || !path.endsWith(".png")) continue;
            String stem = path.substring(COLORMAPS.length(), path.length() - ".png".length());
            int underscore = stem.lastIndexOf('_');
            if (underscore > 0 && tintSuffix(stem.substring(underscore + 1)) != null) {
                stem = stem.substring(0, underscore);
            }
            if (stem.isEmpty()) continue;
            definitions.putIfAbsent(id.getNamespace() + ":" + stem, new JsonObject());
        }

        Load load = new Load(files, notes, seen);
        Map<Block, Map<Integer, Tint>> pending = new LinkedHashMap<>();
        Map<String, String> mapColorNames = new LinkedHashMap<>();
        Map<String, Integer> mapColorValues = new LinkedHashMap<>();
        int modifierCount = 0;

        for (Identifier id : ids) {
            String path = id.getPath();
            Resource resource = files.get(id);
            if (resource == null || !path.startsWith(BLOCK_MODIFIERS) || !path.endsWith(".json")) continue;
            String stem = path.substring(BLOCK_MODIFIERS.length(), path.length() - ".json".length());
            if (stem.indexOf('/') >= 0) {
                note(notes, seen, "nested block modifier folders are not read: " + id);
                continue;
            }
            try {
                JsonObject modifier = object(json(resource));
                if (modifier == null) continue;
                String implicit = id.getNamespace() + ":" + stem;
                VBVPolytoneCore.Targets targets = VBVPolytoneCore.targets(modifier, implicit);
                for (String rejected : targets.rejected()) {
                    note(notes, seen, "target '" + rejected + "' in " + id + " is not a block id");
                }
                if (!targets.tags().isEmpty()) {
                    note(notes, seen, "block tags in " + id + " are not resolved: " + String.join(", ", targets.tags()));
                }
                String base = id.getNamespace() + ":" + path.substring(0, path.length() - ".json".length());

                Map<Integer, Tint> tints = new LinkedHashMap<>();
                JsonElement colormap = modifier.get("colormap");
                if (colormap != null && !colormap.isJsonNull()) {
                    tints.putAll(resolveSet(colormap, base, definitions, load, 0));
                } else {
                    // The implicit form may be a plain <block>.png or one <block>_<tint>.png per
                    // tint index; pick up every one that exists instead of only the plain one.
                    for (int tint : VBVPolytoneCore.implicitTints(filePaths, base, VBVPolytoneCore.MAX_TINT_INDEX)) {
                        tints.putAll(resolveImplicit(base, tint, load));
                    }
                }
                boolean applied = false;
                if (!tints.isEmpty()) {
                    for (String target : targets.ids()) {
                        Block block = block(target);
                        if (block == null) {
                            note(notes, seen, "unknown block '" + target + "' in " + id);
                            continue;
                        }
                        pending.computeIfAbsent(block, ignored -> new LinkedHashMap<>()).putAll(tints);
                        applied = true;
                    }
                }

                if (modifier.has("map_color")) {
                    JsonElement mapColor = modifier.get("map_color");
                    String name = VBVPolytoneCore.mapColorName(modifier);
                    Integer value = name == null ? colorElement(mapColor) : null;
                    if (name == null && value == null) {
                        note(notes, seen, "unknown map_color in " + id);
                    } else {
                        for (String target : targets.ids()) {
                            if (name != null) mapColorNames.put(target, name);
                            else mapColorValues.put(target, value);
                            applied = true;
                        }
                    }
                }
                if (applied) modifierCount++;
                for (String key : modifier.keySet()) {
                    if (!"colormap".equals(key) && !"map_color".equals(key) && !"targets".equals(key)
                        && !"particle_emitters".equals(key) && !"emitters".equals(key)
                        && !"spawn_particles_on_break".equals(key)) {
                        note(notes, seen, "'" + key + "' in " + id + " is not ported");
                    }
                }
            } catch (Throwable t) {
                note(notes, seen, "could not read " + id + ": " + t.getMessage());
            }
        }

        // A PNG beside no JSON is itself the modifier (Polytone's implicit form).
        for (Identifier id : ids) {
            String path = id.getPath();
            if (!path.startsWith(BLOCK_MODIFIERS) || !path.endsWith(".png")) continue;
            String stem = path.substring(BLOCK_MODIFIERS.length(), path.length() - ".png".length());
            if (stem.indexOf('/') >= 0) continue;
            if (files.containsKey(fileId(id.getNamespace() + ":" + BLOCK_MODIFIERS + stem + ".json"))) {
                continue; // the JSON's colormap already picked this texture up
            }
            String full = VBVPolytoneCore.id(id.getNamespace() + ":" + stem);
            int tint = -1;
            String base = id.getNamespace() + ":" + BLOCK_MODIFIERS + stem;
            if (full == null || block(full) == null) {
                int underscore = stem.lastIndexOf('_');
                if (underscore > 0) {
                    Integer suffix = tintSuffix(stem.substring(underscore + 1));
                    String without = stem.substring(0, underscore);
                    String candidate = VBVPolytoneCore.id(id.getNamespace() + ":" + without);
                    if (suffix != null && candidate != null && block(candidate) != null) {
                        full = candidate;
                        tint = suffix;
                        base = id.getNamespace() + ":" + BLOCK_MODIFIERS + without;
                    }
                }
            }
            if (files.containsKey(fileId(base + ".json"))) {
                continue; // a modifier file for this block already handles its textures
            }
            Block block = full == null ? null : block(full);
            if (block == null) {
                note(notes, seen, "implicit colormap " + id + " does not name a block");
                continue;
            }
            Map<Integer, Tint> tints = resolveImplicit(base, tint, load);
            if (tints.isEmpty()) continue;
            pending.computeIfAbsent(block, ignored -> new LinkedHashMap<>()).putAll(tints);
            modifierCount++;
        }

        // ---- Custom particles, their emitters, and biome attribute modifiers. --------------
        Map<String, VBVPolytoneParticles.Definition> particles = new LinkedHashMap<>();
        Map<String, VBVPolytoneParticles.ParticleModifier> particleModifiers = new LinkedHashMap<>();
        Map<Block, List<VBVPolytoneParticles.Emitter>> blockEmitters = new LinkedHashMap<>();
        Map<TagKey<Block>, List<VBVPolytoneParticles.Emitter>> tagBlockEmitters = new LinkedHashMap<>();
        Set<Block> suppressBreak = new LinkedHashSet<>();
        Set<TagKey<Block>> suppressTagBreak = new LinkedHashSet<>();
        Map<String, List<VBVPolytoneParticles.Emitter>> entityEmitters = new LinkedHashMap<>();
        List<VBVPolytoneBiomes.Rule> biomeRules = new ArrayList<>();
        List<DimensionRule> dimensionRules = new ArrayList<>();
        Map<String, Tint> fluidTints = new LinkedHashMap<>();
        int emitterCount = 0;
        boolean flatModels = false;
        boolean flatGpu = false;
        boolean skippedSounds = false;

        for (Identifier id : ids) {
            String path = id.getPath();
            Resource resource = files.get(id);
            if (resource == null || !path.endsWith(".json")) continue;
            try {
                if (path.startsWith(CUSTOM_PARTICLES)) {
                    VBVPolytoneParticles.Definition definition = VBVPolytoneParticles.parseDefinition(id.toString(), object(json(resource)));
                    if (definition == null) continue;
                    readParticleTextures(manager, definition, id);
                    if (definition.textures.isEmpty()) {
                        note(notes, seen, "particle '" + definition.id + "' has no readable texture list");
                    }
                    particles.put(definition.id, definition);
                    if (!definition.model.isEmpty()) flatModels = true;
                    if (definition.gpu) flatGpu = true;
                    for (VBVPolytoneParticles.Emitter emitter : definition.emitters) {
                        if (emitter.particle != null) emitterCount++;
                    }
                    if (!definition.sounds.isEmpty()) skippedSounds = true;
                } else if (path.startsWith(PARTICLE_MODIFIERS)) {
                    VBVPolytoneParticles.ParticleModifier modifier = VBVPolytoneParticles.parseModifier(id.toString(), object(json(resource)));
                    if (modifier == null) continue;
                    for (String target : modifier.targets) particleModifiers.put(target, modifier);
                } else if (path.startsWith(ENTITY_MODIFIERS)) {
                    VBVPolytoneParticles.Rule rule = VBVPolytoneParticles.parseRule(id.toString(), object(json(resource)), true);
                    if (rule == null) continue;
                    for (String target : rule.targets) {
                        List<VBVPolytoneParticles.Emitter> list = entityEmitters.computeIfAbsent(target, ignored -> new ArrayList<>());
                        list.addAll(rule.emitters);
                        emitterCount += rule.emitters.size();
                    }
                } else if (path.startsWith(BIOME_MODIFIERS)) {
                    VBVPolytoneBiomes.Rule rule = VBVPolytoneBiomes.parse(id.toString(), object(json(resource)));
                    if (rule != null) biomeRules.add(rule);
                } else if (path.startsWith(DIMENSION_MODIFIERS)) {
                    DimensionRule rule = parseDimensionRule(id.toString(), object(json(resource)));
                    if (rule != null) dimensionRules.add(rule);
                } else if (path.startsWith(FLUID_MODIFIERS) && path.endsWith(".json")) {
                    parseFluidModifier(id.toString(), object(json(resource)), definitions, filePaths, load, fluidTints);
                }
            } catch (Throwable t) {
                note(notes, seen, "could not read " + id + ": " + t.getMessage());
            }
        }

        // A fluid modifier may be a lone <fluid>.png, exactly like an implicit block colormap.
        for (Identifier id : ids) {
            String path = id.getPath();
            if (!path.startsWith(FLUID_MODIFIERS) || !path.endsWith(".png")) continue;
            if (fluidTints.size() >= MAX_FLUID_MODIFIERS) break;
            String stem = path.substring(FLUID_MODIFIERS.length(), path.length() - ".png".length());
            if (stem.isEmpty()) continue;
            String jsonBase = id.getNamespace() + ":" + FLUID_MODIFIERS + stem;
            if (files.containsKey(fileId(jsonBase + ".json"))) continue; // the JSON already handled it
            String base = id.getNamespace() + ":" + path.substring(0, path.length() - ".png".length());
            Map<Integer, Tint> implicit = resolveImplicit(base, -1, load);
            Tint tint = implicit.get(-1);
            if (tint != null) fluidTints.putIfAbsent(id.getNamespace() + ":" + stem, tint);
        }

        // Block emitters are a second pass over the block modifier files; the colour pass above
        // only looked at colormap/map_color keys.
        for (Identifier id : ids) {
            String path = id.getPath();
            Resource resource = files.get(id);
            if (resource == null || !path.startsWith(BLOCK_MODIFIERS) || !path.endsWith(".json")) continue;
            try {
                VBVPolytoneParticles.Rule rule = VBVPolytoneParticles.parseRule(id.toString(), object(json(resource)), false);
                if (rule == null) continue;
                // A rule can suppress vanilla break particles without adding an emitter.
                for (String target : rule.targets) {
                    Block block = block(target);
                    if (block == null) {
                        note(notes, seen, "unknown block '" + target + "' in " + id);
                        continue;
                    }
                    blockEmitters.computeIfAbsent(block, ignored -> new ArrayList<>()).addAll(rule.emitters);
                    if (!rule.spawnParticlesOnBreak) suppressBreak.add(block);
                    emitterCount += rule.emitters.size();
                }
                for (String tag : rule.tags) {
                    Identifier tagId = Identifier.tryParse(tag);
                    if (tagId == null) continue;
                    TagKey<Block> key = TagKey.create(Registries.BLOCK, tagId);
                    tagBlockEmitters.computeIfAbsent(key, ignored -> new ArrayList<>()).addAll(rule.emitters);
                    if (!rule.spawnParticlesOnBreak) suppressTagBreak.add(key);
                    emitterCount += rule.emitters.size();
                }
            } catch (Throwable t) {
                note(notes, seen, "could not read emitters in " + id + ": " + t.getMessage());
            }
        }

        if (flatModels) note(notes, seen, "3-D particle models are drawn as flat sprites");
        if (flatGpu) note(notes, seen, "GPU particle shaders are drawn as normal sprites");
        if (skippedSounds) note(notes, seen, "particle sound emitters are not played");
        note(notes, seen, "post shaders and custom sky textures are not ported; core shaders in selected overlays load through the engine");

        Map<Block, Rule> blocks = new LinkedHashMap<>();
        for (Map.Entry<Block, Map<Integer, Tint>> entry : pending.entrySet()) {
            blocks.put(entry.getKey(), Rule.of(entry.getValue()));
        }

        Map<String, Tint> biomeTints = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : biomeDefinitions.entrySet()) {
            try {
                Tint tint = biomeTint(entry.getValue(), definitions, load);
                if (tint != null) biomeTints.put(entry.getKey(), tint);
            } catch (Throwable t) {
                note(notes, seen, "biome_colors." + entry.getKey() + ": " + t.getMessage());
            }
        }

        for (String key : colors.keySet()) {
            if (!key.startsWith("map.") && !key.startsWith("biome_colors.")) {
                note(notes, seen, "colors other than map.* are counted but not applied (dye, particle, GUI, ...)");
                break;
            }
        }
        boolean mapColors = !mapColorNames.isEmpty() || !mapColorValues.isEmpty();
        if (!mapColors) {
            for (String key : colors.keySet()) {
                if (key.startsWith("map.")) { mapColors = true; break; }
            }
        }
        if (mapColors) {
            note(notes, seen, "map colour changes apply to chunks captured after this reload; already-captured terrain keeps its old palette");
        }

        Map<Block, Rule> frozenBlocks = Map.copyOf(blocks);
        Map<String, Integer> frozenColors = Map.copyOf(colors);
        Map<String, String> frozenNames = Map.copyOf(mapColorNames);
        Map<String, Integer> frozenValues = Map.copyOf(mapColorValues);
        Map<String, Tint> frozenBiome = Map.copyOf(biomeTints);
        Map<String, Tint> frozenFluids = Map.copyOf(fluidTints);
        Map<Block, List<VBVPolytoneParticles.Emitter>> frozenBlockEmitters = new LinkedHashMap<>();
        for (Map.Entry<Block, List<VBVPolytoneParticles.Emitter>> entry : blockEmitters.entrySet()) {
            frozenBlockEmitters.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        Map<TagKey<Block>, List<VBVPolytoneParticles.Emitter>> frozenTagBlockEmitters = new LinkedHashMap<>();
        for (Map.Entry<TagKey<Block>, List<VBVPolytoneParticles.Emitter>> entry : tagBlockEmitters.entrySet()) {
            frozenTagBlockEmitters.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        Set<Block> frozenSuppressBreak = Set.copyOf(suppressBreak);
        Set<TagKey<Block>> frozenSuppressTagBreak = Set.copyOf(suppressTagBreak);
        Map<String, List<VBVPolytoneParticles.Emitter>> frozenEntityEmitters = new LinkedHashMap<>();
        for (Map.Entry<String, List<VBVPolytoneParticles.Emitter>> entry : entityEmitters.entrySet()) {
            frozenEntityEmitters.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        Map<String, Sampler> biomeSamplers = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> definition : definitions.entrySet()) {
            JsonElement value = definition.getValue();
            if (value == null || !value.isJsonObject()) continue;
            Map<Integer, Tint> resolved = resolveSet(value, colormapBase(definition.getKey()), definitions, load, 1);
            Tint tint = resolved.get(-1);
            if (tint == null) tint = resolved.get(0);
            if (tint != null && tint.sampler != null) {
                biomeSamplers.put("cm\u0000" + definition.getKey(), tint.sampler);
            }
        }
        for (VBVPolytoneBiomes.Rule rule : biomeRules) {
            collectAttributeSamplers(rule.id, rule.groups, biomeSamplers, definitions, load);
        }
        Map<String, Sampler> dimensionSamplers = new LinkedHashMap<>();
        for (DimensionRule rule : dimensionRules) {
            collectAttributeSamplers(rule.id, rule.groups, dimensionSamplers, definitions, load);
        }
        return new Data(frozenBlocks, frozenColors, frozenNames, frozenValues, frozenBiome,
            Map.copyOf(particles), Map.copyOf(particleModifiers), Map.copyOf(frozenBlockEmitters),
            Map.copyOf(frozenTagBlockEmitters), frozenSuppressBreak, frozenSuppressTagBreak,
            Map.copyOf(frozenEntityEmitters), List.copyOf(biomeRules), Map.copyOf(biomeSamplers),
            frozenFluids, List.copyOf(dimensionRules), Map.copyOf(dimensionSamplers),
            definitions.size(), modifierCount, colors.size(),
            particles.size(), emitterCount, biomeRules.size(), VBVPolytoneMeta.entries().size(),
            selectedOverlays, List.copyOf(notes));
    }

    // ------------------------------------------------------------------------------------------------
    // Block tint hook.

    /**
     * The colour a block face should use instead of {@code original}. Called from the patched
     * {@code ModelBlockRenderer.computeTintColor} for every tinted quad, and returns
     * {@code original} unchanged when no modifier matches.
     */
    public static int tint(BlockAndTintGetter level, BlockState state, BlockPos pos, int tintIndex, int original) {
        Data current = data;
        if (!enabled || state == null || current.blocks.isEmpty()) return original;
        Tint tint = null;
        Rule rule = current.blocks.get(state.getBlock());
        if (rule != null) tint = rule.tint(tintIndex);
        if (tint == null) return original;
        try {
            return tint.color(level, state, pos, original);
        } catch (Throwable t) {
            return original;
        }
    }

    /**
     * The colour of a fluid face, from a {@code fluid_modifiers} rule. Called from the patched
     * {@code FluidRenderer.tesselate}; returns {@code original} when no rule matches.
     */
    public static int fluidColor(BlockAndTintGetter level, BlockState state, BlockPos pos, int original) {
        Data current = data;
        if (!enabled || state == null || current.fluidTints.isEmpty()) return original;
        Tint tint = fluidTint(current, state);
        if (tint == null) return original;
        try {
            return tint.color(level, state, pos, original);
        } catch (Throwable ignored) {
            return original;
        }
    }

    /** A fluid_modifiers tint for this block's fluid, or null. Water is the usual case. */
    private static Tint fluidTint(Data current, BlockState state) {
        try {
            Identifier key = BuiltInRegistries.FLUID.getKey(state.getFluidState().getType());
            return key == null ? null : current.fluidTints.get(key.toString());
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Biome colour hooks.

    public static int grassColor(BlockAndTintGetter level, BlockPos pos, int original) {
        return biomeTint("grass", level, pos, original);
    }

    public static int foliageColor(BlockAndTintGetter level, BlockPos pos, int original) {
        return biomeTint("foliage", level, pos, original);
    }

    public static int dryFoliageColor(BlockAndTintGetter level, BlockPos pos, int original) {
        return biomeTint("dry_foliage", level, pos, original);
    }

    public static int waterColor(BlockAndTintGetter level, BlockPos pos, int original) {
        return biomeTint("water", level, pos, original);
    }

    /**
     * Water's own colour is asked for by biome, without a position, from the patched
     * {@code Biome.getWaterColor}. Only a colormap that does not read the position can be used
     * there; anything else keeps the vanilla colour.
     */
    public static int waterBiomeColor(Biome biome, int original) {
        Data current = data;
        if (!enabled || biome == null) return original;
        Tint tint = current.biomeTints.get("water");
        if (tint == null) return original;
        if (tint.sampler == null) return tint.constant != Integer.MIN_VALUE ? tint.constant : original;
        if (tint.sampler.map.usesPosition()) return original;
        try {
            return VBVPolytoneCore.sample(tint.sampler.map, tint.sampler.pixels, tint.sampler.width,
                tint.sampler.height, new Env(biome, 0, 0, 0, null, original, biomeId(biome)), original);
        } catch (Throwable t) {
            return original;
        }
    }

    private static int biomeTint(String name, BlockAndTintGetter level, BlockPos pos, int original) {
        Data current = data;
        if (!enabled || level == null || pos == null) return original;
        Tint tint = current.biomeTints.get(name);
        if (tint == null) return original;
        // A biome colour set to a vanilla biome colour would call back into this same overridden
        // BiomeColors method and recurse, so the original (already that colour) is left alone.
        if (tint.vanilla != 0) return original;
        try {
            return tint.color(level, null, pos, original);
        } catch (Throwable t) {
            return original;
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Pack overlays and biome environment attributes.

    /**
     * Adds the overlay directories selected by Polytone's {@code polytone_condition} to the
     * vanilla overlay list. Polytone overlays use {@code formats: [0, 0]}, which vanilla never
     * selects by version, so they are invisible without this pass.
     */
    public static List<String> polytoneOverlays(PackResources pack, PackType type) {
        if (pack == null || type != PackType.CLIENT_RESOURCES) return List.of();
        try {
            var supplier = pack.getRootResource(PackResources.PACK_META);
            if (supplier == null) return List.of();
            JsonElement root;
            try (var stream = supplier.get()) {
                root = JsonParser.parseString(new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
            JsonObject meta = object(root);
            if (meta == null) return List.of();

            // Config defaults must exist before any condition is evaluated. The callback supplies
            // one entry at a time; saved browser values win over the pack defaults.
            for (String namespace : pack.getNamespaces(PackType.CLIENT_RESOURCES)) {
                pack.listResources(PackType.CLIENT_RESOURCES, namespace, "polytone/config_entries", (id, entry) -> {
                    try (var stream = entry.get()) {
                        JsonObject json = object(JsonParser.parseString(new String(stream.readAllBytes(),
                            java.nio.charset.StandardCharsets.UTF_8)));
                        VBVPolytoneMeta.ConfigEntry config = VBVPolytoneMeta.parseConfig(id.toString(), json);
                        if (config != null) {
                            VBVPolytoneMeta.register(config);
                            String saved = VBVConfigStore.readString("polytone.config." + config.id, null);
                            if (saved != null) VBVPolytoneMeta.restore(config.id, saved);
                        }
                    } catch (Throwable ignored) {
                    }
                });
            }
            List<String> selected = VBVPolytoneMeta.activeOverlays(meta);
            selectedOverlays = selected.size();
            if (!selected.isEmpty()) log(selected.size() + " conditional Polytone overlay(s) selected");
            return List.copyOf(selected);
        } catch (Throwable t) {
            log("could not read pack overlays: " + t);
            return List.of();
        }
    }

    /** Combines the vanilla overlays with Polytone's conditional ones. */
    public static List<String> polytoneOverlays(PackResources pack, PackType type, List<String> vanilla) {
        List<String> selected = polytoneOverlays(pack, type);
        if (selected.isEmpty()) return vanilla;
        List<String> out = new ArrayList<>(vanilla == null ? List.of() : vanilla);
        int applied = 0;
        for (String overlay : selected) {
            // A shader-named overlay usually carries a post shader this port cannot apply. Keep
            // it out of the stack; core shaders in the other overlays are compiled by the engine.
            if (overlay.toLowerCase(Locale.ROOT).contains("shader")) {
                log("shader overlay '" + overlay + "' skipped (post shaders are not ported)");
                continue;
            }
            if (!out.contains(overlay)) {
                out.add(overlay);
                applied++;
            }
        }
        selectedOverlays = applied;
        return List.copyOf(out);
    }

    /**
     * 26.4.1: {@code Pack.readPackMetadata} only holds the pack's metadata view at that point, which
     * can read {@code pack.mcmeta} but cannot list files. The config entries under
     * {@code polytone/config_entries} are read later by {@link #reload(ResourceManager)}, so this
     * overload only adds the overlays selected by {@code polytone_condition}.
     */
    public static List<String> polytoneOverlays(net.minecraft.server.packs.PackMetadataResources pack, PackType type, List<String> vanilla) {
        if (pack == null || type != PackType.CLIENT_RESOURCES) return vanilla;
        try {
            var supplier = pack.getRootResource("pack.mcmeta");
            if (supplier == null) return vanilla;
            JsonElement root;
            try (var stream = supplier.get()) {
                root = JsonParser.parseString(new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
            JsonObject meta = object(root);
            if (meta == null) return vanilla;
            List<String> selected = VBVPolytoneMeta.activeOverlays(meta);
            if (selected.isEmpty()) return vanilla;
            List<String> out = new ArrayList<>(vanilla == null ? List.of() : vanilla);
            int applied = 0;
            for (String overlay : selected) {
                if (overlay.toLowerCase(Locale.ROOT).contains("shader")) {
                    log("shader overlay '" + overlay + "' skipped (post shaders are not ported)");
                    continue;
                }
                if (!out.contains(overlay)) {
                    out.add(overlay);
                    applied++;
                }
            }
            selectedOverlays = applied;
            return List.copyOf(out);
        } catch (Throwable t) {
            log("could not read pack overlays: " + t);
            return vanilla;
        }
    }

    /**
     * A dimension modifier's {@code rain} or {@code thunder} group can say {@code REMOVE} for an
     * attribute. That removes the vanilla weather layer, which is how the pack keeps its own sky
     * colour instead of letting rain darken it a second time. Called from the patched
     * {@code WeatherAttributes.addLayer}.
     */
    public static boolean weatherRemoved(Level level, EnvironmentAttribute<?> attribute) {
        Data current = data;
        if (!enabled || current == null || current.dimensionModifiers.isEmpty() || attribute == null || level == null) return false;
        Identifier key = BuiltInRegistries.ENVIRONMENT_ATTRIBUTE.getKey(attribute);
        String name = key == null ? null : VBVPolytoneBiomes.normalize(key.getPath());
        if (name == null) return false;
        String dimension = level.dimension().identifier().toString();
        boolean rain = level.getRainLevel(1.0F) > 0.0F;
        boolean thunder = level.getThunderLevel(1.0F) > 0.0F;
        if (!rain && !thunder) return false;
        for (DimensionRule rule : current.dimensionModifiers) {
            if (VBVPolytoneBiomes.removes(rule.targets, rule.rainRemoved, rule.thunderRemoved,
                dimension, rain, thunder, name)) {
                return true;
            }
        }
        return false;
    }

    private static DimensionRule parseDimensionRule(String path, JsonObject json) {
        String id = VBVPolytoneCore.fileId(path);
        if (id == null || json == null) return null;
        DimensionRule rule = new DimensionRule();
        rule.id = id;
        for (String target : VBVPolytoneBiomes.strings(json.get("targets"))) {
            if (rule.targets.size() >= VBVPolytoneBiomes.MAX_TARGETS) break;
            String normalized = VBVPolytoneCore.id(target);
            if (normalized != null) rule.targets.add(normalized);
        }
        if (rule.targets.isEmpty()) rule.targets.add(id);
        JsonObject groups = object(json.get("attributes_modifiers"));
        if (groups == null) groups = object(json.get("attributes"));
        if (groups == null) return rule;
        rule.groups.putAll(VBVPolytoneBiomes.parseGroups(groups));
        rule.rainRemoved.addAll(VBVPolytoneBiomes.removed(groups, "rain"));
        rule.thunderRemoved.addAll(VBVPolytoneBiomes.removed(groups, "thunder"));
        return rule;
    }

    /**
     * A modifier's environment attribute value, or {@code vanilla}. This is sampled after the
     * vanilla layers, so a modifier here operates on the final value rather than on the layer it
     * would sit next to in Polytone; the visual result for the usual override/multiply values is
     * the same, and the screen says so.
     */
    public static <T> T attribute(Level level, Vec3 position, EnvironmentAttribute<T> attribute, T vanilla) {
        Data current = data;
        if (!enabled || level == null || position == null || attribute == null
            || (current.biomeModifiers.isEmpty() && current.dimensionModifiers.isEmpty())) {
            return vanilla;
        }
        Identifier key = BuiltInRegistries.ENVIRONMENT_ATTRIBUTE.getKey(attribute);
        if (key == null) return vanilla;
        String name = key.getPath();
        String biome = level.getBiome(BlockPos.containing(position)).unwrapKey()
            .map(k -> k.identifier().toString()).orElse("");
        Object value = vanilla;
        for (VBVPolytoneBiomes.Rule rule : current.biomeModifiers) {
            if (!rule.targets.contains(biome)) continue;
            if (hasRemove(rule.groups.get("base"), name)) value = attribute.defaultValue();
            value = applyGroup(value, name, rule.groups.get("base"), rule.id, level, position,
                current.biomeSamplers);
            value = applyGroup(value, name, rule.groups.get("post_process"), rule.id, level, position,
                current.biomeSamplers);
        }
        String dimension = level.dimension().identifier().toString();
        boolean rain = level.getRainLevel(1.0F) > 0.0F;
        boolean thunder = level.getThunderLevel(1.0F) > 0.0F;
        for (DimensionRule rule : current.dimensionModifiers) {
            if (!rule.targets.contains(dimension)) continue;
            // A base REMOVE deletes the vanilla dimension layer. This hook runs after the layers,
            // so the closest equivalent is the attribute's own default value.
            if (hasRemove(rule.groups.get("base"), name)) value = attribute.defaultValue();
            value = applyGroup(value, name, rule.groups.get("base"), rule.id, level, position,
                current.dimensionSamplers);
            if (rain) {
                value = applyGroup(value, name, rule.groups.get("rain"), rule.id, level, position,
                    current.dimensionSamplers);
            }
            if (thunder) {
                value = applyGroup(value, name, rule.groups.get("thunder"), rule.id, level, position,
                    current.dimensionSamplers);
            }
            value = applyGroup(value, name, rule.groups.get("post_process"), rule.id, level, position,
                current.dimensionSamplers);
        }
        if (value == vanilla) return vanilla;
        try {
            @SuppressWarnings("unchecked")
            T cast = (T) value;
            return cast;
        } catch (Throwable ignored) {
            return vanilla;
        }
    }

    private static boolean hasRemove(Map<String, List<VBVPolytoneBiomes.Modifier>> group, String attribute) {
        if (group == null) return false;
        List<VBVPolytoneBiomes.Modifier> modifiers = group.get(attribute);
        if (modifiers == null) return false;
        for (VBVPolytoneBiomes.Modifier modifier : modifiers) {
            if (modifier.remove) return true;
        }
        return false;
    }

    private static Object applyGroup(Object value, String attribute,
                                     Map<String, List<VBVPolytoneBiomes.Modifier>> group,
                                     String ruleId, Level level, Vec3 position,
                                     Map<String, Sampler> samplers) {
        if (group == null || group.isEmpty()) return value;
        List<VBVPolytoneBiomes.Modifier> modifiers = group.get(attribute);
        if (modifiers == null) return value;
        for (VBVPolytoneBiomes.Modifier modifier : modifiers) {
            if (modifier.remove) continue; // REMOVE only matters to the vanilla weather layer
            try {
                if (VBVPolytoneBiomes.isColor(attribute)) {
                    int original = value instanceof Integer number ? number : 0;
                    Integer argument = VBVPolytoneCore.color(modifier.argument);
                    if (argument == null) {
                        Sampler sampler = samplers.get(samplerKey(ruleId, attribute, modifier.argument));
                        if (sampler != null) {
                            argument = sample(sampler, level, BlockPos.containing(position), original);
                        }
                    }
                    if (argument == null) continue;
                    value = applyColor(modifier.modifier, original, argument);
                } else if (VBVPolytoneBiomes.isNumber(attribute)) {
                    double original = value instanceof Number number ? number.doubleValue() : 0.0D;
                    double argument = attributeNumber(level, position, modifier.argument, original);
                    if (!Double.isFinite(argument)) continue;
                    value = (float) applyNumber(modifier.modifier, original, argument);
                }
            } catch (Throwable ignored) {
            }
        }
        return value;
    }

    private static int applyColor(String operation, int current, int argument) {
        return switch (operation == null ? "" : operation) {
            case "add" -> colorChannels(current, argument, (a, b) -> clampChannel(a + b));
            case "subtract" -> colorChannels(current, argument, (a, b) -> clampChannel(a - b));
            case "multiply" -> colorChannels(current, argument, (a, b) -> clampChannel(a * b / 255));
            case "minimum" -> colorChannels(current, argument, Math::min);
            case "maximum" -> colorChannels(current, argument, Math::max);
            default -> argument;
        };
    }

    private static int colorChannels(int a, int b, java.util.function.IntBinaryOperator operation) {
        int aa = (a >>> 24) & 0xFF;
        int ar = (a >>> 16) & 0xFF;
        int ag = (a >>> 8) & 0xFF;
        int ab = a & 0xFF;
        int ba = (b >>> 24) & 0xFF;
        int br = (b >>> 16) & 0xFF;
        int bg = (b >>> 8) & 0xFF;
        int bb = b & 0xFF;
        return (operation.applyAsInt(aa, ba) << 24) | (operation.applyAsInt(ar, br) << 16)
            | (operation.applyAsInt(ag, bg) << 8) | operation.applyAsInt(ab, bb);
    }

    private static int clampChannel(int value) {
        return Math.max(0, Math.min(255, value));
    }

    private static double applyNumber(String operation, double current, double argument) {
        return switch (operation == null ? "" : operation) {
            case "add" -> current + argument;
            case "subtract" -> current - argument;
            case "multiply" -> current * argument;
            case "minimum" -> Math.min(current, argument);
            case "maximum" -> Math.max(current, argument);
            default -> argument;
        };
    }

    private static String samplerKey(String rule, String attribute, String argument) {
        return rule + "\u0000" + attribute + "\u0000" + argument;
    }

    private static void collectAttributeSamplers(String ruleId,
                                                 Map<String, Map<String, List<VBVPolytoneBiomes.Modifier>>> groups,
                                                 Map<String, Sampler> out,
                                                 Map<String, JsonElement> definitions, Load load) {
        for (Map.Entry<String, Map<String, List<VBVPolytoneBiomes.Modifier>>> group : groups.entrySet()) {
            for (Map.Entry<String, List<VBVPolytoneBiomes.Modifier>> attribute : group.getValue().entrySet()) {
                if (!VBVPolytoneBiomes.isColor(attribute.getKey())) continue;
                for (VBVPolytoneBiomes.Modifier modifier : attribute.getValue()) {
                    if (modifier.remove || VBVPolytoneCore.color(modifier.argument) != null) continue;
                    Sampler sampler = attributeSampler(modifier.argument, definitions, load);
                    if (sampler != null) {
                        out.put(samplerKey(ruleId, attribute.getKey(), modifier.argument), sampler);
                    }
                }
            }
        }
    }

    /** The sampler for a colormap reference, or null when the argument is an expression. */
    private static Sampler attributeSampler(String argument, Map<String, JsonElement> definitions, Load load) {
        String reference = VBVPolytoneCore.id(argument);
        JsonElement definition = reference == null ? null : definitions.get(reference);
        if (definition == null) return null;
        Map<Integer, Tint> resolved = resolveSet(definition, colormapBase(reference), definitions, load, 1);
        Tint tint = resolved.get(-1);
        if (tint == null) tint = resolved.get(0);
        return tint == null ? null : tint.sampler;
    }

    /**
     * A fluid modifier's tint, keyed by fluid id. A lone PNG uses the default temperature/downfall
     * sampler; JSON supports {@code colormap} and {@code targets}. Water fog is not tinted.
     */
    private static void parseFluidModifier(String path, JsonObject json,
                                           Map<String, JsonElement> definitions,
                                           Set<String> filePaths, Load load,
                                           Map<String, Tint> out) {
        if (json == null || out.size() >= MAX_FLUID_MODIFIERS) return;
        String id = VBVPolytoneCore.fileId(path);
        if (id == null) return;
        String stem = path.substring(FLUID_MODIFIERS.length(), path.length() - ".json".length());
        String base = id.substring(0, id.indexOf(':')) + ":" + path.substring(0, path.length() - ".json".length());
        Map<Integer, Tint> tints = new LinkedHashMap<>();
        JsonElement colormap = json.get("colormap");
        if (colormap != null && !colormap.isJsonNull()) {
            tints.putAll(resolveSet(colormap, base, definitions, load, 0));
        } else {
            for (int tint : VBVPolytoneCore.implicitTints(filePaths, base, VBVPolytoneCore.MAX_TINT_INDEX)) {
                tints.putAll(resolveImplicit(base, tint, load));
            }
        }
        Tint tint = tints.get(-1);
        if (tint == null) tint = tints.get(0);
        if (tint != null) {
            List<String> targets = VBVPolytoneBiomes.strings(json.get("targets"));
            if (targets.isEmpty()) targets = List.of(id.substring(0, id.indexOf(':')) + ":" + stem);
            for (String target : targets) {
                String normalized = VBVPolytoneCore.id(target);
                if (normalized != null && out.size() < MAX_FLUID_MODIFIERS) out.putIfAbsent(normalized, tint);
            }
        }
        if (json.has("fog_colormap") || json.has("fog_radius") || json.has("fog_fade")) {
            load.note("fluid fog overrides in " + id + " are not ported; the liquid tint is");
        }
    }

    private static double attributeNumber(Level level, Vec3 position, String expression, double current) {
        VBVPolytoneExpr.Program program = attributeProgram(expression);
        if (program == null) return Double.NaN;
        try {
            return program.eval(new AttributeContext(level, position, current)).number();
        } catch (Throwable ignored) {
            return Double.NaN;
        }
    }

    /** Fog expressions are evaluated every probe; compile each distinct one once. */
    private static VBVPolytoneExpr.Program attributeProgram(String expression) {
        if (expression == null || expression.isBlank()) return null;
        synchronized (ATTRIBUTE_PROGRAMS) {
            if (ATTRIBUTE_PROGRAMS.size() > 256) ATTRIBUTE_PROGRAMS.clear();
            VBVPolytoneExpr.Program cached = ATTRIBUTE_PROGRAMS.get(expression);
            if (cached != null) return cached;
            VBVPolytoneExpr.Program program = VBVPolytoneExpr.compileOrNull(expression);
            if (program != null) ATTRIBUTE_PROGRAMS.put(expression, program);
            return program;
        }
    }

    private static int sample(Sampler sampler, Level level, BlockPos pos, int fallback) {
        if (!(level instanceof ClientLevel client)) return fallback;
        try {
            return VBVPolytoneCore.sample(sampler.map, sampler.pixels, sampler.width, sampler.height,
                new AttributeEnv(client, pos), fallback);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static String biomeId(Biome biome) {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.level == null ? null : biomeId(minecraft.level, biome);
    }

    private static String biomeId(Level level, Biome biome) {
        if (level == null || biome == null) return null;
        try {
            Identifier id = level.registryAccess().lookupOrThrow(Registries.BIOME).getKey(biome);
            return id == null ? null : id.toString();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static double clamp01(double value) {
        return Math.max(0.0D, Math.min(1.0D, value));
    }

    // ------------------------------------------------------------------------------------------------
    // Map colour hook.

    /**
     * The map colour of a block, with Polytone's {@code map_color} and {@code map.*} overrides.
     * Used by the world map and minimap painter.
     */
    public static int mapColor(Block block, int materialId, int fallback) {
        Data current = data;
        if (!enabled || block == null) return fallback;
        Identifier key = BuiltInRegistries.BLOCK.getKey(block);
        String id = key == null ? null : key.toString();
        if (id == null) return fallback;
        Integer direct = current.mapColorValues.get(id);
        if (direct != null) return direct;
        String target = current.mapColorNames.get(id);
        int palette = target == null ? materialId : VBVPolytoneCore.materialId(target);
        Integer custom = VBVPolytoneCore.mapColor(current.colors, palette);
        if (custom != null) return custom;
        if (target != null && palette >= 0) return MapColor.byId(palette).col;
        return fallback;
    }

    // ------------------------------------------------------------------------------------------------
    // Block and entity particle emitters.

    /** Called once for every random block sample the client animates. */
    public static void blockAnimateTick(ClientLevel level, BlockPos pos, BlockState state, RandomSource random) {
        Data current = data;
        if (!enabled || level == null || pos == null || state == null
            || (current.blockEmitters.isEmpty() && current.tagBlockEmitters.isEmpty())) return;
        List<VBVPolytoneParticles.Emitter> emitters = blockEmitters(current, state);
        if (emitters.isEmpty()) return;
        for (VBVPolytoneParticles.Emitter emitter : emitters) {
            if (!"animate_tick".equals(emitter.tickSource)) continue;
            spawnEmitter(level, emitter, pos, state, random, null);
        }
    }

    /**
     * Called when a block is destroyed; only {@code tick_source: block_broken} emitters run.
     * Returns true when the pack asked for the vanilla break particles to be suppressed.
     */
    public static boolean blockBroken(ClientLevel level, BlockPos pos, BlockState state) {
        Data current = data;
        if (!enabled || level == null || pos == null || state == null) return false;
        boolean suppress = current.suppressBreak.contains(state.getBlock());
        if (!suppress) {
            for (TagKey<Block> tag : current.suppressTagBreak) {
                if (state.is(tag)) {
                    suppress = true;
                    break;
                }
            }
        }
        List<VBVPolytoneParticles.Emitter> emitters = blockEmitters(current, state);
        for (VBVPolytoneParticles.Emitter emitter : emitters) {
            if (!"block_broken".equals(emitter.tickSource)) continue;
            spawnEmitter(level, emitter, pos, state, level.getRandom(), null);
        }
        return suppress;
    }

    private static List<VBVPolytoneParticles.Emitter> blockEmitters(Data current, BlockState state) {
        List<VBVPolytoneParticles.Emitter> direct = current.blockEmitters.get(state.getBlock());
        if (current.tagBlockEmitters.isEmpty()) return direct == null ? List.of() : direct;
        List<VBVPolytoneParticles.Emitter> out = direct == null ? null : new ArrayList<>(direct);
        for (Map.Entry<TagKey<Block>, List<VBVPolytoneParticles.Emitter>> entry : current.tagBlockEmitters.entrySet()) {
            if (!state.is(entry.getKey())) continue;
            if (out == null) out = new ArrayList<>();
            out.addAll(entry.getValue());
        }
        return out == null ? List.of() : out;
    }

    /** Entity emitters are sampled once per client tick. */
    static void entityTick(ClientLevel level) {
        Data current = data;
        if (!enabled || level == null || current.entityEmitters.isEmpty()) return;
        for (Entity entity : level.entitiesForRendering()) {
            if (entity == null || entity.isRemoved()) continue;
            Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
            if (id == null) continue;
            List<VBVPolytoneParticles.Emitter> emitters = current.entityEmitters.get(id.toString());
            if (emitters == null || emitters.isEmpty()) continue;
            BlockPos pos = entity.blockPosition();
            for (VBVPolytoneParticles.Emitter emitter : emitters) {
                spawnEmitter(level, emitter, pos, level.getBlockState(pos), level.getRandom(), entity);
            }
        }
    }

    /** Runs a custom particle definition's nested emitters. */
    static void spawnNested(ClientLevel level, VBVPolytoneParticles.Definition definition,
                            double x, double y, double z, double custom, int age, RandomSource random) {
        if (!enabled || definition == null || definition.emitters.isEmpty()) return;
        BlockPos pos = BlockPos.containing(x, y, z);
        for (VBVPolytoneParticles.Emitter emitter : definition.emitters) {
            if (!emitter.biomes.isEmpty() && !biomeMatches(level, pos, emitter.biomes)) continue;
            if (emitter.maxDistance > 0.0D
                && blockCenterDistanceSquared(pos) > emitter.maxDistance * emitter.maxDistance) continue;
            spawnAt(level, emitter, x, y, z, level.getBlockState(pos), random, null, custom, age);
        }
    }

    private static void spawnEmitter(ClientLevel level, VBVPolytoneParticles.Emitter emitter,
                                     BlockPos pos, BlockState state, RandomSource random, Entity entity) {
        if (emitter.maxDistance > 0.0D
            && blockCenterDistanceSquared(pos) > emitter.maxDistance * emitter.maxDistance) return;
        if (!emitter.biomes.isEmpty() && !biomeMatches(level, pos, emitter.biomes)) return;
        if (!predicateMatches(state, emitter.predicate)) return;
        double x = pos.getX();
        double y = pos.getY();
        double z = pos.getZ();
        if ("center".equals(emitter.spawnLocation)) {
            x += 0.5D;
            y += 0.5D;
            z += 0.5D;
        }
        if (entity != null) {
            x = entity.getX();
            y = entity.getY();
            z = entity.getZ();
        }
        spawnAt(level, emitter, x, y, z, state, random, entity, 0.0D, 0);
    }

    private static void spawnAt(ClientLevel level, VBVPolytoneParticles.Emitter emitter,
                                double originX, double originY, double originZ, BlockState state,
                                RandomSource random, Entity entity, double parentCustom, int parentAge) {
        EmitterContext context = new EmitterContext(level, originX, originY, originZ, state, random, emitter, parentAge);
        context.custom = parentCustom;
        double chance = context.eval(emitter.chance, 1.0D);
        if (!Double.isFinite(chance) || chance <= 0.0D || random.nextDouble() >= chance) return;
        int count = 1;
        if (emitter.count != null) {
            double value = context.eval(emitter.count, 1.0D);
            if (Double.isFinite(value)) count = Math.max(1, Math.min(64, (int) value));
        }
        for (int i = 0; i < count; i++) {
            double x = originX + context.eval(emitter.x, 0.0D);
            double y = originY + context.eval(emitter.y, 0.0D);
            double z = originZ + context.eval(emitter.z, 0.0D);
            double xd = context.eval(emitter.dx, 0.0D);
            double yd = context.eval(emitter.dy, 0.0D);
            double zd = context.eval(emitter.dz, 0.0D);
            double roll = context.eval(emitter.roll, Double.NaN);
            BlockPos target = BlockPos.containing(x, y, z);
            if (!predicateMatches(level.getBlockState(target), emitter.predicate)) continue;
            // Polytone's GPU 'area' turns one spawn into several quads around the point. The CPU
            // runtime does not have the GPU instancing path, but the same spread is cheap here.
            VBVPolytoneParticles.Definition area = data.particles.get(emitter.particle);
            int copies = area == null ? 1 : Math.max(1, Math.min(1024, area.areaCount));
            double[] box = area == null ? null : area.areaSize;
            for (int copy = 0; copy < copies; copy++) {
                double ax = x;
                double ay = y;
                double az = z;
                if (box != null) {
                    if (box.length > 0) ax += (random.nextDouble() - 0.5D) * box[0];
                    if (box.length > 1) ay += (random.nextDouble() - 0.5D) * box[1];
                    if (box.length > 2) az += (random.nextDouble() - 0.5D) * box[2];
                }
                spawnOne(level, emitter.particle, ax, ay, az, xd, yd, zd, roll, random);
            }
        }
    }

    /** Spawns one custom or vanilla particle. */
    static void spawnOne(ClientLevel level, String particleId, double x, double y, double z,
                         double xd, double yd, double zd, double roll, RandomSource random) {
        if (particleId == null) return;
        try {
            VBVPolytoneParticles.Definition definition = data.particles.get(particleId);
            if (definition != null) {
                // A replacement for a vanilla particle that has no custom texture list keeps the
                // vanilla sprite. Emitters have no template particle, so spawn the vanilla type;
                // the ParticleEngine hook then applies the pack's particle_modifier.
                if (definition.textures == null || definition.textures.isEmpty()) {
                    Identifier vanillaId = Identifier.tryParse(particleId);
                    if (vanillaId != null) {
                        var type = BuiltInRegistries.PARTICLE_TYPE.getOptional(vanillaId).orElse(null);
                        if (type instanceof ParticleOptions options) {
                            level.addParticle(options, x, y, z, xd, yd, zd);
                            return;
                        }
                    }
                }
                if (!reserveParticle(definition)) return;
                Particle particle;
                try {
                    particle = new VBVPolytoneParticle(level, x, y, z, xd, yd, zd, roll, definition, random, null);
                } catch (Throwable t) {
                    releaseParticle(definition);
                    throw t;
                }
                Minecraft.getInstance().particleEngine.add(particle);
                return;
            }
            Identifier id = Identifier.tryParse(particleId);
            if (id == null) return;
            var type = BuiltInRegistries.PARTICLE_TYPE.getOptional(id).orElse(null);
            if (type instanceof ParticleOptions options) {
                level.addParticle(options, x, y, z, xd, yd, zd);
            }
        } catch (Throwable t) {
            log("particle '" + particleId + "' could not spawn: " + t);
        }
    }

    private static double blockCenterDistanceSquared(BlockPos pos) {
        double dx = pos.getX() + 0.5D - playerX();
        double dy = pos.getY() + 0.5D - playerY();
        double dz = pos.getZ() + 0.5D - playerZ();
        return dx * dx + dy * dy + dz * dz;
    }

    private static boolean biomeMatches(ClientLevel level, BlockPos pos, List<String> biomes) {
        if (biomes.isEmpty()) return true;
        String biome = level.getBiome(pos).unwrapKey().map(k -> k.identifier().toString()).orElse("");
        for (String allowed : biomes) {
            if (allowed.equals(biome)) return true;
        }
        return false;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static boolean predicateMatches(BlockState state, VBVPolytoneParticles.Predicate predicate) {
        if (predicate == null || state == null) return true;
        Identifier stateId = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (stateId == null) return false;
        if (predicate.isBlockMatch()) {
            return predicate.block == null || predicate.block.equals(stateId.toString());
        }
        if (predicate.isStateMatch()) {
            if (predicate.stateName != null && !predicate.stateName.equals(stateId.toString())) return false;
            for (Map.Entry<String, String> entry : predicate.properties.entrySet()) {
                Property property = state.getBlock().getStateDefinition().getProperty(entry.getKey());
                if (property == null) return false;
                Object value = state.getValue(property);
                if (!entry.getValue().equalsIgnoreCase(String.valueOf(value))) return false;
            }
            return true;
        }
        return true;
    }

    /** Expression context for a block/entity emitter. */
    private static final class EmitterContext extends VBVPolytoneExpr.BaseContext {
        private final ClientLevel level;
        private final double x;
        private final double y;
        private final double z;
        private final BlockState state;
        private final RandomSource random;
        private final VBVPolytoneParticles.Emitter emitter;
        private final int age;
        private double custom;

        EmitterContext(ClientLevel level, double x, double y, double z, BlockState state,
                       RandomSource random, VBVPolytoneParticles.Emitter emitter, int age) {
            this.level = level;
            this.x = x;
            this.y = y;
            this.z = z;
            this.state = state;
            this.random = random;
            this.emitter = emitter;
            this.age = age;
        }

        double eval(VBVPolytoneExpr.Program program, double fallback) {
            if (program == null) return fallback;
            double value = program.eval(this).number();
            return Double.isFinite(value) ? value : fallback;
        }

        @Override
        protected double rand() {
            return random.nextDouble();
        }

        @Override
        public VBVPolytoneExpr.Val variable(String name) {
            String key = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
            BlockPos pos = BlockPos.containing(x, y, z);
            return switch (key) {
                case "o", "object" -> VBVPolytoneExpr.Val.object("o");
                case "p", "player" -> VBVPolytoneExpr.Val.object("p");
                case "g", "global" -> VBVPolytoneExpr.Val.object("g");
                case "r", "random" -> VBVPolytoneExpr.Val.object("r");
                case "pos_x" -> VBVPolytoneExpr.Val.number(Math.floor(x));
                case "pos_y" -> VBVPolytoneExpr.Val.number(Math.floor(y));
                case "pos_z" -> VBVPolytoneExpr.Val.number(Math.floor(z));
                case "x" -> VBVPolytoneExpr.Val.number(x);
                case "y" -> VBVPolytoneExpr.Val.number(y);
                case "z" -> VBVPolytoneExpr.Val.number(z);
                case "custom" -> VBVPolytoneExpr.Val.number(custom);
                case "age" -> VBVPolytoneExpr.Val.number(age);
                case "lifetime" -> VBVPolytoneExpr.Val.number(20);
                case "distance_squared" -> {
                    double dx = x - playerX();
                    double dy = y - playerY();
                    double dz = z - playerZ();
                    yield VBVPolytoneExpr.Val.number(dx * dx + dy * dy + dz * dz);
                }
                case "player_x" -> VBVPolytoneExpr.Val.number(playerX());
                case "player_y" -> VBVPolytoneExpr.Val.number(playerY());
                case "player_z" -> VBVPolytoneExpr.Val.number(playerZ());
                case "player_speed_squared" -> VBVPolytoneExpr.Val.number(playerSpeedSquared());
                case "day_time" -> VBVPolytoneExpr.Val.number(level.getOverworldClockTime());
                case "time" -> VBVPolytoneExpr.Val.number(level.getGameTime());
                case "rain" -> VBVPolytoneExpr.Val.number(level.getRainLevel(1.0F));
                case "sky_light" -> VBVPolytoneExpr.Val.number(level.hasChunkAt(pos) ? level.getBrightness(LightLayer.SKY, pos) : 15);
                case "render_distance" -> VBVPolytoneExpr.Val.number(renderDistance());
                default -> super.variable(name);
            };
        }

        @Override
        public VBVPolytoneExpr.Val function(String name, List<VBVPolytoneExpr.Val> args) {
            if ("config".equalsIgnoreCase(name)) {
                if (args == null || args.isEmpty()) return VBVPolytoneExpr.Val.string("");
                String id = VBVPolytoneCore.id(args.get(0).string());
                return id == null ? VBVPolytoneExpr.Val.string("") : VBVPolytoneMeta.valueAsVal(id);
            }
            return super.function(name, args);
        }

        @Override
        public VBVPolytoneExpr.Val member(VBVPolytoneExpr.Val target, String name, List<VBVPolytoneExpr.Val> args) {
            String token = target == null ? null : target.objectToken();
            String key = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
            if ("o".equals(token)) {
                BlockPos pos = BlockPos.containing(x, y, z);
                return switch (key) {
                    case "x" -> VBVPolytoneExpr.Val.number(x);
                    case "y" -> VBVPolytoneExpr.Val.number(y);
                    case "z" -> VBVPolytoneExpr.Val.number(z);
                    case "age" -> VBVPolytoneExpr.Val.number(age);
                    case "lifetime", "life" -> VBVPolytoneExpr.Val.number(20);
                    case "custom" -> VBVPolytoneExpr.Val.number(custom);
                    case "biome" -> VBVPolytoneExpr.Val.string(level.getBiome(pos).unwrapKey()
                        .map(k -> k.identifier().toString()).orElse(""));
                    case "skylight" -> VBVPolytoneExpr.Val.number(level.hasChunkAt(pos) ? level.getBrightness(LightLayer.SKY, pos) : 15);
                    case "blocklight" -> VBVPolytoneExpr.Val.number(level.hasChunkAt(pos) ? level.getBrightness(LightLayer.BLOCK, pos) : 0);
                    case "canseesky" -> VBVPolytoneExpr.Val.bool(level.canSeeSky(pos));
                    default -> VBVPolytoneExpr.Val.zero();
                };
            }
            if ("p".equals(token)) {
                return switch (key) {
                    case "x" -> VBVPolytoneExpr.Val.number(playerX());
                    case "y" -> VBVPolytoneExpr.Val.number(playerY());
                    case "z" -> VBVPolytoneExpr.Val.number(playerZ());
                    case "speedsq" -> VBVPolytoneExpr.Val.number(playerSpeedSquared());
                    case "onground" -> VBVPolytoneExpr.Val.bool(playerOnGround());
                    case "inwater" -> VBVPolytoneExpr.Val.bool(playerInWater());
                    default -> VBVPolytoneExpr.Val.zero();
                };
            }
            if ("g".equals(token) || "global".equals(token)) {
                return switch (key) {
                    case "rain" -> VBVPolytoneExpr.Val.number(level.getRainLevel(1.0F));
                    case "daytime" -> VBVPolytoneExpr.Val.number(level.getOverworldClockTime());
                    case "time" -> VBVPolytoneExpr.Val.number(level.getGameTime());
                    case "renderdistance" -> VBVPolytoneExpr.Val.number(renderDistance());
                    case "dimensiontype" -> VBVPolytoneExpr.Val.string(level.dimension().identifier().toString());
                    default -> VBVPolytoneExpr.Val.zero();
                };
            }
            if ("r".equals(token) || "random".equals(token)) {
                return switch (key) {
                    case "rand" -> {
                        if (args == null || args.isEmpty()) yield VBVPolytoneExpr.Val.number(random.nextDouble());
                        double min = args.get(0).number();
                        double max = args.size() > 1 ? args.get(1).number() : 1.0D;
                        yield VBVPolytoneExpr.Val.number(min + random.nextDouble() * (max - min));
                    }
                    case "gaussian" -> {
                        if (args == null || args.isEmpty()) yield VBVPolytoneExpr.Val.number(random.nextGaussian());
                        double mean = args.get(0).number();
                        double deviation = args.size() > 1 ? args.get(1).number() : 1.0D;
                        yield VBVPolytoneExpr.Val.number(mean + random.nextGaussian() * deviation);
                    }
                    case "randint" -> {
                        if (args == null || args.isEmpty()) yield VBVPolytoneExpr.Val.number(0);
                        double min = args.get(0).number();
                        double max = args.size() > 1 ? args.get(1).number() : min;
                        yield VBVPolytoneExpr.Val.number(min + Math.floor(random.nextDouble() * Math.max(1.0D, max - min)));
                    }
                    default -> VBVPolytoneExpr.Val.zero();
                };
            }
            return super.member(target, name, args);
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Particles and emitters.

    /** A custom particle definition, or null. */
    static VBVPolytoneParticles.Definition particleDefinition(String id) {
        return data.particles.get(id);
    }

    /** A particle modifier attached to a custom or vanilla particle id, or null. */
    static VBVPolytoneParticles.ParticleModifier particleModifier(String id) {
        return data.particleModifiers.get(id);
    }

    /** Reserves one slot in a definition's particle limit. */
    static boolean reserveParticle(VBVPolytoneParticles.Definition definition) {
        if (definition == null) return false;
        synchronized (ACTIVE_PARTICLES) {
            int active = ACTIVE_PARTICLES.getOrDefault(definition.id, 0);
            if (active >= definition.limit) return false;
            ACTIVE_PARTICLES.put(definition.id, active + 1);
            return true;
        }
    }

    static void releaseParticle(VBVPolytoneParticles.Definition definition) {
        if (definition == null) return;
        synchronized (ACTIVE_PARTICLES) {
            int active = ACTIVE_PARTICLES.getOrDefault(definition.id, 0);
            if (active <= 1) ACTIVE_PARTICLES.remove(definition.id);
            else ACTIVE_PARTICLES.put(definition.id, active - 1);
        }
    }

    /** Creates a Polytone custom particle for a particle id, or returns null for a vanilla id. */
    public static Particle createParticle(ParticleOptions options, ClientLevel level,
                                          double x, double y, double z,
                                          double xd, double yd, double zd,
                                          RandomSource random, Particle template) {
        Data current = data;
        if (!enabled || options == null || level == null) return null;
        Identifier id = BuiltInRegistries.PARTICLE_TYPE.getKey(options.getType());
        if (id == null) return null;
        VBVPolytoneParticles.Definition definition = current.particles.get(id.toString());
        if (definition == null) return null;
        if (!reserveParticle(definition)) return null;
        try {
            return new VBVPolytoneParticle(level, x, y, z, xd, yd, zd, Double.NaN, definition, random, template);
        } catch (Throwable t) {
            releaseParticle(definition);
            log("particle '" + definition.id + "' could not start: " + t);
            return null;
        }
    }

    /** Applies a particle_modifier to a vanilla particle after the provider creates it. */
    public static Particle modifyParticle(Particle particle, ParticleOptions options) {
        Data current = data;
        if (!enabled || particle == null || options == null) return particle;
        Identifier id = BuiltInRegistries.PARTICLE_TYPE.getKey(options.getType());
        if (id == null) return particle;
        VBVPolytoneParticles.ParticleModifier modifier = current.particleModifiers.get(id.toString());
        if (modifier == null || !modifier.requireMods.isEmpty()) return particle;
        if (modifier.filterBlock != null) {
            if (!(options instanceof net.minecraft.core.particles.BlockParticleOption block)) return particle;
            Identifier blockId = BuiltInRegistries.BLOCK.getKey(block.getState().getBlock());
            if (blockId == null || !modifier.filterBlock.equals(blockId.toString())) return particle;
        }
        try {
            if (particle instanceof SingleQuadParticle quad) {
                ModifierContext context = new ModifierContext(particle, modifier);
                if (modifier.size != null) {
                    double size = modifier.size.eval(context).number();
                    if (Double.isFinite(size)) quad.vbvSetQuadSize((float) Math.max(0.0D, Math.min(64.0D, size)));
                }
                float red = modifier.red == null ? quad.vbvRed() : (float) clamp01(modifier.red.eval(context).number());
                float green = modifier.green == null ? quad.vbvGreen() : (float) clamp01(modifier.green.eval(context).number());
                float blue = modifier.blue == null ? quad.vbvBlue() : (float) clamp01(modifier.blue.eval(context).number());
                if (modifier.colormap != null) {
                    int color = colormapColor(modifier.colormap, Minecraft.getInstance().level,
                        BlockPos.containing(quad.vbvX(), quad.vbvY(), quad.vbvZ()), 0xFFFFFFFF);
                    if (color != 0xFFFFFFFF) {
                        red = ((color >>> 16) & 0xFF) / 255.0F;
                        green = ((color >>> 8) & 0xFF) / 255.0F;
                        blue = (color & 0xFF) / 255.0F;
                    }
                }
                quad.setColor(red, green, blue);
                if (modifier.alpha != null) {
                    quad.vbvSetAlpha((float) clamp01(modifier.alpha.eval(context).number()));
                }
            }
        } catch (Throwable ignored) {
        }
        return particle;
    }

    /** The colour from a colormap id at a position, or {@code fallback}. */
    static int colormapColor(String id, ClientLevel level, BlockPos pos, int fallback) {
        Data current = data;
        if (!enabled || level == null || pos == null) return fallback;
        String key = VBVPolytoneCore.id(id);
        if (key == null) return fallback;
        // Polytone's built-in colormap names are vanilla biome queries, not pack files.
        switch (key) {
            case "minecraft:grass_color": return BiomeColors.getAverageGrassColor(level, pos);
            case "minecraft:foliage_color": return BiomeColors.getAverageFoliageColor(level, pos);
            case "minecraft:dry_foliage_color": return BiomeColors.getAverageDryFoliageColor(level, pos);
            case "minecraft:water_color": return BiomeColors.getAverageWaterColor(level, pos);
            case "minecraft:original": return 0xFFFFFFFF;
            default: break;
        }
        if (current.biomeSamplers.isEmpty()) return fallback;
        Sampler sampler = current.biomeSamplers.get("cm\u0000" + key);
        if (sampler == null) return fallback;
        return sample(sampler, level, pos, fallback);
    }

    static double playerX() {
        var player = Minecraft.getInstance().player;
        return player == null ? 0.0D : player.getX();
    }

    static double playerY() {
        var player = Minecraft.getInstance().player;
        return player == null ? 0.0D : player.getY();
    }

    static double playerZ() {
        var player = Minecraft.getInstance().player;
        return player == null ? 0.0D : player.getZ();
    }

    static double playerSpeedSquared() {
        var player = Minecraft.getInstance().player;
        return player == null ? 0.0D : player.getDeltaMovement().horizontalDistanceSqr();
    }

    static boolean playerOnGround() {
        var player = Minecraft.getInstance().player;
        return player != null && player.onGround();
    }

    static boolean playerInWater() {
        var player = Minecraft.getInstance().player;
        return player != null && player.isInWater();
    }

    static double renderDistance() {
        var minecraft = Minecraft.getInstance();
        return minecraft == null || minecraft.options == null ? 12.0D : minecraft.options.renderDistance().get();
    }

    // ------------------------------------------------------------------------------------------------
    // Reading one modifier.

    private static Map<Integer, Tint> resolveSet(JsonElement definition, String base,
                                                Map<String, JsonElement> definitions, Load load, int depth) {
        Map<Integer, Tint> out = new LinkedHashMap<>();
        if (definition == null || definition.isJsonNull() || depth > 4) return out;
        if (definition.isJsonObject() && VBVPolytoneCore.compound(definition.getAsJsonObject())) {
            for (Map.Entry<Integer, JsonElement> entry : VBVPolytoneCore.compoundEntries(definition.getAsJsonObject()).entrySet()) {
                Tint tint = resolveOne(entry.getValue(), base, entry.getKey(), definitions, load, depth);
                if (tint != null) out.put(entry.getKey(), tint);
            }
            return out;
        }
        // A reference to a standalone compound colormap keeps its per-tint entries.
        if (definition.isJsonPrimitive() && definition.getAsJsonPrimitive().isString()) {
            String reference = VBVPolytoneCore.id(definition.getAsString());
            JsonElement target = reference == null ? null : definitions.get(reference);
            if (target != null && target.isJsonObject() && VBVPolytoneCore.compound(target.getAsJsonObject())) {
                return resolveSet(target, colormapBase(reference), definitions, load, depth + 1);
            }
        }
        Tint tint = resolveOne(definition, base, -1, definitions, load, depth);
        if (tint != null) out.put(-1, tint);
        return out;
    }

    private static Tint resolveOne(JsonElement definition, String base, int tintIndex,
                                   Map<String, JsonElement> definitions, Load load, int depth) {
        if (definition == null || definition.isJsonNull()) return null;
        if (depth > 4) {
            load.note("the colormap reference chain starting at " + base + " is too long");
            return null;
        }
        if (definition.isJsonPrimitive() && definition.getAsJsonPrimitive().isNumber()) {
            return Tint.constant(definition.getAsInt());
        }
        if (definition.isJsonPrimitive() && definition.getAsJsonPrimitive().isString()) {
            String text = definition.getAsString().trim();
            if (text.startsWith("#") || text.regionMatches(true, 0, "0x", 0, 2)) {
                Integer direct = VBVPolytoneCore.color(text);
                if (direct != null) return Tint.constant(direct);
            }
            String builtinName = builtinName(text);
            if ("biome_sample".equals(builtinName) || "triangular_biome_sample".equals(builtinName)
                || "fixed".equals(builtinName)) {
                // biome_sample is temperature x downfall (not triangular); fixed is the 0,0 pixel.
                JsonObject defaults = "fixed".equals(builtinName)
                    ? defaults("0", "0", false)
                    : defaults("temperature", "downfall", "triangular_biome_sample".equals(builtinName));
                try {
                    VBVPolytoneCore.Colormap colormap = VBVPolytoneCore.colormap(defaults);
                    Sampler sampler = load.sampler(base, tintIndex, colormap);
                    if (sampler == null) {
                        load.note("no colormap texture next to " + base
                            + (tintIndex >= 0 ? "_" + tintIndex : "") + ".png for " + builtinName);
                        return null;
                    }
                    return Tint.sampler(sampler);
                } catch (IllegalArgumentException e) {
                    load.note("colormap at " + base + ": " + e.getMessage());
                    return null;
                }
            }
            Tint builtin = builtin(text);
            if (builtin != null) return builtin;
            String reference = VBVPolytoneCore.id(text);
            if (reference == null) {
                load.note("'" + text + "' is not a colormap id");
                return null;
            }
            JsonElement target = definitions.get(reference);
            if (target == null) {
                load.note("colormap '" + reference + "' was not found");
                return null;
            }
            if (target.isJsonObject() && VBVPolytoneCore.compound(target.getAsJsonObject())) {
                load.note("compound colormap '" + reference + "' cannot be used for one tint index");
                return null;
            }
            return resolveOne(target, colormapBase(reference), tintIndex, definitions, load, depth + 1);
        }
        if (!definition.isJsonObject()) {
            load.note("a colormap is not an object, a colour or a reference");
            return null;
        }
        JsonObject object = definition.getAsJsonObject();
        if (object.has("biome_blend") && !object.get("biome_blend").getAsBoolean()) {
            load.note("'biome_blend: false' is still blended at " + base);
        }
        try {
            VBVPolytoneCore.Colormap colormap = VBVPolytoneCore.colormap(object);
            Sampler sampler = load.sampler(base, tintIndex, colormap);
            if (sampler == null) {
                load.note("no colormap texture next to " + base + (tintIndex >= 0 ? "_" + tintIndex : "") + ".png");
                return null;
            }
            return Tint.sampler(sampler);
        } catch (IllegalArgumentException e) {
            load.note("colormap at " + base + ": " + e.getMessage());
            return null;
        }
    }

    /** Polytone's built-in colormap names; {@code null} when the name is a pack colormap id. */
    private static Tint builtin(String text) {
        String name = builtinName(text);
        if (name == null) return null;
        return switch (name) {
            case "grass_color" -> Tint.vanilla(Tint.VANILLA_GRASS);
            case "foliage_color" -> Tint.vanilla(Tint.VANILLA_FOLIAGE);
            case "dry_foliage_color" -> Tint.vanilla(Tint.VANILLA_DRY_FOLIAGE);
            case "water_color" -> Tint.vanilla(Tint.VANILLA_WATER);
            case "original" -> Tint.constant(0xFFFFFFFF);
            default -> null;
        };
    }

    private static String builtinName(String text) {
        String name = VBVPolytoneCore.key(text);
        int colon = name.indexOf(':');
        if (colon >= 0) {
            // Only minecraft: names are Polytone's built-ins; a pack may own "mypack:fixed".
            if (!"minecraft".equals(name.substring(0, colon))) return null;
            name = name.substring(colon + 1);
        }
        return switch (name) {
            case "grass_color", "foliage_color", "dry_foliage_color", "water_color", "original",
                 "biome_sample", "triangular_biome_sample", "fixed" -> name;
            default -> null;
        };
    }

    private static JsonObject defaults(String x, String y, boolean triangular) {
        JsonObject object = new JsonObject();
        object.addProperty("x_axis", x);
        object.addProperty("y_axis", y);
        object.addProperty("triangular", triangular);
        return object;
    }

    private static Map<Integer, Tint> resolveImplicit(String base, int tintIndex, Load load) {
        Map<Integer, Tint> out = new LinkedHashMap<>();
        if (!load.hasImplicit(base, tintIndex)) return out;
        JsonObject defaults = new JsonObject();
        try {
            VBVPolytoneCore.Colormap colormap = VBVPolytoneCore.colormap(defaults);
            Sampler sampler = load.implicitSampler(base, tintIndex, colormap);
            if (sampler != null) out.put(tintIndex, Tint.sampler(sampler));
        } catch (IllegalArgumentException e) {
            load.note("implicit colormap at " + base + ": " + e.getMessage());
        }
        return out;
    }

    /** A {@code biome_colors} value: a flat colour or a reference to a colormap in the colormaps folder. */
    private static Tint biomeTint(JsonElement definition, Map<String, JsonElement> definitions, Load load) {
        if (definition == null || definition.isJsonNull()) return null;
        Integer flat = colorElement(definition);
        if (flat != null) return Tint.constant(flat);
        if (!definition.isJsonPrimitive() || !definition.getAsJsonPrimitive().isString()) {
            load.note("inline biome colormaps are not read; put the colormap in polytone/colormaps and reference it");
            return null;
        }
        String name = builtinName(definition.getAsString());
        if (name != null) {
            if ("biome_sample".equals(name) || "triangular_biome_sample".equals(name) || "fixed".equals(name)) {
                load.note("'" + name + "' in biome_colors needs a texture next to it, which this client does not read; use a colormap in polytone/colormaps");
                return null;
            }
            return Tint.ORIGINAL;
        }
        String reference = VBVPolytoneCore.id(definition.getAsString());
        if (reference == null) {
            load.note("biome colormap '" + definition.getAsString() + "' is not a colormap id");
            return null;
        }
        JsonElement target = definitions.get(reference);
        if (target == null) {
            load.note("biome colormap '" + reference + "' was not found");
            return null;
        }
        Map<Integer, Tint> resolved = resolveSet(target, colormapBase(reference), definitions, load, 1);
        Tint tint = resolved.get(-1);
        if (tint == null) tint = resolved.get(0);
        if (tint == null) load.note("biome colormap '" + reference + "' has no texture for tint -1 or 0");
        return tint;
    }

    private static Integer colorElement(JsonElement element) {
        if (element == null || !element.isJsonPrimitive()) return null;
        if (element.getAsJsonPrimitive().isNumber()) return Integer.valueOf(element.getAsInt());
        if (element.getAsJsonPrimitive().isString()) return VBVPolytoneCore.color(element.getAsString());
        return null;
    }

    private static Integer tintSuffix(String text) {
        try {
            int value = Integer.parseInt(text);
            return value >= 0 && value <= VBVPolytoneCore.MAX_TINT_INDEX ? Integer.valueOf(value) : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static String colormapBase(String reference) {
        int colon = reference.indexOf(':');
        return colon < 0 ? "minecraft:polytone/colormaps/" + reference
            : reference.substring(0, colon) + ":polytone/colormaps/" + reference.substring(colon + 1);
    }

    /** Reads the texture list beside a custom particle definition, or its one explicit texture. */
    private static void readParticleTextures(ResourceManager manager, VBVPolytoneParticles.Definition definition,
                                             Identifier definitionId) throws IOException {
        if (definition.texture != null && !definition.texture.isEmpty()) {
            definition.textures.add(definition.texture);
            return;
        }
        String prefix = "polytone/custom_particles/";
        String path = definitionId.getPath().substring(prefix.length());
        if (path.endsWith(".json")) path = path.substring(0, path.length() - ".json".length());
        Identifier listId = Identifier.tryParse(definitionId.getNamespace() + ":particles/" + path + ".json");
        if (listId == null) return;
        Resource resource = manager.getResource(listId).orElse(null);
        if (resource == null) return;
        definition.textures.addAll(VBVPolytoneParticles.parseTextureList(object(json(resource))));
    }

    private static Identifier findTexture(String base, int tint, Map<Identifier, Resource> files) {
        if (tint >= 0) {
            Identifier indexed = pngId(base + "_" + tint);
            if (indexed != null && files.containsKey(indexed)) return indexed;
        }
        Identifier plain = pngId(base);
        return plain != null && files.containsKey(plain) ? plain : null;
    }

    private static Identifier pngId(String base) {
        return Identifier.tryParse(base + ".png");
    }

    private static Identifier fileId(String base) {
        return Identifier.tryParse(base);
    }

    private static Block block(String id) {
        Identifier identifier = Identifier.tryParse(id);
        return identifier == null ? null : BuiltInRegistries.BLOCK.getOptional(identifier).orElse(null);
    }

    // ------------------------------------------------------------------------------------------------
    // Resources.

    private static JsonElement json(Resource resource) throws IOException {
        String text = text(resource);
        if (text.length() > MAX_JSON_BYTES) throw new IOException("file is too large");
        return JsonParser.parseString(text);
    }

    private static JsonObject object(JsonElement element) {
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static String text(Resource resource) throws IOException {
        StringBuilder out = new StringBuilder();
        try (Reader reader = resource.openAsReader()) {
            char[] buffer = new char[2048];
            int read;
            while ((read = reader.read(buffer)) > 0) {
                out.append(buffer, 0, read);
                if (out.length() > MAX_JSON_BYTES) break;
            }
        }
        return out.toString();
    }

    private static void note(List<String> notes, Set<String> seen, String message) {
        if (notes.size() >= MAX_NOTES || message == null || !seen.add(message)) return;
        notes.add(message);
    }

    private static void log(String message) {
        System.out.println(LOG + message);
    }

    // ------------------------------------------------------------------------------------------------
    // Snapshots read by the hooks.

    private static final class DimensionRule {
        String id;
        final List<String> targets = new ArrayList<>();
        final Map<String, Map<String, List<VBVPolytoneBiomes.Modifier>>> groups = new LinkedHashMap<>();
        final Set<String> rainRemoved = new LinkedHashSet<>();
        final Set<String> thunderRemoved = new LinkedHashSet<>();
    }

    private static final class Data {
        final Map<Block, Rule> blocks;
        final Map<String, Integer> colors;
        final Map<String, String> mapColorNames;
        final Map<String, Integer> mapColorValues;
        final Map<String, Tint> biomeTints;
        final Map<String, VBVPolytoneParticles.Definition> particles;
        final Map<String, VBVPolytoneParticles.ParticleModifier> particleModifiers;
        final Map<Block, List<VBVPolytoneParticles.Emitter>> blockEmitters;
        final Map<TagKey<Block>, List<VBVPolytoneParticles.Emitter>> tagBlockEmitters;
        final Set<Block> suppressBreak;
        final Set<TagKey<Block>> suppressTagBreak;
        final Map<String, List<VBVPolytoneParticles.Emitter>> entityEmitters;
        final List<VBVPolytoneBiomes.Rule> biomeModifiers;
        final Map<String, Sampler> biomeSamplers;
        final Map<String, Tint> fluidTints;
        final List<DimensionRule> dimensionModifiers;
        final Map<String, Sampler> dimensionSamplers;
        final int colormaps;
        final int modifiers;
        final int colorKeys;
        final int particleCount;
        final int emitterCount;
        final int biomeModifierCount;
        final int configCount;
        final int overlayCount;
        final List<String> notes;

        static final Data EMPTY = new Data(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
            Map.of(), Map.of(), Map.of(), Map.of(), Set.of(), Set.of(), Map.of(), List.of(), Map.of(),
            Map.of(), List.of(), Map.of(), 0, 0, 0, 0, 0, 0, 0, 0, List.of());

        Data(Map<Block, Rule> blocks, Map<String, Integer> colors, Map<String, String> mapColorNames,
             Map<String, Integer> mapColorValues, Map<String, Tint> biomeTints,
             Map<String, VBVPolytoneParticles.Definition> particles,
             Map<String, VBVPolytoneParticles.ParticleModifier> particleModifiers,
             Map<Block, List<VBVPolytoneParticles.Emitter>> blockEmitters,
             Map<TagKey<Block>, List<VBVPolytoneParticles.Emitter>> tagBlockEmitters,
             Set<Block> suppressBreak, Set<TagKey<Block>> suppressTagBreak,
             Map<String, List<VBVPolytoneParticles.Emitter>> entityEmitters,
             List<VBVPolytoneBiomes.Rule> biomeModifiers, Map<String, Sampler> biomeSamplers,
             Map<String, Tint> fluidTints, List<DimensionRule> dimensionModifiers,
             Map<String, Sampler> dimensionSamplers,
             int colormaps, int modifiers, int colorKeys, int particleCount, int emitterCount,
             int biomeModifierCount, int configCount, int overlayCount, List<String> notes) {
            this.blocks = blocks;
            this.colors = colors;
            this.mapColorNames = mapColorNames;
            this.mapColorValues = mapColorValues;
            this.biomeTints = biomeTints;
            this.particles = particles;
            this.particleModifiers = particleModifiers;
            this.blockEmitters = blockEmitters;
            this.tagBlockEmitters = tagBlockEmitters;
            this.suppressBreak = suppressBreak;
            this.suppressTagBreak = suppressTagBreak;
            this.entityEmitters = entityEmitters;
            this.biomeModifiers = biomeModifiers;
            this.biomeSamplers = biomeSamplers;
            this.fluidTints = fluidTints;
            this.dimensionModifiers = dimensionModifiers;
            this.dimensionSamplers = dimensionSamplers;
            this.colormaps = colormaps;
            this.modifiers = modifiers;
            this.colorKeys = colorKeys;
            this.particleCount = particleCount;
            this.emitterCount = emitterCount;
            this.biomeModifierCount = biomeModifierCount;
            this.configCount = configCount;
            this.overlayCount = overlayCount;
            this.notes = notes;
        }
    }

    private static final class Rule {
        private final Tint all;
        private final Tint[] byIndex;

        private Rule(Tint all, Tint[] byIndex) {
            this.all = all;
            this.byIndex = byIndex;
        }

        static Rule of(Map<Integer, Tint> tints) {
            int max = -1;
            for (int index : tints.keySet()) max = Math.max(max, index);
            Tint[] byIndex = new Tint[Math.max(0, max + 1)];
            Tint all = tints.get(-1);
            for (Map.Entry<Integer, Tint> entry : tints.entrySet()) {
                if (entry.getKey() >= 0) byIndex[entry.getKey()] = entry.getValue();
            }
            return new Rule(all, byIndex);
        }

        Tint tint(int index) {
            if (index >= 0 && index < byIndex.length && byIndex[index] != null) return byIndex[index];
            return all;
        }
    }

    private static final class Tint {
        static final Tint ORIGINAL = new Tint(null, Integer.MIN_VALUE, 0);
        private static final int VANILLA_GRASS = 1;
        private static final int VANILLA_FOLIAGE = 2;
        private static final int VANILLA_DRY_FOLIAGE = 3;
        private static final int VANILLA_WATER = 4;

        final Sampler sampler;
        final int constant;
        final int vanilla;

        private Tint(Sampler sampler, int constant, int vanilla) {
            this.sampler = sampler;
            this.constant = constant;
            this.vanilla = vanilla;
        }

        static Tint constant(int color) {
            return new Tint(null, color, 0);
        }

        static Tint vanilla(int kind) {
            return new Tint(null, Integer.MIN_VALUE, kind);
        }

        static Tint sampler(Sampler sampler) {
            return new Tint(sampler, Integer.MIN_VALUE, 0);
        }

        int color(BlockAndTintGetter level, BlockState state, BlockPos pos, int original) {
            if (sampler != null) return sample(sampler, level, state, pos, original);
            if (constant != Integer.MIN_VALUE) return constant;
            if (vanilla == 0) return original;
            if (level == null || pos == null) return original;
            int value = switch (vanilla) {
                case VANILLA_GRASS -> BiomeColors.getAverageGrassColor(level, pos);
                case VANILLA_FOLIAGE -> BiomeColors.getAverageFoliageColor(level, pos);
                case VANILLA_DRY_FOLIAGE -> BiomeColors.getAverageDryFoliageColor(level, pos);
                case VANILLA_WATER -> BiomeColors.getAverageWaterColor(level, pos);
                default -> -1;
            };
            return value == -1 ? original : value;
        }

        private static int sample(Sampler sampler, BlockAndTintGetter level, BlockState state, BlockPos pos, int original) {
            if (level == null || pos == null || level == BlockAndTintGetter.EMPTY) {
                return VBVPolytoneCore.defaultColor(sampler.map, sampler.pixels, sampler.width, sampler.height);
            }
            if (!sampler.map.usesBiome()) {
                return VBVPolytoneCore.sample(sampler.map, sampler.pixels, sampler.width, sampler.height,
                    new Env(null, pos.getX(), pos.getY(), pos.getZ(), state, original, null), original);
            }
            int blended = sampler.blended(level, pos, state, original);
            return blended == -1 ? original : blended;
        }
    }

    private static final class Sampler {
        final VBVPolytoneCore.Colormap map;
        final int[] pixels;
        final int width;
        final int height;
        /** The block being tinted during a {@link #resolver} call; one per calling thread. */
        final ThreadLocal<Env> active = new ThreadLocal<>();
        private final ColorResolver resolver;
        private final int[] cacheSlots;
        private BlockTintCache cache;
        private ClientLevel cacheLevel;

        Sampler(VBVPolytoneCore.Colormap map, int[] pixels, int width, int height, int[] cacheSlots) {
            this.map = map;
            this.pixels = pixels;
            this.width = width;
            this.height = height;
            this.cacheSlots = cacheSlots;
            this.resolver = (biome, x, z) -> {
                Env env = active.get();
                if (env == null) return -1;
                return VBVPolytoneCore.sample(map, pixels, width, height,
                    new Env(biome, x, env.y, z, env.state, env.original, biomeId(biome)), env.original);
            };
        }

        /**
         * The biome-blended colour at {@code pos}. ClientLevel's own tint caches only know the four
         * vanilla resolvers, so this rule keeps its own cache; section builds hand us a
         * RenderSectionRegion, which is not a level, hence the fallback to the current one.
         */
        int blended(BlockAndTintGetter level, BlockPos pos, BlockState state, int original) {
            ClientLevel client = level instanceof ClientLevel found
                ? found : level == BlockAndTintGetter.EMPTY ? null : Minecraft.getInstance().level;
            if (client == null) return -1;
            active.set(new Env(null, pos.getX(), pos.getY(), pos.getZ(), state, original, null));
            try {
                // A state property can change at one position, which a position-keyed cache would
                // miss, so those maps sample the blend directly and are not cached.
                if (map.usesProperty()) return client.calculateBlockTint(pos, resolver);
                if (cache == null && cacheSlots[0] <= 0) return client.calculateBlockTint(pos, resolver);
                if (cache == null || cacheLevel != client) {
                    if (cache == null) cacheSlots[0]--;
                    cacheLevel = client;
                    cache = new BlockTintCache(p -> client.calculateBlockTint(p, resolver));
                }
                return cache.getColor(pos);
            } catch (RuntimeException ignored) {
                return -1;
            } finally {
                active.remove();
            }
        }
    }

    /** Reads and caches the PNGs one reload needs, with a memory budget. */
    private static final class Load {
        private final Map<Identifier, Resource> files;
        private final Map<Identifier, Image> decoded = new HashMap<>();
        private final List<String> notes;
        private final Set<String> seen;
        private final int[] cacheSlots = {MAX_TINT_CACHES};
        private long usedPixels;

        Load(Map<Identifier, Resource> files, List<String> notes, Set<String> seen) {
            this.files = files;
            this.notes = notes;
            this.seen = seen;
        }

        /** Implicit textures use their exact name; a plain base.png is not repeated per tint. */
        boolean hasImplicit(String base, int tint) {
            return implicitTexture(base, tint) != null;
        }

        Sampler implicitSampler(String base, int tint, VBVPolytoneCore.Colormap colormap) {
            Identifier id = implicitTexture(base, tint);
            if (id == null) return null;
            Image image = image(id);
            return image == null ? null : new Sampler(colormap, image.pixels, image.width, image.height, cacheSlots);
        }

        private Identifier implicitTexture(String base, int tint) {
            Identifier id = pngId(tint >= 0 ? base + "_" + tint : base);
            return id != null && files.containsKey(id) ? id : null;
        }

        Sampler sampler(String base, int tint, VBVPolytoneCore.Colormap colormap) {
            Identifier id = findTexture(base, tint, files);
            if (id == null) return null;
            Image image = image(id);
            return image == null ? null : new Sampler(colormap, image.pixels, image.width, image.height, cacheSlots);
        }

        private Image image(Identifier id) {
            if (decoded.containsKey(id)) return decoded.get(id);
            Resource resource = files.get(id);
            if (resource == null) return null;
            try {
                int[] size;
                try (InputStream header = resource.open()) {
                    byte[] start = new byte[24];
                    int read = 0;
                    while (read < start.length) {
                        int step = header.read(start, read, start.length - read);
                        if (step < 0) break;
                        read += step;
                    }
                    size = VBVPolytoneCore.pngSize(start);
                }
                if (size == null) {
                    note("not a readable PNG: " + id);
                    return null;
                }
                if (size[0] > MAX_SOURCE_SIDE || size[1] > MAX_SOURCE_SIDE
                    || (long) size[0] * size[1] > MAX_SOURCE_PIXELS) {
                    note("colormap texture is too large: " + id);
                    return null;
                }
                int[] target = scaledSize(size[0], size[1]);
                long pixels = (long) target[0] * target[1];
                if (usedPixels + pixels > MAX_TOTAL_PIXELS) {
                    note("the colormap memory budget is full; " + id + " was skipped");
                    return null;
                }
                int width;
                int height;
                int[] copy;
                try (InputStream stream = resource.open(); NativeImage nativeImage = NativeImage.read(stream)) {
                    int sourceWidth = nativeImage.getWidth();
                    int sourceHeight = nativeImage.getHeight();
                    if (sourceWidth <= 0 || sourceHeight <= 0
                        || sourceWidth > MAX_SOURCE_SIDE || sourceHeight > MAX_SOURCE_SIDE
                        || (long) sourceWidth * sourceHeight > MAX_SOURCE_PIXELS) {
                        note("colormap texture is the wrong size: " + id);
                        return null;
                    }
                    int[] scaled = scaledSize(sourceWidth, sourceHeight);
                    width = scaled[0];
                    height = scaled[1];
                    copy = new int[width * height];
                    for (int y = 0; y < height; y++) {
                        int sourceY = Math.min(sourceHeight - 1, y * sourceHeight / height);
                        for (int x = 0; x < width; x++) {
                            int sourceX = Math.min(sourceWidth - 1, x * sourceWidth / width);
                            copy[y * width + x] = nativeImage.getPixel(sourceX, sourceY);
                        }
                    }
                }
                Image image = new Image(copy, width, height);
                decoded.put(id, image);
                usedPixels += (long) width * height;
                return image;
            } catch (Throwable t) {
                note("could not read colormap texture " + id + ": " + t.getMessage());
                return null;
            }
        }

        void note(String message) {
            VBVPolytone.note(notes, seen, message);
        }
    }

    /** Keeps the aspect ratio while fitting a colormap into the sampling budget. */
    private static int[] scaledSize(int width, int height) {
        int longest = Math.max(width, height);
        if (longest <= MAX_COLORMAP_SIDE) return new int[]{width, height};
        double scale = (double) MAX_COLORMAP_SIDE / longest;
        return new int[]{Math.max(1, (int) Math.round(width * scale)), Math.max(1, (int) Math.round(height * scale))};
    }

    private record Image(int[] pixels, int width, int height) {}

    /** Context for a particle_modifier's SIZE/RED/GREEN/BLUE/ALPHA expressions. */
    private static final class ModifierContext extends VBVPolytoneExpr.BaseContext {
        private final Particle particle;

        ModifierContext(Particle particle, VBVPolytoneParticles.ParticleModifier modifier) {
            this.particle = particle;
        }

        @Override
        public VBVPolytoneExpr.Val variable(String name) {
            String key = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
            SingleQuadParticle quad = particle instanceof SingleQuadParticle q ? q : null;
            return switch (key) {
                case "size" -> VBVPolytoneExpr.Val.number(quad == null ? 0.1D : quad.vbvQuadSize());
                case "red" -> VBVPolytoneExpr.Val.number(quad == null ? 1.0D : quad.vbvRed());
                case "green" -> VBVPolytoneExpr.Val.number(quad == null ? 1.0D : quad.vbvGreen());
                case "blue" -> VBVPolytoneExpr.Val.number(quad == null ? 1.0D : quad.vbvBlue());
                case "alpha" -> VBVPolytoneExpr.Val.number(quad == null ? 1.0D : quad.vbvAlpha());
                case "age" -> VBVPolytoneExpr.Val.number(0.0D);
                case "lifetime" -> VBVPolytoneExpr.Val.number(1.0D);
                case "x" -> VBVPolytoneExpr.Val.number(quad == null ? 0.0D : quad.vbvX());
                case "y" -> VBVPolytoneExpr.Val.number(quad == null ? 0.0D : quad.vbvY());
                case "z" -> VBVPolytoneExpr.Val.number(quad == null ? 0.0D : quad.vbvZ());
                case "o" -> VBVPolytoneExpr.Val.object("o");
                default -> super.variable(name);
            };
        }

        @Override
        public VBVPolytoneExpr.Val member(VBVPolytoneExpr.Val target, String name, List<VBVPolytoneExpr.Val> args) {
            if (target != null && "o".equals(target.objectToken())) {
                SingleQuadParticle quad = particle instanceof SingleQuadParticle q ? q : null;
                return switch (name == null ? "" : name.toLowerCase(Locale.ROOT)) {
                    case "x" -> VBVPolytoneExpr.Val.number(quad == null ? 0.0D : quad.vbvX());
                    case "y" -> VBVPolytoneExpr.Val.number(quad == null ? 0.0D : quad.vbvY());
                    case "z" -> VBVPolytoneExpr.Val.number(quad == null ? 0.0D : quad.vbvZ());
                    case "biome" -> {
                        Minecraft minecraft = Minecraft.getInstance();
                        String biome = minecraft.level == null || quad == null ? "" : minecraft.level
                            .getBiome(BlockPos.containing(quad.vbvX(), quad.vbvY(), quad.vbvZ())).unwrapKey()
                            .map(k -> k.identifier().toString()).orElse("");
                        yield VBVPolytoneExpr.Val.string(biome);
                    }
                    case "skylight" -> {
                        Minecraft minecraft = Minecraft.getInstance();
                        int light = 15;
                        if (minecraft.level != null && quad != null) {
                            BlockPos pos = BlockPos.containing(quad.vbvX(), quad.vbvY(), quad.vbvZ());
                            if (minecraft.level.hasChunkAt(pos)) light = minecraft.level.getBrightness(LightLayer.SKY, pos);
                        }
                        yield VBVPolytoneExpr.Val.number(light);
                    }
                    default -> VBVPolytoneExpr.Val.zero();
                };
            }
            return super.member(target, name, args);
        }

        @Override
        public VBVPolytoneExpr.Val function(String name, List<VBVPolytoneExpr.Val> args) {
            if ("config".equalsIgnoreCase(name)) {
                if (args == null || args.isEmpty()) return VBVPolytoneExpr.Val.string("");
                String id = VBVPolytoneCore.id(args.get(0).string());
                return id == null ? VBVPolytoneExpr.Val.string("") : VBVPolytoneMeta.valueAsVal(id);
            }
            return super.function(name, args);
        }
    }

    /** Bare world variables for biome attribute number expressions. */
    private static final class AttributeContext extends VBVPolytoneExpr.BaseContext {
        private final Level level;
        private final Vec3 position;
        private final double previous;

        AttributeContext(Level level, Vec3 position, double previous) {
            this.level = level;
            this.position = position;
            this.previous = previous;
        }

        @Override
        public VBVPolytoneExpr.Val variable(String name) {
            String key = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
            return switch (key) {
                case "v" -> VBVPolytoneExpr.Val.number(previous);
                case "time" -> VBVPolytoneExpr.Val.number(level.getGameTime());
                case "day_time" -> VBVPolytoneExpr.Val.number(level.getOverworldClockTime());
                case "rain" -> VBVPolytoneExpr.Val.number(level.getRainLevel(1.0F));
                case "sky_light" -> {
                    BlockPos pos = BlockPos.containing(position);
                    yield VBVPolytoneExpr.Val.number(level.hasChunkAt(pos) ? level.getBrightness(LightLayer.SKY, pos) : 15);
                }
                case "player_x" -> VBVPolytoneExpr.Val.number(playerX());
                case "player_y" -> VBVPolytoneExpr.Val.number(playerY());
                case "player_z" -> VBVPolytoneExpr.Val.number(playerZ());
                case "render_distance" -> VBVPolytoneExpr.Val.number(renderDistance());
                default -> super.variable(name);
            };
        }
    }

    /** Colormap context for a biome attribute: real day time, rain, sky light and player position. */
    private static final class AttributeEnv implements VBVPolytoneCore.Env {
        private final ClientLevel level;
        private final BlockPos pos;
        private final Biome biome;

        AttributeEnv(ClientLevel level, BlockPos pos) {
            this.level = level;
            this.pos = pos;
            this.biome = level.getBiome(pos).value();
        }

        public double x() { return pos.getX(); }
        public double y() { return pos.getY(); }
        public double z() { return pos.getZ(); }
        public double temperature() { return clamp01(biome.getBaseTemperature()); }
        public double downfall() { return clamp01(biome.vbvDownfall()); }
        public double property(String name) { return Double.NaN; }
        public double gameTime() { return level.getGameTime(); }
        public double dayTime() { return level.getOverworldClockTime(); }
        public double rain() { return level.getRainLevel(1.0F); }
        public double skyLight() { return level.hasChunkAt(pos) ? level.getBrightness(LightLayer.SKY, pos) : 15.0D; }
        public double playerX() { return VBVPolytone.playerX(); }
        public double playerY() { return VBVPolytone.playerY(); }
        public double playerZ() { return VBVPolytone.playerZ(); }
        public double renderDistance() { return VBVPolytone.renderDistance(); }
        public String biomeId() { return VBVPolytone.biomeId(level, biome); }
    }

    /** What a sampler can read: the position, the block state and (when in a biome) its climate. */
    private static final class Env implements VBVPolytoneCore.Env {
        private final Biome biome;
        private final String biomeId;
        private final double x;
        private final double y;
        private final double z;
        private final BlockState state;
        private final int original;

        Env(Biome biome, double x, double y, double z, BlockState state,
            int original, String biomeId) {
            this.biome = biome;
            this.biomeId = biomeId;
            this.x = x;
            this.y = y;
            this.z = z;
            this.state = state;
            this.original = original;
        }

        public double x() {
            return x;
        }

        public double y() {
            return y;
        }

        public double z() {
            return z;
        }

        public double temperature() {
            return biome == null ? Double.NaN : clamp01(biome.getBaseTemperature());
        }

        public double downfall() {
            return biome == null ? Double.NaN : clamp01(biome.vbvDownfall());
        }

        public String biomeId() {
            return biomeId;
        }

        @SuppressWarnings({"rawtypes", "unchecked"})
        public double property(String name) {
            if (state == null || name == null) return Double.NaN;
            try {
                Property property = state.getBlock().getStateDefinition().getProperty(name);
                if (property == null) return Double.NaN;
                Object value = state.getValue(property);
                if (value instanceof Number number) return number.doubleValue();
                if (value instanceof Boolean flag) return flag ? 1.0D : 0.0D;
                return Double.NaN;
            } catch (RuntimeException ignored) {
                return Double.NaN;
            }
        }

        private static double clamp01(double value) {
            return Math.max(0.0D, Math.min(1.0D, value));
        }
    }
}

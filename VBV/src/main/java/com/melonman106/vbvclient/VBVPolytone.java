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
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.MapColor;

/**
 * Polytone resource-pack colours for the client: block and biome colormaps and map colours.
 *
 * <p>Polytone is a Fabric mod that lets a pack recolour block models and biomes, remap map colours,
 * move GUI slots, add sounds and particles and much more. A Fabric mod cannot run here, so this
 * class reads the pack files itself and applies the parts that are pure colour data:</p>
 *
 * <ul>
 *   <li>{@code assets/<namespace>/polytone/block_modifiers/<block>.json} with a {@code colormap}
 *       (or an implicit PNG beside it) recolours that block's tinted model faces;</li>
 *   <li>{@code assets/<namespace>/polytone/colormaps/<name>.json} + PNGs define colormaps that
 *       modifiers and {@code colors.json} can reference;</li>
 *   <li>{@code assets/<namespace>/polytone/colors.json} / {@code color.properties}: the four
 *       {@code biome_colors} functions and the {@code map.*} palette; a modifier's own
 *       {@code map_color} is read from its file.</li>
 * </ul>
 *
 * <p>Not ported, and reported as such in the config screen and {@code docs/polytone.md}: custom
 * lightmaps, custom sky, biome variant textures, dye/particle/text/environment colours, block
 * sounds, GUI edits, item modifiers, particle emitters, noise/random expressions and
 * {@code biome_id} colormaps. Tags in {@code targets} are also not resolved.</p>
 *
 * <p>Every hook is inert with no Polytone files in the selected packs, and the whole feature has
 * one switch in the Mods screen. The resource scan follows the Polytone wiki's format; the game
 * hooks are installed by {@code patch_polytone_hooks.py} and were checked against the pinned
 * Eagler source, but the result has not been seen in a running client.</p>
 */
public final class VBVPolytone {
    private static final String LOG = "[VBV Polytone] ";
    private static final int MAX_TEXTURE_PIXELS = 1_048_576;
    private static final long MAX_TOTAL_PIXELS = 4_000_000L;
    private static final int MAX_JSON_BYTES = 1_000_000;
    private static final int MAX_NOTES = 24;
    /** How many biome-sampled rules may keep a block tint cache; the rest sample without one. */
    private static final int MAX_TINT_CACHES = 16;
    private static final String BLOCK_MODIFIERS = "polytone/block_modifiers/";
    private static final String COLORMAPS = "polytone/colormaps/";

    private static volatile boolean enabled = true;
    private static volatile Data data = Data.EMPTY;
    private static ClientLevel lastLevel;
    private static boolean scannedForLevel;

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
        if (!enabled) return "Off. Pack colours are not applied; the vanilla colours are used.";
        if (isEmpty(current)) {
            if (!current.notes.isEmpty()) {
                return "Polytone files were found, but none are supported by this port; see the notes below.";
            }
            return "No Polytone files are loaded. Put them under assets/<namespace>/polytone/ in a resource pack and press F3+T.";
        }
        return current.modifiers + " block modifier(s), " + current.colormaps + " colormap(s) and "
            + current.colorKeys + " colour(s) loaded from the selected packs.";
    }

    private static boolean isEmpty(Data current) {
        return current.modifiers == 0 && current.colormaps == 0 && current.colorKeys == 0
            && current.biomeTints.isEmpty();
    }

    /** Readable problems from the last reload, newest list; safe to call from the UI thread. */
    public static List<String> notes() {
        return data.notes;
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
        if (scannedForLevel && level == lastLevel) return;
        lastLevel = level;
        scannedForLevel = true;
        ResourceManager manager = minecraft.getResourceManager();
        if (manager != null) reload(manager);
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
            if (legacy.startsWith("polytone/fluid_modifiers/")) {
                note(notes, seen, "polytone/fluid_modifiers (water and other fluid colormaps) is not ported");
            }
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
                    String name = path.substring(COLORMAPS.length(), path.length() - ".json".length());
                    if (name.indexOf('/') >= 0) {
                        note(notes, seen, "nested colormap folders are not read: " + id);
                        continue;
                    }
                    definitions.put(id.getNamespace() + ":" + name, json(resource));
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
            if (stem.isEmpty() || stem.indexOf('/') >= 0) continue;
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
                    if (!"colormap".equals(key) && !"map_color".equals(key) && !"targets".equals(key)) {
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
        return new Data(frozenBlocks, frozenColors, frozenNames, frozenValues, frozenBiome,
            definitions.size(), modifierCount, colors.size(), List.copyOf(notes));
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
        if (!enabled || current.blocks.isEmpty() || state == null) return original;
        Rule rule = current.blocks.get(state.getBlock());
        if (rule == null) return original;
        Tint tint = rule.tint(tintIndex);
        if (tint == null) return original;
        try {
            return tint.color(level, state, pos, original);
        } catch (Throwable t) {
            return original;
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
                tint.sampler.height, new Env(biome, 0, 0, 0, null, original), original);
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

    private record Data(Map<Block, Rule> blocks, Map<String, Integer> colors,
                        Map<String, String> mapColorNames, Map<String, Integer> mapColorValues,
                        Map<String, Tint> biomeTints, int colormaps, int modifiers, int colorKeys,
                        List<String> notes) {
        static final Data EMPTY = new Data(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, 0, 0, List.of());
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
                    new Env(null, pos.getX(), pos.getY(), pos.getZ(), state, original), original);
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
                    new Env(biome, x, env.y, z, env.state, env.original), env.original);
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
            active.set(new Env(null, pos.getX(), pos.getY(), pos.getZ(), state, original));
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
                long pixels = (long) size[0] * size[1];
                if (pixels > MAX_TEXTURE_PIXELS) {
                    note("colormap texture is too large: " + id);
                    return null;
                }
                if (usedPixels + pixels > MAX_TOTAL_PIXELS) {
                    note("the colormap memory budget is full; " + id + " was skipped");
                    return null;
                }
                int width;
                int height;
                int[] copy;
                try (InputStream stream = resource.open(); NativeImage nativeImage = NativeImage.read(stream)) {
                    width = nativeImage.getWidth();
                    height = nativeImage.getHeight();
                    if (width <= 0 || height <= 0 || (long) width * height > MAX_TEXTURE_PIXELS) {
                        note("colormap texture is the wrong size: " + id);
                        return null;
                    }
                    copy = new int[width * height];
                    for (int y = 0; y < height; y++) {
                        for (int x = 0; x < width; x++) {
                            copy[y * width + x] = nativeImage.getPixel(x, y);
                        }
                    }
                }
                Image image = new Image(copy, width, height);
                decoded.put(id, image);
                usedPixels += pixels;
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

    private record Image(int[] pixels, int width, int height) {}

    /** What a sampler can read: the position, the block state and (when in a biome) its climate. */
    private static final class Env implements VBVPolytoneCore.Env {
        private final Biome biome;
        private final double x;
        private final double y;
        private final double z;
        private final BlockState state;
        private final int original;

        Env(Biome biome, double x, double y, double z, BlockState state,
            int original) {
            this.biome = biome;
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

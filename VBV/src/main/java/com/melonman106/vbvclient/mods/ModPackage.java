package com.melonman106.vbvclient.mods;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * A mod {@code .zip}, read and checked in memory. Nothing in a zip is ever executed or written outside the mod's
 * own store: paths are cleaned, sizes are capped, and only known kinds of file are kept.
 *
 * <p>A zip is one of two mod types. A VBV mod (including one with a Fabric manifest) keeps {@code info.json} /
 * {@code fabric.mod.json}, the icon, {@code items.json}, {@code content.json}, {@code events.json} (and the other content
 * lists so they can be reported), and everything under {@code assets/} whose path is a valid resource path. A Lua mod
 * (Eaglercraft's Zeus mod system) keeps {@code metadata.json}, every {@code .lua} script, the icon and an optional
 * texture pack in {@code pack/}; its details are read by {@link ModLua}. A zip made by zipping a folder (so everything
 * sits inside one top-level folder) is accepted for both types.</p>
 */
public final class ModPackage {
    public static final int MAX_ZIP_BYTES = 24 * 1024 * 1024;
    public static final int MAX_ENTRIES = 4000;
    public static final int MAX_ENTRY_BYTES = 8 * 1024 * 1024;
    public static final int MAX_TOTAL_BYTES = 48 * 1024 * 1024;
    public static final int MAX_ICON_BYTES = 512 * 1024;
    public static final int MAX_TEXTURE_SIZE = 4096;

    /** Content lists other than items: recognised so they can be reported, not yet turned into game content. */
    public static final List<String> FUTURE_LISTS = List.of("blocks.json", "effects.json", "hud.json");

    private static final Pattern ASSET_PATH = Pattern.compile("assets/[a-z0-9_.-]+/[a-z0-9_./-]+");
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

    public final ModManifest manifest;
    public final List<ModItems.ItemDef> items;
    /** The optional effect/potion/block/crop/HUD/recipe content, or null when the mod has none. */
    public final ModContent content;
    /** The mod's event bindings from events.json (empty when it has none). */
    public final List<ModEvents.Binding> events;
    /** The conditional item models from models.json (empty when it has none). */
    public final List<ModModels.Rule> models;
    /** The throwable items from projectiles.json (empty when it has none). */
    public final List<ModProjectiles.Def> projectiles;
    /** The item, block and entity tags from tags.json, or null when the mod has none. */
    public final ModTags.Declared tags;
    /** Cross-mod tags, values and channels from interop.json, or null when the mod has none. */
    public final ModInterop.Def interop;
    /** Extra loot pools from loot.json (empty when it has none). */
    public final List<ModLoot.Pool> loot;
    /** Natural spawn rules from spawns.json (empty when it has none). */
    public final List<ModSpawns.Rule> spawns;
    /** Sky, fog and tint colours from render.json, or null when the mod has none. */
    public final ModRender.Def render;
    /** Mobs from entities.json (empty when it has none); read and validated, not registered with the game yet. */
    public final List<ModEntities.Def> entities;
    /** Ore and plant rules from worldgen.json, or null when the mod has none; ores are placed, plants are read only. */
    public final ModWorldgen.Def worldgen;
    /** Lua-mod details (Zeus metadata, scripts, bundled pack), or null for a VBV or Fabric-format mod. */
    public final ModLua lua;
    /** Every kept file by its cleaned path inside the zip (for example {@code assets/ruby/textures/item/ruby.png}). */
    public final Map<String, byte[]> files;
    public final byte[] icon;
    public final List<String> problems;
    public final List<String> warnings;
    /** Content kinds this version really loads ("item"). */
    public final List<String> kinds;
    /** Content lists found that this version ignores (for example "blocks.json"). */
    public final List<String> ignoredLists;
    public final int totalBytes;
    /** The zip exactly as it was read (not copied), and its CRC-32. Two realms that load the same zip see the same crc. */
    public final byte[] source;
    public final long crc;

    private ModPackage(ModManifest manifest, List<ModItems.ItemDef> items, ModContent content, List<ModEvents.Binding> events,
                       List<ModModels.Rule> models, List<ModProjectiles.Def> projectiles, ModTags.Declared tags,
                       ModInterop.Def interop, List<ModLoot.Pool> loot, List<ModSpawns.Rule> spawns, ModRender.Def render,
                       List<ModEntities.Def> entities, ModWorldgen.Def worldgen, ModLua lua,
                       Map<String, byte[]> files, byte[] icon, List<String> problems, List<String> warnings, List<String> kinds, List<String> ignoredLists, int totalBytes, byte[] source) {
        this.manifest = manifest;
        this.items = Collections.unmodifiableList(items);
        this.content = content;
        this.events = Collections.unmodifiableList(events);
        this.models = Collections.unmodifiableList(models);
        this.projectiles = Collections.unmodifiableList(projectiles);
        this.tags = tags;
        this.interop = interop;
        this.loot = Collections.unmodifiableList(loot);
        this.spawns = Collections.unmodifiableList(spawns);
        this.render = render;
        this.entities = Collections.unmodifiableList(entities);
        this.worldgen = worldgen;
        this.lua = lua;
        this.files = Collections.unmodifiableMap(files);
        this.icon = icon;
        this.problems = Collections.unmodifiableList(problems);
        this.warnings = Collections.unmodifiableList(warnings);
        this.kinds = Collections.unmodifiableList(kinds);
        this.ignoredLists = Collections.unmodifiableList(ignoredLists);
        this.totalBytes = totalBytes;
        this.source = source;
        this.crc = crc32(source);
    }

    public boolean ok() { return manifest != null && problems.isEmpty(); }

    /** The mod type: {@link ModType#LUA} for a Zeus Lua mod, {@link ModType#VBV} for a VBV or Fabric-format mod. */
    public ModType type() { return manifest == null ? null : ModType.of(manifest.format); }

    /** Root files Respackopts reads without the assets/ prefix: respackopts.json5 and the root .rpo rule. */
    public Map<String, byte[]> rootFiles() {
        Map<String, byte[]> out = new TreeMap<>();
        for (String name : new String[] {"respackopts.json5", ".rpo"}) {
            byte[] bytes = files.get(name);
            if (bytes != null) out.put(name, bytes);
        }
        return out;
    }

    /** The files under {@code assets/}, keyed without that prefix ({@code ns/textures/...}), as a resource pack serves them. */
    public Map<String, byte[]> assets() {
        Map<String, byte[]> out = new TreeMap<>();
        for (Map.Entry<String, byte[]> entry : files.entrySet()) {
            if (entry.getKey().startsWith("assets/")) out.put(entry.getKey().substring("assets/".length()), entry.getValue());
        }
        return out;
    }

    private static ModPackage failed(List<String> problems, List<String> warnings, int total, byte[] source) {
        return new ModPackage(null, new ArrayList<>(), null, new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), null,
            null, new ArrayList<>(), new ArrayList<>(), null, new ArrayList<>(), null, null, new LinkedHashMap<>(), null,
            problems, warnings, new ArrayList<>(), new ArrayList<>(), total, source);
    }

    /**
     * Every event binding the mod has: events.json plus the interop listen/send rules. The interop rules are shifted by
     * 1000 so a cooldown never mixes up two different bindings.
     */
    public List<ModEvents.Binding> allEvents() {
        if (interop == null || interop.bindings().isEmpty()) return events;
        List<ModEvents.Binding> out = new ArrayList<>(events);
        for (ModEvents.Binding binding : interop.bindings()) out.add(binding.withIndex(1000 + binding.index()));
        return Collections.unmodifiableList(out);
    }

    /** CRC-32 of a byte array (0 for null). */
    public static long crc32(byte[] data) {
        if (data == null) return 0L;
        CRC32 crc = new CRC32();
        crc.update(data, 0, data.length);
        return crc.getValue();
    }

    public static ModPackage read(byte[] zip) {
        List<String> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        if (zip == null || zip.length == 0) {
            problems.add("The file is empty.");
            return failed(problems, warnings, 0, zip);
        }
        if (zip.length > MAX_ZIP_BYTES) {
            problems.add("The zip is " + (zip.length / 1024 / 1024) + " MB; the limit is " + (MAX_ZIP_BYTES / 1024 / 1024) + " MB.");
            return failed(problems, warnings, 0, zip);
        }

        Map<String, byte[]> raw = new LinkedHashMap<>();
        int total = 0;
        int entries = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (++entries > MAX_ENTRIES) {
                    problems.add("The zip has more than " + MAX_ENTRIES + " files.");
                    return failed(problems, warnings, total, zip);
                }
                if (entry.isDirectory()) continue;
                String path = cleanPath(entry.getName());
                if (path == null) {
                    problems.add("The zip contains an unsafe path: \"" + shorten(entry.getName()) + "\".");
                    continue;
                }
                if (isJunk(path)) continue;
                byte[] data = readLimited(in, Math.min(MAX_ENTRY_BYTES, MAX_TOTAL_BYTES - total));
                if (data == null) {
                    String java = path.endsWith(".jar") || path.endsWith(".class")
                        ? " That file is Java code, which cannot run in the browser; code mods such as Sodium and Voxy are not supported."
                        : "";
                    problems.add("\"" + shorten(path) + "\" is too large when unpacked (limit " + (MAX_ENTRY_BYTES / 1024 / 1024) + " MB per file, "
                        + (MAX_TOTAL_BYTES / 1024 / 1024) + " MB in total)." + java);
                    return failed(problems, warnings, total, zip);
                }
                total += data.length;
                if (raw.put(path, data) != null) warnings.add("\"" + shorten(path) + "\" appears twice in the zip; the last copy is used.");
            }
        } catch (IOException | RuntimeException ex) {
            problems.add("This is not a readable .zip file (" + shorten(String.valueOf(ex.getMessage())) + ").");
            return failed(problems, warnings, total, zip);
        }
        if (raw.isEmpty()) {
            problems.add("The zip has no files in it.");
            return failed(problems, warnings, total, zip);
        }
        if (!problems.isEmpty()) return failed(problems, warnings, total, zip);

        // A zip made by zipping a folder keeps everything inside one top-level folder: look inside it.
        String prefix = wrapperPrefix(raw);
        boolean hasLuaManifest = raw.containsKey(prefix + "metadata.json");
        boolean luaZip = hasLuaManifest && !raw.containsKey(prefix + "info.json") && !raw.containsKey(prefix + "fabric.mod.json");
        Map<String, byte[]> files = new LinkedHashMap<>();
        int classFiles = 0;
        int skippedPaths = 0;
        int ignoredFiles = 0;
        for (Map.Entry<String, byte[]> entry : raw.entrySet()) {
            String path = entry.getKey();
            if (!prefix.isEmpty()) {
                if (!path.startsWith(prefix)) continue;
                path = path.substring(prefix.length());
            }
            if (path.endsWith(".class") || path.endsWith(".jar")) {
                classFiles++;
                continue;
            }
            boolean keepFile = luaZip ? keepLua(path) : keep(path);
            if (keepFile) {
                if (path.startsWith("assets/") && !ASSET_PATH.matcher(path).matches()) {
                    skippedPaths++;
                    continue;
                }
                files.put(path, entry.getValue());
            } else if (luaZip) {
                ignoredFiles++;
            }
        }
        if (classFiles > 0) warnings.add(classFiles + " Java file(s) in the zip were ignored; Java code cannot run in the browser.");
        if (skippedPaths > 0) warnings.add(skippedPaths + " file(s) under assets/ were ignored because their names are not valid (lowercase letters, digits, _ . - / only).");

        // Manifest.
        ModManifest.Result read;
        if (files.containsKey("info.json")) {
            read = ModManifest.parse(ModManifest.Format.VBV, text(files.get("info.json")));
            if (files.containsKey("fabric.mod.json")) warnings.add("Both info.json and fabric.mod.json are present; info.json is used.");
        } else if (files.containsKey("fabric.mod.json")) {
            read = ModManifest.parse(ModManifest.Format.FABRIC, text(files.get("fabric.mod.json")));
        } else if (files.containsKey("metadata.json")) {
            read = ModManifest.parse(ModManifest.Format.LUA, text(files.get("metadata.json")));
        } else {
            problems.add("There is no info.json, fabric.mod.json or metadata.json at the top of the zip.");
            return failed(problems, warnings, total, zip);
        }
        warnings.addAll(read.warnings());
        if (!read.ok()) {
            problems.addAll(read.problems());
            return failed(problems, warnings, total, zip);
        }
        ModManifest manifest = read.manifest();
        if (manifest.format != ModManifest.Format.LUA && hasLuaManifest) {
            warnings.add("Both metadata.json (a Lua mod) and " + (manifest.format == ModManifest.Format.FABRIC ? "fabric.mod.json" : "info.json")
                + " are present; the " + (manifest.format == ModManifest.Format.FABRIC ? "Fabric" : "VBV") + " manifest is used.");
        }

        // Icon.
        byte[] icon = null;
        if (manifest.icon != null) {
            byte[] bytes = files.get(cleanOrNull(manifest.icon));
            if (bytes == null) {
                warnings.add("The icon \"" + shorten(manifest.icon) + "\" is missing; a default icon is shown.");
            } else if (!isPng(bytes)) {
                warnings.add("The icon is not a PNG image; a default icon is shown.");
            } else if (bytes.length > MAX_ICON_BYTES) {
                warnings.add("The icon is larger than " + (MAX_ICON_BYTES / 1024) + " KB; a default icon is shown.");
            } else {
                icon = bytes;
            }
        }

        // Lua mod (Eaglercraft's Zeus mod system): metadata details, scripts and an optional bundled pack.
        if (manifest.format == ModManifest.Format.LUA) {
            ModLua.Result luaRead = ModLua.read(text(files.get("metadata.json")), files, ignoredFiles);
            problems.addAll(luaRead.problems());
            warnings.addAll(luaRead.warnings());
            if (!problems.isEmpty()) return failed(problems, warnings, total, zip);
            List<String> luaKinds = new ArrayList<>();
            luaKinds.add("lua");
            return new ModPackage(manifest, new ArrayList<>(), null, new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), null,
                null, new ArrayList<>(), new ArrayList<>(), null, new ArrayList<>(), null, luaRead.lua(), files, icon, problems, warnings,
                luaKinds, new ArrayList<>(), total, zip);
        }

        // Items.
        List<ModItems.ItemDef> items = new ArrayList<>();
        if (files.containsKey("items.json")) {
            ModItems.Result parsed = ModItems.parse(manifest.id, text(files.get("items.json")));
            items.addAll(parsed.items());
            problems.addAll(parsed.problems());
            warnings.addAll(parsed.warnings());
            checkTextures(manifest.id, items, files, problems);
        }

        // Non-item content.
        ModContent content = null;
        if (files.containsKey("content.json")) {
            ModContent.Result parsed = ModContent.parse(manifest.id, text(files.get("content.json")));
            content = parsed.content();
            problems.addAll(parsed.problems());
            warnings.addAll(parsed.warnings());
            checkContentTextures(manifest.id, content, files, problems);
        }

        // Conditional item models.
        List<ModModels.Rule> models = new ArrayList<>();
        if (files.containsKey("models.json")) {
            ModModels.Result parsed = ModModels.parse(manifest.id, text(files.get("models.json")));
            models.addAll(parsed.rules());
            problems.addAll(parsed.problems());
            warnings.addAll(parsed.warnings());
        }

        // Throwable projectiles.
        List<ModProjectiles.Def> projectiles = new ArrayList<>();
        if (files.containsKey("projectiles.json")) {
            ModProjectiles.Result parsed = ModProjectiles.parse(manifest.id, text(files.get("projectiles.json")));
            projectiles.addAll(parsed.projectiles());
            problems.addAll(parsed.problems());
            warnings.addAll(parsed.warnings());
            for (ModProjectiles.Def def : projectiles) {
                ModItems.ItemDef item = null;
                for (ModItems.ItemDef candidate : items) {
                    if (candidate.id().equals(def.item())) {
                        item = candidate;
                        break;
                    }
                }
                if (item == null) {
                    problems.add("projectile \"" + def.id() + "\": item \"" + def.item() + "\" is not in items.json.");
                } else if (item.food() != null || item.potion() != null) {
                    problems.add("projectile \"" + def.id() + "\": item \"" + def.item() + "\" cannot be food or a potion.");
                }
            }
        }

        // Event bindings.
        List<ModEvents.Binding> events = new ArrayList<>();
        if (files.containsKey("events.json")) {
            ModEvents.Result parsed = ModEvents.parse(manifest.id, text(files.get("events.json")));
            events.addAll(parsed.bindings());
            problems.addAll(parsed.problems());
            warnings.addAll(parsed.warnings());
        }

        // Tags.
        ModTags.Declared tags = null;
        if (files.containsKey("tags.json")) {
            ModTags.Result parsed = ModTags.parse(manifest.id, text(files.get("tags.json")));
            tags = parsed.tags();
            problems.addAll(parsed.problems());
            warnings.addAll(parsed.warnings());
        }

        // Cross-mod interop.
        ModInterop.Def interop = null;
        if (files.containsKey("interop.json")) {
            ModInterop.Result parsed = ModInterop.parse(manifest.id, text(files.get("interop.json")));
            interop = parsed.interop();
            problems.addAll(parsed.problems());
            warnings.addAll(parsed.warnings());
            for (ModInterop.Value value : interop.values()) {
                if (FabricFaker.isReserved(value.modId())) problems.add("interop.json: a value cannot be published by a reserved id (" + value.modId() + ").");
            }
        }

        // Loot pools.
        List<ModLoot.Pool> loot = new ArrayList<>();
        if (files.containsKey("loot.json")) {
            ModLoot.Result parsed = ModLoot.parse(manifest.id, text(files.get("loot.json")));
            loot.addAll(parsed.pools());
            problems.addAll(parsed.problems());
            warnings.addAll(parsed.warnings());
            if (!loot.isEmpty()) warnings.add("loot.json is read and checked, but this version does not add its pools to the game yet.");
        }

        // Natural spawn rules.
        List<ModSpawns.Rule> spawns = new ArrayList<>();
        if (files.containsKey("spawns.json")) {
            ModSpawns.Result parsed = ModSpawns.parse(manifest.id, text(files.get("spawns.json")));
            spawns.addAll(parsed.rules());
            problems.addAll(parsed.problems());
            warnings.addAll(parsed.warnings());
            if (!spawns.isEmpty()) warnings.add("spawns.json is read and checked, but this version does not change natural spawning yet.");
        }

        // Sky, fog and tint colours.
        ModRender.Def render = null;
        if (files.containsKey("render.json")) {
            ModRender.Result parsed = ModRender.parse(manifest.id, text(files.get("render.json")));
            render = parsed.render();
            problems.addAll(parsed.problems());
            warnings.addAll(parsed.warnings());
            if (!render.isEmpty()) warnings.add("render.json is read and checked, but this version does not change the sky, fog or block colours yet.");
        }

        // Mobs. Read and checked; the game's entity registry is not touched by this version.
        List<ModEntities.Def> entities = new ArrayList<>();
        if (files.containsKey("entities.json")) {
            ModEntities.Result parsed = ModEntities.parse(manifest.id, text(files.get("entities.json")));
            entities.addAll(parsed.entities());
            problems.addAll(parsed.problems());
            warnings.addAll(parsed.warnings());
            if (!entities.isEmpty()) warnings.add("entities.json is read and checked, but this version cannot add a new mob type to the game yet.");
            for (ModEntities.Def def : entities) {
                String texture = def.textureFile(manifest.id);
                if (texture != null && !files.containsKey(texture)) {
                    warnings.add("mob \"" + def.id() + "\": " + texture
                        + " is missing, so it would draw with the game's missing texture if it spawned.");
                }
            }
        }

        // World generation. Read and checked; the chunk generator is not hooked by this version.
        ModWorldgen.Def worldgen = null;
        if (files.containsKey("worldgen.json")) {
            ModWorldgen.Result parsed = ModWorldgen.parse(manifest.id, text(files.get("worldgen.json")));
            worldgen = parsed.worldgen();
            problems.addAll(parsed.problems());
            warnings.addAll(parsed.warnings());
            if (!worldgen.isEmpty()) warnings.add("worldgen.json: ores are placed in new chunks in singleplayer; plant patches are read and checked, but not placed yet.");
        }

        // Language files must be valid, or they are dropped rather than breaking the game's language loading.
        List<String> badLang = new ArrayList<>();
        for (Map.Entry<String, byte[]> entry : files.entrySet()) {
            if (entry.getKey().matches("assets/[^/]+/lang/[^/]+\\.json") && !isJsonObject(entry.getValue())) badLang.add(entry.getKey());
        }
        for (String path : badLang) {
            files.remove(path);
            warnings.add("\"" + path + "\" is not a valid language file and was ignored.");
        }

        // Content kinds.
        List<String> kinds = new ArrayList<>();
        if (!items.isEmpty()) kinds.add("item");
        if (content != null) {
            for (String kind : content.kinds()) if (!kinds.contains(kind)) kinds.add(kind);
        }
        if (!events.isEmpty()) kinds.add("event");
        if (!models.isEmpty()) kinds.add("model");
        if (!projectiles.isEmpty()) kinds.add("projectile");
        if (tags != null && !tags.isEmpty()) kinds.add("tag");
        if (interop != null) kinds.add("interop");
        if (!loot.isEmpty()) kinds.add("loot");
        if (!spawns.isEmpty()) kinds.add("spawn");
        if (render != null && !render.isEmpty()) kinds.add("render");
        if (!entities.isEmpty()) kinds.add("entity");
        if (worldgen != null && !worldgen.isEmpty()) kinds.add("worldgen");
        boolean hasRpo = files.containsKey("respackopts.json5") || files.containsKey(".rpo");
        for (ModItems.ItemDef item : items) {
            if (item.tool() != null && !kinds.contains("tool")) kinds.add("tool");
            if (item.armor() != null && !kinds.contains("armor")) kinds.add("armor");
            if (item.armor() != null) {
                String asset = "assets/" + manifest.id + "/equipment/" + item.armor().texture() + ".json";
                if (!files.containsKey(asset)) {
                    warnings.add("armor \"" + item.id() + "\" has no " + asset
                        + ", so the game draws it with a missing texture (see docs/importable-mods.md).");
                }
            }
        }
        if (!manifest.serverKinds.isEmpty() && !kinds.contains("server")) kinds.add("server");
        List<String> ignored = new ArrayList<>();
        for (String list : FUTURE_LISTS) {
            if (files.containsKey(list)) {
                ignored.add(list);
                warnings.add(list + " was found, but that kind of content is not supported in this version, so it is ignored.");
            }
        }
        if (!manifest.declaredKinds.isEmpty()) {
            if (manifest.declaredKinds.contains("item") && !files.containsKey("items.json")) {
                problems.add("info.json says the mod provides items, but there is no items.json.");
            }
            if (!manifest.declaredKinds.contains("item") && !items.isEmpty()) {
                warnings.add("items.json has items but info.json's \"provides\" does not list \"item\".");
            }
            for (String kind : manifest.declaredKinds) {
                if (kind.equals("item")) continue;
                if (kind.equals("event")) {
                    if (events.isEmpty()) warnings.add(files.containsKey("events.json")
                        ? "info.json lists \"event\" but events.json has no usable events."
                        : "info.json lists \"event\" but events.json was not found.");
                    continue;
                }
                if (content != null && content.kinds().contains(kind)) continue;
                String list = listFor(kind);
                if (list.equals("content.json")) {
                    if (content == null) warnings.add("info.json lists \"" + kind + "\" but content.json was not found.");
                } else if (!files.containsKey(list)) {
                    warnings.add("info.json lists \"" + kind + "\" but " + list + " was not found.");
                }
            }
        }

        // A Fabric code mod with nothing this client can read would otherwise install as an empty
        // entry. Sodium and Voxy are examples: mixins, native libraries and compute shaders cannot
        // run here, and their assets alone do nothing.
        if (manifest.hasJavaCode && items.isEmpty() && content == null && events.isEmpty()
                && models.isEmpty() && projectiles.isEmpty() && tags == null && interop == null
                && loot.isEmpty() && spawns.isEmpty() && render == null && entities.isEmpty()
                && worldgen == null && !hasRpo) {
            // These two are already native VBV features, so name them instead of leaving the player
            // to wonder why the zip did nothing.
            String builtIn = "betteradvancements".equals(manifest.id)
                ? " Better Advancements is already built in: turn it on or off in the Mods screen."
                : "enchdesc".equals(manifest.id)
                ? " Enchantment Descriptions is already built in: turn it on or off in the Mods screen."
                : "";
            problems.add("This is a Java code mod: its entrypoints, mixins or bundled jars cannot run in the browser, "
                + "and it has no data this client can load. Nothing was installed." + builtIn);
        }

        if (!problems.isEmpty()) return new ModPackage(null, new ArrayList<>(), null, new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), null, null, new ArrayList<>(), new ArrayList<>(), null, new ArrayList<>(), null, null, new LinkedHashMap<>(), null, problems, warnings, new ArrayList<>(), ignored, total, zip);
        return new ModPackage(manifest, items, content, events, models, projectiles, tags, interop, loot, spawns, render,
            entities, worldgen, null, files, icon, problems, warnings, kinds, ignored, total, zip);
    }

    // ---- textures ----

    private static void checkContentTextures(String modId, ModContent content, Map<String, byte[]> files, List<String> problems) {
        if (content == null) return;
        for (ModContent.EffectDef effect : content.effects) {
            checkPng(files, "assets/" + modId + "/textures/mob_effect/" + effect.id() + ".png",
                "effect \"" + effect.id() + "\"", problems);
        }
        for (ModContent.BlockDef block : content.blocks) {
            if (block.texture().startsWith("minecraft:")) continue;
            checkPng(files, textureFile(block.texture()), "block \"" + block.id() + "\"", problems);
        }
        for (ModContent.CropDef crop : content.crops) {
            // A vanilla crop texture is not staged by the mod, so only a mod-owned texture is checked here.
            String base = crop.texture().startsWith("minecraft:") ? null : textureFile(crop.texture());
            if (base == null) {
                problems.add("crop \"" + crop.id() + "\": texture must be a normal namespace:path id.");
            } else {
                String stem = base.substring(0, base.length() - ".png".length());
                for (int stage = 0; stage < crop.stages(); stage++) {
                    checkPng(files, stem + "_stage" + stage + ".png", "crop \"" + crop.id() + "\" stage " + stage, problems);
                }
            }
            if (!crop.seedTexture().startsWith("minecraft:")) {
                checkPng(files, textureFile(crop.seedTexture()), "crop \"" + crop.id() + "\" seed", problems);
            }
        }
    }

    private static String textureFile(String texture) {
        if (texture == null) return null;
        int colon = texture.indexOf(':');
        if (colon < 0) return null;
        String namespace = texture.substring(0, colon);
        String path = texture.substring(colon + 1);
        return "assets/" + namespace + "/textures/" + path + ".png";
    }

    private static void checkPng(Map<String, byte[]> files, String file, String where, List<String> problems) {
        if (file == null) {
            problems.add(where + ": the texture id is not valid.");
            return;
        }
        byte[] png = files.get(file);
        if (png == null) {
            problems.add(where + ": the texture file " + file + " is missing from the zip.");
        } else if (!isPng(png)) {
            problems.add(where + ": " + file + " is not a PNG image.");
        } else {
            int[] size = pngSize(png);
            if (size == null || size[0] <= 0 || size[1] <= 0 || size[0] > MAX_TEXTURE_SIZE || size[1] > MAX_TEXTURE_SIZE) {
                problems.add(where + ": " + file + " must be a PNG up to " + MAX_TEXTURE_SIZE + " x " + MAX_TEXTURE_SIZE + " pixels.");
            }
        }
    }

    private static void checkTextures(String modId, List<ModItems.ItemDef> items, Map<String, byte[]> files, List<String> problems) {
        for (ModItems.ItemDef item : items) {
            int colon = item.texture().indexOf(':');
            String namespace = item.texture().substring(0, colon);
            String path = item.texture().substring(colon + 1);
            String where = "item \"" + item.id() + "\"";
            if (namespace.equals("minecraft")) continue; // reusing a game texture
            if (!path.startsWith("item/") && !path.startsWith("block/")) {
                problems.add(where + ": texture \"" + item.texture() + "\" must be inside textures/item/ or textures/block/, or the game will not load it.");
                continue;
            }
            String file = "assets/" + namespace + "/textures/" + path + ".png";
            byte[] png = files.get(file);
            if (png == null) {
                problems.add(where + ": the texture file " + file + " is missing from the zip.");
            } else if (!isPng(png)) {
                problems.add(where + ": " + file + " is not a PNG image.");
            } else {
                int[] size = pngSize(png);
                if (size == null || size[0] <= 0 || size[1] <= 0 || size[0] > MAX_TEXTURE_SIZE || size[1] > MAX_TEXTURE_SIZE) {
                    problems.add(where + ": " + file + " must be a PNG up to " + MAX_TEXTURE_SIZE + " x " + MAX_TEXTURE_SIZE + " pixels.");
                }
            }
        }
    }

    // ---- file helpers ----

    /** Normalises a zip path, or returns null for anything that could escape the mod's folder. */
    static String cleanPath(String name) {
        if (name == null) return null;
        String path = name.replace('\\', '/');
        if (path.isEmpty() || path.startsWith("/") || path.contains("//") || path.indexOf('\0') >= 0 || path.length() > 240) return null;
        for (char c : path.toCharArray()) if (c < 32 || c == ':') return null;
        for (String segment : path.split("/", -1)) {
            if (segment.equals("..") || segment.equals(".") || segment.isEmpty()) return null;
        }
        return path;
    }

    /** The projectile definition that turns the given item into a throwable, or null. */
    public ModProjectiles.Def projectileFor(String itemPath) {
        for (ModProjectiles.Def def : projectiles) {
            if (def.item().equals(itemPath)) return def;
        }
        return null;
    }

    private static String cleanOrNull(String name) {
        return cleanPath(name);
    }

    /** The file that holds a content kind: block -> blocks.json, entity -> entities.json, and so on. */
    static String listFor(String kind) {
        switch (kind) {
            case "block": return "blocks.json";
            case "entity": return "entities.json";
            case "effect": return "effects.json";
            case "event": return "events.json";
            case "hud": return "hud.json";
            case "potion": return "content.json";
            case "crop": return "content.json";
            case "recipe": return "content.json";
            case "button": return "content.json";
            case "model": return "models.json";
            case "projectile": return "projectiles.json";
            case "tag": return "tags.json";
            case "interop": return "interop.json";
            case "loot": return "loot.json";
            case "spawn": return "spawns.json";
            case "render": return "render.json";
            case "worldgen": return "worldgen.json";
            case "tool": case "armor": return "items.json";
            case "server": return "info.json";
            default: return "items.json";
        }
    }

    private static boolean isJunk(String path) {
        return path.startsWith("__MACOSX/") || path.contains("/__MACOSX/") || path.endsWith(".DS_Store") || path.endsWith("Thumbs.db");
    }

    /** The files a Lua (Zeus) mod keeps: metadata.json, every .lua script, root icons and pack/<name>.zip. */
    private static boolean keepLua(String path) {
        if (path.equals("metadata.json") || path.endsWith(".lua")) return true;
        if (path.endsWith(".png") && !path.contains("/")) return true;
        return path.startsWith("pack/") && path.endsWith(".zip") && path.indexOf('/', "pack/".length()) < 0;
    }

    private static boolean keep(String path) {
        if (path.startsWith("assets/")) return true;
        return path.equals("info.json") || path.equals("fabric.mod.json") || path.equals("items.json") || path.equals("content.json")
            || path.equals("events.json") || path.equals("models.json") || path.equals("projectiles.json")
            || path.equals("tags.json") || path.equals("interop.json") || path.equals("loot.json")
            || path.equals("spawns.json") || path.equals("render.json") || path.equals("entities.json")
            || path.equals("worldgen.json") || path.equals("respackopts.json5") || path.equals(".rpo")
            || FUTURE_LISTS.contains(path) || (!path.contains("/") && path.endsWith(".png"));
    }

    /** "my_mod/" when every file sits inside one folder that holds the manifest, else "". */
    private static String wrapperPrefix(Map<String, byte[]> raw) {
        if (raw.containsKey("info.json") || raw.containsKey("fabric.mod.json") || raw.containsKey("metadata.json")) return "";
        String common = null;
        for (String path : raw.keySet()) {
            int slash = path.indexOf('/');
            if (slash < 0) return "";
            String first = path.substring(0, slash + 1);
            if (common == null) common = first;
            else if (!common.equals(first)) return "";
        }
        if (common != null && (raw.containsKey(common + "info.json") || raw.containsKey(common + "fabric.mod.json")
                || raw.containsKey(common + "metadata.json"))) return common;
        return "";
    }

    private static byte[] readLimited(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        int read = 0;
        while ((count = in.read(buffer)) > 0) {
            read += count;
            if (read > limit) return null;
            out.write(buffer, 0, count);
        }
        return out.toByteArray();
    }

    static String text(byte[] bytes) {
        String value = new String(bytes, StandardCharsets.UTF_8);
        return value.startsWith("﻿") ? value.substring(1) : value;
    }

    private static boolean isJsonObject(byte[] bytes) {
        try {
            JsonElement element = JsonParser.parseString(text(bytes));
            return element.isJsonObject();
        } catch (JsonParseException | IllegalStateException ex) {
            return false;
        }
    }

    public static boolean isPng(byte[] bytes) {
        if (bytes == null || bytes.length < 24) return false;
        for (int i = 0; i < PNG.length; i++) if (bytes[i] != PNG[i]) return false;
        return true;
    }

    /** Width and height from the PNG header, or null. */
    public static int[] pngSize(byte[] bytes) {
        if (!isPng(bytes)) return null;
        int w = ((bytes[16] & 0xFF) << 24) | ((bytes[17] & 0xFF) << 16) | ((bytes[18] & 0xFF) << 8) | (bytes[19] & 0xFF);
        int h = ((bytes[20] & 0xFF) << 24) | ((bytes[21] & 0xFF) << 16) | ((bytes[22] & 0xFF) << 8) | (bytes[23] & 0xFF);
        return new int[] {w, h};
    }

    private static String shorten(String text) {
        if (text == null) return "";
        String clean = text.replaceAll("[\\p{Cntrl}]", "?");
        return clean.length() > 80 ? clean.substring(0, 80) + "..." : clean;
    }
}

package com.melonman106.vbvclient;

import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.teavm.jso.JSBody;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

/**
 * Lightweight client-side explored-chunk map.
 *
 * A chunk is recorded only when the local player actually enters it. Its 16x16
 * surface samples are cached only after all samples are available. If a chunk is
 * still loading, capture is retried on later ticks instead of caching blank cells.
 * Rendering uses the cache and never queries live terrain.
 */
public final class VBVWorldMap {
    private static final Map<String, Set<Long>> EXPLORED = new HashMap<>();
    private static final Map<String, Map<Long, int[]>> TERRAIN = new HashMap<>();
    private static final Map<String, Map<String, VBVWaypoint>> WAYPOINTS = new HashMap<>();
    private static final Map<String, Long> LOADED_STORAGE_REVISION = new HashMap<>();
    private static final String STORAGE_PREFIX = "vbv.worldmap.v1.";
    /** The three dimensions the map screen can show, in its button order. */
    public static final List<String> DIMENSIONS = List.of(
        "minecraft:overworld", "minecraft:the_nether", "minecraft:the_end");
    /**
     * Terrain format written as the first line. Version 2 samples the Nether below its bedrock
     * roof, so Nether maps saved by an older build are re-sampled once instead of keeping a flat
     * sheet of roof colours forever.
     */
    private static final String TERRAIN_VERSION = "V:2";
    private static long lastChunk = Long.MIN_VALUE;
    private static String lastWorld = "";
    private static int nearbyScanTicks;
    private static int nearbyScanCursor = 81;
    private static int nearbyScanCenterX;
    private static int nearbyScanCenterZ;
    private static String nearbyScanWorld = "";
    private static int nearbyScanRadius = -1;
    private static int nearbyPruneTicks;
    private static boolean worldMapDirty;
    private static int worldMapSaveTicks;
    /**
     * Last server address handed to the storage bridge, so it is only called when it changes.
     * {@code null} means "nothing sent yet": it is the value after leaving a world, so the first
     * tick in the next world (a server or a singleplayer world, which is the address "") always
     * tells the bridge, and the profile of the server just left does not stay marked as active.
     */
    private static String lastServerAddress = null;
    /** Counts ticks since the last storage-revision check (see {@link #tick()}). */
    private static int revisionCheckTicks;
    /**
     * Terrain sampling costs 256 heightmap and block lookups per chunk, on the render thread, every
     * time the player walks into a new chunk. The explored map does not need it until the map is
     * actually opened, so it stays off until then (see {@link #captureCurrentChunk()}).
     */
    private static boolean terrainCapture;
    private static boolean storageWriteFailed;
    /** Bumped whenever the explored set or terrain changes, so the map screen knows to repaint. */
    private static int dataVersion;
    /** Serialized "T:" lines per chunk. Terrain never changes once captured, so each is built once. */
    private static final Map<String, Map<Long, SerializedChunk>> SERIALIZED = new HashMap<>();
    /**
     * Cave mode samples one Y level per column. It is a view, not saved terrain: a chunk is only
     * sampled while it is loaded, so the cache stays small and never bloats storage. The newest
     * few layers are kept, so moving the slider back shows the old layer at once.
     */
    private static final Map<String, Map<Integer, Map<Long, int[]>>> CAVE_TERRAIN = new HashMap<>();
    private static final int CAVE_LAYER_LIMIT = 8;
    /**
     * Serialized "T:" lines are a save-time cache. They are cheap to rebuild, so keep only the most
     * recently written ones instead of holding a second text copy of every explored chunk forever.
     */
    private static final int MAX_SERIALIZED_CHUNKS = 4096;
    /** A column with no block at the cave layer: open air, drawn dark so it reads as a cave. */
    private static final int CAVE_AIR = 0xFF16161C;

    private static final class SerializedChunk {
        final int[] colors;
        final String line;

        SerializedChunk(int[] colors, String line) {
            this.colors = colors;
            this.line = line;
        }
    }

    private VBVWorldMap() {}

    public static int dataVersion() { return dataVersion; }

    public static boolean isTerrainCaptureEnabled() {
        return terrainCapture;
    }

    /** Turns per-chunk terrain sampling on for this and later sessions. */
    public static void setTerrainCaptureEnabled(boolean value) {
        terrainCapture = value;
    }

    /**
     * Drops the sampled terrain and its serialized copies but keeps the explored set and
     * waypoints. The heap watchdog calls this when the tab is nearly full: the map can sample
     * the chunks again when the player opens it, while a killed tab loses the whole session.
     *
     * @return how many sampled chunks were freed
     */
    public static int trimCaches() {
        int chunks = 0;
        for (Map<Long, int[]> terrain : TERRAIN.values()) {
            chunks += terrain.size();
        }
        TERRAIN.clear();
        SERIALIZED.clear();
        CAVE_TERRAIN.clear();
        if (chunks > 0) {
            dataVersion++;
        }
        return chunks;
    }

    /**
     * Samples the player's current chunk immediately. Used when the map is opened for the first
     * time, so the terrain behind the map is not empty while the first chunks are walked through.
     */
    public static void captureCurrentChunk() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || !(minecraft.getCameraEntity() instanceof Player player) || minecraft.level == null) {
            return;
        }
        BlockPos pos = player.blockPosition();
        if (!minecraft.level.hasChunkAt(pos)) {
            return;
        }
        int chunkX = Math.floorDiv(pos.getX(), 16);
        int chunkZ = Math.floorDiv(pos.getZ(), 16);
        String world = worldKey(minecraft);
        loadWorld(world);
        captureTerrainIfLoaded(minecraft, world, pack(chunkX, chunkZ), chunkX, chunkZ);
        if (VBVWorldMapOptions.caveMode) {
            captureCaveTerrain(minecraft.level, world, pack(chunkX, chunkZ), chunkX, chunkZ);
        }
    }

    private static final int TERRAIN_SIDE = 16;
    private static final int TERRAIN_SAMPLES = TERRAIN_SIDE * TERRAIN_SIDE;
    /**
     * The Nether's bedrock roof sits at y 127. Sampling starts below it so the map shows the
     * netherrack and caves underneath instead of a flat sheet of roof.
     */
    private static final int NETHER_ROOF_CLEARANCE = 122;
    private static int minimapRadius() { return Math.max(3, Math.min(5, VBVMiniMap.scanRadius)); }

    public static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) return;
        if (!(minecraft.getCameraEntity() instanceof Player player) || minecraft.level == null) {
            if (worldMapDirty && !lastWorld.isEmpty()) {
                saveWorld(lastWorld);
                worldMapDirty = storageWriteFailed;
            }
            worldMapSaveTicks = 0;
            lastChunk = Long.MIN_VALUE;
            lastWorld = "";
            nearbyScanWorld = "";
            lastServerAddress = null;
            revisionCheckTicks = 0;
            return;
        }
        BlockPos pos = player.blockPosition();
        if (!minecraft.level.hasChunkAt(pos)) return;

        int chunkX = Math.floorDiv(pos.getX(), 16);
        int chunkZ = Math.floorDiv(pos.getZ(), 16);
        String world = worldKey(minecraft);
        // Only tell the storage bridge about a server when the address actually changed. This ran
        // every tick, and each call re-read and re-parsed the saved profile list in JavaScript.
        String serverAddress = minecraft.getCurrentServer() != null ? minecraft.getCurrentServer().ip : "";
        if (!serverAddress.equals(lastServerAddress)) {
            lastServerAddress = serverAddress;
            VBVStorage.updateServer(serverAddress);
        }
        boolean worldChanged = !world.equals(lastWorld);
        if (worldChanged && worldMapDirty && !lastWorld.isEmpty()) {
            saveWorld(lastWorld);
            worldMapDirty = storageWriteFailed;
            worldMapSaveTicks = 0;
        }
        // loadWorld re-reads the map when the storage revision changes (for example after the
        // Storage Manager deletes a file). Checking once a second is enough for that and keeps the
        // wasm-to-JavaScript revision call off the per-tick path.
        if (worldChanged || ++revisionCheckTicks >= 20) {
            revisionCheckTicks = 0;
            loadWorld(world);
        }
        long key = pack(chunkX, chunkZ);
        boolean enteredNewChunk = key != lastChunk || worldChanged;

        if (enteredNewChunk) {
            lastChunk = key;
            lastWorld = world;
            // Only the chunk the player actually enters is marked explored.
            if (exploredSet(world, true).add(key)) {
                worldMapDirty = true;
                dataVersion++;
            }
        }
        // Retry the player's current chunk until its terrain data is actually
        // available. A one-time failed capture must not leave the map blank forever.
        if (!hasTerrain(world, key)) {
            captureTerrainIfLoaded(minecraft, world, key, chunkX, chunkZ);
        }
        // Cave mode records a ring of chunks as the player walks into a new chunk, so the map
        // grows along the walked trail instead of a one-chunk line.
        if (VBVWorldMapOptions.caveMode && enteredNewChunk) {
            captureCaveAroundPlayer(1);
        }

        // The minimap HUD has been removed. Keep the full explored-world map
        // player-driven only; do not run the old nearby minimap scan.
        VBVMiniMap.enabled = false;
        if (worldMapDirty && ++worldMapSaveTicks >= 200) {
            saveWorld(world);
            worldMapDirty = storageWriteFailed;
            worldMapSaveTicks = 0;
        }

        // The nearby minimap scan was removed; the full world map records
        // only chunks the player actually enters.
    }

    private static boolean hasTerrain(String world, long key) {
        Map<Long, int[]> map = TERRAIN.get(world);
        return map != null && map.containsKey(key);
    }

    /** Keep minimap-only terrain bounded; explored chunks are retained for the world map. */
    private static void pruneUnexploredTerrain(String world, int playerChunkX, int playerChunkZ) {
        Map<Long, int[]> terrain = TERRAIN.get(world);
        if (terrain == null) return;
        Set<Long> explored = exploredSet(world, false);
        int keepRadius = minimapRadius() + 2;
        terrain.keySet().removeIf(key -> {
            if (explored.contains(key)) return false;
            return Math.abs(chunkX(key) - playerChunkX) > keepRadius
                || Math.abs(chunkZ(key) - playerChunkZ) > keepRadius;
        });
    }

    private static void captureTerrainIfLoaded(Minecraft minecraft, String world, long key, int chunkX, int chunkZ) {
        // The minimap draws from this same terrain cache, so it needs the sampling on too.
        if (!terrainCapture && !VBVMiniMap.enabled) return;
        if (hasTerrain(world, key)) return;
        int minY = minecraft.level.getMinY();
        if (!minecraft.level.hasChunkAt(new BlockPos(chunkX * 16 + 8, minY, chunkZ * 16 + 8))) return;
        captureTerrain(minecraft, world, key, chunkX, chunkZ);
    }

    private static void captureTerrain(Minecraft minecraft, String world, long key, int chunkX, int chunkZ) {
        Map<Long, int[]> terrain = TERRAIN.computeIfAbsent(world, ignored -> new HashMap<>());
        if (terrain.containsKey(key)) return;
        int[] colors = new int[TERRAIN_SAMPLES];
        int[] heights = new int[TERRAIN_SAMPLES];
        int minY = minecraft.level.getMinY();

        // 256 surface samples per chunk, captured once and reused by both maps.
        for (int sz = 0; sz < TERRAIN_SIDE; sz++) {
            for (int sx = 0; sx < TERRAIN_SIDE; sx++) {
                int index = sz * TERRAIN_SIDE + sx;
                // One sample per block gives the world map much finer terrain detail.
                int x = chunkX * 16 + sx;
                int z = chunkZ * 16 + sz;
                // Do not cache partial chunks: otherwise unloaded samples become
                // permanent dark holes because the terrain map is captured once.
                if (!minecraft.level.hasChunkAt(new BlockPos(x, minY, z))) return;
                int y = surfaceSampleY(minecraft.level, x, z);
                heights[index] = y;
                if (y < minY) {
                    colors[index] = 0xFF202020;
                    continue;
                }
                BlockPos sample = new BlockPos(x, y, z);
                BlockState state = minecraft.level.getBlockState(sample);
                // Polytone's map_color / map.* overrides are applied here, so the world map and
                // minimap follow a pack's palette as well.
                MapColor mapColor = state.getMapColor(minecraft.level, sample);
                int color = VBVPolytone.mapColor(state.getBlock(), mapColor.id, mapColor.col);
                if (color == 0) color = 0x303030;
                int shade = Math.max(0x70, Math.min(0xFF, 188 + (y - 64) / 2));
                int r = ((color >> 16) & 255) * shade / 255;
                int g = ((color >> 8) & 255) * shade / 255;
                int b = (color & 255) * shade / 255;
                colors[index] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }

        // Slope shading adds relief to hills and ridges without per-frame world reads.
        for (int sz = 0; sz < TERRAIN_SIDE; sz++) {
            for (int sx = 0; sx < TERRAIN_SIDE; sx++) {
                int index = sz * TERRAIN_SIDE + sx;
                int right = sz * TERRAIN_SIDE + Math.min(TERRAIN_SIDE - 1, sx + 1);
                int down = Math.min(TERRAIN_SIDE - 1, sz + 1) * TERRAIN_SIDE + sx;
                int slope = heights[right] - heights[index] + heights[down] - heights[index];
                int shade = Math.max(0x65, Math.min(0xFF, 0x100 - slope * 3));
                int color = colors[index];
                int r = ((color >> 16) & 255) * shade / 255;
                int g = ((color >> 8) & 255) * shade / 255;
                int b = (color & 255) * shade / 255;
                colors[index] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
        terrain.put(key, colors);
        dataVersion++;
        // Persist terrain only for chunks the player has actually explored. Saving rewrites the
        // whole world, so it is batched by the periodic save in tick() rather than done per chunk,
        // which used to cause a stutter every time a new chunk was entered.
        if (exploredSet(world, false).contains(key)) worldMapDirty = true;
    }

    /**
     * The block the map should draw for one column. The Overworld and the End use the normal
     * surface height. The Nether uses the first solid block below the bedrock roof, because its
     * normal surface is that roof: every column would be the same grey bedrock.
     */
    public static int surfaceSampleY(Level level, int x, int z) {
        int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
        if (!level.dimension().equals(Level.NETHER)) {
            return y;
        }
        int minY = level.getMinY();
        int start = Math.min(y, NETHER_ROOF_CLEARANCE);
        for (int scan = start; scan >= minY; scan--) {
            BlockState state = level.getBlockState(new BlockPos(x, scan, z));
            if (!state.isAir() && state.getBlock() != Blocks.BEDROCK) {
                return scan;
            }
        }
        return y;
    }

    /** Switches the layer cave mode draws. Sampled colours for other layers are kept. */
    public static void setCaveLayer(int layer) {
        if (layer != VBVWorldMapOptions.caveLayer) {
            VBVWorldMapOptions.caveLayer = layer;
            dataVersion++;
        }
    }

    /**
     * The sampled chunks for one layer of one world, created on first use. Only the newest few
     * layers are kept, so dragging the slider cannot grow the cache without limit.
     */
    private static Map<Long, int[]> caveLayerMap(String world, boolean create) {
        Map<Integer, Map<Long, int[]>> layers = CAVE_TERRAIN.get(world);
        if (layers == null) {
            if (!create) {
                return null;
            }
            layers = new java.util.LinkedHashMap<>();
            CAVE_TERRAIN.put(world, layers);
        }
        int layer = VBVWorldMapOptions.caveLayer;
        Map<Long, int[]> map = layers.get(layer);
        if (map == null && create) {
            if (layers.size() >= CAVE_LAYER_LIMIT) {
                Integer oldest = layers.keySet().iterator().next();
                if (oldest != null && oldest != layer) {
                    layers.remove(oldest);
                }
            }
            map = new HashMap<>();
            layers.put(layer, map);
        }
        return map;
    }

    /** Samples the cave layer for the explored, loaded chunks around the player. */
    public static void captureCaveAroundPlayer(int radius) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.level == null
            || !(minecraft.getCameraEntity() instanceof Player player)) {
            return;
        }
        String world = worldKey(minecraft);
        loadWorld(world);
        Set<Long> explored = exploredSet(world, false);
        int chunkX = Math.floorDiv(player.blockPosition().getX(), 16);
        int chunkZ = Math.floorDiv(player.blockPosition().getZ(), 16);
        int limit = Math.max(0, Math.min(8, radius));
        for (int dz = -limit; dz <= limit; dz++) {
            for (int dx = -limit; dx <= limit; dx++) {
                int x = chunkX + dx;
                int z = chunkZ + dz;
                long key = pack(x, z);
                // The painter draws explored chunks only, so sampling any other chunk would
                // waste work and make the 'no cave data here' note disagree with the map.
                if (explored.contains(key)) {
                    captureCaveTerrain(minecraft.level, world, key, x, z);
                }
            }
        }
    }

    /** The cave colours for a chunk, or null when that chunk has not been sampled at this layer. */
    public static int[] caveTerrain(String world, long key) {
        Map<Long, int[]> map = caveLayerMap(world, false);
        return map == null ? null : map.get(key);
    }

    /** True when at least one chunk in the world has cave colours for the current layer. */
    public static boolean hasCaveData(String world) {
        Map<Long, int[]> map = caveLayerMap(world, false);
        return map != null && !map.isEmpty();
    }

    /**
     * Samples the block at the cave layer in every column of one chunk. Air is stored as a dark
     * cave colour rather than skipped, so an open cave is visible instead of looking like a hole
     * in the map. Nothing is stored until every column is loaded, like the surface capture.
     */
    private static void captureCaveTerrain(net.minecraft.world.level.Level level, String world,
                                           long key, int chunkX, int chunkZ) {
        if (level == null) {
            return;
        }
        Map<Long, int[]> map = caveLayerMap(world, true);
        if (map == null || map.containsKey(key)) {
            return;
        }
        int layer = VBVWorldMapOptions.caveLayer;
        if (layer < level.getMinY() || layer > level.getMaxY()) {
            return;
        }
        int[] colors = new int[TERRAIN_SAMPLES];
        int minY = level.getMinY();
        int span = Math.max(1, level.getMaxY() - minY);
        for (int sz = 0; sz < TERRAIN_SIDE; sz++) {
            for (int sx = 0; sx < TERRAIN_SIDE; sx++) {
                int index = sz * TERRAIN_SIDE + sx;
                int x = chunkX * 16 + sx;
                int z = chunkZ * 16 + sz;
                BlockPos sample = new BlockPos(x, layer, z);
                if (!level.hasChunkAt(sample)) {
                    return;
                }
                BlockState state = level.getBlockState(sample);
                if (state.isAir()) {
                    colors[index] = CAVE_AIR;
                    continue;
                }
                MapColor mapColor = state.getMapColor(level, sample);
                int color = VBVPolytone.mapColor(state.getBlock(), mapColor.id, mapColor.col);
                if (color == 0) {
                    color = 0x303030;
                }
                // Deeper layers are a little darker, but the layer stays readable.
                int shade = 150 + 80 * (layer - minY) / span;
                int r = ((color >> 16) & 255) * shade / 255;
                int g = ((color >> 8) & 255) * shade / 255;
                int b = (color & 255) * shade / 255;
                colors[index] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
        map.put(key, colors);
        dataVersion++;
    }

    /** True when at least one explored chunk in the world has sampled terrain to draw. */
    public static boolean hasTerrainData(String world) {
        Map<Long, int[]> terrain = TERRAIN.get(world);
        if (terrain == null || terrain.isEmpty()) {
            return false;
        }
        for (long key : exploredSet(world, false)) {
            if (terrain.containsKey(key)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Adds a chunk that came from somewhere other than walking there: an imported mod's server bridge can send the
     * whole world, and the player then sees it on the map without exploring it. The chunk is recorded as explored and
     * drawn like any other, and saved with the world the next time the map batches a save.
     *
     * @param colours 256 colours (0xFFRRGGBB, row by row) for the chunk's 16x16 columns
     */
    public static void ingestChunk(String world, int chunkX, int chunkZ, int[] colours) {
        if (world == null || colours == null || colours.length != TERRAIN_SAMPLES) return;
        loadWorld(world);
        long key = pack(chunkX, chunkZ);
        TERRAIN.computeIfAbsent(world, ignored -> new HashMap<>()).put(key, colours);
        exploredSet(world, true).add(key);
        SERIALIZED.remove(world);
        dataVersion++;
        worldMapDirty = true;
    }

    /** Saves the chunks a server just added once per batch, instead of rewriting the world for every chunk. */
    public static void flushIngested() {
        if (worldMapDirty && !lastWorld.isEmpty()) {
            saveWorld(lastWorld);
            worldMapDirty = storageWriteFailed;
            worldMapSaveTicks = 0;
        }
    }

    /** The address of the server the player is on, or "" in singleplayer. */
    public static String currentServerAddress() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.getCurrentServer() == null) return "";
        String address = minecraft.getCurrentServer().ip;
        return address == null ? "" : address;
    }

    /**
     * Erases the explored chunks, sampled terrain and cave layers of the current world in all
     * three dimensions. Waypoints are kept, and other servers and local worlds keep their maps.
     * The loaded copies and a pending save are dropped too, so the old map cannot be written
     * back after the reset.
     */
    public static void resetCurrentMap() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.level == null) return;
        String current = worldKey(minecraft);
        if (current.indexOf('|') < 0) return;
        for (String dimension : DIMENSIONS) {
            resetWorld(withDimension(current, dimension));
        }
        // Drop the pending save and the chunk the tick loop remembers, or leaving the world
        // would write the erased map straight back to storage.
        worldMapDirty = false;
        worldMapSaveTicks = 0;
        lastChunk = Long.MIN_VALUE;
        lastWorld = "";
        dataVersion++;
    }

    /**
     * Erases one dimension's map and writes its waypoints back on their own. The saved file
     * holds both, so it is read first and then replaced by a waypoints-only file.
     */
    private static void resetWorld(String world) {
        loadWorld(world);
        VBVStorage.removeText(storageKey(world));
        // Older builds wrote the dimension as ResourceKey debug text, so that copy goes too.
        String legacy = legacyWorldKey(world);
        if (legacy != null) {
            VBVStorage.removeText(storageKey(legacy));
        }
        EXPLORED.remove(world);
        TERRAIN.remove(world);
        SERIALIZED.remove(world);
        CAVE_TERRAIN.remove(world);
        LOADED_STORAGE_REVISION.remove(world);
        if (legacy != null) {
            EXPLORED.remove(legacy);
            TERRAIN.remove(legacy);
            SERIALIZED.remove(legacy);
            CAVE_TERRAIN.remove(legacy);
            WAYPOINTS.remove(legacy);
            LOADED_STORAGE_REVISION.remove(legacy);
        }
        if (WAYPOINTS.getOrDefault(world, Collections.emptyMap()).isEmpty()) {
            WAYPOINTS.remove(world);
        } else {
            // Writes the version line and the W: lines only, with no explored chunks.
            saveWorld(world);
        }
    }

    public static int terrainSide() { return TERRAIN_SIDE; }
    public static int terrainSampleCount() { return TERRAIN_SAMPLES; }

    public static int[] terrain(String world, long chunk) {
        Map<Long, int[]> terrain = TERRAIN.get(world);
        return terrain == null ? null : terrain.get(chunk);
    }

    public static long pack(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) ^ (chunkZ & 0xFFFFFFFFL);
    }

    public static int chunkX(long packed) { return (int) (packed >> 32); }
    public static int chunkZ(long packed) { return (int) packed; }

    public static void open(Screen parent) {
        VBVNav.open(new VBVWorldMapScreen(parent));
    }

    public static Set<Long> explored(String world) {
        return Collections.unmodifiableSet(exploredSet(world, false));
    }

    /**
     * Reads a saved world map into memory so another dimension can be shown without entering it.
     * The revision check inside {@link #loadWorld} makes repeated calls cheap.
     */
    public static void loadForView(String world) {
        if (world != null && !world.isEmpty()) {
            loadWorld(world);
        }
    }

    public static Map<String, VBVWaypoint> waypoints(String world) {
        return Collections.unmodifiableMap(WAYPOINTS.getOrDefault(world, Collections.emptyMap()));
    }

    public static void addWaypoint(String world, VBVWaypoint waypoint) {
        loadWorld(world);
        WAYPOINTS.computeIfAbsent(world, ignored -> new HashMap<>()).put(waypoint.id(), waypoint);
        saveWorld(world);
    }

    public static void removeWaypoint(String world, String id) {
        loadWorld(world);
        Map<String, VBVWaypoint> map = WAYPOINTS.get(world);
        if (map != null && map.remove(id) != null) saveWorld(world);
    }

    private static void loadWorld(String world) {
        long currentRevision = VBVStorage.revision();
        Long loadedRevision = LOADED_STORAGE_REVISION.get(world);
        if (loadedRevision != null && loadedRevision.longValue() == currentRevision) return;
        LOADED_STORAGE_REVISION.put(world, currentRevision);
        String stored = VBVStorage.getText(storageKey(world));
        boolean legacyLoaded = false;
        if (stored == null || stored.isEmpty()) {
            // Older builds stored the ResourceKey's debug text as the dimension part. Read that
            // map once more so explored chunks are not lost, then copy it to the plain-id key.
            String legacyWorld = legacyWorldKey(world);
            String legacyStored = legacyWorld == null ? null : VBVStorage.getText(storageKey(legacyWorld));
            if (legacyStored != null && !legacyStored.isEmpty()) {
                stored = legacyStored;
                legacyLoaded = true;
            }
        }
        boolean resampleNether = stored != null && !stored.isEmpty()
            && world.endsWith("|" + Level.NETHER.identifier())
            && !stored.startsWith(TERRAIN_VERSION);
        if (stored == null || stored.isEmpty()) {
            // A map file removed through the Storage Manager invalidates the
            // in-memory copy too; otherwise the next chunk save would recreate it.
            if (loadedRevision != null) {
                EXPLORED.remove(world);
                TERRAIN.remove(world);
                WAYPOINTS.remove(world);
                SERIALIZED.remove(world);
                dataVersion++;
                lastChunk = Long.MIN_VALUE;
                lastWorld = "";
            }
            return;
        }
        try {
            Set<Long> explored = exploredSet(world, true);
            Map<Long, int[]> terrain = TERRAIN.computeIfAbsent(world, ignored -> new HashMap<>());
            String[] lines = stored.split("\\n");
            for (String line : lines) {
                if (line.startsWith("E:")) {
                    explored.add(Long.parseLong(line.substring(2)));
                } else if (line.startsWith("T:")) {
                    int separator = line.indexOf(':', 2);
                    if (separator < 0) continue;
                    long chunk = Long.parseLong(line.substring(2, separator));
                    byte[] bytes = Base64.getDecoder().decode(line.substring(separator + 1));
                    ByteBuffer buffer = ByteBuffer.wrap(bytes);
                    int[] colors = new int[TERRAIN_SAMPLES];
                    if (bytes.length == TERRAIN_SAMPLES * Integer.BYTES) {
                        // Backward compatibility with the original full-ARGB storage format.
                        for (int i = 0; i < colors.length; i++) colors[i] = buffer.getInt();
                    } else if (bytes.length == TERRAIN_SAMPLES * Short.BYTES) {
                        // New saves use RGB565 to halve localStorage usage.
                        for (int i = 0; i < colors.length; i++) {
                            int rgb = buffer.getShort() & 0xFFFF;
                            int r = ((rgb >> 11) & 31) * 255 / 31;
                            int g = ((rgb >> 5) & 63) * 255 / 63;
                            int b = (rgb & 31) * 255 / 31;
                            colors[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
                        }
                    } else {
                        continue;
                    }
                    terrain.put(chunk, colors);
                } else if (line.startsWith("W:")) {
                    String[] parts = line.substring(2).split(":", 5);
                    if (parts.length == 5) {
                        String id = new String(Base64.getUrlDecoder().decode(parts[0]), java.nio.charset.StandardCharsets.UTF_8);
                        String name = new String(Base64.getUrlDecoder().decode(parts[1]), java.nio.charset.StandardCharsets.UTF_8);
                        int x = Integer.parseInt(parts[2]);
                        int y = Integer.parseInt(parts[3]);
                        int z = Integer.parseInt(parts[4]);
                        WAYPOINTS.computeIfAbsent(world, ignored -> new HashMap<>())
                            .put(id, new VBVWaypoint(id, name, x, y, z));
                    }
                }
            }
        } catch (Exception exception) {
            System.err.println("[VBV World Map] Could not restore saved map data: " + exception.getMessage());
        }
        if (resampleNether) {
            // Keep the explored set and waypoints; only the roof-height colours are dropped.
            TERRAIN.remove(world);
            SERIALIZED.remove(world);
            worldMapDirty = true;
        }
        if (legacyLoaded) {
            saveWorld(world);
        }
        dataVersion++;
    }

    private static void saveWorld(String world) {
        String data = serializeWorld(world);
        storageWriteFailed = !VBVStorage.putText(storageKey(world), data);
        if (storageWriteFailed) {
            System.err.println("[VBV World Map] Browser storage write failed; use Export Backup on the map screen.");
        }
    }

    /** Exports the current in-memory map even when browser storage is full. */
    public static void exportBackup(String world) {
        loadWorld(world);
        String safeName = world.replaceAll("[^A-Za-z0-9._-]", "_");
        downloadBackup("VBV-WorldMap-" + safeName + ".vbvmap.txt",
            "VBV-WORLDMAP-BACKUP-v1\nWORLD:" +
            Base64.getUrlEncoder().withoutPadding().encodeToString(world.getBytes(java.nio.charset.StandardCharsets.UTF_8)) +
            "\n" + serializeWorld(world));
    }

    public static boolean storageWriteFailed() { return storageWriteFailed || VBVStorage.writeFailed(); }

    /** Most recently serialized chunks for one world, capped so a long session cannot grow forever. */
    private static Map<Long, SerializedChunk> serializedCache(String world) {
        return SERIALIZED.computeIfAbsent(world,
            ignored -> new java.util.LinkedHashMap<Long, SerializedChunk>(256, 0.75F, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, SerializedChunk> eldest) {
                    return size() > MAX_SERIALIZED_CHUNKS;
                }
            });
    }

    private static String serializeWorld(String world) {
        StringBuilder output = new StringBuilder(TERRAIN_VERSION).append('\n');
        Set<Long> explored = exploredSet(world, false);
        Map<Long, int[]> terrain = TERRAIN.getOrDefault(world, Collections.emptyMap());
        Map<Long, SerializedChunk> cache = serializedCache(world);
        for (long chunk : explored) {
            output.append("E:").append(chunk).append('\n');
            int[] colors = terrain.get(chunk);
            if (colors != null && colors.length == TERRAIN_SAMPLES) {
                SerializedChunk cached = cache.get(chunk);
                if (cached == null || cached.colors != colors) {
                    ByteBuffer buffer = ByteBuffer.allocate(colors.length * Short.BYTES);
                    for (int color : colors) {
                        int r = (color >> 19) & 31;
                        int g = (color >> 10) & 63;
                        int b = (color >> 3) & 31;
                        buffer.putShort((short)((r << 11) | (g << 5) | b));
                    }
                    cached = new SerializedChunk(colors, "T:" + chunk + ':'
                        + Base64.getEncoder().encodeToString(buffer.array()) + '\n');
                    cache.put(chunk, cached);
                }
                output.append(cached.line);
            }
        }
        for (VBVWaypoint waypoint : WAYPOINTS.getOrDefault(world, Collections.emptyMap()).values()) {
            output.append("W:")
                .append(Base64.getUrlEncoder().withoutPadding().encodeToString(waypoint.id().getBytes(java.nio.charset.StandardCharsets.UTF_8))).append(':')
                .append(Base64.getUrlEncoder().withoutPadding().encodeToString(waypoint.name().getBytes(java.nio.charset.StandardCharsets.UTF_8))).append(':')
                .append(waypoint.x()).append(':').append(waypoint.y()).append(':').append(waypoint.z()).append('\n');
        }
        return output.toString();
    }

    @JSBody(params = {"filename", "content"}, script = "try { var blob = new Blob([content], {type: 'text/plain;charset=utf-8'}); var url = URL.createObjectURL(blob); var a = document.createElement('a'); a.href = url; a.download = filename; a.style.display = 'none'; document.body.appendChild(a); a.click(); a.remove(); window.setTimeout(function(){ URL.revokeObjectURL(url); }, 1500); } catch (e) { console.error('[VBV World Map] Backup download failed', e); }")
    private static native void downloadBackup(String filename, String content);

    /** Opens a browser file picker and restores a previously exported backup. */
    public static void importBackup() {
        importBackupFromFile();
    }

    @JSBody(script = "try { var input = document.createElement('input'); input.type = 'file'; input.accept = '.txt,.vbvmap'; input.onchange = function(){ var file = input.files && input.files[0]; if (!file) return; var reader = new FileReader(); reader.onload = function(){ try { var text = String(reader.result || ''); var lines = text.split(/\\r?\\n/); if (lines[0] !== 'VBV-WORLDMAP-BACKUP-v1' || !lines[1] || lines[1].indexOf('WORLD:') !== 0) throw new Error('This is not a VBV World Map backup'); var token = lines[1].substring(6); var payload = lines.slice(2).join('\\n'); var key = 'vbv.worldmap.v1.' + token; if (window.VBVStorage) { if (!window.VBVStorage.setTextSync(key, payload)) throw new Error('Could not write the selected storage folder'); } else { window.localStorage.setItem(key, payload); } if (window.VBVStorage && window.VBVStorage.refresh) window.VBVStorage.refresh(); window.alert('World map backup imported. Reopen the map to load it.'); } catch (e) { window.alert('Import failed. Browser storage may be full or blocked. If it is full, clear this site\\'s storage, reload, then import the backup again. Details: ' + e); } }; reader.readAsText(file); }; input.click(); } catch (e) { window.alert('Could not open the backup file picker: ' + e); }")
    private static native void importBackupFromFile();

    public static String worldKey(Minecraft minecraft) {
        if (minecraft.level == null) return "unknown";
        // The plain id, not ResourceKey.toString(): the map screen builds keys from ids such as
        // "minecraft:the_nether", and those two forms never matched before.
        String levelName = minecraft.level.dimension().identifier().toString();
        String server;
        if (minecraft.getCurrentServer() != null) {
            server = "server|" + minecraft.getCurrentServer().ip;
        } else {
            // Dimension alone is not a world identity: separate local saves even
            // when each is in the same dimension.
            var localServer = minecraft.getSingleplayerServer();
            String worldName = localServer == null ? "singleplayer" : localServer.getWorldData().getLevelName();
            server = "singleplayer|" + worldName;
        }
        return server + "|" + levelName;
    }

    private static String storageKey(String world) {
        return STORAGE_PREFIX + Base64.getUrlEncoder().withoutPadding()
            .encodeToString(world.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /**
     * The key older builds wrote, which used {@link net.minecraft.resources.ResourceKey#toString()}
     * as the dimension part. Returns null when the key has no dimension part.
     */
    private static String legacyWorldKey(String world) {
        int cut = world.lastIndexOf('|');
        if (cut < 0) {
            return null;
        }
        return world.substring(0, cut) + "|ResourceKey[minecraft:dimension / " + dimensionOf(world) + "]";
    }

    /** The plain dimension id of a world key, also understood for keys saved by older builds. */
    public static String dimensionOf(String world) {
        if (world == null) {
            return "";
        }
        int cut = world.lastIndexOf('|');
        String dimension = cut < 0 ? world : world.substring(cut + 1);
        if (dimension.startsWith("ResourceKey[") && dimension.endsWith("]")) {
            int slash = dimension.lastIndexOf(" / ");
            if (slash >= 0) {
                dimension = dimension.substring(slash + 3, dimension.length() - 1);
            }
        }
        return dimension;
    }

    /** Replaces the dimension part of a world key with a plain id. */
    public static String withDimension(String world, String dimension) {
        int cut = world.lastIndexOf('|');
        return (cut < 0 ? world : world.substring(0, cut)) + "|" + dimension;
    }

    private static Set<Long> exploredSet(String world, boolean create) {
        if (create) return EXPLORED.computeIfAbsent(world, ignored -> new HashSet<>());
        return EXPLORED.getOrDefault(world, Collections.emptySet());
    }

    public static int playerBlockX() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.player == null ? 0 : minecraft.player.blockPosition().getX();
    }

    public static int playerBlockZ() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.player == null ? 0 : minecraft.player.blockPosition().getZ();
    }
}

package com.melonman106.vbvclient;

import java.io.DataInputStream;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.MovingBlockRenderState;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.atlas.SpriteSource;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * OptiFine connected textures (CTM) for resource packs, standard 8-way {@code method=ctm}.
 *
 * <p>A pack puts {@code assets/<namespace>/optifine/ctm/<folder>/<name>.properties} next to
 * {@code 0.png} ... {@code 46.png}. The properties name the blocks or sprites to replace
 * ({@code matchBlocks}, {@code matchTiles}), the 47 tiles ({@code tiles=0-46}), the optional
 * face list and the connection rule. At resource reload the tile PNGs are added to the block
 * atlas as their own sprites; while a section is built, a full block face whose block matches
 * picks a tile from the 8 neighbour blocks and its UVs are remapped from the block's sprite
 * into the tile's atlas region.</p>
 *
 * <p>This follows the standard CTM behaviour of OptiFine and Continuity (used as a behavioural
 * reference only). Not read: {@code ctm_compact}, overlays and the horizontal, vertical, top,
 * random, repeat and fixed methods, {@code biomes}, {@code heights}, block entity {@code name},
 * {@code innerSeams}, and texture-of-texture matching for {@code connect=tile} (it uses block
 * identity instead). Those rules are skipped or approximated and reported once in the log.</p>
 *
 * <p>The hooks are in {@code SpriteLoader.loadAndStitch} (add the tile sprites),
 * {@code TextureAtlas.upload} (resolve them) and {@code ModelBlockRenderer.putQuadWithTint}
 * (choose a tile per face); see patch_ctm_hooks.py. The feature is inert when no pack has CTM
 * files, or when Connected Textures is switched off in Modded Settings.</p>
 */
public final class VBVCtm {
    private static final String LOG = "[VBV CTM] ";
    /** Stop adding tiles well before a 4096x4096 block atlas is full; vanilla sprites need the rest. */
    private static final long MAX_TILE_PIXELS = 4_000_000L;
    private static final int TILE_COUNT = 47;

    private static volatile boolean enabled = true;
    private static volatile Map<Identifier, List<Rule>> tileLookup = Map.of();
    private static volatile Map<Block, List<Rule>> blockLookup = Map.of();
    private static volatile List<Rule> stateRules = List.of();
    private static volatile Scan pending;
    private static final Set<String> reported = Collections.synchronizedSet(new HashSet<>());
    private static final ThreadLocal<BlockPos.MutableBlockPos> NEIGHBOUR = ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);
    // Reused per render thread so a replacing quad does not allocate its UV and neighbour scratch arrays on every face.
    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private static final class Scratch {
        final long[] uv = new long[4];
        final float[] u = new float[4];
        final float[] v = new float[4];
        final boolean[] cardinal = new boolean[4];
        final boolean[] diagonal = new boolean[4];
    }

    /** Per face and texture orientation, the four in-plane directions in OptiFine's order. */
    private static final Direction[][][] DIRECTIONS = new Direction[6][8][];

    static {
        for (Direction face : Direction.values()) {
            Direction textureUp = face == Direction.UP ? Direction.NORTH : (face == Direction.DOWN ? Direction.SOUTH : Direction.UP);
            Direction textureLeft = face.getAxisDirection() == Direction.AxisDirection.NEGATIVE
                ? textureUp.getClockWise(face.getAxis())
                : textureUp.getCounterClockWise(face.getAxis());
            Direction[] base = {textureLeft, textureUp.getOpposite(), textureLeft.getOpposite(), textureUp};
            Direction[][] map = DIRECTIONS[face.ordinal()];
            map[0] = base;
            map[1] = shift(base, 1);
            map[2] = shift(base, 2);
            map[3] = shift(base, 3);
            map[4] = swap(base, 0, 2);
            map[5] = swap(map[1], 0, 2);
            map[6] = swap(map[2], 0, 2);
            map[7] = swap(map[3], 0, 2);
        }
    }

    private VBVCtm() {}

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static void toggle() {
        enabled = !enabled;
    }

    /**
     * Adds the pack's CTM tiles to the block atlas. Called by the patched
     * {@code SpriteLoader.loadAndStitch}; other atlases are returned unchanged.
     */
    public static List<SpriteSource.Loader> addTiles(Identifier atlas, ResourceManager manager, List<SpriteSource.Loader> loaders) {
        if (!TextureAtlas.LOCATION_BLOCKS.equals(atlas)) {
            return loaders;
        }
        if (!enabled) {
            pending = Scan.EMPTY;
            return loaders;
        }
        try {
            Scan scan = scan(manager);
            pending = scan;
            if (scan.loaders.isEmpty()) {
                return loaders;
            }
            List<SpriteSource.Loader> combined = new ArrayList<>(loaders.size() + scan.loaders.size());
            combined.addAll(loaders);
            combined.addAll(scan.loaders);
            return combined;
        } catch (Throwable t) {
            log("could not read connected textures: " + t);
            pending = Scan.EMPTY;
            return loaders;
        }
    }

    /**
     * Resolves the tile sprite IDs against the freshly stitched block atlas and publishes the
     * rules for the section workers. Called by the patched {@code TextureAtlas.upload}.
     */
    public static void acceptAtlas(Identifier atlas, Map<Identifier, TextureAtlasSprite> regions) {
        if (!TextureAtlas.LOCATION_BLOCKS.equals(atlas)) {
            return;
        }
        Scan scan = pending;
        if (scan == null) {
            return;
        }
        pending = null;
        try {
            for (Rule rule : scan.rules) {
                TextureAtlasSprite[] sprites = new TextureAtlasSprite[TILE_COUNT];
                for (int i = 0; i < TILE_COUNT; i++) {
                    Identifier id = rule.spriteIds[i];
                    if (id != null) {
                        sprites[i] = regions.get(id);
                    }
                }
                rule.sprites = sprites;
            }

            Map<Identifier, List<Rule>> byTile = new HashMap<>();
            Map<Block, List<Rule>> byBlock = new HashMap<>();
            List<Rule> byState = new ArrayList<>();
            for (Rule rule : scan.rules) {
                if (rule.matchTiles != null) {
                    for (Identifier tile : rule.matchTiles) {
                        byTile.computeIfAbsent(tile, key -> new ArrayList<>()).add(rule);
                    }
                } else if (rule.matchBlocks != null) {
                    boolean plain = true;
                    for (BlockMatch match : rule.matchBlocks) {
                        if (!match.properties.isEmpty()) {
                            plain = false;
                            break;
                        }
                    }
                    if (plain) {
                        for (BlockMatch match : rule.matchBlocks) {
                            byBlock.computeIfAbsent(match.block, key -> new ArrayList<>()).add(rule);
                        }
                    } else {
                        byState.add(rule);
                    }
                }
            }

            Map<Identifier, List<Rule>> frozenTile = new HashMap<>();
            byTile.forEach((key, value) -> frozenTile.put(key, List.copyOf(value)));
            Map<Block, List<Rule>> frozenBlock = new HashMap<>();
            byBlock.forEach((key, value) -> frozenBlock.put(key, List.copyOf(value)));
            tileLookup = Map.copyOf(frozenTile);
            blockLookup = Map.copyOf(frozenBlock);
            stateRules = List.copyOf(byState);
            if (!scan.rules.isEmpty()) {
                log("loaded " + scan.rules.size() + " rule(s) and " + scan.tileCount + " tile sprite(s)");
            }
        } catch (Throwable t) {
            log("could not apply connected textures: " + t);
            tileLookup = Map.of();
            blockLookup = Map.of();
            stateRules = List.of();
        }
    }

    /**
     * Returns the quad with the connected tile's sprite and atlas UVs, or the original quad when
     * no rule applies. Called by the patched {@code ModelBlockRenderer.putQuadWithTint}.
     */
    public static BakedQuad quad(BakedQuad quad, BlockState state, BlockAndTintGetter level, BlockPos pos) {
        if (!enabled || level instanceof MovingBlockRenderState || !quad.isFullBlockBoundaryFace()) {
            return quad;
        }
        Map<Identifier, List<Rule>> tiles = tileLookup;
        Map<Block, List<Rule>> blocks = blockLookup;
        List<Rule> states = stateRules;
        if (tiles.isEmpty() && blocks.isEmpty() && states.isEmpty()) {
            return quad;
        }

        TextureAtlasSprite base = quad.materialInfo().sprite();
        Identifier baseName = base.contents() != null ? base.contents().name() : null;
        if (baseName != null) {
            List<Rule> list = tiles.get(baseName);
            if (list != null) {
                for (Rule rule : list) {
                    BakedQuad replaced = replacement(rule, quad, state, level, pos, base);
                    if (replaced != null) {
                        return replaced;
                    }
                }
            }
        }
        List<Rule> list = blocks.get(state.getBlock());
        if (list != null) {
            for (Rule rule : list) {
                BakedQuad replaced = replacement(rule, quad, state, level, pos, base);
                if (replaced != null) {
                    return replaced;
                }
            }
        }
        for (Rule rule : states) {
            BakedQuad replaced = replacement(rule, quad, state, level, pos, base);
            if (replaced != null) {
                return replaced;
            }
        }
        return quad;
    }

    private static BakedQuad replacement(Rule rule, BakedQuad quad, BlockState state, BlockAndTintGetter level, BlockPos pos,
                                         TextureAtlasSprite base) {
        if (!rule.matches(state, base)) {
            return null;
        }
        int tile = rule.tileFor(quad, state, level, pos);
        if (tile < 0) {
            return null;
        }
        TextureAtlasSprite sprite = rule.sprites[tile];
        if (sprite == null) {
            // <default> (or a tile that failed to load): the first matching rule still stops here.
            return quad;
        }
        return remap(quad, base, sprite);
    }

    private static BakedQuad remap(BakedQuad quad, TextureAtlasSprite base, TextureAtlasSprite sprite) {
        if (!sprite.atlasLocation().equals(base.atlasLocation())) {
            return quad;
        }
        float u0 = base.getU0();
        float u1 = base.getU1();
        float v0 = base.getV0();
        float v1 = base.getV1();
        if (u1 <= u0 || v1 <= v0) {
            return quad;
        }
        long[] uv = SCRATCH.get().uv;
        for (int i = 0; i < 4; i++) {
            float localU = (UVPair.unpackU(quad.packedUV(i)) - u0) / (u1 - u0);
            float localV = (UVPair.unpackV(quad.packedUV(i)) - v0) / (v1 - v0);
            localU = Math.max(0.0F, Math.min(1.0F, localU));
            localV = Math.max(0.0F, Math.min(1.0F, localV));
            uv[i] = UVPair.pack(sprite.getU(localU), sprite.getV(localV));
        }
        BakedQuad.MaterialInfo old = quad.materialInfo();
        BakedQuad.MaterialInfo info = new BakedQuad.MaterialInfo(
            sprite,
            ChunkSectionLayer.byTransparency(sprite.transparency()),
            old.itemRenderType(),
            old.itemGlintRenderType(),
            old.itemGlintSpecialRenderType(),
            old.tintIndex(),
            old.shadeDirectionOverride(),
            old.lightEmission()
        );
        return new BakedQuad(
            quad.position0(), quad.position1(), quad.position2(), quad.position3(),
            uv[0], uv[1], uv[2], uv[3], quad.direction(), info
        );
    }

    // ------------------------------------------------------------------------------------------------
    // Reading the packs.

    private static Scan scan(ResourceManager manager) {
        Map<Identifier, Resource> files = new java.util.TreeMap<>();
        files.putAll(manager.listResources("optifine/ctm", id -> id.getPath().endsWith(".properties")));
        files.putAll(manager.listResources("mcpatcher/ctm", id -> id.getPath().endsWith(".properties")));

        List<Rule> candidates = new ArrayList<>();
        for (Map.Entry<Identifier, Resource> entry : files.entrySet()) {
            try {
                Rule rule = parse(entry.getKey(), entry.getValue());
                if (rule != null) {
                    candidates.add(rule);
                }
            } catch (Throwable t) {
                logOnce("could not read " + entry.getKey() + ": " + t);
            }
        }
        // OptiFine processes the properties in alphabetical order; the first matching rule wins.
        candidates.sort((a, b) -> a.source.compareTo(b.source));

        Map<Identifier, Identifier> spriteIds = new LinkedHashMap<>();
        List<SpriteSource.Loader> loaders = new ArrayList<>();
        List<Rule> rules = new ArrayList<>();
        long usedPixels = 0L;
        int nextSprite = 0;
        for (Rule rule : candidates) {
            Map<Identifier, Identifier> fresh = new LinkedHashMap<>();
            long freshPixels = 0L;
            boolean overBudget = false;
            for (int i = 0; i < TILE_COUNT; i++) {
                Identifier file = rule.tileFiles[i];
                if (file == null || spriteIds.containsKey(file) || fresh.containsKey(file)) {
                    continue;
                }
                Resource resource = manager.getResource(file).orElse(null);
                if (resource == null) {
                    rule.tileFiles[i] = null;
                    continue;
                }
                long pixels = pngPixels(resource);
                if (pixels <= 0L) {
                    rule.tileFiles[i] = null;
                    continue;
                }
                if (usedPixels + freshPixels + pixels > MAX_TILE_PIXELS) {
                    overBudget = true;
                    break;
                }
                fresh.put(file, Identifier.fromNamespaceAndPath("minecraft", "vbvctm/t" + nextSprite++));
                freshPixels += pixels;
            }
            if (overBudget) {
                logOnce("the block atlas has no room left for " + rule.source + "; that rule was skipped");
                continue;
            }

            for (int i = 0; i < TILE_COUNT; i++) {
                Identifier file = rule.tileFiles[i];
                if (file == null) {
                    continue;
                }
                Identifier sprite = fresh.containsKey(file) ? fresh.get(file) : spriteIds.get(file);
                rule.spriteIds[i] = sprite;
            }
            for (Map.Entry<Identifier, Identifier> entry : fresh.entrySet()) {
                Identifier file = entry.getKey();
                Identifier sprite = entry.getValue();
                spriteIds.put(file, sprite);
                loaders.add(loader -> {
                    Resource resource = manager.getResource(file).orElse(null);
                    return resource == null ? null : loader.loadSprite(sprite, resource);
                });
            }
            usedPixels += freshPixels;
            rules.add(rule);
        }
        return new Scan(List.copyOf(rules), spriteIds.size(), List.copyOf(loaders));
    }

    private static Rule parse(Identifier source, Resource resource) throws Exception {
        Properties properties = new Properties();
        try (Reader reader = resource.openAsReader()) {
            properties.load(reader);
        }

        String method = properties.getProperty("method", "ctm").trim().toLowerCase(Locale.ROOT);
        if (!"ctm".equals(method)) {
            logOnce("method=" + method + " is not supported (only standard ctm) in " + source);
            return null;
        }
        if (properties.getProperty("biomes") != null || properties.getProperty("heights") != null
            || properties.getProperty("minHeight") != null || properties.getProperty("maxHeight") != null
            || properties.getProperty("name") != null) {
            logOnce("height/biome/name restrictions are not read; skipped " + source);
            return null;
        }
        if (Boolean.parseBoolean(properties.getProperty("innerSeams", "false"))) {
            logOnce("innerSeams is not read; it is ignored for " + source);
        }

        String baseDir = directory(source.getPath());
        List<VBVCtmCore.TileRef> tileRefs = VBVCtmCore.tiles(properties.getProperty("tiles"), baseDir, source.getNamespace());
        if (tileRefs.size() < TILE_COUNT) {
            logOnce("expected " + TILE_COUNT + " tiles, got " + tileRefs.size() + " in " + source);
            return null;
        }
        VBVCtmCore.TileRef[] tiles = new VBVCtmCore.TileRef[TILE_COUNT];
        for (int i = 0; i < TILE_COUNT; i++) {
            VBVCtmCore.TileRef ref = tileRefs.get(i);
            if (ref.skip()) {
                logOnce("a <skip> tile is not valid for standard ctm in " + source);
                return null;
            }
            tiles[i] = ref;
        }

        Set<Identifier> matchTiles = null;
        String tilesRaw = properties.getProperty("matchTiles");
        if (tilesRaw != null) {
            List<VBVCtmCore.TileRef> refs = VBVCtmCore.matchTiles(tilesRaw, baseDir, source.getNamespace());
            matchTiles = new LinkedHashSet<>();
            for (VBVCtmCore.TileRef ref : refs) {
                Identifier id = Identifier.tryBuild(ref.namespace(), ref.path());
                if (id != null) {
                    matchTiles.add(id);
                }
            }
            if (matchTiles.isEmpty()) {
                logOnce("matchTiles has no usable sprite in " + source);
                return null;
            }
        }

        List<BlockMatch> matchBlocks = null;
        String blocksRaw = properties.getProperty("matchBlocks");
        if (blocksRaw != null) {
            matchBlocks = parseBlocks(blocksRaw, source);
            if (matchBlocks.isEmpty()) {
                logOnce("matchBlocks has no usable block in " + source);
                return null;
            }
        }

        if (matchTiles == null && matchBlocks == null) {
            String name = source.getPath();
            name = name.substring(name.lastIndexOf('/') + 1);
            if (name.startsWith("block_") && name.endsWith(".properties")) {
                Identifier blockId = Identifier.tryParse(name.substring(6, name.length() - ".properties".length()));
                if (blockId != null) {
                    Block block = BuiltInRegistries.BLOCK.getOptional(blockId).orElse(null);
                    if (block != null) {
                        matchBlocks = List.of(new BlockMatch(block, Map.of()));
                    }
                }
            }
        }
        if (matchTiles == null && matchBlocks == null) {
            logOnce("no matchBlocks or matchTiles in " + source);
            return null;
        }

        int faces = VBVCtmCore.faces(properties.getProperty("faces"));
        if (faces == 0) {
            logOnce("faces has no usable face in " + source);
            return null;
        }

        String connectRaw = properties.getProperty("connect", matchBlocks != null ? "block" : "tile");
        int connect;
        switch (connectRaw.trim().toLowerCase(Locale.ROOT)) {
            case "block" -> connect = CONNECT_BLOCK;
            case "state" -> connect = CONNECT_STATE;
            case "tile" -> {
                connect = CONNECT_BLOCK;
                logOnce("connect=tile is approximated with block identity in " + source);
            }
            default -> {
                logOnce("unknown connect=" + connectRaw + " in " + source);
                return null;
            }
        }

        Identifier[] tileFiles = new Identifier[TILE_COUNT];
        for (int i = 0; i < TILE_COUNT; i++) {
            VBVCtmCore.TileRef ref = tiles[i];
            if (ref.fallback()) {
                continue;
            }
            Identifier file = Identifier.tryBuild(ref.namespace(), ref.path());
            if (file == null) {
                logOnce("invalid tile path in " + source);
                return null;
            }
            tileFiles[i] = file;
        }
        return new Rule(source.toString(), matchTiles, matchBlocks, faces, connect, tileFiles);
    }

    private static List<BlockMatch> parseBlocks(String raw, Identifier source) {
        List<BlockMatch> out = new ArrayList<>();
        for (String token : raw.trim().split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            try {
                String[] parts = token.split(":");
                Identifier blockId;
                int start;
                if (parts.length == 1 || parts[1].contains("=")) {
                    blockId = Identifier.tryParse(parts[0]);
                    start = 1;
                } else {
                    blockId = Identifier.tryBuild(parts[0], parts[1]);
                    start = 2;
                }
                if (blockId == null) {
                    logOnce("invalid block id '" + token + "' in " + source);
                    continue;
                }
                Block block = BuiltInRegistries.BLOCK.getOptional(blockId).orElse(null);
                if (block == null) {
                    logOnce("unknown block '" + blockId + "' in " + source);
                    continue;
                }
                Map<Property<?>, Set<String>> properties = new LinkedHashMap<>();
                boolean bad = false;
                for (int i = start; i < parts.length; i++) {
                    String part = parts[i];
                    int equals = part.indexOf('=');
                    if (equals <= 0 || equals >= part.length() - 1) {
                        bad = true;
                        break;
                    }
                    Property<?> property = block.getStateDefinition().getProperty(part.substring(0, equals));
                    if (property == null) {
                        logOnce("unknown property '" + part.substring(0, equals) + "' on " + blockId + " in " + source);
                        bad = true;
                        break;
                    }
                    Set<String> values = new LinkedHashSet<>();
                    for (String value : part.substring(equals + 1).split(",")) {
                        if (!value.isEmpty()) {
                            values.add(value);
                        }
                    }
                    if (values.isEmpty()) {
                        bad = true;
                        break;
                    }
                    Set<String> previous = properties.get(property);
                    if (previous == null) {
                        properties.put(property, values);
                    } else {
                        Set<String> merged = new LinkedHashSet<>(previous);
                        merged.addAll(values);
                        properties.put(property, merged);
                    }
                }
                if (!bad) {
                    out.add(new BlockMatch(block, properties));
                }
            } catch (Throwable t) {
                logOnce("could not parse matchBlocks entry '" + token + "' in " + source + ": " + t);
            }
        }
        return out;
    }

    private static long pngPixels(Resource resource) {
        try (DataInputStream in = new DataInputStream(resource.open())) {
            byte[] signature = new byte[8];
            in.readFully(signature);
            if ((signature[0] & 0xFF) != 137 || signature[1] != 'P' || signature[2] != 'N' || signature[3] != 'G') {
                return 0L;
            }
            int length = in.readInt();
            int type = in.readInt();
            if (length != 13 || type != 0x49484452) {
                return 0L;
            }
            int width = in.readInt();
            int height = in.readInt();
            return width > 0 && height > 0 ? (long) width * height : 0L;
        } catch (Throwable t) {
            return 0L;
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Per-face direction, orientation and drawing.

    private static int textureOrientation(BakedQuad quad) {
        TextureAtlasSprite sprite = quad.materialInfo().sprite();
        float du = sprite.getU1() - sprite.getU0();
        float dv = sprite.getV1() - sprite.getV0();
        if (du == 0.0F || dv == 0.0F) {
            return 0;
        }
        float u0 = sprite.getU0();
        float v0 = sprite.getV0();
        Scratch scratch = SCRATCH.get();
        float[] u = scratch.u;
        float[] v = scratch.v;
        for (int i = 0; i < 4; i++) {
            u[i] = (UVPair.unpackU(quad.packedUV(i)) - u0) / du;
            v[i] = (UVPair.unpackV(quad.packedUV(i)) - v0) / dv;
        }
        float tm00 = u[3] - u[1];
        float tm01 = v[3] - v[1];
        float tm10 = u[2] - u[0];
        float tm11 = v[2] - v[0];
        float determinant = tm00 * tm11 - tm10 * tm01;
        if (determinant == 0.0F) {
            return 0;
        }
        float s = 1.0F / determinant;
        float itm10 = -tm10 * s;
        float itm11 = tm00 * s;

        int xAxis;
        int xSign;
        int yAxis;
        int ySign;
        switch (quad.direction()) {
            case DOWN -> {
                xAxis = 0;
                xSign = 1;
                yAxis = 2;
                ySign = 1;
            }
            case UP -> {
                xAxis = 0;
                xSign = 1;
                yAxis = 2;
                ySign = -1;
            }
            case NORTH -> {
                xAxis = 0;
                xSign = -1;
                yAxis = 1;
                ySign = 1;
            }
            case SOUTH -> {
                xAxis = 0;
                xSign = 1;
                yAxis = 1;
                ySign = 1;
            }
            case WEST -> {
                xAxis = 2;
                xSign = 1;
                yAxis = 1;
                ySign = 1;
            }
            case EAST -> {
                xAxis = 2;
                xSign = -1;
                yAxis = 1;
                ySign = 1;
            }
            default -> {
                return 0;
            }
        }

        float pm00 = component(quad.position(3), xAxis) - component(quad.position(1), xAxis);
        float pm01 = component(quad.position(3), yAxis) - component(quad.position(1), yAxis);
        float pm10 = component(quad.position(2), xAxis) - component(quad.position(0), xAxis);
        float pm11 = component(quad.position(2), yAxis) - component(quad.position(0), yAxis);

        float x = -(pm00 * itm10 + pm10 * itm11) * xSign;
        float y = -(pm01 * itm10 + pm11 * itm11) * ySign;
        return (Math.abs(y) >= Math.abs(x) ? (y > 0 ? 0 : 2) : (x > 0 ? 3 : 1)) + (determinant < 0.0F ? 4 : 0);
    }

    private static float component(org.joml.Vector3fc vector, int axis) {
        return switch (axis) {
            case 0 -> vector.x();
            case 1 -> vector.y();
            default -> vector.z();
        };
    }

    private static boolean connects(BlockAndTintGetter level, BlockState state, BlockPos pos, int connect) {
        BlockState other = level.getBlockState(pos);
        return connect == CONNECT_STATE ? other == state : other.getBlock() == state.getBlock();
    }

    private static Direction[] shift(Direction[] source, int amount) {
        Direction[] result = new Direction[4];
        for (int i = 0; i < 4; i++) {
            result[i] = source[(i + amount) & 3];
        }
        return result;
    }

    private static Direction[] swap(Direction[] source, int first, int second) {
        Direction[] result = source.clone();
        Direction value = result[first];
        result[first] = result[second];
        result[second] = value;
        return result;
    }

    private static String directory(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash);
    }

    private static void log(String message) {
        System.out.println(LOG + message);
    }

    private static void logOnce(String message) {
        if (reported.add(message)) {
            System.out.println(LOG + message);
        }
    }

    // ------------------------------------------------------------------------------------------------

    private record Scan(List<Rule> rules, int tileCount, List<SpriteSource.Loader> loaders) {
        static final Scan EMPTY = new Scan(List.of(), 0, List.of());
    }

    private record BlockMatch(Block block, Map<Property<?>, Set<String>> properties) {
        @SuppressWarnings({"rawtypes", "unchecked"})
        boolean matches(BlockState state) {
            if (state.getBlock() != this.block) {
                return false;
            }
            for (Map.Entry<Property<?>, Set<String>> entry : this.properties.entrySet()) {
                Property property = entry.getKey();
                if (!entry.getValue().contains(property.getName(state.getValue(property)))) {
                    return false;
                }
            }
            return true;
        }
    }

    private static final class Rule {
        final String source;
        final Set<Identifier> matchTiles;
        final List<BlockMatch> matchBlocks;
        final int faces;
        final int connect;
        final Identifier[] tileFiles;
        final Identifier[] spriteIds = new Identifier[TILE_COUNT];
        TextureAtlasSprite[] sprites;

        Rule(String source, Set<Identifier> matchTiles, List<BlockMatch> matchBlocks, int faces, int connect,
             Identifier[] tileFiles) {
            this.source = source;
            this.matchTiles = matchTiles;
            this.matchBlocks = matchBlocks;
            this.faces = faces;
            this.connect = connect;
            this.tileFiles = tileFiles;
        }

        boolean matches(BlockState state, TextureAtlasSprite base) {
            if (this.matchTiles != null) {
                if (base.contents() == null || !this.matchTiles.contains(base.contents().name())) {
                    return false;
                }
            }
            if (this.matchBlocks != null) {
                boolean matched = false;
                for (BlockMatch match : this.matchBlocks) {
                    if (match.matches(state)) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    return false;
                }
            }
            return true;
        }

        int tileFor(BakedQuad quad, BlockState state, BlockAndTintGetter level, BlockPos pos) {
            Direction face = quad.direction();
            if ((this.faces & (1 << face.ordinal())) == 0) {
                return -1;
            }
            Direction[] directions = DIRECTIONS[face.ordinal()][textureOrientation(quad)];
            BlockPos.MutableBlockPos neighbour = NEIGHBOUR.get();
            Scratch scratch = SCRATCH.get();
            boolean[] cardinal = scratch.cardinal;
            boolean[] diagonal = scratch.diagonal;
            for (int i = 0; i < 4; i++) {
                cardinal[i] = connects(level, state, neighbour.set(pos).move(directions[i]), this.connect);
                diagonal[i] = false;
            }
            for (int i = 0; i < 4; i++) {
                int next = (i + 1) & 3;
                if (cardinal[i] && cardinal[next]) {
                    diagonal[i] = connects(level, state, neighbour.set(pos).move(directions[i]).move(directions[next]), this.connect);
                }
            }
            return VBVCtmCore.tile(VBVCtmCore.connectionMask(cardinal, diagonal));
        }
    }

    private static final int CONNECT_BLOCK = 0;
    private static final int CONNECT_STATE = 1;
}

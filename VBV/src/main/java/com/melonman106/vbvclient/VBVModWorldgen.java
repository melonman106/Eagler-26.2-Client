package com.melonman106.vbvclient;

import com.melonman106.vbvclient.mods.ModBootstrap;
import com.melonman106.vbvclient.mods.ModPackage;
import com.melonman106.vbvclient.mods.ModWorldgen;
import com.melonman106.vbvclient.mods.ModWorldgenRules;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

/**
 * Puts the ores an imported mod declares in {@code worldgen.json} into newly generated chunks.
 *
 * <p>The integrated server runs this from {@code ChunkGenerator.applyBiomeDecoration} after the game's own features
 * have run, so a mod's ore can replace the stone the chunk already has. {@link ModWorldgen#place} decides the
 * positions; this class resolves the block, checks the rule's biome and replace lists and sets it.</p>
 *
 * <p>Chunk generation must never fail because of a mod: every call is guarded, one bad rule skips only its own
 * placements, and an unexpected error stops the hook for the rest of the session with one console line.</p>
 */
public final class VBVModWorldgen {
    /** Upper bound on the blocks one chunk may receive, so a large modpack cannot slow terrain generation. */
    private static final int MAX_BLOCKS_PER_CHUNK = 192;
    /** Upper bound on the positions one chunk looks at, including the ones the replace list rejects. */
    private static final int MAX_LOOKS_PER_CHUNK = 1024;
    /** Small cache; the registry is frozen after bootstrap, so a resolved block state never changes. */
    private static final Map<String, BlockState> STATES = new HashMap<>();

    private static boolean stopped;
    private static boolean inside;

    private VBVModWorldgen() {}

    /** Adds the mods' ores to one decorated chunk. Never throws. */
    public static void decorate(WorldGenLevel level, ChunkAccess chunk) {
        if (stopped || inside) return;
        inside = true;
        try {
            place(level, chunk);
        } catch (Throwable t) {
            stopped = true;
            System.err.println("[VBV worldgen] mod ores stopped for this session: " + t);
        } finally {
            inside = false;
        }
    }

    private static void place(WorldGenLevel level, ChunkAccess chunk) {
        if (level == null || chunk == null) return;
        List<ModPackage> mods;
        try {
            mods = ModBootstrap.loaded();
        } catch (Throwable t) {
            return;
        }
        if (mods.isEmpty()) return;
        long seed = level.getSeed();
        int chunkX = chunk.getPos().x();
        int chunkZ = chunk.getPos().z();
        int baseX = chunk.getPos().getMinBlockX();
        int baseZ = chunk.getPos().getMinBlockZ();
        int placed = 0;
        int looked = 0;
        for (ModPackage pkg : mods) {
            ModWorldgen.Def def = pkg.worldgen;
            if (def == null || def.isEmpty()) continue;
            Map<String, ModWorldgenRules.Rule> rules;
            try {
                rules = ModWorldgenRules.byBlock(def);
            } catch (Throwable t) {
                continue;
            }
            for (ModWorldgen.Placement spot : ModWorldgen.place(def, seed, chunkX, chunkZ)) {
                if (placed >= MAX_BLOCKS_PER_CHUNK || looked++ >= MAX_LOOKS_PER_CHUNK) return;
                ModWorldgenRules.Rule rule = rules.get(spot.block());
                BlockState state = state(spot.block());
                if (state == null) continue;
                BlockPos pos = new BlockPos(baseX + spot.x(), spot.y(), baseZ + spot.z());
                if (rule != null && !biomes(level, pos, rule.biomes())) continue;
                if (rule != null && !replaces(level, pos, rule.replace())) continue;
                try {
                    if (level.getBlockState(pos).getBlock() == state.getBlock()) continue;
                    // Flag 2 writes the block and tells the client, the same as a vanilla ore feature; neighbour
                    // updates are skipped because the chunks around this one are still being generated.
                    level.setBlock(pos, state, 2);
                    placed++;
                } catch (RuntimeException ignored) {
                    // A position outside this chunk's height is skipped; the next one may still fit.
                }
            }
        }
    }

    /** The block state for a mod block id, or null when the game does not have that block. */
    private static BlockState state(String id) {
        if (id == null || id.isEmpty()) return null;
        BlockState known = STATES.get(id);
        if (known != null) return known;
        Block block;
        try {
            // Identifier.parse throws IdentifierException (a RuntimeException) on a malformed id, so a
            // bad rule from a mod cannot reach chunk generation.
            block = BuiltInRegistries.BLOCK.getValue(Identifier.parse(id));
        } catch (RuntimeException ignored) {
            return null;
        }
        if (block == null) return null;
        BlockState state = block.defaultBlockState();
        if (STATES.size() < 512) STATES.put(id, state);
        return state;
    }

    /** True when the chunk's biome at this position is in the rule's list (or the list is empty). */
    private static boolean biomes(WorldGenLevel level, BlockPos pos, List<String> list) {
        if (list == null || list.isEmpty()) return true;
        Holder<Biome> biome;
        try {
            biome = level.getBiome(pos);
        } catch (Throwable t) {
            return true;
        }
        if (biome == null) return true;
        String id;
        try {
            id = biome.unwrapKey().map(key -> key.identifier().toString()).orElse("");
        } catch (Throwable t) {
            return true;
        }
        return ModWorldgenRules.matches(list, id, tag -> {
            try {
                return biome.is(TagKey.create(Registries.BIOME, Identifier.parse(tag)));
            } catch (RuntimeException e) {
                return false;
            }
        });
    }

    /** True when the block already at this position may be replaced by the rule (or the list is empty). */
    private static boolean replaces(WorldGenLevel level, BlockPos pos, List<String> list) {
        if (list == null || list.isEmpty()) return true;
        BlockState current;
        try {
            current = level.getBlockState(pos);
        } catch (RuntimeException e) {
            return false;
        }
        String id = "";
        try {
            Identifier key = BuiltInRegistries.BLOCK.getKey(current.getBlock());
            if (key != null) id = key.toString();
        } catch (RuntimeException e) {
            return true;
        }
        return ModWorldgenRules.matches(list, id, tag -> {
            try {
                return current.is(TagKey.create(Registries.BLOCK, Identifier.parse(tag)));
            } catch (RuntimeException e) {
                return false;
            }
        });
    }
}

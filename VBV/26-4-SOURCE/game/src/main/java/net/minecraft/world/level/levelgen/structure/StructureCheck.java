package net.minecraft.world.level.levelgen.structure;

import com.mojang.datafixers.DataFixer;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2BooleanMap;
import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntMaps;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.HolderGetter;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.storage.ChunkScanAccess;
import net.minecraft.world.level.chunk.storage.ChunkStructureScanner;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

public class StructureCheck {
   private static final Logger LOGGER = LogUtils.getLogger();
   private static final int NO_STRUCTURE = -1;
   private static final int MAX_CHUNKS_WITHOUT_STORED_STARTS = 131072;
   private final ChunkStructureScanner storageScanner;
   private final HolderGetter.Provider registryAccess;
   private final StructureTemplateManager structureTemplateManager;
   private final ChunkGenerator chunkGenerator;
   private final RandomState randomState;
   private final LevelHeightAccessor heightAccessor;
   private final Climate.Sampler climateSampler;
   private final BiomeSource biomeSource;
   private final long seed;
   private final Long2ObjectMap<Object2IntMap<Structure>> loadedChunks = new Long2ObjectOpenHashMap();
   private final Map<Structure, Long2BooleanMap> featureChecks = new HashMap<>();
   private final LongSet chunksWithoutStartsInStorage = new LongOpenHashSet();
   private final boolean eaglerWebStorage;
   public StructureCheck(
      final ChunkScanAccess storageAccess,
      final HolderGetter.Provider registryAccess,
      final StructureTemplateManager structureTemplateManager,
      final ResourceKey<Level> dimension,
      final ChunkGenerator chunkGenerator,
      final RandomState randomState,
      final LevelHeightAccessor heightAccessor,
      final BiomeSource biomeSource,
      final long seed,
      final DataFixer fixerUpper
   ) {
      this.storageScanner = new ChunkStructureScanner(storageAccess, registryAccess, seed, fixerUpper, dimension, chunkGenerator.getTypeNameForDataFixer());
      this.registryAccess = registryAccess;
      this.structureTemplateManager = structureTemplateManager;
      this.chunkGenerator = chunkGenerator;
      this.randomState = randomState;
      this.heightAccessor = heightAccessor;
      this.biomeSource = biomeSource;
      this.climateSampler = randomState.createClimateSampler(SamplerContext.builder().enableCaches().build());
      this.seed = seed;
      this.eaglerWebStorage = net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.isActive()
         && net.lax1dude.eaglercraft.v1_8.EagRuntime.getPlatformType()
            != net.lax1dude.eaglercraft.v1_8.internal.EnumPlatformType.DESKTOP;   }

   public StructureCheckResult checkStart(final ChunkPos pos, final Structure structure, final StructurePlacement placement, final boolean requireUnreferenced) {
      long posKey = pos.pack();
      Object2IntMap<Structure> cachedResult = (Object2IntMap<Structure>)this.loadedChunks.get(posKey);
      if (cachedResult != null) {
         return this.checkStructureInfo(cachedResult, structure, requireUnreferenced);
      }

      if (!this.eaglerWebStorage && !this.chunksWithoutStartsInStorage.contains(posKey)) {
         StructureCheckResult storageCheckResult = this.tryLoadFromStorage(pos, structure, requireUnreferenced);
         if (storageCheckResult != null) {
            return storageCheckResult;
         }

         if (this.chunksWithoutStartsInStorage.size() >= 131072) {
            this.chunksWithoutStartsInStorage.clear();
         }

         this.chunksWithoutStartsInStorage.add(posKey);      }

      if (!placement.applyAdditionalChunkRestrictions(pos.x(), pos.z(), this.seed)) {
         return StructureCheckResult.START_NOT_PRESENT;
      }

      // The vanilla fast path probes region storage before it knows whether a
      // candidate chunk can contain the requested structure. Browser worlds use
      // one IndexedDB blob per chunk, so /locate structure turned every probe into
      // a nested @Async read + CompletableFuture.join. The Wasm-GC continuation
      // behind that path is the measured null-pointer trap for village locate.
      //
      // Current-version browser chunks are generated deterministically from this
      // exact seed and registry set; older chunks are already rejected at the VFS
      // boundary because browser DFU is unavailable. Compute the placement first.
      // A positive candidate is still loaded normally by ChunkGenerator, so saved
      // starts and references remain authoritative. Do not retain negative locate
      // probes forever: unlike loaded chunks, they have no unload event to evict
      // them and otherwise make repeated exploration an unbounded heap cache.
      boolean isFeatureChunk = this.eaglerWebStorage
         ? this.canCreateStructure(pos, structure)
         : this.featureChecks
            .computeIfAbsent(structure, k -> new Long2BooleanOpenHashMap())
            .computeIfAbsent(posKey, k -> this.canCreateStructure(pos, structure));
      return !isFeatureChunk ? StructureCheckResult.START_NOT_PRESENT : StructureCheckResult.CHUNK_LOAD_NEEDED;
   }

   private boolean canCreateStructure(final ChunkPos pos, final Structure structure) {
      return structure.findValidGenerationPoint(
            new Structure.GenerationContext(
               this.registryAccess,
               this.chunkGenerator,
               this.biomeSource,
               this.climateSampler,
               this.randomState,
               this.structureTemplateManager,
               this.seed,
               pos,
               this.heightAccessor,
               structure.biomes()::contains
            )
         )
         .isPresent();
   }

   private @Nullable StructureCheckResult tryLoadFromStorage(final ChunkPos pos, final Structure structure, final boolean requireUnreferenced) {
      SerializableChunkData.StructureData structureData;
      try {
         structureData = this.storageScanner.scanStructures(pos).join();
      } catch (Exception e) {
         LOGGER.warn("Failed to read chunk {}", pos, e);
         return StructureCheckResult.CHUNK_LOAD_NEEDED;
      }

      if (structureData == null) {
         return null;
      }

      Object2IntMap<Structure> knownStarts = structureData.parseStructureStartsWithReferenceCount();
      if (knownStarts == null) {
         return null;
      }

      this.storeFullResults(pos.pack(), knownStarts);
      return this.checkStructureInfo(knownStarts, structure, requireUnreferenced);
   }

   private static Object2IntMap<Structure> deduplicateEmptyMap(final Object2IntMap<Structure> map) {
      return map.isEmpty() ? Object2IntMaps.emptyMap() : map;
   }

   private StructureCheckResult checkStructureInfo(final Object2IntMap<Structure> cachedResult, final Structure structure, final boolean requireUnreferenced) {
      int referenceCount = cachedResult.getOrDefault(structure, -1);
      return referenceCount == -1 || requireUnreferenced && referenceCount != 0 ? StructureCheckResult.START_NOT_PRESENT : StructureCheckResult.START_PRESENT;
   }

   public void onStructureLoad(final ChunkPos pos, final Map<Structure, StructureStart> starts) {
      long posKey = pos.pack();
      Object2IntMap<Structure> startsToReferences = new Object2IntOpenHashMap();
      starts.forEach((structure, structureStart) -> startsToReferences.put(structure, structureStart.getReferences()));
      this.storeFullResults(posKey, startsToReferences);
   }

   private void storeFullResults(final long posKey, final Object2IntMap<Structure> starts) {
      this.loadedChunks.put(posKey, deduplicateEmptyMap(starts));
      this.featureChecks.values().forEach(m -> m.remove(posKey));
      this.chunksWithoutStartsInStorage.remove(posKey);
   }

   public void incrementReference(final ChunkPos chunkPos, final Structure structure) {
      long posKey = chunkPos.pack();
      this.loadedChunks.compute(posKey, (key, counts) -> {
         if (counts == null || counts.isEmpty()) {
            counts = new Object2IntOpenHashMap();
         }

         counts.computeInt(structure, (k, value) -> value == null ? 1 : value + 1);
         return counts;
      });
      this.chunksWithoutStartsInStorage.remove(posKey);
   }

   /**
    * Vanilla treats these structure checks as lifetime caches. That is useful on
    * a desktop server, but it makes exploration retain at least one entry for
    * every chunk ever visited in a browser session. All results are durable or
    * deterministic, so dropping them with the owning chunk is safe.
    */
   public void eaglerUnload(final ChunkPos chunkPos) {
      long key = chunkPos.pack();
      this.loadedChunks.remove(key);
      this.featureChecks.values().forEach(checks -> checks.remove(key));
   }

   public int eaglerLoadedChunkCount() {
      return this.loadedChunks.size();
   }

   public int eaglerFeatureCheckCount() {
      int result = 0;
      for (Long2BooleanMap checks : this.featureChecks.values()) {
         result += checks.size();
      }
      return result;
   }
}

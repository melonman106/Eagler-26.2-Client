package net.minecraft.client.renderer;

import com.mojang.blaze3d.framegraph.FrameGraphBuilder;
import com.mojang.blaze3d.framegraph.FramePass;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.resource.RenderTargetDescriptor;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.commands.RenderPassDescriptor;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongCollection;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap.Entry;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectBidirectionalIterator;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectListIterator;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import net.minecraft.SharedConstants;
import net.minecraft.client.Camera;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.PrioritizeChunkUpdates;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.chunk.TranslucencyPointOfView;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.level.BlockBreakingRenderState;
import net.minecraft.client.renderer.state.level.BlockOutlineRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.state.level.SectionUpdateRenderState;
import net.minecraft.client.renderer.state.level.TransientBlockRenderState;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.sprite.AtlasManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.SimpleGizmoCollector;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Util;
import net.minecraft.util.profiling.Profiler;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.lax1dude.eaglercraft.v1_8.mesh.MeshWorkerRuntime;
import net.lax1dude.eaglercraft.v1_8.mesh.ModelTableCodec;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.jspecify.annotations.Nullable;

public class LevelRenderer implements AutoCloseable {
   public static final int OIT_NUMBER_OF_DEPTH_BINS = 8;
   public static final int OIT_TRANSMITTANCE_TARGET_COUNT = 2;
   private static final Identifier ENTITY_OUTLINE_POST_CHAIN_ID = Identifier.withDefaultNamespace("entity_outline");
   private static final int MINIMUM_TRANSPARENT_SORT_COUNT = 15;
   private static final float CHUNK_VISIBILITY_THRESHOLD = 0.3F;
   public static final Vector4fc DEPTH_BOUNDS_CLEAR_COLOR = new Vector4f(-Float.MAX_VALUE, 0.0F, 0.0F, 0.0F);
   public static final Vector4fc ZERO_CLEAR_COLOR = new Vector4f(0.0F);
   private final GameRenderer gameRenderer;
   private final EntityRenderDispatcher entityRenderDispatcher;
   private final BlockEntityRenderDispatcher blockEntityRenderDispatcher;
   private final RenderBuffers renderBuffers;
   private final FeatureRenderDispatcher featureRenderDispatcher;
   private final SubmitNodeStorage submitNodeStorage = new SubmitNodeStorage();
   private final ModelManager modelManager;
   private final TextureManager textureManager;
   private final AtlasManager atlasManager;
   private final ShaderManager shaderManager;
   private final LevelRenderState levelRenderState;
   private final OptionsRenderState optionsRenderState;
   private @Nullable SkyRenderer skyRenderer;
   private final CloudRenderer cloudRenderer = new CloudRenderer();
   private final WorldBorderRenderer worldBorderRenderer = new WorldBorderRenderer();
   private final WeatherEffectRenderer weatherEffectRenderer = new WeatherEffectRenderer();
   private final SectionOcclusionGraph sectionOcclusionGraph = new SectionOcclusionGraph();
   private final ObjectArrayList<SectionRenderDispatcher.RenderSection> visibleSections = new ObjectArrayList(10000);
   private final ObjectArrayList<SectionRenderDispatcher.RenderSection> nearbyVisibleSections = new ObjectArrayList(50);
   private final Long2ObjectLinkedOpenHashMap<TransientBlockRenderState> transientBlocks = new Long2ObjectLinkedOpenHashMap();
   private final BlockingQueue<TransientBlockRenderState.Removal> transientBlockRemovalQueue = new LinkedBlockingQueue<>();
   private @Nullable ViewArea viewArea;
   private static final Logger MESH_LOGGER = LogUtils.getLogger();
   private final RenderTarget entityOutlineTarget;
   private final LevelTargetBundle targets = new LevelTargetBundle();
   private @Nullable SectionRenderDispatcher sectionRenderDispatcher;
   /** Phase C tuning (Workstream A2): max near/player-affected sections baked INLINE per frame
    *  when the worker pool is live; the rest offload to the pool to avoid the block-break freeze. */
   private static final int MAX_INLINE_SYNC_PER_FRAME = 1;
   /** The {@code BlockStateModelSet} identity last encoded for broadcast — a resource reload /
    *  atlas re-stitch produces a new instance, which is the exact signal to re-broadcast (H10).
    *  c87: also the idempotence guard for the bake-completion broadcast. */
   private net.minecraft.client.renderer.block.@Nullable BlockStateModelSet meshLastBroadcastModelSet;
   private @Nullable BlockPos lastTranslucentSortBlockPos;
   private int translucencyResortIterationIndex;
   private @Nullable GpuSampler chunkLayerSampler;
   private boolean currentFrameRendersEntityOutline;
   private final boolean multiDrawIndirectAvailable;
   private boolean usingMultiDrawIndirectForTerrain;
   private final SimpleGizmoCollector renderThreadGizmos = new SimpleGizmoCollector();
   private LevelRenderer.FinalizedGizmos finalizedGizmos = new LevelRenderer.FinalizedGizmos(new DrawableGizmoPrimitives(), new DrawableGizmoPrimitives());
   private final Int2ObjectOpenHashMap<LevelRenderer.ChunkDrawGroup> eaglerDrawGroupCache = new Int2ObjectOpenHashMap<>();
   private final Map<ChunkSectionLayer, List<LevelRenderer.ChunkDrawGroup>> eaglerDrawGroupsScratch = new EnumMap<>(ChunkSectionLayer.class);
   private final Map<ChunkSectionLayer, List<ChunkSectionsToRender.DrawSeparateDrawGroup>> eaglerDestDrawGroupsScratch = new EnumMap<>(ChunkSectionLayer.class);
   private final List<DynamicGpuData.ChunkSectionInfo> eaglerSectionInfosScratch = new ArrayList<>(128);

   public LevelRenderer(
      final EntityRenderDispatcher entityRenderDispatcher,
      final BlockEntityRenderDispatcher blockEntityRenderDispatcher,
      final ModelManager modelManager,
      final TextureManager textureManager,
      final AtlasManager atlasManager,
      final ShaderManager shaderManager,
      final GameRenderer gameRenderer,
      final int width,
      final int height
   ) {
      this.gameRenderer = gameRenderer;
      this.entityRenderDispatcher = entityRenderDispatcher;
      this.blockEntityRenderDispatcher = blockEntityRenderDispatcher;
      this.renderBuffers = gameRenderer.renderBuffers();
      this.featureRenderDispatcher = gameRenderer.featureRenderDispatcher();
      this.modelManager = modelManager;
      this.textureManager = textureManager;
      this.atlasManager = atlasManager;
      this.shaderManager = shaderManager;
      this.levelRenderState = gameRenderer.gameRenderState().levelRenderState;
      this.optionsRenderState = gameRenderer.gameRenderState().optionsRenderState;
      this.entityOutlineTarget = new TextureTarget("Entity Outline", width, height, GpuFormat.RGBA8_UNORM, null);
      this.multiDrawIndirectAvailable = RenderSystem.isMultidrawIndirectAvailable();
      this.usingMultiDrawIndirectForTerrain = this.multiDrawIndirectAvailable;
   }

   public void render(
      final GraphicsResourceAllocator resourceAllocator,
      final boolean renderOutline,
      final CameraRenderState cameraState,
      final GpuBufferSlice fogBuffer,
      final boolean consistentDepthRequired
   ) {
      RenderSystem.isRenderingLevel = true;
      boolean eaglerPerfEnabled = net.lax1dude.eaglercraft.v1_8.minecraft.EaglerClientPerf.isEnabled();
      long eaglerPhaseStarted = eaglerPerfEnabled ? Util.getNanos() : 0L;
      long eaglerSubmitNanos = 0L;
      long eaglerPrepareNanos = 0L;
      long eaglerPassSetupStart = 0L;
      long eaglerPassSetupNanos = 0L;
      long eaglerFrameCloseNanos = 0L;
      long eaglerChunkPrepareNanos = 0L;
      long eaglerExecuteNanos = 0L;
      long eaglerCompileNanos = 0L;
      long eaglerUploadNanos = 0L;
      int eaglerEntityCount = this.levelRenderState.entityRenderStates.size();
      int eaglerBlockEntityCount = this.levelRenderState.blockEntityRenderStates.size();
      final ProfilerFiller profiler = Profiler.get();
      boolean improvedTransparency = this.gameRenderer.useImprovedTransparency();
      this.submitNodeStorage.setUseImprovedTransparency(improvedTransparency);
      profiler.push("repositionCamera");
      this.repositionCamera(cameraState);
      Matrix4fStack modelViewStack = RenderSystem.getModelViewStack();
      modelViewStack.pushMatrix();
      modelViewStack.mul(cameraState.viewRotationMatrix);
      profiler.popPush("submitFeatures");
      this.submitFeatures(this.levelRenderState, this.submitNodeStorage, renderOutline);
      if (eaglerPerfEnabled) {
         long now = Util.getNanos();
         eaglerSubmitNanos = now - eaglerPhaseStarted;
         eaglerPhaseStarted = now;
      }
      profiler.popPush("prepareFeatures");
      FeatureRenderDispatcher.PreparedFrame featureFrame = this.featureRenderDispatcher.prepareFrame(this.submitNodeStorage);
      this.currentFrameRendersEntityOutline = featureFrame.hasAnyOutline() && this.levelRenderState.shouldShowEntityOutlines;
      if (eaglerPerfEnabled) {
         long now = Util.getNanos();
         eaglerPrepareNanos = now - eaglerPhaseStarted;
         eaglerPhaseStarted = now;
         eaglerPassSetupStart = now;
      }
      profiler.popPush("setupFrameGraph");
      FrameGraphBuilder frame = new FrameGraphBuilder();
      this.targets.main = frame.importExternal("main", this.gameRenderer.mainRenderTarget());
      int screenWidth = this.gameRenderer.mainRenderTarget().width;
      int screenHeight = this.gameRenderer.mainRenderTarget().height;
      this.targets.waterMask = frame.createInternal(
         "water_mask",
         new RenderTargetDescriptor(screenWidth, screenHeight, new RenderTargetDescriptor.TextureProperties(new Vector4f(-1.0F), GpuFormat.R32_FLOAT), null)
      );
      RenderTargetDescriptor extraDepthTargetDescriptorCleared = new RenderTargetDescriptor(
         screenWidth, screenHeight, null, RenderTargetDescriptor.TextureProperties.DEFAULT_DEPTH
      );
      if (this.optionsRenderState.improvedFog) {
         this.targets.sky = frame.createInternal(
            "sky", new RenderTargetDescriptor(screenWidth, screenHeight, new RenderTargetDescriptor.TextureProperties(null, GpuFormat.RGBA8_UNORM), null)
         );
      }

      if (improvedTransparency) {
         RenderTargetDescriptor depthBoundsTargetDescriptor = new RenderTargetDescriptor(
            screenWidth, screenHeight, new RenderTargetDescriptor.TextureProperties(null, GpuFormat.RGBA32_FLOAT), null
         );
         this.targets.depthBounds = frame.createInternal("depth_bounds", depthBoundsTargetDescriptor);
         this.targets.depthBoundsCulled = frame.createInternal("depth_bounds_culled", depthBoundsTargetDescriptor);
         RenderTargetDescriptor transmittanceTargetDescriptor = new RenderTargetDescriptor(
            screenWidth, screenHeight, new RenderTargetDescriptor.TextureProperties(null, GpuFormat.RGBA16_FLOAT), null
         );

         for (int i = 0; i < 2; i++) {
            this.targets.transmittance.set(i, frame.createInternal("transmittance", transmittanceTargetDescriptor));
         }

         RenderTargetDescriptor accumulateTargetDescriptor = new RenderTargetDescriptor(
            screenWidth, screenHeight, new RenderTargetDescriptor.TextureProperties(null, GpuFormat.RGBA16_FLOAT), null
         );
         this.targets.accumulate = frame.createInternal("accumulate", accumulateTargetDescriptor);
         this.targets.clouds = frame.createInternal(
            "clouds",
            new RenderTargetDescriptor(
               screenWidth,
               screenHeight,
               new RenderTargetDescriptor.TextureProperties(null, GpuFormat.RGBA8_UNORM),
               new RenderTargetDescriptor.TextureProperties(null, GpuFormat.D32_FLOAT)
            )
         );
      }

      if (this.frameHasAlwaysOnTopGizmos() && consistentDepthRequired) {
         this.targets.alwaysOnTopDepth = frame.createInternal("always_on_top_depth", extraDepthTargetDescriptorCleared);
      }

      this.targets.entityOutline = frame.importExternal("entity_outline", this.entityOutlineTarget);
      if (this.levelRenderState.shouldResetSkyRenderer || this.skyRenderer == null) {
         if (this.skyRenderer != null) {
            this.skyRenderer.close();
         }

         this.skyRenderer = new SkyRenderer(this.textureManager, this.atlasManager);
      }

      if (this.optionsRenderState.improvedFog) {
         this.addSkyPass(frame, fogBuffer);
      }

      if (improvedTransparency) {
         this.addCloudsPass(frame, fogBuffer);
      }

      Matrix4fc terrainMatrix = new Matrix4f(this.levelRenderState.cameraRenderState.viewRotationMatrix);
      this.usingMultiDrawIndirectForTerrain = this.multiDrawIndirectAvailable && this.levelRenderState.shouldUseMultiDrawIndirectForTerrain;
      long eaglerChunkPrepareStarted = eaglerPerfEnabled ? Util.getNanos() : 0L;
      ChunkSectionsToRender chunkSectionsToRender;
      if (this.usingMultiDrawIndirectForTerrain) {
         chunkSectionsToRender = this.prepareChunkRendersIndirect(terrainMatrix, !improvedTransparency);
      } else {
         chunkSectionsToRender = this.prepareChunkRenders(terrainMatrix, !improvedTransparency);
      }

      if (eaglerPerfEnabled) {
         long now = Util.getNanos();
         eaglerChunkPrepareNanos = now - eaglerChunkPrepareStarted;
         eaglerPhaseStarted = now;
      }
      this.addMainPass(frame, featureFrame, fogBuffer, chunkSectionsToRender, consistentDepthRequired);
      if (this.currentFrameRendersEntityOutline) {
         PostChain entityOutlineChain = this.shaderManager.getPostChain(ENTITY_OUTLINE_POST_CHAIN_ID, LevelTargetBundle.OUTLINE_TARGETS);
         if (entityOutlineChain != null) {
            entityOutlineChain.addToFrame(frame, screenWidth, screenHeight, this.targets);
         }
      }

      if (eaglerPerfEnabled) {
         long now = Util.getNanos();
         eaglerPassSetupNanos = now - eaglerPassSetupStart;
         eaglerPhaseStarted = now;
      }
      profiler.popPush("executeFrameGraph");
      frame.execute(resourceAllocator, new FrameGraphBuilder.Inspector() {
         @Override
         public void beforeExecutePass(final String name) {
            profiler.push(name);
         }

         @Override
         public void afterExecutePass(final String name) {
            profiler.pop();
         }
      });
      if (eaglerPerfEnabled) {
         long now = Util.getNanos();
         eaglerExecuteNanos = now - eaglerPhaseStarted;
         eaglerPhaseStarted = now;
      }
      profiler.pop();
      this.targets.clear();
      modelViewStack.popMatrix();
      featureFrame.close();
      if (eaglerPerfEnabled) {
         long now = Util.getNanos();
         eaglerFrameCloseNanos = now - eaglerPhaseStarted;
         eaglerPhaseStarted = now;
      }
	  if (this.sectionRenderDispatcher != null) {
		 this.sectionRenderDispatcher.onRenderFrameStart();
	  }
      profiler.push("compileSections");
      // VBV_PERF_PHASE: frame phase timing for the FPS meter.
      com.melonman106.vbvclient.VBVPerf.phaseStart(com.melonman106.vbvclient.VBVPerf.PHASE_BUILD);
      this.compileSections(cameraState);
      com.melonman106.vbvclient.VBVPerf.phaseEnd(com.melonman106.vbvclient.VBVPerf.PHASE_BUILD);
      if (eaglerPerfEnabled) {
         long now = Util.getNanos();
         eaglerCompileNanos = now - eaglerPhaseStarted;
         eaglerPhaseStarted = now;
      }
      profiler.pop();
      if (this.sectionRenderDispatcher != null) {
         // Mesh-worker plan Phase C: install any completed worker-baked sections on the render
         // thread, before the staging flush below makes them live (design doc §3.3/§3.4). No-op
         // when the worker pool is off/idle.
         this.sectionRenderDispatcher.drainWorkerMeshResults();
         this.sectionRenderDispatcher.lock();
         profiler.push("uploadTerrainBuffers");

         com.melonman106.vbvclient.VBVPerf.phaseStart(com.melonman106.vbvclient.VBVPerf.PHASE_UPLOAD);
         try {
            this.sectionRenderDispatcher.uploadTerrainBuffersToGpu();
         } finally {
            this.sectionRenderDispatcher.unlock();
         }
         com.melonman106.vbvclient.VBVPerf.phaseEnd(com.melonman106.vbvclient.VBVPerf.PHASE_UPLOAD);

         profiler.pop();
      }
      if (eaglerPerfEnabled) {
         long now = Util.getNanos();
         eaglerUploadNanos = now - eaglerPhaseStarted;
         eaglerPhaseStarted = now;
      }

      profiler.push("updateSectionOcclusion");
      this.sectionOcclusionGraph.update(cameraState, this.optionsRenderState.fov, this.levelRenderState.chunkLoadingRenderState);
      profiler.pop();
      if (eaglerPerfEnabled) {
         net.lax1dude.eaglercraft.v1_8.minecraft.EaglerClientPerf.levelRender(
            eaglerSubmitNanos, eaglerPrepareNanos, eaglerPassSetupNanos, eaglerChunkPrepareNanos,
            eaglerExecuteNanos, eaglerFrameCloseNanos, eaglerCompileNanos, eaglerUploadNanos,
            Util.getNanos() - eaglerPhaseStarted, this.visibleSections.size(), eaglerEntityCount,
            eaglerBlockEntityCount);
      }
      Runnable playerCompiledSectionCallback = this.levelRenderState.playerCompiledSectionCallback;
      if (playerCompiledSectionCallback != null) {
         long chunkFadeDuration = Util.toMillis(this.optionsRenderState.chunkSectionFadeInTime);
         if (this.isSectionCompiledAndVisible(this.levelRenderState.cameraRenderState.blockPos, chunkFadeDuration)) {
            playerCompiledSectionCallback.run();
         }
      }

      RenderSystem.isRenderingLevel = false;
   }

   private void submitFeatures(final LevelRenderState levelRenderState, final SubmitNodeCollector submitNodeCollector, final boolean renderOutline) {
      PoseStack poseStack = new PoseStack();
      this.submitEntities(poseStack, levelRenderState, submitNodeCollector);
      levelRenderState.entityRenderStates.clear();
      this.submitBlockEntities(poseStack, levelRenderState, submitNodeCollector);
      levelRenderState.blockEntityRenderStates.clear();
      this.submitBlockDestroyAnimation(poseStack, submitNodeCollector, levelRenderState);
      levelRenderState.blockBreakingRenderStates.clear();
      this.submitTransientBlocks(poseStack, submitNodeCollector, levelRenderState);
      levelRenderState.particlesRenderState.submit(submitNodeCollector, levelRenderState.cameraRenderState);
      if (renderOutline) {
         this.submitBlockOutline(poseStack, this.submitNodeStorage, levelRenderState);
      }

      this.finalizeGizmoCollection();
      this.finalizedGizmos.standardPrimitives().submit(submitNodeCollector, levelRenderState.cameraRenderState, false);
      this.finalizedGizmos.alwaysOnTopPrimitives().submit(submitNodeCollector, levelRenderState.cameraRenderState, true);
      if (!levelRenderState.shouldShowEntityOutlines) {
         ObjectIterator var5 = this.submitNodeStorage.getSubmitsPerOrder().values().iterator();

         while (var5.hasNext()) {
            SubmitNodeCollection collection = (SubmitNodeCollection)var5.next();
            collection.outline.clear();
         }
      }

      this.checkPoseStack(poseStack);
   }

   private void repositionCamera(final CameraRenderState camera) {
      Vec3 cameraPos = camera.pos;
      SectionPos cameraSectionPos = SectionPos.of(cameraPos);
      if (this.viewArea.repositionCamera(cameraSectionPos)) {
         this.worldBorderRenderer.invalidate();
      }

      this.sectionRenderDispatcher.setCameraPosition(cameraPos);
   }

   private void addSkyPass(final FrameGraphBuilder frame, final GpuBufferSlice fogBuffer) {
      FramePass pass = frame.addPass("sky");
      this.targets.sky = pass.readsAndWrites(this.targets.sky);
      pass.executes(
         () -> {
            Vector4f fogColor = this.levelRenderState.cameraRenderState.fogData.color;
            if (!this.shouldRenderSky()) {
               RenderSystem.getDevice().createCommandEncoder().clearColorTexture(this.targets.sky.get().getColorTexture(), fogColor);
            } else {
               RenderSystem.setShaderFog(fogBuffer);
               this.skyRenderer.prepare(this.levelRenderState.skyRenderState);

               try (RenderPass renderPass = RenderSystem.getDevice()
                     .createCommandEncoder()
                     .createRenderPass(() -> "Sky", RenderPassLayouts.COLOR_ONLY, this.targets.sky.get().getColorTextureView(), Optional.of(fogColor))) {
                  RenderSystem.bindDefaultUniforms(renderPass);
                  this.skyRenderer.render(this.levelRenderState.skyRenderState, renderPass, fogColor);
               }
            }
         }
      );
   }

   private boolean shouldRenderSky() {
      CameraRenderState cameraRenderState = this.levelRenderState.cameraRenderState;
      if (cameraRenderState.fogData.shouldCreateBossFog) {
         return false;
      }

      FogType fogType = cameraRenderState.fogType;
      return fogType != FogType.POWDER_SNOW && fogType != FogType.LAVA && !cameraRenderState.entityRenderState.doesMobEffectBlockSky
         ? this.levelRenderState.skyRenderState.skybox != DimensionType.Skybox.NONE
         : false;
   }

   private boolean shouldRenderClouds() {
      return this.optionsRenderState.cloudStatus != CloudStatus.OFF && ARGB.alpha(this.levelRenderState.cloudColor) > 0;
   }

   private void addCloudsPass(final FrameGraphBuilder frame, final GpuBufferSlice fogBuffer) {
      FramePass pass = frame.addPass("clouds");
      this.targets.clouds = pass.readsAndWrites(this.targets.clouds);
      pass.executes(
         () -> {
            if (!this.shouldRenderClouds()) {
               RenderSystem.getDevice()
                  .createCommandEncoder()
                  .clearColorAndDepthTextures(this.targets.clouds.get().getColorTexture(), ZERO_CLEAR_COLOR, this.targets.clouds.get().getDepthTexture(), 0.0);
            } else {
               RenderSystem.setShaderFog(fogBuffer);
               CloudStatus cloudStatus = this.optionsRenderState.cloudStatus;
               this.cloudRenderer
                  .prepare(
                     this.levelRenderState.cloudColor,
                     cloudStatus,
                     this.levelRenderState.cloudHeight,
                     this.optionsRenderState.cloudRange,
                     this.levelRenderState.cameraRenderState.pos,
                     this.levelRenderState.gameTime,
                     this.levelRenderState.worldPartialTicks
                  );
               RenderSystem.resizeAllAutoStorageIndexBuffers();
               RenderTarget cloudsTarget = this.targets.clouds.get();

               try (RenderPass renderPass = RenderSystem.getDevice()
                     .createCommandEncoder()
                     .createRenderPass(
                        () -> "Clouds",
                        RenderPassLayouts.COLOR_DEPTH,
                        cloudsTarget.getColorTextureView(),
                        Optional.of(ZERO_CLEAR_COLOR),
                        cloudsTarget.getDepthTextureView(),
                        OptionalDouble.of(0.0)
                     )) {
                  RenderSystem.bindDefaultUniforms(renderPass);
                  this.cloudRenderer.render(cloudStatus, renderPass);
               }
            }
         }
      );
   }

   private void addMainPass(
      final FrameGraphBuilder frame,
      final FeatureRenderDispatcher.PreparedFrame featureFrame,
      final GpuBufferSlice fogBuffer,
      final ChunkSectionsToRender chunkSectionsToRender,
      final boolean consistentDepthRequired
   ) {
      FramePass pass = frame.addPass("main");
      this.targets.main = pass.readsAndWrites(this.targets.main);
      if (this.optionsRenderState.improvedFog) {
         pass.reads(this.targets.sky);
      }

      boolean useImprovedTransparency = this.gameRenderer.useImprovedTransparency();
      if (useImprovedTransparency) {
         pass.reads(this.targets.clouds);
         this.targets.depthBounds = pass.readsAndWrites(this.targets.depthBounds);
         this.targets.depthBoundsCulled = pass.readsAndWrites(this.targets.depthBoundsCulled);

         for (int i = 0; i < 2; i++) {
            this.targets.transmittance.set(i, pass.readsAndWrites(this.targets.transmittance.get(i)));
         }

         this.targets.accumulate = pass.readsAndWrites(this.targets.accumulate);
      }

      this.targets.waterMask = pass.readsAndWrites(this.targets.waterMask);
      boolean hasAlwaysOnTopGizmos = this.frameHasAlwaysOnTopGizmos();
      if (hasAlwaysOnTopGizmos && consistentDepthRequired) {
         this.targets.alwaysOnTopDepth = pass.readsAndWrites(this.targets.alwaysOnTopDepth);
      }

      if (this.currentFrameRendersEntityOutline && this.targets.entityOutline != null) {
         this.targets.entityOutline = pass.readsAndWrites(this.targets.entityOutline);
      }

      pass.executes(
         () -> {
            RenderSystem.setShaderFog(fogBuffer);
            if (this.levelRenderState.shouldResetChunkLayerSampler || this.chunkLayerSampler == null) {
               if (this.chunkLayerSampler != null) {
                  this.chunkLayerSampler.close();
               }

               int maxAnisotropy = this.optionsRenderState.textureFiltering == TextureFilteringMethod.ANISOTROPIC
                  ? this.optionsRenderState.maxAnisotropyValue
                  : 1;
               this.chunkLayerSampler = RenderSystem.getDevice()
                  .createSampler(
                     AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR, FilterMode.LINEAR, maxAnisotropy, OptionalDouble.empty()
                  );
            }

            this.prepareTranslucents();
            this.gameRenderer.lighting().setupFor(Lighting.Entry.LEVEL);
            boolean shouldRenderSky = this.shouldRenderSky();
            boolean shouldRenderSkyInMainPass = !this.optionsRenderState.improvedFog && shouldRenderSky;
            if (shouldRenderSkyInMainPass) {
               this.skyRenderer.prepare(this.levelRenderState.skyRenderState);
            }

            GpuSampler nearestSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
            RenderTarget mainTarget = this.targets.main.get();
            Vector4f fogColor = this.levelRenderState.cameraRenderState.fogData.color;
            boolean hasWaterMask = featureFrame.hasAnyWaterMask();
            if (hasWaterMask) {
               this.executeWaterMask(featureFrame);
            }

            ChunkSectionsToRender.ImprovedFogTextures improvedFogTextures = this.getImprovedFogTextures();

            try (RenderPass renderPass = RenderSystem.getDevice()
                  .createCommandEncoder()
                  .createRenderPass(
                     () -> useImprovedTransparency ? "Solid" : "Main",
                     RenderPassLayouts.COLOR_DEPTH,
                     mainTarget.getColorTextureView(),
                     Optional.of(fogColor),
                     mainTarget.getDepthTextureView(),
                     OptionalDouble.of(0.0)
                  )) {
               RenderSystem.bindDefaultUniforms(renderPass);
               renderPass.setUniform("WaterMaskSampler", this.targets.waterMask.get().getColorTextureView(), nearestSampler);
               if (shouldRenderSkyInMainPass) {
                  this.skyRenderer.render(this.levelRenderState.skyRenderState, renderPass, fogColor);
               }

               this.executeSolid(chunkSectionsToRender, improvedFogTextures, featureFrame, renderPass, hasWaterMask);
               if (this.optionsRenderState.improvedFog && shouldRenderSky) {
                  this.blitSky(renderPass, nearestSampler);
               }

               if (!useImprovedTransparency) {
                  this.executeClassicTransparency(chunkSectionsToRender, improvedFogTextures, featureFrame, renderPass, hasWaterMask);
               }
            }

            if (useImprovedTransparency) {
               this.executeOit(chunkSectionsToRender, featureFrame, hasWaterMask);
            }

            this.executeOutline(featureFrame);
            if (featureFrame.hasAnySeeThrough()) {
               this.executeSeeThrough(featureFrame, mainTarget);
            }

            if (hasAlwaysOnTopGizmos) {
               this.executeAlwaysOnTop(featureFrame, mainTarget, consistentDepthRequired);
            }
         }
      );
   }

   private void blitSky(final RenderPass renderPass, final GpuSampler nearestSampler) {
      renderPass.pushDebugGroup(() -> "Blit sky");
      renderPass.setUniform("InSampler", this.targets.sky.get().getColorTextureView(), nearestSampler);
      renderPass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.BLIT_SKY, renderPass.activeSubpass()));
      renderPass.draw(3, 1, 0, 0);
      renderPass.popDebugGroup();
   }

   private void blitClouds(final OitStage stage, final RenderPass renderPass) {
      GpuSampler nearestSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
      RenderTarget cloudTarget = this.targets.clouds.get();
      renderPass.pushDebugGroup(() -> "Blit clouds");
      renderPass.setUniform("InSampler", cloudTarget.getColorTextureView(), nearestSampler);
      renderPass.setUniform("InDepthSampler", cloudTarget.getDepthTextureView(), nearestSampler);
      renderPass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.blitClouds(stage), renderPass.activeSubpass()));
      renderPass.draw(3, 1, 0, 0);
      renderPass.popDebugGroup();
   }

   private void executeSeeThrough(final FeatureRenderDispatcher.PreparedFrame featureFrame, final RenderTarget mainTarget) {
      try (RenderPass renderPass = RenderSystem.getDevice()
            .createCommandEncoder()
            .createRenderPass(() -> "See through features", RenderPassLayouts.COLOR_ONLY, mainTarget.getColorTextureView())) {
         RenderSystem.bindDefaultUniforms(renderPass);
         featureFrame.executeSeeThrough(renderPass);
      }
   }

   private void executeAlwaysOnTop(
      final FeatureRenderDispatcher.PreparedFrame featureFrame, final RenderTarget mainTarget, final boolean consistentDepthRequired
   ) {
      GpuTextureView depthTextureView = consistentDepthRequired ? this.targets.alwaysOnTopDepth.get().getDepthTextureView() : mainTarget.getDepthTextureView();

      try (RenderPass renderPass = RenderSystem.getDevice()
            .createCommandEncoder()
            .createRenderPass(
               () -> "Always on top features",
               RenderPassLayouts.COLOR_DEPTH,
               mainTarget.getColorTextureView(),
               Optional.empty(),
               depthTextureView,
               OptionalDouble.of(0.0)
            )) {
         RenderSystem.bindDefaultUniforms(renderPass);
         featureFrame.executeAlwaysOnTop(renderPass);
      }

      if (consistentDepthRequired) {
         GpuSampler nearestSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);

         try (RenderPass renderPass = RenderSystem.getDevice()
               .createCommandEncoder()
               .createRenderPass(() -> "Integrate always on top depth", RenderPassLayouts.DEPTH_ONLY, mainTarget.getDepthTextureView())) {
            renderPass.setUniform("InSampler", depthTextureView, nearestSampler);
            renderPass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.INTEGRATE_DEPTH, renderPass.activeSubpass()));
            renderPass.draw(3, 1, 0, 0);
         }
      }
   }

   private boolean frameHasAlwaysOnTopGizmos() {
      return !this.finalizedGizmos.alwaysOnTopPrimitives().isEmpty();
   }

   private void executeSolid(
      final ChunkSectionsToRender chunkSectionsToRender,
      final ChunkSectionsToRender.@Nullable ImprovedFogTextures improvedFogTextures,
      final FeatureRenderDispatcher.PreparedFrame featureFrame,
      final RenderPass renderPass,
      final boolean hasWaterMask
   ) {
      ProfilerFiller profiler = Profiler.get();
      profiler.push("solidTerrain");
      // VBV_LOD_RENDER: far terrain first; real chunks then overwrite it where they exist.
      com.melonman106.vbvclient.VBVLodRenderer.render(
         this.levelRenderState.cameraRenderState.pos,
         renderPass,
         this.levelRenderState.cameraRenderState.fogType == FogType.ATMOSPHERIC
      );
      GpuTextureView blockAtlas = this.textureManager.getTexture(TextureAtlas.LOCATION_BLOCKS).textureView();
            com.melonman106.vbvclient.VBVPerf.phaseStart(com.melonman106.vbvclient.VBVPerf.PHASE_DRAW);
      // VBV_SHADERPACK_HOOK: a chosen shader pack fails soft here on 26.4.1 (terrain format); the game still draws its terrain.
      if (!com.melonman106.vbvclient.VBVShaderPack.renderTerrain26_4(this.levelRenderState)) {
      chunkSectionsToRender.renderGroup(
            ChunkSectionLayerGroup.OPAQUE,
            renderPass,
            this.chunkLayerSampler,
            blockAtlas,
            improvedFogTextures,
            this.levelRenderState.renderWireframeTerrain,
            hasWaterMask
         );
         }
      com.melonman106.vbvclient.VBVPerf.phaseEnd(com.melonman106.vbvclient.VBVPerf.PHASE_DRAW);
      profiler.popPush("renderSolidFeatures");
      featureFrame.executeSolid(renderPass);
      profiler.pop();
   }

   private ChunkSectionsToRender.@Nullable ImprovedFogTextures getImprovedFogTextures() {
      boolean improvedTransparency = this.gameRenderer.useImprovedTransparency();
      return this.optionsRenderState.improvedFog
         ? new ChunkSectionsToRender.ImprovedFogTextures(
            this.targets.sky.get().getColorTextureView(),
            improvedTransparency ? this.targets.clouds.get().getColorTextureView() : null,
            improvedTransparency ? this.targets.clouds.get().getDepthTextureView() : null
         )
         : null;
   }

   private void prepareTranslucents() {
      if (!this.gameRenderer.useImprovedTransparency() && this.shouldRenderClouds()) {
         this.cloudRenderer
            .prepare(
               this.levelRenderState.cloudColor,
               this.optionsRenderState.cloudStatus,
               this.levelRenderState.cloudHeight,
               this.optionsRenderState.cloudRange,
               this.levelRenderState.cameraRenderState.pos,
               this.levelRenderState.gameTime,
               this.levelRenderState.worldPartialTicks
            );
      }

      int renderDistance = this.optionsRenderState.renderDistance * 16;
      CameraRenderState cameraState = this.levelRenderState.cameraRenderState;
      this.worldBorderRenderer
         .prepare(this.levelRenderState.worldBorderRenderState, cameraState.pos, renderDistance, this.levelRenderState.cameraRenderState.depthFar);
      this.weatherEffectRenderer.prepare(cameraState.pos, this.levelRenderState.weatherRenderState);
      RenderSystem.resizeAllAutoStorageIndexBuffers();
   }

   private void executeOit(
      final ChunkSectionsToRender chunkSectionsToRender, final FeatureRenderDispatcher.PreparedFrame featureFrame, final boolean hasWaterMask
   ) {
      boolean shouldRenderClouds = this.shouldRenderClouds();
      int renderDistance = this.optionsRenderState.renderDistance * 16;
      CameraRenderState cameraState = this.levelRenderState.cameraRenderState;
      RenderPassDescriptor.Builder oitRenderPassBuilder = RenderPassDescriptor.builder(RenderPassLayouts.OIT);
      oitRenderPassBuilder.withAttachment(this.gameRenderer.mainRenderTarget().getColorTextureView());
      oitRenderPassBuilder.withAttachment(this.gameRenderer.mainRenderTarget().getDepthTextureView());
      GpuTextureView depthBoundsTargetView = oitRenderPassBuilder.withAttachmentDontStore(
         this.targets.depthBounds.get().getColorTextureView(), DEPTH_BOUNDS_CLEAR_COLOR
      );
      GpuTextureView depthBoundsCulledTargetView = oitRenderPassBuilder.withAttachmentDontLoadDontStore(
         this.targets.depthBoundsCulled.get().getColorTextureView()
      );
      GpuTextureView[] transmittanceTargetViews = new GpuTextureView[2];

      for (int i = 0; i < 2; i++) {
         transmittanceTargetViews[i] = oitRenderPassBuilder.withAttachmentDontStore(
            this.targets.transmittance.get(i).get().getColorTextureView(), ZERO_CLEAR_COLOR
         );
      }

      GpuTextureView accumulateTargetView = oitRenderPassBuilder.withAttachmentDontStore(this.targets.accumulate.get().getColorTextureView(), ZERO_CLEAR_COLOR);
      GpuSampler nearestSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
      GpuTextureView blockAtlas = this.textureManager.getTexture(TextureAtlas.LOCATION_BLOCKS).textureView();
      GpuTextureView lightmap = this.gameRenderer.lightmap();
      ChunkSectionsToRender.ImprovedFogTextures improvedFogTextures = this.getImprovedFogTextures();

      try (RenderPass renderPass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(oitRenderPassBuilder.build())) {
         RenderSystem.bindDefaultUniforms(renderPass);
         renderPass.setUniform("DepthBoundsSampler", depthBoundsTargetView);
         renderPass.setUniform("WaterMaskSampler", this.targets.waterMask.get().getColorTextureView(), nearestSampler);

         for (int i = 0; i < 2; i++) {
            renderPass.setUniform("Bins" + i, transmittanceTargetViews[i]);
         }

         for (OitStage stage : OitStage.values()) {
            renderPass.pushDebugGroup(() -> "Terrain");
            chunkSectionsToRender.renderLayers(
               ChunkSectionLayerGroup.TRANSLUCENT.layers(),
               this.chunkLayerSampler,
               renderPass,
               blockAtlas,
               lightmap,
               improvedFogTextures,
               this.levelRenderState.renderWireframeTerrain,
               stage,
               hasWaterMask
            );
            renderPass.popDebugGroup();
            featureFrame.executeOit(stage, renderPass);
            this.worldBorderRenderer.render(this.levelRenderState.worldBorderRenderState, renderPass, cameraState.pos, renderDistance, stage);
            this.weatherEffectRenderer.render(this.levelRenderState.weatherRenderState, renderPass, stage);
            if (shouldRenderClouds) {
               this.blitClouds(stage, renderPass);
            }

            if (stage == OitStage.DEPTH_BOUNDS) {
               renderPass.nextSubpass();
               renderPass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.BLIT_DEPTH_BOUNDS, renderPass.activeSubpass()));
               renderPass.draw(3, 1, 0, 0);
               renderPass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.OIT_DEPTH_BOUNDS_CULL, renderPass.activeSubpass()));
               renderPass.draw(3, 1, 0, 0);
               renderPass.setUniform("DepthBoundsSampler", depthBoundsCulledTargetView);
            }

            renderPass.nextSubpass();
         }

         renderPass.setUniform("AccumulateSampler", accumulateTargetView);

         for (int i = 0; i < 2; i++) {
            renderPass.setUniform("Bins" + i, this.targets.transmittance.get(i).get().getColorTextureView());
         }

         renderPass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.OIT_COMPOSITE, renderPass.activeSubpass()));
         renderPass.draw(3, 1, 0, 0);
      }
   }

   private void executeWaterMask(final FeatureRenderDispatcher.PreparedFrame featureFrame) {
      RenderTarget waterMaskDepth = this.targets.waterMask.get();

      try (RenderPass renderPass = RenderSystem.getDevice()
            .createCommandEncoder()
            .createRenderPass(() -> "Water mask", RenderPassLayouts.WATER_MASK, waterMaskDepth.getColorTextureView())) {
         RenderSystem.bindDefaultUniforms(renderPass);
         featureFrame.executeWaterMask(renderPass);
      }
   }

   private void executeClassicTransparency(
      final ChunkSectionsToRender chunkSectionsToRender,
      final ChunkSectionsToRender.@Nullable ImprovedFogTextures improvedFogTextures,
      final FeatureRenderDispatcher.PreparedFrame featureFrame,
      final RenderPass renderPass,
      final boolean hasWaterMask
   ) {
      ProfilerFiller profiler = Profiler.get();
      boolean shouldRenderClouds = this.shouldRenderClouds();
      int renderDistance = this.optionsRenderState.renderDistance * 16;
      profiler.push("renderTranslucentFeatures");
      featureFrame.executeTranslucent(renderPass);
      profiler.pop();
      GpuTextureView blockAtlas = this.textureManager.getTexture(TextureAtlas.LOCATION_BLOCKS).textureView();
      profiler.push("translucentTerrain");
      chunkSectionsToRender.renderGroup(
         ChunkSectionLayerGroup.TRANSLUCENT,
         renderPass,
         this.chunkLayerSampler,
         blockAtlas,
         improvedFogTextures,
         this.levelRenderState.renderWireframeTerrain,
         hasWaterMask
      );
      profiler.pop();
      featureFrame.executeTranslucentAfterTerrain(renderPass);
      // VBV_SCHEMATIC: the ghost sits over the terrain and under the HUD
      com.melonman106.vbvclient.VBVLitematicaRenderer.render(
         this.levelRenderState.cameraRenderState.pos,
         renderPass
      );
      if (shouldRenderClouds) {
         this.cloudRenderer.render(this.optionsRenderState.cloudStatus, renderPass);
      }

      Vec3 cameraPos = this.levelRenderState.cameraRenderState.pos;
      this.weatherEffectRenderer.render(this.levelRenderState.weatherRenderState, renderPass, null);
      this.worldBorderRenderer.render(this.levelRenderState.worldBorderRenderState, renderPass, cameraPos, renderDistance, null);
   }

   private void executeOutline(final FeatureRenderDispatcher.PreparedFrame featureFrame) {
      if (this.currentFrameRendersEntityOutline) {
         try (RenderPass renderPass = RenderSystem.getDevice()
               .createCommandEncoder()
               .createRenderPass(() -> "Outline", RenderPassLayouts.COLOR_ONLY, this.entityOutlineTarget.getColorTextureView(), Optional.of(ZERO_CLEAR_COLOR))) {
            RenderSystem.bindDefaultUniforms(renderPass);
            featureFrame.executeOutline(renderPass);
         }
      }
   }

   private int extractSectionDrawGroups(
      final boolean respectTranslucentOrder,
      final List<DynamicGpuData.ChunkSectionInfo> sectionInfos,
      final Map<ChunkSectionLayer, List<LevelRenderer.ChunkDrawGroup>> drawGroups
   ) {
      int largestIndexCount = 0;
      Int2ObjectOpenHashMap<LevelRenderer.ChunkDrawGroup> drawGroupCache = this.eaglerDrawGroupCache;
      drawGroupCache.clear();
      if (this.sectionRenderDispatcher != null) {
         this.sectionRenderDispatcher.lock();
         long fadeDuration = Util.toMillis(this.optionsRenderState.chunkSectionFadeInTime);
         long now = Util.getMillis();
         int lastTransparentGroupHash = 0;
         int formatSizeBytes = BindGroupLayouts.TERRAIN_VERTEX_TEXEL_FORMAT.blockSize();

         try {
            ObjectListIterator var12 = this.visibleSections.iterator();

            while (var12.hasNext()) {
               SectionRenderDispatcher.RenderSection section = (SectionRenderDispatcher.RenderSection)var12.next();
               SectionMesh sectionMesh = section.getSectionMesh();
               BlockPos renderOffset = section.getRenderOrigin();

               for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
                  SectionMesh.SectionDraw draw = sectionMesh.getSectionDraw(layer);
                  SectionRenderDispatcher.RenderSectionBufferSlice slice = this.sectionRenderDispatcher.getRenderSectionSlice(sectionMesh, layer);
                  if (slice != null && draw != null && (!draw.hasCustomIndexBuffer() || slice.indexBuffer() != null)) {
                     int combinedHash = 173;
                     GpuBuffer vertexBuffer = slice.vertexBuffer();
                     combinedHash = 31 * combinedHash + vertexBuffer.hashCode();
                     int firstIndex = 0;
                     GpuBuffer indexBuffer;
                     IndexType indexType;
                     if (!draw.hasCustomIndexBuffer()) {
                        if (draw.indexCount() > largestIndexCount) {
                           largestIndexCount = draw.indexCount();
                        }

                        indexBuffer = null;
                        indexType = null;
                     } else {
                        indexBuffer = slice.indexBuffer();
                        indexType = draw.indexType();
                        combinedHash = 31 * combinedHash + indexBuffer.hashCode();
                        combinedHash = 31 * combinedHash + indexType.hashCode();
                        firstIndex = (int)(slice.indexBufferOffset() / indexType.bytes);
                     }

                     long faceCount = Long.divideUnsigned(draw.indexCount(), 6L);
                     long bakedFaceStartOffset = slice.vertexBufferOffset() + faceCount * layer.vertexBufferFaceSize();
                     int vertexStartIndex = (int)Long.divideUnsigned(slice.vertexBufferOffset(), formatSizeBytes);
                     int bakedFaceStartIndex = (int)Long.divideUnsigned(bakedFaceStartOffset, formatSizeBytes);
                     int sectionInfoDataIndex = sectionInfos.size();
                     sectionInfos.add(
                        new DynamicGpuData.ChunkSectionInfo(
                           renderOffset.getX(),
                           renderOffset.getY(),
                           renderOffset.getZ(),
                           section.getVisibility(now, fadeDuration),
                           vertexStartIndex,
                           bakedFaceStartIndex
                        )
                     );
                     LevelRenderer.ChunkDrawGroup drawGroup = null;
                     if (layer.translucent() && respectTranslucentOrder) {
                        if (combinedHash == lastTransparentGroupHash) {
                           drawGroup = (LevelRenderer.ChunkDrawGroup)drawGroups.get(layer).getLast();
                        }

                        lastTransparentGroupHash = combinedHash;
                     } else {
                        drawGroup = (LevelRenderer.ChunkDrawGroup)drawGroupCache.getOrDefault(combinedHash, null);
                     }

                     if (drawGroup == null) {
                        drawGroup = new LevelRenderer.ChunkDrawGroup(
                           vertexBuffer.slice(), indexBuffer != null ? indexBuffer.slice() : null, indexType, new ArrayList<>()
                        );
                        drawGroupCache.put(combinedHash, drawGroup);
                        drawGroups.get(layer).add(drawGroup);
                     }

                     drawGroup.draws.add(new DynamicGpuData.IndexedDraw(draw.indexCount(), 1, firstIndex, 0, sectionInfoDataIndex));
                  }
               }
            }
         } finally {
            this.sectionRenderDispatcher.unlock();
         }
      }

      return largestIndexCount;
   }

   public ChunkSectionsToRender prepareChunkRenders(final Matrix4fc modelViewMatrix, final boolean respectTranslucentOrder) {
      Map<ChunkSectionLayer, List<LevelRenderer.ChunkDrawGroup>> drawGroups = this.eaglerDrawGroupsScratch;
      Map<ChunkSectionLayer, List<ChunkSectionsToRender.DrawSeparateDrawGroup>> destDrawGroups = this.eaglerDestDrawGroupsScratch;
      for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
         List<LevelRenderer.ChunkDrawGroup> drawGroupList = drawGroups.get(layer);
         if (drawGroupList == null) {
            drawGroups.put(layer, new ReferenceArrayList());
         } else {
            drawGroupList.clear();
         }
         List<ChunkSectionsToRender.DrawSeparateDrawGroup> destDrawGroupList = destDrawGroups.get(layer);
         if (destDrawGroupList == null) {
            destDrawGroups.put(layer, new ReferenceArrayList());
         } else {
            destDrawGroupList.clear();
         }
      }
      List<DynamicGpuData.ChunkSectionInfo> sectionInfos = this.eaglerSectionInfosScratch;
      sectionInfos.clear();
      GpuTextureView blockAtlas = this.textureManager.getTexture(TextureAtlas.LOCATION_BLOCKS).textureView();
      int textureAtlasWidth = blockAtlas.getWidth(0);
      int textureAtlasHeight = blockAtlas.getHeight(0);
      int largestIndexCount = this.extractSectionDrawGroups(respectTranslucentOrder, sectionInfos, drawGroups);

      for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
         List<LevelRenderer.ChunkDrawGroup> sortedDrawGroups = drawGroups.get(layer);
         if (layer.translucent() && respectTranslucentOrder) {
            sortedDrawGroups = sortedDrawGroups.reversed();
         }

         for (LevelRenderer.ChunkDrawGroup drawGroup : sortedDrawGroups) {
            List<DynamicGpuData.IndexedDraw> sortedDraws = drawGroup.draws;
            if (layer.translucent() && respectTranslucentOrder) {
               sortedDraws = sortedDraws.reversed();
            }

            List<RenderPass.Draw<GpuBufferSlice[]>> destDraws = new ArrayList<>(sortedDraws.size());

            for (DynamicGpuData.IndexedDraw draw : sortedDraws) {
               int sectionInfoDataIndex = draw.baseInstance();
               destDraws.add(
                  new RenderPass.Draw<>(
                     draw.firstIndex(),
                     draw.indexCount(),
                     draw.baseVertex(),
                     (sectionUbos, uploader) -> uploader.setUniform("ChunkSection", sectionUbos[sectionInfoDataIndex])
                  )
               );
            }

            destDrawGroups.get(layer)
               .add(new ChunkSectionsToRender.DrawSeparateDrawGroup(drawGroup.vertexBuffer, drawGroup.indexBuffer, drawGroup.indexType, destDraws));
         }
      }

      GpuBufferSlice terrainTransformUbo = RenderSystem.getDynamicUniforms().writeTerrainTransform(modelViewMatrix, textureAtlasWidth, textureAtlasHeight);
      GpuBufferSlice[] chunkSectionInfos = RenderSystem.getDynamicUniforms().writeChunkSections(sectionInfos.toArray(new DynamicGpuData.ChunkSectionInfo[0]));
      RenderSystem.AutoStorageIndexBuffer autoIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
      if (largestIndexCount != 0) {
         autoIndices.requestIndexCount(largestIndexCount);
      }

      return new ChunkSectionsToRender.DrawSeparate(terrainTransformUbo, destDrawGroups, largestIndexCount, chunkSectionInfos);
   }

   public void addTransientBlock(final long blockNode, final TransientBlockRenderState state) {
      this.transientBlocks.put(blockNode, state);
   }

   public void removeTransientBlocksInSection(final long sectionNode, final long compileTaskStartTimeNs) {
      this.transientBlockRemovalQueue.add(new TransientBlockRenderState.Removal(sectionNode, compileTaskStartTimeNs));
   }

   private void performTransientBlockRemovals() {
      while (true) {
         TransientBlockRenderState.Removal removal = this.transientBlockRemovalQueue.poll();
         if (removal == null) {
            return;
         }

         ObjectBidirectionalIterator<Entry<TransientBlockRenderState>> iterator = Minecraft.getInstance()
            .levelRenderer
            .transientBlocks
            .long2ObjectEntrySet()
            .fastIterator();

         while (iterator.hasNext()) {
            Entry<TransientBlockRenderState> entry = (Entry<TransientBlockRenderState>)iterator.next();
            TransientBlockRenderState state = (TransientBlockRenderState)entry.getValue();
            if (state.createTimeNs > removal.compileTaskStartTimeNs()) {
               break;
            }

            if (SectionPos.blockToSection(entry.getLongKey()) == removal.sectionNode()) {
               iterator.remove();
            }
         }
      }
   }

   public ChunkSectionsToRender prepareChunkRendersIndirect(final Matrix4fc modelViewMatrix, final boolean respectTranslucentOrder) {
      EnumMap<ChunkSectionLayer, List<LevelRenderer.ChunkDrawGroup>> drawGroups = new EnumMap<>(ChunkSectionLayer.class);

      for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
         drawGroups.put(layer, new ReferenceArrayList());
      }

      List<DynamicGpuData.ChunkSectionInfo> sectionInfos = new ArrayList<>();
      GpuTextureView blockAtlas = this.textureManager.getTexture(TextureAtlas.LOCATION_BLOCKS).textureView();
      int textureAtlasWidth = blockAtlas.getWidth(0);
      int textureAtlasHeight = blockAtlas.getHeight(0);
      int largestIndexCount = this.extractSectionDrawGroups(respectTranslucentOrder, sectionInfos, drawGroups);
      EnumMap<ChunkSectionLayer, List<ChunkSectionsToRender.GpuMultiDrawIndexedIndirect>> indirectDraws = new EnumMap<>(ChunkSectionLayer.class);

      for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
         indirectDraws.put(layer, new ArrayList<>());
      }

      List<List<DynamicGpuData.IndexedDraw>> batchedDraws = new ArrayList<>();

      for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
         List<LevelRenderer.ChunkDrawGroup> sortedDrawGroups = drawGroups.get(layer);
         if (layer.translucent() && respectTranslucentOrder) {
            sortedDrawGroups = sortedDrawGroups.reversed();
         }

         for (LevelRenderer.ChunkDrawGroup chunkDrawGroup : sortedDrawGroups) {
            List<DynamicGpuData.IndexedDraw> sortedDraws = chunkDrawGroup.draws;
            if (layer.translucent() && respectTranslucentOrder) {
               sortedDraws = sortedDraws.reversed();
            }

            batchedDraws.add(sortedDraws);
         }
      }

      GpuBufferSlice[] indirectBufferSlices = RenderSystem.getDynamicUniforms().writeChunkSectionCommands(batchedDraws);
      int index = 0;

      for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
         List<LevelRenderer.ChunkDrawGroup> sortedDrawGroups = drawGroups.get(layer);
         if (layer.translucent() && respectTranslucentOrder) {
            sortedDrawGroups = sortedDrawGroups.reversed();
         }

         for (LevelRenderer.ChunkDrawGroup chunkDrawGroup : sortedDrawGroups) {
            List<DynamicGpuData.IndexedDraw> draws = chunkDrawGroup.draws;
            GpuBufferSlice indirectBuffer = indirectBufferSlices[index++];
            indirectDraws.get(layer)
               .add(
                  new ChunkSectionsToRender.GpuMultiDrawIndexedIndirect(
                     chunkDrawGroup.vertexBuffer, chunkDrawGroup.indexBuffer, chunkDrawGroup.indexType, indirectBuffer, draws.size()
                  )
               );
         }
      }

      GpuBufferSlice terrainTransformUbo = RenderSystem.getDynamicUniforms().writeTerrainTransform(modelViewMatrix, textureAtlasWidth, textureAtlasHeight);
      GpuBufferSlice chunkSectionInfos = RenderSystem.getDynamicUniforms().writeChunkSectionsInstanced(sectionInfos);
      RenderSystem.AutoStorageIndexBuffer autoIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
      if (largestIndexCount != 0) {
         autoIndices.requestIndexCount(largestIndexCount);
      }

      return new ChunkSectionsToRender.DrawIndirect(terrainTransformUbo, indirectDraws, largestIndexCount, chunkSectionInfos);
   }

   private void compileSections(final CameraRenderState camera) {
      ProfilerFiller profiler = Profiler.get();
      profiler.push("populateSectionsToCompile");
      BlockPos cameraPosition = camera.blockPos;

      // Phase C tuning (Workstream A2): when the worker pool is live, compile at most one
      // player-affected section INLINE in a single frame — a block break dirties
      // the hit section plus its neighbours, and baking them all inline this frame is exactly the
      // reported freeze. The overflow is offloaded to the pool instead (its distance-priority poll
      // still serves these nearest sections first, so they land ~1-2 frames later, no stall). When
      // the pool is not ready this stays the stock inline path (nothing to offload to).
      boolean meshPoolReady = MeshWorkerRuntime.isReady();
      int inlineSyncThisFrame = 0;

      try {
         for (SectionUpdateRenderState state : this.levelRenderState.sectionUpdateRenderStates) {
            BlockPos center = SectionPos.of(state.sectionNode()).center();
            double distSqr = center.distSqr(cameraPosition);
            boolean isNearby = distSqr < 768.0;
            boolean rebuildSync = false;
            if (this.optionsRenderState.prioritizeChunkUpdates == PrioritizeChunkUpdates.NEARBY) {
               rebuildSync = isNearby || state.playerChanged();
            } else if (this.optionsRenderState.prioritizeChunkUpdates == PrioritizeChunkUpdates.PLAYER_AFFECTED) {
               rebuildSync = state.playerChanged();
            }

            SectionRenderDispatcher.RenderSection section = this.viewArea.getRenderSection(state.sectionNode());
            if (rebuildSync && (!meshPoolReady || (state.playerChanged() && inlineSyncThisFrame < MAX_INLINE_SYNC_PER_FRAME))) {
               profiler.push("compileSectionSynchronously");
               section.compileSync(state.region());
               profiler.pop();
               inlineSyncThisFrame++;
            } else if (state.playerChanged()) {
               // Player-affected fast path: block break/place rebuilds (and sync overflow beyond
               // the inline cap) are polled before normal terrain work, while retaining the same
               // bounded snapshot/upload budget so repeated edits cannot freeze entity ticks.
               section.compileAsyncPriority(state.region());
            } else {
               section.compileAsync(state.region());
            }
         }
      } finally {
         this.levelRenderState.sectionUpdateRenderStates.clear();
      }

      profiler.popPush("scheduleTranslucentResort");
      this.scheduleTranslucentSectionResort(camera.pos);
      profiler.pop();
   }

   private void checkPoseStack(final PoseStack poseStack) {
      if (!poseStack.isEmpty()) {
         throw new IllegalStateException("Pose stack not empty");
      }
   }

   private void submitEntities(final PoseStack poseStack, final LevelRenderState levelRenderState, final SubmitNodeCollector output) {
      Vec3 cameraPos = levelRenderState.cameraRenderState.pos;
      double camX = cameraPos.x();
      double camY = cameraPos.y();
      double camZ = cameraPos.z();

      for (EntityRenderState state : levelRenderState.entityRenderStates) {
         this.entityRenderDispatcher.submit(state, levelRenderState.cameraRenderState, state.x - camX, state.y - camY, state.z - camZ, poseStack, output);
      }
   }

   private void submitBlockEntities(final PoseStack poseStack, final LevelRenderState levelRenderState, final SubmitNodeCollector submitNodeCollector) {
      Vec3 cameraPos = levelRenderState.cameraRenderState.pos;
      double camX = cameraPos.x();
      double camY = cameraPos.y();
      double camZ = cameraPos.z();

      for (BlockEntityRenderState renderState : levelRenderState.blockEntityRenderStates) {
         BlockPos blockPos = renderState.blockPos;
         poseStack.pushPose();
         poseStack.translate(blockPos.getX() - camX, blockPos.getY() - camY, blockPos.getZ() - camZ);
         this.blockEntityRenderDispatcher.submit(renderState, poseStack, submitNodeCollector, levelRenderState.cameraRenderState);
         poseStack.popPose();
      }
   }

   private void submitBlockDestroyAnimation(final PoseStack poseStack, final SubmitNodeCollector submitNodeCollector, final LevelRenderState levelRenderState) {
      if (!levelRenderState.blockBreakingRenderStates.isEmpty()) {
         Vec3 cameraPos = levelRenderState.cameraRenderState.pos;
         double camX = cameraPos.x();
         double camY = cameraPos.y();
         double camZ = cameraPos.z();
         List<BlockStateModelPart> parts = new ArrayList<>();
         RandomSource random = RandomSource.createThreadLocalInstance();

         for (BlockBreakingRenderState state : levelRenderState.blockBreakingRenderStates) {
            if (state.blockState().getRenderShape() == RenderShape.MODEL) {
               BlockPos pos = state.blockPos();
               poseStack.pushPose();
               poseStack.translate(pos.getX() - camX, pos.getY() - camY, pos.getZ() - camZ);
               poseStack.translate(state.blockState().getOffset(pos));
               BlockStateModel model = this.modelManager.getBlockStateModelSet().get(state.blockState());
               random.setSeed(state.blockState().getSeed(pos));
               model.collectParts(random, parts);
               submitNodeCollector.submitBreakingBlockModel(poseStack, List.copyOf(parts), state.progress(), model.hasMaterialFlag(1));
               parts.clear();
               poseStack.popPose();
            }
         }
      }
   }

   private void submitTransientBlocks(final PoseStack poseStack, final SubmitNodeCollector submitNodeCollector, final LevelRenderState levelRenderState) {
      this.performTransientBlockRemovals();
      ObjectIterator<Entry<TransientBlockRenderState>> iterator = this.transientBlocks.long2ObjectEntrySet().fastIterator();
      long currentTimeMs = Util.getMillis();
      Vec3 cameraPos = levelRenderState.cameraRenderState.pos;
      double camX = cameraPos.x();
      double camY = cameraPos.y();
      double camZ = cameraPos.z();

      while (iterator.hasNext()) {
         Entry<TransientBlockRenderState> entry = (Entry<TransientBlockRenderState>)iterator.next();
         TransientBlockRenderState state = (TransientBlockRenderState)entry.getValue();
         if (currentTimeMs >= state.liveUntilMs) {
            iterator.remove();
         } else {
            poseStack.pushPose();
            BlockPos blockPos = state.movingBlockRenderState.blockPos;
            poseStack.translate(blockPos.getX() - camX, blockPos.getY() - camY, blockPos.getZ() - camZ);
            submitNodeCollector.submitMovingBlock(poseStack, state.movingBlockRenderState, 0);
            poseStack.popPose();
         }
      }
   }

   private void submitBlockOutline(final PoseStack poseStack, final SubmitNodeCollector submitNodeCollector, final LevelRenderState levelRenderState) {
      BlockOutlineRenderState state = levelRenderState.blockOutlineRenderState;
      if (state != null) {
         Vec3 cameraPos = levelRenderState.cameraRenderState.pos;
         BlockPos pos = state.pos();
         poseStack.pushPose();
         poseStack.translate(pos.getX() - cameraPos.x, pos.getY() - cameraPos.y, pos.getZ() - cameraPos.z);
         if (state.highContrast()) {
            this.submitHitOutline(poseStack, submitNodeCollector, RenderTypes.lines(), state, -16777216, 7.0F, state.isTranslucent());
         }

         int outlineColor = state.highContrast() ? -11010079 : ARGB.black(102);
         RenderType blockOutlineRenderType;
         if (state.highContrast()) {
            blockOutlineRenderType = RenderTypes.linesDepthBias();
         } else if (this.gameRenderer.useImprovedTransparency()) {
            blockOutlineRenderType = RenderTypes.linesTranslucentNoDepthWrite();
         } else {
            blockOutlineRenderType = RenderTypes.linesTranslucent();
         }

         this.submitHitOutline(
            poseStack,
            submitNodeCollector,
            blockOutlineRenderType,
            state,
            outlineColor,
            this.gameRenderer.gameRenderState().windowRenderState.appropriateLineWidth,
            state.isTranslucent()
         );
         poseStack.popPose();
      }
   }

   private void submitHitOutline(
      final PoseStack poseStack,
      final SubmitNodeCollector submitNodeCollector,
      final RenderType renderType,
      final BlockOutlineRenderState state,
      final int color,
      final float width,
      final boolean afterTerrain
   ) {
      if (SharedConstants.DEBUG_SHAPES) {
         submitNodeCollector.submitShapeOutline(poseStack, state.shape(), renderType, -1, width, afterTerrain);
         if (state.collisionShape() != null) {
            submitNodeCollector.submitShapeOutline(
               poseStack, state.collisionShape(), renderType, ARGB.colorFromFloat(0.4F, 0.0F, 0.0F, 0.0F), width, afterTerrain
            );
         }

         if (state.occlusionShape() != null) {
            submitNodeCollector.submitShapeOutline(
               poseStack, state.occlusionShape(), renderType, ARGB.colorFromFloat(0.4F, 0.0F, 1.0F, 0.0F), width, afterTerrain
            );
         }

         if (state.interactionShape() != null) {
            submitNodeCollector.submitShapeOutline(
               poseStack, state.interactionShape(), renderType, ARGB.colorFromFloat(0.4F, 0.0F, 0.0F, 1.0F), width, afterTerrain
            );
         }
      } else {
         submitNodeCollector.submitShapeOutline(poseStack, state.shape(), renderType, color, width, afterTerrain);
      }
   }

   public void resize(final int width, final int height) {
      this.sectionOcclusionGraph.invalidate();
      this.entityOutlineTarget.resize(width, height);
   }

   public void endFrame() {
      this.cloudRenderer.endFrame();
   }

   @Override
   public void close() {
      this.resetLevelRenderData();
      this.entityOutlineTarget.destroyBuffers();
      if (this.skyRenderer != null) {
         this.skyRenderer.close();
      }

      if (this.chunkLayerSampler != null) {
         this.chunkLayerSampler.close();
      }

      this.worldBorderRenderer.close();
      this.cloudRenderer.close();
      this.weatherEffectRenderer.close();
   }

   public void blitEntityOutline() {
      if (this.currentFrameRendersEntityOutline) {
         this.entityOutlineTarget.blitAndBlendToTexture(this.gameRenderer.mainRenderTarget().getColorTextureView());
      }
   }

   public void invalidateCompiledGeometry(final ClientLevel level, final Options options, final Camera camera, final BlockColors blockColors) {
      SectionCompiler sectionCompiler = new SectionCompiler(
         options.ambientOcclusion().get(),
         options.cutoutLeaves().get(),
         this.modelManager.getBlockStateModelSet(),
         this.modelManager.getFluidStateModelSet(),
         blockColors
      );
      if (this.sectionRenderDispatcher == null) {
         this.sectionRenderDispatcher = new SectionRenderDispatcher(
            Util.backgroundExecutor(), this.renderBuffers, sectionCompiler, this.sectionOcclusionGraph::schedulePropagationFrom
         );
      } else {
         this.sectionRenderDispatcher.setCompiler(sectionCompiler);
      }

      this.cloudRenderer().markForRebuild();
      LeavesBlock.setCutoutLeaves(options.cutoutLeaves().get());
      // c87 fixes 1+2 — this is the BAKE-COMPLETION hook: the fresh BlockStateModelSet is in
      // hand here (during world-join setup, before the first in-world frame). Broadcast the
      // (tiny, appearing-states-only) base table NOW so the title-screen-prewarmed workers hit
      // table-ready within seconds of entering the world — the c86 regression was deferring
      // this behind 542 gameplay-frame slices + a cold worker spawn (~50 s of inline-only
      // meshing → empty world at spawn). Also the H10 reload path: a NEW model-set instance
      // (resource reload / atlas re-stitch) re-broadcasts under a bumped epoch.
      this.broadcastMeshWorkerTable();
      if (this.viewArea != null) {
         this.viewArea.releaseAllBuffers();
      }

      this.sectionRenderDispatcher.clearCompileQueue();
      this.viewArea = new ViewArea(
         this.sectionRenderDispatcher,
         level.getMinY(),
         level.getMaxY(),
         level.getMinSectionY(),
         level.getMaxSectionY(),
         options.getEffectiveRenderDistance(),
         this.sectionOcclusionGraph
      );
      this.sectionOcclusionGraph().waitAndReset(this.viewArea);
      this.clearVisibleSections();
      SectionPos cameraSectionPos = SectionPos.of(camera.position());
      this.viewArea.repositionCamera(cameraSectionPos);
   }

   /**
    * c87 fix 2 — broadcast the mesh-worker base model table at BAKE COMPLETION (called from
    * {@link #invalidateCompiledGeometry}). The base table is scoped to the EMPTY id set (~32 KB,
    * sub-ms encode — the 40.6 MB / 3.4 s full-registry table is gone entirely); models arrive in
    * the workers via lazy per-job table-DELTAS: {@code tryDispatchToWorker} calls
    * {@code MeshWorkerRuntime.ensureTableCoverage(palette)} which encodes just the
    * newly-appearing states through the encoder installed here. Cumulative delta traffic ≈ only
    * the states that actually appear in the world (typically a few hundred KB — the ~10x-plus
    * shrink), and workers hydrate the base in milliseconds. Also the H10 reload path: a NEW
    * {@code BlockStateModelSet} instance re-broadcasts under a bumped epoch (stale in-flight
    * results dropped, worker model maps reset, coverage reset). Idempotent per bake — guarded by
    * the model-set identity.
    */
   private void broadcastMeshWorkerTable() {
      if (!MeshWorkerRuntime.hasBridge()) {
         return;
      }
      final net.minecraft.client.renderer.block.BlockStateModelSet modelSet = this.modelManager.getBlockStateModelSet();
      if (modelSet == this.meshLastBroadcastModelSet && MeshWorkerRuntime.isStarted()) {
         return; // same bake is still installed (e.g. render-distance-only invalidate)
      }
      try {
         final int stateCount = Block.BLOCK_STATE_REGISTRY.size();
         boolean reload = MeshWorkerRuntime.isStarted();
         if (reload) {
            // H10: atlas re-stitch/model rebake — inline immediately (correct UVs) until re-ack.
            MeshWorkerRuntime.invalidateForReload("model/atlas rebake");
         }
         long t0 = System.nanoTime();
         byte[] table = ModelTableCodec.encode(modelSet, stateCount, java.util.Collections.emptySet(),
            this.modelManager.getFluidStateModelSet());
         double encodeMs = (System.nanoTime() - t0) / 1.0e6;
         // The per-job delta encoder captures THIS bake's model set; coverage restarts empty.
         MeshWorkerRuntime.installDeltaEncoder(
            ids -> ModelTableCodec.encode(modelSet, stateCount, ids), java.util.Collections.emptySet());
         this.meshLastBroadcastModelSet = modelSet;
         MESH_LOGGER.info(
            "[MeshWorkerPool] base model table (delta mode): {} bytes for {} states in {} ms — {}",
            table.length, stateCount, String.format(java.util.Locale.ROOT, "%.2f", encodeMs),
            reload ? "re-broadcasting (reload)" : "broadcasting");
         if (reload) {
            MeshWorkerRuntime.rebroadcastTable(table, encodeMs, "model/atlas rebake");
         } else {
            MeshWorkerRuntime.ensureStarted(table, encodeMs);
         }
      } catch (Throwable t) {
         MESH_LOGGER.error("[MeshWorkerPool] model-table broadcast failed; staying inline", t);
      }
   }

   private final TranslucencyPointOfView eaglerTranslucencyPointOfView = new TranslucencyPointOfView();

   private void scheduleTranslucentSectionResort(final Vec3 cameraPos) {
      if (!this.visibleSections.isEmpty()) {
         BlockPos cameraBlockPos = BlockPos.containing(cameraPos);
         boolean blockPosChanged = !cameraBlockPos.equals(this.lastTranslucentSortBlockPos);
         TranslucencyPointOfView pointOfView = this.eaglerTranslucencyPointOfView;
         ObjectListIterator resortsLeft = this.nearbyVisibleSections.iterator();

         while (resortsLeft.hasNext()) {
            SectionRenderDispatcher.RenderSection section = (SectionRenderDispatcher.RenderSection)resortsLeft.next();
            this.scheduleResort(section, pointOfView, cameraPos, blockPosChanged, true);
         }

         this.translucencyResortIterationIndex = this.translucencyResortIterationIndex % this.visibleSections.size();
         int resortsLeftx = Math.max(this.visibleSections.size() / 8, 15);

         while (resortsLeftx-- > 0) {
            int index = this.translucencyResortIterationIndex++ % this.visibleSections.size();
            this.scheduleResort((SectionRenderDispatcher.RenderSection)this.visibleSections.get(index), pointOfView, cameraPos, blockPosChanged, false);
         }

         this.lastTranslucentSortBlockPos = cameraBlockPos;
      }
   }

   private void scheduleResort(
      final SectionRenderDispatcher.RenderSection section,
      final TranslucencyPointOfView pointOfView,
      final Vec3 cameraPos,
      final boolean blockPosChanged,
      final boolean isNearby
   ) {
      pointOfView.set(cameraPos, section.getSectionNode());
      boolean pointOfViewChanged = section.getSectionMesh().isDifferentPointOfView(pointOfView);
      boolean resortBecauseBlockPosChanged = blockPosChanged && (pointOfView.isAxisAligned() || isNearby);
      if ((resortBecauseBlockPosChanged || pointOfViewChanged)
         && !section.transparencyResortingScheduled()
         && section.hasTranslucentGeometry()
         && !this.gameRenderer.useImprovedTransparency()) {
         section.resortTransparency();
      }
   }

   public void clearVisibleSections() {
      this.visibleSections.clear();
      this.nearbyVisibleSections.clear();
   }

   public void releaseMeshModelReference() {
      // A title-screen pack reload must not keep the previous world's bake alive.
      // Final disconnect calls this; server transfers retain the broadcast guard.
      this.meshLastBroadcastModelSet = null;
   }

   public void resetLevelRenderData() {
      if (this.viewArea != null) {
         this.viewArea.releaseAllBuffers();
         this.viewArea = null;
      }

      if (this.sectionRenderDispatcher != null) {
         this.sectionRenderDispatcher.dispose();
      }

      this.sectionRenderDispatcher = null;
      this.sectionOcclusionGraph.waitAndReset(null);
      this.clearVisibleSections();
   }

   public void eaglerTrimAfterWorld() {
      this.renderBuffers.eaglerTrimAfterWorld();
   }

   public void eaglerBeginTrimAfterWorld() {
      this.renderBuffers.eaglerBeginTrimAfterWorld();
   }

   public void eaglerCancelTrimAfterWorld() {
      this.renderBuffers.eaglerCancelTrimAfterWorld();
   }

   public void eaglerTrimAfterWorldStep() {
      this.renderBuffers.eaglerTrimAfterWorldStep();
   }

   public boolean hasRenderedAllSections() {
      return this.sectionRenderDispatcher == null || this.sectionRenderDispatcher.isQueueEmpty();
   }

   public boolean isSectionCompiledAndVisible(final BlockPos blockPos, final long chunkFadeDuration) {
      if (this.viewArea == null) {
         return false;
      }

      SectionRenderDispatcher.RenderSection renderSection = this.viewArea.getRenderSectionAt(blockPos);
      return renderSection != null && renderSection.sectionMesh.get() != CompiledSectionMesh.UNCOMPILED
         ? renderSection.getVisibility(Util.getMillis(), chunkFadeDuration) >= 0.3F
         : false;
   }

   /** The initial browser loading screen is an opaque panorama, so its occlusion visibility
    *  may not advance. A non-UNCOMPILED center section still proves that terrain geometry is
    *  installed and ready for the next GPU upload. */
   public boolean isSectionCompiled(final BlockPos blockPos) {
      if (this.viewArea == null) {
         return false;
      }

      SectionRenderDispatcher.RenderSection renderSection = this.viewArea.getRenderSectionAt(blockPos);
      return renderSection != null && renderSection.sectionMesh.get() != CompiledSectionMesh.UNCOMPILED;
   }

   public @Nullable SectionRenderDispatcher sectionRenderDispatcher() {
      return this.sectionRenderDispatcher;
   }

   public EntityRenderDispatcher entityRenderDispatcher() {
      return this.entityRenderDispatcher;
   }

   public BlockEntityRenderDispatcher blockEntityRenderDispatcher() {
      return this.blockEntityRenderDispatcher;
   }

   public CloudRenderer cloudRenderer() {
      return this.cloudRenderer;
   }

   public @Nullable SkyRenderer skyRenderer() {
      return this.skyRenderer;
   }

   public WeatherEffectRenderer weatherEffectRenderer() {
      return this.weatherEffectRenderer;
   }

   public WorldBorderRenderer worldBorderRenderer() {
      return this.worldBorderRenderer;
   }

   public @Nullable ViewArea viewArea() {
      return this.viewArea;
   }

   public ObjectArrayList<SectionRenderDispatcher.RenderSection> visibleSections() {
      return this.visibleSections;
   }

   public ObjectArrayList<SectionRenderDispatcher.RenderSection> nearbyVisibleSections() {
      return this.nearbyVisibleSections;
   }

   public LongCollection expectedChunks() {
      return this.sectionOcclusionGraph.expectedChunks();
   }

   public SectionOcclusionGraph sectionOcclusionGraph() {
      return this.sectionOcclusionGraph;
   }

   public Gizmos.TemporaryCollection collectPerFrameRenderThreadGizmos() {
      return Gizmos.withCollector(this.renderThreadGizmos);
   }

   public boolean isChunkRenderingUsingMultiDrawIndirect() {
      return this.usingMultiDrawIndirectForTerrain;
   }

   private void finalizeGizmoCollection() {
      DrawableGizmoPrimitives standardPrimitives = new DrawableGizmoPrimitives();
      DrawableGizmoPrimitives alwaysOnTopPrimitives = new DrawableGizmoPrimitives();
      long currentMillis = Util.getMillis();

      for (SimpleGizmoCollector.GizmoInstance instance : this.renderThreadGizmos.drainGizmos()) {
         instance.gizmo().emit(instance.isAlwaysOnTop() ? alwaysOnTopPrimitives : standardPrimitives, instance.getAlphaMultiplier(currentMillis));
      }

      this.finalizedGizmos = new LevelRenderer.FinalizedGizmos(standardPrimitives, alwaysOnTopPrimitives);
   }

   public void addMainThreadGizmos(final List<SimpleGizmoCollector.GizmoInstance> mainThreadGizmos) {
      this.renderThreadGizmos.addTemporaryGizmos(mainThreadGizmos);
   }

   private record ChunkDrawGroup(
      GpuBufferSlice vertexBuffer, @Nullable GpuBufferSlice indexBuffer, @Nullable IndexType indexType, List<DynamicGpuData.IndexedDraw> draws
   ) {
   }

   private record FinalizedGizmos(DrawableGizmoPrimitives standardPrimitives, DrawableGizmoPrimitives alwaysOnTopPrimitives) {
   }
}

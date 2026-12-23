package net.minecraft.client.renderer;

import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.pipeline.MainTarget;
import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.ShaderSource;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.platform.MessageBox;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.resource.CrossFrameResourcePool;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.jtracy.TracyClient;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.pip.GuiBannerResultRenderer;
import net.minecraft.client.gui.render.pip.GuiBookModelRenderer;
import net.minecraft.client.gui.render.pip.GuiEntityRenderer;
import net.minecraft.client.gui.render.pip.GuiProfilerChartRenderer;
import net.minecraft.client.gui.render.pip.GuiSkinRenderer;
import net.minecraft.client.main.SilentInitException;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.WindowRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.sprite.AtlasManager;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.CommonLinks;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.util.VisibleForDebug;
import net.minecraft.util.profiling.Profiler;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.entity.monster.spider.Spider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.pattern.BlockInWorld;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.waypoints.TrackedWaypoint;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

public class GameRenderer implements AutoCloseable, TrackedWaypoint.Projector, ResourceManagerReloadListener {
   private static final Identifier BLUR_POST_CHAIN_ID = Identifier.withDefaultNamespace("blur");
   private static final Identifier EAGLER_OPTIMIZED_POST_CHAIN_ID = Identifier.fromNamespaceAndPath("eagler", "eagler_optimized");
   private static final SystemToast.SystemToastId EAGLER_SHADER_FAILURE_TOAST = new SystemToast.SystemToastId();
   public static Identifier END_OF_FRAME_POST_EFFECT = Identifier.withDefaultNamespace("end_of_frame");
   public static final int MAX_BLUR_RADIUS = 10;
   private static final Logger LOGGER = LogUtils.getLogger();
   private final Minecraft minecraft;
   private final GameRenderState gameRenderState = new GameRenderState();
   public final FirstPersonHandsAndItemsRenderer firstPersonHandsAndItemsRenderer;
   private final ScreenEffectRenderer screenEffectRenderer;
   private final DebugCrosshairRenderer debugCrosshairRenderer;
   private final RenderBuffers renderBuffers;
   private final RenderTarget mainRenderTarget;
   private final RenderTarget hud3DTarget;
   private float bossOverlayWorldDarkening;
   private float bossOverlayWorldDarkeningO;
   private boolean renderBlockOutline = true;
   private long lastScreenshotAttempt;
   private boolean hasWorldScreenshot;
   private final Lightmap lightmap = new Lightmap();
   private final LightmapRenderStateExtractor lightmapRenderStateExtractor;
   private final UiLightmap uiLightmap = new UiLightmap();
   private boolean useUiLightmap;
   private final OverlayTexture overlayTexture = new OverlayTexture();
   protected final Panorama panorama = new Panorama();
   private final CrossFrameResourcePool resourcePool = new CrossFrameResourcePool(3);
   private final FogRenderer fogRenderer = new FogRenderer();
   private final GuiRenderer guiRenderer;
   private final FeatureRenderDispatcher featureRenderDispatcher;
   private final SubmitNodeStorage handAndScreenSubmitNodeStorage = new SubmitNodeStorage();
   private @Nullable Identifier spectatedEntityPostEffect;
   private boolean spectatedEntityEffectActive;
   private final Camera mainCamera = new Camera();
   private final Projection hudProjection = new Projection();
   private final Lighting lighting = new Lighting();
   private final GlobalSettingsUniform globalSettingsUniform = new GlobalSettingsUniform();
   private final ProjectionMatrixBuffer levelProjectionMatrixBuffer = new ProjectionMatrixBuffer("level");
   private final ProjectionMatrixBuffer hud3dProjectionMatrixBuffer = new ProjectionMatrixBuffer("3d hud");
   private boolean eaglerOptimizedShaderFailed;
   private boolean eaglerOptimizedShaderRequestedLastFrame;
   private final List<Identifier> requestedPostEffects = new ArrayList<>();
   private final List<PostChain> appliedPostEffects = new ArrayList<>();
   private final List<Identifier> failedPostEffects = new ArrayList<>();
   private volatile boolean shouldResetFailedPostEffects;

   public GameRenderer(
      final Minecraft minecraft,
      final FirstPersonHandsAndItemsRenderer firstPersonHandsAndItemsRenderer,
      final ModelManager modelManager,
      final ItemModelResolver itemModelResolver
   ) {
      this.minecraft = minecraft;
      this.firstPersonHandsAndItemsRenderer = firstPersonHandsAndItemsRenderer;
      this.lightmapRenderStateExtractor = new LightmapRenderStateExtractor(this, minecraft);

      try {
         int maxSectionBuilders = Runtime.getRuntime().availableProcessors();
         this.renderBuffers = new RenderBuffers(maxSectionBuilders);
      } catch (OutOfMemoryError e) {
         MessageBox.error(
            "Oh no! The game was unable to allocate memory off-heap while trying to start. You may try to free some memory by closing other applications on your computer, check that your system meets the minimum requirements, and try again. If the problem persists, please visit: "
               + CommonLinks.GENERAL_HELP
         );
         throw new SilentInitException("Unable to allocate render buffers", e);
      }

      AtlasManager atlasManager = minecraft.getAtlasManager();
      this.featureRenderDispatcher = new FeatureRenderDispatcher(this.renderBuffers, modelManager, atlasManager, minecraft.font, this.gameRenderState);
      this.guiRenderer = new GuiRenderer(
         this.gameRenderState.guiRenderState,
         this.featureRenderDispatcher,
         List.of(
            new GuiEntityRenderer(minecraft.getEntityRenderDispatcher()),
            new GuiSkinRenderer(),
            new GuiBookModelRenderer(),
            new GuiBannerResultRenderer(atlasManager),
            new GuiProfilerChartRenderer()
         )
      );
      this.screenEffectRenderer = new ScreenEffectRenderer(this, atlasManager);
      this.debugCrosshairRenderer = new DebugCrosshairRenderer();
      this.mainRenderTarget = new MainTarget(minecraft.getWindow().getWidth(), minecraft.getWindow().getHeight());
      this.hud3DTarget = new TextureTarget("hud_3d_depth", minecraft.getWindow().getWidth(), minecraft.getWindow().getHeight(), null, GpuFormat.D32_FLOAT);
   }

   @Override
   public void close() {
      this.debugCrosshairRenderer.close();
      this.globalSettingsUniform.close();
      this.lightmap.close();
      this.overlayTexture.close();
      this.uiLightmap.close();
      this.resourcePool.close();
      this.guiRenderer.close();
      this.levelProjectionMatrixBuffer.close();
      this.hud3dProjectionMatrixBuffer.close();
      this.lighting.close();
      this.fogRenderer.close();
      this.featureRenderDispatcher.close();
      this.mainRenderTarget.destroyBuffers();
      this.hud3DTarget.destroyBuffers();
      this.renderBuffers.close();
   }

   public RenderBuffers renderBuffers() {
      return this.renderBuffers;
   }

   public FeatureRenderDispatcher featureRenderDispatcher() {
      return this.featureRenderDispatcher;
   }

   public GameRenderState gameRenderState() {
      return this.gameRenderState;
   }

   public void setRenderBlockOutline(final boolean renderBlockOutline) {
      this.renderBlockOutline = renderBlockOutline;
   }

   public void clearSpectatedEntityPostEffect() {
      this.spectatedEntityPostEffect = null;
      this.spectatedEntityEffectActive = false;
   }

   public void toggleSpectatorPostEffect() {
      this.spectatedEntityEffectActive = !this.spectatedEntityEffectActive;
   }

   public void checkEntityPostEffect(final @Nullable Entity cameraEntity) {
      switch (cameraEntity) {
         case Creeper ignored:
            this.setSpectatedEntityPostEffect(Identifier.withDefaultNamespace("creeper"));
            break;
         case Spider ignored:
            this.setSpectatedEntityPostEffect(Identifier.withDefaultNamespace("spider"));
            break;
         case Enderman ignored:
            this.setSpectatedEntityPostEffect(Identifier.withDefaultNamespace("invert"));
            break;
         case null:
         default:
            this.clearSpectatedEntityPostEffect();
      }
   }

   private void setSpectatedEntityPostEffect(final Identifier id) {
      this.spectatedEntityPostEffect = id;
      this.spectatedEntityEffectActive = true;
   }

   public void processBlurEffect() {
      PostChain postChain = this.minecraft.getShaderManager().getPostChain(BLUR_POST_CHAIN_ID, LevelTargetBundle.MAIN_TARGETS);
      if (postChain != null) {
         postChain.process(this.mainRenderTarget, this.resourcePool);
      }
   }

   public static void preloadUiShader(final ResourceManager resourceManager) {
      final Map<Identifier, ShaderSource.CachedIncludeSource> includes = ShaderManager.listAllIncludes(resourceManager);
      ShaderSource shaderSource = new ShaderSource() {
         @Override
         public @Nullable String getShader(final Identifier id, final ShaderType type) {
            Identifier location = new FileToIdConverter("shaders", type.getExtension()).idToFile(id);

            try {
               return resourceManager.getResourceOrThrow(location).readAllAsString();
            } catch (Exception exception) {
               GameRenderer.LOGGER.error("Couldn't preload shader {}", location, exception);
               return null;
            }
         }

         @Override
         public ShaderSource.@Nullable CachedIncludeSource getInclude(final Identifier id) {
            return includes.get(id);
         }

         @Override
         public void close() {
            includes.values().forEach(ShaderSource.CachedIncludeSource::close);
         }
      };
      RenderSystem.setFallbackPipelineCache(new PipelineCache(RenderSystem.getPipelineBuilder(), shaderSource));
      RenderSystem.getCompiledPipeline(GuiPipeline.DEFAULT.pipeline(), RenderPassLayouts.COLOR_ONLY.subpass(0));
      RenderSystem.getCompiledPipeline(GuiPipeline.TEXTURED.pipeline(), RenderPassLayouts.COLOR_ONLY.subpass(0));
      RenderSystem.getCompiledPipeline(GuiPipeline.MOJANG_LOGO.pipeline(), RenderPassLayouts.COLOR_ONLY.subpass(0));
      if (TracyClient.isAvailable()) {
         RenderSystem.getCompiledPipeline(RenderPipelines.TRACY_BLIT, RenderPassLayouts.COLOR_ONLY.subpass(0));
      }
   }

   public boolean isEaglerOptimizedShaderSupported() {
      String backendName = RenderSystem.getDevice().getDeviceInfo().backendName();
      return ("WebGL2".equals(backendName) || "OpenGL".equals(backendName)) && this.mainRenderTarget.getDepthTextureView() != null;
   }

   private void processEaglerOptimizedShader() {
      boolean requested = this.minecraft.options.eaglerOptimizedShader().get();
      if (!requested) {
         this.eaglerOptimizedShaderFailed = false;
         this.eaglerOptimizedShaderRequestedLastFrame = false;
         return;
      }

      if (!this.eaglerOptimizedShaderRequestedLastFrame) {
         this.eaglerOptimizedShaderFailed = false;
      }
      this.eaglerOptimizedShaderRequestedLastFrame = true;
      if (this.eaglerOptimizedShaderFailed) {
         return;
      }

      if (!this.isEaglerOptimizedShaderSupported()) {
         this.disableEaglerOptimizedShader("unsupported graphics backend", null);
         return;
      }

      try {
         ShaderManager shaderManager = this.minecraft.getShaderManager();
         if (!shaderManager.isPostEffectValid(EAGLER_OPTIMIZED_POST_CHAIN_ID, LevelTargetBundle.MAIN_TARGETS)) {
            this.disableEaglerOptimizedShader("post chain did not compile or link", null);
         } else {
            PostChain postChain = shaderManager.getPostChain(EAGLER_OPTIMIZED_POST_CHAIN_ID, LevelTargetBundle.MAIN_TARGETS);
            if (postChain == null) {
               this.disableEaglerOptimizedShader("post chain did not compile or link", null);
            } else {
               postChain.process(this.mainRenderTarget, this.resourcePool);
            }
         }
      } catch (RuntimeException exception) {
         this.disableEaglerOptimizedShader("post chain failed while rendering", exception);
      }
   }

   private void disableEaglerOptimizedShader(final String reason, final @Nullable RuntimeException exception) {
      this.eaglerOptimizedShaderFailed = true;
      if (exception == null) {
         LOGGER.error("Disabling Eagler 26.4.1 Optimized shader: {}", reason);
      } else {
         LOGGER.error("Disabling Eagler 26.4.1 Optimized shader: {}", reason, exception);
      }
      this.minecraft.options.eaglerOptimizedShader().set(false);
      SystemToast.addOrUpdate(
         this.minecraft.gui.toastManager(),
         EAGLER_SHADER_FAILURE_TOAST,
         Component.translatable("options.eaglerOptimizedShader.failure.title"),
         Component.translatable("options.eaglerOptimizedShader.failure.description")
      );
   }

   public void tick() {
      this.lightmapRenderStateExtractor.tick();
      LocalPlayer player = this.minecraft.player;
      if (this.mainCamera.entity() == null) {
         this.mainCamera.setEntity(player);
      }

      this.mainCamera.tick();
      if (this.minecraft.level.tickRateManager().runsNormally()) {
         this.bossOverlayWorldDarkeningO = this.bossOverlayWorldDarkening;
         if (this.minecraft.gui.hud.getBossOverlay().shouldDarkenScreen()) {
            this.bossOverlayWorldDarkening += 0.05F;
            if (this.bossOverlayWorldDarkening > 1.0F) {
               this.bossOverlayWorldDarkening = 1.0F;
            }
         } else if (this.bossOverlayWorldDarkening > 0.0F) {
            this.bossOverlayWorldDarkening -= 0.0125F;
         }

         if (player != null) {
            player.itemActivation().tick();
         }
      }
   }

   public @Nullable Identifier spectatedEntityPostEffect() {
      return this.spectatedEntityPostEffect;
   }

   public List<Identifier> getRequestedPostEffects() {
      return this.requestedPostEffects;
   }

   @VisibleForDebug
   public List<Identifier> getAppliedPostEffects() {
      return this.appliedPostEffects.stream().map(PostChain::id).toList();
   }

   @Override
   public void onResourceManagerReload(final ResourceManager resourceManager) {
      this.shouldResetFailedPostEffects = true;
   }

   public void resize(final int width, final int height) {
      this.resourcePool.clear();
      this.mainRenderTarget.resize(width, height);
      this.hud3DTarget.resize(width, height);
      this.minecraft.levelRenderer.resize(width, height);
   }

   private void bobHurt(final CameraRenderState cameraState, final PoseStack poseStack) {
      if (cameraState.entityRenderState.isLiving) {
         float hurt = cameraState.entityRenderState.hurtTime;
         if (cameraState.entityRenderState.isDeadOrDying) {
            float duration = Math.min(cameraState.entityRenderState.deathTime, 20.0F);
            poseStack.rotateDegrees(Axis.ZP, 40.0F - 8000.0F / (duration + 200.0F));
         }

         if (hurt < 0.0F) {
            return;
         }

         hurt /= cameraState.entityRenderState.hurtDuration;
         hurt = Mth.sin(hurt * hurt * hurt * hurt * (float) Math.PI);
         float rr = cameraState.entityRenderState.hurtDir;
         poseStack.rotateDegrees(Axis.YP, -rr);
         float tiltAmount = (float)(-hurt * 14.0 * this.gameRenderState.optionsRenderState.damageTiltStrength);
         poseStack.rotateDegrees(Axis.ZP, tiltAmount);
         poseStack.rotateDegrees(Axis.YP, rr);
      }
   }

   private void bobView(final CameraRenderState cameraState, final PoseStack poseStack) {
      if (cameraState.entityRenderState.isPlayer) {
         float backwardsInterpolatedWalkDistance = cameraState.entityRenderState.backwardsInterpolatedWalkDistance;
         float bob = cameraState.entityRenderState.bob;
         poseStack.translate(
            Mth.sin(backwardsInterpolatedWalkDistance * (float) Math.PI) * bob * 0.5F,
            -Math.abs(Mth.cos(backwardsInterpolatedWalkDistance * (float) Math.PI) * bob),
            0.0F
         );
         poseStack.rotateDegrees(Axis.ZP, Mth.sin(backwardsInterpolatedWalkDistance * (float) Math.PI) * bob * 3.0F);
         poseStack.rotateDegrees(Axis.XP, Math.abs(Mth.cos(backwardsInterpolatedWalkDistance * (float) Math.PI - 0.2F) * bob) * 5.0F);
      }
   }

   private void renderItemInHand(final CameraRenderState cameraState, final PlayerRenderState playerState, final GpuTextureView depthTextureView) {
      if (!cameraState.isPanoramicMode) {
         if (playerState.hasPlayer
            && this.gameRenderState.optionsRenderState.cameraType.isFirstPerson()
            && !cameraState.entityRenderState.isSleeping
            && !this.gameRenderState.guiRenderState.isHudHidden
            && this.minecraft.gameMode.getPlayerMode() != GameType.SPECTATOR) {
            boolean eaglerPerfEnabled = net.lax1dude.eaglercraft.v1_8.minecraft.EaglerClientPerf.isEnabled();
            long eaglerItemStarted = eaglerPerfEnabled ? System.nanoTime() : 0L;
            PoseStack poseStack = new PoseStack();
            poseStack.pushPose();
            poseStack.mulPose(cameraState.viewRotationMatrix.invert(new Matrix4f()));
            Matrix4fStack modelViewStack = RenderSystem.getModelViewStack();
            modelViewStack.pushMatrix().mul(cameraState.viewRotationMatrix);
            this.bobHurt(cameraState, poseStack);
            if (this.gameRenderState.optionsRenderState.bobView) {
               this.bobView(cameraState, poseStack);
            }

            if (playerState.firstPersonHandsAndItems != null) {
               this.firstPersonHandsAndItemsRenderer
                  .submitHandsWithItems(
                     cameraState.cameraEntityPartialTicks, poseStack, this.handAndScreenSubmitNodeStorage, playerState, playerState.firstPersonHandsAndItems
                  );
            }

            long eaglerPrepareStarted = eaglerPerfEnabled ? System.nanoTime() : 0L;
            if (!this.handAndScreenSubmitNodeStorage.isEmpty()) {
               try (FeatureRenderDispatcher.PreparedFrame frame = this.featureRenderDispatcher.prepareFrame(this.handAndScreenSubmitNodeStorage)) {
                  long eaglerRenderStarted = eaglerPerfEnabled ? System.nanoTime() : 0L;
                  if (!frame.isEmpty()) {
                     try (RenderPass renderPass = RenderSystem.getDevice()
                           .createCommandEncoder()
                           .createRenderPass(() -> "Item in hand", RenderPassLayouts.COLOR_DEPTH, this.mainRenderTarget.getColorTextureView(), depthTextureView)) {
                        RenderSystem.bindDefaultUniforms(renderPass);
                        FeatureRenderDispatcher.renderAllFeatures(renderPass, frame);
                     }
                  }
                  if (eaglerPerfEnabled) {
                     long eaglerRenderEnded = System.nanoTime();
                     net.lax1dude.eaglercraft.v1_8.minecraft.EaglerClientPerf.renderItemParts(
                        eaglerPrepareStarted - eaglerItemStarted, eaglerRenderStarted - eaglerPrepareStarted,
                        eaglerRenderEnded - eaglerRenderStarted);
                  }
               }
            }

            modelViewStack.popMatrix();
            poseStack.popPose();
         }
      }
   }

   public static float nightVisionScale(final LivingEntity camera, final float a) {
      MobEffectInstance nightVision = camera.getEffect(MobEffects.NIGHT_VISION);
      return !nightVision.endsWithin(200) ? 1.0F : 0.7F + Mth.sin((nightVision.getDuration() - a) * (float) Math.PI * 0.2F) * 0.3F;
   }

   public void update(final DeltaTracker deltaTracker) {
      ProfilerFiller profiler = Profiler.get();
      profiler.push("camera");
      this.mainCamera.update(deltaTracker);
      profiler.pop();
      this.requestedPostEffects.clear();
      this.requestedPostEffects.add(END_OF_FRAME_POST_EFFECT);
      if (this.minecraft.player != null) {
         this.requestedPostEffects.addAll(this.minecraft.player.getActivePostEffects());
      }

      if (this.spectatedEntityPostEffect != null && this.spectatedEntityEffectActive) {
         this.requestedPostEffects.add(this.spectatedEntityPostEffect);
      }
   }

   public void extract(final DeltaTracker deltaTracker, final boolean advanceGameTime) {
      boolean eaglerPerfEnabled = net.lax1dude.eaglercraft.v1_8.minecraft.EaglerClientPerf.isEnabled();
      long eaglerExtractStart = eaglerPerfEnabled ? System.nanoTime() : 0L;
      boolean resourcesLoaded = this.minecraft.isGameLoadFinished();
      this.gameRenderState.shouldRenderLevel = resourcesLoaded && advanceGameTime && this.minecraft.level != null;
      float worldPartialTicks = deltaTracker.getGameTimeDeltaPartialTick(false);
      this.extractWindow();
      long eaglerExtractWindowEnded = eaglerPerfEnabled ? System.nanoTime() : 0L;
      this.minecraft.options.extractRenderState(this.gameRenderState.optionsRenderState);
      long eaglerExtractOptionsEnded = eaglerPerfEnabled ? System.nanoTime() : 0L;
      long eaglerExtractLightmapEnded = eaglerExtractOptionsEnded;
      long eaglerExtractCameraEnded = eaglerExtractOptionsEnded;
      long eaglerExtractLevelEnded = eaglerExtractOptionsEnded;
      if (this.gameRenderState.shouldRenderLevel) {
         this.lightmapRenderStateExtractor.extract(this.gameRenderState.lightmapRenderState, 1.0F);
         eaglerExtractLightmapEnded = eaglerPerfEnabled ? System.nanoTime() : 0L;
         this.extractCamera(deltaTracker, worldPartialTicks);
         eaglerExtractCameraEnded = eaglerPerfEnabled ? System.nanoTime() : 0L;
         this.minecraft.levelExtractor.extract(deltaTracker, this.mainCamera, worldPartialTicks);
         eaglerExtractLevelEnded = eaglerPerfEnabled ? System.nanoTime() : 0L;
      } else {
         this.gameRenderState.levelRenderState.playerRenderState.reset();
      }

      this.minecraft.gui.extractRenderState(deltaTracker, this.gameRenderState.shouldRenderLevel, resourcesLoaded);
      long eaglerExtractGuiEnded = eaglerPerfEnabled ? System.nanoTime() : 0L;
      this.gameRenderState.requestedPostEffects.clear();
      if (this.gameRenderState.levelRenderState.playerRenderState.hasPlayer) {
         for (Identifier postEffect : this.requestedPostEffects) {
            if (!this.failedPostEffects.contains(postEffect)) {
               this.gameRenderState.requestedPostEffects.add(postEffect);
            }
         }
      }

      this.minecraft.getMetricsRecorder().sampleDuringExtract();
      if (eaglerPerfEnabled) {
         long eaglerExtractEnded = System.nanoTime();
         net.lax1dude.eaglercraft.v1_8.minecraft.EaglerClientPerf.extractDetail(
            eaglerExtractWindowEnded - eaglerExtractStart, eaglerExtractOptionsEnded - eaglerExtractWindowEnded,
            eaglerExtractLightmapEnded - eaglerExtractOptionsEnded, eaglerExtractCameraEnded - eaglerExtractLightmapEnded,
            eaglerExtractLevelEnded - eaglerExtractCameraEnded, eaglerExtractGuiEnded - eaglerExtractLevelEnded,
            eaglerExtractEnded - eaglerExtractGuiEnded);
      }
   }

   public void render() {
      boolean eaglerPerfEnabled = net.lax1dude.eaglercraft.v1_8.minecraft.EaglerClientPerf.isEnabled();
      long eaglerRenderStarted = eaglerPerfEnabled ? Util.getNanos() : 0L;
      ProfilerFiller profiler = Profiler.get();
      profiler.push("render");
      WindowRenderState windowRenderState = this.gameRenderState.windowRenderState;
      if (windowRenderState.width != this.mainRenderTarget.width || windowRenderState.height != this.mainRenderTarget.height) {
         this.resize(windowRenderState.width, windowRenderState.height);
      }

      this.globalSettingsUniform
         .update(
            windowRenderState.width,
            windowRenderState.height,
            this.gameRenderState.optionsRenderState.glintStrength,
            this.gameRenderState.shouldRenderLevel ? this.gameRenderState.levelRenderState.gameTime : 0L,
            this.gameRenderState.shouldRenderLevel ? this.gameRenderState.levelRenderState.worldPartialTicks : 0.0F,
            this.gameRenderState.optionsRenderState.menuBackgroundBlurriness,
            this.gameRenderState.levelRenderState.cameraRenderState.pos,
            this.gameRenderState.optionsRenderState.textureFiltering == TextureFilteringMethod.RGSS
         );
      long eaglerDetailPreStart = eaglerPerfEnabled ? eaglerRenderStarted : 0L;
      long eaglerDetailPre = 0L;
      long eaglerDetailLight = 0L;
      long eaglerDetailLevel = 0L;
      long eaglerDetailPost = 0L;
      if (this.gameRenderState.shouldRenderLevel) {
         this.preparePostEffects(this.gameRenderState.requestedPostEffects);
         if (eaglerPerfEnabled) {
            long now = Util.getNanos();
            eaglerDetailPre = now - eaglerDetailPreStart;
            eaglerDetailPreStart = now;
         }
         this.lightmap.render(this.gameRenderState.lightmapRenderState);
         if (eaglerPerfEnabled) {
            long now = Util.getNanos();
            eaglerDetailLight = now - eaglerDetailPreStart;
            eaglerDetailPreStart = now;
         }
         profiler.push("world");
         this.renderLevel();
         if (eaglerPerfEnabled) {
            long now = Util.getNanos();
            eaglerDetailLevel = now - eaglerDetailPreStart;
            eaglerDetailPreStart = now;
         }
         this.tryTakeScreenshotIfNeeded();
         this.minecraft.levelRenderer.blitEntityOutline();
         this.applyPostEffects();
         profiler.pop();
         if (eaglerPerfEnabled) {
            eaglerDetailPost = Util.getNanos() - eaglerDetailPreStart;
         }
      } else {
         RenderSystem.getDevice()
            .createCommandEncoder()
            .clearColorAndDepthTextures(
               this.mainRenderTarget.getColorTexture(), this.gameRenderState.guiRenderState.clearColorOverride, this.mainRenderTarget.getDepthTexture(), 0.0
            );
         this.preparePostEffects(Collections.emptyList());
      }

      long eaglerGuiStarted = eaglerPerfEnabled ? Util.getNanos() : 0L;
      long eaglerGuiCursor = eaglerGuiStarted;
      long eaglerDetailGuiBefore = 0L;
      long eaglerDetailGuiDraw = 0L;
      long eaglerDetailGuiAfter = 0L;
      this.fogRenderer.endFrame();
      RenderSystem.getDevice().createCommandEncoder().clearDepthTexture(this.mainRenderTarget.getDepthTexture(), 0.0);
      this.lighting().setupFor(Lighting.Entry.ITEMS_3D);
      this.useUiLightmap = true;
      if (eaglerPerfEnabled) {
         long now = Util.getNanos();
         eaglerDetailGuiBefore = now - eaglerGuiCursor;
         eaglerGuiCursor = now;
      }
      profiler.push("gui");
      this.guiRenderer.render();
      this.guiRenderer.endFrame();
      profiler.pop();
      if (eaglerPerfEnabled) {
         long now = Util.getNanos();
         eaglerDetailGuiDraw = now - eaglerGuiCursor;
         eaglerGuiCursor = now;
      }
      this.useUiLightmap = false;
      this.renderBuffers.endFrame();
      this.resourcePool.endFrame();
      if (eaglerPerfEnabled) {
         long eaglerGuiEnded = Util.getNanos();
         eaglerDetailGuiAfter = eaglerGuiEnded - eaglerGuiCursor;
         net.lax1dude.eaglercraft.v1_8.minecraft.EaglerClientPerf.renderParts(
            eaglerGuiStarted - eaglerRenderStarted, eaglerGuiEnded - eaglerGuiStarted);
         net.lax1dude.eaglercraft.v1_8.minecraft.EaglerClientPerf.renderDetail(
            eaglerDetailPre, eaglerDetailLight, eaglerDetailLevel, eaglerDetailPost,
            eaglerDetailGuiBefore, eaglerDetailGuiDraw, eaglerDetailGuiAfter);
      }
      profiler.pop();
   }

   private void preparePostEffects(final List<Identifier> requestedPostEffects) {
      if (requestedPostEffects.isEmpty()) {
         // Common case (FAST preset has no post effects): avoid the per-frame set copy.
         if (!this.appliedPostEffects.isEmpty()) {
            for (PostChain postEffect : this.appliedPostEffects) {
               postEffect.closePersistentTargets();
            }
            this.appliedPostEffects.clear();
         }
         if (this.shouldResetFailedPostEffects) {
            this.failedPostEffects.clear();
            this.shouldResetFailedPostEffects = false;
         }
         return;
      }
      Set<PostChain> previousPostEffects = new HashSet<>(this.appliedPostEffects);
      this.appliedPostEffects.clear();
      if (this.shouldResetFailedPostEffects) {
         this.failedPostEffects.clear();
         this.shouldResetFailedPostEffects = false;
      }

      for (Identifier postEffect : requestedPostEffects) {
         try {
            ShaderManager shaderManager = this.minecraft.getShaderManager();
            if (!shaderManager.isPostEffectValid(postEffect, LevelTargetBundle.MAIN_TARGETS)) {
               this.failedPostEffects.add(postEffect);
            } else {
               PostChain postChain = shaderManager.getPostChain(postEffect, LevelTargetBundle.MAIN_TARGETS);
               if (postChain != null) {
                  this.appliedPostEffects.add(postChain);
                  previousPostEffects.remove(postChain);
               }
            }
         } catch (RuntimeException e) {
            LOGGER.warn("Failed to load post effect {}", postEffect, e);
            this.failedPostEffects.add(postEffect);
         }
      }

      for (PostChain postEffect : previousPostEffects) {
         postEffect.closePersistentTargets();
      }
   }

   private void applyPostEffects() {
      for (PostChain postChain : this.appliedPostEffects) {
         try {
            postChain.process(this.mainRenderTarget, this.resourcePool);
         } catch (RuntimeException e) {
            LOGGER.warn("Failed to apply post effect {}", postChain.id(), e);
            this.failedPostEffects.add(postChain.id());
         }
      }
   }

   private void tryTakeScreenshotIfNeeded() {
      if (!this.hasWorldScreenshot && this.minecraft.isLocalServer()) {
         long time = Util.getMillis();
         if (time - this.lastScreenshotAttempt >= 1000L) {
            this.lastScreenshotAttempt = time;
            IntegratedServer server = this.minecraft.getSingleplayerServer();
            if (server != null && !server.isStopped()) {
               if (net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.isActive()) {
                  // Eagler: the world icon is a PNG blob on the VFS (worlds/<id>/icon.png);
                  // the icon READ side arrives with the VFS world listing increment.
                  // NOTE(web): the CAPTURE side is disabled — NativeImage.asPngBytes (STBImage
                  // stbi_write_png) is unsupported in the browser runtime, so this auto-screenshot
                  // can never produce an icon; worse, its per-second GPU framebuffer readback
                  // (Screenshot.takeScreenshot -> WebGL2 copyTextureToBuffer -> buffer.map) can
                  // intermittently NPE and crash the render loop mid-play ("Unreported exception
                  // thrown!"). So set hasWorldScreenshot=true to stop the ret/readback loop.
                  // Existing icons are still recognized via hasWorldIcon above. Re-enable capture
                  // only once a browser PNG encoder is wired into NativeImage.asPngBytes.
                  this.hasWorldScreenshot = true;
                  return;
               }

               server.getWorldScreenshotFile().ifPresent(path -> {
                  if (Files.isRegularFile(path)) {
                     this.hasWorldScreenshot = true;
                  } else {
                     this.takeAutoScreenshot(path);
                  }
               });
            }
         }
      }
   }

   private void takeAutoScreenshot(final Path screenshotFile) {
      if (this.minecraft.levelExtractor.countRenderedSections() > 10 && this.minecraft.levelRenderer.hasRenderedAllSections()) {
         Screenshot.takeScreenshot(this.mainRenderTarget, screenshot -> Util.ioPool().execute(() -> {
            int width = screenshot.getWidth();
            int height = screenshot.getHeight();
            int x = 0;
            int y = 0;
            if (width > height) {
               x = (width - height) / 2;
               width = height;
            } else {
               y = (height - width) / 2;
               height = width;
            }

            try (NativeImage scaled = new NativeImage(64, 64, false)) {
               screenshot.resizeSubRectTo(x, y, width, height, scaled);
               scaled.writeToFile(screenshotFile);
            } catch (IOException e) {
               LOGGER.warn("Couldn't save auto screenshot", e);
            } finally {
               screenshot.close();
            }
         }));
      }
   }

   // Eagler: takeAutoScreenshot against the VFS world icon blob (hosted mode)
   private void takeAutoScreenshotEagler(final String eaglerLevelId) {
      if (this.minecraft.levelExtractor.countRenderedSections() > 10 && this.minecraft.levelRenderer.hasRenderedAllSections()) {
         Screenshot.takeScreenshot(this.mainRenderTarget, screenshot -> Util.ioPool().execute(() -> {
            int width = screenshot.getWidth();
            int height = screenshot.getHeight();
            int x = 0;
            int y = 0;
            if (width > height) {
               x = (width - height) / 2;
               width = height;
            } else {
               y = (height - width) / 2;
               height = width;
            }

            try (NativeImage scaled = new NativeImage(64, 64, false)) {
               screenshot.resizeSubRectTo(x, y, width, height, scaled);
               net.lax1dude.eaglercraft.v1_8.sp.server.EaglerVFSWorldStorage.writeWorldIcon(eaglerLevelId, scaled.asPngBytes());
            } catch (IOException e) {
               LOGGER.warn("Couldn't save auto screenshot", e);
            } finally {
               screenshot.close();
            }
         }));
      }
   }

   private boolean shouldRenderBlockOutline() {
      if (!this.renderBlockOutline) {
         return false;
      }

      Entity cameraEntity = this.minecraft.getCameraEntity();
      boolean renderOutline = cameraEntity instanceof Player && !this.minecraft.gui.hud.isHidden();
      if (renderOutline && !((Player)cameraEntity).getAbilities().mayBuild) {
         ItemStack itemStack = ((LivingEntity)cameraEntity).getMainHandItem();
         HitResult hitResult = this.minecraft.hitResult;
         if (hitResult != null && hitResult.getType() == HitResult.Type.BLOCK) {
            BlockHitResult blockHitResult = (BlockHitResult)hitResult;
            BlockPos pos = blockHitResult.getBlockPos();
            if (this.minecraft.gameMode.getPlayerMode() == GameType.SPECTATOR) {
               BlockState blockState = this.minecraft.level.getBlockState(pos);
               renderOutline = blockState.showAsInteractableInSpectatorMode(this.minecraft.level, pos, blockHitResult);
            } else {
               BlockInWorld blockInWorld = new BlockInWorld(this.minecraft.level, pos, false);
               renderOutline = !itemStack.isEmpty()
                  && (itemStack.canBreakBlockInAdventureMode(blockInWorld) || itemStack.canPlaceOnBlockInAdventureMode(blockInWorld));
            }
         }
      }

      return renderOutline;
   }

   public void renderLevel() {
      boolean eaglerPerfEnabled = net.lax1dude.eaglercraft.v1_8.minecraft.EaglerClientPerf.isEnabled();
      long eaglerLevelStarted = eaglerPerfEnabled ? System.nanoTime() : 0L;
      PlayerRenderState playerState = this.gameRenderState.levelRenderState.playerRenderState;
      ProfilerFiller profiler = Profiler.get();
      boolean renderOutline = this.shouldRenderBlockOutline();
      OptionsRenderState optionsState = this.gameRenderState.optionsRenderState;
      CameraRenderState cameraState = this.gameRenderState.levelRenderState.cameraRenderState;
      profiler.push("matrices");
      Matrix4f projectionMatrix = new Matrix4f(cameraState.projectionMatrix);
      PoseStack bobStack = new PoseStack();
      this.bobHurt(cameraState, bobStack);
      if (optionsState.bobView) {
         this.bobView(cameraState, bobStack);
      }

      projectionMatrix.mul(bobStack.last().pose());
      float screenEffectScale = optionsState.screenEffectScale;
      float portalIntensity = playerState.portalEffectIntensity;
      float nauseaIntensity = playerState.nauseaEffectIntensity;
      float spinningEffectIntensity = Math.max(portalIntensity, nauseaIntensity) * (screenEffectScale * screenEffectScale);
      if (spinningEffectIntensity > 0.0F) {
         float skew = 5.0F / (spinningEffectIntensity * spinningEffectIntensity + 5.0F) - spinningEffectIntensity * 0.04F;
         skew *= skew;
         Vector3f axis = new Vector3f(0.0F, Mth.SQRT_OF_TWO / 2.0F, Mth.SQRT_OF_TWO / 2.0F);
         float angle = playerState.spinningEffectAngle * (float) (Math.PI / 180.0);
         projectionMatrix.rotate(angle, axis);
         projectionMatrix.scale(1.0F / skew, 1.0F, 1.0F);
         projectionMatrix.rotate(-angle, axis);
      }

      RenderSystem.setProjectionMatrix(this.levelProjectionMatrixBuffer.getBuffer(projectionMatrix), ProjectionType.PERSPECTIVE);
      profiler.popPush("fog");
      this.fogRenderer.updateBuffer(cameraState.fogData);
      GpuBufferSlice fogBuffer = this.fogRenderer.getBuffer(FogRenderer.FogMode.WORLD);
      profiler.popPush("level");
      boolean consistentDepthRequired = !this.appliedPostEffects.isEmpty();
      this.minecraft.levelRenderer.render(this.resourcePool, renderOutline, cameraState, fogBuffer, consistentDepthRequired);
      long eaglerLevelGraphEnded = eaglerPerfEnabled ? System.nanoTime() : 0L;
      if (this.minecraft.options.eaglerOptimizedShader().get()) {
         profiler.push("eaglerOptimizedShader");
         this.processEaglerOptimizedShader();
         profiler.pop();
      } else {
         this.eaglerOptimizedShaderFailed = false;
         this.eaglerOptimizedShaderRequestedLastFrame = false;
      }
      this.render3dHud(cameraState, playerState, optionsState, consistentDepthRequired);
      if (eaglerPerfEnabled) {
         long eaglerLevelEnded = System.nanoTime();
         net.lax1dude.eaglercraft.v1_8.minecraft.EaglerClientPerf.renderHudParts(
            eaglerLevelGraphEnded - eaglerLevelStarted, eaglerLevelEnded - eaglerLevelGraphEnded);
      }
   }

   private void render3dHud(
      final CameraRenderState cameraState, final PlayerRenderState playerState, final OptionsRenderState optionsState, final boolean consistentDepthRequired
   ) {
      ProfilerFiller profiler = Profiler.get();
      profiler.popPush("hand");
      this.hudProjection
         .setupPerspective(
            0.05F, cameraState.depthFar, cameraState.hudFov, this.gameRenderState.windowRenderState.width, this.gameRenderState.windowRenderState.height
         );
      RenderSystem.setProjectionMatrix(this.hud3dProjectionMatrixBuffer.getBuffer(this.hudProjection), ProjectionType.PERSPECTIVE);
      boolean eaglerPerfEnabled = net.lax1dude.eaglercraft.v1_8.minecraft.EaglerClientPerf.isEnabled();
      long eaglerHudStarted = eaglerPerfEnabled ? System.nanoTime() : 0L;
      GpuTexture depthTexture = consistentDepthRequired ? this.hud3DTarget.getDepthTexture() : this.mainRenderTarget.getDepthTexture();
      GpuTextureView depthTextureView = consistentDepthRequired ? this.hud3DTarget.getDepthTextureView() : this.mainRenderTarget.getDepthTextureView();
      RenderSystem.getDevice().createCommandEncoder().clearDepthTexture(depthTexture, 0.0);
      long eaglerClearEnded = eaglerPerfEnabled ? System.nanoTime() : 0L;
      this.renderItemInHand(cameraState, playerState, depthTextureView);
      long eaglerItemEnded = eaglerPerfEnabled ? System.nanoTime() : 0L;
      profiler.popPush("screenEffects");
      this.screenEffectRenderer
         .submit(
            this.gameRenderState.levelRenderState.worldPartialTicks,
            this.handAndScreenSubmitNodeStorage,
            playerState,
            cameraState,
            this.gameRenderState.guiRenderState.isHudHidden
         );

      if (!this.handAndScreenSubmitNodeStorage.isEmpty()) {
         try (FeatureRenderDispatcher.PreparedFrame frame = this.featureRenderDispatcher.prepareFrame(this.handAndScreenSubmitNodeStorage)) {
            if (!frame.isEmpty()) {
               try (RenderPass renderPass = RenderSystem.getDevice()
                     .createCommandEncoder()
                     .createRenderPass(() -> "Screen effects", RenderPassLayouts.COLOR_DEPTH, this.mainRenderTarget.getColorTextureView(), depthTextureView)) {
                  RenderSystem.bindDefaultUniforms(renderPass);
                  FeatureRenderDispatcher.renderAllFeatures(renderPass, frame);
               }
            }
         }
      }
      long eaglerFxEnded = eaglerPerfEnabled ? System.nanoTime() : 0L;

      profiler.pop();
      RenderSystem.setShaderFog(this.fogRenderer.getBuffer(FogRenderer.FogMode.NONE));
      if (this.gameRenderState.levelRenderState.render3dCrosshair
         && optionsState.cameraType.isFirstPerson()
         && !this.gameRenderState.guiRenderState.isHudHidden) {
         this.debugCrosshairRenderer
            .render(cameraState, this.gameRenderState.windowRenderState.guiScale, this.mainRenderTarget.getColorTextureView(), depthTextureView);
      }

      if (consistentDepthRequired) {
         this.integrate3DHudDepth();
      }
      if (eaglerPerfEnabled) {
         long eaglerHudEnded = System.nanoTime();
         net.lax1dude.eaglercraft.v1_8.minecraft.EaglerClientPerf.renderHandParts(
            eaglerClearEnded - eaglerHudStarted, eaglerItemEnded - eaglerClearEnded,
            eaglerFxEnded - eaglerItemEnded, eaglerHudEnded - eaglerFxEnded);
      }
   }

   private void integrate3DHudDepth() {
      GpuSampler nearestSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);

      try (RenderPass renderPass = RenderSystem.getDevice()
            .createCommandEncoder()
            .createRenderPass(() -> "Integrate 3d hud depth", RenderPassLayouts.DEPTH_ONLY, this.mainRenderTarget.getDepthTextureView())) {
         renderPass.setUniform("InSampler", this.hud3DTarget.getDepthTextureView(), nearestSampler);
         renderPass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.INTEGRATE_DEPTH, renderPass.activeSubpass()));
         renderPass.draw(3, 1, 0, 0);
      }
   }

   private void extractWindow() {
      WindowRenderState windowState = this.gameRenderState.windowRenderState;
      Window window = this.minecraft.getWindow();
      windowState.width = window.getWidth();
      windowState.height = window.getHeight();
      windowState.guiScale = window.getGuiScale();
      windowState.appropriateLineWidth = window.getAppropriateLineWidth();
      windowState.isMinimized = window.isIconified();
   }

   private void extractCamera(final DeltaTracker deltaTracker, final float worldPartialTicks) {
      CameraRenderState cameraState = this.gameRenderState.levelRenderState.cameraRenderState;
      this.mainCamera.extractRenderState(cameraState, deltaTracker);
      cameraState.fogType = this.mainCamera.getFogType();
      boolean shouldCreateBossFog = this.minecraft.gui.hud.getBossOverlay().shouldCreateWorldFog();
      cameraState.fogData = this.fogRenderer
         .setupFog(
            this.mainCamera,
            this.minecraft.options.getEffectiveRenderDistance(),
            deltaTracker,
            this.bossOverlayWorldDarkening(worldPartialTicks),
            this.minecraft.level,
            shouldCreateBossFog
         );
   }

   public void resetData() {
      if (this.minecraft.player != null) {
         this.minecraft.player.resetItemActivation();
      }

      this.minecraft.getMapTextureManager().resetData();
      this.mainCamera.reset();
      this.hasWorldScreenshot = false;
   }

   public float bossOverlayWorldDarkening(final float a) {
      return Mth.lerp(a, this.bossOverlayWorldDarkeningO, this.bossOverlayWorldDarkening);
   }

   public Camera mainCamera() {
      return this.mainCamera;
   }

   public GpuTextureView lightmap() {
      return this.useUiLightmap ? this.uiLightmap.getTextureView() : this.lightmap.getTextureView();
   }

   public GpuTextureView levelLightmap() {
      return this.lightmap.getTextureView();
   }

   public OverlayTexture overlayTexture() {
      return this.overlayTexture;
   }

   public RenderTarget mainRenderTarget() {
      return this.mainRenderTarget;
   }

   @Override
   public Vec3 projectPointToScreen(final Vec3 point) {
      Matrix4f mvp = this.mainCamera.getViewRotationProjectionMatrix(new Matrix4f());
      Vec3 camPos = this.mainCamera.position();
      Vec3 offset = point.subtract(camPos);
      Vector3f vector3f = mvp.transformProject(offset.toVector3f());
      return new Vec3(vector3f);
   }

   @Override
   public double projectHorizonToScreen() {
      float xRot = this.mainCamera.xRot();
      if (xRot <= -90.0F) {
         return Double.NEGATIVE_INFINITY;
      }

      if (xRot >= 90.0F) {
         return Double.POSITIVE_INFINITY;
      }

      float fov = this.mainCamera.getFov();
      return Math.tan(xRot * (float) (Math.PI / 180.0)) / Math.tan(fov / 2.0F * (float) (Math.PI / 180.0));
   }

   public Lighting lighting() {
      return this.lighting;
   }

   public void setLevel(final @Nullable ClientLevel level) {
      if (level != null) {
         this.lighting.updateLevel(level.dimensionType().cardinalLightType());
      }

      this.mainCamera.setLevel(level);
   }

   public Panorama panorama() {
      return this.panorama;
   }

   public void registerPanoramaTextures(final TextureManager textureManager) {
      this.guiRenderer.registerPanoramaTextures(textureManager);
   }

   public boolean useImprovedTransparency() {
      return this.gameRenderState.optionsRenderState.improvedTransparency && !this.gameRenderState.levelRenderState.renderWireframeTerrain;
   }
}

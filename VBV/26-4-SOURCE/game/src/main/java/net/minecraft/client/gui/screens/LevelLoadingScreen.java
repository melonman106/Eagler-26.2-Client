package net.minecraft.client.gui.screens;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.client.GameNarrator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.client.renderer.blockentity.AbstractEndPortalRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.progress.ChunkLoadStatusView;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.jspecify.annotations.Nullable;

public class LevelLoadingScreen extends Screen {
   private static final Component DOWNLOADING_TERRAIN_TEXT = Component.translatable("multiplayer.downloadingTerrain");
   private static final Component READY_TO_PLAY_TEXT = Component.translatable("narrator.ready_to_play");
   private static final long NARRATION_DELAY_MS = 2000L;
   private static final int PROGRESS_BAR_WIDTH = 200;
   private LevelLoadTracker loadTracker;
   private float smoothedProgress;
   private long lastNarration = -1L;
   private LevelLoadingScreen.Reason reason;
   private @Nullable TextureAtlasSprite cachedNetherPortalSprite;
   private static final Object2IntMap<ChunkStatus> COLORS = Util.make(new Object2IntOpenHashMap(), map -> {
      map.defaultReturnValue(0);
      map.put(ChunkStatus.EMPTY, 5526612);
      map.put(ChunkStatus.STRUCTURE_STARTS, 10066329);
      map.put(ChunkStatus.STRUCTURE_REFERENCES, 6250897);
      map.put(ChunkStatus.NOISE_BIOMES, 8434258);
      map.put(ChunkStatus.BIOMES, 2254370);
      map.put(ChunkStatus.TERRAIN, 3159410);
      map.put(ChunkStatus.FEATURES, 2213376);
      map.put(ChunkStatus.INITIALIZE_LIGHT, 13421772);
      map.put(ChunkStatus.LIGHT, 16769184);
      map.put(ChunkStatus.SPAWN, 15884384);
      map.put(ChunkStatus.FULL, 16777215);
   });

   public LevelLoadingScreen(final LevelLoadTracker loadTracker, final LevelLoadingScreen.Reason reason) {
      super(GameNarrator.NO_TITLE);
      this.loadTracker = loadTracker;
      this.reason = reason;
   }

   public void update(final LevelLoadTracker loadTracker, final LevelLoadingScreen.Reason reason) {
      this.loadTracker = loadTracker;
      this.reason = reason;
   }

   @Override
   public boolean shouldCloseOnEsc() {
      return false;
   }

   @Override
   protected boolean shouldNarrateNavigation() {
      return false;
   }

   @Override
   protected void updateNarratedWidget(final NarrationElementOutput output) {
      if (this.loadTracker.hasProgress()) {
         output.add(NarratedElementType.TITLE, Component.translatable("loading.progress", Mth.floor(this.loadTracker.serverProgress() * 100.0F)));
      }
   }

   @Override
   public void tick() {
      super.tick();
      this.smoothedProgress = this.smoothedProgress + (this.loadTracker.serverProgress() - this.smoothedProgress) * 0.2F;
      if (this.loadTracker.isLevelReady()) {
		 net.lax1dude.eaglercraft.v1_8.sp.SingleplayerServerController26.terrainReady();
		 net.lax1dude.eaglercraft.v1_8.mesh.MeshWorkerRuntime.releaseRemainingWorkers();
		 net.lax1dude.eaglercraft.v1_8.internal.PlatformBootSignal.terrainReady();
         this.onClose();
      }
   }

   @Override
   public void extractRenderState(final GuiGraphicsExtractor graphics) {
      super.extractRenderState(graphics);
      long current = Util.getMillis();
      if (current - this.lastNarration > 2000L) {
         this.lastNarration = current;
         this.triggerImmediateNarration(true);
      }

      // VBV_LOADING_THEME: the monochrome Mojang loading screen instead of the chunk map,
      // "Downloading terrain" line and thin green bar. The percentage sits above the bar.
      com.melonman106.vbvclient.VBVLoadingTheme.shell(graphics, this.width, this.height,
         this.loadTracker.hasProgress() ? this.smoothedProgress : -1.0F);
   }

   private void drawProgressBar(final GuiGraphicsExtractor graphics, final int left, final int top, final int width, final int height, final float progress) {
      graphics.fill(left, top, left + width, top + height, -16777216);
      graphics.fill(left, top, left + Math.round(progress * width), top + height, -16711936);
   }

   public static void extractChunksForRendering(
      final GuiGraphicsExtractor graphics,
      final int xCenter,
      final int yCenter,
      final int size,
      final int margin,
      final ChunkLoadStatusView statusView,
      final boolean showCenter
   ) {
      int width = size + margin;
      int diameter = statusView.radius() * 2 + 1;
      int totalWidth = diameter * width - margin;
      int xStart = xCenter - totalWidth / 2;
      int yStart = yCenter - totalWidth / 2;
      if (showCenter) {
         int centerWidth = width / 2 + 1;
         graphics.fill(xCenter - centerWidth, yCenter - centerWidth, xCenter + centerWidth, yCenter + centerWidth, -65536);
      }

      for (int x = 0; x < diameter; x++) {
         for (int z = 0; z < diameter; z++) {
            ChunkStatus status = statusView.get(x, z);
            int xCellStart = xStart + x * width;
            int yCellStart = yStart + z * width;
            // Eagler: bypass the O(n^2) GuiRenderState intersection layering — these grid
            // cells are opaque and non-overlapping. The default fill() path made this screen
            // dominate the frame on the web runtime and starve the integrated server so world
            // gen stalled at "Selecting global world spawn".
            graphics.fillToCurrentLayer(xCellStart, yCellStart, xCellStart + size, yCellStart + size, ARGB.opaque(COLORS.getInt(status)));
         }
      }
   }

   @Override
   public void extractBackground(final GuiGraphicsExtractor graphics) {
      switch (this.reason) {
         case NETHER_PORTAL:
            graphics.blitSprite(GuiPipeline.OPAQUE_TEXTURED_BACKGROUND, this.getNetherPortalSprite(), 0, 0, graphics.guiWidth(), graphics.guiHeight());
            break;
         case END_PORTAL:
            TextureManager textureManager = Minecraft.getInstance().getTextureManager();
            TextureHandle skyTexture = textureManager.getTexture(AbstractEndPortalRenderer.END_SKY_LOCATION);
            TextureHandle portalTexture = textureManager.getTexture(AbstractEndPortalRenderer.END_PORTAL_LOCATION);
            TextureSetup textureSetup = TextureSetup.doubleTexture(
               skyTexture.textureView(), skyTexture.sampler(), portalTexture.textureView(), portalTexture.sampler()
            );
            graphics.fill(GuiPipeline.END_PORTAL, textureSetup, 0, 0, this.width, this.height);
            break;
         case OTHER:
            this.extractPanorama(graphics);
            this.extractBlurredBackground(graphics);
            this.extractMenuBackground(graphics);
      }
   }

   private TextureAtlasSprite getNetherPortalSprite() {
      if (this.cachedNetherPortalSprite != null) {
         return this.cachedNetherPortalSprite;
      }

      this.cachedNetherPortalSprite = this.minecraft
         .getModelManager()
         .getBlockStateModelSet()
         .getParticleMaterial(Blocks.NETHER_PORTAL.defaultBlockState())
         .sprite();
      return this.cachedNetherPortalSprite;
   }

   @Override
   public void onClose() {
      this.minecraft.getNarrator().saySystemNow(READY_TO_PLAY_TEXT);
      super.onClose();
   }

   @Override
   public boolean isPauseScreen() {
      return false;
   }

   public enum Reason {
      NETHER_PORTAL,
      END_PORTAL,
      OTHER;
   }
}

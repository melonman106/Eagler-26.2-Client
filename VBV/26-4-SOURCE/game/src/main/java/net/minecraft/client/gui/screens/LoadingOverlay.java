package net.minecraft.client.gui.screens;

import com.mojang.blaze3d.platform.Window;
import com.mojang.logging.LogUtils;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.VanillaTextureProvider2d;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ReloadInstance;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import org.slf4j.Logger;

public class LoadingOverlay extends Overlay {
   private static final Logger LOGGER = LogUtils.getLogger();
   public static final Identifier MOJANG_STUDIOS_LOGO_LOCATION = Identifier.withDefaultNamespace("textures/gui/title/mojangstudios.png");
   private static final int LOGO_BACKGROUND_COLOR = com.melonman106.vbvclient.VBVBootScreen.BACKGROUND; // VBV_BOOT_SCREEN
   private static final int LOGO_BACKGROUND_COLOR_DARK = com.melonman106.vbvclient.VBVBootScreen.BACKGROUND;
   private static final IntSupplier BRAND_BACKGROUND = () -> Minecraft.getInstance().options.darkMojangStudiosBackground().get()
      ? LOGO_BACKGROUND_COLOR_DARK
      : LOGO_BACKGROUND_COLOR;
   private static final int LOGO_SCALE = 240;
   private static final float LOGO_QUARTER_FLOAT = 60.0F;
   private static final int LOGO_QUARTER = 60;
   private static final int LOGO_HALF = 120;
   private static final float LOGO_OVERLAP = 0.0625F;
   private static final float PROGRESS_RETENTION_PER_TICK = 0.85F;
   public static final long FADE_OUT_TIME = 1000L;
   public static final long FADE_IN_TIME = 500L;
   private final Minecraft minecraft;
   private final ReloadInstance reload;
   private final Consumer<Optional<Throwable>> onFinish;
   private final boolean fadeIn;
   private float currentProgress;
   private long fadeOutStart = -1L;
   private long fadeInStart = -1L;

   public LoadingOverlay(final Minecraft minecraft, final ReloadInstance reload, final Consumer<Optional<Throwable>> onFinish, final boolean fadeIn) {
      this.minecraft = minecraft;
      this.reload = reload;
      this.onFinish = onFinish;
      // VBV_BOOT_HOOK: reload-started
      com.melonman106.vbvclient.VBVBoot.reloadStarted();
      this.fadeIn = fadeIn;
   }

   public static void registerTextures(final TextureManager textureManager) {
      textureManager.registerProvider(MOJANG_STUDIOS_LOGO_LOCATION, new VanillaTextureProvider2d());
   }

   private static int replaceAlpha(final int color, final int alpha) {
      return color & 16777215 | alpha << 24;
   }

   @Override
   public void update(final DeltaTracker deltaTracker) {
      if (this.fadeIn && this.fadeInStart == -1L) {
         this.fadeInStart = Util.getMillis();
      }

      float progressDelta = 1.0F - (float)Math.pow(0.85F, deltaTracker.getRealtimeDeltaTicks());
      this.currentProgress = Math.clamp(Mth.lerp(progressDelta, this.currentProgress, this.reload.getActualProgress()), 0.0F, 1.0F);
      if (this.fadeOutAnim() >= 2.0F) {
         this.minecraft.gui.setOverlay(null);
      }
   }

   private float fadeOutAnim() {
      return this.fadeOutStart > -1L ? (float)(Util.getMillis() - this.fadeOutStart) / 1000.0F : -1.0F;
   }

   private float fadeInAnim() {
      return this.fadeInStart > -1L ? (float)(Util.getMillis() - this.fadeInStart) / 500.0F : -1.0F;
   }

   @Override
   public void extractRenderState(final GuiGraphicsExtractor graphics) {
      int width = graphics.guiWidth();
      int height = graphics.guiHeight();
      float fadeOutAnim = this.fadeOutAnim();
      float fadeInAnim = this.fadeInAnim();
      float logoAlpha;
      if (fadeOutAnim >= 1.0F) {
         Screen screen = this.minecraft.gui.screen();
         if (screen != null) {
            graphics.extractWithoutMouse(() -> screen.extractRenderStateWithTooltipAndSubtitles(graphics));
         } else {
            this.minecraft.gui.hud.extractDeferredSubtitles();
         }

         int alpha = Mth.ceil((1.0F - Math.clamp(fadeOutAnim - 1.0F, 0.0F, 1.0F)) * 255.0F);
         graphics.nextStratum();
         graphics.fill(0, 0, width, height, replaceAlpha(BRAND_BACKGROUND.getAsInt(), alpha));
         logoAlpha = 1.0F - Math.clamp(fadeOutAnim - 1.0F, 0.0F, 1.0F);
      } else if (this.fadeIn) {
         if (this.minecraft.gui.screen() != null && fadeInAnim < 1.0F) {
            this.minecraft.gui.screen().extractRenderStateWithTooltipAndSubtitles(graphics);
         } else {
            this.minecraft.gui.hud.extractDeferredSubtitles();
         }

         int alpha = Mth.ceil(Math.clamp(fadeInAnim, 0.15, 1.0) * 255.0);
         graphics.nextStratum();
         graphics.fill(0, 0, width, height, replaceAlpha(BRAND_BACKGROUND.getAsInt(), alpha));
         logoAlpha = Math.clamp(fadeInAnim, 0.0F, 1.0F);
      } else {
         ARGB.setVector4fFromARGB32(this.minecraft.gameRenderer.gameRenderState().guiRenderState.clearColorOverride, BRAND_BACKGROUND.getAsInt());
         logoAlpha = 1.0F;
      }

      // VBV_BOOT_SCREEN: monochrome Mojang-style boot screen from VBVBootScreen.
      float actualProgress = this.reload.getActualProgress();
      this.currentProgress = Math.clamp(this.currentProgress * 0.95F + actualProgress * 0.050000012F, 0.0F, 1.0F);
      com.melonman106.vbvclient.VBVBootScreen.render(graphics, width, height, this.currentProgress, logoAlpha,
         Math.clamp(fadeOutAnim, 0.0F, 1.0F), this.reload.isDone());
}

   @Override
   public void tick() {
      if (this.fadeOutStart == -1L && this.reload.isDone() && this.isReadyToFadeOut()) {
         try {
            // VBV_BOOT_HOOK: reload-finished
            com.melonman106.vbvclient.VBVBoot.reloadFinished();
            this.reload.checkExceptions();
            this.onFinish.accept(Optional.empty());
         } catch (Throwable t) {
            this.onFinish.accept(Optional.of(t));
         }

         this.fadeOutStart = Util.getMillis();
         if (this.minecraft.gui.screen() != null) {
            Window window = this.minecraft.getWindow();
            this.minecraft.gui.screen().init(window.getGuiScaledWidth(), window.getGuiScaledHeight());
         }
      }
   }

   private boolean isReadyToFadeOut() {
      return !this.fadeIn || this.fadeInStart > -1L && Util.getMillis() - this.fadeInStart >= 1000L;
   }

   private void extractProgressBar(final GuiGraphicsExtractor graphics, final int x0, final int y0, final int x1, final int y1, final float fade) {
      int width = Mth.ceil((x1 - x0 - 2) * this.currentProgress);
      int alpha = Math.round(fade * 255.0F);
      int white = ARGB.color(alpha, 255, 255, 255);
      graphics.fill(x0 + 2, y0 + 2, x0 + width, y1 - 2, white);
      graphics.fill(x0 + 1, y0, x1 - 1, y0 + 1, white);
      graphics.fill(x0 + 1, y1, x1 - 1, y1 - 1, white);
      graphics.fill(x0, y0, x0 + 1, y1, white);
      graphics.fill(x1, y0, x1 - 1, y1, white);
   }
}

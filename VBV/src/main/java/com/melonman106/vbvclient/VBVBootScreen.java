package com.melonman106.vbvclient;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Boot loading screen: the monochrome Mojang Studios screen shown by {@code LoadingOverlay} while
 * the resources reload at start-up.
 *
 * <p>It uses the classic black-and-white Mojang loading layout: a pure black backdrop, the white
 * Mojang Studios wordmark centred on the screen, a percentage readout above the bar and a thin
 * white frame with a white progress fill near the bottom. No tips, stage labels or edition text are
 * drawn. The world-loading screens ({@link VBVLoadingTheme}) use the same drawing code.</p>
 *
 * {@code patch/apply_dungeons_home.py} hooks {@link #render} into {@code LoadingOverlay} and points
 * the overlay's background colour at {@link #BACKGROUND}. The web boot page installed by
 * {@code patch/patch_boot_splash.py} draws the same layout with the same logo artwork.
 */
public final class VBVBootScreen {
    /** Pure black backdrop (replaces Mojang red and the old VBV backdrop). */
    public static final int BACKGROUND = 0xFF000000;

    /** Vanilla logo atlas; {@code LoadingOverlay} registers it with mipmaps before this screen draws. */
    private static final Identifier LOGO = Identifier.withDefaultNamespace("textures/gui/title/mojangstudios.png");
    /** Half the height of the white progress-bar frame, in GUI pixels. */
    private static final int BAR_HALF = 4;

    private VBVBootScreen() {}

    /** Y of the centre of the white progress bar. */
    static int barY(int height) {
        return (int) (height * 0.8325F);
    }

    /** Y of the percentage text drawn above the progress bar. */
    private static int percentY(int height) {
        return barY(height) - 17;
    }

    /** Bottom edge of the wordmark, so other loading widgets stay clear of the logo. */
    static int logoBottom(int width, int height) {
        double logoHeight = Math.min(width * 0.75D, height) * 0.25D;
        int halfHeight = (int) (logoHeight * 0.5D);
        return height / 2 + (int) logoHeight - halfHeight;
    }

    /**
     * Draws one frame: the white wordmark, the percentage above the bar and the white bar.
     *
     * @param progress   smoothed reload progress, 0..1
     * @param logoAlpha  0..1, visibility of the logo and bar while the overlay fades in
     * @param fadeOut    0..1, how far the hand-over to the menu has gone (hides the bar at 1)
     * @param reloadDone true once every resource step has finished (kept for the caller)
     */
    public static void render(GuiGraphicsExtractor graphics, int width, int height, float progress,
                              float logoAlpha, float fadeOut, boolean reloadDone) {
        float visible = clamp01(logoAlpha);
        if (visible <= 0.0F) {
            return;
        }
        int centerX = width / 2;
        int logoY = height / 2;
        double logoHeight = Math.min(width * 0.75D, height) * 0.25D;
        int halfHeight = (int) (logoHeight * 0.5D);
        int halfWidth = (int) (logoHeight * 2.0D);

        // The vanilla atlas holds the wordmark in two halves: the top half is the left half of the
        // logo and the bottom half is the right half. Both blits are tinted white and fade together.
        int white = fade(0xFFFFFFFF, visible);
        graphics.blit(RenderPipelines.MOJANG_LOGO, LOGO, centerX - halfWidth, logoY - halfHeight,
            -0.0625F, 0.0F, halfWidth, (int) logoHeight, 120, 60, 120, 120, white);
        graphics.blit(RenderPipelines.MOJANG_LOGO, LOGO, centerX, logoY - halfHeight,
            0.0625F, 60.0F, halfWidth, (int) logoHeight, 120, 60, 120, 120, white);

        // White frame with a white fill, near the bottom edge like the reference loading screen.
        float barVisible = visible * (1.0F - clamp01(fadeOut));
        if (barVisible <= 0.0F) {
            return;
        }
        int barWhite = fade(0xFFFFFFFF, barVisible);
        int barY = barY(height);
        int x0 = centerX - halfWidth;
        int x1 = centerX + halfWidth;
        int y0 = barY - BAR_HALF;
        int y1 = barY + BAR_HALF;
        int inner = x1 - x0 - 4;
        float shown = clamp01(progress);
        int filled = Math.min(inner, Math.max(0, (int) Math.ceil(inner * shown)));
        if (filled > 0) {
            graphics.fill(x0 + 2, y0 + 2, x0 + 2 + filled, y1 - 2, barWhite);
        }
        graphics.fill(x0 + 1, y0, x1 - 1, y0 + 1, barWhite);
        graphics.fill(x0 + 1, y1 - 1, x1 - 1, y1, barWhite);
        graphics.fill(x0, y0, x0 + 1, y1, barWhite);
        graphics.fill(x1 - 1, y0, x1, y1, barWhite);

        // Percentage readout just above the bar, so the wait shows exact progress (1, 12, 54, ...).
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.font != null) {
            int percent = Math.max(0, Math.min(100, Math.round(shown * 100.0F)));
            graphics.centeredText(minecraft.font, Component.literal(percent + "%"), centerX,
                percentY(height), barWhite);
        }
    }

    private static float clamp01(float v) {
        return v < 0.0F ? 0.0F : Math.min(1.0F, v);
    }

    /** Multiplies the alpha of an ARGB colour by {@code amount}. */
    private static int fade(int argb, float amount) {
        int a = (int) (((argb >>> 24) & 0xFF) * clamp01(amount) + 0.5F);
        return (a << 24) | (argb & 0xFFFFFF);
    }
}

package com.melonman106.vbvclient;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * The monochrome Mojang Studios loading look for the screens shown while a world or the
 * integrated server starts up.
 *
 * <p>Both {@code EaglerIntegratedServerBusyScreen} and {@code LevelLoadingScreen} draw the same
 * black-and-white screen as {@link VBVBootScreen}: a pure black backdrop, the white Mojang Studios
 * wordmark in the centre, the percentage above the bar and a white outlined bar near the bottom.
 * The old VBV wordmark, accent glow, segmented bar and chunk map are gone.</p>
 *
 * <p>The progress value is eased toward the reported value before it is drawn, so when a stage
 * only reports coarse steps the bar and the percentage still count through the numbers in between
 * (1, 12, 54, ...) instead of jumping from 20 to 40. The easing is time based, so it looks the same
 * at any frame rate.</p>
 */
public final class VBVLoadingTheme {
    /** Same black backdrop as the boot screen, so the hand-off between them is seamless. */
    public static final int BACKGROUND = VBVBootScreen.BACKGROUND;

    /** Smallest progress change per millisecond, about 50 % per second at most. */
    private static final float MIN_STEP_PER_MS = 0.0005F;
    /** Time constant of the easing toward the reported progress. */
    private static final float EASE_MS = 120.0F;

    private static float shownProgress = -1.0F;
    private static long shownAt = 0L;

    private VBVLoadingTheme() {}

    /** Y of the status line on the busy screen, just above the percentage. */
    public static int statusY(int height) {
        return VBVBootScreen.barY(height) - 29;
    }

    /** Y of the elapsed-time line on the busy screen, between the wordmark and the status line. */
    public static int elapsedY(int width, int height) {
        int wanted = Math.max(VBVBootScreen.logoBottom(width, height), VBVBootScreen.barY(height) - 42);
        return Math.max(0, Math.min(wanted, statusY(height) - 11));
    }

    /** Y of the Cancel button on the busy screen, below the bar. */
    public static int buttonY(int height) {
        return Math.max(0, Math.min(height - 22, VBVBootScreen.barY(height) + 12));
    }

    /**
     * Draws the monochrome loading screen: black backdrop, white wordmark, white bar and the
     * percentage above the bar.
     *
     * @param progress 0..1, or a negative value when the game has not reported a percentage yet
     *                 (the screen then shows an empty bar with 0%)
     */
    public static void shell(GuiGraphicsExtractor graphics, int width, int height, float progress) {
        graphics.fill(0, 0, width, height, BACKGROUND);
        float shown;
        if (progress >= 0.0F) {
            shown = smooth(progress);
        } else {
            resetSmooth();
            shown = 0.0F;
        }
        VBVBootScreen.render(graphics, width, height, shown, 1.0F, 0.0F, false);
    }

    /** Clears the remembered progress so the next loading screen counts up from 0% again. */
    public static void resetSmooth() {
        shownProgress = -1.0F;
        shownAt = 0L;
    }

    /**
     * Eases the shown progress toward the reported value. A reset to a lower value (a new stage)
     * or a gap in calls snaps to the new value; every other change passes through the values in
     * between so the percentage does not only jump in coarse steps.
     */
    public static float smooth(float target) {
        long now = System.currentTimeMillis();
        if (target < 0.0F) {
            resetSmooth();
            return 0.0F;
        }
        float t = Math.max(0.0F, Math.min(1.0F, target));
        if (shownProgress < 0.0F) {
            // Start from 0%, so even the first reported value counts up through the values between.
            shownProgress = 0.0F;
            shownAt = now;
        }
        if (now - shownAt > 1500L || t < shownProgress - 0.02F) {
            shownProgress = t;
            shownAt = now;
            return shownProgress;
        }
        long dt = Math.max(1L, Math.min(250L, now - shownAt));
        shownAt = now;
        if (shownProgress < t) {
            float gap = t - shownProgress;
            float step = Math.max(dt * MIN_STEP_PER_MS, gap * Math.min(1.0F, dt / EASE_MS));
            shownProgress = Math.min(t, shownProgress + Math.max(0.002F, step));
        }
        return shownProgress;
    }
}

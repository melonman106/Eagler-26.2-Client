package com.melonman106.vbvclient;

import java.util.Arrays;

/**
 * Turns the frame times the FPS meter records into a display rate, a 60 FPS goal and a verdict.
 *
 * <p>The browser draws on the display's refresh, so the fastest frames a session has seen say what the screen can show:
 * about 16.7 ms is a 60 Hz panel, 8.3 ms a 120 Hz one. That measured rate is reported so a player can see the ceiling,
 * but the goal stays <b>60 FPS</b>: it is the profile this client targets, and aiming at 120 would make a 144 Hz screen
 * treat a perfectly good 90 FPS session as a failure and walk the render distance down. A screen slower than 60 is
 * reported as missing the goal rather than quietly lowering it.</p>
 *
 * <p>No game classes are used, so a plain-JVM test can feed it frame times.</p>
 */
public final class VBVFrameBudget {
    /** The frame rate the client aims at; the measured display rate is reported separately. */
    public static final int GOAL_FPS = 60;
    /** The slowest display rate worth measuring; anything lower is reported as 60 anyway. */
    public static final int MIN_DISPLAY = 60;
    /** Refresh rates worth snapping to. */
    private static final int[] RATES = {60, 75, 90, 120, 144, 165, 240};

    public enum Verdict { SMOOTH, MARGINAL, POOR }

    /**
     * @param displayFps the measured display rate from the fastest frames, at least {@link #MIN_DISPLAY}
     * @param goalFps    the frame rate the verdict is measured against, always {@link #GOAL_FPS}
     * @param p50Ms      median frame time of the sample
     * @param p95Ms      95th percentile: what a hitch costs, not just the average
     * @param fps        frames per second over the whole sample
     * @param verdict    how the sample compares with the goal
     * @param advice     one sentence for the player, or "" when nothing needs doing
     */
    public record Summary(int displayFps, int goalFps, int p50Ms, int p95Ms, int fps, Verdict verdict, String advice) {
        public boolean hittingTarget() {
            return verdict == Verdict.SMOOTH;
        }
    }

    private VBVFrameBudget() {}

    /**
     * The display rate from a ring of frame times, or {@link #MIN_DISPLAY} until there are enough frames.
     *
     * <p>The fastest tenth is used rather than the single fastest frame, so one accidentally short interval cannot
     * claim a 240 Hz screen. Only rates at or above 60 are considered: a slow machine must not lower the rate the
     * screen is credited with either.</p>
     */
    public static int displayFps(float[] ring, int head, int count) {
        if (ring == null || count < 20) return MIN_DISPLAY;
        int sample = Math.max(3, count / 10);
        float[] fastest = new float[sample];
        int found = 0;
        for (int i = 0; i < count && found < sample; i++) {
            float ms = ring[((head - 1 - i) % ring.length + ring.length) % ring.length];
            if (ms > 0.0F && Float.isFinite(ms)) fastest[found++] = ms;
        }
        if (found < 3) return MIN_DISPLAY;
        Arrays.sort(fastest, 0, found);
        float median = fastest[found / 2];
        int display = MIN_DISPLAY;
        for (int rate : RATES) {
            double gap = 1000.0 / rate;
            // 12% covers timer noise without jumping a 90 Hz panel to 120 because of one fast frame.
            if (median <= gap * 1.12) display = Math.max(display, rate);
        }
        return display;
    }

    /** Percentiles and a verdict against the 60 FPS goal for the frames recorded in a ring. */
    public static Summary of(float[] ring, int head, int count) {
        int display = displayFps(ring, head, count);
        if (ring == null || count == 0) {
            return new Summary(display, GOAL_FPS, 0, 0, 0, Verdict.POOR, "No frames recorded yet.");
        }
        float[] times = new float[count];
        int found = 0;
        float total = 0.0F;
        for (int i = 0; i < count; i++) {
            float ms = ring[((head - 1 - i) % ring.length + ring.length) % ring.length];
            if (ms > 0.0F && Float.isFinite(ms)) {
                times[found++] = ms;
                total += ms;
            }
        }
        if (found == 0) return new Summary(display, GOAL_FPS, 0, 0, 0, Verdict.POOR, "No frames recorded yet.");
        Arrays.sort(times, 0, found);
        float median = times[found / 2];
        float p95 = times[Math.min(found - 1, (int) (found * 0.95F))];
        int fps = Math.round(found * 1000.0F / total);
        float budget = 1000.0F / GOAL_FPS;
        Verdict verdict = p95 <= budget * 1.08F ? Verdict.SMOOTH : (p95 <= budget * 1.5F ? Verdict.MARGINAL : Verdict.POOR);
        return new Summary(display, GOAL_FPS, Math.round(median), Math.round(p95), fps, verdict,
            advice(verdict, fps, p95, budget));
    }

    private static String advice(Verdict verdict, int fps, float p95, float budget) {
        if (fps < 15) {
            return "Below 15 FPS: the low-end profile is the only thing left that helps much.";
        }
        if (verdict == Verdict.SMOOTH) {
            return fps >= GOAL_FPS ? "" : "Close to the 60 FPS goal; a shorter render distance would clear the last gap.";
        }
        if (verdict == Verdict.MARGINAL) {
            return "Mostly fine with occasional hitches (" + Math.round(p95) + " ms frames): LOD off or one chunk less is usually enough.";
        }
        return "Cannot hold 60 FPS (" + Math.round(p95) + " ms at the 95th percentile, budget "
            + Math.round(budget) + " ms): lower the render distance first, then turn LOD off.";
    }
}

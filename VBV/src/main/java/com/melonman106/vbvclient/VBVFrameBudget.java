package com.melonman106.vbvclient;

import java.util.Arrays;

/**
 * Turns the frame times the FPS meter records into a target and a verdict.
 *
 * <p>The browser draws on the display's refresh, so the fastest frames a session has seen say what the screen can show:
 * about 16.7 ms is a 60 Hz panel, 8.3 ms a 120 Hz one. That measured rate becomes the target, never below 60 FPS, so a
 * slow moment cannot quietly turn "hit 60" into "hit 30". A machine whose fastest frame is 33 ms therefore still aims
 * at 60 and is reported as missing it, which is the honest answer.</p>
 *
 * <p>No game classes are used, so a plain-JVM test can feed it frame times.</p>
 */
public final class VBVFrameBudget {
    /** The slowest target; a 30 Hz panel is rare and 60 is the number players ask for. */
    public static final int MIN_TARGET = 60;
    /** Refresh rates worth snapping to. */
    private static final int[] RATES = {60, 75, 90, 120, 144, 165, 240};

    public enum Verdict { SMOOTH, MARGINAL, POOR }

    /**
     * @param targetFps the measured display rate, at least {@link #MIN_TARGET}
     * @param p50Ms     median frame time of the sample
     * @param p95Ms     95th percentile: what a hitch costs, not just the average
     * @param fps       frames per second over the whole sample
     * @param verdict   how the sample compares with the target
     * @param advice    one sentence for the player, or "" when nothing needs doing
     */
    public record Summary(int targetFps, int p50Ms, int p95Ms, int fps, Verdict verdict, String advice) {
        public boolean hittingTarget() {
            return verdict == Verdict.SMOOTH;
        }
    }

    private VBVFrameBudget() {}

    /**
     * The target from a ring of frame times, or {@link #MIN_TARGET} until there are enough frames.
     *
     * <p>The fastest tenth is used rather than the single fastest frame, so one accidentally short interval cannot
     * claim a 240 Hz screen. Only rates at or above 60 are considered: a slow machine must not lower its own goal.</p>
     */
    public static int targetFps(float[] ring, int head, int count) {
        if (ring == null || count < 20) return MIN_TARGET;
        int sample = Math.max(3, count / 10);
        float[] fastest = new float[sample];
        int found = 0;
        for (int i = 0; i < count && found < sample; i++) {
            float ms = ring[((head - 1 - i) % ring.length + ring.length) % ring.length];
            if (ms > 0.0F && Float.isFinite(ms)) fastest[found++] = ms;
        }
        if (found < 3) return MIN_TARGET;
        Arrays.sort(fastest, 0, found);
        float median = fastest[found / 2];
        int target = MIN_TARGET;
        for (int rate : RATES) {
            double gap = 1000.0 / rate;
            // 12% covers timer noise without jumping a 90 Hz panel to 120 because of one fast frame.
            if (median <= gap * 1.12) target = Math.max(target, rate);
        }
        return target;
    }

    /** Percentiles and a verdict for the frames recorded in a ring. */
    public static Summary of(float[] ring, int head, int count) {
        int target = targetFps(ring, head, count);
        if (ring == null || count == 0) return new Summary(target, 0, 0, 0, Verdict.POOR, "No frames recorded yet.");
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
        if (found == 0) return new Summary(target, 0, 0, 0, Verdict.POOR, "No frames recorded yet.");
        Arrays.sort(times, 0, found);
        float median = times[found / 2];
        float p95 = times[Math.min(found - 1, (int) (found * 0.95F))];
        int fps = Math.round(found * 1000.0F / total);
        float budget = 1000.0F / target;
        Verdict verdict = p95 <= budget * 1.08F ? Verdict.SMOOTH : (p95 <= budget * 1.5F ? Verdict.MARGINAL : Verdict.POOR);
        return new Summary(target, Math.round(median), Math.round(p95), fps, verdict, advice(verdict, fps, target, p95, budget));
    }

    private static String advice(Verdict verdict, int fps, int target, float p95, float budget) {
        if (fps < 15) {
            return "Below 15 FPS: the low-end profile is the only thing left that helps much.";
        }
        if (verdict == Verdict.SMOOTH) {
            return fps >= target ? "" : "Close to the target; a shorter render distance would clear the last gap.";
        }
        if (verdict == Verdict.MARGINAL) {
            return "Mostly fine with occasional hitches (" + Math.round(p95) + " ms frames): LOD off or one chunk less is usually enough.";
        }
        return "Cannot hold " + target + " FPS (" + Math.round(p95) + " ms at the 95th percentile, budget "
            + Math.round(budget) + " ms): lower the render distance first, then turn LOD off.";
    }
}

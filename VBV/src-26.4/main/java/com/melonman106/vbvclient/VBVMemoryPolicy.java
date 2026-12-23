package com.melonman106.vbvclient;

/**
 * The heap-pressure decision, kept free of game classes so a plain-JVM test can check it.
 *
 * <p>The watchdog used to be able to shed only the far-terrain LOD cache. On a low-end
 * Chromebook the first-run profile already turns LOD off, so the watchdog reached its
 * "nothing can be freed" branch and did nothing at exactly the moment the tab was about to
 * die. This policy separates "under pressure" from "critical" and says when the emergency
 * trim (optional features and render distance) has to run instead of an LOD shed.</p>
 */
public final class VBVMemoryPolicy {
    /** Fraction of the heap cap that counts as pressure. A 2 GB tab reaches this at ~1.55 GB. */
    public static final float PRESSURE = 0.78F;
    /** A nearly full tab: optional features and render distance have to give way now. */
    public static final float CRITICAL_PRESSURE = 0.90F;
    /** Also shed when this little heap is left, even if the fraction still looks healthy. */
    public static final long MIN_HEADROOM_MB = 256L;
    /** Below this headroom the tab can die before the next two-second check. */
    public static final long CRITICAL_HEADROOM_MB = 128L;
    /** The smallest render distance the client uses; the engine's FAST preset starts at 4. */
    public static final int MIN_RENDER_DISTANCE = 2;
    /**
     * The most heap the watchdog plans for, even when the browser reports a larger V8 limit.
     * Chromium can kill the whole renderer before that limit: compiled Wasm code space and the
     * integrated-server worker's heap are outside {@code performance.memory} but inside the tab.
     */
    public static final long TAB_BUDGET_MB = 2048L;
    /** Kept aside while singleplayer runs, because the server worker's heap is never reported. */
    public static final long SERVER_WORKER_RESERVE_MB = 384L;
    /** The smallest budget the policy will use, so a tiny report still leaves a usable number. */
    public static final long MIN_BUDGET_MB = 256L;

    private VBVMemoryPolicy() {}

    /** True when the heap figure is usable (a positive pressure and a reported cap). */
    public static boolean heapKnown(float pressure, boolean reported) {
        return reported && pressure >= 0.0F && !Float.isNaN(pressure);
    }

    /** True when some optional work should be dropped before the tab reaches the cap. */
    public static boolean underPressure(float pressure, long freeMb, boolean reported) {
        if (!heapKnown(pressure, reported)) return false;
        return pressure >= PRESSURE || (freeMb >= 0L && freeMb < MIN_HEADROOM_MB);
    }

    /** True when even the optional caches are not enough and the view itself must shrink. */
    public static boolean critical(float pressure, long freeMb, boolean reported) {
        if (!heapKnown(pressure, reported)) return false;
        return pressure >= CRITICAL_PRESSURE || (freeMb >= 0L && freeMb < CRITICAL_HEADROOM_MB);
    }

    /**
     * The usable heap budget in MB after the browser's own cap and the worker reserve.
     *
     * @param reportedMb       the browser's heap limit in MB, or 0 when it reports none
     * @param integratedServer true while the integrated server (and its worker) is running
     * @return the budget in MB, or 0 when no cap was reported
     */
    public static long effectiveLimitMb(long reportedMb, boolean integratedServer) {
        if (reportedMb <= 0L) return 0L;
        long budget = Math.min(reportedMb, TAB_BUDGET_MB);
        if (integratedServer) budget -= SERVER_WORKER_RESERVE_MB;
        budget = Math.max(MIN_BUDGET_MB, budget);
        return Math.min(reportedMb, budget);
    }

    /**
     * The render distance after one emergency step.
     *
     * @param distance the current render distance
     * @param level    how many emergency trims have already run; later ones cut two chunks
     */
    public static int reducedDistance(int distance, int level) {
        int step = level <= 1 ? 1 : 2;
        return Math.max(MIN_RENDER_DISTANCE, distance - step);
    }
}

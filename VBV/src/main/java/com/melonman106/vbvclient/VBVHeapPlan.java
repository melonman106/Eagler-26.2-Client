package com.melonman106.vbvclient;

/**
 * Estimates whether a render distance fits in the browser's heap, and says what to change when it does not.
 *
 * <p>The numbers are deliberately simple and documented, because a browser tab has no per-allocation report:
 * a fixed client and texture cost, a cost per loaded chunk column, a cost per remembered far-terrain LOD chunk, and a
 * mipmap factor on the atlas. They are close enough to tell "20 chunks in 2 GB is comfortable" from "20 chunks in
 * 512 MB is not", which is the decision a player actually makes; they are not a profiler. Every figure is an estimate
 * and the advice always says so.</p>
 *
 * <p>No game classes are used, so a plain-JVM test can check the arithmetic and the ordering.</p>
 */
public final class VBVHeapPlan {
    /** Client code, the block/item models, fonts and the small caches. */
    public static final int BASE_MB = 180;
    /** The block and item texture atlases at mipmap level 0. */
    public static final int ATLAS_MB = 8;
    /** Per chunk column (16x16): chunk data, section meshes and block entities. */
    public static final double CHUNK_MB = 0.10D;
    /** Per remembered far-terrain LOD chunk; these are small height/colour arrays. */
    public static final double LOD_CHUNK_MB = 0.012D;
    /** Share of the heap kept free for a new texture, a save write or a garbage-collection spike. */
    public static final double RESERVE = 0.18D;
    /** Below this the advice is "turn everything optional off", not "lower it a little". */
    public static final int CRITICAL_MB = 384;

    /** The estimate for one configuration, in whole megabytes. */
    public record Estimate(int heapMb, int renderDistance, int mipmaps, int lodChunks, int usedMb, int freeMb,
                           boolean fits, int suggestedDistance, String advice) {}

    private VBVHeapPlan() {}

    /** Estimated heap use, in MB, for a configuration. */
    public static int estimateMb(int renderDistance, int mipmaps, int lodChunks) {
        int distance = Math.max(2, Math.min(32, renderDistance));
        int mips = Math.max(0, Math.min(4, mipmaps));
        int lod = Math.max(0, lodChunks);
        int columns = (2 * distance + 1) * (2 * distance + 1);
        double atlas = ATLAS_MB * (1.0D + 0.33D * mips);
        return (int) Math.round(BASE_MB + atlas + columns * CHUNK_MB + lod * LOD_CHUNK_MB);
    }

    /** The largest render distance whose estimate plus the reserve fits in {@code heapMb}. */
    public static int maxRenderDistance(int heapMb, int mipmaps, int lodChunks) {
        int best = 2;
        for (int distance = 2; distance <= 32; distance++) {
            if (estimateMb(distance, mipmaps, lodChunks) <= budget(heapMb)) best = distance;
            else break;
        }
        return best;
    }

    /**
     * The plan for what is running now.
     *
     * @param heapMb       the browser's heap cap, or 0 when it is not reported
     * @param mipmaps      the current mipmap level (0-4)
     * @param lodChunks    how many LOD chunks are remembered now
     */
    public static Estimate plan(int heapMb, int renderDistance, int mipmaps, int lodChunks) {
        int used = estimateMb(renderDistance, mipmaps, lodChunks);
        if (heapMb <= 0) {
            return new Estimate(0, renderDistance, mipmaps, lodChunks, used, 0, true, renderDistance,
                "The browser does not report its heap cap; the estimate cannot be compared with it.");
        }
        int free = heapMb - used;
        int suggested = maxRenderDistance(heapMb, mipmaps, lodChunks);
        boolean fits = used <= budget(heapMb);
        String advice;
        if (fits) {
            int headroom = heapMb - used;
            advice = headroom >= heapMb / 3
                ? "Comfortable: about " + headroom + " MB free at this distance."
                : "This fits, but with only about " + headroom + " MB free; keep an eye on the watchdog.";
        } else if (heapMb < CRITICAL_MB) {
            advice = "A " + heapMb + " MB heap is below what this client needs for a normal view; use 2-4 chunks, "
                + "mipmaps 0 and LOD off, or give the browser a larger tab.";
        } else if (mipmaps > 2) {
            advice = "Lower mipmaps to 2 first (saves the atlas copies), then use about " + suggested
                + " chunks; that is the distance this heap fits with the current mipmaps.";
        } else {
            advice = "Use about " + suggested + " chunks at mipmaps " + mipmaps
                + ", or turn LOD off if it is on; this distance needs roughly " + used + " of " + heapMb + " MB.";
        }
        return new Estimate(heapMb, renderDistance, mipmaps, lodChunks, used, free, fits, suggested, advice);
    }

    /** One line for the performance report, assuming the client's default mipmap level. */
    public static String report(int heapMb, int renderDistance, int lodChunks) {
        return report(heapMb, renderDistance, 4, lodChunks, true);
    }

    /** One line for the performance report with an explicitly known mipmap level. */
    public static String report(int heapMb, int renderDistance, int mipmaps, int lodChunks) {
        return report(heapMb, renderDistance, mipmaps, lodChunks, false);
    }

    private static String report(int heapMb, int renderDistance, int mipmaps, int lodChunks, boolean mipmapsAssumed) {
        Estimate plan = plan(heapMb, renderDistance, mipmaps, lodChunks);
        String mipmapLabel = mipmapsAssumed ? mipmaps + " (default)" : Integer.toString(mipmaps);
        StringBuilder out = new StringBuilder("Heap fit (estimate): ");
        if (heapMb <= 0) {
            out.append("about ").append(plan.usedMb()).append(" MB for ").append(renderDistance)
                .append(" chunks, mipmaps ").append(mipmapLabel).append(", ").append(lodChunks)
                .append(" LOD chunks; the heap cap is not reported by this browser.");
        } else {
            out.append("about ").append(plan.usedMb()).append(" of ").append(heapMb).append(" MB for ")
                .append(renderDistance).append(" chunks, mipmaps ").append(mipmapLabel).append(", ")
                .append(lodChunks).append(" LOD chunks (").append(plan.fits() ? "fits" : "does not fit")
                .append(')');
        }
        out.append('\n').append(plan.advice()).append('\n');
        return out.toString();
    }

    /** What the configuration may use after the reserve. */
    private static int budget(int heapMb) {
        return (int) Math.floor(Math.max(0, heapMb) * (1.0D - RESERVE));
    }
}

package com.melonman106.vbvclient;

import net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted;
import net.minecraft.client.Minecraft;

/**
 * Heap watchdog and heap audit.
 *
 * <p>The client runs from a single HTML page, so the browser caps its heap. When that cap is
 * reached the tab dies without a message and the session is lost, which is the worst failure this
 * client can have on an 8 GB machine.</p>
 *
 * <p>The number that matters is the browser's own limit, not {@code Runtime.maxMemory()}: TeaVM
 * constant-folds that to a meaningless donor value, so the watchdog asks the Eagler runtime for the
 * real figures first ({@code EaglerHosted.webHeapStats}, wired to Chromium's
 * {@code performance.memory}) and only falls back to {@code Runtime} when the browser does not
 * expose them. The reported limit is then reduced to a 2 GB tab budget (and 384 MB less while the
 * integrated server runs), because compiled Wasm code and the server worker's heap are outside the
 * counter but inside the same renderer.</p>
 *
 * <p>While the heap is nearly full the watchdog drops the far half of the remembered LOD terrain:
 * it is the largest cache the client owns and the cheapest one to lose, because it fills back in as
 * the player explores. Nothing is dropped while there is room, and one shed per half minute at
 * most, so it cannot turn into a loop of constant rebuilding. If LOD is already off (the low-end
 * first-run profile turns it off) or the heap is critical, the emergency trim drops the optional
 * pack effects, the world-map terrain cache and a render chunk instead of doing nothing.</p>
 */
public final class VBVMemory {
    private static final long CHECK_MS = 2000L;
    private static final long SHED_COOLDOWN_MS = 30_000L;
    /** A critically full tab can die before the next half-minute check; step it every few seconds. */
    private static final long CRITICAL_COOLDOWN_MS = 5_000L;
    /** Sheds in a row before LOD is dropped altogether; a full tab dies with no message at all. */
    private static final int SHEDS_BEFORE_LOD_OFF = 3;
    /** Fallback trigger when the runtime cannot report a heap cap: this many LOD chunks is a lot. */
    private static final int LOD_CHUNKS_FALLBACK = 45_000;
    private static final long MB = 1024L * 1024L;

    private static boolean enabled = true;
    private static long lastCheckMs;
    private static long lastShedMs;
    private static int usedMb;
    private static int maxMb;
    private static int browserLimitMb;
    private static float pressure = -1.0F;
    private static boolean browserStats;
    private static int sheds;
    /** Emergency trims already run this session; later ones cut the render distance harder. */
    private static int criticalTrims;
    private static long lastTrimMs;
    private static String note = "";

    private VBVMemory() {}

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
        note = "";
    }

    public static void toggle() {
        setEnabled(!enabled);
    }

    /** Heap in use, in MB, from the last check. */
    public static int usedMb() {
        return usedMb;
    }

    /**
     * Heap budget in MB after the 2 GB tab cap and the server-worker reserve, or 0 when the
     * runtime does not report a limit.
     */
    public static int maxMb() {
        return maxMb;
    }

    /** The browser's own heap limit in MB, before the tab cap and the worker reserve. */
    public static int browserLimitMb() {
        return browserLimitMb;
    }

    /** True when the figures above come from the browser's own heap counters. */
    public static boolean usingBrowserStats() {
        return browserStats;
    }

    /**
     * Reads the browser heap counters once without running the emergency policy. The boot timer
     * uses it before the first HUD frame, and on a boot that may never reach one.
     */
    public static void sampleNow() {
        long[] stats = readBrowserHeap();
        if (stats == null) {
            return;
        }
        usedMb = (int) (stats[0] / MB);
        browserLimitMb = (int) (stats[2] / MB);
        maxMb = (int) VBVMemoryPolicy.effectiveLimitMb(browserLimitMb, false);
        browserStats = true;
        pressure = maxMb > 0 ? (float) usedMb / (float) maxMb : -1.0F;
    }

    /** The browser's heap counters, or null when this runtime does not expose them. Never throws. */
    private static long[] readBrowserHeap() {
        try {
            return webHeapStats();
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** One short heap line for the boot timer, or "heap n/a" when the browser hides the counters. */
    public static String heapNote() {
        sampleNow();
        return maxMb > 0 ? "heap " + usedMb + "/" + maxMb + " MB" : "heap n/a";
    }

    /** Called from the FPS meter; cheap because it only does work every couple of seconds. */
    public static void tick() {
        if (!enabled) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastCheckMs < CHECK_MS) {
            return;
        }
        lastCheckMs = now;
        pressure = -1.0F;
        long used = 0L;
        long max = 0L;
        browserStats = false;
        long[] stats = readBrowserHeap();
        if (stats != null) {
            used = stats[0];
            max = stats[2];
            browserStats = true;
        }
        if (!browserStats) {
            try {
                Runtime runtime = Runtime.getRuntime();
                max = runtime.maxMemory();
                used = runtime.totalMemory() - runtime.freeMemory();
                // A real cap is a few hundred MB to a few GB; anything else means "not reported".
                if (max <= 0L || max >= (1L << 42)) {
                    max = 0L;
                }
            } catch (Throwable ignored) {
                max = 0L;
            }
        }
        usedMb = (int) (used / MB);
        browserLimitMb = (int) (max / MB);
        boolean integratedServer = false;
        try {
            Minecraft server = Minecraft.getInstance();
            integratedServer = server != null && server.isLocalServer();
        } catch (Throwable ignored) {
            // Before a client exists there is no server worker to reserve for.
        }
        maxMb = (int) VBVMemoryPolicy.effectiveLimitMb(browserLimitMb, integratedServer);
        if (maxMb > 0) {
            pressure = (float) usedMb / (float) maxMb;
        }
        long freeMb = maxMb > 0 ? Math.max(0L, (long) maxMb - usedMb) : -1L;
        // Only the browser's own counters are trusted. TeaVM's Runtime.maxMemory() is a donor
        // value with no relation to this tab, and the new emergency trim is too invasive to run
        // on a made-up limit.
        boolean low = VBVMemoryPolicy.underPressure(pressure, freeMb, browserStats);
        boolean critical = VBVMemoryPolicy.critical(pressure, freeMb, browserStats);
        boolean fallbackLow = !browserStats && VBVLodCache.size() > LOD_CHUNKS_FALLBACK;
        boolean canFree = VBVLod.getLevel() != VBVLod.OFF || VBVLodCache.size() > 0;

        // A nearly full tab is past what an LOD shed can fix, and on a low-end Chromebook the LOD
        // was already off, so the old code reached "nothing can be freed" and did nothing. Drop
        // the optional render features and shrink the view while there is still room to do it.
        if (critical) {
            if (now - lastTrimMs >= CRITICAL_COOLDOWN_MS) {
                lastTrimMs = now;
                criticalTrims++;
                note = "Low memory (" + usedMb + "/" + maxMb + " MB): "
                    + VBVPerf.applyEmergencyTrim(criticalTrims);
            }
            return;
        }

        if (low || fallbackLow) {
            if (now - lastShedMs < SHED_COOLDOWN_MS) {
                return;
            }
            lastShedMs = now;
            if (canFree) {
                int centerChunkX = 0;
                int centerChunkZ = 0;
                Minecraft mc = Minecraft.getInstance();
                if (mc != null && mc.player != null) {
                    centerChunkX = (int) Math.floor(mc.player.getX()) >> 4;
                    centerChunkZ = (int) Math.floor(mc.player.getZ()) >> 4;
                }
                // Halving the cache buys a little room; if that keeps not being enough, give up the
                // far terrain entirely rather than let the tab be killed with the session in it.
                if (sheds >= SHEDS_BEFORE_LOD_OFF && VBVLod.getLevel() != VBVLod.OFF) {
                    VBVLodCache.clear();
                    VBVLod.setLevel(VBVLod.OFF);
                    note = "Low memory: LOD turned off";
                } else {
                    sheds++;
                    int kept = VBVLodCache.shed(1, 2, centerChunkX, centerChunkZ);
                    note = "Low memory: dropped far LOD, kept " + kept + " chunks";
                }
            } else {
                // LOD is already off, so there is no cache left to shed. Trim the optional caches
                // and one render chunk before the browser kills the tab.
                criticalTrims++;
                note = "Low memory: " + VBVPerf.applyEmergencyTrim(criticalTrims);
            }
        } else {
            sheds = 0;
            criticalTrims = 0;
            note = "";
        }
    }

    /** One line for the FPS meter, or null while everything is normal. */
    public static String pressureNote() {
        return note.isEmpty() ? null : note;
    }

    /**
     * The browser's own heap counters as {used, total, limit}, or null when this runtime does not
     * expose them (only Chromium does). Never throws.
     */
    private static long[] webHeapStats() {
        try {
            java.util.function.Supplier<long[]> supplier = EaglerHosted.webHeapStats;
            long[] stats = supplier == null ? null : supplier.get();
            if (stats != null && stats.length >= 3 && stats[2] > 0L) {
                return stats;
            }
        } catch (Throwable ignored) {
            // A browser that blocks performance.memory simply reports nothing.
        }
        return null;
    }

    /** One line for the performance report. */
    public static String reportLine() {
        StringBuilder out = new StringBuilder("Memory: ");
        if (maxMb > 0) {
            out.append(usedMb).append(" / ").append(maxMb).append(" MB budget (")
                .append(Math.round(pressure * 100.0F)).append("%, ")
                .append(Math.max(0, maxMb - usedMb)).append(" MB free)");
            if (browserLimitMb > maxMb) {
                out.append(" | browser limit ").append(browserLimitMb).append(" MB");
            }
        } else {
            out.append(usedMb).append(" MB used (heap cap not reported by this runtime)");
        }
        out.append(" | from ").append(browserStats ? "browser heap" : "java runtime");
        out.append(" | watchdog ").append(enabled ? "ON" : "OFF");
        if (!note.isEmpty()) {
            out.append(" | ").append(note);
        }
        return out.toString();
    }

    /**
     * Multi-line heap audit for the Diagnostics screen: the heap itself, then the sizes of the
     * caches the client owns, so it is clear what is actually worth shrinking. The per-chunk LOD
     * figure is the real array footprint of one remembered chunk (16 columns of height and colour).
     */
    public static String audit() {
        StringBuilder out = new StringBuilder();
        out.append(reportLine()).append('\n');
        int lodChunks = VBVLodCache.size();
        long lodBytes = VBVLodCache.estimatedBytes();
        out.append("Heap audit: LOD cache ").append(lodChunks).append(" chunks (~").append(kb(lodBytes)).append(')');
        if (VBVLodCache.persistedChunks() > 0) {
            out.append(", ").append(VBVLodCache.persistedChunks()).append(" restored from storage");
        }
        out.append('\n');
        int clips = VBVPanoramaOverlay.count();
        int frames = 0;
        for (int i = 0; i < clips; i++) {
            frames += VBVPanoramaOverlay.frameCount(i);
        }
        out.append("Heap audit: panorama ").append(clips).append(" clips, ").append(frames)
            .append(" frames in the pack (decoded one clip at a time)\n");
        out.append("Heap audit: last frame ").append(VBVEntityCulling.lastEntitiesSeen()).append(" entities, ")
            .append(VBVEntityCulling.lastBlockEntitiesSeen()).append(" block entities\n");
        return out.toString();
    }

    private static String kb(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return (bytes / (1024L * 1024L)) + " MB";
        }
        return Math.max(1L, bytes / 1024L) + " KB";
    }
}

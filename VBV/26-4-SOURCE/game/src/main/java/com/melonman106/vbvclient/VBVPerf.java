package com.melonman106.vbvclient;

import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * In-game FPS and lag-spike meter, plus a copyable performance report.
 *
 * <p>It times the gap between consecutive HUD frames, so any stall (chunk generation, server tick,
 * mesh work, garbage collection) shows up as a long frame regardless of its cause. Works without
 * browser dev tools, which managed school Chromebooks often block.</p>
 */
public final class VBVPerf {
    private static final int CAPACITY = 1024;
    private static final long GAP_RESET_NANOS = 1_500_000_000L;
    private static final long SPIKE_WINDOW_MS = 30_000L;
    private static final float SPIKE_MS = 50.0F;
    private static final float BIG_SPIKE_MS = 100.0F;
    private static final float HUGE_SPIKE_MS = 250.0F;
    private static final int GRAPH_FRAMES = 90;
    private static final int GRAPH_HEIGHT = 14;
    private static final int SPIKE_LOG = 96;

    private static boolean meter;
    /** Set once the aggressive low-end profile is applied; the automatic governor uses it as a latch. */
    private static boolean lowEndMode;
    /** Chunks the long-view profile asks for. The option ceiling is raised to 128 by the build patch. */
    public static final int LONG_VIEW_CHUNKS = 20;
    /** Set once the 20-chunk profile is applied, so its button says so until another profile runs. */
    private static boolean longViewMode;
    /** A low-end first-run safety profile is waiting for the Options object. */
    private static boolean bootProfilePending;
    /** Set once the low-end boot profile has run in this session. */
    private static boolean bootProfileApplied;
    private static String bootNote = "";

    /** Draggable screen offset, set from the HUD Editor. */
    public static int offsetX;
    public static int offsetY;

    /**
     * Frame phases timed by the engine hooks in {@code LevelRenderer}: building section meshes,
     * uploading them and drawing the opaque terrain. Together with the CEM and LOD costs they say
     * where a frame actually went, which the frame-time graph alone cannot.
     */
    public static final int PHASE_BUILD = 0, PHASE_UPLOAD = 1, PHASE_DRAW = 2;
    private static final String[] PHASE_NAMES = { "build", "upload", "draw" };
    private static final long[] PHASE_START = new long[3];
    private static final long[] PHASE_TOTAL = new long[3];
    private static long phaseBuildMs;
    private static long phaseUploadMs;
    private static long phaseDrawMs;

    private static final float[] FRAME_MS = new float[CAPACITY];
    private static int head;
    private static int count;
    private static long lastFrameNanos;

    private static final float[] SPIKE_VALUE = new float[SPIKE_LOG];
    private static final long[] SPIKE_AT = new long[SPIKE_LOG];
    private static int spikeHead;
    private static int spikeCount;

    // Cached summary, refreshed about four times a second.
    private static long summaryAtMs;
    private static int fps;
    /** The display rate the fastest frames imply, at least 60. Reported; the goal stays 60 FPS. */
    private static int displayFps = VBVFrameBudget.MIN_DISPLAY;
    private static float avgMs;
    private static float worstMs;
    private static int spikes50;
    private static int spikes100;

    // Custom-model (Fresh Animations) cost, smoothed over a few frames.
    private static float cemMs;
    private static int cemRuns;
    private static int cemFar;

    private VBVPerf() {}

    public static boolean isMeter() {
        return meter;
    }

    /** The measured display rate (60, 75, 90, 120, 144...), never below 60. */
    public static int displayFps() {
        return displayFps;
    }

    public static void setMeter(boolean value) {
        meter = value;
    }

    /** Called by the engine hook just before a timed phase starts. */
    public static void phaseStart(int phase) {
        if (phase >= 0 && phase < PHASE_START.length) {
            PHASE_START[phase] = System.nanoTime();
        }
    }

    /** Called by the engine hook right after a timed phase; a phase that never started is ignored. */
    public static void phaseEnd(int phase) {
        if (phase < 0 || phase >= PHASE_START.length) {
            return;
        }
        long started = PHASE_START[phase];
        if (started == 0L) {
            return;
        }
        PHASE_START[phase] = 0L;
        long elapsed = System.nanoTime() - started;
        if (elapsed > 0L) {
            PHASE_TOTAL[phase] += elapsed;
        }
    }

    /** Milliseconds the given phase took since the previous HUD frame; shown as a whole number. */
    public static long phaseMs(int phase) {
        return phase == PHASE_BUILD ? phaseBuildMs : (phase == PHASE_UPLOAD ? phaseUploadMs : phaseDrawMs);
    }

    public static String phaseLine() {
        return "Chunks " + one(phaseBuildMs) + "/" + one(phaseUploadMs) + "/" + one(phaseDrawMs) + " ms ("
            + PHASE_NAMES[PHASE_BUILD] + "/" + PHASE_NAMES[PHASE_UPLOAD] + "/" + PHASE_NAMES[PHASE_DRAW] + ")";
    }

    public static void toggleMeter() {
        meter = !meter;
    }

    /** Kept for the existing settings button; it now applies the stronger low-end profile. */
    public static void applyPerformancePreset() {
        applyLowEndMode();
    }

    public static boolean wasBootProfileApplied() {
        return bootProfileApplied;
    }

    /** Asks the next options-aware frame to apply the one-time low-end start-up profile. */
    public static void setBootProfilePending(boolean value) {
        if (value) {
            bootProfilePending = true;
        }
    }

    /**
     * Applies the one-time safety profile on a low-end machine before the first resource reload.
     *
     * <p>The old first-run defaults changed only VBV's own switches. The game still loaded a full
     * render distance, four mipmap levels and the expensive pack parsers, so a 2 GB Chromebook could
     * run out of memory before the player ever reached the world and the in-game governor. This runs
     * from the {@code Minecraft} constructor (see {@code patch_boot_hooks.py}), after the options file
     * is read and before the atlas and reload listeners are built, so the lower view, mipmaps 0 and
     * the disabled optional parsers apply to the load itself.</p>
     *
     * <p>It is deliberately one-time: {@code lowend.safeApplied} is stored, so a player who raises a
     * setting later keeps it on the next launch.</p>
     */
    public static void applyBootProfile(Options options) {
        if (options == null || VBVSafeMode.requested()) {
            return;
        }
        boolean requested = bootProfilePending;
        if (!requested) {
            try {
                requested = VBVConfigStore.consumeLowEndBootProfile();
            } catch (Throwable ignored) {
                // A storage read that is not ready yet leaves the pending flag for a later frame.
            }
        }
        if (!requested) {
            return;
        }
        bootProfilePending = false;
        bootProfileApplied = true;
        try {
            int distance = options.renderDistance().get();
            int simulation = options.simulationDistance().get();
            // FAST covers the fill-rate costs and uses 4 chunks on the web because the single
            // worldgen thread cannot keep up beyond that. Keep its view (or the player's smaller
            // one) instead of raising it back to a desktop-sized distance.
            options.graphicsPreset().set(net.minecraft.client.GraphicsPreset.FAST);
            options.renderDistance().set(Math.max(2, Math.min(distance, 4)));
            options.simulationDistance().set(Math.max(3, Math.min(simulation, 4)));
            options.mipmapLevels().set(0);
            options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
            options.particles().set(net.minecraft.server.level.ParticleStatus.MINIMAL);
            options.entityDistanceScaling().set(0.5D);
            options.biomeBlendRadius().set(0);
            options.ambientOcclusion().set(false);
            options.entityShadows().set(false);
            options.vignette().set(false);
            options.menuBackgroundBlurriness().set(0);
            options.save();
            bootNote = "Low-end boot profile: render distance " + options.renderDistance().get()
                + ", mipmaps 0, optional pack effects off";
        } catch (Throwable t) {
            System.err.println("[VBV perf] could not apply the low-end boot profile: " + t);
        }
        // Pack parsing is what makes the first load long, and these parsers are read by the reload
        // listeners that are about to be created. Turning them off here saves that work as well as
        // the memory their models, tiles and colours would keep.
        try {
            VBVLod.setLevel(VBVLod.OFF);
            VBVLodCache.clear();
            VBVCem.setEnabled(false);
            VBVCem.setAnimationsEnabled(false);
            VBVCtm.setEnabled(false);
            VBVPolytone.setEnabled(false);
            VBVEmissive.restoreEnabled(false);
            VBVCit.setEnabled(false);
            VBVWorldMap.setTerrainCaptureEnabled(false);
            VBVPanoramaOverlay.setMotion(false);
            VBVPanoramaOverlay.releasePreviews();
            VBVEntityCulling.setEnabled(true);
            VBVAdaptive.setEnabled(true);
            VBVMemory.setEnabled(true);
        } catch (Throwable t) {
            System.err.println("[VBV perf] a low-end boot default could not be applied: " + t);
        }
    }

    /**
     * Last-resort trim when the heap watchdog is critical, or when LOD is already off and pressure
     * remains. Optional effects and their caches go first; if it is still critical on a later pass,
     * the render distance drops by two chunks too. Returns one short line for the meter and report.
     */
    public static String applyEmergencyTrim(int requestedLevel) {
        int level = Math.max(1, requestedLevel);
        StringBuilder out = new StringBuilder();
        try {
            VBVLodCache.clear();
            VBVLod.setLevel(VBVLod.OFF);
            VBVCem.setEnabled(false);
            VBVCem.setAnimationsEnabled(false);
            VBVCtm.setEnabled(false);
            VBVPolytone.setEnabled(false);
            VBVEmissive.restoreEnabled(false);
            VBVCit.setEnabled(false);
            VBVWorldMap.setTerrainCaptureEnabled(false);
            int mapChunks = VBVWorldMap.trimCaches();
            VBVPanoramaOverlay.setMotion(false);
            VBVPanoramaOverlay.releasePreviews();
            out.append("optional effects off");
            if (mapChunks > 0) out.append(", ").append(mapChunks).append(" map chunks cleared");
        } catch (Throwable ignored) {
            // The trim must continue even if one optional feature is not ready.
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.options != null) {
            try {
                int distance = mc.options.renderDistance().get();
                int next = VBVMemoryPolicy.reducedDistance(distance, level);
                int simulation = mc.options.simulationDistance().get();
                int nextSimulation = Math.max(3, Math.min(simulation, next + 1));
                boolean changed = next != distance || nextSimulation != simulation;
                if (next != distance) {
                    mc.options.renderDistance().set(next);
                    out.append(", render distance ").append(next);
                }
                if (nextSimulation != simulation) {
                    mc.options.simulationDistance().set(nextSimulation);
                }
                // The trim owns the view now; otherwise the governor sees its remembered distance
                // changed and resets, then walks the distance back up into the same heap wall.
                VBVAdaptive.setEnabled(false);
                if (changed && !VBVSafeMode.requested()) {
                    mc.options.save();
                }
            } catch (Throwable ignored) {
                // The caches above are already freed.
            }
        }
        return out.toString();
    }

    /** True while the aggressive low-end profile is in force for this session. */
    public static boolean isLowEndMode() {
        return lowEndMode;
    }

    public static boolean isLongViewMode() {
        return longViewMode;
    }

    /**
     * The 20-chunk profile: a long view kept, with the optional work that costs the most switched off.
     *
     * <p>It exists for a tab with a small heap (a browser gives this page about 2 GB). Twenty chunks is
     * roughly 1700 loaded columns, so the budget goes to real terrain and nothing is spent twice: the
     * engine's own web {@code FAST} graphics preset is applied (clouds, particles, ambient occlusion,
     * entity shadows, biome blend and the vignette are the fill-rate costs that scale with a long
     * view), while the render distance is then set back to 20, which the preset does not touch. The
     * far-terrain LOD is off (it would draw a second copy of the world beyond the 20 chunks and keep
     * its own cache), connected textures and custom-model animations are trimmed, and the minimap and
     * explored-map sampling stop. No setting here is one-way, and the render distance is never lowered.</p>
     *
     * <p>Auto Quality is switched off so the 20 chunks are not quietly walked back down; the LOD cache
     * is dropped because it is the largest cache the client owns and it refills if LOD is turned on
     * again. The heap watchdog stays on, so a tab that is genuinely out of memory still sheds the far
     * terrain cache instead of dying.</p>
     */
    public static void applyLongViewMode() {
        longViewMode = true;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.options != null) {
            try {
                // The web FAST preset is what the engine can draw cheaply; it covers the fill-rate
                // options (clouds, particles, AO, entity shadows, biome blend, vignette, menu blur)
                // and leaves the view distance to us. Set the distance after it, so nothing about
                // this profile can shrink the 20 chunks the player asked for.
                minecraft.options.graphicsPreset().set(net.minecraft.client.GraphicsPreset.FAST);
                minecraft.options.renderDistance().set(LONG_VIEW_CHUNKS);
                minecraft.options.save();
            } catch (Throwable ignored) {
                // An option write that fails must not stop the rest of the profile.
            }
        }
        // One copy of the world only: the far-terrain mesh beyond the real chunks is extra quads and
        // a second terrain cache, which is exactly what a 20-chunk view cannot afford in a 2 GB tab.
        VBVLod.setLevel(VBVLod.OFF);
        VBVLodCache.clear();
        // Both are spent while chunk meshes are built; neither changes the view.
        VBVCtm.setEnabled(false);
        VBVCem.setAnimationRange(32);
        // The minimap and the explored-map sampler both cost per-frame/per-chunk work.
        VBVMiniMap.enabled = false;
        VBVWorldMap.setTerrainCaptureEnabled(false);
        VBVEntityCulling.setEnabled(true);
        VBVMemory.setEnabled(true);
        // Keep the 20 chunks: the governor would trade distance for frame rate.
        VBVAdaptive.setEnabled(false);
        // The meter's graph is a HUD cost the player can turn back on when measuring.
        meter = false;
        try {
            VBVConfigStore.saveAll();
        } catch (Throwable ignored) {
            // Settings are applied in memory; a blocked store only affects the next launch.
        }
    }

    /**
     * The strongest performance profile, below the engine's own web FAST preset. It exists for
     * machines that sit in single-digit FPS, where the far-terrain LOD mesh and custom entity models
     * cost more than they are worth. Every value it changes is an ordinary setting the player can
     * raise again from the same screens; nothing here is one-way.
     */
    public static void applyLowEndMode() {
        lowEndMode = true;
        // The two profiles are alternatives; the buttons should not both claim to be on.
        longViewMode = false;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.options != null) {
            try {
                // FAST already sets the web-tuned render toggles (AO and shadows off, biome blend 0,
                // minimal particles, entity distance 0.5, render distance 4, simulation 4). Go below
                // its floor: a 2-chunk view is four times fewer chunks than 4 and is what makes a
                // difference on a GPU that is already struggling at single-digit FPS.
                minecraft.options.graphicsPreset().set(net.minecraft.client.GraphicsPreset.FAST);
                minecraft.options.renderDistance().set(2);
                minecraft.options.simulationDistance().set(3);
                // Mipmap copies are pure memory and generation time on a machine this slow.
                minecraft.options.mipmapLevels().set(0);
                minecraft.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
                minecraft.options.particles().set(net.minecraft.server.level.ParticleStatus.MINIMAL);
                minecraft.options.entityDistanceScaling().set(0.5D);
                minecraft.options.biomeBlendRadius().set(0);
                minecraft.options.ambientOcclusion().set(false);
                minecraft.options.entityShadows().set(false);
                // Two screen-space passes that cost fill rate and buy nothing for playability.
                minecraft.options.vignette().set(false);
                minecraft.options.menuBackgroundBlurriness().set(0);
                minecraft.options.save();
            } catch (Throwable ignored) {
                // A failed option write must not take the rest of the profile with it.
            }
        }
        // Far terrain and custom models are the two largest optional render costs. The LOD mesh can
        // cost more than the chunks it hides on a machine this slow, so it goes first.
        VBVLod.setLevel(VBVLod.OFF);
        VBVCem.setEnabled(false);
        VBVCem.setAnimationsEnabled(false);
        VBVCtm.setEnabled(false);
        VBVEntityCulling.setEnabled(true);
        VBVAdaptive.setEnabled(true);
        // Painting explored chunks into the world map is a per-chunk cost with no frame-rate payoff.
        VBVWorldMap.setTerrainCaptureEnabled(false);
        VBVExtraFeatures.setDebugHudEnabled(false);
        // A still backdrop removes the per-frame blend in the menu.
        VBVPanoramaOverlay.setMotion(false);
        meter = true;
        try {
            VBVConfigStore.saveAll();
        } catch (Throwable ignored) {
            // The settings are already applied in memory; a failed write only affects the next launch.
        }
    }

    /** Called once per HUD frame. Records the frame time and draws the meter if it is on. */
    public static void render(GuiGraphicsExtractor graphics) {
        if (bootProfilePending) {
            Minecraft boot = Minecraft.getInstance();
            if (boot != null) {
                applyBootProfile(boot.options);
            }
        }
        long now = System.nanoTime();
        long previous = lastFrameNanos;
        lastFrameNanos = now;
        if (previous != 0L) {
            long gap = now - previous;
            // A long gap means the HUD was hidden (F1, a menu) rather than a real stall.
            if (gap > 0L && gap < GAP_RESET_NANOS) {
                record(gap / 1_000_000.0F, System.currentTimeMillis());
            }
        }
        // Phase totals always drain, so the meter starts from a clean window when it is switched on.
        phaseBuildMs = PHASE_TOTAL[PHASE_BUILD] / 1_000_000L;
        phaseUploadMs = PHASE_TOTAL[PHASE_UPLOAD] / 1_000_000L;
        phaseDrawMs = PHASE_TOTAL[PHASE_DRAW] / 1_000_000L;
        Arrays.fill(PHASE_TOTAL, 0L);
        // The governor and the watchdog work whether or not the meter is being drawn, so the FPS
        // summary they use has to be refreshed here rather than inside draw().
        refreshSummary(System.currentTimeMillis());
        VBVAdaptive.tick(fps);
        // The LOD mesh budget shrinks from the same smoothed FPS, so the far terrain gives way
        // before the real chunks do.
        VBVLodRenderer.updateBudget(fps);
        VBVMemory.tick();
        if (meter) {
            long[] cem = VBVCem.drainStats();
            if (cem[0] + cem[1] > 0L) {
                cemRuns = (int) cem[0];
                cemFar = (int) cem[1];
                cemMs = cemMs * 0.9F + (cem[2] / 1_000_000.0F) * 0.1F;
            } else {
                cemRuns = 0;
                cemFar = 0;
                cemMs *= 0.9F;
            }
            draw(graphics);
        }
    }

    private static void record(float ms, long wallMs) {
        FRAME_MS[head] = ms;
        head = (head + 1) % CAPACITY;
        if (count < CAPACITY) {
            count++;
        }
        if (ms >= SPIKE_MS) {
            SPIKE_VALUE[spikeHead] = ms;
            SPIKE_AT[spikeHead] = wallMs;
            spikeHead = (spikeHead + 1) % SPIKE_LOG;
            if (spikeCount < SPIKE_LOG) {
                spikeCount++;
            }
        }
    }

    private static void refreshSummary(long wallMs) {
        if (wallMs - summaryAtMs < 250L) {
            return;
        }
        summaryAtMs = wallMs;
        // Last ~5 seconds of frames.
        float total = 0.0F;
        float worst = 0.0F;
        int frames = 0;
        for (int i = 1; i <= count && total < 5000.0F; i++) {
            float ms = FRAME_MS[(head - i + CAPACITY) % CAPACITY];
            total += ms;
            worst = Math.max(worst, ms);
            frames++;
        }
        avgMs = frames == 0 ? 0.0F : total / frames;
        fps = total <= 0.0F ? 0 : Math.round(frames * 1000.0F / total);
        displayFps = VBVFrameBudget.displayFps(FRAME_MS, head, count);
        worstMs = worst;
        spikes50 = 0;
        spikes100 = 0;
        for (int i = 0; i < spikeCount; i++) {
            if (wallMs - SPIKE_AT[i] > SPIKE_WINDOW_MS) {
                continue;
            }
            spikes50++;
            if (SPIKE_VALUE[i] >= BIG_SPIKE_MS) {
                spikes100++;
            }
        }
    }

    private static void draw(GuiGraphicsExtractor graphics) {
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        refreshSummary(System.currentTimeMillis());
        int accent = VBVTheme.accentLight();
        String line1 = fps + " FPS   " + one(avgMs) + " ms   worst " + Math.round(worstMs) + " ms";
        String line2 = "Spikes (30s): " + spikes50 + " over 50ms, " + spikes100 + " over 100ms";
        String line3 = null;
        if (VBVEntityCulling.isEnabled() && VBVEntityCulling.lastEntitiesSeen() + VBVEntityCulling.lastBlockEntitiesSeen() > 0) {
            line3 = "Culled " + VBVEntityCulling.lastEntitiesCulled() + "/" + VBVEntityCulling.lastEntitiesSeen()
                + " entities, " + VBVEntityCulling.lastBlockEntitiesCulled() + "/" + VBVEntityCulling.lastBlockEntitiesSeen() + " blocks";
        }
        String line4 = cemRuns + cemFar > 0
            ? "Models: " + cemRuns + " animated, " + cemFar + " far, " + one(cemMs) + " ms" : null;
        String line5 = phaseLine();
        String line6 = VBVLodRenderer.statsLine();
        String line7 = VBVAdaptive.reportLine();
        String line8 = VBVMemory.pressureNote();
        int width = Math.max(Math.max(font.width(line1), font.width(line2)), Math.max(line3 == null ? 0 : font.width(line3), GRAPH_FRAMES));
        if (line4 != null) width = Math.max(width, font.width(line4));
        width = Math.max(width, font.width(line5));
        if (line6 != null) width = Math.max(width, font.width(line6));
        if (line7 != null) width = Math.max(width, font.width(line7));
        if (line8 != null) width = Math.max(width, font.width(line8));
        width += 8;
        int lineH = font.lineHeight + 1;
        int extra = (line3 == null ? 0 : 1) + (line4 == null ? 0 : 1) + (line6 == null ? 0 : 1)
            + (line7 == null ? 0 : 1) + (line8 == null ? 0 : 1);
        int height = 4 + lineH * (3 + extra) + GRAPH_HEIGHT + 6;
        int x = graphics.guiWidth() / 2 - width / 2 + offsetX;
        int y = 2 + offsetY;
        graphics.fill(x, y, x + width, y + height, 0xA0000000);
        graphics.fill(x, y, x + width, y + 1, VBVTheme.accentAlpha(0xC0));
        int color = fps >= 50 ? 0xFF8CFF8C : (fps >= 30 ? 0xFFFFE070 : 0xFFFF7070);
        int ty = y + 3;
        graphics.text(font, line1, x + 4, ty, color, true);
        ty += lineH;
        graphics.text(font, line2, x + 4, ty, spikes50 == 0 ? VBVUi.TEXT_DIM : 0xFFFFB070, true);
        ty += lineH;
        if (line3 != null) {
            graphics.text(font, line3, x + 4, ty, accent, true);
            ty += lineH;
        }
        if (line4 != null) {
            graphics.text(font, line4, x + 4, ty, accent, true);
            ty += lineH;
        }
        graphics.text(font, line5, x + 4, ty, accent, true);
        ty += lineH;
        if (line6 != null) {
            graphics.text(font, line6, x + 4, ty, accent, true);
            ty += lineH;
        }
        if (line7 != null) {
            graphics.text(font, line7, x + 4, ty, accent, true);
            ty += lineH;
        }
        if (line8 != null) {
            graphics.text(font, line8, x + 4, ty, 0xFFFFB070, true);
            ty += lineH;
        }
        // Frame-time bars: each bar is one frame, full height = 50 ms or worse. In Low-End Mode the
        // number and the summary lines are what matter; the 90 extra quads are not worth their cost.
        if (!lowEndMode) {
            int gx = x + width / 2 - GRAPH_FRAMES / 2;
            int base = ty + GRAPH_HEIGHT;
            int shown = Math.min(GRAPH_FRAMES, count);
            for (int i = 0; i < shown; i++) {
                float ms = FRAME_MS[(head - 1 - i + CAPACITY) % CAPACITY];
                int h = Math.max(1, Math.min(GRAPH_HEIGHT, Math.round(ms / SPIKE_MS * GRAPH_HEIGHT)));
                int bar = ms >= BIG_SPIKE_MS ? 0xFFFF5050 : (ms >= SPIKE_MS ? 0xFFFFA040 : (ms > 25.0F ? 0xFFFFE070 : 0xFF70E070));
                int bx = gx + GRAPH_FRAMES - 1 - i;
                graphics.fill(bx, base - h, bx + 1, base, bar);
            }
        }
    }

    /** Plain-text summary the player can paste somewhere. */
    public static String report() {
        Minecraft mc = Minecraft.getInstance();
        StringBuilder out = new StringBuilder("VBV performance report\n");
        out.append(VBVBoot.report());
        if (!bootNote.isEmpty()) out.append(bootNote).append('\n');
        out.append(VBVSafeMode.describe());
        out.append(VBVHardware.describe());
        if (count == 0) {
            out.append("No in-game frames recorded yet. Play for a few seconds with the HUD visible, then copy again.\n");
        } else {
            float[] sorted = new float[count];
            float total = 0.0F;
            float worst = 0.0F;
            for (int i = 0; i < count; i++) {
                float ms = FRAME_MS[(head - 1 - i + CAPACITY) % CAPACITY];
                sorted[i] = ms;
                total += ms;
                worst = Math.max(worst, ms);
            }
            Arrays.sort(sorted);
            float p95 = sorted[Math.min(count - 1, (int) (count * 0.95F))];
            int over50 = 0;
            int over100 = 0;
            int over250 = 0;
            for (float ms : sorted) {
                if (ms >= SPIKE_MS) over50++;
                if (ms >= BIG_SPIKE_MS) over100++;
                if (ms >= HUGE_SPIKE_MS) over250++;
            }
            out.append("Frames sampled: ").append(count).append(" over ").append(one(total / 1000.0F)).append(" s\n");
            out.append("FPS avg ").append(Math.round(count * 1000.0F / Math.max(1.0F, total)))
                .append(" | frame avg ").append(one(total / count)).append(" ms | p95 ").append(one(p95))
                .append(" ms | worst ").append(Math.round(worst)).append(" ms\n");
            out.append("Frames over 50/100/250 ms: ").append(over50).append('/').append(over100).append('/').append(over250).append('\n');
            VBVFrameBudget.Summary budget = VBVFrameBudget.of(FRAME_MS, head, count);
            out.append("Display: about ").append(budget.displayFps()).append(" Hz from the fastest frames | goal ")
                .append(budget.goalFps()).append(" FPS | p50 ").append(budget.p50Ms()).append(" ms | p95 ")
                .append(budget.p95Ms()).append(" ms | ")
                .append(budget.verdict().name().toLowerCase(java.util.Locale.ROOT)).append('\n');
            if (!budget.advice().isEmpty()) out.append(budget.advice()).append('\n');
        }
        out.append("Entity culling: ").append(VBVEntityCulling.isEnabled() ? "ON" : "OFF")
            .append(" (last frame ").append(VBVEntityCulling.lastEntitiesCulled()).append('/').append(VBVEntityCulling.lastEntitiesSeen())
            .append(" entities, ").append(VBVEntityCulling.lastBlockEntitiesCulled()).append('/').append(VBVEntityCulling.lastBlockEntitiesSeen())
            .append(" block entities culled)\n");
        out.append("Custom models: ").append(VBVCem.isEnabled() ? "ON" : "OFF").append(" | animations ")
            .append(VBVCem.animationsLabel()).append(" (last frames ").append(cemRuns).append(" animated, ")
            .append(cemFar).append(" beyond range, ").append(one(cemMs)).append(" ms)\n");
        out.append(VBVCem.diagnostics()).append('\n');
        out.append(VBVPolytone.diagnostics()).append('\n');
        out.append("Frame phases: ").append(phaseLine()).append('\n');
        out.append("LOD: ").append(VBVLod.name());
        if (VBVLod.getLevel() != VBVLod.OFF) {
            out.append(" (").append(VBVLod.rangeChunks()).append(" chunks, ").append(VBVLodCache.size()).append(" remembered")
                .append(VBVLodCache.persistedChunks() > 0 ? ", " + VBVLodCache.persistedChunks() + " restored" : "")
                .append(')');
        }
        out.append('\n');
        String lodStats = VBVLodRenderer.statsLine();
        if (lodStats != null) {
            out.append(lodStats).append('\n');
        }
        out.append(VBVLodRenderer.diagnostics()).append('\n');
        String adaptive = VBVAdaptive.reportLine();
        if (adaptive != null) {
            out.append(adaptive).append('\n');
        }
        out.append(VBVMemory.audit());
        if (mc.options != null) {
            // The report says the mipmap level is assumed; the estimate only shifts by a few MB either way.
            out.append(VBVHeapPlan.report(VBVMemory.maxMb(), mc.options.getEffectiveRenderDistance(), VBVLodCache.size()));
            out.append("Render distance ").append(mc.options.getEffectiveRenderDistance())
                .append(" | simulation ").append(mc.options.simulationDistance().get()).append('\n');
        }
        if (mc.getWindow() != null) {
            out.append("Window ").append(mc.getWindow().getWidth()).append('x').append(mc.getWindow().getHeight())
                .append(" | GUI scale ").append(mc.getWindow().getGuiScale()).append('\n');
        }
        out.append(VBVPackIndex.report());
        return out.toString();
    }

    /** Copies the report to the clipboard; returns it for display. */
    public static String copyReport() {
        String text = report();
        try {
            Minecraft.getInstance().keyboardHandler.setClipboard(text);
        } catch (Throwable t) {
            System.err.println("[VBV perf] could not copy the report: " + t);
        }
        return text;
    }

    private static String one(float value) {
        return Float.toString(Math.round(value * 10.0F) / 10.0F);
    }
}

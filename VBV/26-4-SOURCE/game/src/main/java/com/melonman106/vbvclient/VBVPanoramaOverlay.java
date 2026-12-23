package com.melonman106.vbvclient;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;

/**
 * Animated menu backdrops. {@code apply_dungeons_home.py} turns every video (or GIF / PNG) in
 * {@code VBV/panorama/} into numbered PNG frames and rewrites the four tables below, so adding a
 * file to that folder adds an entry to Extras > Panoramas.
 *
 * <p>Only the frames around the playhead are kept as textures. A 15 second clip is 150 frames of
 * 1280x720 pixels, about 550 MB of GPU memory if every frame stayed loaded. Only the frame being
 * shown and the one being faded in are ever sampled, so the ring holds {@link #RESIDENT} of them
 * (about 15 MB) and each frame is simply loaded again on the next loop. The <em>Motion</em> button
 * on the Panorama tab freezes the backdrop on its first frame and removes the per-frame decode,
 * the texture upload and the second full-screen blend entirely.</p>
 *
 * <p>The frames are stored at a low rate (5 per second by default) to keep the download small: every
 * panorama frame is a PNG that has to be downloaded, unpacked and, when shown, decoded. Between two stored
 * frames the next one is faded in over the current one, which for slow camera moves is within a few percent
 * of the frame that was dropped (measured on the bundled clips: 34-42 dB against the original 10 fps
 * frames), so the picture still looks smooth at the screen's refresh rate.</p>
 */
public final class VBVPanoramaOverlay {
    /** The panorama used until the player picks another one. */
    public static final String DEFAULT_ID = "panorama_overlay";
    /** Saved value meaning "no overlay, show Minecraft's own panorama". */
    public static final String NONE_ID = "none";
    /** Saved value for the still image uploaded from Extras &gt; Panoramas. */
    public static final String CUSTOM_ID = "custom";

    // Rewritten at build time by apply_dungeons_home.py (one entry per file in VBV/panorama/).
    private static final String[] IDS = new String[] { "panorama_overlay", "loadingscreengalaxy", "loadingscreennight", "loadingscreenovergrown" };
    private static final String[] NAMES = new String[] { "Panorama Overlay", "Loading Screen Galaxy", "Loading Screen Night", "Loading Screen Overgrown" };
    private static final int[] COUNTS = new int[] { 76, 31, 29, 93 };
    private static final long[] FRAME_MS = new long[] { 200L, 200L, 200L, 200L };

    private static final String FRAME_DIR = "vbvclient:textures/panorama_overlay/";
    /** Current frame plus the one being faded in, with a little slack for a resize mid-fade. */
    private static final int RESIDENT = 4;

    private static final Identifier[] resident = new Identifier[RESIDENT];
    private static int residentPos;
    private static int selected = 0;
    private static int cachedPanorama = -1;
    private static int cachedFrame = -1;
    private static Identifier cachedId;
    private static Identifier cachedNextId;
    /** When false the first frame is held: no per-frame decode, upload or blend. */
    private static boolean motion = true;
    /** Last menu frame time, used to drop the motion for this session when the menu is very slow. */
    private static long lastRenderNanos;
    private static int slowMenuFrames;
    /** Set after a backdrop error; the saved panorama choice is left untouched. */
    private static boolean disabled;

    private VBVPanoramaOverlay() {}

    /** Number of panoramas found in the panorama folder at build time, plus an uploaded still. */
    public static int count() {
        // Reading the stored bytes is enough for the card list. Decoding/uploading the texture
        // here would schedule GPU work just because a screen asked how many cards there are.
        return IDS.length + (VBVCustomPanorama.hasStored() ? 1 : 0);
    }

    public static String name(int index) {
        if (index == IDS.length) return "Custom upload";
        return NAMES[index];
    }

    public static int frameCount(int index) {
        if (index == IDS.length) return 1;
        return COUNTS[index];
    }

    /** Index of the active panorama, or -1 when the vanilla panorama is used. */
    public static int selectedIndex() {
        return selected;
    }

    public static String selectedId() {
        if (selected == IDS.length) return CUSTOM_ID;
        return selected >= 0 && selected < IDS.length ? IDS[selected] : NONE_ID;
    }

    public static void selectById(String id) {
        if (NONE_ID.equals(id)) {
            select(-1);
            return;
        }
        if (CUSTOM_ID.equals(id) && VBVCustomPanorama.hasStored()) {
            select(IDS.length);
            return;
        }
        for (int i = 0; i < IDS.length; i++) {
            if (IDS[i].equals(id)) {
                select(i);
                return;
            }
        }
        select(IDS.length > 0 ? 0 : -1);
    }

    public static boolean isMotion() {
        return motion;
    }

    public static void setMotion(boolean value) {
        motion = value;
        // Let the player retry a backdrop that failed once, without restarting the client.
        if (value) disabled = false;
    }

    public static void toggleMotion() {
        motion = !motion;
    }

    public static void select(int index) {
        // An explicit choice is also a retry after a render error disabled the backdrop.
        disabled = false;
        int next = index >= 0 && index <= IDS.length ? index : -1;
        if (next == selected) {
            return;
        }
        releaseResident();
        selected = next;
        cachedPanorama = -1;
    }

    /**
     * First frame of a panorama, used as its thumbnail in the Extras screen. The uploaded still
     * returns null while its texture is unavailable, so the card can draw a placeholder instead
     * of asking the texture manager for a resource that does not exist.
     */
    public static Identifier preview(int index) {
        if (index == IDS.length) return VBVCustomPanorama.available() ? VBVCustomPanorama.texture() : null;
        return frame(index, 0);
    }

    /** Frees the thumbnails of panoramas that are not playing. */
    public static void releasePreviews() {
        for (int i = 0; i < IDS.length; i++) {
            if (i != selected) {
                release(frame(i, 0));
            }
        }
    }

    /**
     * Draws the selected stored backdrop and returns true, or returns false when no overlay is
     * selected so the caller can draw the vanilla 3D panorama instead. The two are never drawn
     * together: the stored frame covers the whole screen, so rendering the camera panorama underneath
     * it would only cost menu frame time.
     */
    public static boolean render(GuiGraphicsExtractor graphics, int width, int height) {
        if (disabled) return false;
        try {
            return renderInner(graphics, width, height);
        } catch (Throwable error) {
            // The caller skips the vanilla panorama when this returns true. An exception while
            // drawing the stored frame therefore used to leave the whole menu black; report it
            // once and let the caller draw the vanilla 3D panorama instead. Keep `selected` as
            // the player saved it: a transient drawing failure must not persist "none".
            disabled = true;
            System.err.println("[VBV Panorama] disabled the menu backdrop after a render error: " + error);
            try {
                releaseResident();
            } catch (Throwable cleanup) {
                System.err.println("[VBV Panorama] could not release the backdrop frames: " + cleanup);
            }
            return false;
        }
    }

    private static boolean renderInner(GuiGraphicsExtractor graphics, int width, int height) {
        if (selected == IDS.length) {
            if (!VBVCustomPanorama.available()) {
                // A saved image that can no longer be decoded must not leave "Custom upload"
                // selected with nothing drawn; fall back to the vanilla panorama.
                if (!VBVCustomPanorama.hasStored()) select(-1);
                return false;
            }
            VBVCustomPanorama.render(graphics, width, height);
            return true;
        }
        if (selected < 0 || selected >= IDS.length || COUNTS[selected] <= 0) {
            return false;
        }
        observeMenuFrameRate();
        int count = COUNTS[selected];
        long frameMs = Math.max(1L, FRAME_MS[selected]);
        long now = System.currentTimeMillis();
        int frame = motion ? (int) ((now / frameMs) % count) : 0;
        if (selected != cachedPanorama || frame != cachedFrame || cachedId == null) {
            cachedId = frame(selected, frame);
            cachedNextId = motion && count > 1 ? frame(selected, (frame + 1) % count) : null;
            cachedPanorama = selected;
            cachedFrame = frame;
            remember(cachedId);
            if (cachedNextId != null) {
                remember(cachedNextId);
            }
        }
        graphics.blit(GuiPipeline.TEXTURED, cachedId, 0, 0, 0, 0,
            width, height, width, height, width, height);
        if (cachedNextId != null) {
            // Fade the next stored frame in over this one (0 at the start of the interval, 1 at the end).
            float blend = (float) (now % frameMs) / (float) frameMs;
            graphics.blit(GuiPipeline.TEXTURED, cachedNextId, 0, 0, 0, 0,
                width, height, width, height, width, height, ARGB.white(blend));
        }
        return true;
    }

    /**
     * If the menu itself is rendering below about eight FPS while a moving backdrop is selected, hold
     * the current frame for the rest of the session. The saved Motion choice is not changed, so the
     * next launch (or the Panoramas tab) can turn it back on; this only prevents a machine that is
     * already struggling from also paying a decode, an upload and a second full-screen blend.
     */
    private static void observeMenuFrameRate() {
        long now = System.nanoTime();
        long previous = lastRenderNanos;
        lastRenderNanos = now;
        if (previous == 0L || !motion) {
            return;
        }
        long gap = now - previous;
        if (gap <= 0L || gap >= 1_000_000_000L) {
            slowMenuFrames = 0;
            return;
        }
        if (gap > 120_000_000L) {
            slowMenuFrames++;
        } else {
            slowMenuFrames = Math.max(0, slowMenuFrames - 1);
        }
        if (slowMenuFrames >= 12) {
            slowMenuFrames = 0;
            motion = false;
        }
    }

    private static Identifier frame(int index, int frame) {
        String number = Integer.toString(frame + 1);
        while (number.length() < 4) {
            number = "0" + number;
        }
        return Identifier.parse(FRAME_DIR + IDS[index] + "/frame_" + number + ".png");
    }

    /** Notes that a frame is now loaded and unloads the oldest one once the ring is full. */
    private static void remember(Identifier id) {
        for (int i = 0; i < RESIDENT; i++) {
            if (id.equals(resident[i])) {
                return;
            }
        }
        Identifier old = resident[residentPos];
        if (old != null) {
            release(old);
        }
        resident[residentPos] = id;
        residentPos = (residentPos + 1) % RESIDENT;
    }

    private static void releaseResident() {
        for (int i = 0; i < RESIDENT; i++) {
            if (resident[i] != null) {
                release(resident[i]);
                resident[i] = null;
            }
        }
        residentPos = 0;
        cachedId = null;
        cachedNextId = null;
    }

    private static void release(Identifier id) {
        try {
            Minecraft.getInstance().getTextureManager().release(id);
        } catch (RuntimeException ignored) {
            // A texture that was never loaded, or is already gone, needs no cleanup.
        }
    }
}

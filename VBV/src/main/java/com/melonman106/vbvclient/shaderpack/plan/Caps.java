package com.melonman106.vbvclient.shaderpack.plan;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * What the graphics context can do, as far as the pass plan cares: which colour formats it can render to and how many
 * draw buffers one pass may write. The runner asks the real context (by trying each format); the plan only reads this.
 * No game classes.
 */
public final class Caps {
    private final Set<String> renderable;
    public final int maxDrawBuffers;
    public final int maxTextureSize;

    public Caps(Set<String> renderable, int maxDrawBuffers, int maxTextureSize) {
        this.renderable = Collections.unmodifiableSet(new LinkedHashSet<>(renderable));
        this.maxDrawBuffers = maxDrawBuffers;
        this.maxTextureSize = maxTextureSize;
    }

    public boolean canRender(String format) {
        return renderable.contains(format);
    }

    public Set<String> renderable() {
        return renderable;
    }

    /**
     * A WebGL2 context as the specification describes it: 8-bit unsigned formats and RGB10_A2 always; the float formats with
     * {@code EXT_color_buffer_float}; RGB16F (and the 16-bit float formats) with {@code EXT_color_buffer_half_float}.
     */
    public static Caps webgl2(boolean colorBufferFloat, boolean colorBufferHalfFloat, int maxDrawBuffers) {
        Set<String> r = new LinkedHashSet<>();
        for (String n : new String[] {"RGBA8", "RGB8", "RG8", "R8", "RGB10_A2"}) r.add(n);
        if (colorBufferFloat) {
            for (String n : new String[] {"RGBA16F", "RG16F", "R16F", "RGBA32F", "RG32F", "R32F", "R11F_G11F_B10F"}) r.add(n);
        }
        if (colorBufferHalfFloat) {
            for (String n : new String[] {"RGBA16F", "RGB16F", "RG16F", "R16F"}) r.add(n);
        }
        return new Caps(r, maxDrawBuffers, 4096);
    }

    /** A browser with the usual extensions and eight draw buffers (what headless Chromium reports). */
    public static Caps typicalBrowser() {
        return webgl2(true, true, 8);
    }

    /** Only what WebGL2 promises: four draw buffers, no float buffers. */
    public static Caps core() {
        return webgl2(false, false, 4);
    }
}

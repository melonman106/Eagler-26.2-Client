package com.melonman106.vbvclient.shaderpack.plan;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The colour buffer formats a pack can ask for ({@code const int colortex0Format = RGBA16F;}) and what to use when the
 * graphics context cannot render to one. WebGL2 guarantees only a few: 8-bit unsigned (R8, RG8, RGB8, RGBA8) and RGB10_A2.
 * The float formats need {@code EXT_color_buffer_float} (RGB16F needs {@code EXT_color_buffer_half_float}), the 16-bit
 * normalised formats {@code EXT_texture_norm16}, and the signed normalised formats ({@code *_SNORM}) are not renderable at
 * all, so a pack that asks for those (Complementary does) gets a half-float buffer in their place, which holds the same
 * values and more. No game classes.
 */
public final class BufferFormat {
    private BufferFormat() {}

    /** What the values in a format look like, to tell a harmless substitution from a lossy one. */
    public enum Kind { UNORM, SNORM, FLOAT, INT, UINT }

    /** One known format. {@code name} is the OptiFine/Iris name and also the WebGL2 constant of that name. */
    public static final class Info {
        public final String name;
        public final int channels;
        public final Kind kind;
        /** Bits in a channel (for R11F_G11F_B10F, 11). */
        public final int bits;
        public final List<String> chain;

        Info(String name, int channels, Kind kind, int bits, String... chain) {
            this.name = name;
            this.channels = channels;
            this.kind = kind;
            this.bits = bits;
            this.chain = Collections.unmodifiableList(Arrays.asList(chain));
        }
    }

    private static final Map<String, Info> TABLE = new LinkedHashMap<>();

    private static void add(String name, int channels, Kind kind, int bits, String... chain) {
        List<String> full = new ArrayList<>();
        full.add(name);
        full.addAll(Arrays.asList(chain));
        TABLE.put(name, new Info(name, channels, kind, bits, full.toArray(new String[0])));
    }

    static {
        add("RGBA8", 4, Kind.UNORM, 8);
        add("RGB8", 3, Kind.UNORM, 8, "RGBA8");
        add("RG8", 2, Kind.UNORM, 8, "RGBA8");
        add("R8", 1, Kind.UNORM, 8, "RG8", "RGBA8");
        add("RGB10_A2", 4, Kind.UNORM, 10, "RGBA16F", "RGBA8");
        add("RGBA16F", 4, Kind.FLOAT, 16, "RGBA8");
        add("RGB16F", 3, Kind.FLOAT, 16, "RGBA16F", "RGBA8");
        add("RG16F", 2, Kind.FLOAT, 16, "RGBA16F", "RGBA8");
        add("R16F", 1, Kind.FLOAT, 16, "RG16F", "RGBA16F", "RGBA8");
        add("RGBA32F", 4, Kind.FLOAT, 32, "RGBA16F", "RGBA8");
        add("RGB32F", 3, Kind.FLOAT, 32, "RGBA32F", "RGBA16F", "RGBA8");
        add("RG32F", 2, Kind.FLOAT, 32, "RGBA32F", "RGBA16F", "RGBA8");
        add("R32F", 1, Kind.FLOAT, 32, "RGBA32F", "RGBA16F", "RGBA8");
        add("R11F_G11F_B10F", 3, Kind.FLOAT, 11, "RGBA16F", "RGBA8");
        // 16-bit normalised: renderable only with EXT_texture_norm16 (and RGB16 not even then); half float holds 11 bits.
        add("RGBA16", 4, Kind.UNORM, 16, "RGBA16F", "RGBA8");
        add("RGB16", 3, Kind.UNORM, 16, "RGBA16F", "RGBA8");
        add("RG16", 2, Kind.UNORM, 16, "RGBA16F", "RGBA8");
        add("R16", 1, Kind.UNORM, 16, "RGBA16F", "RGBA8");
        // Signed normalised: never renderable in WebGL2.
        add("RGBA8_SNORM", 4, Kind.SNORM, 8, "RGBA16F");
        add("RGB8_SNORM", 3, Kind.SNORM, 8, "RGBA16F");
        add("RG8_SNORM", 2, Kind.SNORM, 8, "RGBA16F");
        add("R8_SNORM", 1, Kind.SNORM, 8, "RGBA16F");
        add("RGBA16_SNORM", 4, Kind.SNORM, 16, "RGBA16F");
        add("RGB16_SNORM", 3, Kind.SNORM, 16, "RGBA16F");
        // Integer formats need integer samplers in the pack; none of the packs tried uses them, so they are not supported.
        for (String n : new String[] {"R8I", "RG8I", "RGBA8I", "R16I", "RG16I", "RGBA16I", "R32I", "RG32I", "RGBA32I"}) {
            add(n, channelsOf(n), Kind.INT, bitsOf(n));
        }
        for (String n : new String[] {"R8UI", "RG8UI", "RGBA8UI", "R16UI", "RG16UI", "RGBA16UI", "R32UI", "RG32UI", "RGBA32UI"}) {
            add(n, channelsOf(n), Kind.UINT, bitsOf(n));
        }
    }

    private static int channelsOf(String name) {
        if (name.startsWith("RGBA")) return 4;
        if (name.startsWith("RGB")) return 3;
        if (name.startsWith("RG")) return 2;
        return 1;
    }

    private static int bitsOf(String name) {
        String digits = name.replaceAll("[^0-9]", "");
        return digits.isEmpty() ? 8 : Integer.parseInt(digits);
    }

    /** The format, or null when the name is not one this table knows. */
    public static Info find(String name) {
        return name == null ? null : TABLE.get(name);
    }

    public static boolean known(String name) {
        return TABLE.containsKey(name);
    }

    /** What OptiFine uses for a buffer whose format the pack does not set. */
    public static final String DEFAULT = "RGBA8";

    /** What the choice of a format came to. */
    public static final class Choice {
        /** The format to create the buffer with. */
        public final String format;
        /** The formats tried, first the one asked for. */
        public final List<String> chain;
        /** Empty when the asked-for format is used or the substitute holds the same values; else what is lost. */
        public final String lossy;
        /** A problem to report (an unknown or unsupported name); null when none. */
        public final String problem;

        Choice(String format, List<String> chain, String lossy, String problem) {
            this.format = format;
            this.chain = chain;
            this.lossy = lossy;
            this.problem = problem;
        }
    }

    /**
     * The format to use for a pack's request. Falls through the format's chain to the first one the context can render; if
     * none can (the chain always ends in RGBA8, which every context renders, so only an empty {@code caps} gets that far),
     * RGBA8 is used.
     */
    public static Choice choose(String requested, Caps caps) {
        String want = requested == null || requested.isEmpty() ? DEFAULT : requested;
        Info info = find(want);
        if (info == null) {
            return new Choice(DEFAULT, Collections.singletonList(DEFAULT), "", "unknown buffer format " + want + ", using " + DEFAULT);
        }
        if (info.kind == Kind.INT || info.kind == Kind.UINT) {
            return new Choice(DEFAULT, Collections.singletonList(DEFAULT), "", "integer buffer format " + want + " is not supported, using " + DEFAULT);
        }
        String chosen = DEFAULT;
        for (String candidate : info.chain) {
            if (caps.canRender(candidate)) {
                chosen = candidate;
                break;
            }
        }
        return new Choice(chosen, info.chain, lossOf(info, find(chosen)), null);
    }

    private static String lossOf(Info wanted, Info got) {
        if (got == null || wanted.name.equals(got.name)) return "";
        if (wanted.kind == Kind.SNORM && got.kind == Kind.UNORM) return "values below 0 are lost";
        if (wanted.kind == Kind.FLOAT && got.kind == Kind.UNORM) return "values outside 0 to 1 are lost and precision drops to 8 bits";
        if (wanted.kind == Kind.UNORM && wanted.bits > 8 && got.kind == Kind.UNORM && got.bits < wanted.bits) return "precision drops to " + got.bits + " bits";
        if (got.channels < wanted.channels) return "channels are lost";
        if (wanted.kind == Kind.UNORM && got.kind == Kind.FLOAT && wanted.bits == 16) return "half float keeps about 11 bits of precision instead of 16";
        if (wanted.kind == Kind.FLOAT && got.kind == Kind.FLOAT && got.bits < wanted.bits) return "precision drops to " + got.bits + " bits";
        return "";
    }
}

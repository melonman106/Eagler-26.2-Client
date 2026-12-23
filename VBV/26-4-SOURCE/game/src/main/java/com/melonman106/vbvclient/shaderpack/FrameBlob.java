package com.melonman106.vbvclient.shaderpack;

/**
 * The block of numbers the game hands the page's shader pack code (hook.js) once per frame: the state of the frame in a header of
 * {@link #HEADER} numbers of 8 bytes, then the terrain draw table (per draw 8 ints and 4 floats), everything little endian.
 *
 * <p>This is the Java half of an agreement with {@code assets/vbvclient/shaderpack/hook.js}, which holds the same indexes under the
 * same names. {@code FrameBlobTests} writes a block and the layout, and {@code VBV/test/shaderpack_runner/blob_test.js} reads them
 * with hook.js and compares, so a change on one side only fails the tests. No game classes.</p>
 */
public final class FrameBlob {
    private FrameBlob() {}

    /** Numbers (of 8 bytes) in the header. */
    public static final int HEADER = 64;
    public static final int DRAW_INTS = 8;
    public static final int DRAW_FLOATS = 4;

    // header indexes (hook.js: H)
    public static final int CAM_X = 0;
    public static final int CAM_Y = 1;
    public static final int CAM_Z = 2;
    /** Vertical field of view in degrees. */
    public static final int FOV = 3;
    public static final int NEAR = 4;
    public static final int FAR = 5;
    /** The world's time of day in ticks (0 is sunrise, 6000 noon). */
    public static final int DAY_TIME = 6;
    public static final int RAIN = 7;
    public static final int THUNDER = 8;
    public static final int WETNESS = 9;
    public static final int SKY_R = 10;
    public static final int SKY_G = 11;
    public static final int SKY_B = 12;
    public static final int FOG_R = 13;
    public static final int FOG_G = 14;
    public static final int FOG_B = 15;
    /** Light at the eyes, block and sky, 0..240. */
    public static final int EYE_BLOCK = 16;
    public static final int EYE_SKY = 17;
    public static final int WIDTH = 18;
    public static final int HEIGHT = 19;
    public static final int FRAME = 20;
    /** Seconds since the last frame. */
    public static final int DT = 21;
    /** Number of draws in the table. */
    public static final int COUNT = 22;
    public static final int ATLAS_W = 23;
    public static final int ATLAS_H = 24;
    public static final int TILE = 25;
    /** 1 when the block atlas has mipmap levels. */
    public static final int ATLAS_MIP = 26;
    /** Index of the first draw that is only for the shadow maps: the draws before it also go into the picture. */
    public static final int SHADOW_FROM = 27;
    /** 1 when the pack's own sky should be drawn (the pack's sky program over a dome around the camera), 0 to keep the game's sky. */
    public static final int SKY = 28;
    /** Full days since the world started; the page takes worldDay and moonPhase (day modulo 8) from it. */
    public static final int WORLD_DAY = 29;
    /** What the camera is in: 0 none, 1 water, 2 lava, 3 powder snow (OptiFine's isEyeInWater). */
    public static final int IN_WATER = 30;
    /** 16 numbers: the view matrix with the camera's bobbing in it (rotation only), column-major. */
    public static final int VIEW = 32;
    /** 16 numbers: the game's projection (depth reversed), column-major, without the bobbing. */
    public static final int GAME_PROJ = 48;

    // per draw ints (hook.js and game.js)
    public static final int I_VBO = 0;
    public static final int I_IBO = 1;
    public static final int I_INDEX_COUNT = 2;
    public static final int I_BASE_VERTEX = 3;
    public static final int I_INDEX_BYTE_OFFSET = 4;
    public static final int I_INDEX_TYPE = 5;
    public static final int I_LAYER = 6;

    /** Layers of a draw. */
    public static final int LAYER_SOLID = 0;
    public static final int LAYER_CUTOUT = 1;
    public static final int LAYER_TRANSLUCENT = 2;

    /** Bytes of a block with this many draws. */
    public static int size(int count) {
        return HEADER * 8 + count * (DRAW_INTS * 4 + DRAW_FLOATS * 4);
    }

    /**
     * Writes a block. {@code header} has {@link #HEADER} numbers (its {@link #COUNT} entry is set here), {@code ints} and
     * {@code floats} hold at least count * 8 and count * 4 numbers.
     */
    public static byte[] encode(double[] header, int count, int[] ints, float[] floats) {
        byte[] out = new byte[size(count)];
        encodeInto(header, count, ints, floats, out);
        return out;
    }

    /** Writes a block into an existing array of at least {@link #size(int)} bytes, so a caller can reuse one buffer every frame. */
    public static void encodeInto(double[] header, int count, int[] ints, float[] floats, byte[] out) {
        if (header.length != HEADER) throw new IllegalArgumentException("the header has " + header.length + " numbers, not " + HEADER);
        if (count < 0 || ints.length < count * DRAW_INTS || floats.length < count * DRAW_FLOATS) throw new IllegalArgumentException("the table is shorter than " + count + " draws");
        if (out.length < size(count)) throw new IllegalArgumentException("the output has " + out.length + " bytes, not " + size(count));
        int p = 0;
        for (int i = 0; i < HEADER; i++) {
            double v = i == COUNT ? count : header[i];
            long bits = Double.doubleToRawLongBits(v);
            for (int b = 0; b < 8; b++) out[p++] = (byte) (bits >>> (8 * b));
        }
        for (int i = 0; i < count * DRAW_INTS; i++) {
            int v = ints[i];
            out[p++] = (byte) v;
            out[p++] = (byte) (v >>> 8);
            out[p++] = (byte) (v >>> 16);
            out[p++] = (byte) (v >>> 24);
        }
        for (int i = 0; i < count * DRAW_FLOATS; i++) {
            int v = Float.floatToRawIntBits(floats[i]);
            out[p++] = (byte) v;
            out[p++] = (byte) (v >>> 8);
            out[p++] = (byte) (v >>> 16);
            out[p++] = (byte) (v >>> 24);
        }
    }

    /** The header indexes as JSON, {"camX":0,...}, in the names hook.js uses; for the cross-language test. */
    public static String layoutJson() {
        String[] names = {"camX", "camY", "camZ", "fov", "near", "far", "dayTime", "rain", "thunder", "wetness", "skyR", "skyG", "skyB",
            "fogR", "fogG", "fogB", "eyeBlock", "eyeSky", "width", "height", "frame", "dt", "count", "atlasW", "atlasH", "tile", "atlasMip",
            "shadowFrom", "sky", "worldDay", "inWater", "view", "gameProj"};
        int[] values = {CAM_X, CAM_Y, CAM_Z, FOV, NEAR, FAR, DAY_TIME, RAIN, THUNDER, WETNESS, SKY_R, SKY_G, SKY_B, FOG_R, FOG_G, FOG_B,
            EYE_BLOCK, EYE_SKY, WIDTH, HEIGHT, FRAME, DT, COUNT, ATLAS_W, ATLAS_H, TILE, ATLAS_MIP, SHADOW_FROM, SKY, WORLD_DAY, IN_WATER, VIEW, GAME_PROJ};
        StringBuilder sb = new StringBuilder("{\"header\":").append(HEADER).append(",\"drawInts\":").append(DRAW_INTS)
            .append(",\"drawFloats\":").append(DRAW_FLOATS).append(",\"indexes\":{");
        for (int i = 0; i < names.length; i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(names[i]).append("\":").append(values[i]);
        }
        return sb.append("}}").toString();
    }
}

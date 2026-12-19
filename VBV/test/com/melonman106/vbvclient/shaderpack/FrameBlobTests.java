package com.melonman106.vbvclient.shaderpack;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Plain-JVM checks for the per-frame block the game hands hook.js: the sizes, that every number is where the layout says and
 * little endian, that the count is written by the encoder and not trusted from the header. With {@code --emit DIR} it also writes
 * a block (blob.bin), what it holds (expected.json) and the layout (layout.json) for {@code shaderpack_runner/blob_test.js},
 * which reads them with hook.js: that is what keeps the two sides of the agreement the same.
 */
public final class FrameBlobTests {
    private static int checks;
    private static int failures;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }

    /** A block with recognisable numbers everywhere. */
    private static double[] sampleHeader() {
        double[] h = new double[FrameBlob.HEADER];
        h[FrameBlob.CAM_X] = 12345678.25;
        h[FrameBlob.CAM_Y] = 64.5;
        h[FrameBlob.CAM_Z] = -9876543.125;
        h[FrameBlob.FOV] = 70;
        h[FrameBlob.NEAR] = 0.05;
        h[FrameBlob.FAR] = 512;
        h[FrameBlob.DAY_TIME] = 23999.5;
        h[FrameBlob.RAIN] = 0.75;
        h[FrameBlob.THUNDER] = 0.25;
        h[FrameBlob.WETNESS] = 0.5;
        h[FrameBlob.SKY_R] = 0.25;
        h[FrameBlob.SKY_G] = 0.5;
        h[FrameBlob.SKY_B] = 0.75;
        h[FrameBlob.FOG_R] = 0.125;
        h[FrameBlob.FOG_G] = 0.375;
        h[FrameBlob.FOG_B] = 0.625;
        h[FrameBlob.EYE_BLOCK] = 15;
        h[FrameBlob.EYE_SKY] = 240;
        h[FrameBlob.WIDTH] = 1920;
        h[FrameBlob.HEIGHT] = 1080;
        h[FrameBlob.FRAME] = 4242;
        h[FrameBlob.DT] = 0.0166;
        h[FrameBlob.COUNT] = 999; // must be replaced by the real count
        h[FrameBlob.ATLAS_W] = 1024;
        h[FrameBlob.ATLAS_H] = 512;
        h[FrameBlob.TILE] = 16;
        h[FrameBlob.ATLAS_MIP] = 1;
        h[FrameBlob.SHADOW_FROM] = 3; // the first three draws are in the picture, the rest only for shadows
        h[FrameBlob.SKY] = 1;         // the pack draws its own sky
        h[FrameBlob.WORLD_DAY] = 17338;
        h[FrameBlob.IN_WATER] = 1;
        for (int i = 0; i < 16; i++) {
            h[FrameBlob.VIEW + i] = 100 + i;
            h[FrameBlob.GAME_PROJ + i] = 200 + i * 0.5;
        }
        return h;
    }

    private static int[] sampleInts(int count) {
        int[] ints = new int[count * FrameBlob.DRAW_INTS];
        for (int i = 0; i < count; i++) {
            int o = i * FrameBlob.DRAW_INTS;
            ints[o + FrameBlob.I_VBO] = i % 3;
            ints[o + FrameBlob.I_IBO] = i % 2;
            ints[o + FrameBlob.I_INDEX_COUNT] = 6 * (i + 1);
            ints[o + FrameBlob.I_BASE_VERTEX] = 1000 * i + 7;
            ints[o + FrameBlob.I_INDEX_BYTE_OFFSET] = 4096 * i;
            ints[o + FrameBlob.I_INDEX_TYPE] = i % 2;
            ints[o + FrameBlob.I_LAYER] = i % 3;
            ints[o + 7] = -i;
        }
        return ints;
    }

    private static float[] sampleFloats(int count) {
        float[] floats = new float[count * FrameBlob.DRAW_FLOATS];
        for (int i = 0; i < count; i++) {
            floats[i * 4] = -100.5f + i;
            floats[i * 4 + 1] = 16.25f * i;
            floats[i * 4 + 2] = 1e-3f * i;
            floats[i * 4 + 3] = 0;
        }
        return floats;
    }

    public static void main(String[] args) throws Exception {
        layout();
        roundTrip();
        refusals();
        if (args.length >= 2 && args[0].equals("--emit")) emit(Paths.get(args[1]));
        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    private static void layout() {
        check(FrameBlob.HEADER == 64, "the header has 64 numbers");
        check(FrameBlob.size(0) == 512, "an empty block is the header only");
        check(FrameBlob.size(3) == 512 + 3 * 48, "each draw takes 32 + 16 bytes");
        // the indexes are distinct and inside the header, matrices included
        int[] singles = {FrameBlob.CAM_X, FrameBlob.CAM_Y, FrameBlob.CAM_Z, FrameBlob.FOV, FrameBlob.NEAR, FrameBlob.FAR, FrameBlob.DAY_TIME, FrameBlob.RAIN,
            FrameBlob.THUNDER, FrameBlob.WETNESS, FrameBlob.SKY_R, FrameBlob.SKY_G, FrameBlob.SKY_B, FrameBlob.FOG_R, FrameBlob.FOG_G, FrameBlob.FOG_B,
            FrameBlob.EYE_BLOCK, FrameBlob.EYE_SKY, FrameBlob.WIDTH, FrameBlob.HEIGHT, FrameBlob.FRAME, FrameBlob.DT, FrameBlob.COUNT, FrameBlob.ATLAS_W,
            FrameBlob.ATLAS_H, FrameBlob.TILE, FrameBlob.ATLAS_MIP, FrameBlob.SHADOW_FROM, FrameBlob.SKY, FrameBlob.WORLD_DAY, FrameBlob.IN_WATER};
        boolean[] used = new boolean[FrameBlob.HEADER];
        boolean distinct = true;
        for (int i : singles) {
            if (i < 0 || i >= FrameBlob.VIEW || used[i]) distinct = false;
            else used[i] = true;
        }
        check(distinct, "the single numbers are distinct and before the matrices");
        check(FrameBlob.VIEW + 16 <= FrameBlob.GAME_PROJ && FrameBlob.GAME_PROJ + 16 <= FrameBlob.HEADER, "the two matrices fit and do not overlap");
        check(FrameBlob.layoutJson().startsWith("{\"header\":64,"), "the layout json starts with the header size");
    }

    private static void roundTrip() {
        int count = 5;
        double[] header = sampleHeader();
        int[] ints = sampleInts(count);
        float[] floats = sampleFloats(count);
        byte[] blob = FrameBlob.encode(header, count, ints, floats);
        check(blob.length == FrameBlob.size(count), "the block has the size the layout says");
        ByteBuffer b = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN);
        boolean headerOk = true;
        for (int i = 0; i < FrameBlob.HEADER; i++) {
            double expected = i == FrameBlob.COUNT ? count : header[i];
            if (Double.doubleToLongBits(b.getDouble(i * 8)) != Double.doubleToLongBits(expected)) {
                headerOk = false;
                System.out.println("header " + i + ": " + b.getDouble(i * 8) + " expected " + expected);
            }
        }
        check(headerOk, "every header number is where it was put, little endian, with the real count");
        check(header[FrameBlob.COUNT] == 999, "the caller's header is not changed");
        boolean intsOk = true;
        for (int i = 0; i < count * FrameBlob.DRAW_INTS; i++) {
            if (b.getInt(FrameBlob.HEADER * 8 + i * 4) != ints[i]) intsOk = false;
        }
        check(intsOk, "the draw ints follow the header");
        boolean floatsOk = true;
        int base = FrameBlob.HEADER * 8 + count * FrameBlob.DRAW_INTS * 4;
        for (int i = 0; i < count * FrameBlob.DRAW_FLOATS; i++) {
            if (b.getFloat(base + i * 4) != floats[i]) floatsOk = false;
        }
        check(floatsOk, "the draw floats follow the ints");
        // a long table whose ints are negative and large survives
        int[] odd = {Integer.MIN_VALUE, Integer.MAX_VALUE, -1, 0, 255, 256, 65535, 65536};
        byte[] blob2 = FrameBlob.encode(header, 1, odd, new float[] {Float.MAX_VALUE, -0.0f, Float.MIN_VALUE, 1f});
        ByteBuffer b2 = ByteBuffer.wrap(blob2).order(ByteOrder.LITTLE_ENDIAN);
        boolean oddOk = true;
        for (int i = 0; i < odd.length; i++) if (b2.getInt(512 + i * 4) != odd[i]) oddOk = false;
        check(oddOk, "extreme ints keep their bytes");
        check(b2.getFloat(512 + 32) == Float.MAX_VALUE && Float.floatToRawIntBits(b2.getFloat(512 + 36)) == Float.floatToRawIntBits(-0.0f), "extreme floats keep their bits");
        byte[] empty = FrameBlob.encode(header, 0, new int[0], new float[0]);
        check(empty.length == 512 && ByteBuffer.wrap(empty).order(ByteOrder.LITTLE_ENDIAN).getDouble(FrameBlob.COUNT * 8) == 0, "no draws is a header with count 0");
    }

    private static void refusals() {
        boolean threw = false;
        try {
            FrameBlob.encode(new double[10], 0, new int[0], new float[0]);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check(threw, "a short header is refused");
        threw = false;
        try {
            FrameBlob.encode(sampleHeader(), 2, new int[8], new float[8]);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check(threw, "a table shorter than the count is refused");
    }

    /** The files for the JavaScript side. */
    private static void emit(Path dir) throws Exception {
        Files.createDirectories(dir);
        int count = 5;
        double[] header = sampleHeader();
        int[] ints = sampleInts(count);
        float[] floats = sampleFloats(count);
        Files.write(dir.resolve("blob.bin"), FrameBlob.encode(header, count, ints, floats));
        Files.write(dir.resolve("layout.json"), FrameBlob.layoutJson().getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder("{\"count\":").append(count).append(",\"header\":[");
        for (int i = 0; i < FrameBlob.HEADER; i++) {
            if (i > 0) sb.append(',');
            sb.append(Double.toString(i == FrameBlob.COUNT ? count : header[i]));
        }
        sb.append("],\"ints\":[");
        for (int i = 0; i < ints.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(ints[i]);
        }
        sb.append("],\"floats\":[");
        for (int i = 0; i < floats.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(Float.toString(floats[i]));
        }
        sb.append("]}");
        Files.write(dir.resolve("expected.json"), sb.toString().getBytes(StandardCharsets.UTF_8));
    }
}

package com.melonman106.vbvclient;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.zip.GZIPOutputStream;

/**
 * Plain-JVM checks for {@link VBVLitematicFile}. Each test writes a tiny .litematic file (gzip NBT)
 * in memory and reads it back, so the format is checked without the game.
 */
public final class LitematicaReaderTests {
    private static int checks;

    public static void main(String[] args) throws Exception {
        smallRegion();
        packedLayoutIsKnown();
        packedValuesAcrossLongs();
        negativeSize();
        severalRegions();
        brokenFiles();
        System.out.println("Litematica reader: " + checks + " checks passed");
    }

    // ---- tests ----

    private static void smallRegion() throws IOException {
        // 3x2x2 region, three palette entries: air, stone, oak_log[axis=y].
        int[] blocks = {
            1, 2, 0,
            0, 1, 0,
            1, 0, 0,
            0, 1, 2,
        };
        byte[] file = buildFile(new RegionSpec("main", 0, 0, 0, 3, 2, 2, blocks,
            new String[] {"minecraft:air", "minecraft:stone", "minecraft:oak_log"}));
        VBVLitematicFile.Schematic schematic = VBVLitematicFile.read(file);

        check(schematic.regions().size() == 1, "one region");
        check(schematic.sizeX() == 3 && schematic.sizeY() == 2 && schematic.sizeZ() == 2, "enclosing size 3x2x2, got "
            + schematic.sizeX() + "x" + schematic.sizeY() + "x" + schematic.sizeZ());
        check(schematic.version() == 6, "version 6, got " + schematic.version());
        check("Stone Test".equals(schematic.name()), "metadata name, got " + schematic.name());
        check(schematic.placed() == 6, "six placed blocks, got " + schematic.placed());

        VBVLitematicFile.Region region = schematic.regions().get(0);
        check(region.bits() == 2, "two bits for a three-entry palette, got " + region.bits());
        check(region.palette().size() == 3, "three palette entries");
        check("minecraft:stone".equals(region.blockAt(0, 0, 0).id()), "stone at 0,0,0");
        check(region.paletteAt(0, 0, 0) == 1, "palette index 1 at 0,0,0");
        check(region.blockAt(1, 0, 0).display().equals("minecraft:oak_log[axis=y]"),
            "log with axis at 1,0,0, got " + region.blockAt(1, 0, 0).display());
        check(region.blockAt(2, 0, 0).air(), "air at 2,0,0");
        check(region.blockAt(2, 1, 1).id().equals("minecraft:oak_log"), "log at 2,1,1");
        check(region.blockAt(0, 1, 0).id().equals("minecraft:stone"), "stone at 0,1,0");
        check(region.index(2, 1, 1) == 11, "last index is 11, got " + region.index(2, 1, 1));
        check(region.index(3, 0, 0) == -1, "out-of-range index");
        check(region.paletteAt(3, 0, 0) == -1, "out-of-range palette index");
        check(schematic.warnings().isEmpty(), "no warnings, got " + schematic.warnings());
    }

    private static void packedLayoutIsKnown() throws IOException {
        // Four palette entries need two bits. Values 0,1,2,3 in a 4x1x1 region must pack into
        // 0b11_10_01_00 = 0xE4, which pins the bit order down without trusting the writer.
        byte[] file = buildFile(new RegionSpec("layout", 0, 0, 0, 4, 1, 1, new int[] {0, 1, 2, 3},
            new String[] {"minecraft:air", "minecraft:stone", "minecraft:dirt", "minecraft:sand"}));
        VBVLitematicFile.Region region = VBVLitematicFile.read(file).regions().get(0);
        check(region.bits() == 2, "two bits for four entries, got " + region.bits());
        check(region.states().length == 1, "one long, got " + region.states().length);
        check(region.states()[0] == 0xE4L, "the packed long is 0xE4, got 0x" + Long.toHexString(region.states()[0]));
        check(region.paletteAt(0, 0, 0) == 0, "air first");
        check(region.paletteAt(3, 0, 0) == 3, "sand last");
    }

    private static void packedValuesAcrossLongs() throws IOException {
        // Five palette entries need three bits. A 5x5x5 region (125 values) sits on six longs, and
        // value 21 starts at bit 63, so it is the first value that crosses into the next long.
        int[] blocks = new int[125];
        blocks[20] = 1;
        blocks[21] = 2;
        blocks[22] = 3;
        blocks[63] = 4;
        blocks[64] = 1;
        blocks[124] = 2;
        byte[] file = buildFile(new RegionSpec("crossing", 0, 0, 0, 5, 5, 5, blocks,
            new String[] {"minecraft:air", "minecraft:stone", "minecraft:dirt", "minecraft:sand", "minecraft:gravel"}));
        VBVLitematicFile.Schematic schematic = VBVLitematicFile.read(file);
        VBVLitematicFile.Region region = schematic.regions().get(0);

        check(region.bits() == 3, "three bits for a five-entry palette, got " + region.bits());
        check(region.paletteAt(0, 0, 4) == 1, "index 20, got " + region.paletteAt(0, 0, 4));
        check(region.paletteAt(1, 0, 4) == 2, "index 21 crosses a long, got " + region.paletteAt(1, 0, 4));
        check(region.paletteAt(2, 0, 4) == 3, "index 22 follows it, got " + region.paletteAt(2, 0, 4));
        check(region.paletteAt(3, 2, 2) == 4, "index 63 is the last value of a long, got " + region.paletteAt(3, 2, 2));
        check(region.paletteAt(4, 2, 2) == 1, "index 64 is the first of the next long, got " + region.paletteAt(4, 2, 2));
        check(region.paletteAt(4, 4, 4) == 2, "last index, got " + region.paletteAt(4, 4, 4));
    }

    private static void negativeSize() throws IOException {
        // Position 4 and Size -3 mean the region runs from x=2 to x=4. The array still starts at the
        // stored position, so its first value is the block at x=4, not at x=2.
        int[] blocks = new int[12];
        blocks[0] = 1;
        byte[] file = buildFile(new RegionSpec("backwards", 4, 0, 0, -3, 2, 2, blocks,
            new String[] {"minecraft:air", "minecraft:stone"}));
        VBVLitematicFile.Schematic schematic = VBVLitematicFile.read(file);
        check(schematic.sizeX() == 3, "negative size becomes 3, got " + schematic.sizeX());
        check(schematic.minX() == 2, "smallest corner is 2, got " + schematic.minX());
        check(schematic.regions().get(0).offsetX() == 0, "the only region sits at offset 0");
        VBVLitematicFile.Region region = schematic.regions().get(0);
        check(region.index(2, 0, 0) == 0, "the far end indexes the first value, got " + region.index(2, 0, 0));
        check("minecraft:stone".equals(region.blockAt(2, 0, 0).id()),
            "block 2,0,0 is the stone stored first, got " + region.blockAt(2, 0, 0).id());
        check(region.blockAt(0, 0, 0).air(), "block 0,0,0 is the air stored last");
    }

    private static void severalRegions() throws IOException {
        // Two regions: one at 0,0,0 (3x1x1) and one at 5,2,0 (2x1x1). The union is 7x3x1.
        byte[] file = buildFile(
            new RegionSpec("left", 0, 0, 0, 3, 1, 1, new int[] {1, 0, 1},
                new String[] {"minecraft:air", "minecraft:stone"}),
            new RegionSpec("right", 5, 2, 0, 2, 1, 1, new int[] {1, 1},
                new String[] {"minecraft:air", "minecraft:dirt"}));
        VBVLitematicFile.Schematic schematic = VBVLitematicFile.read(file);
        check(schematic.regions().size() == 2, "two regions");
        check(schematic.sizeX() == 7 && schematic.sizeY() == 3, "union 7x3, got "
            + schematic.sizeX() + "x" + schematic.sizeY());
        check(schematic.regions().get(1).offsetX() == 5, "second region at x offset 5, got "
            + schematic.regions().get(1).offsetX());
        check(schematic.regions().get(1).offsetY() == 2, "second region at y offset 2, got "
            + schematic.regions().get(1).offsetY());
        check(schematic.placed() == 4, "four placed blocks, got " + schematic.placed());
    }

    private static void brokenFiles() {
        expectFailure(new byte[] {1, 2, 3, 4}, "random bytes");
        expectFailure(new byte[0], "empty bytes");

        // Valid gzip, but the NBT root is a string instead of a compound.
        try {
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            GZIPOutputStream gzip = new GZIPOutputStream(raw);
            DataOutputStream out = new DataOutputStream(gzip);
            out.writeByte(8);
            out.writeUTF("");
            out.writeUTF("not a schematic");
            out.close();
            expectFailure(raw.toByteArray(), "string root");
        } catch (IOException e) {
            throw new AssertionError("could not build the broken file", e);
        }

        // A region without BlockStates.
        try {
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            GZIPOutputStream gzip = new GZIPOutputStream(raw);
            DataOutputStream out = new DataOutputStream(gzip);
            out.writeByte(10);
            out.writeUTF("");
            intTag(out, "Version", 6);
            out.writeByte(10);
            out.writeUTF("Regions");
            out.writeByte(10);
            out.writeUTF("main");
            vecTag(out, "Position", 0, 0, 0);
            vecTag(out, "Size", 3, 1, 1);
            out.writeByte(9);
            out.writeUTF("BlockStatePalette");
            out.writeByte(10);
            out.writeInt(1);
            stringTag(out, "Name", "minecraft:stone");
            out.writeByte(0);
            out.writeByte(0);
            out.writeByte(0);
            out.writeByte(0);
            out.close();
            expectFailure(raw.toByteArray(), "missing BlockStates");
        } catch (IOException e) {
            throw new AssertionError("could not build the broken file", e);
        }
    }

    private static void expectFailure(byte[] data, String what) {
        try {
            VBVLitematicFile.read(data);
        } catch (IOException expected) {
            checks++;
            return;
        }
        throw new AssertionError(what + " should have failed to read");
    }

    // ---- a tiny .litematic writer ----

    private record RegionSpec(String name, int x, int y, int z, int sizeX, int sizeY, int sizeZ,
                              int[] blocks, String[] ids) {}

    private static byte[] buildFile(RegionSpec... regions) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        GZIPOutputStream gzip = new GZIPOutputStream(raw);
        DataOutputStream out = new DataOutputStream(gzip);
        out.writeByte(10);
        out.writeUTF("");
        intTag(out, "Version", 6);
        intTag(out, "MinecraftDataVersion", 3953);
        out.writeByte(10);
        out.writeUTF("Metadata");
        stringTag(out, "Name", "Stone Test");
        stringTag(out, "Author", "VBV tests");
        out.writeByte(0);
        out.writeByte(10);
        out.writeUTF("Regions");
        for (RegionSpec region : regions) {
            out.writeByte(10);
            out.writeUTF(region.name());
            vecTag(out, "Position", region.x(), region.y(), region.z());
            vecTag(out, "Size", region.sizeX(), region.sizeY(), region.sizeZ());
            out.writeByte(9);
            out.writeUTF("BlockStatePalette");
            out.writeByte(10);
            out.writeInt(region.ids().length);
            for (String id : region.ids()) {
                out.writeByte(8);
                out.writeUTF("Name");
                out.writeUTF(id);
                if (id.equals("minecraft:oak_log")) {
                    out.writeByte(10);
                    out.writeUTF("Properties");
                    stringTag(out, "axis", "y");
                    out.writeByte(0);
                }
                out.writeByte(0);
            }
            int volume = Math.abs(region.sizeX() * region.sizeY() * region.sizeZ());
            int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(region.ids().length - 1));
            long[] packed = pack(region.blocks(), bits, volume);
            out.writeByte(12);
            out.writeUTF("BlockStates");
            out.writeInt(packed.length);
            for (long value : packed) {
                out.writeLong(value);
            }
            out.writeByte(0);
        }
        out.writeByte(0);
        out.writeByte(0);
        out.close();
        return raw.toByteArray();
    }

    /** Packs values the way Litematica's bit array does: a value may cross a long boundary. */
    private static long[] pack(int[] values, int bits, int volume) {
        long[] out = new long[(int) (((long) volume * bits + 63L) / 64L)];
        long mask = (1L << bits) - 1L;
        for (int index = 0; index < volume; index++) {
            long value = index < values.length ? values[index] & mask : 0L;
            long startOffset = (long) index * bits;
            int startIndex = (int) (startOffset >> 6);
            int endIndex = (int) ((((long) index + 1L) * bits - 1L) >> 6);
            int startBit = (int) (startOffset & 0x3FL);
            out[startIndex] = out[startIndex] & ~(mask << startBit) | (value << startBit);
            if (startIndex != endIndex) {
                int endOffset = 64 - startBit;
                int shift = bits - endOffset;
                out[endIndex] = out[endIndex] >>> shift << shift | (value & mask) >> endOffset;
            }
        }
        return out;
    }

    private static void intTag(DataOutputStream out, String name, int value) throws IOException {
        out.writeByte(3);
        out.writeUTF(name);
        out.writeInt(value);
    }

    private static void stringTag(DataOutputStream out, String name, String value) throws IOException {
        out.writeByte(8);
        out.writeUTF(name);
        out.writeUTF(value);
    }

    private static void vecTag(DataOutputStream out, String name, int x, int y, int z) throws IOException {
        out.writeByte(10);
        out.writeUTF(name);
        intTag(out, "x", x);
        intTag(out, "y", y);
        intTag(out, "z", z);
        out.writeByte(0);
    }

    private static void check(boolean condition, String what) {
        checks++;
        if (!condition) {
            throw new AssertionError(what);
        }
    }

    private LitematicaReaderTests() {}
}

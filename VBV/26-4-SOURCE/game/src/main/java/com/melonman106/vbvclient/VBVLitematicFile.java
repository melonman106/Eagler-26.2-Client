package com.melonman106.vbvclient;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Reads a Litematica {@code .litematic} file: gzip-compressed NBT with one or more regions.
 *
 * <p>The file holds, per region, a {@code Position}, a signed {@code Size}, a
 * {@code BlockStatePalette} of block states and a {@code BlockStates} array of packed palette
 * indexes. The indexes are packed the way Litematica's own bit array packs them: the bit width is
 * {@code max(2, ceil(log2(palette size)))} and a value is allowed to cross from one long into the
 * next. The index order is {@code (y * sizeZ + z) * sizeX + x}.</p>
 *
 * <p>No game classes are used here, so the format can be tested on a plain JVM. The reader does not
 * apply Litematica's data fixers: a file saved by a much newer Minecraft keeps its block ids as
 * written, and the renderer skips a block it cannot resolve.</p>
 */
public final class VBVLitematicFile {
    public static final int MAX_REGIONS = 64;
    public static final int MAX_AXIS = 1024;
    public static final int MAX_REGION_VOLUME = 4_000_000;
    public static final int MAX_TOTAL_VOLUME = 8_000_000;
    public static final int MAX_PALETTE = 8192;
    private static final int MAX_DEPTH = 32;
    private static final int MAX_ELEMENTS = 4_000_000;
    private static final int MAX_LONGS = 4_000_000;

    /** One palette entry: a block id and its properties, sorted by name. */
    public record Block(String id, Map<String, String> properties) {
        public Block {
            properties = Collections.unmodifiableMap(new LinkedHashMap<>(properties));
        }

        /** True for the three empty block states; those are not drawn. */
        public boolean air() {
            return id.equals("minecraft:air") || id.equals("minecraft:cave_air") || id.equals("minecraft:void_air");
        }

        /** {@code facing=north,waterlogged=true}, or "" when the state has no properties. */
        public String propertyText() {
            if (properties.isEmpty()) {
                return "";
            }
            StringBuilder out = new StringBuilder();
            for (Map.Entry<String, String> entry : properties.entrySet()) {
                if (out.length() > 0) {
                    out.append(',');
                }
                out.append(entry.getKey()).append('=').append(entry.getValue());
            }
            return out.toString();
        }

        /** {@code minecraft:oak_log[facing=north]}. */
        public String display() {
            String text = propertyText();
            return text.isEmpty() ? id : id + "[" + text + "]";
        }
    }

    /**
     * One region. {@code offsetX/Y/Z} place it inside the schematic's enclosing box and
     * {@code sizeX/Y/Z} are the absolute sizes, so a file that stores a negative size reads the
     * same as one that stores the positive size.
     */
    public record Region(String name, int offsetX, int offsetY, int offsetZ, int sizeX, int sizeY, int sizeZ,
                         boolean flipX, boolean flipY, boolean flipZ,
                         List<Block> palette, long[] states, int bits, int placed) {
        public int volume() {
            return sizeX * sizeY * sizeZ;
        }

        /**
         * Index of a block inside this region, in Litematica's order. A negative stored size means the
         * array runs the other way on that axis, so the position is mirrored before the lookup; the
         * world position the caller uses is already normalised.
         */
        public int index(int x, int y, int z) {
            if (x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ) {
                return -1;
            }
            int ix = flipX ? sizeX - 1 - x : x;
            int iy = flipY ? sizeY - 1 - y : y;
            int iz = flipZ ? sizeZ - 1 - z : z;
            return (iy * sizeZ + iz) * sizeX + ix;
        }

        /** Palette index at a local position, or -1 when the position or the array is invalid. */
        public int paletteAt(int x, int y, int z) {
            int index = index(x, y, z);
            if (index < 0) {
                return -1;
            }
            int value = readPacked(states, bits, index);
            return value >= 0 && value < palette.size() ? value : -1;
        }

        /** The block at a local position, or null when the position or the palette entry is invalid. */
        public Block blockAt(int x, int y, int z) {
            int paletteIndex = paletteAt(x, y, z);
            return paletteIndex < 0 ? null : palette.get(paletteIndex);
        }
    }

    /** A whole file. Sizes are the union of the regions, and {@code minX/Y/Z} is that union's corner. */
    public record Schematic(String name, String author, String description, int version, int dataVersion,
                            int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ,
                            List<Region> regions, int placed, List<String> warnings) {
        public int volume() {
            return sizeX * sizeY * sizeZ;
        }
    }

    private VBVLitematicFile() {}

    /** Reads a gzip-compressed {@code .litematic} file from its bytes. */
    public static Schematic read(byte[] data) throws IOException {
        if (data == null || data.length == 0) {
            throw new IOException("The file is empty.");
        }
        return read(new ByteArrayInputStream(data));
    }

    /** Reads a gzip-compressed {@code .litematic} file from a stream. The stream is not closed. */
    public static Schematic read(InputStream stream) throws IOException {
        Object root;
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(stream))) {
            int type = in.readByte() & 0xFF;
            if (type != 10) {
                throw new IOException("This is not a Litematica file: the NBT root is not a compound.");
            }
            in.readUTF();
            root = readPayload(in, 10, 0);
        } catch (EOFException e) {
            throw new IOException("The file ends before its NBT data is complete.");
        } catch (java.util.zip.ZipException e) {
            throw new IOException("This is not a .litematic file: it is not gzip-compressed NBT.");
        }
        Map<String, Object> rootMap = compound(root, "root");
        List<String> warnings = new ArrayList<>();
        int version = integer(rootMap.get("Version"), 0);
        if (version == 0) {
            warnings.add("The file has no Version field; reading it as version 6.");
        }
        int dataVersion = integer(rootMap.get("MinecraftDataVersion"), 0);

        String name = "";
        String author = "";
        String description = "";
        Object metadata = rootMap.get("Metadata");
        if (metadata instanceof Map<?, ?>) {
            Map<String, Object> meta = compound(metadata, "Metadata");
            name = text(meta.get("Name"));
            author = text(meta.get("Author"));
            description = text(meta.get("Description"));
        } else {
            warnings.add("The file has no Metadata.");
        }

        Object regionsTag = rootMap.get("Regions");
        if (!(regionsTag instanceof Map<?, ?>)) {
            throw new IOException("The file has no Regions compound, so it holds no schematic.");
        }
        Map<String, Object> regionsMap = compound(regionsTag, "Regions");
        if (regionsMap.size() > MAX_REGIONS) {
            throw new IOException("The file holds " + regionsMap.size() + " regions; the limit is " + MAX_REGIONS + ".");
        }

        // First pass: normalise every region into its own local box, so the union below is the real
        // footprint even when a file stores negative sizes or regions that start away from 0,0,0.
        List<RawRegion> raw = new ArrayList<>();
        int totalVolume = 0;
        for (Map.Entry<String, Object> entry : regionsMap.entrySet()) {
            RawRegion region = readRegion(entry.getKey(), entry.getValue(), version, warnings);
            totalVolume += region.volume();
            if (totalVolume > MAX_TOTAL_VOLUME) {
                throw new IOException("The schematic is larger than " + MAX_TOTAL_VOLUME + " blocks.");
            }
            raw.add(region);
        }
        if (raw.isEmpty()) {
            throw new IOException("The file holds no regions.");
        }

        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (RawRegion region : raw) {
            minX = Math.min(minX, region.minX);
            minY = Math.min(minY, region.minY);
            minZ = Math.min(minZ, region.minZ);
            maxX = Math.max(maxX, region.minX + region.sizeX);
            maxY = Math.max(maxY, region.minY + region.sizeY);
            maxZ = Math.max(maxZ, region.minZ + region.sizeZ);
        }
        int sizeX = maxX - minX;
        int sizeY = maxY - minY;
        int sizeZ = maxZ - minZ;
        if (sizeX <= 0 || sizeY <= 0 || sizeZ <= 0) {
            throw new IOException("The schematic has an empty size.");
        }

        List<Region> regions = new ArrayList<>(raw.size());
        int placed = 0;
        for (RawRegion region : raw) {
            regions.add(new Region(region.name, region.minX - minX, region.minY - minY, region.minZ - minZ,
                region.sizeX, region.sizeY, region.sizeZ, region.flipX, region.flipY, region.flipZ,
                region.palette, region.states, region.bits, region.placed));
            placed += region.placed;
        }
        return new Schematic(name, author, description, version, dataVersion,
            minX, minY, minZ, sizeX, sizeY, sizeZ, Collections.unmodifiableList(regions), placed,
            Collections.unmodifiableList(warnings));
    }

    /** A region before it is moved into the schematic's union box. */
    private record RawRegion(String name, int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ,
                             boolean flipX, boolean flipY, boolean flipZ,
                             List<Block> palette, long[] states, int bits, int placed) {
        int volume() {
            return sizeX * sizeY * sizeZ;
        }
    }

    private static RawRegion readRegion(String name, Object value, int version, List<String> warnings)
        throws IOException {
        Map<String, Object> tag = compound(value, "region \"" + name + "\"");
        int[] position = vec(tag.get("Position"), "region \"" + name + "\" Position");
        int[] size = vec(tag.get("Size"), "region \"" + name + "\" Size");
        int sizeX = Math.abs(size[0]);
        int sizeY = Math.abs(size[1]);
        int sizeZ = Math.abs(size[2]);
        boolean flipX = size[0] < 0;
        boolean flipY = size[1] < 0;
        boolean flipZ = size[2] < 0;
        if (sizeX <= 0 || sizeY <= 0 || sizeZ <= 0) {
            throw new IOException("Region \"" + name + "\" has an empty size.");
        }
        if (sizeX > MAX_AXIS || sizeY > MAX_AXIS || sizeZ > MAX_AXIS) {
            throw new IOException("Region \"" + name + "\" is larger than " + MAX_AXIS + " blocks on one axis.");
        }
        long volume = (long) sizeX * sizeY * sizeZ;
        if (volume > MAX_REGION_VOLUME) {
            throw new IOException("Region \"" + name + "\" holds more than " + MAX_REGION_VOLUME + " blocks.");
        }
        // A negative size means the region grows the other way, so the smallest corner is not
        // always the stored position. Litematica keeps position + size - 1 as the opposite corner.
        int minX = position[0] + (size[0] < 0 ? size[0] + 1 : 0);
        int minY = position[1] + (size[1] < 0 ? size[1] + 1 : 0);
        int minZ = position[2] + (size[2] < 0 ? size[2] + 1 : 0);

        List<Block> palette = new ArrayList<>();
        Object paletteTag = tag.get("BlockStatePalette");
        if (!(paletteTag instanceof List<?>)) {
            throw new IOException("Region \"" + name + "\" has no BlockStatePalette.");
        }
        List<?> paletteList = (List<?>) paletteTag;
        if (paletteList.size() > MAX_PALETTE) {
            throw new IOException("Region \"" + name + "\" has a palette of " + paletteList.size()
                + " entries; the limit is " + MAX_PALETTE + ".");
        }
        for (int index = 0; index < paletteList.size(); index++) {
            Object entry = paletteList.get(index);
            if (!(entry instanceof Map<?, ?>)) {
                warnings.add("Region \"" + name + "\" palette entry " + index + " is not a compound; it is read as air.");
                palette.add(new Block("minecraft:air", Map.of()));
                continue;
            }
            Map<String, Object> state = compound(entry, "palette entry");
            String id = text(state.get("Name")).toLowerCase(Locale.ROOT);
            if (id.isEmpty()) {
                warnings.add("Region \"" + name + "\" palette entry " + index + " has no Name; it is read as air.");
                id = "minecraft:air";
            } else if (!id.contains(":")) {
                id = "minecraft:" + id;
            }
            Map<String, String> properties = new LinkedHashMap<>();
            Object propertiesTag = state.get("Properties");
            if (propertiesTag instanceof Map<?, ?>) {
                Map<String, Object> values = compound(propertiesTag, "properties");
                List<String> keys = new ArrayList<>(values.keySet());
                Collections.sort(keys);
                for (String key : keys) {
                    properties.put(key, text(values.get(key)));
                }
            }
            palette.add(new Block(id, properties));
        }
        if (palette.isEmpty()) {
            throw new IOException("Region \"" + name + "\" has an empty palette.");
        }

        Object statesTag = tag.get("BlockStates");
        if (!(statesTag instanceof long[])) {
            throw new IOException("Region \"" + name + "\" has no BlockStates long array.");
        }
        long[] states = (long[]) statesTag;
        int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(palette.size() - 1));
        long required = (volume * bits + 63L) / 64L;
        if (states.length < required) {
            throw new IOException("Region \"" + name + "\" says it is " + sizeX + "x" + sizeY + "x" + sizeZ
                + " but its BlockStates array is too short (" + states.length + " of " + required + " longs).");
        }
        int placed = 0;
        for (long index = 0; index < volume; index++) {
            int paletteIndex = readPackedLong(states, bits, index);
            if (paletteIndex >= 0 && paletteIndex < palette.size() && !palette.get(paletteIndex).air()) {
                placed++;
            }
        }
        if (version > 0 && version < 3) {
            warnings.add("Region \"" + name + "\" comes from a version " + version + " file; block ids may need data fixing, which this reader does not apply.");
        }
        return new RawRegion(name, minX, minY, minZ, sizeX, sizeY, sizeZ, flipX, flipY, flipZ,
            Collections.unmodifiableList(palette), states, bits, placed);
    }

    /** Reads one packed value. Values may cross a long boundary, like Litematica's own bit array. */
    public static int readPacked(long[] states, int bits, int index) {
        return readPackedLong(states, bits, index);
    }

    private static int readPackedLong(long[] states, int bits, long index) {
        if (states == null || bits <= 0 || index < 0) {
            return -1;
        }
        long startOffset = index * (long) bits;
        int startIndex = (int) (startOffset >> 6);
        int endIndex = (int) (((index + 1L) * (long) bits - 1L) >> 6);
        int startBit = (int) (startOffset & 0x3F);
        int mask = (1 << bits) - 1;
        if (startIndex < 0 || startIndex >= states.length) {
            return -1;
        }
        if (startIndex == endIndex) {
            return (int) (states[startIndex] >>> startBit) & mask;
        }
        if (endIndex >= states.length) {
            return -1;
        }
        int endOffset = 64 - startBit;
        return (int) ((states[startIndex] >>> startBit | states[endIndex] << endOffset) & (long) mask);
    }

    // ---- NBT ----

    private static Object readPayload(DataInputStream in, int type, int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new IOException("The NBT data is nested too deeply.");
        }
        switch (type) {
            case 0:
                return null;
            case 1:
                return in.readByte();
            case 2:
                return in.readShort();
            case 3:
                return in.readInt();
            case 4:
                return in.readLong();
            case 5:
                return in.readFloat();
            case 6:
                return in.readDouble();
            case 7: {
                int length = readLength(in);
                byte[] bytes = new byte[length];
                in.readFully(bytes);
                return bytes;
            }
            case 8:
                return in.readUTF();
            case 9: {
                int elementType = in.readByte() & 0xFF;
                int length = readLength(in);
                List<Object> list = new ArrayList<>(Math.min(length, 1024));
                for (int index = 0; index < length; index++) {
                    list.add(readPayload(in, elementType, depth + 1));
                }
                return list;
            }
            case 10: {
                Map<String, Object> map = new LinkedHashMap<>();
                while (true) {
                    int tagType = in.readByte() & 0xFF;
                    if (tagType == 0) {
                        return map;
                    }
                    String name = in.readUTF();
                    map.put(name, readPayload(in, tagType, depth + 1));
                }
            }
            case 11: {
                int length = readLength(in);
                int[] values = new int[length];
                for (int index = 0; index < length; index++) {
                    values[index] = in.readInt();
                }
                return values;
            }
            case 12: {
                int length = readLength(in);
                if (length > MAX_LONGS) {
                    throw new IOException("The file holds a long array of " + length + " entries; the limit is " + MAX_LONGS + ".");
                }
                long[] values = new long[length];
                for (int index = 0; index < length; index++) {
                    values[index] = in.readLong();
                }
                return values;
            }
            default:
                throw new IOException("The file uses an unknown NBT tag type " + type + ".");
        }
    }

    private static int readLength(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0) {
            throw new IOException("The file has a negative NBT length.");
        }
        if (length > MAX_ELEMENTS) {
            throw new IOException("The file has an NBT list of " + length + " entries; the limit is " + MAX_ELEMENTS + ".");
        }
        return length;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> compound(Object value, String what) throws IOException {
        if (!(value instanceof Map<?, ?>)) {
            throw new IOException("The " + what + " is not an NBT compound.");
        }
        return (Map<String, Object>) value;
    }

    private static int integer(Object value, int fallback) {
        return value instanceof Number ? ((Number) value).intValue() : fallback;
    }

    private static String text(Object value) {
        return value instanceof String ? ((String) value).trim() : "";
    }

    /** Position / Size: a compound {@code {x,y,z}} or, in older files, a list of three ints. */
    private static int[] vec(Object value, String what) throws IOException {
        if (value instanceof Map<?, ?>) {
            Map<String, Object> map = compound(value, what);
            return new int[] {integer(map.get("x"), 0), integer(map.get("y"), 0), integer(map.get("z"), 0)};
        }
        if (value instanceof List<?>) {
            List<?> list = (List<?>) value;
            if (list.size() == 3) {
                return new int[] {integer(list.get(0), 0), integer(list.get(1), 0), integer(list.get(2), 0)};
            }
        }
        throw new IOException("The " + what + " is not an x/y/z compound.");
    }
}

package com.melonman106.vbvclient;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.CRC32;

/**
 * The file the storage folder keeps for one world backup.
 *
 * <p>A backup is the world's own files, packed into one container with a short header. The header
 * carries the world name, the time and a format number, so a restore can refuse a file from a newer
 * build and a damaged file, and so the file names itself when the player picks it in the Worlds
 * screen:</p>
 *
 * <pre>
 *   0  "VBVWORLD"          8 bytes, magic
 *   8  int16  format       2 = this build
 *  10  int32  name length  UTF-8 bytes, 1..96
 *  14  name               UTF-8
 *   -  int64  created at   epoch milliseconds
 *   -  int32  file count   1..20000
 *   -  per file: int32 path length, path UTF-8, int32 data length, data
 *   -  int32  CRC32        of the file table
 * </pre>
 *
 * <p>No game classes are used here, so a plain-JVM test reads and writes it without Minecraft. The
 * paths are relative to the world folder and use {@code /}. A path that climbs out of the folder is
 * refused on write and on read, so a damaged file cannot write outside the world it restores.</p>
 */
public final class VBVWorldArchive {
    /** The format this build writes and the newest one it reads. */
    public static final int FORMAT_VERSION = 2;
    /** The file suffix in {@code Worlds/}. */
    public static final String EXTENSION = ".vbvworld";
    /** The longest world name the header carries, in UTF-8 bytes. */
    public static final int MAX_NAME_BYTES = 96;
    /** The most files one world may contain. A 26.2 world has a few hundred. */
    public static final int MAX_FILES = 20_000;
    /** The longest relative path one entry may carry. */
    public static final int MAX_PATH_BYTES = 512;
    /**
     * The largest world the archive accepts, in bytes of file data. The whole file is held in the tab
     * while it is written or restored, and the tab's heap is about 2 GB, so 256 MB leaves room for the
     * copy.
     */
    public static final long MAX_PAYLOAD = 256L * 1024 * 1024;

    private static final byte[] MAGIC = {'V', 'B', 'V', 'W', 'O', 'R', 'L', 'D'};
    private static final int MIN_LENGTH = MAGIC.length + 2 + 4 + 1 + 8 + 4 + 4;

    private VBVWorldArchive() {}

    /** One file inside a world: a relative path with {@code /} separators, and its bytes. */
    public record FileEntry(String path, byte[] data) {}

    /** One world backup: the level name, when it was taken and every file of the world. */
    public record World(String name, long createdAt, List<FileEntry> files) {}

    /** A file that is not a backup this build can restore. The message is shown to the player. */
    public static final class ArchiveException extends Exception {
        private static final long serialVersionUID = 1L;

        public ArchiveException(String message) {
            super(message);
        }
    }

    /** Packs one world. The file data is copied into the new array. */
    public static byte[] pack(String name, long createdAt, List<FileEntry> files) throws ArchiveException {
        String clean = cleanName(name);
        byte[] nameBytes = clean.getBytes(StandardCharsets.UTF_8);
        if (nameBytes.length == 0 || nameBytes.length > MAX_NAME_BYTES) {
            throw new ArchiveException("The world name does not fit in a backup file.");
        }
        if (files == null || files.isEmpty()) {
            throw new ArchiveException("The world is empty, so there is nothing to restore.");
        }
        if (files.size() > MAX_FILES) {
            throw new ArchiveException("This world has more than " + MAX_FILES + " files.");
        }
        Set<String> seen = new HashSet<>();
        long total = 0;
        for (FileEntry file : files) {
            if (file == null || file.data() == null) {
                throw new ArchiveException("This world has a file with no data.");
            }
            String path = checkPath(file.path());
            if (!seen.add(path)) {
                throw new ArchiveException("This world has two files named " + path + ".");
            }
            total += file.data().length;
            if (total > MAX_PAYLOAD) {
                throw new ArchiveException("This world is larger than the 256 MB backup limit.");
            }
        }
        long tableLength = 0;
        for (FileEntry file : files) {
            tableLength += 4 + file.path().getBytes(StandardCharsets.UTF_8).length + 4 + file.data().length;
        }
        if (tableLength > Integer.MAX_VALUE - 64) {
            throw new ArchiveException("This world is larger than the 256 MB backup limit.");
        }
        byte[] out = new byte[MAGIC.length + 2 + 4 + nameBytes.length + 8 + 4 + (int) tableLength + 4];
        int at = 0;
        System.arraycopy(MAGIC, 0, out, at, MAGIC.length);
        at += MAGIC.length;
        at = writeShort(out, at, FORMAT_VERSION);
        at = writeInt(out, at, nameBytes.length);
        System.arraycopy(nameBytes, 0, out, at, nameBytes.length);
        at += nameBytes.length;
        at = writeLong(out, at, createdAt);
        at = writeInt(out, at, files.size());
        for (FileEntry file : files) {
            byte[] path = file.path().getBytes(StandardCharsets.UTF_8);
            at = writeInt(out, at, path.length);
            System.arraycopy(path, 0, out, at, path.length);
            at += path.length;
            at = writeInt(out, at, file.data().length);
            System.arraycopy(file.data(), 0, out, at, file.data().length);
            at += file.data().length;
        }
        CRC32 crc = new CRC32();
        crc.update(out, MAGIC.length + 2 + 4 + nameBytes.length + 8, (int) tableLength + 4);
        writeInt(out, at, (int) crc.getValue());
        return out;
    }

    /** Reads one backup, or throws with the reason it cannot be restored. */
    public static World unpack(byte[] data) throws ArchiveException {
        if (data == null || data.length < MIN_LENGTH) {
            throw new ArchiveException("This file is too short to be a VBV world backup.");
        }
        for (int i = 0; i < MAGIC.length; i++) {
            if (data[i] != MAGIC[i]) {
                throw new ArchiveException("This is not a VBV world backup file.");
            }
        }
        int at = MAGIC.length;
        int version = readShort(data, at);
        at += 2;
        if (version < 1) {
            throw new ArchiveException("This backup has no usable format version.");
        }
        if (version > FORMAT_VERSION) {
            throw new ArchiveException("This backup was written by a newer VBV build (format " + version
                + "). This build reads format " + FORMAT_VERSION + " and older.");
        }
        if (version < FORMAT_VERSION) {
            throw new ArchiveException("This backup uses the older single-file format, which this build cannot"
                + " restore. Back the world up again.");
        }
        int nameLength = readInt(data, at);
        at += 4;
        if (nameLength <= 0 || nameLength > MAX_NAME_BYTES || at + nameLength + 8 + 4 + 4 > data.length) {
            throw new ArchiveException("This world backup is truncated.");
        }
        String name = new String(data, at, nameLength, StandardCharsets.UTF_8);
        at += nameLength;
        long createdAt = readLong(data, at);
        at += 8;
        int count = readInt(data, at);
        at += 4;
        if (count <= 0 || count > MAX_FILES) {
            throw new ArchiveException("This world backup has no usable file list.");
        }
        List<FileEntry> files = new ArrayList<>(Math.min(count, 4096));
        List<String> paths = new ArrayList<>(Math.min(count, 4096));
        Set<String> seen = new HashSet<>();
        long total = 0;
        int tableStart = at;
        for (int index = 0; index < count; index++) {
            if (at + 4 > data.length) {
                throw new ArchiveException("This world backup is truncated.");
            }
            int pathLength = readInt(data, at);
            at += 4;
            if (pathLength <= 0 || pathLength > MAX_PATH_BYTES || at + pathLength + 4 > data.length) {
                throw new ArchiveException("This world backup is truncated or has an unusable path.");
            }
            String rawPath = new String(data, at, pathLength, StandardCharsets.UTF_8);
            at += pathLength;
            int length = readInt(data, at);
            at += 4;
            if (length < 0 || at + (long) length > data.length) {
                throw new ArchiveException("This world backup is truncated.");
            }
            total += length;
            if (total > MAX_PAYLOAD) {
                throw new ArchiveException("This world backup is larger than the 256 MB limit.");
            }
            String path = checkPath(rawPath);
            if (!seen.add(path)) {
                throw new ArchiveException("This world backup has two files named " + path + ".");
            }
            byte[] bytes = new byte[length];
            System.arraycopy(data, at, bytes, 0, length);
            at += length;
            files.add(new FileEntry(path, bytes));
            paths.add(path);
        }
        if (at + 4 != data.length) {
            throw new ArchiveException("This world backup is truncated or has extra bytes.");
        }
        CRC32 crc = new CRC32();
        crc.update(data, tableStart - 4, at - (tableStart - 4));
        if ((int) crc.getValue() != readInt(data, at)) {
            throw new ArchiveException("This world backup is damaged (checksum mismatch).");
        }
        if (name.isBlank()) {
            throw new ArchiveException("This world backup has no world name.");
        }
        return new World(name, createdAt, List.copyOf(files));
    }

    /** The file name in {@code Worlds/} for a level name. Unsafe characters become {@code _}. */
    public static String fileName(String name) {
        String clean = cleanName(name);
        if (clean.length() > 64) clean = clean.substring(0, 64).trim();
        if (clean.isEmpty()) clean = "world";
        return clean + EXTENSION;
    }

    /** The level name without a path, limited to characters a folder accepts on every system. */
    static String cleanName(String name) {
        if (name == null) return "";
        String clean = name.replaceAll("[^A-Za-z0-9._() -]", "_").replaceAll("\\s+", " ").trim();
        while (clean.startsWith(".")) clean = clean.substring(1).trim();
        return clean;
    }

    /** The world name a backup file is expected to carry; used only for display when a read fails. */
    static String displayName(String fileName) {
        if (fileName == null) return "world";
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(EXTENSION)) return fileName.substring(0, fileName.length() - EXTENSION.length());
        return fileName;
    }

    /** True when a relative path stays inside the world folder and has a name. */
    static boolean safePath(String path) {
        if (path == null || path.isEmpty() || path.length() > MAX_PATH_BYTES) return false;
        if (path.startsWith("/") || path.indexOf('\\') >= 0 || path.indexOf(':') >= 0) return false;
        String[] parts = path.split("/", -1);
        for (String part : parts) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) return false;
        }
        return true;
    }

    private static String checkPath(String path) throws ArchiveException {
        if (!safePath(path)) {
            throw new ArchiveException("This world backup contains an unsafe file path.");
        }
        return path;
    }

    private static int writeShort(byte[] out, int at, int value) {
        out[at] = (byte) (value >>> 8);
        out[at + 1] = (byte) value;
        return at + 2;
    }

    private static int writeInt(byte[] out, int at, int value) {
        out[at] = (byte) (value >>> 24);
        out[at + 1] = (byte) (value >>> 16);
        out[at + 2] = (byte) (value >>> 8);
        out[at + 3] = (byte) value;
        return at + 4;
    }

    private static int writeLong(byte[] out, int at, long value) {
        for (int i = 7; i >= 0; i--) out[at + (7 - i)] = (byte) (value >>> (i * 8));
        return at + 8;
    }

    private static int readShort(byte[] data, int at) {
        return ((data[at] & 0xFF) << 8) | (data[at + 1] & 0xFF);
    }

    private static int readInt(byte[] data, int at) {
        return ((data[at] & 0xFF) << 24) | ((data[at + 1] & 0xFF) << 16)
            | ((data[at + 2] & 0xFF) << 8) | (data[at + 3] & 0xFF);
    }

    private static long readLong(byte[] data, int at) {
        long value = 0L;
        for (int i = 0; i < 8; i++) value = (value << 8) | (data[at + i] & 0xFFL);
        return value;
    }
}

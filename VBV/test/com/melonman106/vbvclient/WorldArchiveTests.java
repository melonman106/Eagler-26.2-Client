package com.melonman106.vbvclient;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Plain-JVM checks for the world backup file. No game classes are needed. */
public final class WorldArchiveTests {
    private static int checks;

    private WorldArchiveTests() {}

    public static void main(String[] args) throws Exception {
        byte[] levelDat = new byte[2048];
        for (int i = 0; i < levelDat.length; i++) levelDat[i] = (byte) (i * 31);
        byte[] region = new byte[4096];
        for (int i = 0; i < region.length; i++) region[i] = (byte) (255 - (i % 251));
        List<VBVWorldArchive.FileEntry> files = new ArrayList<>();
        files.add(new VBVWorldArchive.FileEntry("level.dat", levelDat));
        files.add(new VBVWorldArchive.FileEntry("region/r.0.0.mca", region));
        files.add(new VBVWorldArchive.FileEntry("data/empty", new byte[0]));

        byte[] file = VBVWorldArchive.pack("My World (1)", 1_700_000_000_000L, files);
        VBVWorldArchive.World world = VBVWorldArchive.unpack(file);
        check("the name survives the round trip", "My World (1)".equals(world.name()));
        check("the timestamp survives the round trip", world.createdAt() == 1_700_000_000_000L);
        check("every file survives the round trip", world.files().size() == 3);
        check("the level data survives", Arrays.equals(levelDat, world.files().get(0).data()));
        check("a nested path survives", "region/r.0.0.mca".equals(world.files().get(1).path()));
        check("the region survives", Arrays.equals(region, world.files().get(1).data()));
        check("an empty file survives", world.files().get(2).data().length == 0);
        check("the file starts with the magic",
            new String(file, 0, 8, StandardCharsets.US_ASCII).equals("VBVWORLD"));
        check("the format number is written", ((file[8] & 0xFF) << 8 | (file[9] & 0xFF)) == VBVWorldArchive.FORMAT_VERSION);

        byte[] newer = file.clone();
        newer[8] = 0;
        newer[9] = (byte) (VBVWorldArchive.FORMAT_VERSION + 1);
        expectRefused("a newer format is refused", newer, "newer");

        byte[] older = file.clone();
        older[8] = 0;
        older[9] = 1;
        expectRefused("the old single-file format is refused", older, "older");

        byte[] zeroVersion = file.clone();
        zeroVersion[8] = 0;
        zeroVersion[9] = 0;
        expectRefused("format 0 is refused", zeroVersion, "format");

        byte[] notBackup = file.clone();
        notBackup[0] = 'X';
        expectRefused("another file is refused", notBackup, "not a VBV");

        expectRefused("an empty file is refused", new byte[0], "short");

        byte[] truncated = Arrays.copyOf(file, file.length - 10);
        expectRefused("a truncated file is refused", truncated, "truncated");

        byte[] damaged = file.clone();
        damaged[damaged.length / 2] ^= 0x5A;
        expectRefused("a damaged file is refused", damaged, "damaged");

        byte[] checksum = file.clone();
        checksum[checksum.length - 1] = (byte) (checksum[checksum.length - 1] ^ 0xFF);
        expectRefused("a damaged checksum is refused", checksum, "checksum");

        byte[] extra = Arrays.copyOf(file, file.length + 1);
        expectRefused("extra bytes are refused", extra, "truncated");

        expectPackRefused("an empty world is refused", "world", 0L, List.of(), "empty");
        expectPackRefused("a name longer than 96 bytes is refused", "w".repeat(97), 0L, files, "name");
        List<VBVWorldArchive.FileEntry> duplicate = List.of(
            new VBVWorldArchive.FileEntry("level.dat", new byte[] {1}),
            new VBVWorldArchive.FileEntry("level.dat", new byte[] {2}));
        expectPackRefused("two files with one name are refused", "world", 0L, duplicate, "two files");
        List<VBVWorldArchive.FileEntry> escape = List.of(new VBVWorldArchive.FileEntry("../evil", new byte[] {1}));
        expectPackRefused("a path outside the world is refused", "world", 0L, escape, "unsafe");
        List<VBVWorldArchive.FileEntry> absolute = List.of(new VBVWorldArchive.FileEntry("/etc/passwd", new byte[] {1}));
        expectPackRefused("an absolute path is refused", "world", 0L, absolute, "unsafe");
        List<VBVWorldArchive.FileEntry> backslash = List.of(new VBVWorldArchive.FileEntry("a\\b", new byte[] {1}));
        expectPackRefused("a backslash path is refused", "world", 0L, backslash, "unsafe");

        check("a plain relative path is safe", VBVWorldArchive.safePath("region/r.0.0.mca"));
        check("an empty part is unsafe", !VBVWorldArchive.safePath("region//r.0.0.mca"));
        check("a dot part is unsafe", !VBVWorldArchive.safePath("./level.dat"));
        check("a dot-dot part is unsafe", !VBVWorldArchive.safePath("a/../b"));

        check("the file name keeps letters and spaces",
            VBVWorldArchive.fileName("My World").equals("My World.vbvworld"));
        check("the file name replaces unsafe characters",
            VBVWorldArchive.fileName("a/b:c*d").equals("a_b_c_d.vbvworld"));
        check("an empty name becomes world", VBVWorldArchive.fileName("").equals("world.vbvworld"));
        check("a hidden name loses its dots", VBVWorldArchive.fileName("...secret").equals("secret.vbvworld"));
        check("a very long name is cut",
            VBVWorldArchive.fileName("n".repeat(200)).length() == 64 + VBVWorldArchive.EXTENSION.length());
        check("a display name drops the suffix",
            VBVWorldArchive.displayName("Sky Block.vbvworld").equals("Sky Block"));

        System.out.println(checks + " world backup checks passed");
    }

    private static void expectRefused(String what, byte[] data, String word) {
        try {
            VBVWorldArchive.unpack(data);
            throw new AssertionError("FAILED: " + what);
        } catch (VBVWorldArchive.ArchiveException e) {
            check(what + " (" + e.getMessage() + ")",
                e.getMessage().toLowerCase().contains(word.toLowerCase()));
        }
    }

    private static void expectPackRefused(String what, String name, long at,
                                          List<VBVWorldArchive.FileEntry> files, String word) {
        try {
            VBVWorldArchive.pack(name, at, files);
            throw new AssertionError("FAILED: " + what);
        } catch (VBVWorldArchive.ArchiveException e) {
            check(what + " (" + e.getMessage() + ")",
                e.getMessage().toLowerCase().contains(word.toLowerCase()));
        }
    }

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + what);
    }
}

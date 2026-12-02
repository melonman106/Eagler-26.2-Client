package com.melonman106.vbvclient.shaderpack;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Reads a shader pack {@code .zip} in memory and keeps the files of its {@code shaders/} folder. Nothing is written to disk
 * and nothing in the zip is run. A pack made by zipping a folder (everything inside one top-level folder) works too.
 */
public final class ZipPack {
    public static final int MAX_ZIP_BYTES = 64 * 1024 * 1024;
    public static final int MAX_ENTRIES = 20000;
    public static final int MAX_ENTRY_BYTES = 16 * 1024 * 1024;
    public static final int MAX_TOTAL_BYTES = 128 * 1024 * 1024;

    private ZipPack() {}

    public static final class Result {
        /** The files of the pack's shaders folder, paths relative to it. */
        public final PackSource.Memory shaders;
        /** The folder the pack sat in inside the zip ("" when the zip's top level held "shaders/"). */
        public final String root;
        /** Entries that were skipped (unsafe path, duplicate) with the reason. */
        public final List<String> skipped;

        Result(PackSource.Memory shaders, String root, List<String> skipped) {
            this.shaders = shaders;
            this.root = root;
            this.skipped = skipped;
        }
    }

    public static Result read(byte[] zip) {
        if (zip == null || zip.length == 0) throw new ShaderPackException("The file is empty.");
        if (zip.length > MAX_ZIP_BYTES) throw new ShaderPackException("The zip is larger than " + (MAX_ZIP_BYTES / (1024 * 1024)) + " MiB.");
        TreeMap<String, byte[]> all = new TreeMap<>();
        List<String> skipped = new ArrayList<>();
        long total = 0;
        int entries = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                if (++entries > MAX_ENTRIES) throw new ShaderPackException("The zip has more than " + MAX_ENTRIES + " files.");
                String path = PackSource.clean(entry.getName());
                if (path == null) {
                    skipped.add(entry.getName() + " (unsafe path)");
                    continue;
                }
                byte[] bytes = readLimited(in, MAX_ENTRY_BYTES, path);
                total += bytes.length;
                if (total > MAX_TOTAL_BYTES) throw new ShaderPackException("The zip unpacks to more than " + (MAX_TOTAL_BYTES / (1024 * 1024)) + " MiB.");
                if (all.putIfAbsent(path, bytes) != null) skipped.add(path + " (duplicate)");
            }
        } catch (IOException | IllegalArgumentException e) {
            throw new ShaderPackException("Not a readable zip: " + e.getMessage());
        }

        // Where is the shaders folder: at the top, or inside exactly one folder.
        TreeSet<String> roots = new TreeSet<>();
        for (String path : all.keySet()) {
            if (path.startsWith("shaders/")) {
                roots.add("");
            } else {
                int slash = path.indexOf('/');
                if (slash > 0 && path.startsWith("shaders/", slash + 1)) roots.add(path.substring(0, slash + 1));
            }
        }
        if (roots.isEmpty()) throw new ShaderPackException("There is no shaders folder in this zip.");
        if (roots.size() > 1 && !roots.contains("")) throw new ShaderPackException("The zip has several folders that each hold a shaders folder.");
        String root = roots.contains("") ? "" : roots.first();
        String prefix = root + "shaders/";
        PackSource.Memory shaders = new PackSource.Memory();
        for (var e : all.entrySet()) {
            if (e.getKey().startsWith(prefix)) shaders.put(e.getKey().substring(prefix.length()), e.getValue());
        }
        if (shaders.paths().isEmpty()) throw new ShaderPackException("The shaders folder is empty.");
        return new Result(shaders, root, skipped);
    }

    private static byte[] readLimited(InputStream in, int limit, String path) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int n;
        while ((n = in.read(buffer)) > 0) {
            out.write(buffer, 0, n);
            if (out.size() > limit) throw new ShaderPackException(path + " is larger than " + (limit / (1024 * 1024)) + " MiB.");
        }
        return out.toByteArray();
    }
}

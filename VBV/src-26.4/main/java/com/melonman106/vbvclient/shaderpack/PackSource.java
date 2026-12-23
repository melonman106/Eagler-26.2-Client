package com.melonman106.vbvclient.shaderpack;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The files of a shader pack's {@code shaders/} folder, by path relative to that folder (forward slashes, no leading
 * slash, case-sensitive). No game classes: the reader, the preprocessor and the option code only see this interface.
 */
public interface PackSource {
    /** The file's bytes, or null when there is no such file. */
    byte[] read(String path);

    /** Every path, sorted. */
    Set<String> paths();

    default boolean exists(String path) {
        return paths().contains(path);
    }

    /** The file as UTF-8 text, or null when there is no such file. */
    default String text(String path) {
        byte[] bytes = read(path);
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    /** A pack held in memory. */
    final class Memory implements PackSource {
        private final Map<String, byte[]> files = new TreeMap<>();

        public Memory put(String path, byte[] bytes) {
            String clean = clean(path);
            if (clean == null) throw new IllegalArgumentException("bad path: " + path);
            files.put(clean, bytes);
            return this;
        }

        public Memory put(String path, String text) {
            return put(path, text.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public byte[] read(String path) {
            return files.get(path);
        }

        @Override
        public Set<String> paths() {
            return Collections.unmodifiableSet(files.keySet());
        }
    }

    /**
     * Cleans a path: backslashes become slashes, leading "./" and "/" go, and the path is refused (null) when it is empty,
     * contains ".." or NUL, or is very long.
     */
    static String clean(String path) {
        if (path == null) return null;
        String p = path.replace('\\', '/');
        while (p.startsWith("./")) p = p.substring(2);
        while (p.startsWith("/")) p = p.substring(1);
        if (p.isEmpty() || p.length() > 240 || p.indexOf('\0') >= 0) return null;
        for (String part : p.split("/", -1)) {
            if (part.equals("..") || part.isEmpty()) return null;
        }
        return p;
    }
}

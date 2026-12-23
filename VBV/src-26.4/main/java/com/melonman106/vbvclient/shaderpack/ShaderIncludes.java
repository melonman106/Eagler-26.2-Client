package com.melonman106.vbvclient.shaderpack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Expands {@code #include "path"} in a shader source into one text. A path that starts with {@code /} is relative to the
 * shaders folder, any other path to the folder of the file that includes it. This is plain text work, as in the usual
 * shader loaders: includes are expanded wherever they stand, even inside {@code #if}, and the same file may be included
 * more than once (a file protects itself with its own {@code #ifndef}). No game classes.
 *
 * <p>The result has a {@link SourceMap}, so a compiler's error line in the expanded text can be shown as a file and line
 * of the pack. A missing file, a cycle, too deep nesting or too much text is a problem; the include line is then left
 * out and the rest still expands.</p>
 */
public final class ShaderIncludes {
    public static final int MAX_DEPTH = 16;
    public static final int MAX_CHARS = 4 * 1024 * 1024;

    private ShaderIncludes() {}

    /** Where each line of the expanded text came from. */
    public static final class SourceMap {
        private final List<String> files = new ArrayList<>();
        private final List<Integer> fileIndex = new ArrayList<>();
        private final List<Integer> fileLine = new ArrayList<>();
        private final Map<String, Integer> indexOf = new HashMap<>();

        void add(String file, int line) {
            Integer i = indexOf.get(file);
            if (i == null) {
                i = files.size();
                files.add(file);
                indexOf.put(file, i);
            }
            fileIndex.add(i);
            fileLine.add(line);
        }

        public int lines() {
            return fileIndex.size();
        }

        /** The file of the 1-based line of the expanded text, or null when out of range. */
        public String file(int line) {
            return line >= 1 && line <= fileIndex.size() ? files.get(fileIndex.get(line - 1)) : null;
        }

        /** The 1-based line inside that file, or 0 when out of range. */
        public int line(int line) {
            return line >= 1 && line <= fileLine.size() ? fileLine.get(line - 1) : 0;
        }

        public String describe(int line) {
            String f = file(line);
            return f == null ? "line " + line : f + ":" + line(line);
        }
    }

    public static final class Expanded {
        public final String text;
        public final SourceMap map;
        public final List<String> problems;
        /** Every file that went into the text, the entry file first. */
        public final List<String> files;

        Expanded(String text, SourceMap map, List<String> problems, List<String> files) {
            this.text = text;
            this.map = map;
            this.problems = problems;
            this.files = files;
        }
    }

    public static Expanded expand(PackSource source, String entry) {
        List<String> problems = new ArrayList<>();
        List<String> used = new ArrayList<>();
        SourceMap map = new SourceMap();
        StringBuilder out = new StringBuilder();
        if (!source.exists(entry)) {
            problems.add(entry + ": no such file");
            return new Expanded("", map, problems, used);
        }
        expandInto(source, entry, new ArrayList<>(), out, map, problems, used, new HashMap<>());
        return new Expanded(out.toString(), map, problems, used);
    }

    private static void expandInto(PackSource source, String path, List<String> stack, StringBuilder out, SourceMap map,
                                   List<String> problems, List<String> used, Map<String, String[]> cache) {
        if (!used.contains(path)) used.add(path);
        stack.add(path);
        String[] lines = cache.get(path);
        if (lines == null) {
            String text = source.text(path);
            if (text != null && text.startsWith("﻿")) text = text.substring(1);
            lines = (text == null ? "" : text).split("\n", -1);
            cache.put(path, lines);
        }
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
            String target = includeTarget(line);
            if (target == null) {
                append(out, map, line, path, i + 1, problems);
                continue;
            }
            String here = path + ":" + (i + 1);
            String resolved = resolve(path, target);
            if (resolved == null) {
                problems.add(here + ": bad include path \"" + target + "\"");
            } else if (stack.contains(resolved)) {
                problems.add(here + ": " + resolved + " includes itself");
            } else if (stack.size() >= MAX_DEPTH) {
                problems.add(here + ": includes nest deeper than " + MAX_DEPTH);
            } else if (!source.exists(resolved)) {
                problems.add(here + ": missing include " + resolved);
            } else {
                expandInto(source, resolved, stack, out, map, problems, used, cache);
            }
            if (out.length() > MAX_CHARS) {
                problems.add(here + ": the expanded text is larger than " + (MAX_CHARS / (1024 * 1024)) + " MiB");
                break;
            }
        }
        stack.remove(stack.size() - 1);
    }

    private static void append(StringBuilder out, SourceMap map, String line, String file, int number, List<String> problems) {
        if (out.length() > MAX_CHARS) return;
        out.append(line).append('\n');
        map.add(file, number);
    }

    /** The quoted path of an include line, or null when the line is not one. */
    static String includeTarget(String line) {
        String t = line.trim();
        if (!t.startsWith("#")) return null;
        t = t.substring(1).trim();
        if (!t.startsWith("include")) return null;
        t = t.substring("include".length());
        if (!t.isEmpty() && (Character.isLetterOrDigit(t.charAt(0)) || t.charAt(0) == '_')) return null;
        t = t.trim();
        if (t.length() < 2 || t.charAt(0) != '"') return null;
        int end = t.indexOf('"', 1);
        return end < 0 ? null : t.substring(1, end);
    }

    /** The cleaned path of an include seen in {@code from}, or null when it leaves the shaders folder or is empty. */
    static String resolve(String from, String target) {
        String joined;
        if (target.startsWith("/")) {
            joined = target.substring(1);
        } else {
            int slash = from.lastIndexOf('/');
            joined = (slash < 0 ? "" : from.substring(0, slash + 1)) + target;
        }
        List<String> parts = new ArrayList<>();
        for (String part : joined.replace('\\', '/').split("/", -1)) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) {
                if (parts.isEmpty()) return null;
                parts.remove(parts.size() - 1);
            } else parts.add(part);
        }
        return parts.isEmpty() ? null : String.join("/", parts);
    }
}

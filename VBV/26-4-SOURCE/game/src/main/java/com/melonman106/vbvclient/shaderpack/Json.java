package com.melonman106.vbvclient.shaderpack;

import java.util.LinkedHashMap;
import java.util.Map;

/** Writes the small JSON documents of the shader pack tools by hand (no library): strings, string lists, number lists, string maps. */
public final class Json {
    private Json() {}

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    /** The source map as runs: [expandedLine, fileIndex, fileLine, count]. */
    public static String runs(ShaderIncludes.Expanded e) {
        StringBuilder s = new StringBuilder("[");
        int total = e.map.lines();
        int start = 1;
        boolean first = true;
        while (start <= total) {
            String file = e.map.file(start);
            int line = e.map.line(start);
            int end = start;
            while (end + 1 <= total && java.util.Objects.equals(e.map.file(end + 1), file) && e.map.line(end + 1) == e.map.line(end) + 1) end++;
            if (!first) s.append(',');
            first = false;
            s.append('[').append(start).append(',').append(e.files.indexOf(file)).append(',').append(line).append(',')
                .append(end - start + 1).append(']');
            start = end + 1;
        }
        return s.append(']').toString();
    }

    public static String map(Map<String, String> m) {
        StringBuilder s = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, String> e : new LinkedHashMap<>(m).entrySet()) {
            if (!first) s.append(',');
            first = false;
            s.append(str(e.getKey())).append(':').append(str(e.getValue()));
        }
        return s.append('}').toString();
    }

    public static String ints(Iterable<Integer> values) {
        StringBuilder s = new StringBuilder("[");
        boolean first = true;
        for (int v : values) {
            if (!first) s.append(',');
            first = false;
            s.append(v);
        }
        return s.append(']').toString();
    }

    public static String strings(Iterable<String> values) {
        StringBuilder s = new StringBuilder("[");
        boolean first = true;
        for (String v : values) {
            if (!first) s.append(',');
            first = false;
            s.append(str(v));
        }
        return s.append(']').toString();
    }

    public static String str(String v) {
        StringBuilder s = new StringBuilder(v.length() + 2).append('"');
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '"': s.append("\\\""); break;
                case '\\': s.append("\\\\"); break;
                case '\n': s.append("\\n"); break;
                case '\r': s.append("\\r"); break;
                case '\t': s.append("\\t"); break;
                default:
                    if (c < 0x20) s.append("\\u00").append(HEX[c >> 4]).append(HEX[c & 15]);
                    else s.append(c);
            }
        }
        return s.append('"').toString();
    }
}

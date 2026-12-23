package com.melonman106.vbvclient.shaderpack.plan;

import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Makes a half-float colour buffer behave like the normalised one a pack asked for. A buffer in {@code RGBA8_SNORM},
 * {@code RGB16} and the like cannot be rendered to in WebGL2, so a half-float buffer takes its place; but a normalised buffer
 * clamps what is written (to -1..1, or 0..1) and stores NaN as 0, and a float buffer does neither. Packs rely on the clamp
 * without knowing it (Complementary writes {@code sqrt(x)} of a value that can be slightly negative into an SNORM buffer, and
 * reads the result as a factor), so the fragment program gets a new {@code main} that calls the old one and then clamps the
 * outputs that go to such buffers. Plain text work on translated GLSL ES 3.00; no game classes.
 *
 * <p>Limit: a driver that assumes values are never NaN may compile {@code isnan} to "false"; the clamp then still bounds
 * ordinary values but a NaN can get through.
 */
public final class OutputClamp {
    private OutputClamp() {}

    private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)");

    /**
     * @param fragmentText translated fragment program
     * @param lowerBound output index to the lowest value its buffer can hold (-1 for signed normalised, 0 for unsigned)
     * @return the program with the clamps added; the text unchanged when {@code lowerBound} is empty; null when the program has
     *     no single {@code void main()} to wrap
     */
    public static String apply(String fragmentText, Map<Integer, Integer> lowerBound) {
        if (lowerBound.isEmpty()) return fragmentText;
        Matcher m = MAIN.matcher(fragmentText);
        if (!m.find()) return null;
        int start = m.start(), end = m.end();
        if (m.find()) return null; // two definitions or a prototype: do not guess
        StringBuilder s = new StringBuilder(fragmentText.length() + 400);
        s.append(fragmentText, 0, start).append("void vbv_main()").append(fragmentText, end, fragmentText.length());
        s.append("\nfloat vbv_store(float x, float lo) { return isnan(x) ? 0.0 : clamp(x, lo, 1.0); }\n");
        s.append("void main() {\n    vbv_main();\n");
        for (Map.Entry<Integer, Integer> e : new TreeMap<>(lowerBound).entrySet()) {
            String o = "vbv_FragData" + e.getKey();
            String lo = e.getValue() < 0 ? "-1.0" : "0.0";
            s.append("    ").append(o).append(" = vec4(vbv_store(").append(o).append(".x, ").append(lo).append("), vbv_store(").append(o)
                .append(".y, ").append(lo).append("), vbv_store(").append(o).append(".z, ").append(lo).append("), vbv_store(").append(o)
                .append(".w, ").append(lo).append("));\n");
        }
        s.append("}\n");
        return s.toString();
    }
}

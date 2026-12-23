package com.melonman106.vbvclient.shaderpack.plan;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Adds the alpha test OptiFine's fixed-function pipeline did for a pack. WebGL2 has no alpha test, and a cut-out texture
 * (leaves, grass, glass panes) is only right when its transparent texels are thrown away, so a geometry program gets a new
 * {@code main} that calls the old one and then discards fragments whose alpha, written to the first draw buffer, is below the
 * uniform {@code vbv_alphaRef}. The uniform is zero (no test) unless the runtime sets it: the game's solid layer sets 0, its
 * cut-out layer 0.5 and its translucent layer 0.1, and a pack's own {@code alphaTest.PROGRAM} line overrides that.
 *
 * <p>Plain text work on translated GLSL ES 3.00, the same shape as {@link OutputClamp}; no game classes. It runs before
 * {@link OutputClamp}, which then wraps the new {@code main}.
 */
public final class AlphaTestInject {
    private AlphaTestInject() {}

    public static final String UNIFORM = "vbv_alphaRef";

    private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)");

    /**
     * @param fragmentText translated fragment program that writes {@code vbv_FragData0}
     * @return the program with the test added, or null when it has no single {@code void main()} to wrap
     */
    public static String apply(String fragmentText) {
        Matcher m = MAIN.matcher(fragmentText);
        if (!m.find()) return null;
        int start = m.start(), end = m.end();
        if (m.find()) return null; // two definitions or a prototype: do not guess
        StringBuilder s = new StringBuilder(fragmentText.length() + 220);
        s.append(fragmentText, 0, start).append("void vbv_alpha_main()").append(fragmentText, end, fragmentText.length());
        s.append("\nuniform float ").append(UNIFORM).append(";\n");
        s.append("void main() {\n    vbv_alpha_main();\n    if (").append(UNIFORM).append(" > 0.0 && vbv_FragData0.a < ").append(UNIFORM)
            .append(") discard;\n}\n");
        return s.toString();
    }
}

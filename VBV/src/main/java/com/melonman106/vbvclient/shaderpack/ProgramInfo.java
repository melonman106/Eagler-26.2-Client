package com.melonman106.vbvclient.shaderpack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a fragment shader's source says about its outputs and about the pack's buffers, read from the text itself:
 * {@code /* RENDERTARGETS: 0,3,6 *}{@code /} (or {@code DRAWBUFFERS:036}) and the {@code const} settings
 * ({@code const int colortex0Format = R11F_G11F_B10F;}, {@code const bool colortex3Clear = true;},
 * {@code const int shadowMapResolution = 2048;} and so on). Only the lines that are in effect for the given macros count
 * ({@link Conditionals}). No game classes.
 */
public final class ProgramInfo {
    private static final Pattern TARGETS = Pattern.compile("(RENDERTARGETS|DRAWBUFFERS)\\s*:\\s*([0-9A-Za-z, ]+)");
    private static final Pattern CONST = Pattern.compile("^\\s*const\\s+(int|float|bool|vec2|vec3|vec4|ivec2)\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*([^;]+);");

    /** The colour buffers the program writes, in output order; null when the source does not say. */
    public final List<Integer> drawBuffers;
    /** The {@code const} settings in effect, by name, value as written. */
    public final Map<String, String> constants;
    public final List<String> problems;

    private ProgramInfo(List<Integer> drawBuffers, Map<String, String> constants, List<String> problems) {
        this.drawBuffers = drawBuffers;
        this.constants = constants;
        this.problems = problems;
    }

    public static ProgramInfo parse(String source, Map<String, String> macros) {
        Conditionals.Result filtered = Conditionals.process(source, macros, true);
        List<String> problems = new ArrayList<>(filtered.problems);
        List<Integer> renderTargets = null;
        List<Integer> drawBuffers = null;
        Map<String, String> constants = new LinkedHashMap<>();
        for (String line : filtered.text.split("\n", -1)) {
            Matcher t = TARGETS.matcher(line);
            if (t.find()) {
                // A later directive of the same kind replaces an earlier one: packs write /* DRAWBUFFERS:7 */ and, in a branch
                // that follows, /* DRAWBUFFERS:71 */ next to the code that writes the second output.
                boolean isRt = t.group(1).equals("RENDERTARGETS");
                List<Integer> parsed = isRt ? parseList(t.group(2)) : parseDigits(t.group(2));
                if (parsed == null) problems.add("cannot read " + t.group(0).trim());
                else if (isRt) renderTargets = parsed;
                else drawBuffers = parsed;
            }
            Matcher c = CONST.matcher(line);
            if (c.find()) constants.put(c.group(2), c.group(3).trim());
        }
        List<Integer> targets = renderTargets != null ? renderTargets : drawBuffers;
        return new ProgramInfo(targets == null ? null : Collections.unmodifiableList(targets), Collections.unmodifiableMap(constants), problems);
    }

    private static List<Integer> parseList(String text) {
        List<Integer> out = new ArrayList<>();
        for (String part : text.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) return null;
            try {
                int n = Integer.parseInt(p);
                if (n < 0 || n > 31) return null;
                out.add(n);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return out.isEmpty() ? null : out;
    }

    private static List<Integer> parseDigits(String text) {
        List<Integer> out = new ArrayList<>();
        for (char c : text.trim().toCharArray()) {
            if (c < '0' || c > '9') return null;
            out.add(c - '0');
        }
        return out.isEmpty() ? null : out;
    }

    /** {@code const int colortexNFormat}: the format name, or null when not set. */
    public String bufferFormat(int buffer) {
        return constants.get("colortex" + buffer + "Format");
    }

    /** {@code const bool colortexNClear}: whether the buffer is cleared every frame (true when not set, as in OptiFine). */
    public boolean bufferClear(int buffer) {
        String v = constants.get("colortex" + buffer + "Clear");
        return v == null || !v.equals("false");
    }
}

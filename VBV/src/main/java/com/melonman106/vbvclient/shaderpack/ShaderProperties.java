package com.melonman106.vbvclient.shaderpack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A pack's {@code shaders.properties} (and, with the same syntax, {@code block.properties}, {@code item.properties},
 * {@code entity.properties} and {@code dimension.properties}). No game classes.
 *
 * <p>Syntax: {@code key=value} lines, {@code #} comments, a trailing {@code \} joins the next line. The conditional lines
 * ({@code #if #ifdef #ifndef #elif #else #endif}, {@code #define}, {@code #undef}) are run first with the loader's macros
 * and the options' macros ({@link Conditionals}). As the OptiFine documentation says, {@code profile.*}, {@code screen*},
 * {@code sliders}, {@code version.*}, {@code oldLighting} and {@code separateAo} are read <b>without</b> the option macros,
 * so those keys always describe the pack's options as they are written, whatever the player chose. In the values of all
 * other keys (except texture paths) a name that is an option macro with a value is replaced by that value, so
 * {@code size.buffer.colortex1 = REFLECTION_RES REFLECTION_RES} follows the option.</p>
 *
 * <p>Every key is kept, so what the typed readers do not know about is still there ({@link #get}, {@link #withPrefix}).</p>
 */
public final class ShaderProperties {
    private final Map<String, String> values;
    private final List<String> problems;
    private final Map<String, String> evalMacros;

    private ShaderProperties(Map<String, String> values, List<String> problems, Map<String, String> evalMacros) {
        this.values = values;
        this.problems = problems;
        this.evalMacros = evalMacros;
    }

    public static ShaderProperties parse(String text, Map<String, String> loaderMacros, Map<String, String> optionMacros) {
        String source = text == null ? "" : text;
        if (source.startsWith("﻿")) source = source.substring(1);
        Conditionals.Result fixed = Conditionals.process(source, loaderMacros, false);
        Map<String, String> both = new LinkedHashMap<>(loaderMacros);
        both.putAll(optionMacros);
        Conditionals.Result live = Conditionals.process(source, both, false);

        Map<String, String> fixedLines = lines(fixed.text, null);
        Map<String, String> liveLines = lines(live.text, both);
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : fixedLines.entrySet()) {
            if (isFixedKey(e.getKey())) out.put(e.getKey(), e.getValue());
        }
        for (Map.Entry<String, String> e : liveLines.entrySet()) {
            if (!isFixedKey(e.getKey())) out.put(e.getKey(), e.getValue());
        }
        Map<String, String> eval = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : both.entrySet()) eval.put(e.getKey(), e.getValue().isEmpty() ? "1" : e.getValue());
        eval.put("true", "1");
        eval.put("false", "0");
        return new ShaderProperties(Collections.unmodifiableMap(out), new ArrayList<>(live.problems), eval);
    }

    private static boolean isFixedKey(String key) {
        return key.startsWith("profile.") || key.equals("screen") || key.startsWith("screen.") || key.equals("sliders")
            || key.startsWith("version.") || key.equals("oldLighting") || key.equals("separateAo");
    }

    private static Map<String, String> lines(String text, Map<String, String> expandWith) {
        Map<String, String> out = new LinkedHashMap<>();
        String[] raw = text.split("\n", -1);
        StringBuilder pending = null;
        List<String> joined = new ArrayList<>();
        for (String r : raw) {
            String line = r.endsWith("\r") ? r.substring(0, r.length() - 1) : r;
            if (pending != null) {
                line = pending + line.trim();
                pending = null;
            }
            if (endsWithContinuation(line)) {
                pending = new StringBuilder(line.substring(0, line.length() - 1).stripTrailing()).append(' ');
                continue;
            }
            joined.add(line);
        }
        if (pending != null) joined.add(pending.toString());
        for (String line : joined) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#") || t.startsWith("!")) continue;
            int eq = t.indexOf('=');
            String key;
            String value;
            if (eq >= 0) {
                key = t.substring(0, eq).trim();
                value = t.substring(eq + 1).trim();
            } else {
                int space = indexOfWhitespace(t);
                if (space < 0) {
                    key = t;
                    value = "";
                } else {
                    key = t.substring(0, space);
                    value = t.substring(space).trim();
                }
            }
            if (key.isEmpty()) continue;
            if (expandWith != null && !key.startsWith("texture.") && !key.startsWith("customTexture.")) value = expand(value, expandWith);
            out.put(key, value);
        }
        return out;
    }

    private static boolean endsWithContinuation(String line) {
        int n = 0;
        for (int i = line.length() - 1; i >= 0 && line.charAt(i) == '\\'; i--) n++;
        return n % 2 == 1;
    }

    private static int indexOfWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) if (Character.isWhitespace(s.charAt(i))) return i;
        return -1;
    }

    /** Replaces whole names that are macros with a value (one pass, no nesting). */
    static String expand(String value, Map<String, String> macros) {
        StringBuilder out = new StringBuilder(value.length());
        int i = 0;
        while (i < value.length()) {
            char c = value.charAt(i);
            if (c == '_' || Character.isLetter(c)) {
                int start = i;
                while (i < value.length() && (value.charAt(i) == '_' || Character.isLetterOrDigit(value.charAt(i)))) i++;
                String word = value.substring(start, i);
                String replacement = macros.get(word);
                boolean afterDot = start > 0 && value.charAt(start - 1) == '.';
                if (replacement != null && !replacement.isEmpty() && !afterDot) out.append(replacement);
                else out.append(word);
            } else if (Character.isDigit(c)) {
                int start = i;
                while (i < value.length() && (Character.isLetterOrDigit(value.charAt(i)) || value.charAt(i) == '.' || value.charAt(i) == '_')) i++;
                out.append(value, start, i);
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    // ---- raw access ----

    public Map<String, String> all() {
        return values;
    }

    public List<String> problems() {
        return Collections.unmodifiableList(problems);
    }

    public String get(String key) {
        return values.get(key);
    }

    public boolean has(String key) {
        return values.containsKey(key);
    }

    /** "true"/"false" (any case) as a boolean; the default when the key is absent or is neither. */
    public boolean flag(String key, boolean def) {
        String v = values.get(key);
        if (v == null) return def;
        if (v.equalsIgnoreCase("true")) return true;
        if (v.equalsIgnoreCase("false")) return false;
        return def;
    }

    /** Every key that starts with the prefix, in file order, keyed by the rest. */
    public Map<String, String> withPrefix(String prefix) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : values.entrySet()) {
            if (e.getKey().startsWith(prefix)) out.put(e.getKey().substring(prefix.length()), e.getValue());
        }
        return out;
    }

    public static List<String> words(String value) {
        List<String> out = new ArrayList<>();
        if (value != null) {
            for (String w : value.trim().split("\\s+")) if (!w.isEmpty()) out.add(w);
        }
        return out;
    }

    // ---- options screen ----

    /** profile name to its tokens, in file order. */
    public Map<String, List<String>> profiles() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : withPrefix("profile.").entrySet()) {
            if (e.getKey().isEmpty() || e.getKey().endsWith(".comment")) continue;
            out.put(e.getKey(), words(e.getValue()));
        }
        return out;
    }

    public List<String> sliders() {
        return words(values.get("sliders"));
    }

    public static final class Screen {
        public final String name;
        public final List<String> items;
        /** 0 when the pack does not say. */
        public final int columns;

        Screen(String name, List<String> items, int columns) {
            this.name = name;
            this.items = items;
            this.columns = columns;
        }
    }

    /** The main screen ({@code screen=...}), or null when the pack has none. */
    public Screen mainScreen() {
        return values.containsKey("screen") ? new Screen("", words(values.get("screen")), intOf(values.get("screen.columns"))) : null;
    }

    /** Sub-screen name to screen ({@code screen.NAME=...}), in file order. */
    public Map<String, Screen> screens() {
        Map<String, Screen> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : withPrefix("screen.").entrySet()) {
            String name = e.getKey();
            if (name.equals("columns") || name.endsWith(".columns")) continue;
            out.put(name, new Screen(name, words(e.getValue()), intOf(values.get("screen." + name + ".columns"))));
        }
        return out;
    }

    private static int intOf(String s) {
        if (s == null) return 0;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ---- per program settings ----

    /** The blend of a program, or of one of its buffers ({@code blend.PROGRAM} or {@code blend.PROGRAM.BUFFER}); null when not set or unreadable. */
    public record Blend(boolean off, List<String> factors) {}

    public Blend blend(String program, String buffer) {
        String v = values.get(buffer == null ? "blend." + program : "blend." + program + "." + buffer);
        if (v == null) return null;
        List<String> w = words(v);
        if (w.size() == 1 && w.get(0).equalsIgnoreCase("off")) return new Blend(true, List.of());
        if (w.size() == 2 || w.size() == 4) return new Blend(false, w);
        problems.add("blend." + program + (buffer == null ? "" : "." + buffer) + ": expected off or 2 or 4 factors, got \"" + v + "\"");
        return null;
    }

    /** {@code alphaTest.PROGRAM = off} or {@code FUNC reference}. */
    public record AlphaTest(boolean off, String function, float reference) {}

    public AlphaTest alphaTest(String program) {
        String v = values.get("alphaTest." + program);
        if (v == null) return null;
        List<String> w = words(v);
        if (w.size() == 1 && w.get(0).equalsIgnoreCase("off")) return new AlphaTest(true, "", 0f);
        if (w.size() == 2) {
            try {
                return new AlphaTest(false, w.get(0), Float.parseFloat(w.get(1)));
            } catch (NumberFormatException ignored) {
                // falls through to the report
            }
        }
        problems.add("alphaTest." + program + ": expected off or \"FUNCTION reference\", got \"" + v + "\"");
        return null;
    }

    /** {@code scale.PROGRAM = factor [offsetX offsetY]}: a pass drawn at a fraction of the screen. */
    public record Scale(float factor, float offsetX, float offsetY) {}

    public Scale scale(String program) {
        String v = values.get("scale." + program);
        if (v == null) return null;
        List<String> w = words(v);
        try {
            if (w.size() == 1) return new Scale(Float.parseFloat(w.get(0)), 0f, 0f);
            if (w.size() == 3) return new Scale(Float.parseFloat(w.get(0)), Float.parseFloat(w.get(1)), Float.parseFloat(w.get(2)));
        } catch (NumberFormatException ignored) {
            // falls through to the report
        }
        problems.add("scale." + program + ": expected \"factor [offsetX offsetY]\", got \"" + v + "\"");
        return null;
    }

    /** {@code size.buffer.NAME = width height}, the two words as written (after option values were put in); null when not set. */
    public List<String> bufferSize(String buffer) {
        String v = values.get("size.buffer." + buffer);
        return v == null ? null : words(v);
    }

    /** {@code flip.PROGRAM.BUFFER = true|false}: null when not set. */
    public Boolean flip(String program, String buffer) {
        String v = values.get("flip." + program + "." + buffer);
        if (v == null) return null;
        return v.equalsIgnoreCase("true") ? Boolean.TRUE : v.equalsIgnoreCase("false") ? Boolean.FALSE : null;
    }

    /**
     * Whether a program may run: {@code program.DIM/NAME.enabled} then {@code program.NAME.enabled}, a boolean expression of
     * options ({@code BLOOM && !GODRAYS}). True when the pack says nothing; true, with a problem noted, when the expression
     * cannot be read.
     */
    public boolean programEnabled(String dimension, String program) {
        String key = values.containsKey("program." + dimension + "/" + program + ".enabled")
            ? "program." + dimension + "/" + program + ".enabled" : "program." + program + ".enabled";
        String v = values.get(key);
        if (v == null) return true;
        try {
            return CondExpr.isTrue(v, evalMacros);
        } catch (CondExpr.Bad e) {
            problems.add(key + " = " + v + " -> " + e.getMessage());
            return true;
        }
    }

    /** How many {@code uniform.*} and {@code variable.*} lines (custom uniforms) the pack has. */
    public int customUniformCount() {
        int n = 0;
        for (String key : values.keySet()) if (key.startsWith("uniform.") || key.startsWith("variable.")) n++;
        return n;
    }
}

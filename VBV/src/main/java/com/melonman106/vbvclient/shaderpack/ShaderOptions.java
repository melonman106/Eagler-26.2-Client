package com.melonman106.vbvclient.shaderpack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The options a shader pack declares in its own source, and the player's choices. No game classes.
 *
 * <p>Declared as in the usual loaders (OptiFine documentation, "Shader options"):</p>
 * <ul>
 *   <li>{@code #define NAME // tooltip}: a switch that is on. {@code //#define NAME}: a switch that is off.</li>
 *   <li>{@code #define NAME 0.10 // tooltip [0.05 0.10 0.20]}: a choice from the list in square brackets; the default is the
 *       value in the line, added to the list when it is missing. A {@code #define} with a value and no list is not an option.</li>
 *   <li>{@code const int NAME = 1572; // tooltip [1024 1572 2048]}: the same for a constant; it is changed by rewriting the
 *       line ({@link #applyToSource}), not by a macro. A constant without a list is hidden until something (a profile, a
 *       screen, a slider) names it ({@link #promoteConst}); it then accepts any number.</li>
 * </ul>
 * <p>All files with a shader extension are read, in path order. The first declaration of a name wins; a later one that
 * disagrees (kind, default or list) is reported and locks the option to its default. A bare {@code #define NAME} right after
 * {@code #ifndef NAME} is an include guard, not an option.</p>
 */
public final class ShaderOptions {
    public enum Kind { TOGGLE, VALUE, CONST }

    public static final class Option {
        public final String name;
        public final Kind kind;
        /** "true"/"false" for a switch, else the text of the default value. */
        public final String defaultValue;
        /** The allowed values; for a switch "true" and "false"; empty for a constant that accepts any number. */
        public final List<String> values;
        public final String comment;
        public final String file;
        public final int line;
        /** "int", "float" or "bool" for a constant, else null. */
        public final String constType;
        /** True when another file declared it differently: the option cannot be changed. */
        public boolean locked;

        Option(String name, Kind kind, String defaultValue, List<String> values, String comment, String file, int line, String constType) {
            this.name = name;
            this.kind = kind;
            this.defaultValue = defaultValue;
            this.values = values;
            this.comment = comment;
            this.file = file;
            this.line = line;
            this.constType = constType;
        }
    }

    private static final Pattern TOGGLE = Pattern.compile("^\\s*(//\\s*)?#\\s*define\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*(?://(.*))?$");
    private static final Pattern VALUE = Pattern.compile("^\\s*#\\s*define\\s+([A-Za-z_][A-Za-z0-9_]*)\\s+(.*?)\\s*//(.*)$");
    private static final Pattern CONST = Pattern.compile("^(\\s*const\\s+(int|float|bool)\\s+)([A-Za-z_][A-Za-z0-9_]*)(\\s*=\\s*)([^;]+?)(\\s*;.*)$");
    private static final Set<String> EXTENSIONS = Set.of("fsh", "vsh", "gsh", "csh", "glsl", "inc", "h");

    private final Map<String, Option> options = new LinkedHashMap<>();
    /** Every constant in the source, by name (the first one), so a profile or screen can name one that has no list. */
    private final Map<String, Option> constants = new LinkedHashMap<>();
    private final Map<String, String> chosen = new LinkedHashMap<>();
    private final List<String> problems = new ArrayList<>();

    private ShaderOptions() {}

    public static ShaderOptions discover(PackSource files) {
        ShaderOptions result = new ShaderOptions();
        for (String path : files.paths()) {
            int dot = path.lastIndexOf('.');
            if (dot < 0 || !EXTENSIONS.contains(path.substring(dot + 1).toLowerCase())) continue;
            if (path.startsWith("lang/")) continue;
            result.scan(path, files.text(path));
        }
        return result;
    }

    public List<String> problems() {
        return Collections.unmodifiableList(problems);
    }

    /** The options in the order they were found (path order, then line order). */
    public Map<String, Option> all() {
        return Collections.unmodifiableMap(options);
    }

    public Option get(String name) {
        return options.get(name);
    }

    public boolean has(String name) {
        return options.containsKey(name);
    }

    private void scan(String path, String text) {
        if (text == null) return;
        String[] lines = text.split("\n", -1);
        String previous = "";
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].endsWith("\r") ? lines[i].substring(0, lines[i].length() - 1) : lines[i];
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            // Most shader lines are not option declarations: skip them before running three regexes on each.
            if (!trimmed.startsWith("#") && !trimmed.startsWith("const")) {
                if (!trimmed.startsWith("//")) {
                    previous = trimmed;
                    continue;
                }
                // Only a commented-out define (//#define or // #define) can be an option.
                if (!trimmed.substring(2).trim().startsWith("#")) {
                    previous = trimmed;
                    continue;
                }
            }
            try {
                Matcher m = CONST.matcher(line);
                if (m.matches()) {
                    addConst(path, i + 1, m, line);
                    continue;
                }
                m = TOGGLE.matcher(line);
                if (m.matches()) {
                    String name = m.group(2);
                    boolean off = m.group(1) != null;
                    if (!isGuard(previous, name)) {
                        String comment = m.group(3) == null ? "" : cleanComment(m.group(3));
                        add(new Option(name, Kind.TOGGLE, off ? "false" : "true", List.of("true", "false"), comment, path, i + 1, null));
                    }
                    continue;
                }
                if (trimmed.startsWith("//")) continue;
                m = VALUE.matcher(line);
                if (m.matches()) {
                    String name = m.group(1);
                    String value = m.group(2).trim();
                    List<String> list = bracketList(m.group(3));
                    if (!value.isEmpty() && list != null && !list.isEmpty()) {
                        List<String> values = new ArrayList<>(list);
                        if (!values.contains(value)) values.add(0, value);
                        add(new Option(name, Kind.VALUE, value, Collections.unmodifiableList(values), cleanComment(m.group(3)), path, i + 1, null));
                    }
                }
            } finally {
                previous = trimmed;
            }
        }
    }

    private void addConst(String path, int line, Matcher m, String text) {
        String type = m.group(2);
        String name = m.group(3);
        String value = m.group(5).trim();
        String tail = m.group(6);
        int comment = tail.indexOf("//");
        String commentText = comment >= 0 ? tail.substring(comment + 2) : "";
        List<String> list = bracketList(commentText);
        if (list != null && !list.isEmpty()) {
            List<String> values = new ArrayList<>(list);
            if (!values.contains(value)) values.add(0, value);
            add(new Option(name, Kind.CONST, value, Collections.unmodifiableList(values), cleanComment(commentText), path, line, type));
        } else {
            constants.putIfAbsent(name, new Option(name, Kind.CONST, value, List.of(), cleanComment(commentText), path, line, type));
        }
    }

    private void add(Option option) {
        Option first = options.get(option.name);
        if (first == null) {
            options.put(option.name, option);
            return;
        }
        if (first.kind != option.kind || !first.defaultValue.equals(option.defaultValue) || !new HashSet<>(first.values).equals(new HashSet<>(option.values))) {
            first.locked = true;
            problems.add(option.name + " is declared differently in " + first.file + ":" + first.line + " and " + option.file + ":" + option.line + "; it is fixed at its default");
        }
    }

    private static boolean isGuard(String previousTrimmed, String name) {
        String p = previousTrimmed.replaceAll("\\s+", " ");
        return p.equals("#ifndef " + name) || p.startsWith("#ifndef " + name + " ") || p.equals("# ifndef " + name)
            || p.equals("#if !defined(" + name + ")") || p.equals("#if !defined " + name) || p.equals("#if ! defined(" + name + ")");
    }

    /** The words inside the last [ ... ] of a comment, or null when there is none. */
    private static List<String> bracketList(String comment) {
        int close = comment.lastIndexOf(']');
        if (close < 0) return null;
        int open = comment.lastIndexOf('[', close);
        if (open < 0) return null;
        String inside = comment.substring(open + 1, close).trim();
        if (inside.isEmpty()) return new ArrayList<>();
        Set<String> words = new LinkedHashSet<>();
        for (String word : inside.split("\\s+")) words.add(word);
        return new ArrayList<>(words);
    }

    private static String cleanComment(String comment) {
        int open = comment.lastIndexOf('[');
        int close = comment.lastIndexOf(']');
        String text = open >= 0 && close > open ? (comment.substring(0, open) + comment.substring(close + 1)) : comment;
        return text.trim();
    }

    /**
     * Makes a constant without a list into an option that accepts any number (used when a profile, screen or slider names
     * it). Returns false when the name is not a constant of the pack or is already an option.
     */
    public boolean promoteConst(String name) {
        if (options.containsKey(name)) return false;
        Option constant = constants.get(name);
        if (constant == null) return false;
        options.put(name, constant);
        return true;
    }

    // ---- values ----

    /** The current value: the player's choice, else the default. Null for an unknown name. */
    public String value(String name) {
        Option o = options.get(name);
        if (o == null) return null;
        String v = chosen.get(name);
        return v == null ? o.defaultValue : v;
    }

    public boolean isOn(String name) {
        return "true".equals(value(name));
    }

    /**
     * Sets a value. A switch takes "true" or "false"; a choice takes a value of its list; a constant without a list takes any
     * number. Returns false (and changes nothing) for an unknown name, a locked option or a value that does not fit.
     */
    public boolean set(String name, String value) {
        Option o = options.get(name);
        if (o == null || o.locked || value == null) return false;
        String v = value.trim();
        if (o.kind == Kind.CONST && o.values.isEmpty()) {
            if (!isNumber(v) && !(("bool".equals(o.constType)) && (v.equals("true") || v.equals("false")))) return false;
        } else if (!o.values.contains(v)) {
            return false;
        }
        if (v.equals(o.defaultValue)) chosen.remove(name);
        else chosen.put(name, v);
        return true;
    }

    public void reset() {
        chosen.clear();
    }

    /** The choices that differ from the defaults, for saving. */
    public Map<String, String> overrides() {
        return new LinkedHashMap<>(chosen);
    }

    /** Applies saved choices; returns how many were skipped (unknown name, locked, or a value that no longer fits). */
    public int load(Map<String, String> saved) {
        int skipped = 0;
        if (saved == null) return 0;
        for (Map.Entry<String, String> e : saved.entrySet()) {
            if (!set(e.getKey(), e.getValue())) skipped++;
        }
        return skipped;
    }

    /**
     * The macros the options define: a switch that is on is defined with no value, a choice with its value. Constants are not
     * macros. These are what {@code shaders.properties} sees (it has no {@code #define} lines of its own); a shader source gets
     * the choices through {@link #applyToSource} instead.
     */
    public Map<String, String> macros() {
        Map<String, String> out = new LinkedHashMap<>();
        for (Option o : options.values()) {
            if (o.kind == Kind.TOGGLE) {
                if (isOn(o.name)) out.put(o.name, "");
            } else if (o.kind == Kind.VALUE) {
                out.put(o.name, value(o.name));
            }
        }
        return out;
    }

    /**
     * Puts the player's choices into a source text, the way the usual loaders do: the line that declares an option is changed,
     * nothing is defined from outside. A choice gets its new value in the {@code #define} line, a switch is turned on by
     * removing the {@code //} before {@code #define} and off by adding it, a constant gets its new value in the {@code const}
     * line. The same option declared in several files changes in all of them. Everything else, including the comments after
     * the value, stays as it is. Returns the same object when nothing changed.
     */
    public String applyToSource(String text) {
        if (chosen.isEmpty()) return text;
        String[] lines = text.split("\n", -1);
        boolean changed = false;
        String previous = "";
        for (int i = 0; i < lines.length; i++) {
            boolean cr = lines[i].endsWith("\r");
            String line = cr ? lines[i].substring(0, lines[i].length() - 1) : lines[i];
            String out = applyToLine(line, previous);
            if (!line.trim().isEmpty()) previous = line.trim();
            if (!out.equals(line)) {
                lines[i] = out + (cr ? "\r" : "");
                changed = true;
            }
        }
        return changed ? String.join("\n", lines) : text;
    }

    private String applyToLine(String line, String previousTrimmed) {
        Matcher m = CONST.matcher(line);
        if (m.matches()) {
            Option o = options.get(m.group(3));
            String v = chosen.get(m.group(3));
            if (o != null && o.kind == Kind.CONST && v != null) return m.group(1) + m.group(3) + m.group(4) + v + m.group(6);
            return line;
        }
        m = TOGGLE.matcher(line);
        if (m.matches()) {
            String name = m.group(2);
            Option o = options.get(name);
            String v = chosen.get(name);
            if (o == null || o.kind != Kind.TOGGLE || v == null || isGuard(previousTrimmed, name)) return line;
            boolean isOn = m.group(1) == null;
            boolean wantOn = v.equals("true");
            if (isOn == wantOn) return line;
            int indent = 0;
            while (indent < line.length() && Character.isWhitespace(line.charAt(indent))) indent++;
            if (wantOn) {
                int hash = line.indexOf('#', indent);
                return line.substring(0, indent) + line.substring(hash);
            }
            return line.substring(0, indent) + "//" + line.substring(indent);
        }
        if (line.trim().startsWith("//")) return line;
        m = VALUE.matcher(line);
        if (m.matches()) {
            Option o = options.get(m.group(1));
            String v = chosen.get(m.group(1));
            if (o != null && o.kind == Kind.VALUE && v != null && !m.group(2).trim().isEmpty() && !v.equals(m.group(2).trim())) {
                return line.substring(0, m.start(2)) + v + line.substring(m.end(2));
            }
        }
        return line;
    }

    // ---- profiles ----

    /**
     * What a profile sets: option name to value, following {@code profile.OTHER} tokens. Tokens are {@code NAME:value},
     * {@code NAME=value}, {@code NAME} (switch on), {@code !NAME} (switch off), {@code profile.OTHER} and
     * {@code !program} (collected into {@code disabledPrograms}). Tokens that name no known option are counted in
     * {@code unknown}.
     */
    public static final class Effective {
        public final Map<String, String> values = new LinkedHashMap<>();
        public final Set<String> disabledPrograms = new LinkedHashSet<>();
        public final List<String> unknown = new ArrayList<>();
    }

    public Effective effective(String profile, Map<String, List<String>> profiles) {
        Effective out = new Effective();
        collect(profile, profiles, out, new HashSet<>());
        return out;
    }

    private void collect(String profile, Map<String, List<String>> profiles, Effective out, Set<String> seen) {
        if (!seen.add(profile)) return;
        List<String> tokens = profiles.get(profile);
        if (tokens == null) {
            out.unknown.add("profile." + profile);
            return;
        }
        for (String token : tokens) {
            if (token.startsWith("profile.")) {
                collect(token.substring("profile.".length()), profiles, out, seen);
                continue;
            }
            boolean negated = token.startsWith("!");
            String body = negated ? token.substring(1) : token;
            int sep = firstSeparator(body);
            String name = sep < 0 ? body : body.substring(0, sep);
            if (negated && sep < 0 && !options.containsKey(name)) {
                out.disabledPrograms.add(name);
                continue;
            }
            Option o = options.get(name);
            if (o == null) o = promoteQuietly(name);
            if (o == null) {
                out.unknown.add(token);
                continue;
            }
            if (sep >= 0) {
                out.values.put(name, body.substring(sep + 1));
            } else if (o.kind == Kind.TOGGLE) {
                out.values.put(name, negated ? "false" : "true");
            } else {
                out.unknown.add(token);
            }
        }
    }

    private Option promoteQuietly(String name) {
        return promoteConst(name) ? options.get(name) : null;
    }

    private static int firstSeparator(String s) {
        int colon = s.indexOf(':');
        int eq = s.indexOf('=');
        if (colon < 0) return eq;
        if (eq < 0) return colon;
        return Math.min(colon, eq);
    }

    /** Sets what a profile sets; returns how many of its values were refused (not in the option's list). */
    public int applyProfile(String profile, Map<String, List<String>> profiles) {
        int refused = 0;
        for (Map.Entry<String, String> e : effective(profile, profiles).values.entrySet()) {
            if (!set(e.getKey(), e.getValue())) refused++;
        }
        return refused;
    }

    /**
     * The first profile whose every value is what the options have now, or null when none is ("custom"). A profile that
     * names something unknown, or that sets nothing, never matches.
     */
    public String matchProfile(Map<String, List<String>> profiles) {
        for (String name : profiles.keySet()) {
            Effective e = effective(name, profiles);
            if (e.values.isEmpty() || !e.unknown.isEmpty()) continue;
            boolean all = true;
            for (Map.Entry<String, String> v : e.values.entrySet()) {
                if (!sameValue(value(v.getKey()), v.getValue())) {
                    all = false;
                    break;
                }
            }
            if (all) return name;
        }
        return null;
    }

    static boolean sameValue(String a, String b) {
        if (a == null || b == null) return false;
        if (a.equals(b)) return true;
        if (isNumber(a) && isNumber(b)) return Double.parseDouble(a) == Double.parseDouble(b);
        return false;
    }

    static boolean isNumber(String s) {
        if (s == null || s.isEmpty() || s.length() > 40) return false;
        try {
            double d = Double.parseDouble(s);
            return !Double.isNaN(d) && !Double.isInfinite(d) && !s.endsWith("d") && !s.endsWith("D") && !s.endsWith("f") && !s.endsWith("F");
        } catch (NumberFormatException e) {
            return false;
        }
    }
}

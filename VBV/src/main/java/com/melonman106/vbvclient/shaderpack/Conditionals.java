package com.melonman106.vbvclient.shaderpack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Runs the conditional lines of a text ({@code #if #ifdef #ifndef #elif #else #endif}, {@code #define}, {@code #undef}) and
 * keeps only the lines that are in effect. Inactive lines and the directive lines themselves become empty lines, so line
 * numbers stay the same. No game classes.
 *
 * <p>Two uses: a {@code shaders.properties} style file (lines that start with {@code #} but are not conditionals are comments
 * and are dropped), and shader source ({@code glsl = true}: other directives such as {@code #version} and {@code #extension}
 * and {@code #define} lines are kept, because only the conditionals are decided here; the result is for reading settings out
 * of the source, not for compiling).</p>
 *
 * <p>Object-like macros are tracked (their text is what {@link CondExpr} evaluates). A macro with arguments is remembered by
 * name only; using one in an {@code #if} is reported as a problem and counts as false. A problem never stops the run.</p>
 */
public final class Conditionals {
    private Conditionals() {}

    public static final class Result {
        public final String text;
        public final List<String> problems;
        /** The macros as they stand at the end. */
        public final Map<String, String> macros;

        Result(String text, List<String> problems, Map<String, String> macros) {
            this.text = text;
            this.problems = problems;
            this.macros = macros;
        }
    }

    private static final class Frame {
        final boolean parentActive;
        boolean taken;
        boolean active;
        boolean sawElse;

        Frame(boolean parentActive) {
            this.parentActive = parentActive;
        }
    }

    public static Result process(String text, Map<String, String> startMacros, boolean glsl) {
        Map<String, String> macros = new LinkedHashMap<>(startMacros);
        Set<String> functionMacros = new HashSet<>();
        List<String> problems = new ArrayList<>();
        List<Frame> stack = new ArrayList<>();
        StringBuilder out = new StringBuilder(text.length());
        String[] lines = text.split("\n", -1);
        boolean inBlockComment = false;
        boolean continuation = false;
        for (int n = 0; n < lines.length; n++) {
            String raw = lines[n];
            if (raw.endsWith("\r")) raw = raw.substring(0, raw.length() - 1);
            boolean active = stack.isEmpty() || stack.get(stack.size() - 1).active;
            boolean wasContinuation = continuation;
            continuation = raw.endsWith("\\");
            String trimmed = raw.trim();
            boolean directive = !inBlockComment && !wasContinuation && trimmed.startsWith("#");
            inBlockComment = blockCommentOpenAfter(raw, inBlockComment);
            if (!directive) {
                if (n > 0) out.append('\n');
                if (active) out.append(raw);
                continue;
            }
            String rest = trimmed.substring(1).trim();
            int split = 0;
            while (split < rest.length() && (Character.isLetter(rest.charAt(split)) || rest.charAt(split) == '_')) split++;
            String name = rest.substring(0, split);
            String arg = rest.substring(split).trim();
            String where = "line " + (n + 1);
            boolean keep = false;
            switch (name) {
                case "if": {
                    Frame f = new Frame(active);
                    f.active = active && evaluate(arg, macros, functionMacros, where, problems);
                    f.taken = f.active;
                    stack.add(f);
                    break;
                }
                case "ifdef":
                case "ifndef": {
                    Frame f = new Frame(active);
                    String macro = firstWord(arg);
                    boolean defined = macros.containsKey(macro) || functionMacros.contains(macro);
                    f.active = active && (name.equals("ifdef") == defined);
                    f.taken = f.active;
                    stack.add(f);
                    break;
                }
                case "elif": {
                    if (stack.isEmpty()) {
                        problems.add(where + ": #elif without #if");
                        break;
                    }
                    Frame f = stack.get(stack.size() - 1);
                    if (f.sawElse) problems.add(where + ": #elif after #else");
                    if (f.parentActive && !f.taken) {
                        f.active = evaluate(arg, macros, functionMacros, where, problems);
                        f.taken = f.active;
                    } else f.active = false;
                    break;
                }
                case "else": {
                    if (stack.isEmpty()) {
                        problems.add(where + ": #else without #if");
                        break;
                    }
                    Frame f = stack.get(stack.size() - 1);
                    if (f.sawElse) problems.add(where + ": second #else");
                    f.sawElse = true;
                    f.active = f.parentActive && !f.taken;
                    f.taken = true;
                    break;
                }
                case "endif":
                    if (stack.isEmpty()) problems.add(where + ": #endif without #if");
                    else stack.remove(stack.size() - 1);
                    break;
                case "define":
                    if (active) {
                        define(arg, macros, functionMacros);
                        keep = glsl;
                    }
                    break;
                case "undef":
                    if (active) {
                        String macro = firstWord(arg);
                        macros.remove(macro);
                        functionMacros.remove(macro);
                        keep = glsl;
                    }
                    break;
                default:
                    keep = glsl && active;
                    break;
            }
            if (n > 0) out.append('\n');
            if (keep) out.append(raw);
        }
        if (!stack.isEmpty()) problems.add(stack.size() + " #if without #endif at the end");
        return new Result(out.toString(), problems, macros);
    }

    private static boolean evaluate(String arg, Map<String, String> macros, Set<String> functionMacros, String where, List<String> problems) {
        try {
            for (String name : functionMacros) {
                if (mentionsCall(arg, name)) throw new CondExpr.Bad("macro with arguments: " + name + "(...)");
            }
            return CondExpr.isTrue(arg, macros);
        } catch (CondExpr.Bad e) {
            problems.add(where + ": #if " + arg.trim() + " -> " + e.getMessage());
            return false;
        }
    }

    private static boolean mentionsCall(String expr, String name) {
        int at = 0;
        while ((at = expr.indexOf(name, at)) >= 0) {
            boolean startOk = at == 0 || !(Character.isLetterOrDigit(expr.charAt(at - 1)) || expr.charAt(at - 1) == '_');
            int end = at + name.length();
            boolean endOk = end >= expr.length() || !(Character.isLetterOrDigit(expr.charAt(end)) || expr.charAt(end) == '_');
            if (startOk && endOk) return true;
            at = end;
        }
        return false;
    }

    private static void define(String arg, Map<String, String> macros, Set<String> functionMacros) {
        int i = 0;
        while (i < arg.length() && (Character.isLetterOrDigit(arg.charAt(i)) || arg.charAt(i) == '_')) i++;
        if (i == 0) return;
        String macro = arg.substring(0, i);
        if (i < arg.length() && arg.charAt(i) == '(') {
            functionMacros.add(macro);
            macros.remove(macro);
            return;
        }
        String value = CondExpr.stripComments(arg.substring(i)).trim();
        if (value.endsWith("\\")) value = value.substring(0, value.length() - 1).trim();
        functionMacros.remove(macro);
        macros.put(macro, value);
    }

    private static String firstWord(String s) {
        int i = 0;
        while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_')) i++;
        return s.substring(0, i);
    }

    /** Whether a /* comment is still open at the end of the line (ignoring text after a // comment). */
    private static boolean blockCommentOpenAfter(String line, boolean open) {
        int i = 0;
        boolean in = open;
        while (i < line.length()) {
            if (in) {
                int end = line.indexOf("*/", i);
                if (end < 0) return true;
                i = end + 2;
                in = false;
            } else {
                int block = line.indexOf("/*", i);
                int lineComment = line.indexOf("//", i);
                if (lineComment >= 0 && (block < 0 || lineComment < block)) return false;
                if (block < 0) return false;
                i = block + 2;
                in = true;
            }
        }
        return in;
    }
}

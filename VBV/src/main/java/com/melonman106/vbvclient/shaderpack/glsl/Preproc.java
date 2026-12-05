package com.melonman106.vbvclient.shaderpack.glsl;

import com.melonman106.vbvclient.shaderpack.CondExpr;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The C-style preprocessor for shader text: {@code #define} (with and without arguments), {@code #undef}, {@code #if},
 * {@code #ifdef}, {@code #ifndef}, {@code #elif}, {@code #else}, {@code #endif}. Reads the text and gives back the tokens of the
 * active code with every macro expanded and every comment gone. {@code #version} and {@code #extension} lines are noted and
 * dropped, {@code #pragma} and {@code #line} are dropped. A name that is not a macro counts as 0 in an {@code #if}.
 * Not supported: {@code #} and {@code ##} in macros (reported). No game classes.
 */
public final class Preproc {
    public static final class Out {
        public final List<Tok> tokens;
        /** What the {@code #version} line said ({@code 130}, {@code 400 compatibility}...), or null. */
        public final String version;
        public final List<String> extensions;
        public final List<Problem> problems;

        Out(List<Tok> tokens, String version, List<String> extensions, List<Problem> problems) {
            this.tokens = tokens;
            this.version = version;
            this.extensions = extensions;
            this.problems = problems;
        }
    }

    private static final class Macro {
        final boolean function;
        final List<String> params;
        final List<Tok> body;

        Macro(boolean function, List<String> params, List<Tok> body) {
            this.function = function;
            this.params = params;
            this.body = body;
        }
    }

    private static final class Cond {
        final boolean parentActive;
        boolean taken;
        boolean active;
        boolean seenElse;

        Cond(boolean parentActive) {
            this.parentActive = parentActive;
        }
    }

    private static final int MAX_DEPTH = 48;
    private static final int MAX_TOKENS = 4_000_000;

    /** The shader grew past the limit (a macro that doubles itself over and over, or a huge file). */
    private static final class TooBig extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private long produced;

    private final Map<String, Macro> macros = new HashMap<>();
    private final List<Problem> problems = new ArrayList<>();
    private final List<Tok> out = new ArrayList<>();
    private final List<Tok> pending = new ArrayList<>();
    private final List<String> extensions = new ArrayList<>();
    private final Deque<Cond> conds = new ArrayDeque<>();
    private String version;
    private boolean inBlock;

    private Preproc() {}

    /** @param predefined macros that exist from the start (name to replacement text; "" for a name with no value) */
    public static Out run(String text, Map<String, String> predefined) {
        Preproc p = new Preproc();
        for (Map.Entry<String, String> e : predefined.entrySet()) {
            List<Tok> body = new ArrayList<>();
            Lexer.lex(e.getValue(), 0, body);
            p.macros.put(e.getKey(), new Macro(false, Collections.<String>emptyList(), body));
        }
        try {
            p.read(text);
        } catch (TooBig e) {
            p.problem(0, "the shader is too big (more than " + MAX_TOKENS + " tokens once the macros are expanded)");
            p.out.clear();
        }
        return new Out(p.out, p.version, p.extensions, p.problems);
    }

    private boolean active() {
        return conds.isEmpty() || conds.peek().active;
    }

    private void problem(int line, String message) {
        if (problems.size() < 200) problems.add(new Problem(line, message));
    }

    private void read(String text) {
        String[] raw = text.split("\n", -1);
        int i = 0;
        while (i < raw.length) {
            int startLine = i + 1;
            StringBuilder logical = new StringBuilder(trimCr(raw[i]));
            i++;
            if (!inBlock) {
                while (endsWithBackslash(logical) && i < raw.length) {
                    logical.setLength(logical.lastIndexOf("\\"));
                    logical.append(trimCr(raw[i]));
                    i++;
                }
            }
            String clean = stripComments(logical.toString());
            String t = clean.trim();
            if (t.startsWith("#")) {
                directive(t.substring(1).trim(), startLine);
            } else if (active() && !t.isEmpty()) {
                Lexer.lex(clean, startLine, pending);
            }
        }
        flush();
        if (!conds.isEmpty()) problem(raw.length, "#if without #endif");
    }

    private static String trimCr(String s) {
        return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s;
    }

    private static boolean endsWithBackslash(CharSequence s) {
        int e = s.length();
        while (e > 0 && (s.charAt(e - 1) == ' ' || s.charAt(e - 1) == '\t')) e--;
        return e > 0 && s.charAt(e - 1) == '\\' && e == s.length();
    }

    /** Takes the comments out; a /* comment that goes over the end of the line is remembered for the next line. */
    private String stripComments(String s) {
        StringBuilder b = new StringBuilder(s.length());
        int n = s.length();
        int i = 0;
        while (i < n) {
            if (inBlock) {
                int e = s.indexOf("*/", i);
                if (e < 0) return b.toString();
                inBlock = false;
                i = e + 2;
                b.append(' ');
            } else if (s.startsWith("//", i)) {
                return b.toString();
            } else if (s.startsWith("/*", i)) {
                inBlock = true;
                i += 2;
            } else {
                b.append(s.charAt(i++));
            }
        }
        return b.toString();
    }

    private void flush() {
        if (pending.isEmpty()) return;
        List<Tok> expanded = expand(pending, Collections.<String>emptySet(), 0);
        out.addAll(expanded);
        pending.clear();
        if (out.size() > MAX_TOKENS) throw new TooBig();
    }

    // ---- directives ----

    private void directive(String body, int line) {
        int w = 0;
        while (w < body.length() && Lexer.identPart(body.charAt(w))) w++;
        String word = body.substring(0, w);
        String rest = body.substring(w).trim();
        switch (word) {
            case "if":
                flush();
                pushIf(line, rest, false, false);
                break;
            case "ifdef":
                flush();
                pushIf(line, rest, true, false);
                break;
            case "ifndef":
                flush();
                pushIf(line, rest, true, true);
                break;
            case "elif":
                flush();
                if (conds.isEmpty()) {
                    problem(line, "#elif without #if");
                    break;
                }
                Cond c = conds.peek();
                if (!c.parentActive || c.taken) {
                    c.active = false;
                } else {
                    boolean v = eval(rest, line);
                    c.active = v;
                    c.taken = v;
                }
                break;
            case "else":
                flush();
                if (conds.isEmpty()) {
                    problem(line, "#else without #if");
                    break;
                }
                Cond e = conds.peek();
                e.active = e.parentActive && !e.taken;
                e.taken = true;
                e.seenElse = true;
                break;
            case "endif":
                flush();
                if (conds.isEmpty()) problem(line, "#endif without #if");
                else conds.pop();
                break;
            case "define":
                if (active()) {
                    flush();
                    define(rest, line);
                }
                break;
            case "undef":
                if (active()) {
                    flush();
                    macros.remove(rest.trim());
                }
                break;
            case "version":
                if (active() && version == null) version = rest;
                break;
            case "extension":
                if (active()) extensions.add(rest);
                break;
            case "error":
                if (active()) problem(line, "#error " + rest);
                break;
            default:
                break; // #pragma, #line, an empty #
        }
    }

    private void pushIf(int line, String rest, boolean isDef, boolean negate) {
        Cond c = new Cond(active());
        if (c.parentActive) {
            boolean v;
            if (isDef) {
                v = macros.containsKey(rest.trim());
                if (negate) v = !v;
            } else {
                v = eval(rest, line);
            }
            c.active = v;
            c.taken = v;
        }
        conds.push(c);
    }

    private void define(String rest, int line) {
        int n = 0;
        while (n < rest.length() && Lexer.identPart(rest.charAt(n))) n++;
        if (n == 0 || !Lexer.identStart(rest.charAt(0))) {
            problem(line, "#define needs a name");
            return;
        }
        String name = rest.substring(0, n);
        boolean function = n < rest.length() && rest.charAt(n) == '(';
        List<String> params = new ArrayList<>();
        int bodyStart = n;
        if (function) {
            int close = rest.indexOf(')', n);
            if (close < 0) {
                problem(line, "#define " + name + ": missing )");
                return;
            }
            String list = rest.substring(n + 1, close).trim();
            if (!list.isEmpty()) for (String p : list.split(",")) params.add(p.trim());
            bodyStart = close + 1;
        }
        List<Tok> body = new ArrayList<>();
        Lexer.lex(rest.substring(bodyStart), line, body);
        for (Tok t : body) {
            if (t.is("##")) {
                problem(line, "#define " + name + ": ## is not supported");
                break;
            }
        }
        macros.put(name, new Macro(function, params, body));
    }

    private boolean eval(String expr, int line) {
        List<Tok> toks = new ArrayList<>();
        Lexer.lex(expr, line, toks);
        List<Tok> replaced = new ArrayList<>();
        for (int i = 0; i < toks.size(); i++) {
            Tok t = toks.get(i);
            if (t.kind == Tok.IDENT && t.text.equals("defined")) {
                int j = i + 1;
                boolean paren = j < toks.size() && toks.get(j).is("(");
                if (paren) j++;
                if (j < toks.size() && toks.get(j).kind == Tok.IDENT) {
                    replaced.add(new Tok(Tok.NUM, macros.containsKey(toks.get(j).text) ? "1" : "0", line));
                    j++;
                    if (paren && j < toks.size() && toks.get(j).is(")")) j++;
                    i = j - 1;
                    continue;
                }
            }
            replaced.add(t);
        }
        List<Tok> expanded = expand(replaced, Collections.<String>emptySet(), 0);
        StringBuilder b = new StringBuilder();
        for (Tok t : expanded) b.append(t.text).append(' ');
        try {
            return CondExpr.eval(b.toString(), Collections.<String, String>emptyMap()) != 0;
        } catch (CondExpr.Bad bad) {
            problem(line, "#if " + expr.trim() + ": " + bad.getMessage());
            return false;
        }
    }

    // ---- macro expansion ----

    private List<Tok> expand(List<Tok> in, Set<String> hide, int depth) {
        if (depth > MAX_DEPTH) {
            problem(in.isEmpty() ? 0 : in.get(0).line, "macros nest too deep");
            return in;
        }
        List<Tok> result = new ArrayList<>(in.size());
        int i = 0;
        while (i < in.size()) {
            Tok t = in.get(i);
            if (++produced > 8L * MAX_TOKENS) throw new TooBig();
            Macro m = t.kind == Tok.IDENT && !hide.contains(t.text) ? macros.get(t.text) : null;
            if (m == null) {
                result.add(t);
                i++;
                continue;
            }
            Set<String> inner = new HashSet<>(hide);
            inner.add(t.text);
            if (!m.function) {
                List<Tok> body = new ArrayList<>(m.body.size());
                for (Tok b : m.body) body.add(b.atLine(t.line));
                result.addAll(expand(body, inner, depth + 1));
                i++;
                continue;
            }
            if (i + 1 >= in.size() || !in.get(i + 1).is("(")) {
                result.add(t);
                i++;
                continue;
            }
            List<List<Tok>> args = new ArrayList<>();
            List<Tok> cur = new ArrayList<>();
            int level = 1;
            int j = i + 2;
            while (j < in.size()) {
                Tok a = in.get(j);
                if (a.is("(")) {
                    level++;
                } else if (a.is(")")) {
                    level--;
                    if (level == 0) break;
                } else if (a.is(",") && level == 1) {
                    args.add(cur);
                    cur = new ArrayList<>();
                    j++;
                    continue;
                }
                cur.add(a);
                j++;
            }
            if (level != 0) {
                problem(t.line, "macro " + t.text + ": the ) is missing");
                result.add(t);
                i++;
                continue;
            }
            if (!cur.isEmpty() || !args.isEmpty()) args.add(cur);
            if (args.size() != m.params.size()) {
                problem(t.line, "macro " + t.text + " takes " + m.params.size() + " arguments, got " + args.size());
                result.add(t);
                i++;
                continue;
            }
            List<List<Tok>> expandedArgs = new ArrayList<>(args.size());
            for (List<Tok> a : args) expandedArgs.add(expand(a, hide, depth + 1));
            List<Tok> body = new ArrayList<>();
            for (Tok b : m.body) {
                int p = b.kind == Tok.IDENT ? m.params.indexOf(b.text) : -1;
                if (p >= 0) {
                    for (Tok a : expandedArgs.get(p)) body.add(a.atLine(t.line));
                } else {
                    body.add(b.atLine(t.line));
                }
            }
            result.addAll(expand(body, inner, depth + 1));
            i = j + 1;
        }
        return result;
    }
}

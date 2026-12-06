package com.melonman106.vbvclient.shaderpack.glsl;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads preprocessed desktop-style shader code (GLSL 1.30) well enough to know the type of every expression, and writes it
 * out as code GLSL ES 3.00 accepts. The differences it removes:
 * <ul>
 * <li>ES never converts an {@code int} to a {@code float} (or {@code uint}) by itself. Wherever the old language did (an
 * operator with a float on the other side, an assignment, an initialiser, a function argument, a return, a {@code ?:}),
 * a conversion is written ({@code 1} becomes {@code 1.0}, other expressions get {@code float(...)}, {@code vec3(...)}).</li>
 * <li>ES wants global variable initialisers to be constant expressions. The others are taken out of the declaration and put in
 * a function that runs first thing in {@code main}.</li>
 * <li>ES has no initialisers on {@code uniform}s. They are taken out, and the values are given back so that the game can set them.</li>
 * </ul>
 * When it cannot tell a type it changes nothing there. When it cannot read the code at all it gives the code back as it was and
 * says so ({@link Out#failed}). The output has {@code #line} directives, so a line number from the driver is a line of the text
 * the tokens came from. No game classes.
 */
public final class Fixer {
    public static final class Out {
        /** The new code (no header). Its line numbers are lines of the text the tokens came from. */
        public final String body;
        /** Initial values taken off uniforms: name to expression text. */
        public final Map<String, String> uniformDefaults;
        /** Every uniform the code declares at global scope, name to type (arrays as {@code float[4]}), in order. */
        public final Map<String, String> uniforms;
        public final List<Problem> problems;
        /** Names it found no declaration for (a hint for where its knowledge has holes). */
        public final Set<String> unknownNames;
        public final boolean failed;
        public final int conversions;
        public final int movedInitialisers;

        Out(String body, Map<String, String> uniformDefaults, Map<String, String> uniforms, List<Problem> problems,
            Set<String> unknownNames, boolean failed, int conversions, int movedInitialisers) {
            this.body = body;
            this.uniformDefaults = uniformDefaults;
            this.uniforms = uniforms;
            this.problems = problems;
            this.unknownNames = unknownNames;
            this.failed = failed;
            this.conversions = conversions;
            this.movedInitialisers = movedInitialisers;
        }
    }

    private static final class Fail extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final int line;

        Fail(int line, String message) {
            super(message);
            this.line = line;
        }
    }

    private static final class Var {
        final Ty ty;
        final boolean cnst;

        Var(Ty ty, boolean cnst) {
            this.ty = ty;
            this.cnst = cnst;
        }
    }

    private static final class Fn {
        final Ty ret;
        final Ty[] params;
        final boolean[] out;

        Fn(Ty ret, Ty[] params, boolean[] out) {
            this.ret = ret;
            this.params = params;
            this.out = out;
        }
    }

    private static final class Ex {
        Ty ty;
        final int s;
        final int e;
        final boolean cnst;
        boolean intLit;

        Ex(Ty ty, int s, int e, boolean cnst) {
            this.ty = ty;
            this.s = s;
            this.e = e;
            this.cnst = cnst;
        }
    }

    private static final class Edit {
        final int s;
        final int e;
        final String pre;
        final String post;
        final String replace;

        Edit(int s, int e, String pre, String post, String replace) {
            this.s = s;
            this.e = e;
            this.pre = pre;
            this.post = post;
            this.replace = replace;
        }
    }

    private static final class Quals {
        boolean cnst;
        boolean uniform;
        boolean in;
        boolean out;
    }

    private static final class Move {
        final String name;
        final int eq;
        final int end;
        final int line;

        Move(String name, int eq, int end, int line) {
            this.name = name;
            this.eq = eq;
            this.end = end;
            this.line = line;
        }
    }

    private static final Set<String> QUALIFIERS = new HashSet<>();

    static {
        for (String q : new String[] {"const", "in", "out", "inout", "uniform", "attribute", "varying", "flat", "smooth", "noperspective",
            "centroid", "invariant", "layout", "highp", "mediump", "lowp", "coherent", "volatile", "restrict", "readonly", "writeonly"}) {
            QUALIFIERS.add(q);
        }
    }

    private final List<Tok> t;
    private final int n;
    private int p;
    private final List<Problem> problems = new ArrayList<>();
    private final Set<String> unknownNames = new LinkedHashSet<>();
    private final Deque<Map<String, Var>> scopes = new ArrayDeque<>();
    private final Map<String, Map<String, Ty>> structs = new HashMap<>();
    private final Map<String, List<Fn>> fns = new HashMap<>();
    private final List<Edit> edits = new ArrayList<>();
    private final List<Move> moves = new ArrayList<>();
    private final List<Move> strips = new ArrayList<>();
    private final Map<String, String> uniforms = new LinkedHashMap<>();
    private int mainStart = -1;
    private int mainBrace = -1;
    private Ty curRet = Ty.VOID;
    private int anonymous;
    private int conversions;

    private Fixer(List<Tok> tokens) {
        this.t = tokens;
        this.n = tokens.size();
        scopes.push(new HashMap<String, Var>());
        Map<String, Ty> fog = new LinkedHashMap<>();
        fog.put("color", Ty.of("vec4"));
        fog.put("density", Ty.FLOAT);
        fog.put("start", Ty.FLOAT);
        fog.put("end", Ty.FLOAT);
        fog.put("scale", Ty.FLOAT);
        structs.put("vbv_FogParameters", fog);
    }

    private static final int MAX_NESTING = 300;
    private int nesting;

    public static Out fix(List<Tok> tokens) {
        Fixer f = new Fixer(tokens);
        boolean failed = false;
        try {
            f.parseAll();
        } catch (Fail e) {
            f.problems.add(new Problem(e.line, e.getMessage()));
            failed = true;
        } catch (StackOverflowError e) {
            f.problems.add(new Problem(0, "the code is nested too deeply"));
            failed = true;
        }
        if (failed) {
            f.edits.clear();
            f.moves.clear();
            f.strips.clear();
            f.mainStart = -1;
        }
        return f.emit(failed);
    }

    // ---- reading ----

    private Tok cur() {
        return p < n ? t.get(p) : null;
    }

    private Tok peek(int k) {
        return p + k < n ? t.get(p + k) : null;
    }

    private boolean at(String s) {
        Tok c = cur();
        return c != null && c.is(s);
    }

    private boolean atAhead(int k, String s) {
        Tok c = peek(k);
        return c != null && c.is(s);
    }

    private int line() {
        if (p < n) return t.get(p).line;
        return n > 0 ? t.get(n - 1).line : 0;
    }

    private Fail fail(String message) {
        Tok c = cur();
        return new Fail(line(), message + (c == null ? " (at the end)" : " (at '" + c.text + "')"));
    }

    private void expect(String s) {
        if (!at(s)) throw fail("expected '" + s + "'");
        p++;
    }

    private boolean accept(String s) {
        if (at(s)) {
            p++;
            return true;
        }
        return false;
    }

    private String ident() {
        Tok c = cur();
        if (c == null || c.kind != Tok.IDENT) throw fail("a name is expected");
        p++;
        return c.text;
    }

    private void parseAll() {
        while (p < n) parseTopLevel();
    }

    private boolean isTypeName(String name) {
        return Ty.builtin(name) != null || structs.containsKey(name);
    }

    private Ty typeNamed(String name) {
        Ty b = Ty.builtin(name);
        return b != null ? b : Ty.of(name);
    }

    private boolean startsDecl() {
        Tok a = cur();
        if (a == null || a.kind != Tok.IDENT) return false;
        if (QUALIFIERS.contains(a.text) || a.text.equals("struct")) return true;
        if (!isTypeName(a.text)) return false;
        Tok b = peek(1);
        if (b == null) return false;
        if (b.is("(")) return false;
        if (b.is("[")) {
            int depth = 0;
            int j = p + 1;
            while (j < n) {
                if (t.get(j).is("[")) depth++;
                else if (t.get(j).is("]") && --depth == 0) break;
                j++;
            }
            return j + 1 < n && t.get(j + 1).kind == Tok.IDENT;
        }
        return b.kind == Tok.IDENT;
    }

    private Quals parseQualifiers() {
        Quals q = new Quals();
        while (p < n && t.get(p).kind == Tok.IDENT) {
            String s = t.get(p).text;
            if (s.equals("const")) {
                q.cnst = true;
                p++;
            } else if (s.equals("uniform")) {
                q.uniform = true;
                p++;
            } else if (s.equals("in") || s.equals("attribute")) {
                q.in = true;
                p++;
            } else if (s.equals("out") || s.equals("inout")) {
                q.out = true;
                p++;
            } else if (s.equals("layout")) {
                p++;
                expect("(");
                int depth = 1;
                while (p < n && depth > 0) {
                    if (t.get(p).is("(")) depth++;
                    else if (t.get(p).is(")")) depth--;
                    p++;
                }
            } else if (QUALIFIERS.contains(s)) {
                p++;
            } else {
                break;
            }
        }
        return q;
    }

    private int arraySize() {
        // after '[': an optional size, then ']'
        int len = -1;
        if (!at("]")) {
            Ex e = parseTernary();
            len = intValue(e);
        }
        expect("]");
        return len;
    }

    private int intValue(Ex e) {
        if (e.s == e.e && t.get(e.s).kind == Tok.NUM) {
            try {
                return Integer.parseInt(t.get(e.s).text);
            } catch (NumberFormatException ex) {
                return -1;
            }
        }
        return -1;
    }

    private Ty parseTypeSpec() {
        Tok a = cur();
        if (a == null || a.kind != Tok.IDENT) throw fail("a type is expected");
        Ty ty;
        if (a.is("struct")) {
            ty = parseStruct();
        } else if (isTypeName(a.text)) {
            ty = typeNamed(a.text);
            p++;
        } else {
            throw fail("unknown type " + a.text);
        }
        while (at("[")) {
            p++;
            ty = Ty.array(ty, arraySize());
        }
        return ty;
    }

    private Ty parseStruct() {
        p++;
        String name = null;
        if (cur() != null && cur().kind == Tok.IDENT) name = ident();
        expect("{");
        Map<String, Ty> fields = new LinkedHashMap<>();
        while (!at("}")) {
            if (p >= n) throw fail("struct is not closed");
            parseQualifiers();
            Ty ft = parseTypeSpec();
            do {
                String fname = ident();
                Ty ty = ft;
                while (at("[")) {
                    p++;
                    ty = Ty.array(ty, arraySize());
                }
                fields.put(fname, ty);
            } while (accept(","));
            expect(";");
        }
        expect("}");
        if (name == null) name = "vbv_anon" + (anonymous++);
        structs.put(name, fields);
        return Ty.of(name);
    }

    private void declare(String name, Ty ty, boolean cnst) {
        scopes.peek().put(name, new Var(ty, cnst));
    }

    private Var lookup(String name) {
        for (Map<String, Var> s : scopes) {
            Var v = s.get(name);
            if (v != null) return v;
        }
        Ty b = Builtins.variable(name);
        if (b != null) return new Var(b, false);
        return null;
    }

    // ---- top level ----

    private void parseTopLevel() {
        int start = p;
        if (at(";")) {
            p++;
            return;
        }
        if (at("precision")) {
            while (p < n && !at(";")) p++;
            p++;
            return;
        }
        Quals q = parseQualifiers();
        if (at(";")) {
            p++;
            return;
        }
        Tok b = cur();
        if (b == null) return;
        if (b.kind == Tok.IDENT && !isTypeName(b.text) && !b.is("struct") && atAhead(1, ";")) {
            p += 2; // invariant gl_Position;
            return;
        }
        Ty base = parseTypeSpec();
        if (at(";")) {
            p++;
            return;
        }
        if (cur() != null && cur().kind == Tok.IDENT && atAhead(1, "(")) {
            parseFunction(start, base);
            return;
        }
        parseDeclarators(q, base, true);
    }

    private void parseFunction(int start, Ty ret) {
        String name = ident();
        expect("(");
        List<Ty> pts = new ArrayList<>();
        List<Boolean> outs = new ArrayList<>();
        List<String> names = new ArrayList<>();
        if (at("void") && atAhead(1, ")")) {
            p++;
        } else if (!at(")")) {
            do {
                Quals pq = parseQualifiers();
                Ty pt = parseTypeSpec();
                String pn = null;
                if (cur() != null && cur().kind == Tok.IDENT) pn = ident();
                while (at("[")) {
                    p++;
                    pt = Ty.array(pt, arraySize());
                }
                pts.add(pt);
                outs.add(pq.out);
                names.add(pn);
            } while (accept(","));
        }
        expect(")");
        Ty[] params = pts.toArray(new Ty[0]);
        boolean[] out = new boolean[params.length];
        for (int i = 0; i < out.length; i++) out[i] = outs.get(i);
        List<Fn> list = fns.get(name);
        if (list == null) {
            list = new ArrayList<>();
            fns.put(name, list);
        }
        boolean known = false;
        for (Fn f : list) {
            if (sameParams(f.params, params)) known = true;
        }
        if (!known) list.add(new Fn(ret, params, out));
        if (accept(";")) return;
        if (!at("{")) throw fail("a function body is expected");
        if (name.equals("main") && params.length == 0) {
            mainStart = start;
            mainBrace = p;
        }
        p++;
        scopes.push(new HashMap<String, Var>());
        for (int i = 0; i < params.length; i++) if (names.get(i) != null) declare(names.get(i), params[i], false);
        Ty saved = curRet;
        curRet = ret;
        while (!at("}")) {
            if (p >= n) throw fail("function is not closed");
            parseStatement();
        }
        p++;
        curRet = saved;
        scopes.pop();
    }

    private static boolean sameParams(Ty[] a, Ty[] b) {
        if (a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) if (!a[i].name.equals(b[i].name)) return false;
        return true;
    }

    private void parseDeclarators(Quals q, Ty base, boolean global) {
        do {
            int nameIndex = p;
            String name = ident();
            Ty ty = base;
            while (at("[")) {
                p++;
                ty = Ty.array(ty, arraySize());
            }
            if (at("=")) {
                int eq = p;
                p++;
                Ex init = parseAssign();
                if (ty.isArray() && ty.len < 0 && init.ty.isArray()) ty = init.ty;
                convert(init, ty);
                if (global) {
                    if (q.uniform) strips.add(new Move(name, eq, init.e, t.get(nameIndex).line));
                    else if (!q.cnst && !q.in && !q.out && !init.cnst) moves.add(new Move(name, eq, init.e, t.get(nameIndex).line));
                }
            }
            if (global && q.uniform) uniforms.put(name, ty.name);
            declare(name, ty, q.cnst);
        } while (accept(","));
        expect(";");
    }

    // ---- statements ----

    private void parseStatement() {
        if (++nesting > MAX_NESTING) throw fail("statements are nested too deeply");
        try {
            statement();
        } finally {
            nesting--;
        }
    }

    private void statement() {
        Tok a = cur();
        if (a == null) throw fail("unexpected end");
        if (a.is("{")) {
            p++;
            scopes.push(new HashMap<String, Var>());
            while (!at("}")) {
                if (p >= n) throw fail("block is not closed");
                parseStatement();
            }
            p++;
            scopes.pop();
        } else if (a.is(";")) {
            p++;
        } else if (a.kind == Tok.IDENT && a.text.equals("if")) {
            p++;
            expect("(");
            parseExpr();
            expect(")");
            parseStatement();
            if (accept("else")) parseStatement();
        } else if (a.kind == Tok.IDENT && a.text.equals("for")) {
            p++;
            expect("(");
            scopes.push(new HashMap<String, Var>());
            if (at(";")) {
                p++;
            } else if (startsDecl()) {
                parseLocalDecl();
            } else {
                parseExpr();
                expect(";");
            }
            if (!at(";")) parseExpr();
            expect(";");
            if (!at(")")) parseExpr();
            expect(")");
            parseStatement();
            scopes.pop();
        } else if (a.kind == Tok.IDENT && a.text.equals("while")) {
            p++;
            expect("(");
            scopes.push(new HashMap<String, Var>());
            if (startsDecl()) {
                Quals q = parseQualifiers();
                Ty base = parseTypeSpec();
                String name = ident();
                expect("=");
                Ex e = parseAssign();
                convert(e, base);
                declare(name, base, q.cnst);
            } else {
                parseExpr();
            }
            expect(")");
            parseStatement();
            scopes.pop();
        } else if (a.kind == Tok.IDENT && a.text.equals("do")) {
            p++;
            parseStatement();
            expect("while");
            expect("(");
            parseExpr();
            expect(")");
            expect(";");
        } else if (a.kind == Tok.IDENT && a.text.equals("switch")) {
            p++;
            expect("(");
            parseExpr();
            expect(")");
            parseStatement();
        } else if (a.kind == Tok.IDENT && a.text.equals("case")) {
            p++;
            parseTernary();
            expect(":");
        } else if (a.kind == Tok.IDENT && a.text.equals("default")) {
            p++;
            expect(":");
        } else if (a.kind == Tok.IDENT && a.text.equals("return")) {
            p++;
            if (!at(";")) {
                Ex e = parseExpr();
                convert(e, curRet);
            }
            expect(";");
        } else if (a.kind == Tok.IDENT && (a.text.equals("break") || a.text.equals("continue") || a.text.equals("discard"))) {
            p++;
            expect(";");
        } else if (startsDecl()) {
            parseLocalDecl();
        } else {
            parseExpr();
            expect(";");
        }
    }

    private void parseLocalDecl() {
        Quals q = parseQualifiers();
        Ty base = parseTypeSpec();
        if (accept(";")) return;
        parseDeclarators(q, base, false);
    }

    // ---- expressions ----

    private Ex parseExpr() {
        Ex e = parseAssign();
        while (at(",")) {
            p++;
            Ex r = parseAssign();
            e = new Ex(r.ty, e.s, r.e, false);
        }
        return e;
    }

    private static boolean assignOp(Tok c) {
        if (c == null || c.kind != Tok.PUNCT) return false;
        switch (c.text) {
            case "=": case "+=": case "-=": case "*=": case "/=": case "%=": case "<<=": case ">>=": case "&=": case "^=": case "|=":
                return true;
            default:
                return false;
        }
    }

    private Ex parseAssign() {
        Ex l = parseTernary();
        if (assignOp(cur())) {
            String op = cur().text;
            p++;
            Ex r = parseAssign();
            if (op.equals("=")) {
                convert(r, l.ty);
            } else if (l.ty.isNumeric() && r.ty.isNumeric()) {
                char lb = l.ty.base();
                char rb = r.ty.base();
                if (lb == 'f' && (rb == 'i' || rb == 'u')) convert(r, r.ty.withBase('f'));
                else if (lb == 'u' && rb == 'i') convert(r, r.ty.withBase('u'));
            }
            return new Ex(l.ty, l.s, r.e, false);
        }
        return l;
    }

    private Ex parseTernary() {
        Ex c = parseBinary(1);
        if (at("?")) {
            p++;
            Ex a = parseAssign();
            expect(":");
            Ex b = parseAssign();
            unify(a, b);
            Ty ty = a.ty.unknown() ? b.ty : a.ty;
            return new Ex(ty, c.s, b.e, c.cnst && a.cnst && b.cnst);
        }
        return c;
    }

    private static int precedence(Tok c) {
        if (c == null || c.kind != Tok.PUNCT) return -1;
        switch (c.text) {
            case "||": return 1;
            case "^^": return 2;
            case "&&": return 3;
            case "|": return 4;
            case "^": return 5;
            case "&": return 6;
            case "==": case "!=": return 7;
            case "<": case ">": case "<=": case ">=": return 8;
            case "<<": case ">>": return 9;
            case "+": case "-": return 10;
            case "*": case "/": case "%": return 11;
            default: return -1;
        }
    }

    private Ex parseBinary(int min) {
        Ex left = parseUnary();
        while (true) {
            Tok c = cur();
            int prec = precedence(c);
            if (prec < min) return left;
            String op = c.text;
            p++;
            Ex right = parseBinary(prec + 1);
            left = combine(op, left, right);
        }
    }

    private Ex combine(String op, Ex l, Ex r) {
        boolean cnst = l.cnst && r.cnst;
        switch (op) {
            case "||": case "&&": case "^^":
                return new Ex(Ty.BOOL, l.s, r.e, cnst);
            case "<": case ">": case "<=": case ">=": case "==": case "!=":
                unify(l, r);
                return new Ex(Ty.BOOL, l.s, r.e, cnst);
            case "<<": case ">>":
                return new Ex(l.ty, l.s, r.e, cnst);
            case "&": case "|": case "^":
                unify(l, r);
                return new Ex(l.ty.isScalar() && !r.ty.isScalar() ? r.ty : l.ty, l.s, r.e, cnst);
            default:
                unify(l, r);
                return new Ex(arithType(op, l.ty, r.ty), l.s, r.e, cnst);
        }
    }

    private static Ty arithType(String op, Ty a, Ty b) {
        if (a.unknown() || b.unknown() || !a.isNumeric() || !b.isNumeric()) return Ty.UNKNOWN;
        if (a.isScalar() && b.isScalar()) return a;
        if (a.isScalar()) return b;
        if (b.isScalar()) return a;
        boolean ma = a.isMatrix();
        boolean mb = b.isMatrix();
        if (!ma && !mb) return a.cols() == b.cols() ? a : Ty.UNKNOWN;
        if (ma && mb) return op.equals("*") ? (a.cols() == b.rows() ? Ty.mat(b.cols(), a.rows()) : Ty.UNKNOWN) : a;
        if (ma) return op.equals("*") && a.cols() == b.cols() ? Ty.vec('f', a.rows()) : Ty.UNKNOWN;
        return op.equals("*") && a.rows() == b.rows() ? Ty.vec('f', b.cols()) : Ty.UNKNOWN;
    }

    /** Makes two numeric operands the same base type the way the old language did (int to uint to float). */
    private void unify(Ex l, Ex r) {
        Ty a = l.ty;
        Ty b = r.ty;
        if (a.unknown() || b.unknown() || !a.isNumeric() || !b.isNumeric()) return;
        char ba = a.base();
        char bb = b.base();
        if (ba == bb) return;
        char target = ba == 'f' || bb == 'f' ? 'f' : 'u';
        convert(l, a.withBase(target));
        convert(r, b.withBase(target));
    }

    private Ex parseUnary() {
        if (++nesting > MAX_NESTING) throw fail("the expression is nested too deeply");
        try {
            return unary();
        } finally {
            nesting--;
        }
    }

    private Ex unary() {
        Tok c = cur();
        if (c == null) throw fail("an expression is expected");
        if (c.kind == Tok.PUNCT) {
            switch (c.text) {
                case "+": case "-": case "!": case "~": {
                    int s = p;
                    p++;
                    Ex e = parseUnary();
                    return new Ex(c.text.equals("!") ? Ty.BOOL : e.ty, s, e.e, e.cnst);
                }
                case "++": case "--": {
                    int s = p;
                    p++;
                    Ex e = parseUnary();
                    return new Ex(e.ty, s, e.e, false);
                }
                default:
                    break;
            }
        }
        return parsePostfix();
    }

    private Ex parsePostfix() {
        Ex e = parsePrimary();
        while (true) {
            if (at(".")) {
                p++;
                Tok f = cur();
                if (f == null || f.kind != Tok.IDENT) throw fail("a field name is expected");
                p++;
                if (f.text.equals("length") && at("(")) {
                    p++;
                    expect(")");
                    e = new Ex(Ty.INT, e.s, p - 1, e.cnst);
                } else {
                    e = new Ex(fieldType(e.ty, f.text), e.s, p - 1, e.cnst);
                }
            } else if (at("[")) {
                p++;
                Ex idx = parseExpr();
                expect("]");
                e = new Ex(indexType(e.ty), e.s, p - 1, e.cnst && idx.cnst);
            } else if (at("++") || at("--")) {
                p++;
                e = new Ex(e.ty, e.s, p - 1, false);
            } else {
                return e;
            }
        }
    }

    private Ty fieldType(Ty ty, String field) {
        if (ty.unknown() || ty.isArray()) return Ty.UNKNOWN;
        Map<String, Ty> fields = structs.get(ty.name);
        if (fields != null) {
            Ty f = fields.get(field);
            return f == null ? Ty.UNKNOWN : f;
        }
        if (ty.isVector()) {
            int len = field.length();
            if (len < 1 || len > 4) return Ty.UNKNOWN;
            for (int i = 0; i < len; i++) if ("xyzwrgbastpq".indexOf(field.charAt(i)) < 0) return Ty.UNKNOWN;
            return Ty.vec(ty.base(), len);
        }
        return Ty.UNKNOWN;
    }

    private static Ty indexType(Ty ty) {
        if (ty.unknown()) return Ty.UNKNOWN;
        if (ty.isArray()) return ty.elem;
        if (ty.isMatrix()) return Ty.vec('f', ty.rows());
        if (ty.isVector()) return Ty.scalar(ty.base());
        return Ty.UNKNOWN;
    }

    private Ex parsePrimary() {
        Tok a = cur();
        if (a == null) throw fail("an expression is expected");
        int s = p;
        if (a.kind == Tok.NUM) {
            p++;
            Ex e = new Ex(numberType(a.text), s, s, true);
            e.intLit = e.ty == Ty.INT && plainDecimal(a.text);
            return e;
        }
        if (a.is("(")) {
            p++;
            Ex inner = parseExpr();
            expect(")");
            return new Ex(inner.ty, s, p - 1, inner.cnst);
        }
        if (a.kind != Tok.IDENT) throw fail("an expression is expected");
        if (a.text.equals("true") || a.text.equals("false")) {
            p++;
            return new Ex(Ty.BOOL, s, s, true);
        }
        if (isTypeName(a.text) && !a.text.equals("void")) return parseConstructor();
        if (atAhead(1, "(")) return parseCall();
        p++;
        Var v = lookup(a.text);
        if (v == null) {
            unknownNames.add(a.text);
            return new Ex(Ty.UNKNOWN, s, s, false);
        }
        return new Ex(v.ty, s, s, v.cnst);
    }

    private static boolean plainDecimal(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) if (!Lexer.digit(s.charAt(i))) return false;
        return s.length() == 1 || s.charAt(0) != '0';
    }

    private static Ty numberType(String s) {
        boolean hex = s.startsWith("0x") || s.startsWith("0X");
        char last = s.charAt(s.length() - 1);
        if (last == 'u' || last == 'U') return Ty.UINT;
        if (hex) return Ty.INT;
        if (s.indexOf('.') >= 0 || s.indexOf('e') >= 0 || s.indexOf('E') >= 0 || last == 'f' || last == 'F') return Ty.FLOAT;
        return Ty.INT;
    }

    private List<Ex> parseArgs() {
        List<Ex> args = new ArrayList<>();
        expect("(");
        if (accept(")")) return args;
        do {
            args.add(parseAssign());
        } while (accept(","));
        expect(")");
        return args;
    }

    private Ex parseConstructor() {
        int s = p;
        Ty ty = typeNamed(cur().text);
        p++;
        if (at("[")) {
            p++;
            ty = Ty.array(ty, arraySize());
        }
        List<Ex> args = parseArgs();
        boolean cnst = true;
        for (Ex a : args) cnst &= a.cnst;
        if (ty.isArray()) {
            for (Ex a : args) convert(a, ty.elem);
            if (ty.len < 0) ty = Ty.array(ty.elem, args.size());
        } else {
            Map<String, Ty> fields = structs.get(ty.name);
            if (fields != null && fields.size() == args.size()) {
                int i = 0;
                for (Ty ft : fields.values()) convert(args.get(i++), ft);
            }
        }
        return new Ex(ty, s, p - 1, cnst);
    }

    private Ex parseCall() {
        int s = p;
        String name = cur().text;
        p++;
        List<Ex> args = parseArgs();
        boolean cnst = true;
        boolean unknownArg = false;
        for (Ex a : args) {
            cnst &= a.cnst;
            unknownArg |= a.ty.unknown();
        }
        List<Fn> user = fns.get(name);
        if (user != null) {
            Fn pick = pickFn(user, args, unknownArg);
            if (pick == null) return new Ex(Ty.UNKNOWN, s, p - 1, false);
            applyArgs(pick.params, pick.out, args);
            return new Ex(pick.ret, s, p - 1, false);
        }
        List<Builtins.Sig> sigs = Builtins.sigs(name);
        if (sigs == null || unknownArg) return new Ex(sigs != null && sigs.size() == 1 ? sigs.get(0).ret : Ty.UNKNOWN, s, p - 1, false);
        Builtins.Sig best = null;
        int bestCost = Integer.MAX_VALUE;
        for (Builtins.Sig sig : sigs) {
            int c = cost(sig.params, sig.out, args);
            if (c >= 0 && c < bestCost) {
                best = sig;
                bestCost = c;
            }
        }
        if (best == null) return new Ex(Ty.UNKNOWN, s, p - 1, false);
        applyArgs(best.params, best.out, args);
        return new Ex(best.ret, s, p - 1, cnst && Builtins.constFunction(name));
    }

    private Fn pickFn(List<Fn> cands, List<Ex> args, boolean unknownArg) {
        Fn best = null;
        int bestCost = Integer.MAX_VALUE;
        int same = 0;
        Fn only = null;
        for (Fn f : cands) {
            if (f.params.length != args.size()) continue;
            same++;
            only = f;
            int c = cost(f.params, f.out, args);
            if (c >= 0 && c < bestCost) {
                best = f;
                bestCost = c;
            }
        }
        if (unknownArg && same > 1) return null;
        return best != null ? best : (same == 1 ? only : null);
    }

    /** How much converting is needed to call with these arguments; -1 when it cannot be done. */
    private static int cost(Ty[] params, boolean[] out, List<Ex> args) {
        if (params.length != args.size()) return -1;
        int total = 0;
        for (int i = 0; i < params.length; i++) {
            Ty a = args.get(i).ty;
            Ty pt = params[i];
            if (a.unknown() || pt.unknown() || a.name.equals(pt.name)) continue;
            if (out[i] || !implicitOk(a, pt)) return -1;
            total += a.base() == 'i' && pt.base() == 'u' ? 1 : 2;
        }
        return total;
    }

    private void applyArgs(Ty[] params, boolean[] out, List<Ex> args) {
        for (int i = 0; i < params.length && i < args.size(); i++) {
            if (!out[i]) convert(args.get(i), params[i]);
        }
    }

    // ---- conversions ----

    /** True when the old language converted a value of type {@code from} to {@code to} by itself. */
    private static boolean implicitOk(Ty from, Ty to) {
        if (from.unknown() || to.unknown() || from.isArray() || to.isArray() || from.isMatrix() || to.isMatrix()) return false;
        if (!from.isNumeric() || !to.isNumeric()) return false;
        if (from.isScalar() != to.isScalar() || from.cols() != to.cols()) return false;
        char a = from.base();
        char b = to.base();
        return (a == 'i' && (b == 'f' || b == 'u')) || (a == 'u' && b == 'f');
    }

    private void convert(Ex ex, Ty target) {
        if (ex.ty.unknown() || target.unknown() || ex.ty.name.equals(target.name) || !implicitOk(ex.ty, target)) return;
        conversions++;
        if (ex.intLit && target.isScalar()) {
            String txt = t.get(ex.s).text;
            if (target == Ty.FLOAT) edits.add(new Edit(ex.s, ex.s, null, null, txt + ".0"));
            else edits.add(new Edit(ex.s, ex.s, null, null, txt + "u"));
        } else {
            edits.add(new Edit(ex.s, ex.e, target.name + "(", ")", null));
        }
        ex.ty = target;
        ex.intLit = false;
    }

    // ---- writing ----

    private static boolean needSpace(String prev, String next) {
        if (prev.isEmpty()) return false;
        char a = prev.charAt(prev.length() - 1);
        char b = next.charAt(0);
        boolean aw = Lexer.identPart(a) || (a == '.' && prev.length() > 1 && Lexer.digit(prev.charAt(0)));
        boolean bw = Lexer.identPart(b) || (b == '.' && next.length() > 1 && Lexer.digit(next.charAt(1)));
        if (aw && bw) return true;
        String ops = "+-*/%&|^<>=!";
        return ops.indexOf(a) >= 0 && ops.indexOf(b) >= 0;
    }

    private static final class Sink {
        final StringBuilder sb = new StringBuilder();
        int cur = 1;
        boolean fresh = true;
        String last = "";

        void put(String text, int line) {
            if (line > 0 && line != cur) {
                if (line > cur && line - cur <= 6) {
                    for (int k = cur; k < line; k++) sb.append('\n');
                } else {
                    sb.append('\n').append("#line ").append(line).append(" 1\n");
                }
                cur = line;
                fresh = true;
            } else if (!fresh && needSpace(last, text)) {
                sb.append(' ');
            }
            sb.append(text);
            fresh = false;
            last = text;
        }
    }

    private Out emit(boolean failed) {
        if (mainStart < 0) moves.clear(); // nowhere to put them: leave them where they are
        boolean[] removed = new boolean[n];
        for (Move m : moves) for (int i = m.eq; i <= m.end && i < n; i++) removed[i] = true;
        for (Move m : strips) for (int i = m.eq; i <= m.end && i < n; i++) removed[i] = true;
        Map<Integer, List<Edit>> starts = new HashMap<>();
        Map<Integer, List<Edit>> ends = new HashMap<>();
        for (Edit e : edits) {
            List<Edit> a = starts.get(e.s);
            if (a == null) {
                a = new ArrayList<>();
                starts.put(e.s, a);
            }
            a.add(e);
            List<Edit> b = ends.get(e.e);
            if (b == null) {
                b = new ArrayList<>();
                ends.put(e.e, b);
            }
            b.add(e);
        }
        for (List<Edit> l : starts.values()) {
            Collections.sort(l, new Comparator<Edit>() {
                @Override
                public int compare(Edit x, Edit y) {
                    return Integer.compare(y.e, x.e);
                }
            });
        }
        for (List<Edit> l : ends.values()) {
            Collections.sort(l, new Comparator<Edit>() {
                @Override
                public int compare(Edit x, Edit y) {
                    return Integer.compare(y.s, x.s);
                }
            });
        }
        Map<String, String> defaults = new LinkedHashMap<>();
        for (Move m : strips) {
            Sink plain = new Sink();
            writeRange(plain, m.eq + 1, m.end, starts, ends, removed, false);
            defaults.put(m.name, plain.sb.toString());
        }
        Sink sink = new Sink();
        int total = n;
        for (int i = 0; i < total; i++) {
            if (removed[i]) continue;
            if (i == mainStart && !moves.isEmpty()) writeInit(sink, starts, ends, removed);
            writeToken(sink, i, starts, ends);
            if (i == mainBrace && !moves.isEmpty()) sink.put("vbv_initGlobals();", t.get(i).line);
        }
        return new Out(sink.sb.toString(), defaults, uniforms, problems, unknownNames, failed, conversions, moves.size());
    }

    private void writeInit(Sink sink, Map<Integer, List<Edit>> starts, Map<Integer, List<Edit>> ends, boolean[] removed) {
        sink.put("void vbv_initGlobals()", moves.get(0).line);
        sink.put("{", moves.get(0).line);
        for (Move m : moves) {
            sink.put(m.name, m.line);
            sink.put("=", m.line);
            writeRange(sink, m.eq + 1, m.end, starts, ends, removed, true);
            sink.put(";", m.line);
        }
        sink.put("}", moves.get(moves.size() - 1).line);
    }

    private void writeRange(Sink sink, int from, int to, Map<Integer, List<Edit>> starts, Map<Integer, List<Edit>> ends,
                            boolean[] removed, boolean withLines) {
        for (int i = from; i <= to && i < n; i++) {
            if (withLines) writeToken(sink, i, starts, ends);
            else writeTokenNoLine(sink, i, starts, ends);
        }
    }

    private void writeTokenNoLine(Sink sink, int i, Map<Integer, List<Edit>> starts, Map<Integer, List<Edit>> ends) {
        List<Edit> st = starts.get(i);
        String replace = null;
        if (st != null) {
            for (Edit e : st) {
                if (e.pre != null) sink.put(e.pre, 0);
                if (e.replace != null) replace = e.replace;
            }
        }
        sink.put(replace != null ? replace : t.get(i).text, 0);
        List<Edit> en = ends.get(i);
        if (en != null) for (Edit e : en) if (e.post != null) sink.put(e.post, 0);
    }

    private void writeToken(Sink sink, int i, Map<Integer, List<Edit>> starts, Map<Integer, List<Edit>> ends) {
        int line = t.get(i).line;
        List<Edit> st = starts.get(i);
        String replace = null;
        if (st != null) {
            for (Edit e : st) {
                if (e.pre != null) sink.put(e.pre, line);
                if (e.replace != null) replace = e.replace;
            }
        }
        sink.put(replace != null ? replace : t.get(i).text, line);
        List<Edit> en = ends.get(i);
        if (en != null) for (Edit e : en) if (e.post != null) sink.put(e.post, line);
    }
}

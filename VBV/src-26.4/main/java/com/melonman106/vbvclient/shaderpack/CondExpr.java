package com.melonman106.vbvclient.shaderpack;

import java.util.Map;

/**
 * The expression of an {@code #if}, as in C: integers (decimal, hex, octal), names of macros, {@code defined X} and
 * {@code defined(X)}, {@code ! ~ - +}, {@code * / %}, {@code + -}, {@code << >>}, {@code < <= > >=}, {@code == !=},
 * {@code & ^ |}, {@code && ||} and {@code ?:}. A name that is not a macro is 0. A macro is its text read as an expression
 * (so {@code #define N (A + 1)} works). No game classes.
 *
 * <p>Anything else (a decimal number, a macro with arguments, a macro with no value, a bad name) is an error, never a guess:
 * {@link #eval} throws {@link Bad}. {@code && || ?:} do not evaluate the side that is not used, as in C, so a division by
 * zero or a bad name there is not an error.</p>
 */
public final class CondExpr {
    /** The expression cannot be evaluated. */
    public static final class Bad extends Exception {
        private static final long serialVersionUID = 1L;

        public Bad(String message) {
            super(message);
        }
    }

    private static final int MAX_DEPTH = 24;
    private static final int MAX_LENGTH = 4000;

    private final String text;
    private final Map<String, String> macros;
    private final int depth;
    private int pos;

    private CondExpr(String text, Map<String, String> macros, int depth) {
        this.text = text;
        this.macros = macros;
        this.depth = depth;
    }

    public static long eval(String expression, Map<String, String> macros) throws Bad {
        return evalDepth(expression, macros, 0);
    }

    public static boolean isTrue(String expression, Map<String, String> macros) throws Bad {
        return eval(expression, macros) != 0;
    }

    private static long evalDepth(String expression, Map<String, String> macros, int depth) throws Bad {
        if (depth > MAX_DEPTH) throw new Bad("macros nest too deep");
        String source = stripComments(expression).trim();
        if (source.isEmpty()) throw new Bad("empty expression");
        if (source.length() > MAX_LENGTH) throw new Bad("expression too long");
        CondExpr parser = new CondExpr(source, macros, depth);
        long value = parser.ternary(true);
        parser.skipSpace();
        if (parser.pos < source.length()) throw new Bad("unexpected '" + source.charAt(parser.pos) + "'");
        return value;
    }

    static String stripComments(String s) {
        StringBuilder out = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            if (s.startsWith("//", i)) break;
            if (s.startsWith("/*", i)) {
                int end = s.indexOf("*/", i + 2);
                if (end < 0) break;
                out.append(' ');
                i = end + 2;
                continue;
            }
            out.append(s.charAt(i++));
        }
        return out.toString();
    }

    private void skipSpace() {
        while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
    }

    private boolean accept(String op) {
        skipSpace();
        if (!text.startsWith(op, pos)) return false;
        // "&" must not eat the first half of "&&", "|" of "||", "<" of "<<" or "<=", and so on.
        char next = pos + op.length() < text.length() ? text.charAt(pos + op.length()) : '\0';
        if (op.equals("&") && next == '&') return false;
        if (op.equals("|") && next == '|') return false;
        if ((op.equals("<") || op.equals(">")) && (next == op.charAt(0) || next == '=')) return false;
        if ((op.equals("=") || op.equals("!")) && next == '=') return false;
        pos += op.length();
        return true;
    }

    private long ternary(boolean live) throws Bad {
        long condition = or(live);
        if (accept("?")) {
            long a = ternary(live && condition != 0);
            if (!accept(":")) throw new Bad("':' expected");
            long b = ternary(live && condition == 0);
            return condition != 0 ? a : b;
        }
        return condition;
    }

    private long or(boolean live) throws Bad {
        long left = and(live);
        while (accept("||")) {
            long right = and(live && left == 0);
            left = (left != 0 || right != 0) ? 1 : 0;
        }
        return left;
    }

    private long and(boolean live) throws Bad {
        long left = bitOr(live);
        while (accept("&&")) {
            long right = bitOr(live && left != 0);
            left = (left != 0 && right != 0) ? 1 : 0;
        }
        return left;
    }

    private long bitOr(boolean live) throws Bad {
        long left = bitXor(live);
        while (accept("|")) left |= bitXor(live);
        return left;
    }

    private long bitXor(boolean live) throws Bad {
        long left = bitAnd(live);
        while (accept("^")) left ^= bitAnd(live);
        return left;
    }

    private long bitAnd(boolean live) throws Bad {
        long left = equality(live);
        while (accept("&")) left &= equality(live);
        return left;
    }

    private long equality(boolean live) throws Bad {
        long left = relational(live);
        while (true) {
            if (accept("==")) left = left == relational(live) ? 1 : 0;
            else if (accept("!=")) left = left != relational(live) ? 1 : 0;
            else return left;
        }
    }

    private long relational(boolean live) throws Bad {
        long left = shift(live);
        while (true) {
            if (accept("<=")) left = left <= shift(live) ? 1 : 0;
            else if (accept(">=")) left = left >= shift(live) ? 1 : 0;
            else if (accept("<")) left = left < shift(live) ? 1 : 0;
            else if (accept(">")) left = left > shift(live) ? 1 : 0;
            else return left;
        }
    }

    private long shift(boolean live) throws Bad {
        long left = additive(live);
        while (true) {
            if (accept("<<")) {
                long n = additive(live);
                left = n < 0 || n > 62 ? 0 : left << n;
            } else if (accept(">>")) {
                long n = additive(live);
                left = n < 0 || n > 62 ? 0 : left >> n;
            } else return left;
        }
    }

    private long additive(boolean live) throws Bad {
        long left = multiplicative(live);
        while (true) {
            if (accept("+")) left += multiplicative(live);
            else if (accept("-")) left -= multiplicative(live);
            else return left;
        }
    }

    private long multiplicative(boolean live) throws Bad {
        long left = unary(live);
        while (true) {
            if (accept("*")) {
                left *= unary(live);
            } else if (accept("/")) {
                long right = unary(live);
                if (right == 0) {
                    if (live) throw new Bad("division by zero");
                    left = 0;
                } else left /= right;
            } else if (accept("%")) {
                long right = unary(live);
                if (right == 0) {
                    if (live) throw new Bad("division by zero");
                    left = 0;
                } else left %= right;
            } else return left;
        }
    }

    private long unary(boolean live) throws Bad {
        skipSpace();
        if (accept("!")) return unary(live) == 0 ? 1 : 0;
        if (accept("~")) return ~unary(live);
        if (accept("-")) return -unary(live);
        if (accept("+")) return unary(live);
        return primary(live);
    }

    private long primary(boolean live) throws Bad {
        skipSpace();
        if (pos >= text.length()) throw new Bad("value expected");
        char c = text.charAt(pos);
        if (c == '(') {
            pos++;
            long v = ternary(live);
            if (!accept(")")) throw new Bad("')' expected");
            return v;
        }
        if (c >= '0' && c <= '9') return number();
        if (c == '_' || Character.isLetter(c)) {
            String name = identifier();
            if (name.equals("defined")) return defined();
            skipSpace();
            if (pos < text.length() && text.charAt(pos) == '(') {
                if (!live) {
                    skipCall();
                    return 0;
                }
                throw new Bad("macro with arguments: " + name + "(...)");
            }
            return macroValue(name, live);
        }
        throw new Bad("unexpected '" + c + "'");
    }

    private void skipCall() throws Bad {
        int level = 0;
        while (pos < text.length()) {
            char c = text.charAt(pos++);
            if (c == '(') level++;
            else if (c == ')' && --level == 0) return;
        }
        throw new Bad("')' expected");
    }

    private long macroValue(String name, boolean live) throws Bad {
        if (!macros.containsKey(name)) return 0;
        if (!live) return 0;
        String value = macros.get(name);
        if (value == null || stripComments(value).trim().isEmpty()) throw new Bad("macro " + name + " has no value");
        try {
            return evalDepth(value, macros, depth + 1);
        } catch (Bad e) {
            throw new Bad("macro " + name + ": " + e.getMessage());
        }
    }

    private long defined() throws Bad {
        skipSpace();
        boolean paren = pos < text.length() && text.charAt(pos) == '(';
        if (paren) pos++;
        skipSpace();
        if (pos >= text.length() || !(text.charAt(pos) == '_' || Character.isLetter(text.charAt(pos)))) throw new Bad("name expected after defined");
        String name = identifier();
        if (paren && !accept(")")) throw new Bad("')' expected after defined(");
        return macros.containsKey(name) ? 1 : 0;
    }

    private String identifier() {
        int start = pos;
        while (pos < text.length() && (text.charAt(pos) == '_' || Character.isLetterOrDigit(text.charAt(pos)))) pos++;
        return text.substring(start, pos);
    }

    private long number() throws Bad {
        int start = pos;
        if (text.startsWith("0x", pos) || text.startsWith("0X", pos)) {
            pos += 2;
            int digits = pos;
            while (pos < text.length() && Character.digit(text.charAt(pos), 16) >= 0) pos++;
            if (pos == digits) throw new Bad("bad hexadecimal number");
            long v = parse(text.substring(digits, pos), 16);
            suffix();
            return v;
        }
        while (pos < text.length() && Character.isDigit(text.charAt(pos))) pos++;
        if (pos < text.length() && (text.charAt(pos) == '.' || text.charAt(pos) == 'e' || text.charAt(pos) == 'E')) {
            throw new Bad("a decimal number is not allowed in #if: " + text.substring(start, Math.min(text.length(), pos + 4)));
        }
        String digits = text.substring(start, pos);
        boolean octal = digits.length() > 1 && digits.charAt(0) == '0';
        long v = parse(digits, octal ? 8 : 10);
        suffix();
        return v;
    }

    private void suffix() throws Bad {
        while (pos < text.length() && "uUlL".indexOf(text.charAt(pos)) >= 0) pos++;
        if (pos < text.length() && (text.charAt(pos) == '_' || Character.isLetterOrDigit(text.charAt(pos)))) throw new Bad("bad number");
    }

    private static long parse(String digits, int radix) throws Bad {
        try {
            return Long.parseLong(digits, radix);
        } catch (NumberFormatException e) {
            throw new Bad("bad number " + digits);
        }
    }
}

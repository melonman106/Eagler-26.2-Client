package com.melonman106.vbvclient.rpo;

import com.melonman106.vbvclient.mods.ModVersion;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The expressions used in Respackopts conditions and expansions, for the part of the language that packs use for
 * decisions: {@code !  -  * / %  + -  < <= > >=  == !=  &  |  ||}, parentheses, numbers, single- or double-quoted strings,
 * {@code true} and {@code false}, entries and categories by name ({@code someCategory.someOption}), enum choices
 * ({@code elytra.colorful}, {@code elytra.value}, {@code elytra[0]}), {@code version('id', 'predicate')},
 * {@code date(y, m, d)}, {@code time(h, m, s)}, {@code date.today} and {@code time.now}.
 *
 * <p>This is a reading of the Respackopts documentation, not a copy of the original language. Its docs do not give a
 * precedence table, so the usual C-like order is used (lowest to highest: {@code ||}, {@code |}, {@code &},
 * {@code == !=}, {@code < <= > >=}, {@code + -}, {@code * / %}, unary, then {@code . [] ()}). {@code ||} joins text, as
 * the docs say; {@code |} and {@code &} are or and and. Lambdas, assignments, {@code runScript} and the other
 * script-file features are not supported: such a script fails to compile and the caller keeps the pack's plain files.</p>
 *
 * <p>Plain Java; every problem is a {@link ScriptException}, and a script is cut off at {@link #MAX_SOURCE} characters.</p>
 */
public final class RpoScript {
    public static final int MAX_SOURCE = 4000;
    private static final int MAX_DEPTH = 64;

    /** What a script can see. */
    public interface Env {
        /** A top-level name: an entry or category of the pack (or the pack's id), or null when there is none. */
        Object lookup(String name);

        /** The version of a mod ("minecraft", "fabricloader", ...), or null when it is not present. */
        String versionOf(String id);

        /** {year, month, day} now. */
        int[] today();

        /** {hour, minute, second} now. */
        int[] now();
    }

    public static final class ScriptException extends Exception {
        private static final long serialVersionUID = 1L;

        public ScriptException(String message) {
            super(message);
        }
    }

    /** A category of options: names to entries or further categories. */
    public static final class Category {
        private final Map<String, Object> entries = new LinkedHashMap<>();

        public Category put(String name, Object value) {
            entries.put(name, value);
            return this;
        }

        public Object get(String name) {
            return entries.get(name);
        }
    }

    /** One choice of an enum entry. {@code selected} is the index the player picked, {@code index} is this choice's own. */
    public static final class EnumOption {
        private final List<String> values;
        private final int selected;
        private final int index;

        public EnumOption(List<String> values, int selected, int index) {
            this.values = values;
            this.selected = selected;
            this.index = index;
        }

        String name() {
            return values.get(index);
        }

        boolean isSelected() {
            return index == selected;
        }

        int index() {
            return index;
        }
    }

    private static final class DateValue {
        final int year, month, day;

        DateValue(int[] ymd) {
            year = ymd[0];
            month = ymd[1];
            day = ymd[2];
        }

        long key() {
            return year * 10_000L + month * 100L + day;
        }
    }

    private static final class TimeValue {
        final int hour, minute, second;

        TimeValue(int[] hms) {
            hour = hms[0];
            minute = hms[1];
            second = hms[2];
        }

        long key() {
            return hour * 10_000L + minute * 100L + second;
        }
    }

    private enum Namespace { DATE, TIME }

    // ---- syntax tree ----

    private interface Node {
        Object eval(Env env, int depth) throws ScriptException;
    }

    private final Node root;
    private final String source;

    private RpoScript(Node root, String source) {
        this.root = root;
        this.source = source;
    }

    public String source() {
        return source;
    }

    public static RpoScript compile(String source) throws ScriptException {
        if (source == null || source.trim().isEmpty()) throw new ScriptException("the script is empty");
        if (source.length() > MAX_SOURCE) throw new ScriptException("the script is too long");
        Parser parser = new Parser(source);
        Node node = parser.parseAll();
        return new RpoScript(node, source);
    }

    /** Evaluates to a value of any kind (Boolean, Double, String, enum option, date, time). */
    public Object eval(Env env) throws ScriptException {
        return root.eval(env, 0);
    }

    /** A condition: the result must be a yes/no (an enum choice counts as "is it the selected one"). */
    public boolean evalBoolean(Env env) throws ScriptException {
        return asBoolean(eval(env));
    }

    /** The result as text, the way an expansion puts it into a file: whole numbers without ".0". */
    public String evalString(Env env) throws ScriptException {
        return asString(eval(env));
    }

    // ---- coercion ----

    static boolean asBoolean(Object value) throws ScriptException {
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof EnumOption) return ((EnumOption) value).isSelected();
        throw new ScriptException("expected yes/no, found " + describe(value));
    }

    static double asNumber(Object value) throws ScriptException {
        if (value instanceof Double) return (Double) value;
        if (value instanceof EnumOption) return ((EnumOption) value).index();
        throw new ScriptException("expected a number, found " + describe(value));
    }

    static String asString(Object value) throws ScriptException {
        if (value instanceof String) return (String) value;
        if (value instanceof Boolean) return value.toString();
        if (value instanceof Double) return number((Double) value);
        if (value instanceof EnumOption) return ((EnumOption) value).name();
        if (value instanceof DateValue) {
            DateValue d = (DateValue) value;
            return pad(d.year, 4) + "-" + pad(d.month, 2) + "-" + pad(d.day, 2);
        }
        if (value instanceof TimeValue) {
            TimeValue t = (TimeValue) value;
            return pad(t.hour, 2) + ":" + pad(t.minute, 2) + ":" + pad(t.second, 2);
        }
        throw new ScriptException("expected text, found " + describe(value));
    }

    /** Whole numbers print without a decimal point, so "0" and not "0.0" lands in a JSON file. */
    public static String number(double value) {
        if (value == Math.rint(value) && Math.abs(value) < 1e15) return Long.toString((long) value);
        return Double.toString(value);
    }

    private static String pad(int value, int width) {
        String s = Integer.toString(value);
        StringBuilder out = new StringBuilder();
        for (int i = s.length(); i < width; i++) out.append('0');
        return out.append(s).toString();
    }

    private static String describe(Object value) {
        if (value == null) return "nothing";
        if (value instanceof Boolean) return "a yes/no";
        if (value instanceof Double) return "a number";
        if (value instanceof String) return "text";
        if (value instanceof Category) return "a category";
        if (value instanceof EnumOption) return "a choice";
        if (value instanceof DateValue) return "a date";
        if (value instanceof TimeValue) return "a time";
        if (value instanceof Namespace) return "a name that needs a '.' after it";
        return "something else";
    }

    private static boolean sameValue(Object a, Object b) throws ScriptException {
        if (a instanceof EnumOption || b instanceof EnumOption) {
            Object other = a instanceof EnumOption ? b : a;
            EnumOption option = (EnumOption) (a instanceof EnumOption ? a : b);
            if (other instanceof EnumOption) return option.index() == ((EnumOption) other).index();
            if (other instanceof String) return option.name().equals(other);
            if (other instanceof Double) return option.index() == (Double) other;
            if (other instanceof Boolean) return option.isSelected() == (Boolean) other;
            return false;
        }
        if (a instanceof Boolean && b instanceof Boolean) return a.equals(b);
        if (a instanceof Double && b instanceof Double) return ((Double) a).doubleValue() == ((Double) b).doubleValue();
        if (a instanceof String && b instanceof String) return a.equals(b);
        if (a instanceof DateValue && b instanceof DateValue) return ((DateValue) a).key() == ((DateValue) b).key();
        if (a instanceof TimeValue && b instanceof TimeValue) return ((TimeValue) a).key() == ((TimeValue) b).key();
        return false;
    }

    private static int compareValues(Object a, Object b) throws ScriptException {
        if (a instanceof DateValue && b instanceof DateValue) return Long.compare(((DateValue) a).key(), ((DateValue) b).key());
        if (a instanceof TimeValue && b instanceof TimeValue) return Long.compare(((TimeValue) a).key(), ((TimeValue) b).key());
        if (a instanceof String && b instanceof String) return ((String) a).compareTo((String) b);
        return Double.compare(asNumber(a), asNumber(b));
    }

    // ---- parser ----

    private static final class Parser {
        private final String src;
        private int pos;

        Parser(String src) {
            this.src = src;
        }

        Node parseAll() throws ScriptException {
            Node node = concat();
            skip();
            if (pos < src.length()) throw error("unexpected '" + src.charAt(pos) + "'");
            return node;
        }

        private ScriptException error(String message) {
            return new ScriptException(message + " (at " + (pos + 1) + ")");
        }

        private void skip() {
            while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
        }

        private boolean accept(String op) {
            skip();
            if (!src.startsWith(op, pos)) return false;
            pos += op.length();
            return true;
        }

        /** An operator that must not be the start of a longer one ('|' but not '||', '<' but not '<='). */
        private boolean acceptExact(String op, String... longer) {
            skip();
            if (!src.startsWith(op, pos)) return false;
            for (String l : longer) if (src.startsWith(l, pos)) return false;
            pos += op.length();
            return true;
        }

        private interface Binary {
            Object apply(Object a, Object b) throws ScriptException;
        }

        private static Node binary(Node a, Node b, Binary op) {
            return (env, depth) -> {
                if (depth > MAX_DEPTH) throw new ScriptException("the script is nested too deeply");
                return op.apply(a.eval(env, depth + 1), b.eval(env, depth + 1));
            };
        }

        private Node concat() throws ScriptException {
            Node left = or();
            while (accept("||")) {
                Node right = or();
                left = binary(left, right, (a, b) -> asString(a) + asString(b));
            }
            return left;
        }

        private Node or() throws ScriptException {
            Node left = and();
            while (acceptExact("|", "||")) {
                Node right = and();
                left = binary(left, right, (a, b) -> asBoolean(a) || asBoolean(b));
            }
            return left;
        }

        private Node and() throws ScriptException {
            Node left = equality();
            while (acceptExact("&", "&&")) {
                Node right = equality();
                left = binary(left, right, (a, b) -> asBoolean(a) && asBoolean(b));
            }
            skip();
            if (src.startsWith("&&", pos)) throw error("use & for 'and' (&& is not part of the language)");
            return left;
        }

        private Node equality() throws ScriptException {
            Node left = relational();
            while (true) {
                if (accept("==")) {
                    Node right = relational();
                    left = binary(left, right, (a, b) -> sameValue(a, b));
                } else if (accept("!=")) {
                    Node right = relational();
                    left = binary(left, right, (a, b) -> !sameValue(a, b));
                } else {
                    return left;
                }
            }
        }

        private Node relational() throws ScriptException {
            Node left = additive();
            while (true) {
                if (accept("<=")) left = binary(left, additive(), (a, b) -> compareValues(a, b) <= 0);
                else if (accept(">=")) left = binary(left, additive(), (a, b) -> compareValues(a, b) >= 0);
                else if (acceptExact("<", "<=")) left = binary(left, additive(), (a, b) -> compareValues(a, b) < 0);
                else if (acceptExact(">", ">=")) left = binary(left, additive(), (a, b) -> compareValues(a, b) > 0);
                else return left;
            }
        }

        private Node additive() throws ScriptException {
            Node left = multiplicative();
            while (true) {
                if (acceptExact("+")) {
                    left = binary(left, multiplicative(), (a, b) -> {
                        if (a instanceof String || b instanceof String) return asString(a) + asString(b);
                        return asNumber(a) + asNumber(b);
                    });
                } else if (acceptExact("-")) {
                    left = binary(left, multiplicative(), (a, b) -> asNumber(a) - asNumber(b));
                } else {
                    return left;
                }
            }
        }

        private Node multiplicative() throws ScriptException {
            Node left = unary();
            while (true) {
                if (acceptExact("*")) {
                    left = binary(left, unary(), (a, b) -> asNumber(a) * asNumber(b));
                } else if (acceptExact("/")) {
                    left = binary(left, unary(), (a, b) -> {
                        double divisor = asNumber(b);
                        if (divisor == 0) throw new ScriptException("division by zero");
                        return asNumber(a) / divisor;
                    });
                } else if (acceptExact("%")) {
                    left = binary(left, unary(), (a, b) -> {
                        double divisor = asNumber(b);
                        if (divisor == 0) throw new ScriptException("division by zero");
                        return asNumber(a) % divisor;
                    });
                } else {
                    return left;
                }
            }
        }

        private Node unary() throws ScriptException {
            skip();
            if (pos < src.length() && src.charAt(pos) == '!' && !src.startsWith("!=", pos)) {
                pos++;
                Node inner = unary();
                return (env, depth) -> !asBoolean(inner.eval(env, depth + 1));
            }
            if (pos < src.length() && src.charAt(pos) == '-') {
                pos++;
                Node inner = unary();
                return (env, depth) -> -asNumber(inner.eval(env, depth + 1));
            }
            return postfix();
        }

        private Node postfix() throws ScriptException {
            Node node = primary();
            while (true) {
                skip();
                if (pos < src.length() && src.charAt(pos) == '.') {
                    pos++;
                    skip();
                    String name = identifier();
                    if (name == null) throw error("a name is expected after '.'");
                    node = property(node, name);
                } else if (pos < src.length() && src.charAt(pos) == '[') {
                    pos++;
                    Node index = concat();
                    skip();
                    if (pos >= src.length() || src.charAt(pos) != ']') throw error("']' is expected");
                    pos++;
                    node = index(node, index);
                } else {
                    return node;
                }
            }
        }

        private static Node property(Node target, String name) {
            return (env, depth) -> {
                Object value = target.eval(env, depth + 1);
                if (value instanceof Category) {
                    Object found = ((Category) value).get(name);
                    if (found == null) throw new ScriptException("there is no option '" + name + "'");
                    return found;
                }
                if (value instanceof EnumOption) {
                    EnumOption option = (EnumOption) value;
                    if (name.equals("value")) return new EnumOption(option.values, option.selected, option.selected);
                    int at = option.values.indexOf(name);
                    if (at < 0) throw new ScriptException("'" + name + "' is not one of the choices");
                    return new EnumOption(option.values, option.selected, at);
                }
                if (value instanceof Namespace) {
                    if (value == Namespace.DATE && name.equals("today")) return new DateValue(env.today());
                    if (value == Namespace.TIME && name.equals("now")) return new TimeValue(env.now());
                    throw new ScriptException("unknown name '" + name + "'");
                }
                if (value instanceof DateValue) {
                    DateValue d = (DateValue) value;
                    switch (name) {
                        case "year": return (double) d.year;
                        case "month": return (double) d.month;
                        case "day": return (double) d.day;
                        default: throw new ScriptException("a date has no '" + name + "'");
                    }
                }
                if (value instanceof TimeValue) {
                    TimeValue t = (TimeValue) value;
                    switch (name) {
                        case "hour": return (double) t.hour;
                        case "minute": return (double) t.minute;
                        case "second": return (double) t.second;
                        default: throw new ScriptException("a time has no '" + name + "'");
                    }
                }
                throw new ScriptException("'" + name + "' cannot be read from " + describe(value));
            };
        }

        private static Node index(Node target, Node position) {
            return (env, depth) -> {
                Object value = target.eval(env, depth + 1);
                double at = asNumber(position.eval(env, depth + 1));
                if (!(value instanceof EnumOption)) throw new ScriptException("[ ] only works on a list of choices");
                EnumOption option = (EnumOption) value;
                if (at != Math.rint(at) || at < 0 || at >= option.values.size()) throw new ScriptException("there is no choice number " + number(at));
                return new EnumOption(option.values, option.selected, (int) at);
            };
        }

        private String identifier() {
            skip();
            int start = pos;
            if (pos >= src.length()) return null;
            char c = src.charAt(pos);
            if (!(c == '_' || Character.isLetter(c))) return null;
            pos++;
            while (pos < src.length()) {
                char d = src.charAt(pos);
                if (d == '_' || Character.isLetterOrDigit(d)) pos++;
                else break;
            }
            return src.substring(start, pos);
        }

        private Node primary() throws ScriptException {
            skip();
            if (pos >= src.length()) throw error("more of the expression is expected");
            char c = src.charAt(pos);
            if (c == '(') {
                pos++;
                Node inner = concat();
                skip();
                if (pos >= src.length() || src.charAt(pos) != ')') throw error("')' is expected");
                pos++;
                return inner;
            }
            if (c == '\'' || c == '"') return literal(stringLiteral());
            if (c >= '0' && c <= '9' || c == '.') return literal(numberLiteral());
            String name = identifier();
            if (name == null) throw error("unexpected '" + c + "'");
            if (name.equals("true")) return literal(Boolean.TRUE);
            if (name.equals("false")) return literal(Boolean.FALSE);
            skip();
            if (pos < src.length() && src.charAt(pos) == '(') {
                pos++;
                List<Node> args = new ArrayList<>();
                skip();
                if (pos < src.length() && src.charAt(pos) == ')') {
                    pos++;
                } else {
                    while (true) {
                        args.add(concat());
                        skip();
                        if (pos >= src.length()) throw error("')' is expected");
                        if (src.charAt(pos) == ',') {
                            pos++;
                        } else if (src.charAt(pos) == ')') {
                            pos++;
                            break;
                        } else {
                            throw error("',' or ')' is expected");
                        }
                    }
                }
                return call(name, args);
            }
            return (env, depth) -> {
                Object found = env.lookup(name);
                if (found != null) return found;
                if (name.equals("date")) return Namespace.DATE;
                if (name.equals("time")) return Namespace.TIME;
                throw new ScriptException("there is no option '" + name + "'");
            };
        }

        private static Node literal(Object value) {
            return (env, depth) -> value;
        }

        private String stringLiteral() throws ScriptException {
            char quote = src.charAt(pos++);
            StringBuilder out = new StringBuilder();
            while (true) {
                if (pos >= src.length()) throw error("a text that is never closed");
                char c = src.charAt(pos++);
                if (c == quote) return out.toString();
                if (c == '\\' && pos < src.length()) {
                    char e = src.charAt(pos++);
                    switch (e) {
                        case 'n': out.append('\n'); break;
                        case 't': out.append('\t'); break;
                        default: out.append(e);
                    }
                } else {
                    out.append(c);
                }
            }
        }

        private Double numberLiteral() throws ScriptException {
            int start = pos;
            while (pos < src.length() && (Character.isDigit(src.charAt(pos)) || src.charAt(pos) == '.')) pos++;
            try {
                return Double.parseDouble(src.substring(start, pos));
            } catch (NumberFormatException e) {
                throw error("'" + src.substring(start, pos) + "' is not a number");
            }
        }

        /** A predicate is one or more tokens (joined by {@code ||}); a token with an operator must have a version after it. */
        private static boolean validPredicate(String predicate) {
            if (predicate == null || predicate.isBlank()) return false;
            for (String alternative : predicate.split("\\|\\|", -1)) {
                String trimmed = alternative.trim();
                if (trimmed.isEmpty()) return false;
                for (String token : trimmed.split("\\s+")) {
                    String rest = token;
                    while (!rest.isEmpty() && "<>=~^".indexOf(rest.charAt(0)) >= 0) rest = rest.substring(1);
                    if (rest.isEmpty()) return false;
                }
            }
            return true;
        }

        private static int whole(Object value, String what, int min, int max) throws ScriptException {
            double d = asNumber(value);
            if (d != Math.rint(d) || Double.isInfinite(d) || d < min || d > max) {
                throw new ScriptException(what + " must be a whole number from " + min + " to " + max + ", not " + number(d));
            }
            return (int) d;
        }

        private static int daysIn(int year, int month) {
            switch (month) {
                case 2: return (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) ? 29 : 28;
                case 4: case 6: case 9: case 11: return 30;
                default: return 31;
            }
        }

        private Node call(String name, List<Node> args) throws ScriptException {
            switch (name) {
                case "version":
                    if (args.size() != 2) throw error("version(mod, predicate) takes two values");
                    return (env, depth) -> {
                        String id = asString(args.get(0).eval(env, depth + 1));
                        String predicate = asString(args.get(1).eval(env, depth + 1));
                        // Checked even when the mod is missing, so a typo is reported on every machine, not only where the mod is installed.
                        if (!validPredicate(predicate)) throw new ScriptException("'" + predicate + "' is not a version predicate");
                        String have = env.versionOf(id);
                        if (have == null) return Boolean.FALSE;
                        try {
                            ModVersion.Range range = ModVersion.Range.parse(predicate);
                            return range != null && range.matches(ModVersion.parse(have));
                        } catch (RuntimeException e) {
                            throw new ScriptException("'" + predicate + "' is not a version predicate");
                        }
                    };
                case "date":
                    if (args.size() != 3) throw error("date(year, month, day) takes three numbers");
                    return (env, depth) -> {
                        int year = whole(args.get(0).eval(env, depth + 1), "the year", 1, 9999);
                        int month = whole(args.get(1).eval(env, depth + 1), "the month", 1, 12);
                        int day = whole(args.get(2).eval(env, depth + 1), "the day", 1, daysIn(year, month));
                        return new DateValue(new int[] {year, month, day});
                    };
                case "time":
                    if (args.size() != 3) throw error("time(hour, minute, second) takes three numbers");
                    return (env, depth) -> new TimeValue(new int[] {
                        whole(args.get(0).eval(env, depth + 1), "the hour", 0, 23),
                        whole(args.get(1).eval(env, depth + 1), "the minute", 0, 59),
                        whole(args.get(2).eval(env, depth + 1), "the second", 0, 59)});
                default:
                    throw error("the function '" + name + "' is not supported");
            }
        }
    }
}

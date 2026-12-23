package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Polytone's expression language, as used by custom particles, particle emitters and pack overlay
 * conditions.
 *
 * <p>Polytone uses <em>nexp</em>, a small JavaScript-like language, and still accepts the older
 * {@code exp4j} math syntax with uppercase variables. This class implements the subset packs
 * actually use: numbers (including {@code 0x} colours), strings, the usual arithmetic, comparison
 * and boolean operators, {@code ?:}, local variables, {@code if}, member access ({@code o.age} or
 * {@code o.age()}), function calls, and comma-free statement sequences separated by {@code ;}.
 * Parsing happens once; evaluating a compiled program allocates only its frame and values.</p>
 *
 * <p>It deliberately has no game imports. A {@link Context} supplies the object, global, player
 * and random contexts and the value of {@code config(...)}; the game-side runtime lives in
 * {@code VBVPolytone}.</p>
 */
public final class VBVPolytoneExpr {
    private VBVPolytoneExpr() {}

    // ------------------------------------------------------------------------------------------------
    // Values.

    /** A number, string, boolean or opaque context object. */
    public static final class Val {
        private static final int NUMBER = 0;
        private static final int STRING = 1;
        private static final int BOOLEAN = 2;
        private static final int OBJECT = 3;

        private final int kind;
        private final double number;
        private final String string;

        private Val(int kind, double number, String string) {
            this.kind = kind;
            this.number = number;
            this.string = string;
        }

        public static Val number(double value) {
            return new Val(NUMBER, value, null);
        }

        public static Val string(String value) {
            return new Val(STRING, Double.NaN, value == null ? "" : value);
        }

        public static Val bool(boolean value) {
            return new Val(BOOLEAN, value ? 1.0D : 0.0D, null);
        }

        public static Val object(String token) {
            return new Val(OBJECT, Double.NaN, token);
        }

        public static Val zero() {
            return number(0.0D);
        }

        public boolean isNumber() {
            return kind == NUMBER;
        }

        public boolean isString() {
            return kind == STRING;
        }

        public boolean isBoolean() {
            return kind == BOOLEAN;
        }

        public boolean isObject() {
            return kind == OBJECT;
        }

        public double number() {
            if (kind == NUMBER || kind == BOOLEAN) return number;
            if (kind == STRING) {
                try {
                    return Double.parseDouble(string.trim());
                } catch (RuntimeException ignored) {
                    return Double.NaN;
                }
            }
            return Double.NaN;
        }

        public String string() {
            if (kind == STRING) return string;
            if (kind == OBJECT) return string == null ? "" : string;
            if (kind == BOOLEAN) return number != 0.0D ? "true" : "false";
            if (Double.isFinite(number) && number == Math.rint(number)) {
                return Long.toString((long) number);
            }
            return Double.toString(number);
        }

        public String objectToken() {
            return kind == OBJECT ? string : null;
        }

        public boolean truthy() {
            if (kind == OBJECT) return true;
            if (kind == STRING) return !string.isEmpty() && !"false".equalsIgnoreCase(string);
            return number != 0.0D;
        }

        @Override
        public String toString() {
            return kind == STRING ? "'" + string + "'" : string();
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Context.

    /** Everything a program can read or call. */
    public interface Context {
        /** A bare name: a legacy variable, a local fallback, or a context object such as {@code o}. */
        Val variable(String name);

        /** A bare function such as {@code sin(x)}, {@code rand()} or {@code config('id')}. */
        Val function(String name, List<Val> args);

        /** {@code target.name} or {@code target.name(args)}. */
        Val member(Val target, String name, List<Val> args);

        /** {@code target.name(args) = value}, and Polytone's setter calls on particle contexts. */
        void setMember(Val target, String name, List<Val> args, Val value);
    }

    /**
     * The game-independent part of the context: constants, maths, colour maths and a random source.
     * Pack-specific code extends this and maps object contexts and {@code config()}.
     */
    public abstract static class BaseContext implements Context {
        protected double rand() {
            return Math.random();
        }

        protected double gaussian() {
            // Box-Muller; the client's random source is not needed for effects.
            double u = Math.max(1.0E-9D, rand());
            double v = rand();
            return Math.sqrt(-2.0D * Math.log(u)) * Math.cos(2.0D * Math.PI * v);
        }

        @Override
        public Val variable(String name) {
            if (name == null) return Val.zero();
            return switch (key(name)) {
                case "pi" -> Val.number(Math.PI);
                case "tau" -> Val.number(Math.PI * 2.0D);
                case "e" -> Val.number(Math.E);
                case "psi" -> Val.number((1.0D + Math.sqrt(5.0D)) / 2.0D);
                default -> Val.zero();
            };
        }

        @Override
        public Val function(String name, List<Val> args) {
            String function = key(name);
            List<Double> values = numbers(args);
            double a = arg(values, 0);
            return switch (function) {
                case "sin" -> Val.number(Math.sin(a));
                case "cos" -> Val.number(Math.cos(a));
                case "tan" -> Val.number(Math.tan(a));
                case "atan2" -> Val.number(Math.atan2(a, arg(values, 1)));
                case "asin" -> Val.number(Math.asin(a));
                case "acos" -> Val.number(Math.acos(a));
                case "atan" -> Val.number(Math.atan(a));
                case "sqrt" -> Val.number(Math.sqrt(Math.max(0.0D, a)));
                case "abs" -> Val.number(Math.abs(a));
                case "log" -> Val.number(Math.log(Math.max(1.0E-9D, a)));
                case "exp" -> Val.number(Math.exp(a));
                case "pow" -> Val.number(Math.pow(a, arg(values, 1)));
                case "floor" -> Val.number(Math.floor(a));
                case "ceil" -> Val.number(Math.ceil(a));
                case "round" -> Val.number(Math.round(a));
                case "fract" -> Val.number(a - Math.floor(a));
                case "sign" -> Val.number(Math.signum(a));
                case "radians" -> Val.number(Math.toRadians(a));
                case "degrees" -> Val.number(Math.toDegrees(a));
                case "mod" -> Val.number(mod(a, arg(values, 1)));
                case "min" -> {
                    double value = a;
                    for (int i = 1; i < values.size(); i++) value = Math.min(value, values.get(i));
                    yield Val.number(value);
                }
                case "max" -> {
                    double value = a;
                    for (int i = 1; i < values.size(); i++) value = Math.max(value, values.get(i));
                    yield Val.number(value);
                }
                case "clamp" -> Val.number(clamp(a, arg(values, 1), arg(values, 2)));
                case "square" -> Val.number(a * a);
                case "cube" -> Val.number(a * a * a);
                case "lerp" -> Val.number(a + (arg(values, 1) - a) * arg(values, 2));
                case "inverselerp" -> {
                    double from = a;
                    double to = arg(values, 1);
                    yield Val.number(to == from ? 0.0D : (arg(values, 2) - from) / (to - from));
                }
                case "smoothstep" -> {
                    double t = clamp((arg(values, 2) - a) / Math.max(1.0E-9D, arg(values, 1) - a), 0.0D, 1.0D);
                    yield Val.number(t * t * (3.0D - 2.0D * t));
                }
                case "step" -> Val.number(arg(values, 1) >= a ? 1.0D : 0.0D);
                case "dist", "distance" -> Val.number(Math.sqrt(distSq(values, 0)));
                case "distsquare" -> Val.number(distSq(values, 0));
                case "rand" -> {
                    if (values.isEmpty()) yield Val.number(rand());
                    if (values.size() == 1) yield Val.number(rand() * a);
                    yield Val.number(a + rand() * (arg(values, 1) - a));
                }
                case "gaussian" -> {
                    if (values.isEmpty()) yield Val.number(gaussian());
                    if (values.size() == 1) yield Val.number(gaussian() * a);
                    yield Val.number(a + gaussian() * arg(values, 1));
                }
                case "randint" -> {
                    if (values.size() < 2) yield Val.number(Math.floor(rand() * Math.max(1.0D, a)));
                    yield Val.number(a + Math.floor(rand() * Math.max(1.0D, arg(values, 1) - a)));
                }
                case "noise" -> Val.number(noise(a, arg(values, 1)));
                case "red" -> Val.number(arGB(a, 16));
                case "green" -> Val.number(arGB(a, 8));
                case "blue" -> Val.number(arGB(a, 0));
                case "alpha" -> Val.number((((int) a) >>> 24 & 0xFF) / 255.0D);
                case "color" -> Val.number(packColor(values));
                case "withalpha" -> Val.number(withAlpha((int) a, arg(values, 1)));
                case "lerpcolor" -> Val.number(lerpColor((int) a, (int) arg(values, 1), arg(values, 2)));
                case "lerphsb" -> Val.number(lerpHsb((int) a, (int) arg(values, 1), arg(values, 2)));
                case "hsb" -> Val.number(hsb(a, arg(values, 1), arg(values, 2)));
                case "hue" -> Val.number(hue((int) a));
                case "saturation" -> Val.number(saturation((int) a));
                case "brightness" -> Val.number(brightness((int) a));
                case "modloaded" -> Val.bool(args != null && !args.isEmpty() && VBVPolytoneMeta.loaded(args.get(0).string()));
                case "dateyear" -> Val.number(java.time.LocalDate.now().getYear());
                case "datemonth" -> Val.number(java.time.LocalDate.now().getMonthValue());
                case "dateday" -> Val.number(java.time.LocalDate.now().getDayOfMonth());
                case "datehour" -> Val.number(java.time.LocalTime.now().getHour());
                case "dateminute" -> Val.number(java.time.LocalTime.now().getMinute());
                case "modloader" -> Val.string("VBV");
                default -> Val.zero();
            };
        }

        @Override
        public Val member(Val target, String name, List<Val> args) {
            return Val.zero();
        }

        @Override
        public void setMember(Val target, String name, List<Val> args, Val value) {
        }

        protected static String key(String text) {
            return text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        }

        private static List<Double> numbers(List<Val> args) {
            List<Double> out = new ArrayList<>(args == null ? 0 : args.size());
            if (args != null) {
                for (Val value : args) out.add(value == null ? Double.NaN : value.number());
            }
            return out;
        }

        private static double arg(List<Double> args, int index) {
            return index >= 0 && index < args.size() ? args.get(index) : Double.NaN;
        }

        private static double distSq(List<Double> values, int start) {
            if (values.size() - start >= 4) {
                double dx = values.get(start) - values.get(start + 2);
                double dy = values.get(start + 1) - values.get(start + 3);
                return dx * dx + dy * dy;
            }
            return 0.0D;
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Compiled programs.

    /** A parsed expression or statement sequence. Reusable and thread-safe. */
    public static final class Program {
        private final Node root;

        private Program(Node root) {
            this.root = root;
        }

        public Val eval(Context context) {
            if (root == null) return Val.zero();
            return root.eval(new Frame(context));
        }

        public double number(Context context) {
            double value = eval(context).number();
            return Double.isFinite(value) ? value : 0.0D;
        }
    }

    /** Compiles a Polytone expression. Throws with a readable reason on malformed input. */
    public static Program compile(String text) {
        if (text == null) throw new IllegalArgumentException("empty expression");
        String source = text.trim();
        if (source.isEmpty()) throw new IllegalArgumentException("empty expression");
        Parser parser = new Parser(source);
        Node root = parser.program();
        parser.skipSpace();
        if (parser.at < source.length()) {
            throw parser.error("unexpected '" + source.charAt(parser.at) + "'");
        }
        return new Program(root);
    }

    /** Compiles, returning null instead of throwing; for optional pack expressions. */
    public static Program compileOrNull(String text) {
        try {
            return compile(text);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    // ------------------------------------------------------------------------------------------------
    // AST.

    private static final class Frame {
        final Context context;
        final Map<String, Val> locals = new HashMap<>();

        Frame(Context context) {
            this.context = context;
        }

        Val get(String name) {
            Val local = locals.get(name);
            if (local != null) return local;
            Val value = context.variable(name);
            return value == null ? Val.zero() : value;
        }

        void set(String name, Val value) {
            locals.put(name, value == null ? Val.zero() : value);
        }
    }

    private interface Node {
        Val eval(Frame frame);
    }

    private record Constant(Val value) implements Node {
        public Val eval(Frame frame) {
            return value;
        }
    }

    private record Name(String name) implements Node {
        public Val eval(Frame frame) {
            return frame.get(name);
        }
    }

    private record Sequence(List<Node> nodes) implements Node {
        public Val eval(Frame frame) {
            Val last = Val.zero();
            for (Node node : nodes) last = node.eval(frame);
            return last;
        }
    }

    private record Assign(String name, int op, Node value) implements Node {
        public Val eval(Frame frame) {
            Val next = value.eval(frame);
            if (op >= 0) next = binary(op, frame.get(name), next);
            frame.set(name, next);
            return next;
        }
    }

    private record Member(Node target, String name, List<Node> args) implements Node {
        public Val eval(Frame frame) {
            Val base = target.eval(frame);
            List<Val> values = Values.of(args, frame);
            return frame.context.member(base, name, values);
        }
    }

    private record MemberAssign(Node member, int op, Node value) implements Node {
        public Val eval(Frame frame) {
            if (!(member instanceof Member target)) return Val.zero();
            Val base = target.target.eval(frame);
            List<Val> args = Values.of(target.args, frame);
            Val next = value.eval(frame);
            if (op >= 0) {
                Val previous = frame.context.member(base, target.name, args);
                next = binary(op, previous, next);
            }
            frame.context.setMember(base, target.name, args, next);
            return next;
        }
    }

    private record Call(String name, List<Node> args) implements Node {
        public Val eval(Frame frame) {
            return frame.context.function(name, Values.of(args, frame));
        }
    }

    private record Unary(int op, Node value) implements Node {
        public Val eval(Frame frame) {
            Val a = value.eval(frame);
            return switch (op) {
                case 0 -> Val.number(-a.number());
                case 1 -> Val.bool(!a.truthy());
                default -> a;
            };
        }
    }

    private record Binary(int op, Node left, Node right) implements Node {
        public Val eval(Frame frame) {
            if (op == 8) return Val.bool(left.eval(frame).truthy() && right.eval(frame).truthy());
            if (op == 9) return Val.bool(left.eval(frame).truthy() || right.eval(frame).truthy());
            Val a = left.eval(frame);
            Val b = right.eval(frame);
            return binary(op, a, b);
        }
    }

    private record Ternary(Node test, Node yes, Node no) implements Node {
        public Val eval(Frame frame) {
            return test.eval(frame).truthy() ? yes.eval(frame) : no.eval(frame);
        }
    }

    private record If(Node test, Node yes, Node no) implements Node {
        public Val eval(Frame frame) {
            if (test.eval(frame).truthy()) return yes == null ? Val.zero() : yes.eval(frame);
            return no == null ? Val.zero() : no.eval(frame);
        }
    }

    private static final class Values {
        static List<Val> of(List<Node> nodes, Frame frame) {
            if (nodes == null || nodes.isEmpty()) return List.of();
            List<Val> out = new ArrayList<>(nodes.size());
            for (Node node : nodes) out.add(node.eval(frame));
            return out;
        }
    }

    private static Val binary(int op, Val a, Val b) {
        if (op == 10) return Val.bool(equal(a, b));
        if (op == 11) return Val.bool(!equal(a, b));
        double x = a.number();
        double y = b.number();
        return switch (op) {
            case 0 -> numberOrString(a, b, x + y);
            case 1 -> Val.number(x - y);
            case 2 -> Val.number(x * y);
            case 3 -> Val.number(y == 0.0D ? 0.0D : x / y);
            case 4 -> Val.number(y == 0.0D ? 0.0D : x % y);
            case 5 -> Val.number(Math.pow(x, y));
            case 12 -> Val.bool(x < y);
            case 13 -> Val.bool(x <= y);
            case 14 -> Val.bool(x > y);
            case 15 -> Val.bool(x >= y);
            case 16 -> Val.bool(x != 0.0D && y != 0.0D);
            case 17 -> Val.bool(x != 0.0D || y != 0.0D);
            default -> Val.zero();
        };
    }

    private static Val numberOrString(Val a, Val b, double sum) {
        if (a.isString() || b.isString()) return Val.string(a.string() + b.string());
        return Val.number(sum);
    }

    private static boolean equal(Val a, Val b) {
        if (a.isString() || b.isString()) return a.string().equals(b.string());
        return a.number() == b.number();
    }

    // ------------------------------------------------------------------------------------------------
    // Parser.

    private static final class Parser {
        private final String text;
        private int at;

        Parser(String text) {
            this.text = text;
        }

        Node program() {
            List<Node> nodes = new ArrayList<>();
            skipSpace();
            while (at < text.length() && text.charAt(at) != '}') {
                nodes.add(statement());
                skipSpace();
                if (!take(';')) break;
                skipSpace();
            }
            if (nodes.isEmpty()) return new Constant(Val.zero());
            return nodes.size() == 1 ? nodes.get(0) : new Sequence(nodes);
        }

        private Node statement() {
            skipSpace();
            if (peekWord("if")) {
                word("if");
                expect('(');
                Node test = expression();
                expect(')');
                Node yes = blockOrStatement();
                Node no = null;
                skipSpace();
                if (peekWord("else")) {
                    word("else");
                    no = blockOrStatement();
                }
                return new If(test, yes, no);
            }
            if (peekWord("return")) {
                word("return");
                skipSpace();
                if (at >= text.length() || text.charAt(at) == ';' || text.charAt(at) == '}') {
                    return new Constant(Val.zero());
                }
                return expression();
            }
            return expression();
        }

        private Node blockOrStatement() {
            skipSpace();
            if (take('{')) {
                List<Node> nodes = new ArrayList<>();
                skipSpace();
                while (at < text.length() && text.charAt(at) != '}') {
                    nodes.add(statement());
                    skipSpace();
                    if (!take(';')) {
                        skipSpace();
                        break;
                    }
                    skipSpace();
                }
                expect('}');
                if (nodes.isEmpty()) return new Constant(Val.zero());
                return nodes.size() == 1 ? nodes.get(0) : new Sequence(nodes);
            }
            return statement();
        }

        private Node expression() {
            return assignment();
        }

        private Node assignment() {
            Node left = ternary();
            skipSpace();
            int op = assignmentOp();
            if (op == Integer.MIN_VALUE) return left;
            Node right = assignment();
            if (left instanceof Name name) return new Assign(name.name, op, right);
            if (left instanceof Member) return new MemberAssign(left, op, right);
            throw error("the left side of an assignment is not a name or a member");
        }

        private int assignmentOp() {
            if (at >= text.length()) return Integer.MIN_VALUE;
            if (text.charAt(at) == '=' && (at + 1 >= text.length() || text.charAt(at + 1) != '=')) {
                at++;
                return -1;
            }
            if (at + 1 < text.length() && text.charAt(at + 1) == '=') {
                char c = text.charAt(at);
                int op = switch (c) {
                    case '+' -> 0;
                    case '-' -> 1;
                    case '*' -> 2;
                    case '/' -> 3;
                    case '%' -> 4;
                    default -> -1;
                };
                if (op >= 0) {
                    at += 2;
                    return op;
                }
            }
            return Integer.MIN_VALUE;
        }

        private Node ternary() {
            Node test = or();
            skipSpace();
            if (!take('?')) return test;
            Node yes = expression();
            expect(':');
            Node no = ternary();
            return new Ternary(test, yes, no);
        }

        private Node or() {
            Node left = and();
            while (true) {
                skipSpace();
                if (!takeWord("||")) return left;
                left = new Binary(9, left, and());
            }
        }

        private Node and() {
            Node left = equality();
            while (true) {
                skipSpace();
                if (!takeWord("&&")) return left;
                left = new Binary(8, left, equality());
            }
        }

        private Node equality() {
            Node left = relational();
            while (true) {
                skipSpace();
                if (takeWord("==")) left = new Binary(10, left, relational());
                else if (takeWord("!=")) left = new Binary(11, left, relational());
                else return left;
            }
        }

        private Node relational() {
            Node left = additive();
            while (true) {
                skipSpace();
                if (takeWord("<=")) left = new Binary(13, left, additive());
                else if (takeWord(">=")) left = new Binary(15, left, additive());
                else if (takeWord("<")) left = new Binary(12, left, additive());
                else if (takeWord(">")) left = new Binary(14, left, additive());
                else return left;
            }
        }

        private Node additive() {
            Node left = multiplicative();
            while (true) {
                skipSpace();
                if (take('+')) left = new Binary(0, left, multiplicative());
                else if (take('-')) left = new Binary(1, left, multiplicative());
                else return left;
            }
        }

        private Node multiplicative() {
            Node left = unary();
            while (true) {
                skipSpace();
                if (take('*')) left = new Binary(2, left, unary());
                else if (take('/')) left = new Binary(3, left, unary());
                else if (take('%')) left = new Binary(4, left, unary());
                else return left;
            }
        }

        private Node unary() {
            skipSpace();
            if (take('!')) return new Unary(1, unary());
            if (take('-')) return new Unary(0, unary());
            if (take('+')) return unary();
            return power();
        }

        private Node power() {
            Node base = postfix();
            skipSpace();
            if (take('^')) return new Binary(5, base, unary());
            return base;
        }

        private Node postfix() {
            Node node = primary();
            while (true) {
                skipSpace();
                if (take('.')) {
                    String name = identifier();
                    if (name.isEmpty()) throw error("expected a member name after '.'");
                    List<Node> args = List.of();
                    skipSpace();
                    if (take('(')) args = arguments();
                    node = new Member(node, name, args);
                } else if (take('(')) {
                    // A parenthesised expression cannot be called in the pack format, but parse
                    // the arguments so the error is about the call, not a missing ')'.
                    arguments();
                    throw error("only a named function can be called");
                } else {
                    return node;
                }
            }
        }

        private Node primary() {
            skipSpace();
            if (at >= text.length()) throw error("expected a value");
            char c = text.charAt(at);
            if (c == '(') {
                at++;
                Node inner = expression();
                expect(')');
                return inner;
            }
            if (c == '\'' || c == '"') return new Constant(Val.string(string()));
            if (Character.isDigit(c) || (c == '.' && at + 1 < text.length() && Character.isDigit(text.charAt(at + 1)))) {
                return new Constant(Val.number(number()));
            }
            String name = identifier();
            if (name.isEmpty()) throw error("expected a number, a string or a name");
            if (name.equalsIgnoreCase("true")) return new Constant(Val.bool(true));
            if (name.equalsIgnoreCase("false")) return new Constant(Val.bool(false));
            skipSpace();
            if (take('(')) return new Call(name, arguments());
            return new Name(name);
        }

        private List<Node> arguments() {
            List<Node> args = new ArrayList<>();
            skipSpace();
            if (take(')')) return args;
            while (true) {
                args.add(expression());
                skipSpace();
                if (take(')')) return args;
                if (!take(',')) throw error("expected ',' or ')' in an argument list");
            }
        }

        private String identifier() {
            skipSpace();
            int start = at;
            if (at >= text.length()) return "";
            char first = text.charAt(at);
            if (!(Character.isLetter(first) || first == '_' || first == '$')) return "";
            at++;
            while (at < text.length()) {
                char c = text.charAt(at);
                if (!(Character.isLetterOrDigit(c) || c == '_' || c == '$')) break;
                at++;
            }
            return text.substring(start, at);
        }

        private double number() {
            int start = at;
            if (at + 1 < text.length() && text.charAt(at) == '0'
                && (text.charAt(at + 1) == 'x' || text.charAt(at + 1) == 'X')) {
                at += 2;
                int digits = at;
                while (at < text.length() && Character.digit(text.charAt(at), 16) >= 0) at++;
                if (at == digits) throw error("expected hexadecimal digits after 0x");
                try {
                    long value = Long.parseLong(text.substring(digits, at), 16);
                    return value;
                } catch (NumberFormatException ignored) {
                    throw error("hexadecimal number is too large");
                }
            }
            while (at < text.length() && Character.isDigit(text.charAt(at))) at++;
            if (at < text.length() && text.charAt(at) == '.') {
                at++;
                while (at < text.length() && Character.isDigit(text.charAt(at))) at++;
            }
            if (at < text.length() && (text.charAt(at) == 'e' || text.charAt(at) == 'E')) {
                int mark = at;
                at++;
                if (at < text.length() && (text.charAt(at) == '+' || text.charAt(at) == '-')) at++;
                int digits = at;
                while (at < text.length() && Character.isDigit(text.charAt(at))) at++;
                if (at == digits) at = mark;
            }
            try {
                return Double.parseDouble(text.substring(start, at));
            } catch (NumberFormatException ignored) {
                throw error("'" + text.substring(start, at) + "' is not a number");
            }
        }

        private String string() {
            char quote = text.charAt(at++);
            StringBuilder out = new StringBuilder();
            while (at < text.length() && text.charAt(at) != quote) {
                char c = text.charAt(at++);
                if (c == '\\' && at < text.length()) {
                    char escaped = text.charAt(at++);
                    c = switch (escaped) {
                        case 'n' -> '\n';
                        case 't' -> '\t';
                        case 'r' -> '\r';
                        default -> escaped;
                    };
                }
                out.append(c);
            }
            if (at >= text.length()) throw error("missing closing quote");
            at++;
            return out.toString();
        }

        private boolean take(char c) {
            skipSpace();
            if (at < text.length() && text.charAt(at) == c) {
                at++;
                return true;
            }
            return false;
        }

        private void expect(char c) {
            if (!take(c)) throw error("expected '" + c + "'");
        }

        private boolean peekWord(String word) {
            skipSpace();
            if (!text.regionMatches(true, at, word, 0, word.length())) return false;
            int after = at + word.length();
            return after >= text.length() || !Character.isLetterOrDigit(text.charAt(after)) && text.charAt(after) != '_';
        }

        private void word(String word) {
            skipSpace();
            at += word.length();
        }

        private boolean takeWord(String word) {
            skipSpace();
            if (!text.regionMatches(true, at, word, 0, word.length())) return false;
            at += word.length();
            return true;
        }

        void skipSpace() {
            while (at < text.length() && Character.isWhitespace(text.charAt(at))) at++;
        }

        IllegalArgumentException error(String message) {
            return new IllegalArgumentException(message + " at character " + (at + 1) + " in \"" + text + "\"");
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Colour and math helpers shared with the game runtime.

    /** Deterministic 2-D value noise in 0..1, with a smooth (cubic) lattice interpolation. */
    public static double noise(double x, double y) {
        int x0 = (int) Math.floor(x);
        int y0 = (int) Math.floor(y);
        double fx = x - x0;
        double fy = y - y0;
        double sx = fx * fx * (3.0D - 2.0D * fx);
        double sy = fy * fy * (3.0D - 2.0D * fy);
        double a = hash(x0, y0);
        double b = hash(x0 + 1, y0);
        double c = hash(x0, y0 + 1);
        double d = hash(x0 + 1, y0 + 1);
        double top = a + (b - a) * sx;
        double bottom = c + (d - c) * sx;
        return top + (bottom - top) * sy;
    }

    private static double hash(int x, int y) {
        int h = x * 374761393 + y * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0x7FFFFFFF) / (double) 0x7FFFFFFF;
    }

    private static double mod(double value, double modulus) {
        if (modulus == 0.0D) return 0.0D;
        double result = value % modulus;
        return result < 0.0D ? result + Math.abs(modulus) : result;
    }

    static double clamp(double value, double min, double max) {
        if (Double.isNaN(value)) return min;
        return value < min ? min : Math.min(value, max);
    }

    static double arGB(double color, int shift) {
        int value = (int) color;
        return ((value >>> shift) & 0xFF) / 255.0D;
    }

    static int packColor(List<Double> values) {
        double r = values.size() > 0 ? values.get(0) : 1.0D;
        double g = values.size() > 1 ? values.get(1) : 1.0D;
        double b = values.size() > 2 ? values.get(2) : 1.0D;
        double a = values.size() > 3 ? values.get(3) : 1.0D;
        return ((int) (clamp(a, 0.0D, 1.0D) * 255.0D + 0.5D) << 24)
            | ((int) (clamp(r, 0.0D, 1.0D) * 255.0D + 0.5D) << 16)
            | ((int) (clamp(g, 0.0D, 1.0D) * 255.0D + 0.5D) << 8)
            | (int) (clamp(b, 0.0D, 1.0D) * 255.0D + 0.5D);
    }

    static int withAlpha(int color, double alpha) {
        return (color & 0x00FFFFFF) | ((int) (clamp(alpha, 0.0D, 1.0D) * 255.0D + 0.5D) << 24);
    }

    static int lerpColor(int from, int to, double t) {
        t = clamp(t, 0.0D, 1.0D);
        int a = (int) (((from >>> 24) & 0xFF) + ((((to >>> 24) & 0xFF) - ((from >>> 24) & 0xFF)) * t));
        int r = (int) (((from >>> 16) & 0xFF) + ((((to >>> 16) & 0xFF) - ((from >>> 16) & 0xFF)) * t));
        int g = (int) (((from >>> 8) & 0xFF) + ((((to >>> 8) & 0xFF) - ((from >>> 8) & 0xFF)) * t));
        int b = (int) ((from & 0xFF) + (((to & 0xFF) - (from & 0xFF)) * t));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    static int lerpHsb(int from, int to, double t) {
        t = clamp(t, 0.0D, 1.0D);
        if (t <= 0.0D) return from;
        if (t >= 1.0D) return to;
        float[] a = rgbToHsb(from);
        float[] b = rgbToHsb(to);
        float dh = b[0] - a[0];
        if (dh > 0.5F) dh -= 1.0F;
        if (dh < -0.5F) dh += 1.0F;
        return hsb(a[0] + dh * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t);
    }

    static int hsb(double hue, double saturation, double brightness) {
        double h = (hue - Math.floor(hue)) * 6.0D;
        double s = clamp(saturation, 0.0D, 1.0D);
        double v = clamp(brightness, 0.0D, 1.0D);
        double c = v * s;
        double x = c * (1.0D - Math.abs(h % 2.0D - 1.0D));
        double m = v - c;
        double r;
        double g;
        double b;
        if (h < 1.0D) {
            r = c; g = x; b = 0.0D;
        } else if (h < 2.0D) {
            r = x; g = c; b = 0.0D;
        } else if (h < 3.0D) {
            r = 0.0D; g = c; b = x;
        } else if (h < 4.0D) {
            r = 0.0D; g = x; b = c;
        } else if (h < 5.0D) {
            r = x; g = 0.0D; b = c;
        } else {
            r = c; g = 0.0D; b = x;
        }
        return 0xFF000000
            | ((int) ((r + m) * 255.0D + 0.5D) << 16)
            | ((int) ((g + m) * 255.0D + 0.5D) << 8)
            | (int) ((b + m) * 255.0D + 0.5D);
    }

    static float hue(int color) {
        return rgbToHsb(color)[0];
    }

    static float saturation(int color) {
        return rgbToHsb(color)[1];
    }

    static float brightness(int color) {
        return rgbToHsb(color)[2];
    }

    private static float[] rgbToHsb(int color) {
        float r = ((color >>> 16) & 0xFF) / 255.0F;
        float g = ((color >>> 8) & 0xFF) / 255.0F;
        float b = (color & 0xFF) / 255.0F;
        float max = Math.max(r, Math.max(g, b));
        float min = Math.min(r, Math.min(g, b));
        float delta = max - min;
        float h = 0.0F;
        if (delta > 0.0F) {
            if (max == r) h = ((g - b) / delta) % 6.0F;
            else if (max == g) h = (b - r) / delta + 2.0F;
            else h = (r - g) / delta + 4.0F;
            h /= 6.0F;
            if (h < 0.0F) h += 1.0F;
        }
        float s = max == 0.0F ? 0.0F : delta / max;
        return new float[] {h, s, max};
    }
}

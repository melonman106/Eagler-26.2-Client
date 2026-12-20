package com.melonman106.vbv.serverside.protocol;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The small strict JSON reader and writer the whole mod uses. It keeps the protocol code free of game classes and of
 * Gson, so the same checks run on a plain JVM.
 *
 * <p>The reader accepts exactly one JSON value and rejects anything after it, input longer than
 * {@link #MAX_TEXT} characters and nesting deeper than 32 levels. Values come back as
 * {@code Map<String, Object>}, {@code List<Object>}, {@code String}, {@code Double}, {@code Boolean} or {@code null};
 * the writer accepts those same types.</p>
 */
public final class Json {
    /** The largest text a message may be. The client cuts its mods list at 24,000 bytes. */
    public static final int MAX_TEXT = 24_000;
    private static final int MAX_DEPTH = 32;

    private Json() {}

    public static Object parse(String text) {
        return parse(text, MAX_TEXT);
    }

    /** Reads one JSON value with a caller-chosen length limit, used for saved data that can grow with the player count. */
    public static Object parse(String text, int maxLength) {
        if (text == null) throw new IllegalArgumentException("no text");
        if (maxLength < 1) throw new IllegalArgumentException("bad length limit " + maxLength);
        if (text.length() > maxLength) throw new IllegalArgumentException("longer than " + maxLength + " characters");
        Parser parser = new Parser(text);
        parser.skipSpace();
        Object value = parser.readValue(0);
        parser.skipSpace();
        if (parser.index != text.length()) throw new IllegalArgumentException("unexpected text at " + parser.index);
        return value;
    }

    /** The value as an object copy, or {@code null} when it is not one. */
    public static Map<String, Object> asObject(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) out.put(String.valueOf(entry.getKey()), entry.getValue());
            return out;
        }
        return null;
    }

    /** The value as a list copy, or {@code null} when it is not one. */
    public static List<Object> asArray(Object value) {
        return value instanceof List<?> list ? new ArrayList<>(list) : null;
    }

    public static String text(Object value, String fallback) {
        return value instanceof String string ? string : fallback;
    }

    /** A whole number, or {@code fallback} for anything else (a fraction, a boolean, a missing value). */
    public static long integer(Object value, long fallback) {
        if (value instanceof Double number && Double.isFinite(number)
            && number == Math.rint(number) && number >= Long.MIN_VALUE && number <= Long.MAX_VALUE) {
            return number.longValue();
        }
        return fallback;
    }

    public static boolean bool(Object value, boolean fallback) {
        return value instanceof Boolean flag ? flag : fallback;
    }

    /**
     * Text as the client's own readers build it: trimmed, control characters dropped, cut to {@code max} characters.
     * Never null.
     */
    public static String trim(String raw, int max) {
        if (raw == null) return "";
        String text = raw.trim();
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length() && out.length() < max; i++) {
            char c = text.charAt(i);
            if (c >= 0x20 && c != 0x7f) out.append(c);
        }
        return out.toString();
    }

    public static String write(Object value) {
        StringBuilder out = new StringBuilder();
        write(out, value);
        return out.toString();
    }

    private static void write(StringBuilder out, Object value) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof String string) {
            writeString(out, string);
        } else if (value instanceof Boolean || value instanceof Integer || value instanceof Long) {
            out.append(value);
        } else if (value instanceof Double number) {
            // Sizes are small enough to stay exact as a double; whole numbers are written without a ".0".
            if (!Double.isFinite(number)) out.append('0');
            else if (number == Math.rint(number) && Math.abs(number) < 9.0e15) out.append(number.longValue());
            else out.append(number);
        } else if (value instanceof Map<?, ?> map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) out.append(',');
                first = false;
                writeString(out, String.valueOf(entry.getKey()));
                out.append(':');
                write(out, entry.getValue());
            }
            out.append('}');
        } else if (value instanceof Iterable<?> items) {
            out.append('[');
            boolean first = true;
            for (Object item : items) {
                if (!first) out.append(',');
                first = false;
                write(out, item);
            }
            out.append(']');
        } else {
            writeString(out, String.valueOf(value));
        }
    }

    private static void writeString(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        out.append('"');
    }

    private static final class Parser {
        private final String text;
        private int index;

        Parser(String text) {
            this.text = text;
        }

        void skipSpace() {
            while (index < text.length()) {
                char c = text.charAt(index);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') index++;
                else break;
            }
        }

        Object readValue(int depth) {
            if (depth > MAX_DEPTH) throw new IllegalArgumentException("nested more than " + MAX_DEPTH + " levels deep");
            if (index >= text.length()) throw new IllegalArgumentException("the text ends early");
            char c = text.charAt(index);
            return switch (c) {
                case '{' -> readObject(depth + 1);
                case '[' -> readArray(depth + 1);
                case '"' -> readString();
                case 't' -> readLiteral("true", Boolean.TRUE);
                case 'f' -> readLiteral("false", Boolean.FALSE);
                case 'n' -> readLiteral("null", null);
                default -> readNumber();
            };
        }

        private Map<String, Object> readObject(int depth) {
            Map<String, Object> out = new LinkedHashMap<>();
            index++;
            skipSpace();
            if (peek() == '}') {
                index++;
                return out;
            }
            while (true) {
                skipSpace();
                if (peek() != '"') throw new IllegalArgumentException("a name expected at " + index);
                String key = readString();
                skipSpace();
                if (peek() != ':') throw new IllegalArgumentException("':' expected at " + index);
                index++;
                skipSpace();
                out.put(key, readValue(depth));
                skipSpace();
                char c = peek();
                index++;
                if (c == '}') return out;
                if (c != ',') throw new IllegalArgumentException("',' or '}' expected at " + (index - 1));
            }
        }

        private List<Object> readArray(int depth) {
            List<Object> out = new ArrayList<>();
            index++;
            skipSpace();
            if (peek() == ']') {
                index++;
                return out;
            }
            while (true) {
                skipSpace();
                out.add(readValue(depth));
                skipSpace();
                char c = peek();
                index++;
                if (c == ']') return out;
                if (c != ',') throw new IllegalArgumentException("',' or ']' expected at " + (index - 1));
            }
        }

        private String readString() {
            StringBuilder out = new StringBuilder();
            index++;
            while (true) {
                if (index >= text.length()) throw new IllegalArgumentException("a string does not end");
                char c = text.charAt(index++);
                if (c == '"') return out.toString();
                if (c == '\\') {
                    if (index >= text.length()) throw new IllegalArgumentException("a string ends in '\\'");
                    char escape = text.charAt(index++);
                    switch (escape) {
                        case '"' -> out.append('"');
                        case '\\' -> out.append('\\');
                        case '/' -> out.append('/');
                        case 'b' -> out.append('\b');
                        case 'f' -> out.append('\f');
                        case 'n' -> out.append('\n');
                        case 'r' -> out.append('\r');
                        case 't' -> out.append('\t');
                        case 'u' -> {
                            if (index + 4 > text.length()) throw new IllegalArgumentException("a \\u escape is short");
                            int code = 0;
                            for (int i = 0; i < 4; i++) {
                                int digit = Character.digit(text.charAt(index++), 16);
                                if (digit < 0) throw new IllegalArgumentException("a \\u escape is not hex");
                                code = code * 16 + digit;
                            }
                            out.append((char) code);
                        }
                        default -> throw new IllegalArgumentException("unknown escape \\" + escape);
                    }
                } else if (c < 0x20) {
                    throw new IllegalArgumentException("a control character inside a string");
                } else {
                    out.append(c);
                }
            }
        }

        private Object readLiteral(String literal, Object value) {
            if (!text.startsWith(literal, index)) throw new IllegalArgumentException("'" + literal + "' expected at " + index);
            index += literal.length();
            return value;
        }

        private Double readNumber() {
            int start = index;
            if (peek() == '-') index++;
            int digits = 0;
            while (index < text.length() && Character.isDigit(text.charAt(index))) {
                index++;
                digits++;
            }
            if (digits == 0) throw new IllegalArgumentException("a value expected at " + start);
            if (index < text.length() && text.charAt(index) == '.') {
                index++;
                int fraction = 0;
                while (index < text.length() && Character.isDigit(text.charAt(index))) {
                    index++;
                    fraction++;
                }
                if (fraction == 0) throw new IllegalArgumentException("a fraction expected at " + index);
            }
            if (index < text.length() && (text.charAt(index) == 'e' || text.charAt(index) == 'E')) {
                index++;
                if (index < text.length() && (text.charAt(index) == '+' || text.charAt(index) == '-')) index++;
                int exponent = 0;
                while (index < text.length() && Character.isDigit(text.charAt(index))) {
                    index++;
                    exponent++;
                }
                if (exponent == 0) throw new IllegalArgumentException("an exponent expected at " + index);
            }
            try {
                return Double.valueOf(text.substring(start, index));
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("the number at " + start + " cannot be read");
            }
        }

        private char peek() {
            if (index >= text.length()) throw new IllegalArgumentException("the text ends early");
            return text.charAt(index);
        }
    }
}

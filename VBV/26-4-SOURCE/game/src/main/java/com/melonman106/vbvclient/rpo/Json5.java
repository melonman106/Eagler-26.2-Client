package com.melonman106.vbvclient.rpo;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * A small JSON5 reader, because Respackopts packs are written in JSON5 (Gson stops at a trailing comma in an object even
 * in lenient mode). It reads comments ({@code //} and block comments), keys without quotes, single-quoted strings,
 * trailing commas, hexadecimal numbers, a leading {@code +}, {@code .5} and {@code 5.}, and string escapes including line
 * continuation. {@code Infinity} and {@code NaN} are refused, because nothing in a pack means them.
 *
 * <p>The result is an ordinary Gson tree. Whole numbers become longs and the rest doubles. Plain Java, no game classes,
 * never throws anything but {@link ParseException}.</p>
 */
public final class Json5 {
    /** Longer text is refused outright: a pack's option files are small, and the limit keeps a bad file cheap. */
    public static final int MAX_CHARS = 1_000_000;
    private static final int MAX_DEPTH = 40;

    private final String text;
    private int pos;
    private int line = 1;

    private Json5(String text) {
        this.text = text;
    }

    /** What was wrong and on which line (1-based). */
    public static final class ParseException extends Exception {
        private static final long serialVersionUID = 1L;
        private final int line;

        ParseException(String message, int line) {
            super(message + " (line " + line + ")");
            this.line = line;
        }

        public int line() {
            return line;
        }
    }

    public static JsonElement parse(String text) throws ParseException {
        if (text == null) throw new ParseException("no text", 1);
        if (text.length() > MAX_CHARS) throw new ParseException("the file is too long", 1);
        Json5 reader = new Json5(text);
        reader.skip();
        JsonElement value = reader.value(0);
        reader.skip();
        if (reader.pos < text.length()) throw reader.error("unexpected '" + text.charAt(reader.pos) + "' after the value");
        return value;
    }

    private ParseException error(String message) {
        return new ParseException(message, line);
    }

    private boolean more() {
        return pos < text.length();
    }

    private char peek() {
        return text.charAt(pos);
    }

    private void skip() throws ParseException {
        while (more()) {
            char c = peek();
            if (c == '\n') {
                line++;
                pos++;
            } else if (c == ' ' || c == '\t' || c == '\r' || c == '\f' || c == 0x0B || c == 0xA0 || c == 0xFEFF || c == 0x2028 || c == 0x2029) {
                pos++;
            } else if (c == '/' && pos + 1 < text.length() && text.charAt(pos + 1) == '/') {
                while (more() && peek() != '\n') pos++;
            } else if (c == '/' && pos + 1 < text.length() && text.charAt(pos + 1) == '*') {
                int start = line;
                pos += 2;
                boolean closed = false;
                while (more()) {
                    char d = peek();
                    if (d == '*' && pos + 1 < text.length() && text.charAt(pos + 1) == '/') {
                        pos += 2;
                        closed = true;
                        break;
                    }
                    if (d == '\n') line++;
                    pos++;
                }
                if (!closed) throw new ParseException("a comment that is never closed", start);
            } else {
                return;
            }
        }
    }

    private JsonElement value(int depth) throws ParseException {
        if (depth > MAX_DEPTH) throw error("nested too deeply");
        if (!more()) throw error("the value is missing");
        char c = peek();
        if (c == '{') return object(depth);
        if (c == '[') return array(depth);
        if (c == '"' || c == '\'') return new JsonPrimitive(string());
        if (c == '-' || c == '+' || c == '.' || (c >= '0' && c <= '9')) return number();
        if (isIdentifierStart(c)) {
            String word = identifier();
            switch (word) {
                case "true": return new JsonPrimitive(Boolean.TRUE);
                case "false": return new JsonPrimitive(Boolean.FALSE);
                case "null": return JsonNull.INSTANCE;
                case "Infinity":
                case "NaN":
                    throw error(word + " is not a usable number");
                default:
                    throw error("'" + word + "' is not a value (is it missing quotes?)");
            }
        }
        throw error("unexpected '" + c + "'");
    }

    private JsonObject object(int depth) throws ParseException {
        JsonObject object = new JsonObject();
        pos++;
        skip();
        while (true) {
            if (!more()) throw error("the object is never closed");
            if (peek() == '}') {
                pos++;
                return object;
            }
            String key;
            char c = peek();
            if (c == '"' || c == '\'') key = string();
            else if (isIdentifierStart(c)) key = identifier();
            else throw error("expected a name, found '" + c + "'");
            skip();
            if (!more() || peek() != ':') throw error("expected ':' after the name '" + key + "'");
            pos++;
            skip();
            object.add(key, value(depth + 1));
            skip();
            if (!more()) throw error("the object is never closed");
            if (peek() == ',') {
                pos++;
                skip();
            } else if (peek() != '}') {
                throw error("expected ',' or '}', found '" + peek() + "'");
            }
        }
    }

    private JsonArray array(int depth) throws ParseException {
        JsonArray array = new JsonArray();
        pos++;
        skip();
        while (true) {
            if (!more()) throw error("the list is never closed");
            if (peek() == ']') {
                pos++;
                return array;
            }
            array.add(value(depth + 1));
            skip();
            if (!more()) throw error("the list is never closed");
            if (peek() == ',') {
                pos++;
                skip();
            } else if (peek() != ']') {
                throw error("expected ',' or ']', found '" + peek() + "'");
            }
        }
    }

    private static boolean isIdentifierStart(char c) {
        return c == '_' || c == '$' || Character.isLetter(c);
    }

    private String identifier() {
        int start = pos;
        while (more()) {
            char c = peek();
            if (c == '_' || c == '$' || Character.isLetterOrDigit(c)) pos++;
            else break;
        }
        return text.substring(start, pos);
    }

    private String string() throws ParseException {
        char quote = peek();
        int startLine = line;
        pos++;
        StringBuilder out = new StringBuilder();
        while (true) {
            if (!more()) throw new ParseException("a string that is never closed", startLine);
            char c = peek();
            pos++;
            if (c == quote) return out.toString();
            if (c == '\n') throw new ParseException("a string that runs over the end of the line", startLine);
            if (c != '\\') {
                out.append(c);
                continue;
            }
            if (!more()) throw new ParseException("a string that is never closed", startLine);
            char e = peek();
            pos++;
            switch (e) {
                case 'b': out.append('\b'); break;
                case 'f': out.append('\f'); break;
                case 'n': out.append('\n'); break;
                case 'r': out.append('\r'); break;
                case 't': out.append('\t'); break;
                case 'v': out.append((char) 0x0B); break;
                case '0': out.append((char) 0); break;
                case 'x': out.append((char) hex(2)); break;
                case 'u': out.append((char) hex(4)); break;
                case '\r':
                    if (more() && peek() == '\n') pos++;
                    line++;
                    break;
                case '\n':
                    line++;
                    break;
                default: out.append(e);
            }
        }
    }

    private int hex(int digits) throws ParseException {
        if (pos + digits > text.length()) throw error("a broken escape");
        int value = 0;
        for (int i = 0; i < digits; i++) {
            int d = Character.digit(text.charAt(pos + i), 16);
            if (d < 0) throw error("a broken escape");
            value = value * 16 + d;
        }
        pos += digits;
        return value;
    }

    private JsonElement number() throws ParseException {
        int start = pos;
        if (peek() == '+' || peek() == '-') pos++;
        if (more() && isIdentifierStart(peek())) {
            String word = identifier();
            throw error(word.equals("Infinity") || word.equals("NaN") ? word + " is not a usable number" : "'" + word + "' is not a number");
        }
        boolean negative = text.charAt(start) == '-';
        if (pos + 1 < text.length() && peek() == '0' && (text.charAt(pos + 1) == 'x' || text.charAt(pos + 1) == 'X')) {
            pos += 2;
            int digitsStart = pos;
            while (more() && Character.digit(peek(), 16) >= 0) pos++;
            if (pos == digitsStart || pos - digitsStart > 15) throw error("a hexadecimal number that is empty or too long");
            long value = Long.parseLong(text.substring(digitsStart, pos), 16);
            return new JsonPrimitive(negative ? -value : value);
        }
        int digits = 0;
        boolean fraction = false;
        while (more() && peek() >= '0' && peek() <= '9') {
            pos++;
            digits++;
        }
        if (more() && peek() == '.') {
            fraction = true;
            pos++;
            while (more() && peek() >= '0' && peek() <= '9') {
                pos++;
                digits++;
            }
        }
        if (digits == 0) throw error("a number with no digits");
        if (more() && (peek() == 'e' || peek() == 'E')) {
            fraction = true;
            pos++;
            if (more() && (peek() == '+' || peek() == '-')) pos++;
            int exponentStart = pos;
            while (more() && peek() >= '0' && peek() <= '9') pos++;
            if (pos == exponentStart) throw error("an exponent with no digits");
        }
        String raw = text.substring(start, pos);
        if (raw.startsWith("+")) raw = raw.substring(1);
        if (raw.endsWith(".")) raw = raw + "0";
        if (raw.startsWith(".")) raw = "0" + raw;
        else if (raw.startsWith("-.")) raw = "-0" + raw.substring(1);
        raw = raw.replace(".e", ".0e").replace(".E", ".0E");
        try {
            double value = Double.parseDouble(raw);
            if (Double.isNaN(value) || Double.isInfinite(value)) throw error("a number that is too large");
            if (!fraction && Math.abs(value) < 9.0e15) return new JsonPrimitive((long) value);
            return new JsonPrimitive(value);
        } catch (NumberFormatException e) {
            throw error("'" + raw + "' is not a number");
        }
    }
}

package com.melonman106.vbvclient.shaderpack.glsl;

import java.util.List;

/** Cuts a piece of shader text (no comments in it) into tokens. */
public final class Lexer {
    private Lexer() {}

    private static final String[] THREE = {"<<=", ">>="};
    private static final String[] TWO = {"++", "--", "<<", ">>", "<=", ">=", "==", "!=", "&&", "||", "^^", "+=", "-=", "*=", "/=", "%=",
        "&=", "|=", "^=", "##"};

    public static boolean identStart(char c) {
        return c == '_' || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    public static boolean digit(char c) {
        return c >= '0' && c <= '9';
    }

    public static boolean identPart(char c) {
        return identStart(c) || digit(c);
    }

    public static void lex(String s, int line, List<Tok> out) {
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\f' || c == '\u000b') {
                i++;
            } else if (identStart(c)) {
                int j = i + 1;
                while (j < n && identPart(s.charAt(j))) j++;
                out.add(new Tok(Tok.IDENT, s.substring(i, j), line));
                i = j;
            } else if (digit(c) || (c == '.' && i + 1 < n && digit(s.charAt(i + 1)))) {
                int j = i + 1;
                boolean hex = c == '0' && j < n && (s.charAt(j) == 'x' || s.charAt(j) == 'X');
                while (j < n) {
                    char d = s.charAt(j);
                    if (identPart(d) || d == '.') {
                        j++;
                    } else if ((d == '+' || d == '-') && !hex && (s.charAt(j - 1) == 'e' || s.charAt(j - 1) == 'E')) {
                        j++;
                    } else {
                        break;
                    }
                }
                out.add(new Tok(Tok.NUM, s.substring(i, j), line));
                i = j;
            } else {
                String op = null;
                for (String t : THREE) if (s.startsWith(t, i)) op = t;
                if (op == null) for (String t : TWO) if (s.startsWith(t, i)) op = t;
                if (op == null) op = String.valueOf(c);
                out.add(new Tok(Tok.PUNCT, op, line));
                i += op.length();
            }
        }
    }
}

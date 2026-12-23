package com.melonman106.vbvclient.shaderpack.glsl;

/** One token of shader text. {@code line} is the 1-based line of the text the shader was read from (macros count at the line that used them). */
public final class Tok {
    public static final int IDENT = 0;
    public static final int NUM = 1;
    public static final int PUNCT = 2;

    public final int kind;
    public final String text;
    public final int line;

    public Tok(int kind, String text, int line) {
        this.kind = kind;
        this.text = text;
        this.line = line;
    }

    public Tok withText(String t) {
        return new Tok(kind, t, line);
    }

    public Tok atLine(int l) {
        return new Tok(kind, text, l);
    }

    public boolean is(String s) {
        return kind != NUM && text.equals(s);
    }

    @Override
    public String toString() {
        return text;
    }
}

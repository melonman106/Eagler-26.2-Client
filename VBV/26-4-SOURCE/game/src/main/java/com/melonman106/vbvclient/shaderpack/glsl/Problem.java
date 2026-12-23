package com.melonman106.vbvclient.shaderpack.glsl;

/** Something the shader front end could not do or did not like; {@code line} is a line of the text it was given (0 when unknown). */
public final class Problem {
    public final int line;
    public final String message;

    public Problem(int line, String message) {
        this.line = line;
        this.message = message;
    }

    @Override
    public String toString() {
        return (line > 0 ? "line " + line + ": " : "") + message;
    }
}

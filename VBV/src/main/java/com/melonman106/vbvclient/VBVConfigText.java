package com.melonman106.vbvclient;

/**
 * Escaping for the settings store, which writes one {@code key=value} per line.
 *
 * <p>A value that itself contains a newline (the Modrinth installed list does) would be cut in
 * half on the next launch, and a trailing backslash would eat the escaping of the next value, so
 * both are escaped. Existing stores contain neither character in a value, so they keep loading
 * unchanged. No game classes are used, so a plain-JVM test can cover it.</p>
 */
public final class VBVConfigText {
    private VBVConfigText() {}

    /** Escapes a value so it fits on one line. */
    public static String encode(String value) {
        if (value == null) return "";
        if (value.indexOf('\\') < 0 && value.indexOf('\n') < 0) return value;
        return value.replace("\\", "\\\\").replace("\n", "\\n");
    }

    /** Restores a value written by {@link #encode(String)}. */
    public static String decode(String value) {
        if (value == null) return "";
        if (value.indexOf('\\') < 0) return value;
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\\' || i + 1 >= value.length()) {
                out.append(c);
                continue;
            }
            char next = value.charAt(++i);
            if (next == 'n') out.append('\n');
            else if (next == '\\') out.append('\\');
            // Keep an unknown escape as it was instead of dropping the backslash.
            else out.append('\\').append(next);
        }
        return out.toString();
    }
}

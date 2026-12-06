package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;

/**
 * Rewrites the stock Minecraft cloud vertex shader for WebGL2, where texture-buffer objects
 * ({@code samplerBuffer}) do not exist.
 *
 * <p>The engine's {@code CloudRenderer} builds a list of cloud faces in an integer buffer and the
 * stock shader reads it with {@code texelFetch(CloudFaces, index)}. WebGL2 has no texel buffers, so
 * the web client uploads the same bytes to an {@code R8_SINT} 2D texture and this class rewrites the
 * shader to sample that texture: the buffer is packed row-major at
 * {@link #CLOUD_FACES_TEXTURE_WIDTH} texels per row and each integer fetch becomes an
 * {@code ivec2(column, row)} fetch. The rewrite is deliberately limited to declarations of
 * {@code samplerBuffer}/{@code isamplerBuffer} and to the two-argument {@code texelFetch} form, which
 * is the only valid use of a buffer sampler. Anything else is left untouched, so the WebGL2
 * translator still rejects it loudly instead of compiling a half-rewritten shader.</p>
 *
 * <p>It runs on the preprocessed GLSL of every stage, so a resource pack that overrides
 * {@code shaders/core/rendertype_clouds.vsh} (with the stock {@code isamplerBuffer} shader, or its
 * own fog/colour variant of it) gets the same rewrite as the built-in copy. Only the cloud
 * pipeline's {@code CloudFaces} uniform is rewritten: a buffer sampler anywhere else is left alone
 * so the WebGL2 translator still rejects it loudly instead of sampling an unbound texture. No game
 * classes are used, so a plain-JVM test can feed it shaders.</p>
 */
public final class VBVCloudShader {
    /** Texels per texture row. WebGL2 guarantees at least 2048, and a 128-chunk cloud range needs 347 rows. */
    public static final int CLOUD_FACES_TEXTURE_WIDTH = 2048;
    private static final int CLOUD_FACES_TEXTURE_SHIFT =
            Integer.numberOfTrailingZeros(CLOUD_FACES_TEXTURE_WIDTH);
    /** The cloud pipeline binds this uniform; nothing else in the core shader set uses a texel buffer. */
    private static final String CLOUD_FACES_UNIFORM = "CloudFaces";
    private static final String BUFFER = "samplerBuffer";
    private static final String INTEGER_BUFFER = "isamplerBuffer";
    private static final String FETCH = "texelFetch";

    private VBVCloudShader() {}

    /**
     * Returns {@code source} with buffer-sampler declarations and integer fetches rewritten for a 2D
     * texture, or the input unchanged when it declares no buffer sampler.
     */
    public static String forWebGl2(String source) {
        if (source == null || source.indexOf(BUFFER) < 0) return source;
        List<String> names = new ArrayList<>(2);
        String rewritten = rewriteDeclarations(source, names);
        if (names.isEmpty()) return source;
        for (String name : names) {
            if (!CLOUD_FACES_UNIFORM.equals(name)) return source;
        }
        for (String name : names) rewritten = rewriteFetches(rewritten, name);
        return rewritten;
    }

    private static String rewriteDeclarations(String source, List<String> names) {
        StringBuilder out = new StringBuilder(source.length() + 32);
        int i = 0;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (c == '/' && i + 1 < source.length()) {
                char next = source.charAt(i + 1);
                if (next == '/') {
                    int end = source.indexOf('\n', i);
                    if (end < 0) end = source.length();
                    out.append(source, i, end);
                    i = end;
                    continue;
                }
                if (next == '*') {
                    int end = source.indexOf("*/", i + 2);
                    end = end < 0 ? source.length() : end + 2;
                    out.append(source, i, end);
                    i = end;
                    continue;
                }
            }
            if (!isIdentifierStart(c)) {
                out.append(c);
                i++;
                continue;
            }
            int end = i + 1;
            while (end < source.length() && isIdentifierPart(source.charAt(end))) end++;
            String word = source.substring(i, end);
            if (BUFFER.equals(word) || INTEGER_BUFFER.equals(word)) {
                int uniform = precedingUniform(source, i);
                if (uniform >= 0) {
                    int nameStart = end;
                    while (nameStart < source.length() && Character.isWhitespace(source.charAt(nameStart))) nameStart++;
                    int nameEnd = nameStart;
                    while (nameEnd < source.length() && isIdentifierPart(source.charAt(nameEnd))) nameEnd++;
                    int semicolon = nameEnd;
                    while (semicolon < source.length() && Character.isWhitespace(source.charAt(semicolon))) semicolon++;
                    if (nameEnd > nameStart && semicolon < source.length() && source.charAt(semicolon) == ';') {
                        names.add(source.substring(nameStart, nameEnd));
                        out.append("isampler2D");
                        i = end;
                        continue;
                    }
                }
            }
            out.append(word);
            i = end;
        }
        return out.toString();
    }

    /** Returns the index just past {@code uniform} when the type token at {@code at} is a uniform declaration. */
    private static int precedingUniform(String source, int at) {
        int back = at;
        while (back > 0 && Character.isWhitespace(source.charAt(back - 1))) back--;
        int wordStart = back;
        while (wordStart > 0 && isIdentifierPart(source.charAt(wordStart - 1))) wordStart--;
        String word = source.substring(wordStart, back);
        if ("highp".equals(word) || "mediump".equals(word) || "lowp".equals(word)) {
            back = wordStart;
            while (back > 0 && Character.isWhitespace(source.charAt(back - 1))) back--;
            wordStart = back;
            while (wordStart > 0 && isIdentifierPart(source.charAt(wordStart - 1))) wordStart--;
            word = source.substring(wordStart, back);
        }
        return "uniform".equals(word) ? wordStart : -1;
    }

    private static String rewriteFetches(String source, String name) {
        StringBuilder out = new StringBuilder(source.length() + 64);
        int i = 0;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (c == '/' && i + 1 < source.length()) {
                char next = source.charAt(i + 1);
                if (next == '/') {
                    int end = source.indexOf('\n', i);
                    if (end < 0) end = source.length();
                    out.append(source, i, end);
                    i = end;
                    continue;
                }
                if (next == '*') {
                    int end = source.indexOf("*/", i + 2);
                    end = end < 0 ? source.length() : end + 2;
                    out.append(source, i, end);
                    i = end;
                    continue;
                }
            }
            if (!isIdentifierStart(c)) {
                out.append(c);
                i++;
                continue;
            }
            int end = i + 1;
            while (end < source.length() && isIdentifierPart(source.charAt(end))) end++;
            String word = source.substring(i, end);
            if (FETCH.equals(word)) {
                int open = end;
                while (open < source.length() && Character.isWhitespace(source.charAt(open))) open++;
                if (open < source.length() && source.charAt(open) == '(') {
                    int close = matchingParen(source, open);
                    if (close > 0) {
                        String arguments = source.substring(open + 1, close);
                        int comma = topLevelComma(arguments);
                        if (comma >= 0 && topLevelComma(arguments.substring(comma + 1)) < 0
                                && arguments.substring(0, comma).trim().equals(name)) {
                            String index = arguments.substring(comma + 1).trim();
                            if (!index.isEmpty()) {
                                out.append(FETCH).append('(').append(name).append(", ivec2((").append(index)
                                        .append(") & ").append(CLOUD_FACES_TEXTURE_WIDTH - 1).append(", (")
                                        .append(index).append(") >> ").append(CLOUD_FACES_TEXTURE_SHIFT).append("), 0)");
                                i = close + 1;
                                continue;
                            }
                        }
                    }
                }
            }
            out.append(word);
            i = end;
        }
        return out.toString();
    }

    private static int matchingParen(String source, int open) {
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '(') depth++;
            else if (c == ')' && --depth == 0) return i;
        }
        return -1;
    }

    private static int topLevelComma(String text) {
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') depth--;
            else if (c == ',' && depth == 0) return i;
        }
        return -1;
    }

    private static boolean isIdentifierStart(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
    }

    private static boolean isIdentifierPart(char c) {
        return isIdentifierStart(c) || (c >= '0' && c <= '9');
    }
}

package com.melonman106.vbvclient.mods;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The {@code c} field of a world-map chunk: 16x16 palette indices, one character each, plus the palette that gives each
 * index a colour.
 *
 * <p>The alphabet is {@code A-Z a-z 0-9 - _}, so index 0 is {@code A} and index 63 is {@code _}. A server sends the
 * palette once, then each chunk as 256 characters: no base64, no image decoding, and a plain-JVM test can read it. The
 * top block of each column is what the colour stands for; a chunk the map should show as unseen is simply not sent.</p>
 *
 * <p>No game classes are used here, so the parser and the arithmetic are checked on a plain JVM.</p>
 */
public final class ModMapData {
    public static final int SIDE = 16;
    public static final int CELLS = SIDE * SIDE;
    public static final int MAX_PALETTE = 64;
    public static final int MAX_CHUNKS_PER_MESSAGE = 256;
    public static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

    private ModMapData() {}

    /** A palette colour, as 0xFFRRGGBB. */
    public static int color(int rgb) {
        return 0xFF000000 | (rgb & 0xFFFFFF);
    }

    /**
     * Decodes a chunk string into 256 palette indices (0-63), or null when it is the wrong length or has a character
     * outside the alphabet. A {@code -} is index 62 and {@code _} is 63, so a chunk may be mostly that.
     */
    public static int[] decode(String cells) {
        if (cells == null || cells.length() != CELLS) return null;
        int[] out = new int[CELLS];
        for (int i = 0; i < CELLS; i++) {
            int index = ALPHABET.indexOf(cells.charAt(i));
            if (index < 0) return null;
            out[i] = index;
        }
        return out;
    }

    /** Encodes palette indices back to the chunk string; used by the local capture and the tests. */
    public static String encode(int[] indices) {
        if (indices == null || indices.length != CELLS) return null;
        StringBuilder out = new StringBuilder(CELLS);
        for (int index : indices) {
            if (index < 0 || index >= MAX_PALETTE) return null;
            out.append(ALPHABET.charAt(index));
        }
        return out.toString();
    }

    /**
     * The 256 colours of a chunk for the map screen, or null when the chunk or palette is unusable.
     *
     * @param palette colours as 0xRRGGBB; index {@code i} of the chunk is {@code palette[i]}
     */
    public static int[] colors(String cells, int[] palette) {
        int[] indices = decode(cells);
        if (indices == null || palette == null || palette.length == 0 || palette.length > MAX_PALETTE) return null;
        int[] out = new int[CELLS];
        for (int i = 0; i < CELLS; i++) {
            if (indices[i] >= palette.length) return null;
            out[i] = color(palette[indices[i]]);
        }
        return out;
    }

    /**
     * Builds the palette for a set of chunks from the game's own blocks, with at most 64 entries. The most used block
     * keeps its own colour; the rest share the nearest entry. This is only used by the local capture (a server sends its
     * own palette), so the map looks consistent whether chunks came from the game or from a server.
     */
    public static int[] paletteOf(List<int[]> chunks) {
        List<Integer> colours = new ArrayList<>();
        for (int[] chunk : chunks) {
            if (chunk == null) continue;
            for (int argb : chunk) {
                int rgb = argb & 0xFFFFFF;
                if (!colours.contains(rgb)) {
                    if (colours.size() >= MAX_PALETTE) break;
                    colours.add(rgb);
                }
            }
        }
        int[] palette = new int[Math.max(1, colours.size())];
        for (int i = 0; i < palette.length; i++) palette[i] = i < colours.size() ? colours.get(i) : 0;
        return palette;
    }

    /** The palette index of a colour, or the nearest entry when it is not in the palette. */
    public static int nearest(int[] palette, int rgb) {
        if (palette == null || palette.length == 0) return 0;
        int best = 0;
        int bestDistance = Integer.MAX_VALUE;
        for (int i = 0; i < palette.length; i++) {
            int r = ((palette[i] >> 16) & 255) - ((rgb >> 16) & 255);
            int g = ((palette[i] >> 8) & 255) - ((rgb >> 8) & 255);
            int b = (palette[i] & 255) - (rgb & 255);
            int distance = r * r + g * g + b * b;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
                if (distance == 0) break;
            }
        }
        return best;
    }

    /** Encodes 256 ARGB colours against a palette. */
    public static String encodeColors(int[] argb, int[] palette) {
        if (argb == null || argb.length != CELLS) return null;
        int[] indices = new int[CELLS];
        for (int i = 0; i < CELLS; i++) indices[i] = nearest(palette, argb[i] & 0xFFFFFF);
        return encode(indices);
    }

    /** The colours of a chunk that was recorded locally (a server chunk arrives encoded against the server's palette). */
    public static int[] rgb(int[] argb) {
        if (argb == null) return null;
        int[] out = new int[argb.length];
        for (int i = 0; i < argb.length; i++) out[i] = argb[i] & 0xFFFFFF;
        return out;
    }

    /** A chunk's coverage as a rectangle in block coordinates, for the map's statistics. */
    public static long area(List<long[]> chunks) {
        long area = 0;
        for (long[] chunk : chunks) if (chunk != null) area += (long) SIDE * SIDE;
        return area;
    }

    public static List<Integer> paletteList(int[] palette) {
        if (palette == null) return Collections.emptyList();
        List<Integer> out = new ArrayList<>(palette.length);
        for (int colour : palette) out.add(colour);
        return Collections.unmodifiableList(out);
    }
}

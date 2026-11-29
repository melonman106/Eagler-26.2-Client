package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The parts of OptiFine connected textures (CTM) that need no game classes: the standard
 * 47-tile lookup, the tile list and {@code matchTiles} paths, {@code faces}, and the
 * eight-neighbour bit mask. {@link VBVCtm} adds the block matching, sprite lookup and render
 * hook. Run with {@code VBV/test/run-ctm-core-tests.sh}.
 *
 * <p>Bit values of the mask, the same order as OptiFine's template and Continuity's
 * {@code SPRITE_INDEX_MAP}:</p>
 *
 * <pre>
 * 128  64  32
 *   1   *  16
 *   2   4   8
 * </pre>
 *
 * <p>Bit 0 is the first direction in {@code directions[]}, bit 2 the next, and so on; bit 1 is
 * the diagonal between the first two. The direction order is chosen per face by the renderer
 * from the texture orientation, exactly as OptiFine's standard CTM method expects.</p>
 */
public final class VBVCtmCore {
    /** 8-way standard CTM: 8-bit connection mask -> tile index (0-46). */
    public static final int[] SPRITE_INDEX_MAP = {
        0, 3, 0, 3, 12, 5, 12, 15, 0, 3, 0, 3, 12, 5, 12, 15,
        1, 2, 1, 2, 4, 7, 4, 29, 1, 2, 1, 2, 13, 31, 13, 14,
        0, 3, 0, 3, 12, 5, 12, 15, 0, 3, 0, 3, 12, 5, 12, 15,
        1, 2, 1, 2, 4, 7, 4, 29, 1, 2, 1, 2, 13, 31, 13, 14,
        36, 17, 36, 17, 24, 19, 24, 43, 36, 17, 36, 17, 24, 19, 24, 43,
        16, 18, 16, 18, 6, 46, 6, 21, 16, 18, 16, 18, 28, 9, 28, 22,
        36, 17, 36, 17, 24, 19, 24, 43, 36, 17, 36, 17, 24, 19, 24, 43,
        37, 40, 37, 40, 30, 8, 30, 34, 37, 40, 37, 40, 25, 23, 25, 45,
        0, 3, 0, 3, 12, 5, 12, 15, 0, 3, 0, 3, 12, 5, 12, 15,
        1, 2, 1, 2, 4, 7, 4, 29, 1, 2, 1, 2, 13, 31, 13, 14,
        0, 3, 0, 3, 12, 5, 12, 15, 0, 3, 0, 3, 12, 5, 12, 15,
        1, 2, 1, 2, 4, 7, 4, 29, 1, 2, 1, 2, 13, 31, 13, 14,
        36, 39, 36, 39, 24, 41, 24, 27, 36, 39, 36, 39, 24, 41, 24, 27,
        16, 42, 16, 42, 6, 20, 6, 10, 16, 42, 16, 42, 28, 35, 28, 44,
        36, 39, 36, 39, 24, 41, 24, 27, 36, 39, 36, 39, 24, 41, 24, 27,
        37, 38, 37, 38, 30, 11, 30, 32, 37, 38, 37, 38, 25, 33, 25, 26,
    };

    /** A tile named by a properties file. {@code path} is a resource path under {@code assets/<namespace>/}. */
    public record TileRef(String namespace, String path, boolean fallback, boolean skip) {}

    private VBVCtmCore() {}

    /** The tile index for an 8-bit connection mask. */
    public static int tile(int connections) {
        return SPRITE_INDEX_MAP[connections & 0xFF];
    }

    /**
     * Expands OptiFine's {@code tiles=} list. {@code baseDir} is the properties file's directory
     * under {@code assets/<namespace>/} (for example {@code optifine/ctm/stone}).
     */
    public static List<TileRef> tiles(String raw, String baseDir, String defaultNamespace) {
        List<TileRef> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String token : raw.trim().split("[\\s,]+")) {
            if (token.isEmpty()) {
                continue;
            }
            String lower = token.toLowerCase(Locale.ROOT);
            if ("<skip>".equals(lower) || "<skip>.png".equals(lower)) {
                out.add(new TileRef(defaultNamespace, "", false, true));
                continue;
            }
            if ("<default>".equals(lower) || "<default>.png".equals(lower)) {
                out.add(new TileRef(defaultNamespace, "", true, false));
                continue;
            }
            int dash = token.indexOf('-');
            if (dash > 0 && dash < token.length() - 1 && digits(token, 0, dash) && digits(token, dash + 1, token.length())) {
                try {
                    int first = Integer.parseInt(token.substring(0, dash));
                    int last = Integer.parseInt(token.substring(dash + 1));
                    if (first <= last && last - first <= 255) {
                        for (int i = first; i <= last; i++) {
                            out.add(new TileRef(defaultNamespace, baseDir + "/" + i + ".png", false, false));
                        }
                        continue;
                    }
                } catch (NumberFormatException ignored) {
                    // fall through: a dash that is not a range is part of a name
                }
            }
            out.add(resolveTile(token, baseDir, defaultNamespace, false));
        }
        return out;
    }

    /**
     * Expands {@code matchTiles=}. The result is sprite IDs (without {@code textures/} and
     * {@code .png}); {@code optifine/...} entries are skipped because CTM-of-CTM is not read.
     */
    public static List<TileRef> matchTiles(String raw, String baseDir, String defaultNamespace) {
        List<TileRef> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String token : raw.trim().split("[\\s,]+")) {
            if (token.isEmpty()) {
                continue;
            }
            TileRef ref = resolveTile(token, baseDir, defaultNamespace, true);
            if (ref == null) {
                continue;
            }
            out.add(ref);
        }
        return out;
    }

    /** {@code faces=} as a bit mask of {@code 1 << Direction.ordinal()}; all faces is 63. */
    public static int faces(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return 0x3F;
        }
        int mask = 0;
        for (String token : raw.trim().split("[\\s,]+")) {
            if (token.isEmpty()) {
                continue;
            }
            String name = token.toLowerCase(Locale.ROOT);
            switch (name) {
                case "all" -> {
                    return 0x3F;
                }
                case "sides" -> mask |= (1 << 2) | (1 << 3) | (1 << 4) | (1 << 5);
                case "bottom" -> mask |= 1;
                case "top" -> mask |= 1 << 1;
                case "north" -> mask |= 1 << 2;
                case "south" -> mask |= 1 << 3;
                case "west" -> mask |= 1 << 4;
                case "east" -> mask |= 1 << 5;
                default -> {
                    // unknown face: ignore it, like OptiFine does for a misspelt entry
                }
            }
        }
        return mask;
    }

    /**
     * The 8-bit connection mask. Diagonal bits are only set when both cardinal neighbours next
     * to the diagonal connect, matching OptiFine's standard CTM.
     */
    public static int connectionMask(boolean[] cardinal, boolean[] diagonal) {
        int mask = 0;
        for (int i = 0; i < 4; i++) {
            if (cardinal[i]) {
                mask |= 1 << (i * 2);
            }
        }
        for (int i = 0; i < 4; i++) {
            int next = (i + 1) & 3;
            if (cardinal[i] && cardinal[next] && diagonal[i]) {
                mask |= 1 << (i * 2 + 1);
            }
        }
        return mask;
    }

    private static TileRef resolveTile(String token, String baseDir, String defaultNamespace, boolean match) {
        String namespace = defaultNamespace;
        String path = token;
        int colon = token.indexOf(':');
        if (colon > 0) {
            namespace = token.substring(0, colon);
            path = token.substring(colon + 1);
        }
        if (path.isEmpty()) {
            return null;
        }
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) {
            path = path.substring(0, path.length() - 4);
        }
        if (lower.endsWith(".png.mcmeta")) {
            return null;
        }

        if (colon > 0) {
            if (match) {
                if (!path.contains("/")) {
                    path = "block/" + path;
                } else if (path.startsWith("textures/")) {
                    path = path.substring("textures/".length());
                } else if (path.startsWith("optifine/")) {
                    return null;
                }
            } else if (!path.contains("/")) {
                path = "textures/block/" + path;
            } else if (!path.startsWith("textures/") && !path.startsWith("optifine/")) {
                path = "textures/" + path;
            }
        } else {
            if (path.startsWith("assets/minecraft/")) {
                path = path.substring("assets/minecraft/".length());
            } else if (path.startsWith("./")) {
                path = baseDir + "/" + path.substring(2);
            } else if (path.startsWith("~/")) {
                path = "optifine/" + path.substring(2);
            } else if (path.startsWith("/")) {
                path = "optifine/" + path.substring(1);
            }
            if (match) {
                if (path.startsWith("optifine/")) {
                    return null;
                }
                if (path.startsWith("textures/")) {
                    path = path.substring("textures/".length());
                } else if (!path.contains("/")) {
                    path = "block/" + path;
                }
            } else if (!path.startsWith("textures/") && !path.startsWith("optifine/") && !path.startsWith(baseDir + "/")) {
                path = baseDir + "/" + path;
            }
        }
        if (match && path.startsWith("optifine/")) {
            return null;
        }
        if (path.isEmpty() || path.contains("..")) {
            return null;
        }
        return new TileRef(namespace, match ? path : path + ".png", false, false);
    }

    private static boolean digits(String value, int start, int end) {
        if (start >= end) {
            return false;
        }
        for (int i = start; i < end; i++) {
            if (!Character.isDigit(value.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}

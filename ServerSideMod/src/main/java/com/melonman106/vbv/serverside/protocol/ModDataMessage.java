package com.melonman106.vbv.serverside.protocol;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Builders for the JSON a server plugin sends on {@code vbvclient:mod_data}, the bridge from a server to one imported
 * client mod (see {@code docs/importable-mods.md}). The client applies a message only when that mod is loaded, allowed
 * on this server by the player's rule and opted in through {@code info.json} {@code "server"}.
 *
 * <p>The builders validate and normalise their input, so a plugin never has to hand-write the protocol and a message
 * that leaves this class is one the client accepts. They throw {@link IllegalArgumentException} for bad input instead
 * of sending something the client would drop. Nothing here needs a game class, so it is checked on a plain JVM.</p>
 */
public final class ModDataMessage {
    /** The longest JSON the client reads on this channel. */
    public static final int MAX_TEXT = 100_000;
    public static final int FORMAT = 1;
    public static final int MAX_TITLE = 48;
    public static final int MAX_HUD_LINES = 8;
    public static final int MAX_LINE = 128;
    public static final int MAX_MESSAGE = 256;
    public static final int MAX_CHANNEL = 64;
    public static final int MAX_VALUE = 128;
    public static final int MAX_PALETTE = 64;
    public static final int MAX_CHUNKS = 256;
    /** Cells in one map chunk (a 16x16 block chunk). */
    public static final int CELLS = 256;
    /** The map alphabet: palette index 0-63. */
    public static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_-]{1,63}");
    private static final Pattern CHANNEL = Pattern.compile("[a-z0-9_./:-]{1,64}");
    private static final Pattern COLOUR = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final Pattern DIMENSION = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");

    /** One map chunk: chunk coordinates, 256 palette indices and the dimension (null means the overworld). */
    public record Chunk(int x, int z, String cells, String dimension) {}

    private ModDataMessage() {}

    /** A HUD panel with a title and up to eight lines; the client keeps it until replaced, cleared or 30s pass. */
    public static String hud(String mod, String title, List<String> lines) {
        Map<String, Object> root = root(mod, "hud");
        String safeTitle = Json.trim(title, MAX_TITLE);
        if (safeTitle.isEmpty()) throw new IllegalArgumentException("the hud title is empty");
        root.put("title", safeTitle);
        List<String> safeLines = new ArrayList<>();
        if (lines != null) {
            if (lines.size() > MAX_HUD_LINES) {
                throw new IllegalArgumentException("a hud shows at most " + MAX_HUD_LINES + " lines");
            }
            for (String line : lines) safeLines.add(Json.trim(line, MAX_LINE));
        }
        root.put("lines", safeLines);
        return finish(root);
    }

    /** One chat line, or an action-bar line when {@code actionbar} is true. */
    public static String message(String mod, String text, boolean actionbar) {
        Map<String, Object> root = root(mod, "message");
        String safe = Json.trim(text, MAX_MESSAGE);
        if (safe.isEmpty()) throw new IllegalArgumentException("the message text is empty");
        root.put("text", safe);
        if (actionbar) root.put("actionbar", Boolean.TRUE);
        return finish(root);
    }

    /** Raises one of the mod's {@code interop.json} channels; {@code value} may be null or is cut to 128 characters. */
    public static String channel(String mod, String channel, String value) {
        Map<String, Object> root = root(mod, "channel");
        String safe = Json.trim(channel, MAX_CHANNEL).toLowerCase(Locale.ROOT);
        if (!CHANNEL.matcher(safe).matches()) {
            throw new IllegalArgumentException("the channel must be 1-" + MAX_CHANNEL
                + " characters of lowercase letters, digits, _ . - / or :");
        }
        root.put("channel", safe);
        if (value != null) root.put("value", Json.trim(value, MAX_VALUE));
        return finish(root);
    }

    /** The colour palette the mod's map chunks index; one to 64 {@code #RRGGBB} colours. */
    public static String palette(String mod, List<String> colours) {
        if (colours == null || colours.isEmpty() || colours.size() > MAX_PALETTE) {
            throw new IllegalArgumentException("a palette needs 1-" + MAX_PALETTE + " colours");
        }
        Map<String, Object> root = root(mod, "palette");
        List<String> safe = new ArrayList<>();
        for (String colour : colours) {
            String text = colour == null ? "" : colour.trim();
            if (!COLOUR.matcher(text).matches()) {
                throw new IllegalArgumentException("a palette colour must be #RRGGBB, not \"" + colour + "\"");
            }
            safe.add(text.toLowerCase(Locale.ROOT));
        }
        root.put("colors", safe);
        return finish(root);
    }

    /** Up to 256 chunks for the explored world map (1,024 a second and 8,192 a session as a whole). Send the palette first. */
    public static String chunks(String mod, List<Chunk> chunks) {
        if (chunks == null || chunks.isEmpty() || chunks.size() > MAX_CHUNKS) {
            throw new IllegalArgumentException("a chunks message needs 1-" + MAX_CHUNKS + " chunks");
        }
        Map<String, Object> root = root(mod, "chunks");
        List<Map<String, Object>> safe = new ArrayList<>();
        for (Chunk chunk : chunks) {
            if (chunk == null) throw new IllegalArgumentException("a chunk is null");
            if (Math.abs((long) chunk.x()) > 30_000_000L || Math.abs((long) chunk.z()) > 30_000_000L) {
                throw new IllegalArgumentException("a chunk is outside the world");
            }
            String cells = chunk.cells();
            if (cells == null || cells.length() != CELLS) {
                throw new IllegalArgumentException("a chunk needs exactly " + CELLS + " cells");
            }
            for (int i = 0; i < cells.length(); i++) {
                if (ALPHABET.indexOf(cells.charAt(i)) < 0) {
                    throw new IllegalArgumentException("a chunk cell is not in the map alphabet: " + cells.charAt(i));
                }
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("x", chunk.x());
            entry.put("z", chunk.z());
            entry.put("c", cells);
            String dimension = chunk.dimension();
            if (dimension != null) {
                String text = dimension.trim().toLowerCase(Locale.ROOT);
                if (!DIMENSION.matcher(text).matches()) throw new IllegalArgumentException("invalid dimension id");
                entry.put("d", text.contains(":") ? text : "minecraft:" + text);
            }
            safe.add(entry);
        }
        root.put("chunks", safe);
        return finish(root);
    }

    /** Clears the mod's HUD panel and its map palette. Chunks already painted stay in the map. */
    public static String clear(String mod) {
        return finish(root(mod, "clear"));
    }

    /** Encodes 256 palette indices (0-63) as the cells string one chunk uses. */
    public static String cells(int[] indices) {
        if (indices == null || indices.length != CELLS) {
            throw new IllegalArgumentException("a chunk needs exactly " + CELLS + " indices");
        }
        StringBuilder out = new StringBuilder(CELLS);
        for (int index : indices) {
            if (index < 0 || index >= 64) throw new IllegalArgumentException("a palette index must be 0-63");
            out.append(ALPHABET.charAt(index));
        }
        return out.toString();
    }

    private static Map<String, Object> root(String mod, String type) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("format", FORMAT);
        root.put("mod", modId(mod));
        root.put("type", type);
        return root;
    }

    private static String modId(String mod) {
        String id = mod == null ? "" : mod.trim().toLowerCase(Locale.ROOT);
        if (!ID.matcher(id).matches()) {
            throw new IllegalArgumentException("the mod id must be 2-64 characters such as ruby_tools");
        }
        return id;
    }

    private static String finish(Map<String, Object> root) {
        String json = Json.write(root);
        if (json.length() > MAX_TEXT) {
            throw new IllegalArgumentException("the message is " + json.length() + " characters; the limit is " + MAX_TEXT);
        }
        return json;
    }
}

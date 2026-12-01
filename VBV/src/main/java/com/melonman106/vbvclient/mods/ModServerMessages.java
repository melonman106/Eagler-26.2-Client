package com.melonman106.vbvclient.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The server-to-client messages on {@code vbvclient:mod_data} (format 1): what lets a server plugin drive an imported
 * mod without sending commands or installing anything on the client.
 *
 * <pre>{@code
 * {"format":1,"mod":"worldmap","type":"palette","colors":["#7a7a7a","#8b5a2b"]}
 * {"format":1,"mod":"worldmap","type":"chunks","chunks":[{"x":0,"z":0,"c":"AAAA...256 chars...","d":"minecraft:overworld"}]}
 * {"format":1,"mod":"rpg_hud","type":"hud","title":"QUEST","lines":["Talk to the smith"]}
 * {"format":1,"mod":"rpg_hud","type":"message","text":"Welcome","actionbar":true}
 * {"format":1,"mod":"rpg_hud","type":"channel","channel":"boss_phase","value":"2"}
 * {"format":1,"mod":"rpg_hud","type":"clear"}
 * }</pre>
 *
 * <p>Only the mod the message names applies it, and only when that mod is loaded, allowed on this server and declared
 * the message kind in {@code info.json} {@code "server": ["hud", "map", "channel"]}. A {@code channel} message is
 * the exception on the listening side: every loaded mod that opted into server channels and listens to that channel
 * runs, each still bound by its own per-server rule. A message can never run a command, place a block or hand out an
 * item: the kinds above are display data, map data and an interop channel. Everything is capped, and a message that is
 * not exactly the documented shape is dropped with one log line.</p>
 *
 * <p>No game classes are used here, so a plain-JVM test can read the format.</p>
 */
public final class ModServerMessages {
    public static final int FORMAT = 1;
    public static final int MAX_TEXT = 100_000;
    public static final int MAX_HUD_LINES = 8;
    public static final int MAX_LINE = 128;
    public static final int MAX_PALETTE = ModMapData.MAX_PALETTE;
    public static final List<String> KINDS = List.of("hud", "message", "channel", "palette", "chunks", "clear");

    private static final Pattern MOD_ID = Pattern.compile("[a-z0-9_-]{2,64}");
    private static final Pattern CHANNEL = Pattern.compile("[a-z0-9_./:-]{1,64}");

    /** One message, already validated. Which fields mean what depends on {@code type}. */
    public record Message(String modId, String type, String title, List<String> lines, boolean actionbar, String channel,
                          String value, int[] palette, List<Chunk> chunks) {}

    /** One chunk: its column and row in chunk coordinates and its 256-cell string. */
    public record Chunk(String dimension, int x, int z, String cells) {}

    public record Result(List<Message> messages, List<String> problems) {}

    private ModServerMessages() {}

    public static Result parse(String json) {
        List<String> problems = new ArrayList<>();
        List<Message> messages = new ArrayList<>();
        if (json == null || json.length() > MAX_TEXT) {
            problems.add("the mod_data message is empty or longer than " + MAX_TEXT + " characters.");
            return new Result(messages, problems);
        }
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                problems.add("the mod_data message must be a JSON object.");
                return new Result(messages, problems);
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException ex) {
            problems.add("the mod_data message is not valid JSON.");
            return new Result(messages, problems);
        }
        JsonElement format = root.get("format");
        if (format == null || !format.isJsonPrimitive() || !format.getAsJsonPrimitive().isNumber() || format.getAsInt() != FORMAT) {
            problems.add("unsupported mod_data format (this client reads format " + FORMAT + ").");
            return new Result(messages, problems);
        }
        String mod = text(root, "mod");
        if (mod == null || !MOD_ID.matcher(mod).matches()) {
            problems.add("the mod_data message names no valid mod id.");
            return new Result(messages, problems);
        }
        String type = text(root, "type");
        if (type == null || !KINDS.contains(type)) {
            problems.add("mod \"" + mod + "\": type must be one of " + String.join(", ", KINDS) + ".");
            return new Result(messages, problems);
        }
        String where = "mod \"" + mod + "\" " + type;
        switch (type) {
            case "hud": {
                String title = text(root, "title");
                if (title == null || title.isBlank() || title.length() > 48) {
                    problems.add(where + ": needs a title of 1-48 characters.");
                    break;
                }
                List<String> lines = strings(root.get("lines"), MAX_HUD_LINES, where, problems);
                if (lines == null) break;
                messages.add(new Message(mod, type, title, lines, false, null, null, null, null));
                break;
            }
            case "message": {
                String text = text(root, "text");
                if (text == null || text.isBlank() || text.length() > 256) {
                    problems.add(where + ": needs text of 1-256 characters.");
                    break;
                }
                boolean actionbar = root.has("actionbar") && root.get("actionbar").isJsonPrimitive()
                    && root.get("actionbar").getAsJsonPrimitive().isBoolean() && root.get("actionbar").getAsBoolean();
                messages.add(new Message(mod, type, null, List.of(text), actionbar, null, null, null, null));
                break;
            }
            case "channel": {
                String channel = text(root, "channel");
                if (channel == null || !CHANNEL.matcher(channel.toLowerCase(Locale.ROOT)).matches()) {
                    problems.add(where + ": needs a channel of 1-64 characters of lowercase letters, digits, _ . - / or :.");
                    break;
                }
                String value = text(root, "value");
                if (value != null && value.length() > 128) value = value.substring(0, 128);
                messages.add(new Message(mod, type, null, null, false, channel.toLowerCase(Locale.ROOT), value, null, null));
                break;
            }
            case "palette": {
                JsonElement colours = root.get("colors");
                if (colours == null || !colours.isJsonArray() || colours.getAsJsonArray().isEmpty()
                    || colours.getAsJsonArray().size() > MAX_PALETTE) {
                    problems.add(where + ": needs a \"colors\" list of 1-" + MAX_PALETTE + " colours.");
                    break;
                }
                int[] palette = new int[colours.getAsJsonArray().size()];
                boolean bad = false;
                for (int i = 0; i < palette.length; i++) {
                    String colour = color(colours.getAsJsonArray().get(i));
                    if (colour == null) {
                        problems.add(where + ": colours must be #RRGGBB.");
                        bad = true;
                        break;
                    }
                    palette[i] = Integer.parseInt(colour.substring(1), 16);
                }
                if (!bad) messages.add(new Message(mod, type, null, null, false, null, null, palette, null));
                break;
            }
            case "chunks": {
                JsonElement list = root.get("chunks");
                if (list == null || !list.isJsonArray()) {
                    problems.add(where + ": needs a \"chunks\" list.");
                    break;
                }
                if (list.getAsJsonArray().size() > ModMapData.MAX_CHUNKS_PER_MESSAGE) {
                    problems.add(where + ": at most " + ModMapData.MAX_CHUNKS_PER_MESSAGE + " chunks per message.");
                    break;
                }
                List<Chunk> chunks = new ArrayList<>();
                for (int i = 0; i < list.getAsJsonArray().size(); i++) {
                    JsonElement entry = list.getAsJsonArray().get(i);
                    if (!entry.isJsonObject()) {
                        problems.add(where + ": chunk " + (i + 1) + " is not an object.");
                        continue;
                    }
                    JsonObject object = entry.getAsJsonObject();
                    JsonElement x = object.get("x");
                    JsonElement z = object.get("z");
                    if (x == null || z == null || !x.isJsonPrimitive() || !z.isJsonPrimitive()
                        || !x.getAsJsonPrimitive().isNumber() || !z.getAsJsonPrimitive().isNumber()) {
                        problems.add(where + ": chunk " + (i + 1) + " needs whole x and z.");
                        continue;
                    }
                    double dx = x.getAsDouble();
                    double dz = z.getAsDouble();
                    if (!Double.isFinite(dx) || !Double.isFinite(dz) || dx != Math.rint(dx) || dz != Math.rint(dz)) {
                        problems.add(where + ": chunk " + (i + 1) + " needs whole x and z.");
                        continue;
                    }
                    int cx = (int) dx;
                    int cz = (int) dz;
                    if (Math.abs((long) cx) > 30_000_000L || Math.abs((long) cz) > 30_000_000L) {
                        problems.add(where + ": chunk " + (i + 1) + " is outside the world.");
                        continue;
                    }
                    String cells = text(object, "c");
                    if (ModMapData.decode(cells) == null) {
                        problems.add(where + ": chunk " + (i + 1) + " needs \"c\" with exactly " + ModMapData.CELLS
                            + " characters from " + ModMapData.ALPHABET + ".");
                        continue;
                    }
                    String dimension = text(object, "d");
                    if (dimension == null) dimension = "minecraft:overworld";
                    else if (!dimension.matches("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+")) {
                        problems.add(where + ": chunk " + (i + 1) + " has an invalid dimension id.");
                        continue;
                    } else if (!dimension.contains(":")) dimension = "minecraft:" + dimension;
                    chunks.add(new Chunk(dimension, cx, cz, cells));
                }
                if (!chunks.isEmpty()) messages.add(new Message(mod, type, null, null, false, null, null, null,
                    Collections.unmodifiableList(chunks)));
                break;
            }
            default: {
                messages.add(new Message(mod, type, null, null, false, null, null, null, null));
                break;
            }
        }
        return new Result(Collections.unmodifiableList(messages), problems);
    }

    /** True when a mod declared it accepts this kind of server message. */
    public static boolean accepts(ModPackage pkg, String type) {
        if (pkg == null || pkg.manifest == null) return false;
        List<String> kinds = pkg.manifest.serverKinds;
        if (kinds.isEmpty()) return false;
        if (kinds.contains(type)) return true;
        // "map" is the friendly name for the two palette/chunks kinds (and for clearing the map); clearing a HUD panel
        // is the one part of "clear" a mod that only asked for "hud" also gets.
        if ("clear".equals(type)) return kinds.contains("map") || kinds.contains("hud");
        return kinds.contains("map") && ("palette".equals(type) || "chunks".equals(type));
    }

    private static String text(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return null;
        return element.getAsString();
    }

    private static List<String> strings(JsonElement element, int max, String where, List<String> problems) {
        if (element == null || !element.isJsonArray()) {
            problems.add(where + ": needs a \"lines\" list.");
            return null;
        }
        if (element.getAsJsonArray().size() > max) {
            problems.add(where + ": at most " + max + " lines.");
            return null;
        }
        List<String> out = new ArrayList<>();
        for (JsonElement line : element.getAsJsonArray()) {
            if (!line.isJsonPrimitive() || !line.getAsJsonPrimitive().isString() || line.getAsString().length() > MAX_LINE) {
                problems.add(where + ": each line must be text of at most " + MAX_LINE + " characters.");
                return null;
            }
            out.add(line.getAsString());
        }
        return Collections.unmodifiableList(out);
    }

    private static String color(JsonElement element) {
        if (element == null || element.isJsonNull()) return null;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return null;
        String value = element.getAsString().trim();
        if (!value.matches("#[0-9a-fA-F]{6}")) return null;
        return value.toLowerCase(Locale.ROOT);
    }

    /** The JSON a server plugin should send, for the docs and the example pack. */
    public static String exampleHud() {
        return "{\"format\":1,\"mod\":\"rpg_hud\",\"type\":\"hud\",\"title\":\"QUEST\",\"lines\":[\"Talk to the smith\"]}";
    }

    /** The JSON a server plugin sends to raise a mod's channel. */
    public static String exampleChannel() {
        return "{\"format\":1,\"mod\":\"rpg_hud\",\"type\":\"channel\",\"channel\":\"boss_phase\",\"value\":\"2\"}";
    }

    /** The JSON a server plugin sends before its first chunk batch. */
    public static String examplePalette() {
        return "{\"format\":1,\"mod\":\"worldmap\",\"type\":\"palette\",\"colors\":[\"#7a7a7a\",\"#8b5a2b\",\"#5a8f3a\"]}";
    }

    /** The bytes a message may take before it is refused (well under the 1 MiB custom payload limit). */
    public static int maxBytes() {
        return MAX_TEXT;
    }

}

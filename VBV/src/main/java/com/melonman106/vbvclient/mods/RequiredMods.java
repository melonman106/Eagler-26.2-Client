package com.melonman106.vbvclient.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The client side of {@code vbvclient:required_mods}: the client mods a server asks the player to install before
 * playing on it.
 *
 * <p>A server that wants to require mods sends one JSON message on that channel after the player joins. The client
 * checks every entry against the mods it has loaded (the same list {@link ModsList} would send to that server) and,
 * when something is missing, shows {@code VBVRequiredModsScreen}. The player then chooses to download the zips over
 * HTTPS; the client checks each download against the SHA-256 and size the server gave, installs it in the same store
 * as an imported mod, and asks for the reload that registers it. On the next join the normal mods list tells the
 * server what arrived.</p>
 *
 * <p>Only client-side mods can be required this way: a data mod cannot add items to a server's registry. A pack that
 * retextures or models vanilla items (for example weapons and armour the server hands out with custom model data)
 * is the useful case. Nothing here downloads anything by itself, and nothing is installed without the player
 * pressing the button.</p>
 *
 * <p>No game classes are used here, so the format and the checks run on a plain JVM.</p>
 */
public final class RequiredMods {
    public static final int FORMAT = 1;
    /** Most mods one message may ask for. */
    public static final int MAX_MODS = 16;
    /** Same limit as one imported mod zip. */
    public static final long MAX_SIZE = 24L * 1024L * 1024L;
    /** All downloads of one message together; the mods folder has the same kind of budget. */
    public static final long MAX_TOTAL = 96L * 1024L * 1024L;

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    private RequiredMods() {}

    /** One required mod. {@code version} is a Fabric-style range; {@code sha256} is lower case. */
    public record Entry(String id, String name, String version, String url, String sha256, long size) {}

    /** What a message says, and everything that keeps it from being used. */
    public record Result(List<Entry> entries, String message, List<String> problems) {
        public boolean ok() {
            return problems.isEmpty();
        }
    }

    public enum State {
        /** The server's mods list already contains it at a matching version. */
        PRESENT,
        /** Not installed at all. */
        MISSING,
        /** Installed, but at a version the server does not accept. */
        OUTDATED,
        /** Installed at a matching version, but not active on this server (turned off, blocked, or not allowed here). */
        NOT_ACTIVE,
        /** In a pack, but with no download URL: the player has to install that file by hand. */
        MANUAL
    }

    /** One entry, checked against what this game has. */
    public record Check(Entry entry, State state, String installedVersion, String detail) {
        public boolean needsDownload() {
            return state == State.MISSING || state == State.OUTDATED;
        }
    }

    /**
     * Reads a message. Entries with a problem are left out and the problem is listed; the caller should ignore the
     * whole message when {@link Result#problems()} is not empty, because a broken list cannot be trusted.
     */
    public static Result parse(String json) {
        List<String> problems = new ArrayList<>();
        List<Entry> entries = new ArrayList<>();
        String message = "";
        try {
            JsonElement parsed = JsonParser.parseString(json == null ? "" : json);
            if (!parsed.isJsonObject()) return new Result(List.of(), "", List.of("The message is not a JSON object."));
            JsonObject root = parsed.getAsJsonObject();
            int format = root.has("format") && root.get("format").isJsonPrimitive() && root.get("format").getAsJsonPrimitive().isNumber()
                ? root.get("format").getAsInt() : 0;
            if (format != FORMAT) problems.add("The message uses format " + format + "; this client reads format " + FORMAT + ".");
            message = text(root, "message", 240);
            JsonElement list = root.get("mods");
            if (list == null || !list.isJsonArray()) {
                problems.add("The message has no \"mods\" list.");
                return new Result(List.of(), message, List.copyOf(problems));
            }
            JsonArray array = list.getAsJsonArray();
            if (array.size() > MAX_MODS) {
                problems.add("The server asks for " + array.size() + " mods; at most " + MAX_MODS + " are accepted at once.");
            }
            Set<String> seen = new HashSet<>();
            long total = 0L;
            for (int i = 0; i < array.size() && i < MAX_MODS; i++) {
                JsonElement element = array.get(i);
                if (!element.isJsonObject()) {
                    problems.add("mods[" + i + "] is not an object.");
                    continue;
                }
                JsonObject object = element.getAsJsonObject();
                String where = "mods[" + i + "]";
                String id = text(object, "id", 64);
                if (!ModManifest.ID.matcher(id).matches()) {
                    problems.add(where + ": \"" + id + "\" is not a valid mod id.");
                    continue;
                }
                if (!seen.add(id)) {
                    problems.add(where + ": the id \"" + id + "\" appears twice.");
                    continue;
                }
                String name = text(object, "name", 64);
                if (name.isEmpty()) name = id;
                String version = text(object, "version", 40);
                if (version.isEmpty()) version = "*";
                String url = text(object, "url", 400);
                if (!url.startsWith("https://") || !safeUrl(url)) {
                    problems.add(where + ": the download must be an https:// address.");
                    continue;
                }
                String hash = text(object, "sha256", 64).toLowerCase(Locale.ROOT);
                if (!SHA256.matcher(hash).matches()) {
                    problems.add(where + ": \"sha256\" must be 64 hex characters.");
                    continue;
                }
                long size = number(object, "size", 0L);
                if (size < 1L || size > MAX_SIZE) {
                    problems.add(where + ": \"size\" must be between 1 and " + MAX_SIZE + " bytes.");
                    continue;
                }
                total += size;
                entries.add(new Entry(id, name, version, url, hash, size));
            }
            if (total > MAX_TOTAL) {
                problems.add("The downloads add up to " + total + " bytes; at most " + MAX_TOTAL + " are accepted at once.");
            }
        } catch (RuntimeException ex) {
            return new Result(List.of(), "", List.of("The message is not valid JSON."));
        }
        return new Result(List.copyOf(entries), message, List.copyOf(problems));
    }

    /**
     * Works out what each entry needs.
     *
     * @param listed    the mods list that would be sent to this server, id to version (it already leaves out mods that
     *                  are off or not allowed here)
     * @param installed every readable installed mod, id to version, whether or not it is loaded
     */
    public static List<Check> check(Result result, Map<String, String> listed, Map<String, String> installed) {
        List<Check> checks = new ArrayList<>();
        if (result == null) return checks;
        for (Entry entry : result.entries()) {
            ModVersion.Range range = ModVersion.Range.parse(entry.version());
            String active = listed == null ? null : listed.get(entry.id());
            if (active != null && range.matches(ModVersion.parse(active))) {
                checks.add(new Check(entry, State.PRESENT, active, ""));
                continue;
            }
            String have = installed == null ? null : installed.get(entry.id());
            if (have == null) {
                checks.add(new Check(entry, State.MISSING, null, ""));
            } else if (range.matches(ModVersion.parse(have))) {
                checks.add(new Check(entry, State.NOT_ACTIVE, have,
                    "Installed, but not active on this server. Turn it on in Imported Mods, allow it on this server, or reload the page."));
            } else {
                checks.add(new Check(entry, State.OUTDATED, have, "Needs " + entry.version() + "; " + have + " is installed."));
            }
        }
        return List.copyOf(checks);
    }

    /** True when the server's list is already satisfied and there is nothing to show the player. */
    public static boolean satisfied(List<Check> checks) {
        for (Check check : checks) if (check.state() != State.PRESENT) return false;
        return true;
    }

    /** The host part of a download URL, so a screen can show where a file would come from. */
    public static String host(String url) {
        if (url == null || !url.startsWith("https://")) return "an unknown host";
        String rest = url.substring("https://".length());
        int slash = rest.indexOf('/');
        String host = slash < 0 ? rest : rest.substring(0, slash);
        return host.isEmpty() ? "an unknown host" : host;
    }

    /** The bytes of all the downloads that would be needed, for the screen's summary. */
    public static long downloadBytes(List<Check> checks) {
        long total = 0L;
        for (Check check : checks) if (check.needsDownload()) total += check.entry().size();
        return total;
    }

    private static String text(JsonObject object, String key, int max) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return "";
        String raw = element.getAsString().trim();
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < raw.length() && out.length() < max; i++) {
            char c = raw.charAt(i);
            if (c >= 0x20 && c != 0x7f) out.append(c);
        }
        return out.toString();
    }

    private static long number(JsonObject object, String key, long fallback) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) return fallback;
        try {
            double value = element.getAsDouble();
            if (value != Math.rint(value) || value < 0.0D || value > (double) Long.MAX_VALUE) return fallback;
            return (long) value;
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    /** HTTPS, a host, no credentials, no spaces or control characters. Kept simple so it needs no URL parser. */
    private static boolean safeUrl(String url) {
        if (url.length() > 400) return false;
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c <= 0x20 || c >= 0x7f) return false;
        }
        String rest = url.substring("https://".length());
        if (rest.isEmpty()) return false;
        int slash = rest.indexOf('/');
        String authority = slash < 0 ? rest : rest.substring(0, slash);
        if (authority.isEmpty() || authority.indexOf('@') >= 0) return false;
        return authority.indexOf('.') > 0;
    }
}

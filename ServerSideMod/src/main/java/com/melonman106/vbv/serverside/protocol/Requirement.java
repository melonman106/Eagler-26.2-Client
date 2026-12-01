package com.melonman106.vbv.serverside.protocol;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * One mod a server requires. The fields are exactly what the client reads in a {@code vbvclient:required_mods}
 * message, and the limits are the client's own, so a requirement that loads here cannot be rejected by the client's
 * reader.
 */
public record Requirement(String id, String name, String version, String url, String sha256, long size) {
    /** The client accepts at most this many mods in one message. */
    public static final int MAX_MODS = 16;
    /** Same limit as one imported mod zip on the client. */
    public static final long MAX_SIZE = 24L * 1024L * 1024L;
    /** All downloads of one message together, on the client. */
    public static final long MAX_TOTAL = 96L * 1024L * 1024L;

    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_-]{1,63}");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    /** One entry read from the config, plus whatever is wrong with it. */
    public record Parsed(Requirement requirement, List<String> problems) {}

    /** Reads one entry of the config's {@code mods} list. Never throws; a broken entry comes back with problems. */
    public static Parsed parse(Object raw, String where) {
        List<String> problems = new ArrayList<>();
        Map<String, Object> object = Json.asObject(raw);
        if (object == null) return new Parsed(null, List.of(where + " is not an object."));

        String id = Json.trim(Json.text(object.get("id"), ""), 64);
        if (!ID.matcher(id).matches()) {
            problems.add(where + ": \"" + id + "\" is not a valid mod id (lower-case letters, digits, '_' and '-').");
        }

        String name = Json.trim(Json.text(object.get("name"), ""), 64);
        if (name.isEmpty()) name = id;

        String version = Json.trim(Json.text(object.get("version"), ""), 40);
        if (version.isEmpty()) version = "*";

        String url = Json.text(object.get("url"), "").trim();
        if (!isHttpsUrl(url)) {
            problems.add(where + ": \"url\" must be an https:// address on a named host.");
        }

        String sha256 = Json.trim(Json.text(object.get("sha256"), ""), 64).toLowerCase(Locale.ROOT);
        if (!SHA256.matcher(sha256).matches()) {
            problems.add(where + ": \"sha256\" must be 64 hex characters.");
        }

        long size = Json.integer(object.get("size"), 0L);
        if (size < 1L || size > MAX_SIZE) {
            problems.add(where + ": \"size\" must be between 1 and " + MAX_SIZE + " bytes.");
        }

        return new Parsed(new Requirement(id, name, version, url, sha256, size), List.copyOf(problems));
    }

    /** The limits that apply to the whole list: count, duplicate ids and the total download size. */
    public static List<String> validate(List<Requirement> mods) {
        List<String> problems = new ArrayList<>();
        if (mods.size() > MAX_MODS) {
            problems.add("The config lists " + mods.size() + " mods; the client accepts at most " + MAX_MODS + ".");
        }
        Set<String> seen = new HashSet<>();
        long total = 0L;
        for (Requirement requirement : mods) {
            if (!seen.add(requirement.id())) {
                problems.add("\"" + requirement.id() + "\" is required twice.");
            }
            total += requirement.size();
        }
        if (total > MAX_TOTAL) {
            problems.add("The downloads add up to " + total + " bytes; the client accepts at most " + MAX_TOTAL + ".");
        }
        return List.copyOf(problems);
    }

    /**
     * HTTPS, a host with a dot in it, no credentials, no spaces or control characters: the client's own rule for a
     * download address.
     */
    public static boolean isHttpsUrl(String url) {
        if (url == null || !url.startsWith("https://")) return false;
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

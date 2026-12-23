package com.melonman106.vbvclient.mods;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Where a mod may be used: a per-mod rule (not in multiplayer, on every server, or only on the servers the player
 * lists) and the matching of server addresses. No game classes are used, so this runs and is tested on a plain JVM.
 *
 * <p>Items, blocks and the like are registered once, when the game starts, so a rule cannot add or remove them for a
 * server. What a rule controls is what the client does while connected to that server: whether the mod is named in
 * the mods list the server is sent, and the client-side parts that are checked while playing (HUD panels).</p>
 */
public final class ModServers {
    public enum Mode { OFF, ALL, LISTED }

    public static final int MAX_SERVERS = 64;
    public static final int MAX_ADDRESS = 200;

    /** A mod's rule. {@code servers} is only used when {@code mode} is LISTED; the addresses are already normalised. */
    public record Rule(Mode mode, List<String> servers) {
        public Rule {
            servers = Collections.unmodifiableList(new ArrayList<>(servers));
        }

        public static Rule off() { return new Rule(Mode.OFF, List.of()); }

        public static Rule all() { return new Rule(Mode.ALL, List.of()); }

        public static Rule listed(List<String> servers) { return new Rule(Mode.LISTED, servers); }

        /** The rule with one more server in its list (and switched to "only these servers"). Does nothing for an address that is not valid. */
        public Rule withServer(String address) {
            String clean = normalise(address);
            if (clean.isEmpty()) return this;
            List<String> next = new ArrayList<>(mode == Mode.LISTED ? servers : List.of());
            if (!next.contains(clean) && next.size() < MAX_SERVERS) next.add(clean);
            return new Rule(Mode.LISTED, next);
        }

        /** The rule without a server. A list that becomes empty stays "only these servers", so the mod is used on none. */
        public Rule withoutServer(String address) {
            String clean = normalise(address);
            List<String> next = new ArrayList<>(servers);
            next.remove(clean);
            return new Rule(mode, next);
        }
    }

    private ModServers() {}

    /** What a mod gets until the player changes it: the author's multiplayer setting. */
    public static Rule defaultFor(boolean authorMultiplayer) {
        return authorMultiplayer ? Rule.all() : Rule.off();
    }

    /**
     * Makes an address comparable: lower case, no spaces, no {@code ws://}, {@code wss://}, {@code http://} or
     * {@code https://} in front, no default port for that scheme, no trailing slash. Returns "" for something that
     * cannot be an address (empty, contains spaces, too long).
     */
    public static String normalise(String address) {
        if (address == null) return "";
        String s = address.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty() || s.length() > MAX_ADDRESS) return "";
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || c < 0x20 || c == 0x7f) return "";
        }
        int defaultPort = -1;
        int scheme = s.indexOf("://");
        if (scheme > 0) {
            String name = s.substring(0, scheme);
            if (name.equals("ws") || name.equals("http")) defaultPort = 80;
            else if (name.equals("wss") || name.equals("https")) defaultPort = 443;
            else return "";
            s = s.substring(scheme + 3);
        }
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (s.isEmpty() || s.startsWith("/")) return "";
        if (defaultPort > 0) {
            int slash = s.indexOf('/');
            String hostPort = slash < 0 ? s : s.substring(0, slash);
            String rest = slash < 0 ? "" : s.substring(slash);
            if (hostPort.endsWith(":" + defaultPort)) s = hostPort.substring(0, hostPort.length() - (":" + defaultPort).length()) + rest;
        }
        return s;
    }

    /** The host of a normalised address (no port, no path), brackets kept for an IPv6 address. */
    static String hostOf(String normalised) {
        String s = normalised;
        int slash = s.indexOf('/');
        if (slash >= 0) s = s.substring(0, slash);
        if (s.startsWith("[")) {
            int end = s.indexOf(']');
            return end < 0 ? s : s.substring(0, end + 1);
        }
        int colon = s.lastIndexOf(':');
        if (colon > 0 && s.indexOf(':') == colon) return s.substring(0, colon);
        return s;
    }

    /** True when the rule address names the server. A rule that is only a host (no port, no path) matches that host on any port and path. */
    public static boolean sameServer(String ruleAddress, String serverAddress) {
        String rule = normalise(ruleAddress);
        String server = normalise(serverAddress);
        if (rule.isEmpty() || server.isEmpty()) return false;
        if (rule.equals(server)) return true;
        return rule.equals(hostOf(rule)) && rule.equals(hostOf(server));
    }

    /**
     * True when a mod with this rule may be used on the server. {@code serverAddress} is null or empty when there is no
     * remote server (singleplayer, or a world this player hosts): a mod is always usable there.
     */
    public static boolean allowed(Rule rule, String serverAddress) {
        if (serverAddress == null || serverAddress.trim().isEmpty()) return true;
        switch (rule.mode()) {
            case ALL: return true;
            case LISTED:
                for (String listed : rule.servers()) if (sameServer(listed, serverAddress)) return true;
                return false;
            default: return false;
        }
    }

    /** One short line for the screen: "Off", "Every server" or "Only: a, b". */
    public static String describe(Rule rule) {
        switch (rule.mode()) {
            case ALL: return "Every server";
            case LISTED:
                return rule.servers().isEmpty() ? "No server yet (none of them)" : "Only " + String.join(", ", rule.servers());
            default: return "Off (no server)";
        }
    }
}

package com.melonman106.vbvclient.via;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.lax1dude.eaglercraft.v1_8.socket.AddressResolver;
import net.lax1dude.eaglercraft.v1_8.socket.EaglerXHandshake;
import net.minecraft.SharedConstants;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;

/**
 * Which Minecraft version the game speaks to a server, through ViaVersion (ported from Incari's
 * {@code ServerVersions}). Each server in the list has a choice, saved with it:
 *
 * <ul>
 *   <li>{@link #OFF} (default): no translation, the game's own protocol (26.4.1, or the existing
 *       26.4 fallback);
 *   <li>{@link #AUTO}: the version the server reports (its ping or a learned join), else the game's
 *       own; a refusal that names a version is retried with that version once;
 *   <li>a protocol number (47 = 1.8.x ... 778 = 26.4): join as that release.
 * </ul>
 *
 * <p>Via translates whenever the version joined with is not the game's own. Direct EaglerX
 * connections keep the game's own Eagler protocol; Via applies to relay, WISP and direct TCP
 * servers, which speak the plain Minecraft protocol.
 */
public final class VBVProtocols {

    /** The default choice: no Via, join as the game's own version. */
    public static final int OFF = -3;

    /** Work the version out through Via. */
    public static final int AUTO = -1;

    /** NBT key in the server list entry. */
    public static final String TAG = "vbvVia";

    private static final Pattern ABOUT_VERSIONS = Pattern.compile(
            "outdated|incompatible|unsupported (?:client|version|protocol)|please use|please update|still on|wrong version|protocols? \\d+ to \\d+");

    /** A release number: 1.8, 1.8.8, 1.8.x, 26.3. */
    private static final Pattern VERSION = Pattern.compile("(?<![\\d.])(\\d{1,2}\\.\\d{1,2}(?:\\.(?:\\d{1,2}|x))?)(?![\\d.])");

    /** A protocol range, as an EaglerX server reports it: "protocols 47 to 340". */
    private static final Pattern PROTOCOL_RANGE = Pattern.compile("protocols? (\\d+) to (\\d+)");

    /** Versions "Auto" learned by joining an address. */
    private static final Map<String, Integer> LEARNED = new ConcurrentHashMap<>();

    private VBVProtocols() {}

    /** The game's own protocol. */
    public static int nativeProtocol() {
        return SharedConstants.getCurrentVersion().protocolVersion();
    }

    private static boolean isViaSupported(int protocol) {
        return protocol > 0 && protocol < nativeProtocol() && VBVVia.supports(protocol);
    }

    /** Whether Via is turned on for {@code server} (Auto or a release). */
    public static boolean usesVia(ServerData server) {
        return server != null && server.vbvProtocol != OFF;
    }

    /**
     * Whether Via can be used to reach {@code server} at all: plain Minecraft servers only. Direct
     * EaglerX connections and LAN worlds speak the Eagler protocol, which Via does not translate.
     */
    public static boolean canUseVia(ServerData server) {
        return server != null && server.connectionMode() != ServerData.ConnectionMode.EAGLERX
                && !AddressResolver.isLANJoinURI(server.ip);
    }

    /** A version's name for the player: "1.8-1.8.9", "1.20.3-1.20.4", "26.3". */
    public static String name(int protocol) {
        if (protocol == OFF) {
            return "Off";
        }
        if (protocol == AUTO) {
            return "Auto";
        }
        if (protocol == nativeProtocol()) {
            return SharedConstants.getCurrentVersion().name();
        }
        String name = VBVVia.versionName(protocol);
        return name != null ? name : "protocol " + protocol;
    }

    /**
     * The server list's check: whether the game can join {@code server}, whose ping reported its
     * protocol: the game's own (or the existing 26.4 fallback), or one Via can translate with the
     * server's saved choice.
     */
    public static boolean isJoinable(ServerData server) {
        if (server == null) {
            return false;
        }
        int protocol = server.protocol;
        if (EaglerXHandshake.isSupportedGameProtocol(protocol)) {
            return true;
        }
        if (!usesVia(server) || protocol >= nativeProtocol()) {
            return false;
        }
        int choice = server.vbvProtocol;
        if (choice > 0) {
            return protocol <= 0 ? isViaSupported(choice) : protocol == choice;
        }
        return protocol <= 0 || isViaSupported(protocol);
    }

    /**
     * The protocol to join {@code server} with. {@link #OFF} (and Auto with nothing better to go
     * on) gives the game's own; otherwise the server's release, which Via translates to.
     */
    public static int resolveTarget(ServerData server) {
        int nativeProtocol = nativeProtocol();
        if (!usesVia(server)) {
            return nativeProtocol;
        }
        int choice = server.vbvProtocol;
        if (choice > 0) {
            return choice == nativeProtocol || isViaSupported(choice) ? choice : nativeProtocol;
        }
        // Auto: a retry after a version refusal, then what an earlier join learned, then the ping.
        int retry = server.vbvRetryProtocol;
        server.vbvRetryProtocol = 0;
        if (retry == nativeProtocol || isViaSupported(retry)) {
            return retry;
        }
        // No auto retry was pending: this is a fresh join attempt, so the retry budget is fresh too.
        server.vbvRetries = 0;
        Integer learned = LEARNED.get(serverKey(server));
        if (learned != null && isViaSupported(learned)) {
            return learned;
        }
        int reported = server.protocol;
        if (isViaSupported(reported)) {
            return reported;
        }
        int named = namedRelease(versionText(server));
        if (isViaSupported(named)) {
            return named;
        }
        return nativeProtocol;
    }

    /** A join as {@code server.vbvActiveProtocol} reached the world. */
    public static void onJoined(ServerData server) {
        if (server == null) {
            return;
        }
        server.vbvRetries = 0;
        server.vbvRetryProtocol = 0;
        if (server.vbvProtocol == AUTO) {
            String key = serverKey(server);
            if (isViaSupported(server.vbvActiveProtocol)) {
                LEARNED.put(key, server.vbvActiveProtocol);
            } else {
                LEARNED.remove(key);
            }
        }
    }

    /**
     * Auto only: the protocol to try after a server refused {@code tried} with {@code message},
     * naming the version it speaks ("Outdated server! I'm still on 1.8.8", "Please use 1.20.4").
     * Returns -1 when the refusal names nothing joinable, or the retry budget is spent. Changes
     * nothing: call {@link #acceptAutoRetry} when the retry is taken.
     */
    public static int nextAutoRetry(ServerData server, int tried, String message) {
        if (server == null || server.vbvProtocol != AUTO || message == null || message.isEmpty()) {
            return -1;
        }
        if (server.vbvRetries >= 3) {
            return -1;
        }
        String lower = message.toLowerCase(Locale.ROOT);
        if (!ABOUT_VERSIONS.matcher(lower).find()) {
            return -1;
        }
        int nativeProtocol = nativeProtocol();
        int bestBelow = -1;
        int bestAbove = -1;
        Matcher versions = VERSION.matcher(lower);
        while (versions.find()) {
            int candidate = VBVVia.protocolNamed(versions.group(1));
            if (candidate <= 0 || candidate == tried) {
                continue;
            }
            if (!(candidate == nativeProtocol || isViaSupported(candidate))) {
                continue;
            }
            if (candidate < tried) {
                bestBelow = Math.max(bestBelow, candidate);
            } else if (bestAbove < 0 || candidate < bestAbove) {
                bestAbove = candidate;
            }
        }
        Matcher range = PROTOCOL_RANGE.matcher(lower);
        while (range.find()) {
            try {
                int candidate = Integer.parseInt(range.group(2));
                if (candidate <= 0 || candidate == tried) {
                    continue;
                }
                if (!(candidate == nativeProtocol || isViaSupported(candidate))) {
                    continue;
                }
                if (candidate < tried) {
                    bestBelow = Math.max(bestBelow, candidate);
                } else if (bestAbove < 0 || candidate < bestAbove) {
                    bestAbove = candidate;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        // The client is the newest release there is, so a refusal nearly always means an older
        // server: the newest version below is the likeliest.
        int next = bestBelow >= 0 ? bestBelow : bestAbove;
        if (next < 0) {
            return -1;
        }
        return next;
    }

    /** Auto only: takes {@link #nextAutoRetry}'s answer; the next join uses that protocol. */
    public static void acceptAutoRetry(ServerData server, int protocol) {
        if (server == null) {
            return;
        }
        server.vbvRetryProtocol = protocol;
        server.vbvRetries++;
    }

    /**
     * The newest release a version name in words says ("Spigot 1.8.8" names 1.8), or -1 when the
     * name says no release or several different ones ("BungeeCord 1.8.x-1.21.x").
     */
    public static int namedRelease(String versionName) {
        if (versionName == null || versionName.isEmpty()) {
            return -1;
        }
        String text = versionName.replaceAll("\u00a7.", "").toLowerCase(Locale.ROOT);
        Matcher versions = VERSION.matcher(text);
        int found = -1;
        while (versions.find()) {
            int protocol = VBVVia.protocolNamed(versions.group(1));
            if (protocol < 0 || protocol == found) {
                continue;
            }
            if (found >= 0) {
                return -1;
            }
            found = protocol;
        }
        return found;
    }

    private static String versionText(ServerData server) {
        Component version = server.version;
        if (version == null) {
            return "";
        }
        try {
            return version.getString();
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static String serverKey(ServerData server) {
        return server.ip == null ? "" : server.ip;
    }

    /** The edit-server screen's Via button label: "Via: Off", "Via: Auto", "Via: 1.8-1.8.9". */
    public static Component buttonLabel(int choice) {
        return Component.literal("Via: " + name(choice));
    }

    /** Every choice the select screen lists, Off and Auto first, then releases newest first. */
    public static List<VBVViaSelectScreen.Choice> choices() {
        List<VBVViaSelectScreen.Choice> choices = new ArrayList<>();
        choices.add(new VBVViaSelectScreen.Choice(OFF, "Off", "joins as " + SharedConstants.getCurrentVersion().name()));
        choices.add(new VBVViaSelectScreen.Choice(AUTO, "Auto", "the server's own version"));
        int nativeProtocol = nativeProtocol();
        for (VBVVia.Release release : VBVVia.releases()) {
            String note = release.protocol() == nativeProtocol ? "native" : "protocol " + release.protocol();
            choices.add(new VBVViaSelectScreen.Choice(release.protocol(), release.name(), note));
        }
        return choices;
    }
}

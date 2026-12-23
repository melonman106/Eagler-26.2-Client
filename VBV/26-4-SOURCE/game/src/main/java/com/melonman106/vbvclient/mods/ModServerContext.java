package com.melonman106.vbvclient.mods;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

/**
 * Which server the player is on right now, and whether a loaded mod's per-server rule allows it there. Singleplayer,
 * worlds shared over LAN and Realms count as "no server": their address is empty, and an empty address allows every mod.
 *
 * <p>The HUD asks once per mod per frame, so answers are cached per address and dropped when a rule changes
 * ({@link #rulesChanged()}). Nothing here throws.</p>
 */
public final class ModServerContext {
    private static final Map<String, Boolean> CACHE = new HashMap<>();
    private static String cachedAddress = "";
    private static long generation;
    private static long cachedGeneration = -1L;

    private ModServerContext() {}

    /** The address of the server the player is playing on, or "" when there is none (singleplayer, LAN, Realms, not in a world). */
    public static String currentAddress() {
        try {
            Minecraft minecraft = Minecraft.getInstance();
            return minecraft == null ? "" : addressOf(minecraft.getCurrentServer());
        } catch (Throwable t) {
            return "";
        }
    }

    /** The address a mods list is sent for, or "" when none should be sent (nothing, LAN, Realms). */
    public static String addressOf(ServerData server) {
        if (server == null || server.isLan() || server.isRealm() || server.ip == null) return "";
        return server.ip.trim();
    }

    /** Called after a rule is saved, so the next frame looks again. */
    public static synchronized void rulesChanged() {
        generation++;
    }

    /** True when the mod may be used on the server the player is on (always true with no server). */
    public static synchronized boolean allowedHere(String modId) {
        String address = currentAddress();
        if (address.isEmpty()) return true;
        if (cachedGeneration != generation || !address.equals(cachedAddress)) {
            CACHE.clear();
            cachedAddress = address;
            cachedGeneration = generation;
        }
        Boolean known = CACHE.get(modId);
        if (known != null) return known;
        boolean allowed = compute(modId, address);
        CACHE.put(modId, allowed);
        return allowed;
    }

    private static boolean compute(String modId, String address) {
        ModManifest manifest = null;
        for (ModPackage pkg : ModBootstrap.loaded()) {
            if (pkg.manifest.id.equals(modId)) {
                manifest = pkg.manifest;
                break;
            }
        }
        if (manifest == null) return true;
        try {
            ModStore store = ModPlatform.store();
            ModServers.Rule rule = store != null ? store.serverRule(manifest) : ModServers.defaultFor(manifest.multiplayer);
            return ModServers.allowed(rule, address);
        } catch (Throwable t) {
            // Storage trouble: fall back to what the author allowed rather than hiding or showing everything.
            return ModServers.allowed(ModServers.defaultFor(manifest.multiplayer), address);
        }
    }
}

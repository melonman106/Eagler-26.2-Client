package com.melonman106.vbvclient.mods;

import com.melonman106.vbvclient.VBVClient;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;

/**
 * Tells a server which mods this client has: right after the brand while joining, and again when the play phase
 * starts. Both copies are sent from hooks in the connection set-up (see {@code patch_mods_net_hooks.py}); a normal
 * play-phase server plugin only reads the second.
 *
 * <p>Joining a server must never fail because of this: every problem is caught and logged, and nothing is sent to LAN
 * worlds, Realms, or in a session started with {@code ?safe} or {@code ?nomods=1} (the way out if a server dislikes
 * the extra message). The client brand is not touched.</p>
 */
public final class ModsListSender {
    private ModsListSender() {}

    /** Builds the list for a server address from the current mods and rules. Never null; for the Mods screen's preview too. */
    public static ModsList.Result build(String address) {
        ModStore store = ModPlatform.store();
        Set<String> enabled = new HashSet<>();
        if (store != null) {
            try {
                for (ModStore.Installed installed : store.installed()) if (installed.enabled()) enabled.add(installed.id());
            } catch (Throwable t) {
                System.err.println("[VBV mods] could not read which mods are on: " + t);
            }
        }
        List<ModPackage> loaded = ModBootstrap.loaded();
        ModsList.Input input = new ModsList.Input(address, VBVClient.VERSION, FabricFaker.MINECRAFT_VERSION, loaded,
            enabled::contains,
            manifest -> {
                try {
                    return store != null ? store.serverRule(manifest) : ModServers.defaultFor(manifest.multiplayer);
                } catch (Throwable t) {
                    return ModServers.defaultFor(manifest.multiplayer);
                }
            });
        return ModsList.build(input);
    }

    public static void send(Connection connection, ServerData server) {
        try {
            if (connection == null) return;
            String address = ModServerContext.addressOf(server);
            if (address.isEmpty()) return;
            if (ModPlatform.realm() != ModPlatform.Realm.PAGE) return;
            if (ModBootstrap.sessionSafeReason() != null) return;
            ModsList.Result result = build(address);
            connection.send(new ServerboundCustomPayloadPacket(new ModsListPayload(result.json())));
        } catch (Throwable t) {
            System.err.println("[VBV mods] the mods list could not be sent: " + t);
        }
    }
}

package com.melonman106.vbv.serverside;

import com.melonman106.vbv.serverside.net.ModDataPayload;
import com.melonman106.vbv.serverside.protocol.ModDataMessage;
import java.util.List;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What a server plugin (or this mod, from a command) calls to drive an imported client mod: the checked builders of
 * {@link ModDataMessage}, sent on {@code vbvclient:mod_data}.
 *
 * <p>Every method returns false and sends nothing when the JSON builder rejects the input or the connection refuses the
 * packet. A client that does not know the channel discards it on arrival (the vanilla behaviour for an unknown custom
 * payload). A server can never run a command, place a block or hand out an item through this bridge; a message only
 * shows what the mod already does.</p>
 */
public final class VBVModData {
    private static final Logger LOGGER = LoggerFactory.getLogger("vbv-required-mods");

    private VBVModData() {}

    /**
     * Sends one already-built and validated message; preferred when a plugin has its own queue. This sends directly,
     * like the required-mods message: a VBV client registers the channel through its own packet codec, not through
     * Fabric's channel registry, so Fabric's {@code canSend} would refuse every client here.
     */
    public static boolean send(ServerPlayer player, String json) {
        if (player == null || json == null || json.isEmpty()) return false;
        try {
            ServerPlayNetworking.send(player, new ModDataPayload(json));
            return true;
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not send a mod_data message to {}: {}", player.getGameProfile().name(), ex.toString());
            return false;
        }
    }

    public static boolean hud(ServerPlayer player, String mod, String title, List<String> lines) {
        return built(player, () -> ModDataMessage.hud(mod, title, lines));
    }

    public static boolean message(ServerPlayer player, String mod, String text, boolean actionbar) {
        return built(player, () -> ModDataMessage.message(mod, text, actionbar));
    }

    public static boolean channel(ServerPlayer player, String mod, String channel, String value) {
        return built(player, () -> ModDataMessage.channel(mod, channel, value));
    }

    public static boolean palette(ServerPlayer player, String mod, List<String> colours) {
        return built(player, () -> ModDataMessage.palette(mod, colours));
    }

    public static boolean chunks(ServerPlayer player, String mod, List<ModDataMessage.Chunk> chunks) {
        return built(player, () -> ModDataMessage.chunks(mod, chunks));
    }

    public static boolean clear(ServerPlayer player, String mod) {
        return built(player, () -> ModDataMessage.clear(mod));
    }

    private interface Builder {
        String build();
    }

    private static boolean built(ServerPlayer player, Builder builder) {
        try {
            return send(player, builder.build());
        } catch (IllegalArgumentException ex) {
            LOGGER.warn("Refused a mod_data message: {}", ex.getMessage());
            return false;
        }
    }
}

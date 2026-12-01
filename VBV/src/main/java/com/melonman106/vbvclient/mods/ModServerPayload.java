package com.melonman106.vbvclient.mods;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * A server's message to one imported mod on the channel {@code vbvclient:mod_data}: one string of JSON (see
 * {@link ModServerMessages}). Only the server sends it; the client only accepts a message for a mod that is loaded,
 * allowed on that server and that listed the message kind in {@code info.json} {@code "server"}.
 *
 * <p>This is the general bridge behind every server-driven client mod: a HUD panel, a chat line, an interop channel, a
 * map palette or a map chunk all arrive on this one channel. A server that does not use it never sends it, and a
 * client that does not know the channel reads it as an opaque discarded payload.</p>
 */
public record ModServerPayload(String json) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<ModServerPayload> TYPE =
        new CustomPacketPayload.Type<>(Identifier.parse("vbvclient:mod_data"));
    public static final StreamCodec<FriendlyByteBuf, ModServerPayload> STREAM_CODEC =
        CustomPacketPayload.codec(ModServerPayload::write, ModServerPayload::new);

    private ModServerPayload(final FriendlyByteBuf input) {
        this(input.readUtf(ModServerMessages.maxBytes()));
    }

    private void write(final FriendlyByteBuf output) {
        output.writeUtf(this.json, ModServerMessages.maxBytes());
    }

    @Override
    public CustomPacketPayload.Type<ModServerPayload> type() {
        return TYPE;
    }
}

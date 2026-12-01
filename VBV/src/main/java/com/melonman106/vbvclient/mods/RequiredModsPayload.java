package com.melonman106.vbvclient.mods;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * A server's "these client mods are required" message on the channel {@code vbvclient:required_mods}: one string of
 * JSON (see {@link RequiredMods}). Only the server sends it, after the player has joined.
 *
 * <p>Servers that do not use it never send it, and a client that does not know the channel reads it as an opaque
 * discarded payload. The text is kept well under the 1 MiB custom-payload limit; the format itself accepts at most
 * {@link RequiredMods#MAX_MODS} entries of 24 MiB each, though the message only names them.</p>
 */
public record RequiredModsPayload(String json) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<RequiredModsPayload> TYPE =
        new CustomPacketPayload.Type<>(Identifier.parse("vbvclient:required_mods"));
    public static final StreamCodec<FriendlyByteBuf, RequiredModsPayload> STREAM_CODEC =
        CustomPacketPayload.codec(RequiredModsPayload::write, RequiredModsPayload::new);

    private RequiredModsPayload(final FriendlyByteBuf input) {
        this(input.readUtf());
    }

    private void write(final FriendlyByteBuf output) {
        output.writeUtf(this.json);
    }

    @Override
    public CustomPacketPayload.Type<RequiredModsPayload> type() {
        return TYPE;
    }
}

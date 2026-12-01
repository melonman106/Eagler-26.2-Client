package com.melonman106.vbv.serverside.net;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * The server's "these client mods are required" message on {@code vbvclient:required_mods}: one string of JSON, written
 * with {@code writeUtf} exactly as the client reads it. A client that does not know the channel discards it.
 */
public record RequiredModsPayload(String json) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<RequiredModsPayload> TYPE =
        new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("vbvclient", "required_mods"));
    public static final StreamCodec<FriendlyByteBuf, RequiredModsPayload> CODEC =
        CustomPacketPayload.codec(RequiredModsPayload::write, RequiredModsPayload::new);

    private RequiredModsPayload(FriendlyByteBuf input) {
        this(input.readUtf());
    }

    private void write(FriendlyByteBuf output) {
        output.writeUtf(this.json);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}

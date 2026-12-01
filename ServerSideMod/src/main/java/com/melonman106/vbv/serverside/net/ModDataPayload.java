package com.melonman106.vbv.serverside.net;

import com.melonman106.vbv.serverside.protocol.ModDataMessage;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * One server-to-mod message on {@code vbvclient:mod_data}: the JSON built by {@link ModDataMessage}. The client applies
 * it only when the mod is loaded, allowed on this server and opted in; a client that does not know the channel
 * discards it. This type is the server's copy of the channel the client accepts (see the client's ModServerPayload).
 */
public record ModDataPayload(String json) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<ModDataPayload> TYPE =
        new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("vbvclient", "mod_data"));
    public static final StreamCodec<FriendlyByteBuf, ModDataPayload> CODEC =
        CustomPacketPayload.codec(ModDataPayload::write, ModDataPayload::new);

    private ModDataPayload(FriendlyByteBuf input) {
        this(input.readUtf(ModDataMessage.MAX_TEXT));
    }

    private void write(FriendlyByteBuf output) {
        output.writeUtf(this.json, ModDataMessage.MAX_TEXT);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}

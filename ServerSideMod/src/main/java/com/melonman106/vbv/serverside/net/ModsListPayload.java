package com.melonman106.vbv.serverside.net;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * The client's mods list on {@code vbvclient:mods}: one string of JSON, written with {@code writeUtf} exactly as the
 * client writes it.
 *
 * <p>The client also sends a copy in the configuration phase, where this mod does not register the payload, so that
 * copy is read as an unknown payload and ignored. The play-phase copy is the one that arrives here.</p>
 */
public record ModsListPayload(String json) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<ModsListPayload> TYPE =
        new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("vbvclient", "mods"));
    public static final StreamCodec<FriendlyByteBuf, ModsListPayload> CODEC =
        CustomPacketPayload.codec(ModsListPayload::write, ModsListPayload::new);

    private ModsListPayload(FriendlyByteBuf input) {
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

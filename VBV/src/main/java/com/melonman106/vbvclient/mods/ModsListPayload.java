package com.melonman106.vbvclient.mods;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * The mods list as a custom payload on the channel {@code vbvclient:mods}: one string of JSON (see {@link ModsList}).
 *
 * <p>Only the client sends it. A server that does not know the channel ignores it (vanilla reads unknown payloads as
 * opaque bytes), and the text is kept well under the 32767 limit vanilla servers enforce.</p>
 */
public record ModsListPayload(String json) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<ModsListPayload> TYPE = new CustomPacketPayload.Type<>(Identifier.parse("vbvclient:mods"));
    public static final StreamCodec<FriendlyByteBuf, ModsListPayload> STREAM_CODEC = CustomPacketPayload.codec(ModsListPayload::write, ModsListPayload::new);

    private ModsListPayload(final FriendlyByteBuf input) {
        this(input.readUtf());
    }

    private void write(final FriendlyByteBuf output) {
        output.writeUtf(this.json);
    }

    @Override
    public CustomPacketPayload.Type<ModsListPayload> type() {
        return TYPE;
    }
}

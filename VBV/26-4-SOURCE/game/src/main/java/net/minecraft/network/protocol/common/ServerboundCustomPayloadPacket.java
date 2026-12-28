package net.minecraft.network.protocol.common;

import java.util.ArrayList;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.common.custom.BrandPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.network.protocol.common.custom.ModListPayload;
import net.minecraft.network.protocol.common.custom.LANPlayerSkinPayload26;
import net.minecraft.util.Util;

public record ServerboundCustomPayloadPacket(CustomPacketPayload payload) implements Packet<ServerCommonPacketListener> {
   private static final int MAX_PAYLOAD_SIZE = 32767;
   public static final StreamCodec<FriendlyByteBuf, ServerboundCustomPayloadPacket> STREAM_CODEC = CustomPacketPayload.<FriendlyByteBuf>codec(
         id -> DiscardedPayload.codec(id, 32767), Util.make(new ArrayList<>(), types -> {
            types.add(new CustomPacketPayload.TypeAndCodec<>(BrandPayload.TYPE, BrandPayload.STREAM_CODEC));
            types.add(new CustomPacketPayload.TypeAndCodec<>(ModListPayload.TYPE, ModListPayload.STREAM_CODEC));
            types.add(new CustomPacketPayload.TypeAndCodec<>(LANPlayerSkinPayload26.TYPE, LANPlayerSkinPayload26.STREAM_CODEC));
            // VBV_MODS_NET_HOOK: payload
            types.add(new CustomPacketPayload.TypeAndCodec<>(com.melonman106.vbvclient.mods.ModsListPayload.TYPE, com.melonman106.vbvclient.mods.ModsListPayload.STREAM_CODEC));
            // VBV_ERV_NET_HOOK: payload
            types.add(new CustomPacketPayload.TypeAndCodec<>(com.melonman106.vbvclient.VBVErvVoice.ErvPayload.TYPE, com.melonman106.vbvclient.VBVErvVoice.ErvPayload.STREAM_CODEC));
         })
      )
      .map(ServerboundCustomPayloadPacket::new, ServerboundCustomPayloadPacket::payload);

   @Override
   public PacketType<ServerboundCustomPayloadPacket> type() {
      return CommonPacketTypes.SERVERBOUND_CUSTOM_PAYLOAD;
   }

   public void handle(final ServerCommonPacketListener listener) {
      listener.handleCustomPayload(this);
   }
}

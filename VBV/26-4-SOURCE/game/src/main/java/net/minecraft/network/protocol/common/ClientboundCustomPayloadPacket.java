package net.minecraft.network.protocol.common;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.common.custom.BrandPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.network.protocol.common.custom.LANPlayerSkinPayload26;
import net.minecraft.util.Util;

public record ClientboundCustomPayloadPacket(CustomPacketPayload payload) implements Packet<ClientCommonPacketListener> {
   private static final int MAX_PAYLOAD_SIZE = 1048576;
   public static final StreamCodec<RegistryFriendlyByteBuf, ClientboundCustomPayloadPacket> GAMEPLAY_STREAM_CODEC = CustomPacketPayload.<RegistryFriendlyByteBuf>codec(
         id -> DiscardedPayload.codec(id, 1048576),
         Util.make(new ArrayList<>(), types -> {
            types.add(new CustomPacketPayload.TypeAndCodec<>(BrandPayload.TYPE, BrandPayload.STREAM_CODEC));
            types.add(new CustomPacketPayload.TypeAndCodec<>(LANPlayerSkinPayload26.TYPE, LANPlayerSkinPayload26.STREAM_CODEC));
            // VBV_MODS_NET_HOOK: required-mods-codec
            types.add(new CustomPacketPayload.TypeAndCodec<>(com.melonman106.vbvclient.mods.RequiredModsPayload.TYPE, com.melonman106.vbvclient.mods.RequiredModsPayload.STREAM_CODEC));
            // VBV_MODS_NET_HOOK: mod-data-codec
            types.add(new CustomPacketPayload.TypeAndCodec<>(com.melonman106.vbvclient.mods.ModServerPayload.TYPE, com.melonman106.vbvclient.mods.ModServerPayload.STREAM_CODEC));
            // VBV_ERV_NET_HOOK: clientbound-codec
            types.add(new CustomPacketPayload.TypeAndCodec<>(com.melonman106.vbvclient.VBVErvVoice.ErvPayload.TYPE, com.melonman106.vbvclient.VBVErvVoice.ErvPayload.STREAM_CODEC));
         })
      )
      .map(ClientboundCustomPayloadPacket::new, ClientboundCustomPayloadPacket::payload);
   public static final StreamCodec<FriendlyByteBuf, ClientboundCustomPayloadPacket> CONFIG_STREAM_CODEC = CustomPacketPayload.<FriendlyByteBuf>codec(
         id -> DiscardedPayload.codec(id, 1048576), List.of(new CustomPacketPayload.TypeAndCodec<>(BrandPayload.TYPE, BrandPayload.STREAM_CODEC))
      )
      .map(ClientboundCustomPayloadPacket::new, ClientboundCustomPayloadPacket::payload);

   @Override
   public PacketType<ClientboundCustomPayloadPacket> type() {
      return CommonPacketTypes.CLIENTBOUND_CUSTOM_PAYLOAD;
   }

   public void handle(final ClientCommonPacketListener listener) {
      listener.handleCustomPayload(this);
   }
}

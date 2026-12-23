package net.minecraft.network.protocol.game;

import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.world.level.gamerules.GameRule;

public record ServerboundSetGameRulePacket(List<ServerboundSetGameRulePacket.Entry> entries) implements Packet<ServerGamePacketListener> {
   public static final StreamCodec<RegistryFriendlyByteBuf, ServerboundSetGameRulePacket> STREAM_CODEC = StreamCodec.composite(
      ServerboundSetGameRulePacket.Entry.STREAM_CODEC.apply(ByteBufCodecs.list(256)), ServerboundSetGameRulePacket::entries, ServerboundSetGameRulePacket::new
   );

   @Override
   public PacketType<ServerboundSetGameRulePacket> type() {
      return GamePacketTypes.SERVERBOUND_SET_GAME_RULE;
   }

   public void handle(final ServerGamePacketListener listener) {
      listener.handleSetGameRule(this);
   }

   public record Entry(Holder<GameRule<?>> gameRule, String value) {
      public static final StreamCodec<RegistryFriendlyByteBuf, ServerboundSetGameRulePacket.Entry> STREAM_CODEC = StreamCodec.composite(
         ByteBufCodecs.holderRegistry(Registries.GAME_RULE),
         ServerboundSetGameRulePacket.Entry::gameRule,
         ByteBufCodecs.stringUtf8(64),
         ServerboundSetGameRulePacket.Entry::value,
         ServerboundSetGameRulePacket.Entry::new
      );
   }
}

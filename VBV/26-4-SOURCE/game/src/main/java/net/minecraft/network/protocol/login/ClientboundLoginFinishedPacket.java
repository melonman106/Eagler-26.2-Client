package net.minecraft.network.protocol.login;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.ByteBuf;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;

public record ClientboundLoginFinishedPacket(GameProfile gameProfile, UUID sessionId, @ConnectionOptionsPacket.Flags byte options)
   implements Packet<ClientLoginPacketListener>,
   ConnectionOptionsPacket {
   public static final StreamCodec<ByteBuf, ClientboundLoginFinishedPacket> STREAM_CODEC = StreamCodec.of(
      (output, packet) -> {
         ByteBufCodecs.GAME_PROFILE.encode(output, packet.gameProfile());
         UUIDUtil.STREAM_CODEC.encode(output, packet.sessionId());
         ConnectionOptionsPacket.FLAG_FIELD_STREAM_CODEC.encode(output, packet.options());
      },
      input -> {
         GameProfile profile = ByteBufCodecs.GAME_PROFILE.decode(input);
         // Eagler: some Velocity/ViaVersion networks keep the older login-success payload
         // without the trailing session UUID (or options flags). Accept a complete absence
         // while still rejecting a partially truncated field.
         UUID sessionId = input.readableBytes() == 0 ? profile.id() : UUIDUtil.STREAM_CODEC.decode(input);
         byte options = input.readableBytes() == 0 ? 0 : ConnectionOptionsPacket.FLAG_FIELD_STREAM_CODEC.decode(input);
         return new ClientboundLoginFinishedPacket(profile, sessionId, options);
      }
   );

   @Override
   public PacketType<ClientboundLoginFinishedPacket> type() {
      return LoginPacketTypes.CLIENTBOUND_LOGIN_FINISHED;
   }

   public void handle(final ClientLoginPacketListener listener) {
      listener.handleLoginFinished(this);
   }

   @Override
   public boolean isTerminal() {
      return true;
   }
}

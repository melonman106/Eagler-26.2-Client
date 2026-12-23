package net.minecraft.client.multiplayer.resolver;

import com.google.common.net.HostAndPort;
import com.mojang.logging.LogUtils;
import java.net.IDN;
import java.net.InetSocketAddress;
import java.util.Objects;
import net.minecraft.network.QueryProperties;
import net.minecraft.network.ServerConnectionDetails;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

public final class ServerAddress {
   public static final char USER_SEPARATOR = '@';
   private static final Logger LOGGER = LogUtils.getLogger();
   private final HostAndPort hostAndPort;
   private final QueryProperties properties;
   private static final ServerAddress INVALID = new ServerAddress(HostAndPort.fromParts("server.invalid", 25565), QueryProperties.EMPTY);

   public ServerAddress(final String host, final int port, final QueryProperties properties) {
      this(HostAndPort.fromParts(host, port), properties);
   }

   private ServerAddress(final HostAndPort hostAndPort, final QueryProperties properties) {
      this.hostAndPort = hostAndPort;
      this.properties = properties;
   }

   public String getHost() {
      try {
         return IDN.toASCII(this.hostAndPort.getHost());
      } catch (IllegalArgumentException ignored) {
         return "";
      }
   }

   public int getPort() {
      return this.hostAndPort.getPort();
   }

   public ServerAddress withHostAndPort(final String host, final int port) {
      return new ServerAddress(host, port, this.properties);
   }

   public QueryProperties getProperties() {
      return this.properties;
   }

   public ServerConnectionDetails createConnectionDetails(final InetSocketAddress resolvedAddress) {
      return ServerConnectionDetails.remoteConnection(this.hostAndPort.getHost(), this.hostAndPort.getPort(), resolvedAddress, this.properties);
   }

   public static ServerAddress parseString(@Nullable String input) {
      if (input == null) {
         return INVALID;
      }

      if (net.lax1dude.eaglercraft.v1_8.socket.AddressResolver.isWispURI(input)) {
         return parseString(net.lax1dude.eaglercraft.v1_8.socket.AddressResolver.extractTarget(input, ""));
      }

      // Eagler: accept ws:// and wss:// URIs like the 1.8 workspace
      // AddressResolver (default port 80/443 instead of 25565)
      String stripped = net.lax1dude.eaglercraft.v1_8.socket.AddressResolver.stripWebSocketScheme(input);
      int defaultPort = stripped != null ? net.lax1dude.eaglercraft.v1_8.socket.AddressResolver.defaultWebSocketPort() : 25565;

      try {
         QueryProperties queryProperties = QueryProperties.EMPTY;
         String parseInput = stripped != null ? stripped : input;
         int queryStart = parseInput.lastIndexOf(63);
         if (queryStart >= 0) {
            queryProperties = QueryProperties.fromString(parseInput.substring(queryStart + 1));
            parseInput = parseInput.substring(0, queryStart);
         }

         int userEnd = parseInput.indexOf(64);
         if (userEnd >= 0) {
            queryProperties = queryProperties.with("_id", parseInput.substring(0, userEnd));
            parseInput = parseInput.substring(userEnd + 1);
         }

         HostAndPort result = HostAndPort.fromString(parseInput).withDefaultPort(defaultPort);
         return result.getHost().isEmpty() ? INVALID : new ServerAddress(result, queryProperties.forceParse());
      } catch (Exception e) {
         LOGGER.info("Failed to parse URL {}", input, e);
         return INVALID;
      }
   }

   public static boolean isValidAddress(final String input) {
      ServerAddress result = parseString(input);
      return result != INVALID && !result.getHost().isEmpty();
   }

   public static int parsePort(final String str) {
      try {
         return Integer.parseInt(str.trim());
      } catch (Exception var2) {
         return 25565;
      }
   }

   @Override
   public String toString() {
      return this.properties.isEmpty() ? this.hostAndPort.toString() : this.hostAndPort + "?" + this.properties;
   }

   @Override
   public boolean equals(final Object o) {
      return o instanceof ServerAddress that && Objects.equals(this.hostAndPort, that.hostAndPort) && Objects.equals(this.properties, that.properties);
   }

   @Override
   public int hashCode() {
      int result = 1;
      result = 31 * result + this.hostAndPort.hashCode();
      return 31 * result + this.properties.hashCode();
   }
}

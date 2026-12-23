package net.minecraft.server.network;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.network.protocol.common.custom.PropertyMap;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

public class ClientDebugInfo {
   private static final int MAX_ALLOWED_PROPERTIES = 262144;
   private @Nullable String brand;
   private @Nullable Map<ClientDebugInfo.PropertyKey, String> modProperties;
   private long quota = 8388608L;

   public void setBrand(final String brand) {
      if (this.brand != null) {
         throw new IllegalStateException("Brand already set to " + this.brand);
      }

      this.brand = brand;
   }

   public void appendModInfo(final Map<Identifier, PropertyMap> entries) {
      if (!entries.isEmpty()) {
         if (this.modProperties == null) {
            this.modProperties = new HashMap<>();
         }

         entries.forEach((modId, propertyMap) -> propertyMap.properties().forEach((propertyId, propertyValue) -> {
            if (this.modProperties.size() >= 262144) {
               throw new IllegalStateException("Max number of mod properties reached");
            }

            ClientDebugInfo.PropertyKey key = new ClientDebugInfo.PropertyKey(modId, propertyId);
            long estimatedEntryCost = estimatedCost(key) + estimatedCost(propertyValue);
            long newQuota = this.quota - estimatedEntryCost;
            if (newQuota < 0L) {
               throw new IllegalStateException("Max property storage quota reached");
            }

            this.quota = newQuota;
            String previous = this.modProperties.put(key, propertyValue);
            if (previous != null) {
               throw new IllegalStateException("Duplicate mod property: " + modId + "/" + propertyId + ", old: " + previous + ", new: " + propertyValue);
            }
         }));
      }
   }

   public String print() {
      if (this.brand == null && this.modProperties == null) {
         return "none";
      }

      String brand = Objects.requireNonNullElse(this.brand, "<unknown>");
      long modCount = this.modProperties != null ? this.modProperties.keySet().stream().map(ClientDebugInfo.PropertyKey::mod).distinct().count() : 0L;
      return brand + "(" + modCount + " mods)";
   }

   private static long estimatedCost(final ClientDebugInfo.PropertyKey id) {
      return estimatedCost(id.mod()) + estimatedCost(id.property());
   }

   private static long estimatedCost(final Identifier id) {
      return estimatedCost(id.getNamespace()) + estimatedCost(id.getPath());
   }

   private static long estimatedCost(final String string) {
      return string.length();
   }

   private record PropertyKey(Identifier mod, Identifier property) {
   }
}

package com.mojang.blaze3d.pipeline;

import com.mojang.renderpearl.api.pipeline.ShaderType;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

public interface ShaderSource extends AutoCloseable {
   @Nullable String getShader(Identifier id, ShaderType type);

   ShaderSource.@Nullable CachedIncludeSource getInclude(Identifier id);

   @Override
   default void close() {
   }

   final class CachedIncludeSource implements AutoCloseable {
      private final String sourceName;
      private final String content;

      private CachedIncludeSource(final String sourceName, final String content) {
         this.sourceName = sourceName;
         this.content = content;
      }

      public static ShaderSource.CachedIncludeSource create(final Identifier id, final String source) {
         return new ShaderSource.CachedIncludeSource(id.toString(), source);
      }

      public static ShaderSource.CachedIncludeSource createError(final String message) {
         return new ShaderSource.CachedIncludeSource("", message);
      }

      public String sourceName() {
         return this.sourceName;
      }

      public String content() {
         return this.content;
      }

      @Override
      public void close() {
      }
   }
}

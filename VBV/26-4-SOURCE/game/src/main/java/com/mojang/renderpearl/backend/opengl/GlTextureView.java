package com.mojang.renderpearl.backend.opengl;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.backend.common.BaseGpuTextureView;
import java.util.ArrayList;
import java.util.List;

public class GlTextureView extends BaseGpuTextureView implements FrameBufferAttachment {
   private static final int EMPTY = -1;
   private boolean closed;
   private final GlDevice device;
   private final FrameBufferCache frameBufferCache;
   private final List<FrameBufferCache.CacheKey> fboKeys = new ArrayList<>();

   protected GlTextureView(final GlDevice device, final GlTexture texture, final int baseMipLevel, final int mipLevels, final FrameBufferCache frameBufferCache) {
      super(texture, baseMipLevel, mipLevels);
      texture.addViews();
      this.device = device;
      this.frameBufferCache = frameBufferCache;
   }

   @Override
   public boolean isClosed() {
      return this.closed;
   }

   @Override
   public void close() {
      if (!this.closed) {
         this.closed = true;
         this.device.ensureCurrent();
         this.texture().removeViews();

         while (!this.fboKeys.isEmpty()) {
            this.frameBufferCache.destroyFbo((FrameBufferCache.CacheKey)this.fboKeys.getLast());
         }
      }
   }

   public GlTexture texture() {
      return (GlTexture)super.texture();
   }

   @Override
   public int glId() {
      return this.texture().id;
   }

   @Override
   public int fboMipLevel() {
      return this.baseMipLevel();
   }

   @Override
   public void addAssociatedFbo(final FrameBufferCache.CacheKey fboKey) {
      this.fboKeys.add(fboKey);
   }

   @Override
   public void removeAssociatedFbo(final FrameBufferCache.CacheKey fboKey) {
      this.fboKeys.remove(fboKey);
   }

   @Override
   public GpuFormat getFormat() {
      return this.texture().getFormat();
   }
}

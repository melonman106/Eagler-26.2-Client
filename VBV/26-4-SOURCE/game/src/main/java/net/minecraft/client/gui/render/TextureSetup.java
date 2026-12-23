package net.minecraft.client.gui.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.Nullable;

public record TextureSetup(
   @Nullable GpuTextureView texure0,
   @Nullable GpuTextureView texure1,
   @Nullable GpuTextureView texure2,
   @Nullable GpuSampler sampler0,
   @Nullable GpuSampler sampler1,
   @Nullable GpuSampler sampler2
) {
   private static final TextureSetup NO_TEXTURE_SETUP = new TextureSetup(null, null, null, null, null, null);
   private static int sortKeySeed;
   private static final TextureSetup[] SINGLE_TEXTURE_CACHE = new TextureSetup[8];
   private static int singleTextureCacheSlot;

   public static TextureSetup singleTexture(final GpuTextureView texture, final GpuSampler sampler) {
      for (int i = 0; i < SINGLE_TEXTURE_CACHE.length; i++) {
         TextureSetup cached = SINGLE_TEXTURE_CACHE[i];
         if (cached != null && cached.texure0() == texture && cached.sampler0() == sampler) {
            return cached;
         }
      }
      TextureSetup setup = new TextureSetup(texture, null, null, sampler, null, null);
      SINGLE_TEXTURE_CACHE[singleTextureCacheSlot] = setup;
      singleTextureCacheSlot = (singleTextureCacheSlot + 1) & 7;
      return setup;
   }

   public static TextureSetup singleTextureWithLightmap(final GpuTextureView texture, final GpuSampler sampler) {
      return new TextureSetup(
         texture, null, Minecraft.getInstance().gameRenderer.lightmap(), sampler, null, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
      );
   }

   public static TextureSetup doubleTexture(final GpuTextureView texture0, final GpuSampler sampler0, final GpuTextureView texture1, final GpuSampler sampler1) {
      return new TextureSetup(texture0, texture1, null, sampler0, sampler1, null);
   }

   public static TextureSetup noTexture() {
      return NO_TEXTURE_SETUP;
   }

   public int getSortKey() {
      return SharedConstants.DEBUG_SHUFFLE_UI_RENDERING_ORDER ? this.hashCode() * (sortKeySeed + 1) : this.hashCode();
   }

   public static void updateSortKeySeed() {
      sortKeySeed = Math.round(100000.0F * (float)Math.random());
   }
}

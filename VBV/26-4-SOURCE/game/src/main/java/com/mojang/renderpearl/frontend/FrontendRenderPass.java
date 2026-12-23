package com.mojang.renderpearl.frontend;

import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.DeviceFeatures;
import com.mojang.renderpearl.api.device.DeviceLimits;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.api.RenderPassBackend;
import com.mojang.renderpearl.backend.common.BaseGpuBuffer;
import com.mojang.renderpearl.util.TextureViewAndSampler;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.vulkan.VkDrawIndexedIndirectCommand;
import org.lwjgl.vulkan.VkDrawIndirectCommand;
import org.slf4j.Logger;

public class FrontendRenderPass implements RenderPass, RenderPass.UniformUploader {
   private static final Logger LOGGER = LogUtils.getLogger();
   private final RenderPassBackend backend;
   private final FrontendGpuDevice device;
   private final DeviceFeatures deviceFeatures;
   private final DeviceLimits deviceLimits;
   private final Runnable onFinish;
   private final RenderPass.@Nullable RenderArea renderArea;
   private final RenderPassLayout layout;
   private final List<GpuTextureView> attachmentTextureViews;
   private final List<GpuTexture> attachmentTextures;
   private boolean isClosed;
   private int pushedDebugGroups;
   private int currentSubpassIndex = 0;
   private @Nullable FrontendRenderPipeline boundPipeline;
   private final @Nullable GpuBufferSlice[] vertexBuffers = new GpuBufferSlice[CompiledRenderPipeline.CreateInfo.MAX_VERTEX_BUFFERS];
   protected @Nullable GpuBuffer indexBuffer;
   protected final HashMap<String, Object> uniforms = new HashMap<>();
   private boolean constantsPushed = false;
   private @Nullable IndexType currentIndexType;
   private static final int UNIFORM_INDEX_CACHE_SIZE = 32;
   private final String[] uniformIndexCacheNames = new String[UNIFORM_INDEX_CACHE_SIZE];
   private final int[] uniformIndexCacheIndices = new int[UNIFORM_INDEX_CACHE_SIZE];
   private final FrontendRenderPipeline[] uniformIndexCachePipelines = new FrontendRenderPipeline[UNIFORM_INDEX_CACHE_SIZE];
   private final TextureViewAndSampler[] texturePairCache = new TextureViewAndSampler[4];
   private int nextTexturePairCacheSlot = 0;

   public FrontendRenderPass(
      final RenderPassBackend backend,
      final FrontendGpuDevice device,
      final RenderPassLayout layout,
      final Runnable onFinish,
      final RenderPass.@Nullable RenderArea renderArea,
      final List<GpuTextureView> attachmentTextureViews
   ) {
      this.backend = backend;
      this.device = device;
      this.deviceFeatures = device.getDeviceInfo().features();
      this.deviceLimits = device.getDeviceInfo().limits();
      this.layout = layout;
      this.onFinish = onFinish;
      this.renderArea = renderArea;
      this.attachmentTextureViews = attachmentTextureViews;
      this.attachmentTextures = attachmentTextureViews.stream().map(GpuTextureView::texture).toList();
      if (this.layout().subpasses().size() != 1) {
         this.pushDebugGroup(() -> this.layout().subpass(0).name());
      }
   }

   @Override
   public void close() {
      while (this.currentSubpassIndex < this.layout.subpasses().size() - 1) {
         this.nextSubpass();
         LOGGER.warn(
            "Subpass '{}' from RenderPassLayout '{}' skipped on renderpass close, this is likely a bug!",
            this.layout.subpass(this.currentSubpassIndex).name(),
            this.layout.name()
         );
      }

      if (this.layout().subpasses().size() != 1) {
         this.popDebugGroup();
      }

      if (!this.isClosed) {
         this.isClosed = true;
         if (this.pushedDebugGroups > 0) {
            throw new IllegalStateException("Render pass had debug groups left open!");
         }

         this.onFinish.run();
      }
   }

   @Override
   public RenderPassLayout layout() {
      return this.layout;
   }

   @Override
   public RenderPassLayout.Subpass activeSubpass() {
      return this.layout.subpass(this.currentSubpassIndex);
   }

   @Override
   public void nextSubpass() {
      this.currentSubpassIndex++;
      this.boundPipeline = null;
      this.popDebugGroup();
      this.backend.nextSubpass();
      this.pushDebugGroup(() -> this.layout().subpass(this.currentSubpassIndex).name());
   }

   @Override
   public void pushDebugGroup(final Supplier<String> label) {
      if (this.isClosed) {
         throw new IllegalStateException("Can't use a closed render pass");
      }

      this.pushedDebugGroups++;
      this.backend.pushDebugGroup(label);
   }

   @Override
   public void popDebugGroup() {
      if (this.isClosed) {
         throw new IllegalStateException("Can't use a closed render pass");
      }

      if (this.pushedDebugGroups == 0) {
         throw new IllegalStateException("Can't pop more debug groups than was pushed!");
      }

      this.pushedDebugGroups--;
      this.backend.popDebugGroup();
   }

   @Override
   public void writeTimestamp(final GpuQueryPool pool, final int index) {
      if (index >= 0 && index <= pool.size()) {
         this.backend.writeTimestamp(pool, index);
      } else {
         throw new IllegalStateException("Index " + index + " is out of range for query pool of size " + pool.size());
      }
   }

   @Override
   public void setPipeline(final CompiledRenderPipeline pipeline) {
      if (pipeline instanceof FrontendRenderPipeline frontendPipeline) {
         if (frontendPipeline == this.boundPipeline) {
            return;
         }
         RenderPassLayout.Subpass expectedSubpass = frontendPipeline.subpass();
         RenderPassLayout.Subpass activeSubpass = this.activeSubpass();
         if (expectedSubpass != activeSubpass && !expectedSubpass.equals(activeSubpass)) {
            if (expectedSubpass.index() != activeSubpass.index()) {
               throw new IllegalStateException(
                  "Pipeline's subpass index " + expectedSubpass.index() + " does not match the active subpass's index " + activeSubpass.index()
               );
            } else {
               throw new IllegalArgumentException(
                  String.format(
                     Locale.ROOT,
                     "Pipeline was compiled for Subpass '%s' from RenderPassLayout '%s' which is not compatible with active Subpass '%s' from RenderPassLayout %s'",
                     frontendPipeline.subpass().name(),
                     frontendPipeline.subpass().renderPassLayout().name(),
                     activeSubpass.name(),
                     activeSubpass.renderPassLayout().name()
                  )
               );
            }
         } else {
            this.boundPipeline = frontendPipeline;
            this.backend.setPipeline(frontendPipeline.backendRenderPipeline());
            for (Map.Entry<String, Object> entry : this.uniforms.entrySet()) {
               this.applyUniformByName(entry.getKey(), entry.getValue());
            }
            this.constantsPushed = false;
         }
      } else {
         throw new IllegalArgumentException("Pipeline must be instance of FrontendCompiledRenderPipeline");
      }
   }

   @Override
   public void setUniform(final String name, final @Nullable GpuTextureView textureView) {
      if (textureView != null && !this.attachmentTextureViews.contains(textureView)) {
         throw new IllegalArgumentException("TextureView that is not a RenderPass attachment cannot be bound as an input attachment");
      }

      this.setUniform(name, (Object)textureView);
   }

   @Override
   public void setUniform(final String name, final @Nullable GpuTextureView textureView, final @Nullable GpuSampler sampler) {
      if (textureView != null && sampler != null) {
         if (this.attachmentTextures.contains(textureView.texture())) {
            throw new IllegalArgumentException("Texture that is a RenderPass attachment cannot be bound as a sampled texture");
         }

         TextureViewAndSampler pair = null;
         for (int i = 0; i < this.texturePairCache.length; i++) {
            TextureViewAndSampler cached = this.texturePairCache[i];
            if (cached != null && cached.view() == textureView && cached.sampler() == sampler) {
               pair = cached;
               break;
            }
         }
         if (pair == null) {
            pair = new TextureViewAndSampler(textureView, sampler);
            this.texturePairCache[this.nextTexturePairCacheSlot] = pair;
            this.nextTexturePairCacheSlot = (this.nextTexturePairCacheSlot + 1) & 3;
         }
         this.setUniform(name, pair);
      } else {
         if (textureView != null || sampler != null) {
            throw new IllegalArgumentException("textureView and sampler must both or neither be null");
         }

         this.setUniform(name, (Object)null);
      }
   }

   @Override
   public void setUniform(final String name, final GpuBuffer value) {
      // Always pass a fresh full-buffer slice: texel-buffer uniforms can change
      // in place, and the backend must see the call to re-check buffer version.
      this.setUniform(name, value.slice());
   }

   @Override
   public void setUniform(final String name, final GpuBufferSlice value) {
      if (this.device.strictValidation) {
         int alignment = this.device.getDeviceInfo().limits().minUniformOffsetAlignment();
         if (value.offset() % alignment > 0L) {
            throw new IllegalArgumentException("Uniform buffer offset must be aligned to " + alignment);
         }
      }

      this.setUniform(name, (Object)value);
   }

   private void setUniform(final String name, final @Nullable Object value) {
      boolean changed;
      if (value == null) {
         changed = this.uniforms.remove(name) != null;
      } else {
         changed = this.uniforms.put(name, value) != value;
      }
      if (changed && this.boundPipeline != null) {
         this.applyUniformByName(name, value);
      }
   }

   private void applyUniformByName(final String name, final @Nullable Object value) {
      int uniformIndex = this.uniformIndex(name);
      if (uniformIndex != -1) {
         this.backend.setUniform(uniformIndex, value);
      }
   }

   private int uniformIndex(final String name) {
      FrontendRenderPipeline pipeline = this.boundPipeline;
      if (pipeline == null) {
         return -1;
      }
      int slot = name.hashCode() & (UNIFORM_INDEX_CACHE_SIZE - 1);
      if (this.uniformIndexCachePipelines[slot] == pipeline && this.uniformIndexCacheNames[slot] == name) {
         return this.uniformIndexCacheIndices[slot];
      }
      int uniformIndex = pipeline.uniformIndices().getOrDefault(name, -1);
      this.uniformIndexCachePipelines[slot] = pipeline;
      this.uniformIndexCacheNames[slot] = name;
      this.uniformIndexCacheIndices[slot] = uniformIndex;
      return uniformIndex;
   }

   @Override
   public void pushConstants(final ByteBuffer value) {
      if (this.boundPipeline == null) {
         throw new IllegalStateException("Must bind pipeline before pushing constants");
      }

      if (value.remaining() < this.boundPipeline.pushConstantSize()) {
         throw new IllegalArgumentException("Not enough values for push constant range");
      }

      this.constantsPushed = true;
      this.backend.pushConstants(value);
   }

   @Override
   public void setViewport(final int x, final int y, final int width, final int height) {
      if (width > 0 && height > 0) {
         if (x >= this.renderArea.x()
            && y >= this.renderArea.y()
            && x + width <= this.renderArea.x() + this.renderArea.width()
            && y + height <= this.renderArea.y() + this.renderArea.height()) {
            this.backend.setViewport(x, y, width, height);
         } else {
            throw new IllegalArgumentException(
               "Viewport at " + x + ", " + y + " with size " + width + "x" + height + " is out of bounds for render area " + this.renderArea
            );
         }
      } else {
         throw new IllegalArgumentException("Viewport size must be >0, was " + width + "x" + height);
      }
   }

   @Override
   public void enableScissor(final int x, final int y, final int width, final int height) {
      if (width > 0 && height > 0) {
         if (x >= this.renderArea.x()
            && y >= this.renderArea.y()
            && x + width <= this.renderArea.x() + this.renderArea.width()
            && y + height <= this.renderArea.y() + this.renderArea.height()) {
            this.backend.enableScissor(x, y, width, height);
         } else {
            throw new IllegalArgumentException(
               "Scissor at " + x + ", " + y + " with size " + width + "x" + height + " is out of bounds for render area " + this.renderArea
            );
         }
      } else {
         throw new IllegalArgumentException("Scissor size must be >0, was " + width + "x" + height);
      }
   }

   @Override
   public void disableScissor() {
      this.backend.disableScissor();
   }

   @Override
   public void setVertexBuffer(final int slot, final @Nullable GpuBufferSlice vertexBuffer) {
      if (slot < 0 || slot >= CompiledRenderPipeline.CreateInfo.MAX_VERTEX_BUFFERS) {
         throw new IllegalArgumentException("Vertex buffer slot is out of range: " + slot);
      }

      if (vertexBuffer != null && vertexBuffer.buffer().isClosed()) {
         throw new IllegalStateException("Vertex buffer at slot " + slot + " has been closed!");
      }

      if (vertexBuffer != null && (vertexBuffer.buffer().usage() & 32) == 0) {
         throw new IllegalStateException("Vertex buffer at slot " + slot + " doesn't have GpuBuffer.USAGE_VERTEX flag!");
      }

      GpuBufferSlice previous = this.vertexBuffers[slot];
      if (previous == vertexBuffer
         || (previous != null && vertexBuffer != null
            && previous.buffer() == vertexBuffer.buffer()
            && previous.offset() == vertexBuffer.offset()
            && previous.length() == vertexBuffer.length())) {
         return;
      }
      this.vertexBuffers[slot] = vertexBuffer;
      this.backend.setVertexBuffer(slot, vertexBuffer);
   }

   @Override
   public void setIndexBuffer(final GpuBuffer indexBuffer, final IndexType indexType) {
      if (this.indexBuffer == indexBuffer && this.currentIndexType == indexType) {
         return;
      }
      this.indexBuffer = indexBuffer;
      this.currentIndexType = indexType;
      this.backend.setIndexBuffer(indexBuffer, indexType);
   }

   @Override
   public void drawIndexed(final int indexCount, final int instanceCount, final int firstIndex, final int vertexOffset, final int firstInstance) {
      if (this.isClosed) {
         throw new IllegalStateException("Can't use a closed render pass");
      }

      if (firstInstance != 0 && !this.deviceFeatures.nonZeroFirstInstance()) {
         throw new UnsupportedOperationException("firstInstance must be zero on when device does not support nonZeroFirstInstance");
      }

      this.validateDraw(List.of(), false, true);
      this.backend.drawIndexed(indexCount, instanceCount, firstIndex, vertexOffset, firstInstance);
   }

   @Override
   public void multiDrawIndexed(final IntBuffer drawParameters, final int instanceCount, final int firstInstance, final int drawCount) {
      if (this.isClosed) {
         throw new IllegalStateException("Can't use a closed render pass");
      }

      if (!this.deviceFeatures.multiDrawDirectInterleaved()) {
         throw new UnsupportedOperationException("device does not support multiDrawDirectInterleaved");
      }

      if (firstInstance != 0 && !this.deviceFeatures.nonZeroFirstInstance()) {
         throw new UnsupportedOperationException("firstInstance must be zero on when device does not support nonZeroFirstInstance");
      }

      if (drawCount > this.deviceLimits.maxMultiDrawDirectInterleavedDrawCount()) {
         throw new IllegalArgumentException("May not exceed maxMultiDrawDirectInterleavedDrawCount draws in a single multiDrawDirectInterleaved call");
      }

      if (drawParameters.remaining() < drawCount * 3) {
         throw new IllegalArgumentException("Not enough elements in drawParameters for drawCount draws");
      }

      this.validateDraw(List.of(), false, true);
      this.backend.multiDrawIndexed(drawParameters, instanceCount, firstInstance, drawCount);
   }

   @Override
   public void multiDrawIndexed(final PointerBuffer firstIndexOffsets, final IntBuffer indexCounts, final IntBuffer vertexOffsets, final int drawCount) {
      if (this.isClosed) {
         throw new IllegalStateException("Can't use a closed render pass");
      }

      if (!this.deviceFeatures.multiDrawDirectSeparate()) {
         throw new UnsupportedOperationException("device does not support multiDrawDirectSeparate");
      }

      if (firstIndexOffsets.remaining() < drawCount) {
         throw new IllegalArgumentException("firstIndexOffsets does not contain enough elements for drawCount draws");
      }

      if (indexCounts.remaining() < drawCount) {
         throw new IllegalArgumentException("indexCounts does not contain enough elements for drawCount draws");
      }

      if (vertexOffsets.remaining() < drawCount) {
         throw new IllegalArgumentException("vertexOffsets does not contain enough elements for drawCount draws");
      }

      this.validateDraw(List.of(), false, true);
      this.backend.multiDrawIndexed(firstIndexOffsets, indexCounts, vertexOffsets, drawCount);
   }

   @Override
   public void drawIndexedIndirect(final GpuBufferSlice commands, final int drawCount) {
      if (this.isClosed) {
         throw new IllegalStateException("Can't use a closed render pass");
      }

      if (!this.deviceFeatures.drawIndirect()) {
         throw new UnsupportedOperationException("device does not support drawIndirect");
      }

      if (drawCount > 1 && !this.deviceFeatures.multiDrawIndirect()) {
         throw new UnsupportedOperationException("drawCount must be one when device does not support multiDrawIndirect");
      }

      if ((commands.buffer().usage() & 512) == 0) {
         throw new IllegalArgumentException("Indirect commands buffer must have GpuBuffer.USAGE_INDIRECT_PARAMETERS flag");
      }

      if (commands.length() < (long)drawCount * VkDrawIndexedIndirectCommand.SIZEOF) {
         throw new IllegalArgumentException("Commands buffer is not large enough to hold requested draw count at the given offset");
      }

      if (commands.offset() % 4L != 0L) {
         throw new IllegalArgumentException("Commands offset must be multiple of 4");
      }

      this.validateDraw(List.of(), false, true);
      this.backend.drawIndexedIndirect(commands, drawCount);
   }

   @Override
   public <T> void drawMultipleIndexed(final Collection<RenderPass.Draw<T>> draws, final Collection<String> dynamicUniforms, final T uniformArgument) {
      if (this.isClosed) {
         throw new IllegalStateException("Can't use a closed render pass");
      }

      this.validateDraw(dynamicUniforms, true, true);

      for (RenderPass.Draw<T> draw : draws) {
         BiConsumer<T, RenderPass.UniformUploader> uniformUploaderConsumer = draw.uniformUploaderConsumer();
         if (uniformUploaderConsumer != null) {
            uniformUploaderConsumer.accept(uniformArgument, this);
         }

         assert this.boundPipeline != null;
         if (this.boundPipeline.pushConstantSize() > 0 && !this.constantsPushed) {
            throw new IllegalStateException("Missing push constants");
         }

         this.backend.drawIndexed(draw.indexCount(), 1, draw.firstIndex(), draw.baseVertex(), 0);
      }
   }

   @Override
   public void draw(final int vertexCount, final int instanceCount, final int firstVertex, final int firstInstance) {
      if (this.isClosed) {
         throw new IllegalStateException("Can't use a closed render pass");
      }

      if (firstInstance != 0 && !this.deviceFeatures.nonZeroFirstInstance()) {
         throw new UnsupportedOperationException("firstInstance must be zero on when device does not support nonZeroFirstInstance");
      }

      this.validateDraw(List.of(), false, false);
      this.backend.draw(vertexCount, instanceCount, firstVertex, firstInstance);
   }

   @Override
   public void multiDraw(final IntBuffer drawParameters, final int instanceCount, final int firstInstance, final int drawCount) {
      if (this.isClosed) {
         throw new IllegalStateException("Can't use a closed render pass");
      }

      if (!this.deviceFeatures.multiDrawDirectInterleaved()) {
         throw new UnsupportedOperationException("device does not support multiDrawDirectInterleaved");
      }

      if (firstInstance != 0 && !this.deviceFeatures.nonZeroFirstInstance()) {
         throw new UnsupportedOperationException("firstInstance must be zero on when device does not support nonZeroFirstInstance");
      }

      if (drawCount > this.deviceLimits.maxMultiDrawDirectInterleavedDrawCount()) {
         throw new IllegalArgumentException("May not exceed maxMultiDrawDirectInterleavedDrawCount draws in a single multiDrawDirectInterleaved call");
      }

      if (drawParameters.remaining() < drawCount * 2) {
         throw new IllegalArgumentException("Not enough elements in drawParameters for drawCount draws");
      }

      this.validateDraw(List.of(), false, false);
      this.backend.multiDraw(drawParameters, instanceCount, firstInstance, drawCount);
   }

   @Override
   public void multiDraw(final IntBuffer firstVertices, final IntBuffer vertexCounts, final int drawCount) {
      if (this.isClosed) {
         throw new IllegalStateException("Can't use a closed render pass");
      }

      if (!this.deviceFeatures.multiDrawDirectSeparate()) {
         throw new UnsupportedOperationException("device does not support multiDrawDirectSeparate");
      }

      if (firstVertices.remaining() < drawCount) {
         throw new IllegalArgumentException("firstVertices does not contain enough elements for drawCount draws");
      }

      if (vertexCounts.remaining() < drawCount) {
         throw new IllegalArgumentException("vertexCounts does not contain enough elements for drawCount draws");
      }

      this.validateDraw(List.of(), false, false);
      this.backend.multiDraw(firstVertices, vertexCounts, drawCount);
   }

   @Override
   public void drawIndirect(final GpuBufferSlice commands, final int drawCount) {
      if (this.isClosed) {
         throw new IllegalStateException("Can't use a closed render pass");
      }

      if (!this.deviceFeatures.drawIndirect()) {
         throw new UnsupportedOperationException("device does not support drawIndirect");
      }

      if (drawCount > 1 && !this.deviceFeatures.multiDrawIndirect()) {
         throw new UnsupportedOperationException("drawCount must be one when device does not support multiDrawIndirect");
      }

      if ((commands.buffer().usage() & 512) == 0) {
         throw new IllegalArgumentException("Indirect commands buffer must have GpuBuffer.USAGE_INDIRECT_PARAMETERS flag");
      }

      if (commands.length() < (long)drawCount * VkDrawIndirectCommand.SIZEOF) {
         throw new IllegalArgumentException("Commands buffer is not large enough to hold requested draw count at the given offset");
      }

      if (commands.offset() % 4L != 0L) {
         throw new IllegalArgumentException("Commands offset must be multiple of 4");
      }

      this.validateDraw(List.of(), false, false);
      this.backend.drawIndirect(commands, drawCount);
   }

   private void validateDraw(final Collection<String> dynamicUniforms, final boolean dynamicVertexBuffer, final boolean indexed) {
      if (this.boundPipeline == null) {
         throw new IllegalStateException("Can't draw without a render pipeline");
      }

      if (this.device.strictValidation) {
         if (this.boundPipeline.pushConstantSize() > 0 && !this.constantsPushed) {
            throw new IllegalStateException("Missing push constants");
         }

         if (indexed) {
            if (this.indexBuffer == null) {
               throw new IllegalStateException("Missing index buffer");
            }

            ((BaseGpuBuffer)this.indexBuffer).checkCanBeUsed();
            if (this.indexBuffer.isClosed()) {
               throw new IllegalStateException("Index buffer has been closed!");
            }

            if ((this.indexBuffer.usage() & 64) == 0) {
               throw new IllegalStateException("Index buffer must have GpuBuffer.USAGE_INDEX!");
            }
         }

         if (!dynamicVertexBuffer) {
            for (int i = 0; i < this.boundPipeline.usedVertexBufferSlots().size(); i++) {
               int bufferSlot = this.boundPipeline.usedVertexBufferSlots().getInt(i);
               GpuBufferSlice buffer = this.vertexBuffers[bufferSlot];
               if (buffer == null) {
                  throw new IllegalStateException("Vertex format contains elements but vertex buffer at slot " + bufferSlot + " is null");
               }

               ((BaseGpuBuffer)buffer.buffer()).checkCanBeUsed();
            }
         }

         for (CompiledRenderPipeline.CreateInfo.Uniform uniform : this.boundPipeline.uniforms()) {
            Object value = this.uniforms.get(uniform.name());
            if (!dynamicUniforms.contains(uniform.name())) {
               if (value == null) {
                  throw new IllegalStateException("Missing uniform " + uniform.name() + " (should be " + uniform.type() + ")");
               }

               switch (uniform.type()) {
                  case UNIFORM_BUFFER:
                     if (!(value instanceof GpuBufferSlice valueSlice)) {
                        throw new IllegalArgumentException("UBO value must be GpuBufferSlice");
                     }

                     ((BaseGpuBuffer)valueSlice.buffer()).checkCanBeUsed();
                     if (valueSlice.buffer().isClosed()) {
                        throw new IllegalStateException("Uniform buffer " + uniform.name() + " is already closed");
                     }

                     if ((valueSlice.buffer().usage() & 128) == 0) {
                        throw new IllegalStateException("Uniform buffer " + uniform.name() + " must have GpuBuffer.USAGE_UNIFORM");
                     }
                     break;
                  case TEXEL_BUFFER:
                     if (value instanceof GpuBufferSlice(GpuBuffer buffer, long offset, long length)) {
                        if (offset == 0L && length == buffer.size()) {
                           if ((buffer.usage() & 256) == 0) {
                              throw new IllegalStateException("Uniform texel buffer " + uniform.name() + " must have GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER");
                           }

                           if (uniform.gpuFormat() == null) {
                              throw new IllegalStateException("Invalid uniform texel buffer " + uniform.name() + " (missing a texture format)");
                           }
                           break;
                        }

                        throw new IllegalStateException("Uniform texel buffers do not support a slice of a buffer, must be entire buffer");
                     }

                     throw new IllegalArgumentException("UTB value must be GpuBufferSlice");
                  case COMBINED_IMAGE_SAMPLER:
                     if (!(value instanceof TextureViewAndSampler var9)) {
                        throw new IllegalArgumentException("Sampler value must be TextureViewAndSampler");
                     }

                     GpuTextureView textureView = var9.view();
                     if (textureView.isClosed()) {
                        throw new IllegalStateException("Texture view " + uniform.name() + " (" + textureView.texture().getLabel() + ") has been closed!");
                     }

                     if ((textureView.texture().usage() & 4) == 0) {
                        throw new IllegalStateException(
                           "Texture view " + uniform.name() + " (" + textureView.texture().getLabel() + ") must have USAGE_TEXTURE_BINDING!"
                        );
                     }

                     GpuSampler sampler = var9.sampler();
                     if (sampler.isClosed()) {
                        throw new IllegalStateException("Sampler for " + uniform.name() + " (" + textureView.texture().getLabel() + ") has been closed!");
                     }
                     break;
                  case INPUT_ATTACHMENT:
                     if (!(value instanceof GpuTextureView inputTextureView)) {
                        throw new IllegalStateException("InputAttachment must be GpuTextureView");
                     }

                     if (inputTextureView.isClosed()) {
                        throw new IllegalStateException("Texture view " + uniform.name() + " (" + inputTextureView.texture().getLabel() + ") has been closed!");
                     }

                     if ((inputTextureView.texture().usage() & 4) == 0) {
                        throw new IllegalStateException(
                           "Texture view " + uniform.name() + " (" + inputTextureView.texture().getLabel() + ") must have USAGE_TEXTURE_BINDING!"
                        );
                     }

                     int attachmentIndex = this.activeSubpass().inputAttachments().getByte(uniform.inputAttachmentIndex());
                     if (this.attachmentTextures.get(attachmentIndex) != inputTextureView.texture()) {
                        throw new IllegalStateException("Input attachment uniform must match input attachment binding from RenderPass and shader");
                     }
                     break;
                  default:
                     throw new IllegalStateException("Unhandled uniform type");
               }
            }
         }
      }
   }
}

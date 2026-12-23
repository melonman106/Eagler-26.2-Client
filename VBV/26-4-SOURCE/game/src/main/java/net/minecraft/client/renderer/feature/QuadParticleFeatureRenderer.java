package net.minecraft.client.renderer.feature;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.FilterMode;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Map.Entry;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.feature.submit.SubmitNode;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.TextureHandle;
import org.jspecify.annotations.Nullable;

public class QuadParticleFeatureRenderer implements FeatureRenderer<QuadParticleFeatureRenderer.Submit> {
   public static final FeatureRendererType<QuadParticleFeatureRenderer.Submit> TYPE = FeatureRendererType.create("Particle");
   private final List<QuadParticleFeatureRenderer.PreparedGroup> groups = new ArrayList<>();
   private @Nullable GpuBufferSlice dynamicTransforms;

   @Override
   public void prepareGroup(final FeatureFrameContext context, final List<QuadParticleFeatureRenderer.Submit> submits, final boolean strictlyOrdered) {
      if (!submits.isEmpty()) {
         StagedVertexBuffer stagedVertexBuffer = context.stagedVertexBuffer();
         Map<SingleQuadParticle.Layer, StagedVertexBuffer.Draw> drawByLayer = new IdentityHashMap<>();
         Map<SingleQuadParticle.Layer, TextureHandle> textures = new IdentityHashMap<>();

         for (QuadParticleFeatureRenderer.Submit submit : submits) {
            QuadParticleRenderState particles = submit.particles();
            if (!particles.isEmpty()) {
               for (SingleQuadParticle.Layer layer : particles.layers()) {
                  if (layer.translucent() == submit.translucent()) {
                     StagedVertexBuffer.Draw draw = drawByLayer.computeIfAbsent(
                        layer, var1 -> stagedVertexBuffer.appendDraw(DefaultVertexFormat.PARTICLE, PrimitiveTopology.QUADS, null)
                     );
                     particles.buildLayer(layer, stagedVertexBuffer.getVertexBuilder(draw));
                     textures.put(layer, context.textureManager().getTexture(layer.textureAtlasLocation()));
                     stagedVertexBuffer.requestIndexCount(draw);
                  }
               }
            }
         }

         boolean translucent = ((QuadParticleFeatureRenderer.Submit)submits.getFirst()).translucent();
         this.groups.add(new QuadParticleFeatureRenderer.PreparedGroup(drawByLayer, textures, translucent));
      }
   }

   @Override
   public void finishPrepare(final FeatureFrameContext context) {
      this.dynamicTransforms = RenderSystem.getDynamicUniforms().writeTransform(RenderSystem.getModelViewMatrixCopy());
   }

   @Override
   public void executeGroup(
      final FeatureFrameContext context,
      final @Nullable OitStage stage,
      final RenderPass renderPass,
      final int groupIndex,
      final List<QuadParticleFeatureRenderer.Submit> submits,
      final boolean strictlyOrdered
   ) {
      QuadParticleFeatureRenderer.PreparedGroup group = this.groups.get(groupIndex);
      renderPass.pushDebugGroup(() -> "Particles - " + (group.translucent ? "Translucent" : "Solid"));
      RenderSystem.bindDefaultUniforms(renderPass);
      renderPass.setUniform("DynamicTransforms", Objects.requireNonNull(this.dynamicTransforms));
      renderPass.setUniform("Sampler2", context.lightmap(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
      drawLayers(context.stagedVertexBuffer(), group, renderPass, stage);
      renderPass.popDebugGroup();
   }

   private static void drawLayers(
      final StagedVertexBuffer stagedBuffer, final QuadParticleFeatureRenderer.PreparedGroup group, final RenderPass renderPass, final @Nullable OitStage stage
   ) {
      for (Entry<SingleQuadParticle.Layer, StagedVertexBuffer.Draw> entry : group.layers.entrySet()) {
         StagedVertexBuffer.ExecuteInfo executeInfo = stagedBuffer.getExecuteInfo(entry.getValue());
         if (executeInfo != null) {
            RenderPipeline pipeline = entry.getKey().pipelineProvider().apply(stage);
            if (pipeline == null) {
               throw new IllegalStateException("No pipeline for particle layer " + entry.getKey() + " with OIT stage " + stage);
            }

            renderPass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, renderPass.activeSubpass()));
            renderPass.setVertexBuffer(0, executeInfo.vertexBufferSlice());
            renderPass.setIndexBuffer(executeInfo.indexBuffer(), executeInfo.indexType());
            TextureHandle texture = group.textures.get(entry.getKey());
            renderPass.setUniform("Sampler0", texture.textureView(), texture.sampler());
            renderPass.drawIndexed(executeInfo.indexCount(), 1, executeInfo.firstIndex(), executeInfo.baseVertex(), 0);
         }
      }
   }

   @Override
   public void finishExecute(final FeatureFrameContext context) {
      this.groups.clear();
      this.dynamicTransforms = null;
   }

   private record PreparedGroup(
      Map<SingleQuadParticle.Layer, StagedVertexBuffer.Draw> layers, Map<SingleQuadParticle.Layer, TextureHandle> textures, boolean translucent
   ) {
   }

   public record Submit(QuadParticleRenderState particles, boolean translucent) implements SubmitNode {
      @Override
      public FeatureRendererType<QuadParticleFeatureRenderer.Submit> featureType() {
         return QuadParticleFeatureRenderer.TYPE;
      }
   }
}

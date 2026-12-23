package com.mojang.blaze3d.pipeline;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import com.mojang.jtracy.TracyClient;
import com.mojang.jtracy.Zone;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.SpvModule;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.util.UncheckedAutoCloseable;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import it.unimi.dsi.fastutil.objects.ReferenceList;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.regex.Pattern;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

public class PipelineBuilder implements UncheckedAutoCloseable {
   private static final Logger LOGGER = LogUtils.getLogger();
   private final GpuDevice device;

   public PipelineBuilder(final GpuDevice device) {
      this.device = device;
   }

   @Override
   public void close() {
   }

   private static boolean shaderUsesName(final String name, final List<String> shaderTexts) {
      Pattern pattern = Pattern.compile("\\b" + Pattern.quote(name) + "\\b");
      for (String text : shaderTexts) {
         if (pattern.matcher(text).find()) {
            return true;
         }
      }
      return false;
   }

   private CompiledRenderPipeline.CreateInfo generateBackendCreateInfo(
      final RenderPipeline pipeline, final RenderPassLayout.Subpass subpass, final ShaderSource shaderSource
   ) {
      EnumMap<ShaderType, SpvModule> shaderSources = new EnumMap<>(ShaderType.class);
      try {
         Map<String, Integer> vertexInputs = new LinkedHashMap<>();
         Map<String, Integer> inputAttachments = new LinkedHashMap<>();
         List<String> shaderTexts = new ArrayList<>();

         for (Entry<ShaderType, Identifier> shader : pipeline.getShaders().entrySet()) {
            String source = loadShaderSource(shader.getValue(), shader.getKey(), shaderSource);
            if (source == null) {
               LOGGER.error("Couldn't find source for {} shader ({})", shader.getKey(), shader.getValue());
               shaderSources.values().forEach(UncheckedAutoCloseable::safeClose);
               return null;
            }
            String shaderName = shader.getValue().toString();
            EaglerShaderPreprocessor.Result result = EaglerShaderPreprocessor.process(
               shaderName, source, shaderSource, pipeline.getShaderDefines(), this.device.getDeviceInfo(), shader.getKey()
            );
            if (shader.getKey() == ShaderType.VERTEX) {
               vertexInputs.putAll(result.vertexInputs());
            }
            inputAttachments.putAll(result.inputAttachments());
            shaderTexts.add(result.source());
            shaderSources.put(shader.getKey(), new EaglerGlslModule(shaderName, result.source(), shader.getKey(), "main"));
         }

         List<CompiledRenderPipeline.CreateInfo.VertexBuffer> vertexBuffers = new ReferenceArrayList<>();
         List<CompiledRenderPipeline.CreateInfo.AttribBinding> attribBindings = new ReferenceArrayList<>();
         List<VertexFormat> vertexBindings = pipeline.getVertexFormatBindings();
         String previousElementName = null;
         int previousElementLocation = 0;
         int nextFallbackLocation = 0;

         for (int i = 0; i < vertexBindings.size(); i++) {
            VertexFormat vertexBinding = vertexBindings.get(i);
            if (vertexBinding != null) {
               vertexBuffers.add(new CompiledRenderPipeline.CreateInfo.VertexBuffer(i, vertexBinding.getVertexSize(), vertexBinding.getStepRate()));
               for (VertexFormatElement element : vertexBinding.getElements()) {
                  int attribLocation;
                  if (element.name().equals(previousElementName)) {
                     attribLocation = previousElementLocation + 1;
                  } else {
                     Integer mapped = vertexInputs.get(element.name());
                     attribLocation = mapped != null ? mapped : nextFallbackLocation;
                  }
                  nextFallbackLocation = Math.max(nextFallbackLocation, attribLocation + 1);
                  attribBindings.add(new CompiledRenderPipeline.CreateInfo.AttribBinding(i, attribLocation, element.offset(), element.format()));
                  previousElementName = element.name();
                  previousElementLocation = attribLocation;
               }
            }
         }

         List<BindGroupLayout.UniformDescription> pipelineUniforms = BindGroupLayout.flattenUniforms(pipeline.getBindGroupLayouts());
         ReferenceList<CompiledRenderPipeline.CreateInfo.Uniform> uniforms = new ReferenceArrayList<>();
         int binding = 0;
         for (BindGroupLayout.UniformDescription pipelineUniform : pipelineUniforms) {
            if (!shaderUsesName(pipelineUniform.name(), shaderTexts)) {
               continue;
            }
            int inputAttachmentIndex = pipelineUniform.type() == UniformType.INPUT_ATTACHMENT
               ? inputAttachments.getOrDefault(pipelineUniform.name(), 0) : 0;
            uniforms.add(new CompiledRenderPipeline.CreateInfo.Uniform(
               pipelineUniform.name(), inputAttachmentIndex, binding++, pipelineUniform.type(), pipelineUniform.gpuFormat()
            ));
         }

         return new CompiledRenderPipeline.CreateInfo(
            pipeline.getLocation().toString(),
            List.copyOf(shaderSources.values()),
            List.copyOf(vertexBuffers),
            List.copyOf(attribBindings),
            List.copyOf(uniforms),
            pipeline.pushConstantSize(),
            pipeline.getDepthStencilState(),
            pipeline.getPolygonMode(),
            pipeline.isCull(),
            pipeline.getColorTargetStates(),
            pipeline.getPrimitiveTopology(),
            subpass
         );
      } catch (RuntimeException e) {
         LOGGER.error("Couldn't compile pipeline ({}): ", pipeline.getLocation(), e);
         shaderSources.values().forEach(UncheckedAutoCloseable::safeClose);
         return null;
      }
   }

   public CompletableFuture<CompiledRenderPipeline.Pending> compilePipeline(
      final RenderPipeline pipeline, final RenderPassLayout.Subpass subpass, final ShaderSource shaderSource, final Executor executor
   ) {
      return CompletableFuture.supplyAsync(() -> this.compilePipeline(pipeline, subpass, shaderSource), executor);
   }

   public CompiledRenderPipeline.Pending compilePipeline(final RenderPipeline pipeline, final RenderPassLayout.Subpass subpass, final ShaderSource shaderSource) {
      Zone tracyZone = TracyClient.beginZone("Frontend Compile and reflection", false);
      CompiledRenderPipeline.CreateInfo createInfo;
      try {
         tracyZone.addText(pipeline.getLocation().toString());
         createInfo = this.generateBackendCreateInfo(pipeline, subpass, shaderSource);
      } catch (Throwable t) {
         if (tracyZone != null) {
            try {
               tracyZone.close();
            } catch (Throwable t2) {
               t.addSuppressed(t2);
            }
         }
         throw t;
      }
      if (tracyZone != null) {
         tracyZone.close();
      }
      if (createInfo == null) {
         return CompiledRenderPipeline.Pending.NULL;
      }
      CompiledRenderPipeline.Pending pendingPipeline = this.device.compilePipeline(createInfo);
      createInfo.shaders().forEach(UncheckedAutoCloseable::safeClose);
      return pendingPipeline;
   }

   private static @Nullable String loadShaderSource(final Identifier id, final ShaderType type, final ShaderSource shaderSource) {
      String source = shaderSource.getShader(id, type);
      if (source == null) {
         LOGGER.error("Couldn't find source for {} shader ({})", type, id);
         return null;
      } else {
         return source;
      }
   }
}

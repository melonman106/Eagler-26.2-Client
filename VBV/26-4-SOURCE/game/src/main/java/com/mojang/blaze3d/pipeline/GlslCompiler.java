package com.mojang.blaze3d.pipeline;

import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.util.ShaderCompileException;
import com.mojang.renderpearl.util.UncheckedAutoCloseable;
import java.nio.ByteBuffer;
import net.minecraft.client.renderer.ShaderDefines;

public class GlslCompiler implements UncheckedAutoCloseable {
   public GlslCompiler() {
   }

   @Override
   public void close() {
   }

   public ByteBuffer compileToSpv(
      final String name,
      final String source,
      final ShaderType type,
      final ShaderDefines shaderDefines,
      final ShaderSource shaderSource,
      final DeviceInfo deviceInfo
   ) throws ShaderCompileException {
      throw new ShaderCompileException("Native shaderc SPIR-V compilation is unavailable in the browser build");
   }
}

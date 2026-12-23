package com.mojang.blaze3d.pipeline;

import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.SpvModule;
import com.mojang.renderpearl.util.ShaderCompileException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Browser shader-module bridge: carries preprocessed GLSL source instead of SPIR-V bytes.
 * The WebGL2 backend recognizes this class and compiles the GLSL directly.
 */
public final class EaglerGlslModule implements SpvModule {
   private final String name;
   private final String source;
   private final ShaderType type;
   private final String entryPoint;

   public EaglerGlslModule(final String name, final String source, final ShaderType type, final String entryPoint) {
      this.name = name;
      this.source = source;
      this.type = type;
      this.entryPoint = entryPoint;
   }

   public String source() {
      return this.source;
   }

   @Override
   public String name() {
      return this.name;
   }

   @Override
   public ByteBuffer spv() {
      return ByteBuffer.wrap(this.source.getBytes(StandardCharsets.UTF_8));
   }

   @Override
   public ShaderType type() {
      return this.type;
   }

   @Override
   public String entryPoint() {
      return this.entryPoint;
   }

   @Override
   public Reflection reflect() throws ShaderCompileException {
      throw new ShaderCompileException("No SPIR-V reflection available for Eagler GLSL module " + this.name);
   }

   @Override
   public Reflection getReflectionInfoIfAvailable() {
      return null;
   }

   @Override
   public void close() {
   }
}

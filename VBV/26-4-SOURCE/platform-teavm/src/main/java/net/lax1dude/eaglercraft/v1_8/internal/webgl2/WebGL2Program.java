/*
 * Copyright (c) 2026 lax1dude / Eagler 26.2. All Rights Reserved.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
 * WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE DISCLAIMED.
 * IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT,
 * INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES.
 */

package net.lax1dude.eaglercraft.v1_8.internal.webgl2;

import java.util.Arrays;

import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;

import org.teavm.jso.JSBody;
import org.teavm.jso.webgl.WebGLProgram;
import org.teavm.jso.webgl.WebGLShader;
import org.teavm.jso.webgl.WebGLUniformLocation;

/**
 * WebGL2 shader program: compile + link + uniform binding setup.
 */
public class WebGL2Program implements AutoCloseable {

	public static final WebGL2Program INVALID_PROGRAM = new WebGL2Program(null, null, "invalid");

	private final WebGL2RenderingContextExt gl;
	private final WebGLProgram programId;
	private final String debugLabel;
	/** Uniforms indexed by binding, plus a compact list of bound indices for iteration. */
	private WebGL2Uniform[] uniformsByBinding = new WebGL2Uniform[0];
	private boolean[] bindingListed = new boolean[0];
	private int[] uniformBindings = new int[0];
	private int uniformBindingCount;
	private boolean samplerUnitsConfigured;

	private WebGL2Program(final WebGL2RenderingContextExt gl, final WebGLProgram programId, final String debugLabel) {
		this.gl = gl;
		this.programId = programId;
		this.debugLabel = debugLabel;
	}

	public WebGLProgram getProgramId() {
		return this.programId;
	}

	public String getDebugLabel() {
		return this.debugLabel;
	}

	public int uniformBindingCount() {
		return this.uniformBindingCount;
	}

	public int uniformBindingAt(final int i) {
		return this.uniformBindings[i];
	}

	public WebGL2Uniform uniformAt(final int binding) {
		return binding >= 0 && binding < this.uniformsByBinding.length ? this.uniformsByBinding[binding] : null;
	}

	private void putUniform(final int binding, final WebGL2Uniform uniform) {
		if (binding < 0) {
			return;
		}
		if (binding >= this.uniformsByBinding.length) {
			int length = Math.max(binding + 1, Math.max(8, this.uniformsByBinding.length * 2));
			this.uniformsByBinding = Arrays.copyOf(this.uniformsByBinding, length);
			this.bindingListed = Arrays.copyOf(this.bindingListed, length);
		}
		if (!this.bindingListed[binding]) {
			this.bindingListed[binding] = true;
			if (this.uniformBindingCount == this.uniformBindings.length) {
				this.uniformBindings = Arrays.copyOf(this.uniformBindings, Math.max(8, this.uniformBindings.length * 2));
			}
			this.uniformBindings[this.uniformBindingCount++] = binding;
		}
		this.uniformsByBinding[binding] = uniform;
	}

	/**
	 * Assign each sampler uniform its fixed texture unit once, while the program is
	 * bound. Sampler uniforms are program state, so they persist across program
	 * switches and must not be re-sent on every draw.
	 */
	public void configureSamplerUnits() {
		if (this.samplerUnitsConfigured) {
			return;
		}
		this.samplerUnitsConfigured = true;
		for (int i = 0; i < this.uniformBindingCount; ++i) {
			WebGL2Uniform uniform = this.uniformsByBinding[this.uniformBindings[i]];
			if (uniform == null || uniform.type() == UniformType.UNIFORM_BUFFER || uniform.location() == null) {
				continue;
			}
			// Sampler-backed uniforms (image samplers, input attachments, emulated
			// texel buffers) read their texture unit from this integer value.
			this.gl.uniform1i(uniform.location(), uniform.index());
		}
	}

	@Override
	public String toString() {
		return this.debugLabel;
	}

	/**
	 * Compile one shader stage: the game's EaglerShaderPreprocessor output is
	 * expected already; this routine runs the 330->300es translation, uploads and
	 * compiles. Returns INVALID_SHADER on failure (never null).
	 */
	public static WebGL2ShaderModule compileShaderModule(final WebGL2RenderingContextExt gl, final String preprocessedSource, final String id,
			final ShaderType type) {
		String esSource;
		try {
			esSource = WebGL2ShaderTranslator.translate(preprocessedSource, type);
		} catch (IllegalArgumentException ex) {
			recordShaderCompile(id, false, ex.getMessage());
			System.err.println("eagler-webgl2: rejected incompatible " + type.getName() + " shader (" + id + "): "
					+ ex.getMessage());
			return WebGL2ShaderModule.INVALID_SHADER;
		}
		WebGLShader shaderId = gl.createShader(WebGL2Const.toGl(type));
		gl.shaderSource(shaderId, esSource);
		gl.compileShader(shaderId);
		if (!gl.getShaderParameterb(shaderId, WebGL2Const.GL_COMPILE_STATUS)) {
			String logInfo = gl.getShaderInfoLog(shaderId);
			gl.deleteShader(shaderId);
			recordShaderCompile(id, false, logInfo);
			System.err.println("eagler-webgl2: couldn't compile " + type.getName() + " shader (" + id + "): "
					+ (logInfo == null ? "" : logInfo.trim()));
			return WebGL2ShaderModule.INVALID_SHADER;
		}
		recordShaderCompile(id, true, null);
		return new WebGL2ShaderModule(gl, shaderId, id, type);
	}

	@JSBody(params = { "id", "ok", "message" }, script = "try {"
			+ " var s = globalThis.__eaglerShaderPack || (globalThis.__eaglerShaderPack = {"
			+ " backend:'WebGL2 GLSL ES 3.00', api:1, compiled:0, failed:0, lastError:null});"
			+ " if(ok) s.compiled++; else { s.failed++; s.lastError = { shader:id, message:message || '' }; }"
			+ "} catch(e) {}")
	private static native void recordShaderCompile(String id, boolean ok, String message);

	public static WebGL2Program link(final WebGL2RenderingContextExt gl, final WebGL2ShaderModule vertexShader,
			final WebGL2ShaderModule fragmentShader, final String debugLabel) {
		WebGLProgram programId = gl.createProgram();
		if (programId == null) {
			throw new WebGL2ShaderException("Could not create shader program");
		}
		gl.attachShader(programId, vertexShader.getShader());
		gl.attachShader(programId, fragmentShader.getShader());
		gl.linkProgram(programId);
		boolean linkStatus = gl.getProgramParameterb(programId, WebGL2Const.GL_LINK_STATUS);
		String linkMessage = gl.getProgramInfoLog(programId);
		if (linkStatus && (linkMessage == null || !linkMessage.contains("Failed for unknown reason"))) {
			return new WebGL2Program(gl, programId, debugLabel);
		} else {
			gl.deleteProgram(programId);
			throw new WebGL2ShaderException("Error linking program " + debugLabel + ": " + linkMessage);
		}
	}

	/** Bind UBO blocks and sampler/texel/input-attachment uniforms from CreateInfo. */
	public void setupUniforms(final java.util.List<CompiledRenderPipeline.CreateInfo.Uniform> uniforms) {
		int nextUboBinding = 0;
		int nextSamplerIndex = 0;
		for (CompiledRenderPipeline.CreateInfo.Uniform uniform : uniforms) {
			String uniformName = uniform.name();
			int binding = uniform.binding();
			switch (uniform.type()) {
				case UNIFORM_BUFFER -> {
					int index = this.gl.getUniformBlockIndex(this.programId, uniformName);
					if ((index & 0xFFFFFFFFL) != 0xFFFFFFFFL) {
						int uboBinding = nextUboBinding++;
						this.gl.uniformBlockBinding(this.programId, index, uboBinding);
						int dataSize = this.gl.getActiveUniformBlockParameteri(this.programId, index,
								WebGL2Const.GL_UNIFORM_BLOCK_DATA_SIZE);
						this.putUniform(binding,
								new WebGL2Uniform(binding, UniformType.UNIFORM_BUFFER, null, uboBinding, dataSize, null));
					}
				}
				case COMBINED_IMAGE_SAMPLER, INPUT_ATTACHMENT, TEXEL_BUFFER -> {
					WebGLUniformLocation location = this.gl.getUniformLocation(this.programId, uniformName);
					if (location != null) {
						int samplerIndex = nextSamplerIndex++;
						this.putUniform(binding,
								new WebGL2Uniform(binding, uniform.type(), location, samplerIndex, 0, uniform.gpuFormat()));
					}
				}
			}
		}
	}

	@Override
	public void close() {
		if (this.programId != null && this.gl != null) {
			this.gl.deleteProgram(this.programId);
		}
	}
}

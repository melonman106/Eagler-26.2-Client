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

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.GpuOutOfMemoryException;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.device.GpuDebugOptions;
import com.mojang.blaze3d.pipeline.EaglerGlslModule;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.SpvModule;
import com.mojang.renderpearl.backend.api.BackendRenderPipeline;
import com.mojang.renderpearl.backend.api.CommandEncoderBackend;
import com.mojang.renderpearl.api.device.DeviceFeatures;
import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.device.DeviceLimits;
import com.mojang.renderpearl.api.device.DeviceType;
import com.mojang.renderpearl.backend.api.GpuDeviceBackend;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import com.mojang.renderpearl.backend.api.GpuSurfaceBackend;
import com.mojang.renderpearl.api.device.HintsAndWorkarounds;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;

import org.teavm.jso.webgl.WebGLTexture;

/**
 * Phase 3.3a WebGL2 implementation of com.mojang.renderpearl.backend.api.GpuDeviceBackend
 * — ported from com.mojang.blaze3d.opengl.GlDevice. Constructed directly with a
 * live {@link WebGL2RenderingContextExt} (the game-side selection seam +
 * GpuBackend factory is Phase 3.3b). Key GL→WebGL2 changes per the recon:
 *  - DeviceFeatures are ALL false, isZZeroToOne=false (no glClipControl), and
 *    persistentMapping=false so the command encoder picks the Fallback transient
 *    path;
 *  - textures are per-mip glTexImage2D over TEXTURE_2D / TEXTURE_CUBE_MAP only;
 *  - the DirectStateAccess / FrameBufferCache / KHR_debug label layers collapse
 *    away (WebGL2 has no DSA; the encoder binds FBOs directly);
 *  - the command encoder is created lazily so a Device-only self-test does not
 *    drag the encoder/render-pass/transient graph (and its LWJGL/Vk signature
 *    references) into TeaVM reachability.
 */
public class WebGL2Device implements GpuDeviceBackend {

	private final WebGL2RenderingContextExt gl;
	private final DeviceInfo deviceInfo;
	private final boolean anisotropySupported;
	private final WebGL2VertexArray vertexArrayCache;

	private WebGL2CommandEncoder encoder;

	public WebGL2Device(final WebGL2RenderingContextExt gl, final GpuDebugOptions debugOptions) {
		this.gl = gl;
		this.vertexArrayCache = new WebGL2VertexArray(gl);

		Set<String> enabledExtensions = new HashSet<>();
		int maxAnisotropy = 1;
		boolean aniso = false;
		if (gl.getExtension("EXT_texture_filter_anisotropic") != null) {
			aniso = true;
			enabledExtensions.add("EXT_texture_filter_anisotropic");
			maxAnisotropy = (int) gl.getParameterf(34047); // MAX_TEXTURE_MAX_ANISOTROPY_EXT
			if (maxAnisotropy < 1) {
				maxAnisotropy = 1;
			}
		}
		this.anisotropySupported = aniso;
		if (gl.getExtension("EXT_color_buffer_float") != null) {
			enabledExtensions.add("EXT_color_buffer_float");
		}

		String renderer = safeStr(gl.getParameterString(WebGL2Const.GL_RENDERER), "WebGL 2.0");
		String vendor = safeStr(gl.getParameterString(WebGL2Const.GL_VENDOR), "unknown");
		String version = safeStr(gl.getParameterString(WebGL2Const.GL_VERSION), "WebGL 2.0");

		int maxTextureSize = gl.getParameteri(WebGL2Const.GL_MAX_TEXTURE_SIZE);
		int maxColorAttachments = gl.getParameteri(WebGL2Const.GL_MAX_COLOR_ATTACHMENTS);
		int uboAlign = gl.getParameteri(WebGL2Const.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT);
		if (uboAlign <= 0) {
			uboAlign = 256;
		}

		DeviceLimits limits = new DeviceLimits(maxAnisotropy, uboAlign, maxTextureSize, Long.MAX_VALUE, 0, 0, 16 * 1024 * 1024);
		// ALL device features false (recon §3): no multiDraw*, no drawIndirect, no
		// baseInstance (nonZeroFirstInstance), no persistent mapping.
		DeviceFeatures features = new DeviceFeatures(false, false, false, false, false, false, false, false, false);
		this.deviceInfo = new DeviceInfo(renderer, vendor, version, /* isZZeroToOne */ false, "WebGL2", 0.0F, limits, features,
				Collections.unmodifiableSet(enabledExtensions), new HintsAndWorkarounds(false, false, false, false), DeviceType.OTHER);
	}

	private static String safeStr(final String s, final String fallback) {
		return s == null ? fallback : s;
	}

	public WebGL2RenderingContextExt gl() {
		return this.gl;
	}

	public WebGL2VertexArray vertexArrayCache() {
		return this.vertexArrayCache;
	}

	private void invalidateEncoderState() {
		if (this.encoder != null) {
			this.encoder.invalidateStateCache();
		}
	}

	@Override
	public GpuSurfaceBackend createSurface(final long windowHandle, final BooleanSupplier isIconified, final boolean dxgi) {
		return new WebGL2Surface(this.gl);
	}

	@Override
	public CommandEncoderBackend createCommandEncoder() {
		if (this.encoder == null) {
			this.encoder = new WebGL2CommandEncoder(this);
		}
		return this.encoder;
	}

	@Override
	public GpuSampler createSampler(final AddressMode addressModeU, final AddressMode addressModeV, final FilterMode minFilter,
			final FilterMode magFilter, final int maxAnisotropy, final OptionalDouble maxLod) {
		return new WebGL2Sampler(this.gl, addressModeU, addressModeV, minFilter, magFilter, maxAnisotropy, maxLod, this.anisotropySupported);
	}

	public GpuTexture createTexture(final Supplier<String> label, final @GpuTexture.Usage int usage, final GpuFormat format, final int width,
			final int height, final int depthOrLayers, final int mipLevels) {
		return this.createTexture(label != null ? label.get() : null, usage, format, width, height, depthOrLayers, mipLevels);
	}

	@Override
	public GpuTexture createTexture(String label, final @GpuTexture.Usage int usage, final GpuFormat format, final int width, final int height,
			final int depthOrLayers, final int mipLevels) {
		this.invalidateEncoderState();
		boolean isCubemap = (usage & 16) != 0;
		WebGLTexture id = this.gl.createTexture();
		if (id == null) {
			throw new GpuOutOfMemoryException("Could not create texture object of " + width + "x" + height);
		}
		try {
		if (label == null) {
			label = "webgl2-tex";
		}
		int target = isCubemap ? WebGL2Const.GL_TEXTURE_CUBE_MAP : WebGL2Const.GL_TEXTURE_2D;
		this.gl.bindTexture(target, id);
		this.gl.texParameteri(target, WebGL2Const.GL_TEXTURE_MAX_LEVEL, mipLevels - 1);
		this.gl.texParameteri(target, WebGL2Const.GL_TEXTURE_BASE_LEVEL, 0);
		if (format.hasDepthAspect()) {
			this.gl.texParameteri(target, WebGL2Const.GL_TEXTURE_COMPARE_MODE, 0);
		}

		int glInternalID = WebGL2Const.toGlInternalId(format);
		int glExternalID = WebGL2Const.toGlExternalId(format);
		int glType = WebGL2Const.toGlType(format);
		if (glInternalID == 0 || glExternalID == 0 || glType == 0) {
			throw new IllegalArgumentException(format + " format cannot be used to create textures");
		}

		// Eagler: WebGL getError() returns the FIRST error since the previous getError() call,
		// so an unrelated error left by an earlier draw/UBO/upload (e.g. the sampler/format-
		// mismatch warnings) would be MISATTRIBUTED to this texImage2D and crash the game (the
		// intermittent vignette 1282). Drain any stale error here so the check after texImage2D
		// reflects ONLY this texture's real errors.
		for (int drain = 0; drain < 64 && this.gl.getError() != WebGL2Const.GL_NO_ERROR; drain++) {
		}

		if (isCubemap) {
			for (int cubeTarget : WebGL2Const.CUBEMAP_TARGETS) {
				for (int i = 0; i < mipLevels; i++) {
					this.gl.texImage2D(cubeTarget, i, glInternalID, width >> i, height >> i, 0, glExternalID, glType,
							(org.teavm.jso.typedarrays.ArrayBufferView) null);
				}
			}
		} else {
			for (int i = 0; i < mipLevels; i++) {
				this.gl.texImage2D(target, i, glInternalID, width >> i, height >> i, 0, glExternalID, glType,
						(org.teavm.jso.typedarrays.ArrayBufferView) null);
			}
		}

		int error = this.gl.getError();
		if (error == WebGL2Const.GL_OUT_OF_MEMORY) {
			throw new GpuOutOfMemoryException("Could not allocate texture of " + width + "x" + height + " for " + label);
		}
		if (error != WebGL2Const.GL_NO_ERROR) {
			// getError() returns the FIRST error since the last check, so this may be a
			// stale error left by an earlier draw/upload rather than this texImage2D
			// (that is exactly how a UBO-bind 1282 got misattributed to a texture). Name
			// the format/dims so the real cause is at least narrowable from the report.
			throw new IllegalStateException("WebGL error " + error + " creating texture '" + label + "' ("
					+ format + " " + width + "x" + height + " mips=" + mipLevels + " internal=" + glInternalID
					+ " external=" + glExternalID + " type=" + glType + "); note: may be a stale error from a"
					+ " prior GL call (glGetError is deferred).");
		}
		return new WebGL2Texture(this.gl, usage, label, format, width, height, depthOrLayers, mipLevels, id);
		} catch (RuntimeException | Error exception) {
			try {
				this.gl.deleteTexture(id);
			} catch (RuntimeException | Error cleanupException) {
				exception.addSuppressed(cleanupException);
			}

			throw exception;
		} finally {
			this.invalidateEncoderState();
		}
	}

	@Override
	public GpuTextureView createTextureView(final GpuTexture texture, final int baseMipLevel, final int mipLevels) {
		return new WebGL2TextureView((WebGL2Texture) texture, baseMipLevel, mipLevels);
	}

	@Override
	public GpuBuffer createBuffer(final Supplier<String> label, final @GpuBuffer.Usage int usage, final long size) {
		return new WebGL2Buffer(this.gl, usage, size, null);
	}

	@Override
	public GpuBuffer createBuffer(final Supplier<String> label, final @GpuBuffer.Usage int usage, final ByteBuffer data) {
		return new WebGL2Buffer(this.gl, usage, data.remaining(), data);
	}

	@Override
	public List<String> getLastDebugMessages() {
		return Collections.emptyList();
	}

	@Override
	public boolean isDebuggingEnabled() {
		return false;
	}

	@Override
	public BackendRenderPipeline.Pending compilePipeline(final CompiledRenderPipeline.CreateInfo createInfo) {
		WebGL2ShaderModule vsh = null;
		WebGL2ShaderModule fsh = null;
		for (SpvModule module : createInfo.shaders()) {
			if (!(module instanceof EaglerGlslModule glsl)) {
				continue;
			}
			WebGL2ShaderModule compiled = WebGL2Program.compileShaderModule(this.gl, glsl.source(), glsl.name(), glsl.type());
			if (compiled == WebGL2ShaderModule.INVALID_SHADER) {
				if (vsh != null) vsh.close();
				if (fsh != null) fsh.close();
				return BackendRenderPipeline.Pending.NULL;
			}
			if (glsl.type() == ShaderType.VERTEX) {
				vsh = compiled;
			} else {
				fsh = compiled;
			}
		}
		if (vsh == null || fsh == null) {
			if (vsh != null) vsh.close();
			if (fsh != null) fsh.close();
			return BackendRenderPipeline.Pending.NULL;
		}
		final WebGL2ShaderModule vertexShader = vsh;
		final WebGL2ShaderModule fragmentShader = fsh;
		return () -> {
			try {
				WebGL2Program program = WebGL2Program.link(this.gl, vertexShader, fragmentShader, createInfo.name());
				program.setupUniforms(createInfo.uniforms());
				return new WebGL2RenderPipeline(createInfo, program);
			} catch (WebGL2ShaderException | IllegalArgumentException e) {
				System.err.println("eagler-webgl2: couldn't compile pipeline " + createInfo.name() + ": " + e.getMessage());
				return null;
			} finally {
				vertexShader.close();
				fragmentShader.close();
			}
		};
	}

	public void clearPipelineCache() {
		this.invalidateEncoderState();
	}

	@Override
	public void close() {
		this.invalidateEncoderState();
		this.clearPipelineCache();
		if (this.encoder != null) {
			this.encoder.close();
		}
	}

	@Override
	public GpuQueryPool createTimestampQueryPool(final int size) {
		return new WebGL2QueryPool(size);
	}

	@Override
	public long getTimestampCalibrationOffset() {
		return 0L; // timestamp queries unsupported on WebGL2
	}

	@Override
	public DeviceInfo getDeviceInfo() {
		return this.deviceInfo;
	}

}

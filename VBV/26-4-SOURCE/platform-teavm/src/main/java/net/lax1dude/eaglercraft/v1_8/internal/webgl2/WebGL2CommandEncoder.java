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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.GpuFence;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.backend.api.CommandEncoderBackend;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import com.mojang.renderpearl.backend.api.RenderPassBackend;
import com.mojang.renderpearl.api.commands.RenderPassDescriptor;
import com.mojang.renderpearl.util.ScissorState;
import com.mojang.renderpearl.api.buffers.TransientMemory;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.util.TextureViewAndSampler;

import org.joml.Vector4fc;
import org.teavm.jso.typedarrays.Int8Array;
import org.teavm.jso.typedarrays.Uint8Array;
import org.teavm.jso.webgl.WebGLFramebuffer;
import org.teavm.jso.webgl.WebGLProgram;
import org.teavm.jso.webgl.WebGLSampler;
import org.teavm.jso.webgl.WebGLShader;
import org.teavm.jso.webgl.WebGLTexture;
import org.teavm.jso.webgl.WebGLUniformLocation;
import org.teavm.jso.webgl.WebGLVertexArrayObject;

/**
 * Phase 3.3a WebGL2 CommandEncoderBackend — the bulk of the backend, ported from
 * com.mojang.blaze3d.opengl.GlCommandEncoder. Structural changes vs GL (recon):
 *  - submit() is NON-BLOCKING (recon §5): GlCommandEncoder.submit() blocks on the
 *    2-frames-ago fence via clientWaitSync(MAX), which would freeze the browser.
 *    Browser/compositor submission already provides back-pressure at the rAF
 *    boundary, so per-frame pacing fences are unnecessary here.
 *  - DirectStateAccess/FrameBufferCache collapse into two scratch FBOs bound
 *    directly (no DSA on WebGL2).
 *  - Indexed baseVertex is folded into vertex-attribute offsets (WebGL2VertexArray).
 *  - glDrawBuffer(single) → drawBuffers([...]) (recon §3).
 *  - glPolygonMode / wireframe: no-op. multiDraw and indirect: UnsupportedOperation.
 */
public class WebGL2CommandEncoder implements CommandEncoderBackend, AutoCloseable {

	private final WebGL2Device device;
	private final WebGL2RenderingContextExt gl;
	private WebGL2TransientMemory transientMemory;
	private final WebGLFramebuffer readFbo;
	private final WebGLFramebuffer drawFbo;

	private CompiledRenderPipeline.CreateInfo lastPipeline;
	private WebGL2Program lastProgram;
	private WebGL2VertexArray.Entry lastVertexArray;
	private WebGL2VertexArray.Entry cachedElementVao;
	private org.teavm.jso.webgl.WebGLBuffer cachedElementBuffer;
	private int bindingEpoch;
	private int uniformPassEpoch = -1;
	private WebGL2RenderPass lastUniformPass;
	private int lastDrawBufferCount = -1;
	private final WebGL2StateCache stateCache;
	/** Per-value cache of fixed-function pipeline state (unknown = -1). */
	private int cachedDepthTest = -1;
	private int cachedDepthFunc = -1;
	private int cachedDepthMask = -1;
	private int cachedCullFace = -1;
	private int cachedBlend = -1;
	private int cachedBlendSrcColor = -1;
	private int cachedBlendDstColor = -1;
	private int cachedBlendSrcAlpha = -1;
	private int cachedBlendDstAlpha = -1;
	private int cachedBlendEqColor = -1;
	private int cachedBlendEqAlpha = -1;
	private int cachedColorMask = -1;
	private int cachedPolygonOffset = -1;
	private float cachedPolygonFactor;
	private float cachedPolygonUnits;

	protected WebGL2CommandEncoder(final WebGL2Device device) {
		this.device = device;
		this.gl = device.gl();
		this.readFbo = this.gl.createFramebuffer();
		this.drawFbo = this.gl.createFramebuffer();
		this.stateCache = new WebGL2StateCache();
	}

	/** Forget bindings changed outside trySetup(), while retaining program/VAO state. */
	private void invalidateBindingStateCache() {
		this.stateCache.invalidate();
		this.lastDrawBufferCount = -1;
		++this.bindingEpoch;
	}

	/** Direct GL work that changes fixed pipeline state, but not program or VAO state. */
	private void invalidatePipelineState() {
		this.invalidateBindingStateCache();
		this.lastPipeline = null;
		this.cachedDepthTest = -1;
		this.cachedDepthFunc = -1;
		this.cachedDepthMask = -1;
		this.cachedCullFace = -1;
		this.cachedBlend = -1;
		this.cachedBlendSrcColor = -1;
		this.cachedBlendDstColor = -1;
		this.cachedBlendSrcAlpha = -1;
		this.cachedBlendDstAlpha = -1;
		this.cachedBlendEqColor = -1;
		this.cachedBlendEqAlpha = -1;
		this.cachedColorMask = -1;
		this.cachedPolygonOffset = -1;
	}

	/**
	 * Direct GL work that can alter the currently bound program or VAO. Forget all
	 * tracked state before the next draw rather than eliding a required bind.
	 */
	void invalidateStateCache() {
		this.invalidatePipelineState();
		this.lastProgram = null;
		this.lastVertexArray = null;
		this.cachedElementVao = null;
		this.cachedElementBuffer = null;
	}

	WebGL2Device device() {
		return this.device;
	}

	WebGL2RenderingContextExt gl() {
		return this.gl;
	}

	private static Int8Array asInt8(final ByteBuffer data) {
		return Int8Array.fromJavaBuffer(data);
	}

	/**
	 * WebGL2 requires the pixel view for an UNSIGNED_BYTE (5121) tex(Sub)Image2D
	 * upload to be a Uint8Array/Uint8ClampedArray; a signed Int8Array is rejected
	 * with INVALID_OPERATION (1282). Reinterpret the same bytes as unsigned (a
	 * zero-copy view over the identical ArrayBuffer range), mirroring
	 * TeaVMUtils.unwrapUnsignedByteArray.
	 */
	private static Uint8Array asUint8(final ByteBuffer data) {
		Int8Array i8 = Int8Array.fromJavaBuffer(data);
		return Uint8Array.create(i8.getBuffer(), i8.getByteOffset(), i8.getLength());
	}

	/** Phase 3.3b title probe: running draw-call counter (drawFromBuffers). */
	private long drawCallsTotal;

	public long getDrawCallsTotal() {
		return this.drawCallsTotal;
	}

	@Override
	public void submit() {
		// The canvas is submitted asynchronously and WebGL defers deletion of buffers
		// referenced by queued commands. One rAF in WebGL2Surface.present() is the only
		// frame boundary needed; extra submit fences caused multi-frame stalls.
		if (this.transientMemory != null) {
			this.transientMemory.rotate();
		}
	}

	@Override
	public TransientMemory transientMemory() {
		if (this.transientMemory == null) {
			this.transientMemory = new WebGL2TransientMemory(this.gl);
		}
		return this.transientMemory;
	}

	private void bindColorDepthFbo(final WebGLFramebuffer fbo, final int target, final List<WebGL2Texture> colors, final WebGL2Texture depth,
			final int depthMipLevel) {
		this.bindColorDepthFbo(fbo, target, colors, 0, depth, depthMipLevel);
	}

	private void bindColorDepthFbo(final WebGLFramebuffer fbo, final int target, final List<WebGL2Texture> colors, final int colorMipLevel,
			final WebGL2Texture depth, final int depthMipLevel) {
		// A new pass, copy or texture clear owns a new framebuffer state epoch.
		// This also covers clearDepthTexture's temporary NONE draw-buffer list.
		this.lastDrawBufferCount = -1;
		this.gl.bindFramebuffer(target, fbo);
		for (int i = 0; i < colors.size(); i++) {
			WebGL2Texture c = colors.get(i);
			this.gl.framebufferTexture2D(target, WebGL2Const.GL_COLOR_ATTACHMENT0 + i, WebGL2Const.GL_TEXTURE_2D, c == null ? null : c.id, colorMipLevel);
		}
		this.gl.framebufferTexture2D(target, WebGL2Const.GL_DEPTH_ATTACHMENT, WebGL2Const.GL_TEXTURE_2D, depth == null ? null : depth.id, depthMipLevel);
	}

	@Override
	public RenderPassBackend createRenderPass(final RenderPassDescriptor descriptor) {
		// Direct GL setup below (scissor, clears, color/depth masks) changes fixed-function
		// state, so forget the pipeline cache as well as bindings.
		this.invalidatePipelineState();
		List<RenderPassDescriptor.Attachment> attachments = descriptor.attachments();
		List<WebGL2Texture> colorTextures = new ArrayList<>();
		WebGL2Texture depthTex = null;
		int colorMipLevel = 0;
		int depthMipLevel = 0;
		for (RenderPassDescriptor.Attachment a : attachments) {
			if (a == null) {
				colorTextures.add(null);
				continue;
			}
			GpuFormat format = a.textureView().texture().getFormat();
			WebGL2TextureView view = (WebGL2TextureView) a.textureView();
			if (format.hasColorAspect()) {
				colorTextures.add(view.texture());
				if (colorTextures.size() == 1) {
					colorMipLevel = view.baseMipLevel();
				}
			} else if (format.hasDepthAspect() || format.hasStencilAspect()) {
				depthTex = view.texture();
				depthMipLevel = view.baseMipLevel();
			}
		}
		this.bindColorDepthFbo(this.drawFbo, WebGL2Const.GL_FRAMEBUFFER, colorTextures, colorMipLevel, depthTex, depthMipLevel);

		int areaX = descriptor.renderArea().x();
		int areaY = descriptor.renderArea().y();
		int areaW = descriptor.renderArea().width();
		int areaH = descriptor.renderArea().height();
		this.gl.enable(WebGL2Const.GL_SCISSOR_TEST);
		this.gl.scissor(areaX, areaY, areaW, areaH);

		for (RenderPassDescriptor.Attachment a : attachments) {
			if (a == null || a.clearValue() == null) {
				continue;
			}
			GpuFormat format = a.textureView().texture().getFormat();
			if (format.hasColorAspect()) {
				Vector4fc cv = a.clearValue().color();
				this.gl.colorMask(true, true, true, true);
				this.gl.clearColor(cv.x(), cv.y(), cv.z(), cv.w());
				this.gl.clear(WebGL2Const.GL_COLOR_BUFFER_BIT);
			} else if (format.hasDepthAspect()) {
				this.gl.depthMask(true);
				this.gl.clearDepth(a.clearValue().depth());
				this.gl.clear(WebGL2Const.GL_DEPTH_BUFFER_BIT);
			} else if (format.hasStencilAspect()) {
				this.gl.clearStencil(a.clearValue().stencil());
				this.gl.clear(1024 /* STENCIL_BUFFER_BIT */);
			}
		}

		int width = 0;
		int height = 0;
		for (WebGL2Texture texture : colorTextures) {
			if (texture != null) {
				width = texture.getWidth(0);
				height = texture.getHeight(0);
				break;
			}
		}
		if (width == 0 && depthTex != null) {
			width = depthTex.getWidth(0);
			height = depthTex.getHeight(0);
		}
		this.gl.viewport(0, 0, width, height);

		ScissorState scissorState = new ScissorState();
		scissorState.enable(areaX, areaY, areaW, areaH);
		return new WebGL2RenderPass(this, this.device, depthTex != null, colorTextures.size(), scissorState);
	}

	@Override
	public void submitRenderPass() {
		this.lastDrawBufferCount = -1;
		this.lastUniformPass = null;
		this.gl.bindFramebuffer(WebGL2Const.GL_FRAMEBUFFER, null);
	}

	@Override
	public void clearColorTexture(final GpuTexture colorTexture, final Vector4fc clearColor) {
		this.invalidatePipelineState();
		this.bindColorDepthFbo(this.drawFbo, WebGL2Const.GL_FRAMEBUFFER, List.of((WebGL2Texture) colorTexture), null, 0);
		this.gl.clearColor(clearColor.x(), clearColor.y(), clearColor.z(), clearColor.w());
		this.gl.disable(WebGL2Const.GL_SCISSOR_TEST);
		this.gl.colorMask(true, true, true, true);
		this.gl.clear(WebGL2Const.GL_COLOR_BUFFER_BIT);
		this.gl.bindFramebuffer(WebGL2Const.GL_FRAMEBUFFER, null);
	}

	@Override
	public void clearColorAndDepthTextures(final GpuTexture colorTexture, final Vector4fc clearColor, final GpuTexture depthTexture, final double clearDepth) {
		this.invalidatePipelineState();
		this.bindColorDepthFbo(this.drawFbo, WebGL2Const.GL_FRAMEBUFFER, List.of((WebGL2Texture) colorTexture), (WebGL2Texture) depthTexture, 0);
		this.gl.disable(WebGL2Const.GL_SCISSOR_TEST);
		this.gl.clearDepth((float) clearDepth);
		this.gl.clearColor(clearColor.x(), clearColor.y(), clearColor.z(), clearColor.w());
		this.gl.depthMask(true);
		this.gl.colorMask(true, true, true, true);
		this.gl.clear(WebGL2Const.GL_COLOR_BUFFER_BIT | WebGL2Const.GL_DEPTH_BUFFER_BIT);
		this.gl.bindFramebuffer(WebGL2Const.GL_FRAMEBUFFER, null);
	}

	public void clearColorAndDepthTextures(final GpuTexture colorTexture, final Vector4fc clearColor, final GpuTexture depthTexture,
			final double clearDepth, final int regionX, final int regionY, final int regionWidth, final int regionHeight) {
		this.invalidatePipelineState();
		this.bindColorDepthFbo(this.drawFbo, WebGL2Const.GL_FRAMEBUFFER, List.of((WebGL2Texture) colorTexture), (WebGL2Texture) depthTexture, 0);
		this.gl.scissor(regionX, regionY, regionWidth, regionHeight);
		this.gl.enable(WebGL2Const.GL_SCISSOR_TEST);
		this.gl.clearDepth((float) clearDepth);
		this.gl.clearColor(clearColor.x(), clearColor.y(), clearColor.z(), clearColor.w());
		this.gl.depthMask(true);
		this.gl.colorMask(true, true, true, true);
		this.gl.clear(WebGL2Const.GL_COLOR_BUFFER_BIT | WebGL2Const.GL_DEPTH_BUFFER_BIT);
		this.gl.bindFramebuffer(WebGL2Const.GL_FRAMEBUFFER, null);
	}

	@Override
	public void clearDepthTexture(final GpuTexture depthTexture, final double clearDepth) {
		this.invalidatePipelineState();
		this.bindColorDepthFbo(this.drawFbo, WebGL2Const.GL_FRAMEBUFFER, new ArrayList<>(), (WebGL2Texture) depthTexture, 0);
		this.gl.drawBuffers(new int[] { 0 });
		this.gl.clearDepth((float) clearDepth);
		this.gl.depthMask(true);
		this.gl.disable(WebGL2Const.GL_SCISSOR_TEST);
		this.gl.clear(WebGL2Const.GL_DEPTH_BUFFER_BIT);
		this.gl.drawBuffers(new int[] { WebGL2Const.GL_COLOR_ATTACHMENT0 });
		this.gl.bindFramebuffer(WebGL2Const.GL_FRAMEBUFFER, null);
	}

	@Override
	public void clearStencilTexture(final GpuTexture stencilTexture, final byte clearStencil) {
		this.invalidatePipelineState();
		WebGL2Texture tex = (WebGL2Texture) stencilTexture;
		this.lastDrawBufferCount = -1;
		this.gl.bindFramebuffer(WebGL2Const.GL_FRAMEBUFFER, this.drawFbo);
		this.gl.framebufferTexture2D(WebGL2Const.GL_FRAMEBUFFER, 0x821A /* DEPTH_STENCIL_ATTACHMENT */, WebGL2Const.GL_TEXTURE_2D, tex.id, 0);
		this.gl.disable(WebGL2Const.GL_SCISSOR_TEST);
		this.gl.stencilMask(0xFF);
		this.gl.clearStencil(clearStencil & 0xFF);
		this.gl.clear(1024 /* STENCIL_BUFFER_BIT */);
		this.gl.bindFramebuffer(WebGL2Const.GL_FRAMEBUFFER, null);
	}

	@Override
	public void writeToBuffer(final GpuBufferSlice slice, final ByteBuffer data) {
		WebGL2Buffer buffer = (WebGL2Buffer) slice.buffer();
		// A data upload only changes the element-array binding when the buffer is an
		// index buffer (GL_ELEMENT_ARRAY_BUFFER is VAO state). Plain array/uniform
		// uploads leave every cached binding intact, so they must not force a full
		// uniform re-apply on the next draw.
		if (buffer.target() == WebGL2Const.GL_ELEMENT_ARRAY_BUFFER) {
			this.invalidateStateCache();
		}
		buffer.checkCanBeUsed();
		this.gl.bindBuffer(buffer.target(), buffer.handle());
		this.gl.bufferSubData(buffer.target(), (int) slice.offset(), asInt8(data));
		this.gl.bindBuffer(buffer.target(), null);
		buffer.markContentChanged();
	}

	@Override
	public void copyToBuffer(final GpuBufferSlice source, final GpuBufferSlice target) {
		WebGL2Buffer src = (WebGL2Buffer) source.buffer();
		WebGL2Buffer dst = (WebGL2Buffer) target.buffer();
		if (src.target() == WebGL2Const.GL_ELEMENT_ARRAY_BUFFER || dst.target() == WebGL2Const.GL_ELEMENT_ARRAY_BUFFER) {
			this.invalidateStateCache();
		}
		src.checkCanBeUsed();
		dst.checkCanBeUsed();
		// THE menu/skin black-render bug (real GPU only): WebGL2 (spec 3.7.3, enforced by
		// ANGLE but IGNORED by headless SwiftShader) raises GL_INVALID_OPERATION on
		// copyBufferSubData when exactly one endpoint is an ELEMENT_ARRAY_BUFFER. MC's
		// StagedVertexBuffer copies its index slice from a NON-element staging buffer into
		// an ELEMENT (index) GPU buffer in one copyToBuffer — so on real hardware the index
		// buffer silently stayed empty and every indexed draw (panorama cubemap = gray menu,
		// GUI skin/entity picture-in-picture = black box, textured menu-background quads =
		// black) drew nothing. When the element/non-element categories differ, round-trip
		// through CPU via each buffer's own native bind target (no single call ever mixes
		// the two categories). Index slices here are small (GUI/PiP/panorama meshes).
		final boolean srcElem = src.target() == WebGL2Const.GL_ELEMENT_ARRAY_BUFFER;
		final boolean dstElem = dst.target() == WebGL2Const.GL_ELEMENT_ARRAY_BUFFER;
		if (srcElem != dstElem) {
			final int len = (int) source.length();
			final org.teavm.jso.typedarrays.Int8Array view = org.teavm.jso.typedarrays.Int8Array.create(len);
			this.gl.bindBuffer(src.target(), src.handle());
			this.gl.getBufferSubData(src.target(), (int) source.offset(), view, 0, len);
			this.gl.bindBuffer(src.target(), null);
			this.gl.bindBuffer(dst.target(), dst.handle());
			this.gl.bufferSubData(dst.target(), (int) target.offset(), view);
			this.gl.bindBuffer(dst.target(), null);
			dst.markContentChanged();
			return;
		}
		this.gl.bindBuffer(WebGL2Const.GL_COPY_READ_BUFFER, src.handle());
		this.gl.bindBuffer(WebGL2Const.GL_COPY_WRITE_BUFFER, dst.handle());
		this.gl.copyBufferSubData(WebGL2Const.GL_COPY_READ_BUFFER, WebGL2Const.GL_COPY_WRITE_BUFFER, (int) source.offset(), (int) target.offset(),
				(int) source.length());
		this.gl.bindBuffer(WebGL2Const.GL_COPY_READ_BUFFER, null);
		this.gl.bindBuffer(WebGL2Const.GL_COPY_WRITE_BUFFER, null);
		dst.markContentChanged();
	}

	@Override
	public void writeToTexture(final GpuTexture destination, final ByteBuffer source, final int mipLevel, final int depthOrLayer, final int destX,
			final int destY, final int width, final int height) {
		this.invalidateBindingStateCache();
		WebGL2Texture tex = (WebGL2Texture) destination;
		int target;
		if (tex.cubemap) {
			target = WebGL2Const.CUBEMAP_TARGETS[depthOrLayer % 6];
			this.gl.bindTexture(WebGL2Const.GL_TEXTURE_CUBE_MAP, tex.id);
		} else {
			target = WebGL2Const.GL_TEXTURE_2D;
			this.gl.bindTexture(WebGL2Const.GL_TEXTURE_2D, tex.id);
		}
		this.gl.pixelStorei(WebGL2Const.GL_UNPACK_ROW_LENGTH, width);
		this.gl.pixelStorei(WebGL2Const.GL_UNPACK_SKIP_PIXELS, 0);
		this.gl.pixelStorei(WebGL2Const.GL_UNPACK_SKIP_ROWS, 0);
		this.gl.pixelStorei(WebGL2Const.GL_UNPACK_ALIGNMENT, destination.getFormat().componentCount());
		this.gl.texSubImage2D(target, mipLevel, destX, destY, width, height, WebGL2Const.toGlExternalId(destination.getFormat()), 5121, asUint8(source));
	}

	@Override
	public void copyBufferToTexture(final GpuBufferSlice source, final int sourceX, final int sourceY, final int sourceWidth, final int sourceHeight,
			final GpuTexture destination, final int destinationX, final int destinationY, final int copyWidth, final int copyHeight, final int mipLevel,
			final int arrayLayer) {
		this.invalidateBindingStateCache();
		WebGL2Texture tex = (WebGL2Texture) destination;
		int target;
		if (tex.cubemap) {
			target = WebGL2Const.CUBEMAP_TARGETS[arrayLayer % 6];
			this.gl.bindTexture(WebGL2Const.GL_TEXTURE_CUBE_MAP, tex.id);
		} else {
			target = WebGL2Const.GL_TEXTURE_2D;
			this.gl.bindTexture(WebGL2Const.GL_TEXTURE_2D, tex.id);
		}
		int texelSize = destination.getFormat().blockSize();
		long skipBytes = (sourceX + (long) sourceY * sourceWidth) * texelSize;
		WebGL2Buffer srcBuf = (WebGL2Buffer) source.buffer();
		this.gl.bindBuffer(WebGL2Const.GL_PIXEL_UNPACK_BUFFER, srcBuf.handle());
		this.gl.pixelStorei(WebGL2Const.GL_UNPACK_ROW_LENGTH, sourceWidth);
		this.gl.pixelStorei(WebGL2Const.GL_UNPACK_IMAGE_HEIGHT, sourceHeight);
		this.gl.pixelStorei(WebGL2Const.GL_UNPACK_SKIP_PIXELS, 0);
		this.gl.pixelStorei(WebGL2Const.GL_UNPACK_SKIP_ROWS, 0);
		this.gl.pixelStorei(WebGL2Const.GL_UNPACK_ALIGNMENT, destination.getFormat().byteAlignment());
		this.gl.texSubImage2D(target, mipLevel, destinationX, destinationY, copyWidth, copyHeight,
				WebGL2Const.toGlExternalId(destination.getFormat()), WebGL2Const.toGlType(destination.getFormat()), (int) (source.offset() + skipBytes));
		this.gl.bindBuffer(WebGL2Const.GL_PIXEL_UNPACK_BUFFER, null);
	}

	@Override
	public void copyTextureToBuffer(final GpuTexture source, final GpuBuffer destination, final long offset, final int mipLevel,
			final int x, final int y, final int width, final int height) {
		this.invalidateBindingStateCache();
		WebGL2Buffer dst = (WebGL2Buffer) destination;
		dst.checkCanBeUsed();
		this.bindColorDepthFbo(this.readFbo, WebGL2Const.GL_READ_FRAMEBUFFER, List.of((WebGL2Texture) source), null, mipLevel);
		this.gl.bindBuffer(WebGL2Const.GL_PIXEL_PACK_BUFFER, dst.handle());
		this.gl.pixelStorei(WebGL2Const.GL_PACK_ROW_LENGTH, width);
		this.gl.readPixels(x, y, width, height, WebGL2Const.toGlExternalId(source.getFormat()), WebGL2Const.toGlType(source.getFormat()), (int) offset);
		this.gl.bindBuffer(WebGL2Const.GL_PIXEL_PACK_BUFFER, null);
		this.gl.bindFramebuffer(WebGL2Const.GL_READ_FRAMEBUFFER, null);
	}

	@Override
	public void copyTextureToTexture(final GpuTexture source, final GpuTexture destination, final int mipLevel, final int destX, final int destY,
			final int sourceX, final int sourceY, final int width, final int height) {
		this.invalidateBindingStateCache();
		boolean isDepth = source.getFormat().hasDepthAspect();
		WebGL2Texture src = (WebGL2Texture) source;
		WebGL2Texture dst = (WebGL2Texture) destination;
		this.bindColorDepthFbo(this.readFbo, WebGL2Const.GL_READ_FRAMEBUFFER, isDepth ? new ArrayList<>() : List.of(src), isDepth ? src : null, 0);
		this.bindColorDepthFbo(this.drawFbo, WebGL2Const.GL_DRAW_FRAMEBUFFER, isDepth ? new ArrayList<>() : List.of(dst), isDepth ? dst : null, 0);
		int mask = isDepth ? WebGL2Const.GL_DEPTH_BUFFER_BIT : WebGL2Const.GL_COLOR_BUFFER_BIT;
		this.gl.blitFramebuffer(sourceX, sourceY, sourceX + width, sourceY + height, destX, destY, destX + width, destY + height, mask, WebGL2Const.GL_NEAREST);
		this.gl.bindFramebuffer(WebGL2Const.GL_READ_FRAMEBUFFER, null);
		this.gl.bindFramebuffer(WebGL2Const.GL_DRAW_FRAMEBUFFER, null);
	}

	// Present pipeline (built once, shared across the per-frame command encoders —
	// there is exactly one WebGL2 context per client). Upstream
	// GlCommandEncoder.presentTexture blits the offscreen color target into the
	// default framebuffer with glBlitFramebuffer. That silently NO-OPS on
	// ANGLE/SwiftShader when the DRAW target is the default framebuffer (nothing is
	// written to the canvas, and getError() stays 0), which is why the canvas was
	// black despite a colored source and no GL error. We present instead with a
	// fullscreen-triangle draw that samples the color target — an ordinary
	// fragment-pipeline write that reliably lands on fbo 0 (the same approach as
	// EaglercraftGPU's screen copy).
	private static WebGLProgram presentProgram;
	private static WebGLUniformLocation presentTexLoc;
	private static WebGLVertexArrayObject presentVao;
	private static WebGLSampler presentSampler;
	private static boolean presentUniformSet;
	private static boolean presentPipelineFailed;

	private void ensurePresentPipeline() {
		if (presentProgram != null || presentPipelineFailed) {
			return;
		}
		// gl_VertexID fullscreen triangle: ids 0,1,2 -> clip (-1,-1),(3,-1),(-1,3);
		// v_uv 0..1 across the visible area, origin bottom-left (matches the GL blit
		// orientation, so no vertical flip vs the upstream present).
		final String vsh = "#version 300 es\n"
				+ "precision highp float;\n"
				+ "out vec2 v_uv;\n"
				+ "void main() {\n"
				+ "  vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));\n"
				+ "  v_uv = p;\n"
				+ "  gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);\n"
				+ "}\n";
		final String fsh = "#version 300 es\n"
				+ "precision highp float;\n"
				+ "uniform sampler2D u_tex;\n"
				+ "in vec2 v_uv;\n"
				+ "out vec4 fragColor;\n"
				+ "void main() {\n"
				+ "  fragColor = texture(u_tex, v_uv);\n"
				+ "}\n";
		WebGLShader vs = this.gl.createShader(WebGL2Const.GL_VERTEX_SHADER);
		this.gl.shaderSource(vs, vsh);
		this.gl.compileShader(vs);
		if (!this.gl.getShaderParameterb(vs, WebGL2Const.GL_COMPILE_STATUS)) {
			System.err.println("eagler-present: present VS compile failed: " + this.gl.getShaderInfoLog(vs));
			this.gl.deleteShader(vs);
			presentPipelineFailed = true;
			return;
		}
		WebGLShader fs = this.gl.createShader(WebGL2Const.GL_FRAGMENT_SHADER);
		this.gl.shaderSource(fs, fsh);
		this.gl.compileShader(fs);
		if (!this.gl.getShaderParameterb(fs, WebGL2Const.GL_COMPILE_STATUS)) {
			System.err.println("eagler-present: present FS compile failed: " + this.gl.getShaderInfoLog(fs));
			this.gl.deleteShader(vs);
			this.gl.deleteShader(fs);
			presentPipelineFailed = true;
			return;
		}
		WebGLProgram prog = this.gl.createProgram();
		this.gl.attachShader(prog, vs);
		this.gl.attachShader(prog, fs);
		this.gl.linkProgram(prog);
		if (!this.gl.getProgramParameterb(prog, WebGL2Const.GL_LINK_STATUS)) {
			System.err.println("eagler-present: present program link failed: " + this.gl.getProgramInfoLog(prog));
			this.gl.deleteProgram(prog);
			this.gl.deleteShader(vs);
			this.gl.deleteShader(fs);
			presentPipelineFailed = true;
			return;
		}
		this.gl.deleteShader(vs);
		this.gl.deleteShader(fs);
		presentTexLoc = this.gl.getUniformLocation(prog, "u_tex");
		presentVao = this.gl.createVertexArray();
		// Dedicated sampler object: overrides the color target's own sampler state,
		// so presenting no longer changes (and invalidates) the target texture's params.
		presentSampler = this.gl.createSampler();
		if (presentSampler != null) {
			this.gl.samplerParameteri(presentSampler, WebGL2Const.GL_TEXTURE_MIN_FILTER, WebGL2Const.GL_NEAREST);
			this.gl.samplerParameteri(presentSampler, WebGL2Const.GL_TEXTURE_MAG_FILTER, WebGL2Const.GL_NEAREST);
			this.gl.samplerParameteri(presentSampler, WebGL2Const.GL_TEXTURE_WRAP_S, WebGL2Const.GL_CLAMP_TO_EDGE);
			this.gl.samplerParameteri(presentSampler, WebGL2Const.GL_TEXTURE_WRAP_T, WebGL2Const.GL_CLAMP_TO_EDGE);
		}
		presentProgram = prog;
		System.err.println("eagler-present: fullscreen-quad present pipeline ready");
	}

	/** Phase 3.3b present diagnostic: log the first few presents (source + canvas
	 *  center pixels) to confirm the quad lands on fbo 0. Remove once verified. */
	private static int presentDiagCount = 0;

	public void presentTexture(final GpuTextureView textureView, final int swapchainWidth, final int swapchainHeight) {
		int copyWidth = Math.min(swapchainWidth, textureView.getWidth(0));
		int copyHeight = Math.min(swapchainHeight, textureView.getHeight(0));
		this.ensurePresentPipeline();
		WebGL2Texture srcTex = ((WebGL2TextureView) textureView).texture();

		this.gl.bindFramebuffer(WebGL2Const.GL_FRAMEBUFFER, null);
		this.gl.viewport(0, 0, swapchainWidth, swapchainHeight);
		this.gl.disable(WebGL2Const.GL_SCISSOR_TEST);
		this.gl.disable(WebGL2Const.GL_DEPTH_TEST);
		this.gl.disable(WebGL2Const.GL_BLEND);
		this.gl.disable(WebGL2Const.GL_CULL_FACE);
		this.gl.disable(WebGL2Const.GL_STENCIL_TEST);
		this.gl.depthMask(true);
		this.gl.colorMask(true, true, true, true);

		if (presentProgram != null) {
			this.gl.useProgram(presentProgram);
			if (!presentUniformSet) {
				this.gl.uniform1i(presentTexLoc, 0);
				presentUniformSet = true;
			}
			this.gl.activeTexture(WebGL2Const.GL_TEXTURE0);
			this.gl.bindTexture(WebGL2Const.GL_TEXTURE_2D, srcTex.id);
			if (presentSampler != null) {
				this.gl.bindSampler(0, presentSampler);
			} else {
				// Fallback: the color target's default min filter is NEAREST_MIPMAP_LINEAR,
				// which is sampling-INCOMPLETE with a single mip level (would fetch black).
				this.gl.bindSampler(0, null);
				this.gl.texParameteri(WebGL2Const.GL_TEXTURE_2D, WebGL2Const.GL_TEXTURE_MIN_FILTER, WebGL2Const.GL_NEAREST);
				this.gl.texParameteri(WebGL2Const.GL_TEXTURE_2D, WebGL2Const.GL_TEXTURE_MAG_FILTER, WebGL2Const.GL_NEAREST);
				this.gl.texParameteri(WebGL2Const.GL_TEXTURE_2D, WebGL2Const.GL_TEXTURE_WRAP_S, WebGL2Const.GL_CLAMP_TO_EDGE);
				this.gl.texParameteri(WebGL2Const.GL_TEXTURE_2D, WebGL2Const.GL_TEXTURE_WRAP_T, WebGL2Const.GL_CLAMP_TO_EDGE);
				srcTex.invalidateParamCache();
			}
			this.gl.bindVertexArray(presentVao);
			this.gl.drawArrays(WebGL2Const.GL_TRIANGLES, 0, 3);
			this.gl.bindVertexArray(null);
		}
		// present mutated GL state outside trySetup(), even when the presentation pipeline
		// failed to initialize. Start the next encoder use from a known state.
		this.invalidateStateCache();

		if (WebGL2Surface.titleProbeEnabled && presentDiagCount < 3 && copyWidth > 4 && copyHeight > 4) {
			int errAfter = this.gl.getError();
			Uint8Array fbo0 = Uint8Array.create(4);
			this.gl.bindFramebuffer(WebGL2Const.GL_READ_FRAMEBUFFER, null);
			this.gl.readPixels(swapchainWidth / 2, swapchainHeight / 2, 1, 1, 6408 /*RGBA*/, 5121 /*UBYTE*/, fbo0);
			Uint8Array srcMid = Uint8Array.create(4);
			this.bindColorDepthFbo(this.drawFbo, WebGL2Const.GL_READ_FRAMEBUFFER, List.of(srcTex), null, 0);
			this.gl.readPixels(copyWidth / 2, copyHeight / 2, 1, 1, 6408, 5121, srcMid);
			this.gl.bindFramebuffer(WebGL2Const.GL_READ_FRAMEBUFFER, null);
			System.err.println("eagler-present-diag#" + presentDiagCount + ": quad swap=" + swapchainWidth + "x" + swapchainHeight
					+ " tex=" + textureView.getWidth(0) + "x" + textureView.getHeight(0)
					+ " SRC_center=" + srcMid.get(0) + "," + srcMid.get(1) + "," + srcMid.get(2)
					+ " FBO0_center=" + fbo0.get(0) + "," + fbo0.get(1) + "," + fbo0.get(2)
					+ " progReady=" + (presentProgram != null) + " glErr=" + errAfter);
			presentDiagCount++;
		}
	}

	@Override
	public GpuFence createFence() {
		return new WebGL2Fence(this.gl);
	}

	@Override
	public void writeTimestamp(final GpuQueryPool pool, final int index) {
		((WebGL2QueryPool) pool).writeTimestamp(index);
	}

	// ==== draw path ====

	protected void executeDraw(final WebGL2RenderPass renderPass, final int baseVertex, final int firstIndex, final int drawCount,
			final IndexType indexType, final int instanceCount, final int firstInstance) {
		if (!this.trySetup(renderPass)) {
			return;
		}
		this.lastVertexArray = this.device.vertexArrayCache().bindVertexArray(renderPass.pipeline.info(), renderPass.vertexBuffers,
				indexType != null ? baseVertex : 0, this.lastVertexArray, renderPass.vertexBufferDirty);
		renderPass.vertexBufferDirty = false;
		this.drawFromBuffers(renderPass, baseVertex, firstIndex, drawCount, indexType, renderPass.pipeline, instanceCount);
	}

	private void drawFromBuffers(final WebGL2RenderPass renderPass, final int baseVertex, final int firstIndex, final int drawCount,
			final IndexType indexType, final WebGL2RenderPipeline pipeline, final int instanceCount) {
		++this.drawCallsTotal;
		int mode = WebGL2Const.toGl(pipeline.info().primitiveTopology());
		if (indexType != null) {
			org.teavm.jso.webgl.WebGLBuffer elementHandle = ((WebGL2Buffer) renderPass.indexBuffer).handle();
			if (this.cachedElementBuffer != elementHandle || this.cachedElementVao != this.lastVertexArray) {
				this.gl.bindBuffer(WebGL2Const.GL_ELEMENT_ARRAY_BUFFER, elementHandle);
				this.cachedElementBuffer = elementHandle;
				this.cachedElementVao = this.lastVertexArray;
			}
			// baseVertex is folded into the VAO attribute offsets, so a plain
			// drawElementsInstanced (no baseVertex arg — WebGL2 has none) is correct.
			this.gl.drawElementsInstanced(mode, drawCount, WebGL2Const.toGl(indexType), firstIndex * indexType.bytes, instanceCount);
		} else {
			// Non-indexed draws support firstVertex directly. Folding it into attribute
			// offsets would discard gl_VertexID (sprite interpolation encodes progress
			// there); leave those offsets unshifted and preserve the shader-visible ID.
			this.gl.drawArraysInstanced(mode, baseVertex, drawCount, instanceCount);
		}
	}

	private static final java.util.Set<Long> loggedShortUboBinds = new java.util.HashSet<>();

	// ANGLE needs the whole uniform block, even when MC wrote fewer bytes.
	private void bindUbo(final WebGL2Uniform ubo, final GpuBufferSlice slice) {
		final WebGL2Buffer buf = (WebGL2Buffer) slice.buffer();
		final int offset = (int) slice.offset();
		final int sliceLen = (int) slice.length();
		// GL_UNIFORM_BLOCK_DATA_SIZE; fall back to the 16-rounded slice if the query gave 0.
		final int need = ubo.dataSize() > 0 ? ubo.dataSize() : ((sliceLen + 15) & ~15);
		int bindSize = sliceLen;
		if (need > sliceLen) {
			final int room = buf.glCapacity() - offset;
			bindSize = Math.min(need, room);
			final long key = (((long) ubo.index()) << 40) ^ (((long) sliceLen) << 20) ^ (need & 0xFFFFFL);
			if (bindSize < need && loggedShortUboBinds.size() < 32 && loggedShortUboBinds.add(key)) {
				System.err.println("eagler-webgl2: UBO range too short: binding=" + ubo.index()
						+ " required=" + need + " available=" + room);
			}
		}
		if (this.stateCache.bindUboRange(ubo.index(), buf.handle(), offset, bindSize)) {
			this.gl.bindBufferRange(WebGL2Const.GL_UNIFORM_BUFFER, ubo.index(), buf.handle(), offset, bindSize);
		}
	}

	private final Map<GpuBuffer, TexelBuffer> texelBuffers = new IdentityHashMap<>();

	/** Emulates a uniform texel buffer as an integer 2D texture. */
	private static final class TexelBuffer {
		final WebGLTexture texture;
		final int width;
		final int height;
		final int length;
		final int internalFormat;
		int uploadedVersion = -1;
		int uploadedOffset = -1;

		TexelBuffer(final WebGLTexture texture, final int width, final int height, final int length, final int internalFormat) {
			this.texture = texture;
			this.width = width;
			this.height = height;
			this.length = length;
			this.internalFormat = internalFormat;
		}
	}

	private void bindTexelBuffer(final WebGL2Uniform uniform, final GpuBufferSlice slice) {
		WebGL2Buffer buffer = (WebGL2Buffer) slice.buffer();
		int length = (int) slice.length();
		int unit = 33984 + uniform.index();
		if (this.stateCache.activeTexture(unit)) {
			this.gl.activeTexture(unit);
		}
		com.mojang.renderpearl.api.GpuFormat format = uniform.gpuFormat();
		int bytesPerTexel;
		int internalFormat;
		int texFormat;
		int texType;
		if (format == com.mojang.renderpearl.api.GpuFormat.RGBA32_UINT) {
			bytesPerTexel = 16;
			internalFormat = 36208 /* RGBA32UI */;
			texFormat = 36249 /* RGBA_INTEGER */;
			texType = 5125 /* UNSIGNED_INT */;
		} else if (format == com.mojang.renderpearl.api.GpuFormat.R8_SINT) {
			bytesPerTexel = 1;
			internalFormat = 33329 /* R8I */;
			texFormat = 36244 /* RED_INTEGER */;
			texType = 5120 /* BYTE */;
		} else {
			bytesPerTexel = 4;
			internalFormat = 33333 /* R32I */;
			texFormat = 36244 /* RED_INTEGER */;
			texType = 5124 /* INT */;
		}
		int count = length / bytesPerTexel;
		if (count <= 0) {
			return;
		}
		TexelBuffer texel = this.texelBuffers.get(buffer);
		if (texel == null || texel.length != length || texel.internalFormat != internalFormat) {
			if (texel != null) {
				this.gl.deleteTexture(texel.texture);
			}
			WebGLTexture texture = this.gl.createTexture();
			// Keep the emulated 2D texture size legal on every WebGL2 device.
			// The guaranteed minimum MAX_TEXTURE_SIZE is 2048; use 1024-wide rows
			// for small (cloud) buffers and widen the rows only when a large terrain
			// buffer would otherwise need more rows than the device supports.
			int maxTextureSize = this.gl.getParameteri(WebGL2Const.GL_MAX_TEXTURE_SIZE);
			if (maxTextureSize < 1024) {
				maxTextureSize = 1024;
			}
			int width = Math.max(1024, (count + maxTextureSize - 1) / maxTextureSize);
			if (width > maxTextureSize) {
				width = maxTextureSize;
			}
			width = Math.min(count, width);
			int height = (count + width - 1) / width;
			this.gl.bindTexture(WebGL2Const.GL_TEXTURE_2D, texture);
			this.gl.texParameteri(WebGL2Const.GL_TEXTURE_2D, WebGL2Const.GL_TEXTURE_MIN_FILTER, WebGL2Const.GL_NEAREST);
			this.gl.texParameteri(WebGL2Const.GL_TEXTURE_2D, WebGL2Const.GL_TEXTURE_MAG_FILTER, WebGL2Const.GL_NEAREST);
			this.gl.texParameteri(WebGL2Const.GL_TEXTURE_2D, WebGL2Const.GL_TEXTURE_WRAP_S, WebGL2Const.GL_CLAMP_TO_EDGE);
			this.gl.texParameteri(WebGL2Const.GL_TEXTURE_2D, WebGL2Const.GL_TEXTURE_WRAP_T, WebGL2Const.GL_CLAMP_TO_EDGE);
			this.gl.texStorage2D(WebGL2Const.GL_TEXTURE_2D, 1, internalFormat, width, height);
			texel = new TexelBuffer(texture, width, height, length, internalFormat);
			this.texelBuffers.put(buffer, texel);
		}
		int sliceOffset = (int) slice.offset();
		int bufferVersion = buffer.contentVersion();
		if (texel.uploadedVersion != bufferVersion || texel.uploadedOffset != sliceOffset) {
			// Cloud faces (R8I, byte-sized integer texels) are uploaded from a CPU
			// typed array: some WebGL2 drivers reject or copy PBO uploads with
			// byte-sized rows. Other integer formats stay on the PBO path.
			int byteCount = count * bytesPerTexel;
			if (texType == 5120 /* BYTE: R8_SINT (cloud faces) */) {
				int texelCount = texel.width * texel.height;
				int totalBytes = texelCount * bytesPerTexel;
				ByteBuffer texels = ByteBuffer.allocateDirect(totalBytes);
				Int8Array texelBytes = Int8Array.fromJavaBuffer(texels);
				this.gl.bindBuffer(WebGL2Const.GL_COPY_READ_BUFFER, buffer.handle());
				this.gl.getBufferSubData(WebGL2Const.GL_COPY_READ_BUFFER, sliceOffset, texelBytes, 0, byteCount);
				this.gl.bindBuffer(WebGL2Const.GL_COPY_READ_BUFFER, null);
				this.gl.bindTexture(WebGL2Const.GL_TEXTURE_2D, texel.texture);
				this.gl.pixelStorei(WebGL2Const.GL_UNPACK_ROW_LENGTH, 0);
				this.gl.pixelStorei(WebGL2Const.GL_UNPACK_IMAGE_HEIGHT, 0);
				this.gl.pixelStorei(WebGL2Const.GL_UNPACK_SKIP_PIXELS, 0);
				this.gl.pixelStorei(WebGL2Const.GL_UNPACK_SKIP_ROWS, 0);
				this.gl.pixelStorei(WebGL2Const.GL_UNPACK_ALIGNMENT, 1);
				this.gl.texSubImage2D(WebGL2Const.GL_TEXTURE_2D, 0, 0, 0, texel.width, texel.height, texFormat, texType, texelBytes);
			} else {
				// Larger integer formats (terrain vertex data) stay on the PBO path.
				this.gl.bindBuffer(WebGL2Const.GL_PIXEL_UNPACK_BUFFER, buffer.handle());
				this.gl.bindTexture(WebGL2Const.GL_TEXTURE_2D, texel.texture);
				this.gl.pixelStorei(WebGL2Const.GL_UNPACK_ROW_LENGTH, 0);
				this.gl.pixelStorei(WebGL2Const.GL_UNPACK_IMAGE_HEIGHT, 0);
				this.gl.pixelStorei(WebGL2Const.GL_UNPACK_SKIP_PIXELS, 0);
				this.gl.pixelStorei(WebGL2Const.GL_UNPACK_SKIP_ROWS, 0);
				this.gl.pixelStorei(WebGL2Const.GL_UNPACK_ALIGNMENT, 4);
				int remaining = count;
				for (int row = 0; remaining > 0; ++row) {
					int rowTexels = Math.min(texel.width, remaining);
					this.gl.texSubImage2D(WebGL2Const.GL_TEXTURE_2D, 0, 0, row, rowTexels, 1, texFormat, texType,
							sliceOffset + (count - remaining) * bytesPerTexel);
					remaining -= rowTexels;
				}
				this.gl.bindBuffer(WebGL2Const.GL_PIXEL_UNPACK_BUFFER, null);
			}
			texel.uploadedVersion = bufferVersion;
			texel.uploadedOffset = sliceOffset;
			this.gl.bindTexture(WebGL2Const.GL_TEXTURE_2D, texel.texture);
		} else if (this.stateCache.bindTexture(WebGL2Const.GL_TEXTURE_2D, texel.texture)) {
			this.gl.bindTexture(WebGL2Const.GL_TEXTURE_2D, texel.texture);
		}
		if (this.stateCache.bindSampler(uniform.index(), null)) {
			this.gl.bindSampler(uniform.index(), null);
		}
		this.stateCache.bindTexture(WebGL2Const.GL_TEXTURE_2D, texel.texture);
	}

	private boolean trySetup(final WebGL2RenderPass renderPass) {
		if (renderPass.pipeline == null || renderPass.pipeline.program() == WebGL2Program.INVALID_PROGRAM) {
			return false;
		}
		CompiledRenderPipeline.CreateInfo pipeline = renderPass.pipeline.info();
		WebGL2Program glProgram = renderPass.pipeline.program();
		this.applyPipelineState(pipeline);
		boolean differentProgram = this.lastProgram != glProgram;
		if (differentProgram) {
			this.gl.useProgram(glProgram.getProgramId());
			this.lastProgram = glProgram;
			glProgram.configureSamplerUnits();
		}

		// A clean draw (same program, same render pass, no newly written uniforms,
		// same binding epoch) needs no uniform work at all. Dirty draws walk only the
		// written uniforms; program switches, pass switches and state-cache
		// invalidations still walk the full set.
		if (differentProgram || this.lastUniformPass != renderPass || this.uniformPassEpoch != this.bindingEpoch
				|| renderPass.allUniformsDirty()) {
			for (int i = 0, n = glProgram.uniformBindingCount(); i < n; ++i) {
				int binding = glProgram.uniformBindingAt(i);
				Object value = renderPass.uniformValue(binding);
				if (value != null) {
					this.applyUniform(glProgram.uniformAt(binding), value);
				}
			}
			this.uniformPassEpoch = this.bindingEpoch;
		} else if (renderPass.dirtyUniformCount() != 0) {
			for (int i = 0, n = renderPass.dirtyUniformCount(); i < n; ++i) {
				int binding = renderPass.dirtyUniformAt(i);
				WebGL2Uniform uniform = glProgram.uniformAt(binding);
				if (uniform == null) {
					continue;
				}
				Object value = renderPass.uniformValue(binding);
				if (value != null) {
					this.applyUniform(uniform, value);
				}
			}
		}

		renderPass.clearDirtyUniforms();
		this.lastUniformPass = renderPass;
		this.setupDrawBuffers(renderPass.colorAttachmentCount);
		if (renderPass.isScissorEnabled()) {
			if (this.stateCache.scissorEnabled(true)) {
				this.gl.enable(WebGL2Const.GL_SCISSOR_TEST);
			}
			if (this.stateCache.scissor(renderPass.getScissorX(), renderPass.getScissorY(), renderPass.getScissorWidth(), renderPass.getScissorHeight())) {
				this.gl.scissor(renderPass.getScissorX(), renderPass.getScissorY(), renderPass.getScissorWidth(), renderPass.getScissorHeight());
			}
		} else {
			if (this.stateCache.scissorEnabled(false)) {
				this.gl.disable(WebGL2Const.GL_SCISSOR_TEST);
			}
		}
		return true;
	}

	private void applyUniform(final WebGL2Uniform uniform, final Object value) {
		switch (uniform.type()) {
			case UNIFORM_BUFFER -> {
				// UBO indices are per-program, so a reuse after a program switch (or a
				// rewritten slice) must always re-bind the range.
				bindUbo(uniform, (GpuBufferSlice) value);
			}
			case COMBINED_IMAGE_SAMPLER -> {
				if (!(value instanceof TextureViewAndSampler vs)) {
					return;
				}
				int unit = uniform.index();
				WebGL2TextureView view = (WebGL2TextureView) vs.view();
				WebGL2Texture texture = view.texture();
				int target = texture.cubemap ? WebGL2Const.GL_TEXTURE_CUBE_MAP : WebGL2Const.GL_TEXTURE_2D;
				int baseLevel = view.baseMipLevel();
				int maxLevel = baseLevel + view.mipLevels() - 1;
				boolean needsBind = !this.stateCache.isTextureBound(unit, target, texture.id);
				boolean needsLevels = texture.cachedBaseLevel != baseLevel || texture.cachedMaxLevel != maxLevel;
				if (needsBind || needsLevels) {
					int textureUnit = 33984 + unit;
					if (this.stateCache.activeTexture(textureUnit)) {
						this.gl.activeTexture(textureUnit);
					}
					if (needsBind && this.stateCache.bindTexture(target, texture.id)) {
						this.gl.bindTexture(target, texture.id);
					}
					this.applyTextureLevels(texture, baseLevel, maxLevel);
				}
				if (vs.sampler() != null) {
					org.teavm.jso.webgl.WebGLSampler samplerObj = ((WebGL2Sampler) vs.sampler()).getId();
					if (this.stateCache.bindSampler(unit, samplerObj)) {
						this.gl.bindSampler(unit, samplerObj);
					}
				} else if (this.stateCache.bindSampler(unit, null)) {
					this.gl.bindSampler(unit, null);
				}
			}
			case INPUT_ATTACHMENT -> {
				if (!(value instanceof GpuTextureView inputView)) {
					return;
				}
				int unit = uniform.index();
				WebGL2Texture texture = ((WebGL2TextureView) inputView).texture();
				if (this.stateCache.bindSampler(unit, null)) {
					this.gl.bindSampler(unit, null);
				}
				boolean needsBind = !this.stateCache.isTextureBound(unit, WebGL2Const.GL_TEXTURE_2D, texture.id);
				boolean needsFilter = texture.cachedMinFilter != WebGL2Const.GL_NEAREST || texture.cachedMagFilter != WebGL2Const.GL_NEAREST;
				if (needsBind || needsFilter) {
					int textureUnit = 33984 + unit;
					if (this.stateCache.activeTexture(textureUnit)) {
						this.gl.activeTexture(textureUnit);
					}
					if (needsBind && this.stateCache.bindTexture(WebGL2Const.GL_TEXTURE_2D, texture.id)) {
						this.gl.bindTexture(WebGL2Const.GL_TEXTURE_2D, texture.id);
					}
					this.applyTextureNearest(texture, WebGL2Const.GL_TEXTURE_2D);
				}
			}
			case TEXEL_BUFFER -> {
				if (value instanceof GpuBufferSlice slice) {
					bindTexelBuffer(uniform, slice);
				}
			}
		}
	}

	private void setupDrawBuffers(final int colorAttachmentCount) {
		// The attachment list stays fixed within a pass. Preserve the first setup
		// at its original point, but avoid allocating/marshalling the same list
		// again for each sprite, GUI element and draw batch in that pass.
		if (this.lastDrawBufferCount == colorAttachmentCount) {
			return;
		}
		int[] drawBuffers = new int[colorAttachmentCount];
		for (int i = 0; i < colorAttachmentCount; i++) {
			drawBuffers[i] = WebGL2Const.GL_COLOR_ATTACHMENT0 + i;
		}
		this.gl.drawBuffers(drawBuffers);
		this.lastDrawBufferCount = colorAttachmentCount;
	}

	/** Send texture base/max level only when this texture's cached values differ. */
	private void applyTextureLevels(final WebGL2Texture texture, final int baseLevel, final int maxLevel) {
		if (texture.cachedBaseLevel != baseLevel) {
			this.gl.texParameteri(texture.cubemap ? WebGL2Const.GL_TEXTURE_CUBE_MAP : WebGL2Const.GL_TEXTURE_2D,
					WebGL2Const.GL_TEXTURE_BASE_LEVEL, baseLevel);
			texture.cachedBaseLevel = baseLevel;
		}
		if (texture.cachedMaxLevel != maxLevel) {
			this.gl.texParameteri(texture.cubemap ? WebGL2Const.GL_TEXTURE_CUBE_MAP : WebGL2Const.GL_TEXTURE_2D,
					WebGL2Const.GL_TEXTURE_MAX_LEVEL, maxLevel);
			texture.cachedMaxLevel = maxLevel;
		}
	}

	/** Send nearest filtering for an input attachment only when it is not already set. */
	private void applyTextureNearest(final WebGL2Texture texture, final int target) {
		if (texture.cachedMinFilter != WebGL2Const.GL_NEAREST) {
			this.gl.texParameteri(target, WebGL2Const.GL_TEXTURE_MIN_FILTER, WebGL2Const.GL_NEAREST);
			texture.cachedMinFilter = WebGL2Const.GL_NEAREST;
		}
		if (texture.cachedMagFilter != WebGL2Const.GL_NEAREST) {
			this.gl.texParameteri(target, WebGL2Const.GL_TEXTURE_MAG_FILTER, WebGL2Const.GL_NEAREST);
			texture.cachedMagFilter = WebGL2Const.GL_NEAREST;
		}
	}

	private void applyPipelineState(final CompiledRenderPipeline.CreateInfo pipeline) {
		if (this.lastPipeline == pipeline) {
			return;
		}
		this.lastPipeline = pipeline;
		DepthStencilState depthStencilState = pipeline.depthStencilState();
		if (depthStencilState != null) {
			if (this.cachedDepthTest != 1) {
				this.gl.enable(WebGL2Const.GL_DEPTH_TEST);
				this.cachedDepthTest = 1;
			}
			int depthFunc = WebGL2Const.toGl(depthStencilState.depthTest());
			if (this.cachedDepthFunc != depthFunc) {
				this.gl.depthFunc(depthFunc);
				this.cachedDepthFunc = depthFunc;
			}
			int depthMask = depthStencilState.writeDepth() ? 1 : 0;
			if (this.cachedDepthMask != depthMask) {
				this.gl.depthMask(depthMask != 0);
				this.cachedDepthMask = depthMask;
			}
			if (depthStencilState.depthBiasConstant() == 0.0F && depthStencilState.depthBiasScaleFactor() == 0.0F) {
				if (this.cachedPolygonOffset != 0) {
					this.gl.disable(WebGL2Const.GL_POLYGON_OFFSET_FILL);
					this.cachedPolygonOffset = 0;
				}
			} else if (this.cachedPolygonOffset != 1
					|| Float.floatToRawIntBits(this.cachedPolygonFactor) != Float.floatToRawIntBits(depthStencilState.depthBiasScaleFactor())
					|| Float.floatToRawIntBits(this.cachedPolygonUnits) != Float.floatToRawIntBits(depthStencilState.depthBiasConstant())) {
				this.gl.polygonOffset(depthStencilState.depthBiasScaleFactor(), depthStencilState.depthBiasConstant());
				this.gl.enable(WebGL2Const.GL_POLYGON_OFFSET_FILL);
				this.cachedPolygonOffset = 1;
				this.cachedPolygonFactor = depthStencilState.depthBiasScaleFactor();
				this.cachedPolygonUnits = depthStencilState.depthBiasConstant();
			}
		} else {
			if (this.cachedDepthTest != 0) {
				this.gl.disable(WebGL2Const.GL_DEPTH_TEST);
				this.cachedDepthTest = 0;
			}
			if (this.cachedDepthMask != 0) {
				this.gl.depthMask(false);
				this.cachedDepthMask = 0;
			}
			if (this.cachedPolygonOffset != 0) {
				this.gl.disable(WebGL2Const.GL_POLYGON_OFFSET_FILL);
				this.cachedPolygonOffset = 0;
			}
		}

		int cull = pipeline.cull() ? 1 : 0;
		if (this.cachedCullFace != cull) {
			if (cull != 0) {
				this.gl.enable(WebGL2Const.GL_CULL_FACE);
			} else {
				this.gl.disable(WebGL2Const.GL_CULL_FACE);
			}
			this.cachedCullFace = cull;
		}

		List<ColorTargetState> colorTargetStates = pipeline.colorTargetStates();
		// WebGL2 blend state is global (no per-attachment glEnablei); apply the
		// first active target's blend, matching the pipeline's single-blend rule.
		for (ColorTargetState state : colorTargetStates) {
			if (state == null) {
				continue;
			}
			if (state.blendFunction().isPresent()) {
				if (this.cachedBlend != 1) {
					this.gl.enable(WebGL2Const.GL_BLEND);
					this.cachedBlend = 1;
				}
				BlendFunction bf = state.blendFunction().get();
				int srcColor = WebGL2Const.toGl(bf.color().sourceFactor());
				int dstColor = WebGL2Const.toGl(bf.color().destFactor());
				int srcAlpha = WebGL2Const.toGl(bf.alpha().sourceFactor());
				int dstAlpha = WebGL2Const.toGl(bf.alpha().destFactor());
				if (this.cachedBlendSrcColor != srcColor || this.cachedBlendDstColor != dstColor
						|| this.cachedBlendSrcAlpha != srcAlpha || this.cachedBlendDstAlpha != dstAlpha) {
					this.gl.blendFuncSeparate(srcColor, dstColor, srcAlpha, dstAlpha);
					this.cachedBlendSrcColor = srcColor;
					this.cachedBlendDstColor = dstColor;
					this.cachedBlendSrcAlpha = srcAlpha;
					this.cachedBlendDstAlpha = dstAlpha;
				}
				int eqColor = WebGL2Const.toGl(bf.color().op());
				int eqAlpha = WebGL2Const.toGl(bf.alpha().op());
				if (this.cachedBlendEqColor != eqColor || this.cachedBlendEqAlpha != eqAlpha) {
					this.gl.blendEquationSeparate(eqColor, eqAlpha);
					this.cachedBlendEqColor = eqColor;
					this.cachedBlendEqAlpha = eqAlpha;
				}
			} else if (this.cachedBlend != 0) {
				this.gl.disable(WebGL2Const.GL_BLEND);
				this.cachedBlend = 0;
			}
			break;
		}
		// glPolygonMode: WebGL2 has none — wireframe is a no-op (recon §3).
		ColorTargetState first = colorTargetStates.isEmpty() ? null : colorTargetStates.get(0);
		if (first != null) {
			int mask = (first.writeRed() ? 1 : 0) | (first.writeGreen() ? 2 : 0) | (first.writeBlue() ? 4 : 0)
					| (first.writeAlpha() ? 8 : 0);
			if (this.cachedColorMask != mask) {
				this.gl.colorMask(first.writeRed(), first.writeGreen(), first.writeBlue(), first.writeAlpha());
				this.cachedColorMask = mask;
			}
		}
	}

	@Override
	public void close() {
		if (this.transientMemory != null) {
			this.transientMemory.close();
		}
		for (TexelBuffer texel : this.texelBuffers.values()) {
			this.gl.deleteTexture(texel.texture);
		}
		this.texelBuffers.clear();
	}
}

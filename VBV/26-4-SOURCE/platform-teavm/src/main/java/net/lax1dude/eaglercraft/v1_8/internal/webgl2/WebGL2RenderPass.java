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
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.function.Supplier;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.backend.api.BackendRenderPipeline;
import com.mojang.renderpearl.backend.api.RenderPassBackend;
import com.mojang.renderpearl.util.ScissorState;

import org.jspecify.annotations.Nullable;
import org.lwjgl.PointerBuffer;

/**
 * WebGL2 RenderPassBackend. Uniforms are keyed by the binding index from
 * CreateInfo.Uniform; values are GpuBufferSlice (UBO/texel buffer),
 * TextureViewAndSampler (combined sampler), or GpuTextureView (input attachment).
 */
public class WebGL2RenderPass implements RenderPassBackend {

	private final WebGL2CommandEncoder encoder;
	private final WebGL2Device device;
	private final boolean hasDepthTexture;
	private final ScissorState defaultScissorState;

	protected WebGL2RenderPipeline pipeline;
	protected final GpuBufferSlice[] vertexBuffers = new GpuBufferSlice[16];
	protected boolean vertexBufferDirty = true;
	protected GpuBuffer indexBuffer;
	protected IndexType indexType = IndexType.INT;
	private final ScissorState scissorState = new ScissorState();
	protected Object[] uniformValues = new Object[16];
	protected boolean[] uniformDirtyFlags = new boolean[16];
	protected int[] dirtyUniformIndices = new int[16];
	protected int dirtyUniformCount;
	protected boolean allUniformsDirty;
	protected final int colorAttachmentCount;

	public WebGL2RenderPass(final WebGL2CommandEncoder encoder, final WebGL2Device device, final boolean hasDepthTexture,
			final int colorAttachmentCount, final ScissorState defaultScissorState) {
		this.encoder = encoder;
		this.device = device;
		this.hasDepthTexture = hasDepthTexture;
		this.colorAttachmentCount = colorAttachmentCount;
		this.defaultScissorState = defaultScissorState;
		this.scissorState.setFrom(defaultScissorState);
	}

	public boolean hasDepthTexture() {
		return this.hasDepthTexture;
	}

	@Override
	public void nextSubpass() {
	}

	@Override
	public void pushDebugGroup(final Supplier<String> label) {
	}

	@Override
	public void popDebugGroup() {
	}

	@Override
	public void setPipeline(final BackendRenderPipeline pipeline) {
		WebGL2RenderPipeline next = (WebGL2RenderPipeline) pipeline;
		if (this.pipeline != next) {
			// A new pipeline must re-apply every known uniform. trySetup() does that
			// in one full pass when the program changes; no boxed set copy is needed.
			this.allUniformsDirty = true;
		}
		this.pipeline = next;
	}

	@Override
	public void setUniform(final int index, final @Nullable Object value) {
		if (index < 0) {
			return;
		}
		if (index >= this.uniformValues.length) {
			int length = Math.max(index + 1, this.uniformValues.length * 2);
			this.uniformValues = Arrays.copyOf(this.uniformValues, length);
			this.uniformDirtyFlags = Arrays.copyOf(this.uniformDirtyFlags, length);
		}
		if (this.uniformValues[index] == value) {
			return;
		}
		this.uniformValues[index] = value;
		if (!this.uniformDirtyFlags[index]) {
			this.uniformDirtyFlags[index] = true;
			if (this.dirtyUniformCount == this.dirtyUniformIndices.length) {
				this.dirtyUniformIndices = Arrays.copyOf(this.dirtyUniformIndices, this.dirtyUniformIndices.length * 2);
			}
			this.dirtyUniformIndices[this.dirtyUniformCount++] = index;
		}
	}

	boolean allUniformsDirty() {
		return this.allUniformsDirty;
	}

	int dirtyUniformCount() {
		return this.dirtyUniformCount;
	}

	int dirtyUniformAt(final int i) {
		return this.dirtyUniformIndices[i];
	}

	Object uniformValue(final int binding) {
		return binding >= 0 && binding < this.uniformValues.length ? this.uniformValues[binding] : null;
	}

	void clearDirtyUniforms() {
		for (int i = 0; i < this.dirtyUniformCount; ++i) {
			this.uniformDirtyFlags[this.dirtyUniformIndices[i]] = false;
		}
		this.dirtyUniformCount = 0;
		this.allUniformsDirty = false;
	}

	@Override
	public void pushConstants(final ByteBuffer value) {
		// No game pipeline uses push constants in the web build.
	}

	@Override
	public void setViewport(final int x, final int y, final int width, final int height) {
		this.device.gl().viewport(x, y, width, height);
	}

	@Override
	public void enableScissor(final int x, final int y, final int width, final int height) {
		this.scissorState.enable(x, y, width, height);
	}

	@Override
	public void disableScissor() {
		this.scissorState.setFrom(this.defaultScissorState);
	}

	public boolean isScissorEnabled() {
		return this.scissorState.enabled();
	}

	public int getScissorX() {
		return this.scissorState.x();
	}

	public int getScissorY() {
		return this.scissorState.y();
	}

	public int getScissorWidth() {
		return this.scissorState.width();
	}

	public int getScissorHeight() {
		return this.scissorState.height();
	}

	@Override
	public void setVertexBuffer(final int slot, final @Nullable GpuBufferSlice vertexBuffer) {
		GpuBuffer inputBuffer = vertexBuffer != null ? vertexBuffer.buffer() : null;
		GpuBuffer existingBuffer = this.vertexBuffers[slot] != null ? this.vertexBuffers[slot].buffer() : null;
		long inputOffset = vertexBuffer != null ? vertexBuffer.offset() : 0L;
		long existingOffset = this.vertexBuffers[slot] != null ? this.vertexBuffers[slot].offset() : 0L;
		this.vertexBufferDirty |= inputBuffer != existingBuffer || inputOffset != existingOffset;
		this.vertexBuffers[slot] = vertexBuffer;
	}

	@Override
	public void setIndexBuffer(final GpuBuffer indexBuffer, final IndexType indexType) {
		this.indexBuffer = indexBuffer;
		this.indexType = indexType;
	}

	@Override
	public void drawIndexed(final int indexCount, final int instanceCount, final int firstIndex, final int vertexOffset, final int firstInstance) {
		this.encoder.executeDraw(this, vertexOffset, firstIndex, indexCount, this.indexType, instanceCount, firstInstance);
	}

	@Override
	public void draw(final int vertexCount, final int instanceCount, final int firstVertex, final int firstInstance) {
		this.encoder.executeDraw(this, firstVertex, 0, vertexCount, null, instanceCount, firstInstance);
	}

	@Override
	public void multiDrawIndexed(final IntBuffer drawParameters, final int instanceCount, final int firstInstance, final int drawCount) {
		throw new UnsupportedOperationException("eagler-webgl2: multiDrawDirectInterleaved is unsupported on WebGL2");
	}

	@Override
	public void multiDrawIndexed(final PointerBuffer firstIndexOffsets, final IntBuffer indexCounts, final IntBuffer vertexOffsets, final int drawCount) {
		throw new UnsupportedOperationException("eagler-webgl2: multiDrawDirectSeparate is unsupported on WebGL2");
	}

	@Override
	public void drawIndexedIndirect(final GpuBufferSlice commands, final int drawCount) {
		throw new UnsupportedOperationException("eagler-webgl2: drawIndexedIndirect is unsupported on WebGL2");
	}

	@Override
	public void multiDraw(final IntBuffer drawParameters, final int instanceCount, final int firstInstance, final int drawCount) {
		throw new UnsupportedOperationException("eagler-webgl2: multiDrawDirectInterleaved is unsupported on WebGL2");
	}

	@Override
	public void multiDraw(final IntBuffer firstVertices, final IntBuffer vertexCounts, final int drawCount) {
		throw new UnsupportedOperationException("eagler-webgl2: multiDrawDirectSeparate is unsupported on WebGL2");
	}

	@Override
	public void drawIndirect(final GpuBufferSlice commands, final int drawCount) {
		throw new UnsupportedOperationException("eagler-webgl2: drawIndirect is unsupported on WebGL2");
	}

	@Override
	public void writeTimestamp(final GpuQueryPool pool, final int index) {
		((WebGL2QueryPool) pool).writeTimestamp(index);
	}
}

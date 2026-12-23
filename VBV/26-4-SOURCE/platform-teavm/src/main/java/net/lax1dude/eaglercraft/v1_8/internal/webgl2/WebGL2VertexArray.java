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
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;

import org.teavm.jso.webgl.WebGLBuffer;
import org.teavm.jso.webgl.WebGLVertexArrayObject;

/**
 * WebGL2 VAO cache. Attribute layout comes directly from the pipeline's
 * CreateInfo.attribBindings (explicit GLSL locations from EAGLER_IN). baseVertex
 * is folded into attribute offsets because WebGL2 has no drawElementsBaseVertex.
 * The per-pipeline layout (strides, GL types, divisors) is resolved once when
 * the VAO is created, so a draw only binds buffers and sends the pointers.
 */
public class WebGL2VertexArray {

	private final WebGL2RenderingContextExt gl;
	private final Map<CompiledRenderPipeline.CreateInfo, Entry> cache = new IdentityHashMap<>();

	public WebGL2VertexArray(final WebGL2RenderingContextExt gl) {
		this.gl = gl;
	}

	public static final class Entry {
		final WebGLVertexArrayObject id;
		long lastBaseVertex = -1L;
		final int[] attributeDivisors = new int[CompiledRenderPipeline.CreateInfo.MAX_VERTEX_ATTRIBS];
		final PreparedAttrib[] attributes;

		Entry(final WebGLVertexArrayObject id, final PreparedAttrib[] attributes) {
			this.id = id;
			this.attributes = attributes;
			Arrays.fill(this.attributeDivisors, Integer.MIN_VALUE);
		}
	}

	/** One attribute binding with every constant part of its GL setup precomputed. */
	private static final class PreparedAttrib {
		final int slot;
		final int location;
		final int offset;
		final int stride;
		final int glType;
		final int channels;
		final int stepRate;
		final boolean integerFormat;
		final boolean normalized;

		PreparedAttrib(final int slot, final int location, final int offset, final int stride, final int glType, final int channels,
				final int stepRate, final boolean integerFormat, final boolean normalized) {
			this.slot = slot;
			this.location = location;
			this.offset = offset;
			this.stride = stride;
			this.glType = glType;
			this.channels = channels;
			this.stepRate = stepRate;
			this.integerFormat = integerFormat;
			this.normalized = normalized;
		}
	}

	private static int strideForSlot(final CompiledRenderPipeline.CreateInfo info, final int slot) {
		for (CompiledRenderPipeline.CreateInfo.VertexBuffer vb : info.vertexBuffers()) {
			if (vb.bufferSlot() == slot) {
				return vb.stride();
			}
		}
		return 0;
	}

	private static int stepRateForSlot(final CompiledRenderPipeline.CreateInfo info, final int slot) {
		for (CompiledRenderPipeline.CreateInfo.VertexBuffer vb : info.vertexBuffers()) {
			if (vb.bufferSlot() == slot) {
				return vb.stepRate();
			}
		}
		return 0;
	}

	private static PreparedAttrib[] prepareAttributes(final CompiledRenderPipeline.CreateInfo info) {
		List<CompiledRenderPipeline.CreateInfo.AttribBinding> bindings = info.attribBindings();
		PreparedAttrib[] attributes = new PreparedAttrib[bindings.size()];
		for (int i = 0; i < attributes.length; ++i) {
			CompiledRenderPipeline.CreateInfo.AttribBinding ab = bindings.get(i);
			int slot = ab.bufferSlot();
			int glExternalId = WebGL2Const.toGlExternalId(ab.format());
			attributes[i] = new PreparedAttrib(slot, ab.location(), ab.offset(), strideForSlot(info, slot),
					WebGL2Const.toGlType(ab.format()), WebGL2Const.glFormatChannelCount(glExternalId),
					stepRateForSlot(info, slot), WebGL2Const.isGlFormatInteger(glExternalId),
					WebGL2Const.isFormatNormalized(ab.format()));
		}
		return attributes;
	}

	public Entry bindVertexArray(final CompiledRenderPipeline.CreateInfo info, final GpuBufferSlice[] vertexBuffers,
			final int baseVertex, final Entry lastBound, final boolean forceSetup) {
		Entry entry = this.cache.get(info);
		if (entry == null) {
			WebGLVertexArrayObject id = this.gl.createVertexArray();
			this.gl.bindVertexArray(id);
			entry = new Entry(id, prepareAttributes(info));
			for (PreparedAttrib attribute : entry.attributes) {
				this.gl.enableVertexAttribArray(attribute.location);
			}
			this.setupAttributes(entry, vertexBuffers, baseVertex);
			entry.lastBaseVertex = baseVertex;
			this.cache.put(info, entry);
			return entry;
		}
		if (entry != lastBound) {
			this.gl.bindVertexArray(entry.id);
		}
		if (entry != lastBound || forceSetup || entry.lastBaseVertex != baseVertex) {
			this.setupAttributes(entry, vertexBuffers, baseVertex);
			entry.lastBaseVertex = baseVertex;
		}
		return entry;
	}

	private void setupAttributes(final Entry entry, final GpuBufferSlice[] vertexBuffers, final int baseVertex) {
		WebGLBuffer boundArrayBuffer = null;
		for (PreparedAttrib attribute : entry.attributes) {
			GpuBufferSlice slice = vertexBuffers[attribute.slot];
			if (slice == null) {
				throw new IllegalStateException("Vertex buffer slot " + attribute.slot + " not specified but required");
			}
			WebGL2Buffer buffer = (WebGL2Buffer) slice.buffer();
			buffer.checkCanBeUsed();
			WebGLBuffer handle = buffer.handle();
			// Most meshes keep every attribute in one interleaved buffer; bind it once.
			if (handle != boundArrayBuffer) {
				this.gl.bindBuffer(WebGL2Const.GL_ARRAY_BUFFER, handle);
				boundArrayBuffer = handle;
			}
			long totalOffset = slice.offset() + attribute.offset + (long) baseVertex * attribute.stride;
			if (attribute.integerFormat) {
				this.gl.vertexAttribIPointer(attribute.location, attribute.channels, attribute.glType, attribute.stride, (int) totalOffset);
			} else {
				this.gl.vertexAttribPointer(attribute.location, attribute.channels, attribute.glType, attribute.normalized, attribute.stride,
						(int) totalOffset);
			}
			if (entry.attributeDivisors[attribute.location] != attribute.stepRate) {
				this.gl.vertexAttribDivisor(attribute.location, attribute.stepRate);
				entry.attributeDivisors[attribute.location] = attribute.stepRate;
			}
		}
	}
}

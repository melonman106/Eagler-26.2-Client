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

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.UniformType;

import org.teavm.jso.webgl.WebGLUniformLocation;

/**
 * One linked uniform of a WebGL2 program, keyed by the binding index from
 * CompiledRenderPipeline.CreateInfo.Uniform.
 */
public record WebGL2Uniform(int binding, UniformType type, WebGLUniformLocation location, int index, int dataSize, GpuFormat gpuFormat) {

	public boolean isUbo() {
		return this.type == UniformType.UNIFORM_BUFFER;
	}
}

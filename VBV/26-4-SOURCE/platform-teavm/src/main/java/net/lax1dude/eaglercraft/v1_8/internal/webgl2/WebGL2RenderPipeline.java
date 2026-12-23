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

import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.backend.api.BackendRenderPipeline;

/** WebGL2 backend pipeline wrapping the linked GL program and its CreateInfo. */
public final class WebGL2RenderPipeline implements BackendRenderPipeline {

	private final CompiledRenderPipeline.CreateInfo info;
	private final WebGL2Program program;
	private boolean closed;

	public WebGL2RenderPipeline(final CompiledRenderPipeline.CreateInfo info, final WebGL2Program program) {
		this.info = info;
		this.program = program;
	}

	public CompiledRenderPipeline.CreateInfo info() {
		return this.info;
	}

	public WebGL2Program program() {
		return this.program;
	}

	public boolean isValid() {
		return this.program != WebGL2Program.INVALID_PROGRAM;
	}

	@Override
	public boolean isClosed() {
		return this.closed;
	}

	@Override
	public void close() {
		if (!this.closed) {
			this.closed = true;
			if (this.program != WebGL2Program.INVALID_PROGRAM) {
				this.program.close();
			}
		}
	}
}

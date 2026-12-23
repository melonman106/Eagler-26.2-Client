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

import com.mojang.renderpearl.api.device.BackendCreationException;
import com.mojang.renderpearl.api.device.GpuBackend;
import com.mojang.renderpearl.api.device.GpuDebugOptions;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.frontend.FrontendGpuDevice;

import net.lax1dude.eaglercraft.v1_8.internal.PlatformRuntime;

import org.jspecify.annotations.Nullable;

/** WebGL2 GpuBackend factory for the browser. */
public class WebGL2Backend implements GpuBackend {

	@Override
	public String getName() {
		return "WebGL2";
	}

	@Override
	public void loadLibrary() throws BackendCreationException {
	}

	@Override
	public void unloadLibrary() {
	}

	@Override
	public long createWindow(@Nullable String title, int width, int height, long flags) {
		return 1L;
	}

	@Override
	public GpuDevice createDevice(final String applicationName, final int applicationVersion, final GpuDebugOptions debugOptions)
			throws BackendCreationException {
		WebGL2RenderingContextExt gl = PlatformRuntime.getWebGL2Context();
		if (gl == null) {
			throw new BackendCreationException("WebGL 2.0 is not supported by this browser", BackendCreationException.Reason.OPENGL_MISSING);
		}
		return new FrontendGpuDevice(new WebGL2Device(gl, debugOptions), debugOptions);
	}
}

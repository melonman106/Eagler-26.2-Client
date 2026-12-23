package com.mojang.renderpearl.backend.opengl;

import com.mojang.renderpearl.api.device.BackendCreationException;
import com.mojang.renderpearl.api.device.GpuBackend;
import com.mojang.renderpearl.api.device.GpuDebugOptions;
import com.mojang.renderpearl.api.device.GpuDevice;
import org.jspecify.annotations.Nullable;

/** Browser shadow: the desktop OpenGL backend is never used in the browser. */
public class GlBackend implements GpuBackend {
	@Override
	public String getName() {
		return "OpenGL";
	}

	@Override
	public void loadLibrary() throws BackendCreationException {
		throw new BackendCreationException("OpenGL backend is not supported in the browser", BackendCreationException.Reason.OPENGL_MISSING);
	}

	@Override
	public void unloadLibrary() {
	}

	@Override
	public long createWindow(@Nullable String title, int width, int height, long flags) {
		return 0L;
	}

	@Override
	public GpuDevice createDevice(String applicationName, int applicationVersion, GpuDebugOptions debugOptions) throws BackendCreationException {
		throw new BackendCreationException("OpenGL backend is not supported in the browser", BackendCreationException.Reason.OPENGL_MISSING);
	}
}

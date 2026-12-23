package org.lwjgl.sdl;

import net.lax1dude.eaglercraft.v1_8.internal.PlatformRuntime;

public class SDLEvents {
	private static int emittedWidth = -1;
	private static int emittedHeight = -1;
	private static boolean pendingResize = false;
	private static boolean pendingFramebufferResize = false;

	private static int canvasWidth() {
		try {
			if (PlatformRuntime.canvas != null) {
				int w = PlatformRuntime.canvas.getWidth();
				if (w > 0) return w;
			}
		} catch (Throwable t) {}
		return 854;
	}

	private static int canvasHeight() {
		try {
			if (PlatformRuntime.canvas != null) {
				int h = PlatformRuntime.canvas.getHeight();
				if (h > 0) return h;
			}
		} catch (Throwable t) {}
		return 480;
	}

	public static boolean SDL_PollEvent(SDL_Event event) {
		if (event == null) return false;
		int w = canvasWidth();
		int h = canvasHeight();
		if (w != emittedWidth || h != emittedHeight) {
			emittedWidth = w;
			emittedHeight = h;
			pendingResize = true;
			pendingFramebufferResize = true;
		}
		if (pendingResize) {
			pendingResize = false;
			event.setWindow(518, w, h);
			return true;
		}
		if (pendingFramebufferResize) {
			pendingFramebufferResize = false;
			event.setWindow(519, w, h);
			return true;
		}
		return false;
	}

	public static void SDL_PumpEvents() {}
	public static void SDL_FlushEvents(int minType, int maxType) {}
	public static long SDL_GetWindowFromEvent(SDL_Event event) { return 1L; }
}

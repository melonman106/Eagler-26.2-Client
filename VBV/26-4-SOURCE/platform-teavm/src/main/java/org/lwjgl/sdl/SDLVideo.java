package org.lwjgl.sdl;

import java.nio.IntBuffer;
import net.lax1dude.eaglercraft.v1_8.internal.PlatformRuntime;
import org.lwjgl.PointerBuffer;

public class SDLVideo {
	public static final long SDL_WINDOW_FULLSCREEN = 1L;
	public static final long SDL_WINDOW_OPENGL = 2L;
	public static final long SDL_WINDOW_OCCLUDED = 4L;
	public static final long SDL_WINDOW_HIDDEN = 8L;
	public static final long SDL_WINDOW_BORDERLESS = 16L;
	public static final long SDL_WINDOW_RESIZABLE = 32L;
	public static final long SDL_WINDOW_MINIMIZED = 64L;
	public static final long SDL_WINDOW_MAXIMIZED = 128L;
	public static final long SDL_WINDOW_MOUSE_GRABBED = 256L;
	public static final long SDL_WINDOW_INPUT_FOCUS = 512L;
	public static final long SDL_WINDOW_MOUSE_FOCUS = 1024L;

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

	public static int SDL_GetPrimaryDisplay() { return 1; }
	public static String SDL_GetCurrentVideoDriver() { return "emscripten"; }
	public static IntBuffer SDL_GetDisplays() {
		IntBuffer b = IntBuffer.allocate(1);
		b.put(0, 1);
		return b;
	}
	public static int SDL_GetDisplayForWindow(long window) { return 1; }
	public static String SDL_GetDisplayName(int displayID) { return "Eaglercraft Display"; }
	public static boolean SDL_GetDisplayBounds(int displayID, SDL_Rect rect) {
		if (rect != null) rect.set(0, 0, canvasWidth(), canvasHeight());
		return true;
	}
	public static SDL_DisplayMode SDL_GetDesktopDisplayMode(int displayID) { return new SDL_DisplayMode(canvasWidth(), canvasHeight()); }
	public static SDL_DisplayMode SDL_GetCurrentDisplayMode(int displayID) { return new SDL_DisplayMode(canvasWidth(), canvasHeight()); }
	public static PointerBuffer SDL_GetFullscreenDisplayModes(int displayID) {
		PointerBuffer b = new PointerBuffer(1);
		b.put(0, 1L);
		return b;
	}
	public static boolean SDL_GetClosestFullscreenDisplayMode(int displayID, int w, int h, float refreshRate, boolean includeHighDensityModes, SDL_DisplayMode closest) {
		if (closest != null) closest.w(w).h(h).refresh_rate(refreshRate);
		return true;
	}
	public static SDL_DisplayMode SDL_GetWindowFullscreenMode(long window) { return null; }
	public static long SDL_GetWindowFlags(long window) { return 0L; }
	public static float SDL_GetWindowPixelDensity(long window) { return 1.0f; }
	public static boolean SDL_GetWindowPosition(long window, IntBuffer x, IntBuffer y) {
		if (x != null && x.capacity() > 0) x.put(0, 0);
		if (y != null && y.capacity() > 0) y.put(0, 0);
		return true;
	}
	public static boolean SDL_GetWindowSizeInPixels(long window, IntBuffer w, IntBuffer h) {
		if (w != null && w.capacity() > 0) w.put(0, canvasWidth());
		if (h != null && h.capacity() > 0) h.put(0, canvasHeight());
		return true;
	}
	public static boolean SDL_SetWindowMinimumSize(long window, int w, int h) { return true; }
	public static boolean SDL_SetWindowMaximumSize(long window, int w, int h) { return true; }
	public static boolean SDL_SetWindowSize(long window, int w, int h) { return true; }
	public static boolean SDL_SetWindowPosition(long window, int x, int y) { return true; }
	public static boolean SDL_SetWindowBordered(long window, boolean bordered) { return true; }
	public static boolean SDL_SetWindowFullscreen(long window, boolean fullscreen) { return true; }
	public static boolean SDL_SetWindowFullscreenMode(long window, SDL_DisplayMode mode) { return true; }
	public static boolean SDL_SetWindowMouseGrab(long window, boolean grabbed) { return true; }
	public static boolean SDL_SetWindowTitle(long window, CharSequence title) { return true; }
	public static boolean SDL_SetWindowIcon(long window, SDL_Surface icon) { return true; }
	public static boolean SDL_ShowWindow(long window) { return true; }
	public static boolean SDL_SyncWindow(long window) { return true; }
	public static boolean SDL_RestoreWindow(long window) { return true; }
	public static void SDL_DestroyWindow(long window) {}
	public static long SDL_CreateWindow(String title, int w, int h, long flags) { return 1L; }
}

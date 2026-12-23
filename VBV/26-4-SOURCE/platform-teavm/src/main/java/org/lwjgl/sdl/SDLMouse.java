package org.lwjgl.sdl;

import java.nio.FloatBuffer;

public class SDLMouse {
	public static int SDL_GetMouseState(FloatBuffer x, FloatBuffer y) {
		if (x != null && x.capacity() > 0) x.put(0, 0.0f);
		if (y != null && y.capacity() > 0) y.put(0, 0.0f);
		return 0;
	}
	public static int SDL_GetGlobalMouseState(FloatBuffer x, FloatBuffer y) {
		if (x != null && x.capacity() > 0) x.put(0, 0.0f);
		if (y != null && y.capacity() > 0) y.put(0, 0.0f);
		return 0;
	}
	public static boolean SDL_HideCursor() { return true; }
	public static boolean SDL_ShowCursor() { return true; }
	public static boolean SDL_CursorVisible() { return true; }
	public static void SDL_WarpMouseInWindow(long window, float x, float y) {}
	public static long SDL_CreateSystemCursor(int id) { return 1L; }
	public static long SDL_GetDefaultCursor() { return 1L; }
	public static long SDL_GetCursor() { return 1L; }
	public static boolean SDL_SetCursor(long cursor) { return true; }
	public static void SDL_DestroyCursor(long cursor) {}
	public static boolean SDL_SetWindowRelativeMouseMode(long window, boolean enabled) { return true; }
	public static boolean SDL_GetWindowRelativeMouseMode(long window) { return false; }
	public static boolean SDL_CaptureMouse(boolean enabled) { return true; }
}

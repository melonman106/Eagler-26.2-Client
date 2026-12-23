package org.lwjgl.sdl;

public class SDLError {
	public static String SDL_GetError() { return ""; }
	public static boolean SDL_ClearError() { return true; }
	public static boolean SDL_SetError(CharSequence message) { return true; }
	public static boolean SDL_OutOfMemory() { return false; }
}

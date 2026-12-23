package org.lwjgl.sdl;

public class SDLHints {
	public static boolean SDL_SetHint(CharSequence name, CharSequence value) { return true; }
	public static boolean SDL_ResetHint(CharSequence name) { return true; }
	public static void SDL_ResetHints() {}
	public static String SDL_GetHint(CharSequence name) { return null; }
}

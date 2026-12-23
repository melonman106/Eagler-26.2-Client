package org.lwjgl.sdl;

public class SDLInit {
	public static boolean SDL_Init(int flags) { return true; }
	public static boolean SDL_InitSubSystem(int flags) { return true; }
	public static void SDL_QuitSubSystem(int flags) {}
	public static int SDL_WasInit(int flags) { return flags; }
	public static void SDL_Quit() {}
	public static boolean SDL_IsMainThread() { return true; }
	public static boolean SDL_SetAppMetadataProperty(CharSequence name, CharSequence value) { return true; }
	public static boolean SDL_SetAppMetadata(CharSequence name, CharSequence version, CharSequence identifier) { return true; }
	public static String SDL_GetAppMetadataProperty(CharSequence name) { return null; }
}

package org.lwjgl.sdl;

import java.nio.IntBuffer;

public class SDLMessageBox {
	public static boolean SDL_ShowSimpleMessageBox(int flags, CharSequence title, CharSequence message, long window) { return true; }
	public static boolean SDL_ShowMessageBox(SDL_MessageBoxData data, IntBuffer buttonID) {
		if (buttonID != null && buttonID.capacity() > 0) buttonID.put(0, 1);
		return false;
	}
}

package org.lwjgl.sdl;

import java.nio.ByteBuffer;

public class SDLKeyboard {
	private static final ByteBuffer KEYBOARD_STATE = ByteBuffer.allocate(512);

	public static short SDL_GetModState() { return 0; }
	public static void SDL_SetModState(short modstate) {}
	public static int SDL_GetKeyFromScancode(int scancode, short modstate, boolean keycode) {
		return scancode >= 0 && scancode < 512 ? scancode : 0;
	}
	public static int SDL_GetScancodeFromKey(int key, java.nio.ShortBuffer modstate) {
		return key >= 0 && key < 512 ? key : 0;
	}
	public static String SDL_GetKeyName(int key) {
		if (key >= 4 && key <= 29) return String.valueOf((char) ('a' + key - 4));
		if (key >= 30 && key <= 38) return String.valueOf((char) ('1' + key - 30));
		if (key == 39) return "0";
		return key == 0 ? "" : "Key";
	}
	public static String SDL_GetScancodeName(int scancode) { return ""; }
	public static int SDL_GetKeyFromName(CharSequence name) { return 0; }
	public static int SDL_GetScancodeFromName(CharSequence name) { return 0; }
	public static ByteBuffer SDL_GetKeyboardState() { return KEYBOARD_STATE; }
	public static void eaglerSetKeyState(int scancode, boolean down) {
		if (scancode >= 0 && scancode < 512) KEYBOARD_STATE.put(scancode, (byte) (down ? 1 : 0));
	}
	public static void eaglerClearKeys() {
		for (int i = 0; i < 512; ++i) KEYBOARD_STATE.put(i, (byte) 0);
	}
	public static void SDL_ResetKeyboard() {}
	public static boolean SDL_StartTextInput(long window) { return true; }
	public static boolean SDL_StopTextInput(long window) { return true; }
	public static boolean SDL_ClearComposition(long window) { return true; }
	public static boolean SDL_SetTextInputArea(long window, SDL_Rect.Buffer rect, int cursor) { return true; }
	public static boolean SDL_TextInputActive(long window) { return false; }
}

package org.lwjgl.sdl;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import net.lax1dude.eaglercraft.v1_8.internal.PlatformApplication;

public class SDLClipboard {
	public static String SDL_GetClipboardText() {
		String s = PlatformApplication.getClipboard();
		return s == null ? "" : s;
	}
	public static boolean SDL_SetClipboardText(ByteBuffer text) {
		if (text == null) return false;
		int start = text.position();
		int end = start;
		while (end < text.limit() && text.get(end) != 0) ++end;
		byte[] data = new byte[end - start];
		for (int i = 0; i < data.length; ++i) data[i] = text.get(start + i);
		PlatformApplication.setClipboard(new String(data, StandardCharsets.UTF_8));
		return true;
	}
}

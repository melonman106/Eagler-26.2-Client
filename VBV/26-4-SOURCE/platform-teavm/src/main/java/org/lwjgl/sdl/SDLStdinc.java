package org.lwjgl.sdl;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import org.lwjgl.PointerBuffer;

public class SDLStdinc {
	public static ByteBuffer SDL_malloc(long size) { return ByteBuffer.allocate((int) size); }
	public static ByteBuffer SDL_calloc(long num, long size) { return ByteBuffer.allocate((int) (num * size)); }
	public static ByteBuffer SDL_realloc(ByteBuffer mem, long size) { return ByteBuffer.allocate((int) size); }
	public static void SDL_free(ByteBuffer mem) {}
	public static void SDL_free(IntBuffer mem) {}
	public static void SDL_free(LongBuffer mem) {}
	public static void SDL_free(PointerBuffer mem) {}
}

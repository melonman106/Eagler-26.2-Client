package org.lwjgl.sdl;

import java.nio.ByteBuffer;

public class SDLSurface {
	public static SDL_Surface SDL_CreateSurfaceFrom(int w, int h, int format, ByteBuffer pixels, int pitch) {
		return new SDL_Surface(w, h, format, pitch);
	}
	public static void SDL_DestroySurface(SDL_Surface surface) {}
	public static boolean SDL_AddSurfaceAlternateImage(SDL_Surface surface, SDL_Surface image) { return true; }
}

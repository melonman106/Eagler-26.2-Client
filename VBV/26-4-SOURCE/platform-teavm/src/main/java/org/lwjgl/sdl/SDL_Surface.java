package org.lwjgl.sdl;

import org.lwjgl.system.Struct;

public class SDL_Surface extends Struct {
	private int w, h, pitch, format;
	public SDL_Surface(int w, int h, int format, int pitch) { this.w = w; this.h = h; this.format = format; this.pitch = pitch; }
	public int w() { return w; }
	public int h() { return h; }
	public int pitch() { return pitch; }
	public int format() { return format; }
}

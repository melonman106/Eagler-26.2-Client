package org.lwjgl.sdl;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.Struct;

public class SDL_DisplayMode extends Struct {
	private int displayID = 1, format = 376840196, w = 854, h = 480;
	private float pixel_density = 1.0f, refresh_rate = 60.0f;
	public SDL_DisplayMode() {}
	public SDL_DisplayMode(int w, int h) { this.w = w; this.h = h; }
	public int displayID() { return displayID; }
	public int format() { return format; }
	public int w() { return w; }
	public int h() { return h; }
	public float pixel_density() { return pixel_density; }
	public float refresh_rate() { return refresh_rate; }
	public int refresh_rate_numerator() { return 60; }
	public int refresh_rate_denominator() { return 1; }
	public SDL_DisplayMode displayID(int v) { this.displayID = v; return this; }
	public SDL_DisplayMode format(int v) { this.format = v; return this; }
	public SDL_DisplayMode w(int v) { this.w = v; return this; }
	public SDL_DisplayMode h(int v) { this.h = v; return this; }
	public SDL_DisplayMode pixel_density(float v) { this.pixel_density = v; return this; }
	public SDL_DisplayMode refresh_rate(float v) { this.refresh_rate = v; return this; }
	public SDL_DisplayMode refresh_rate_numerator(int v) { return this; }
	public SDL_DisplayMode refresh_rate_denominator(int v) { return this; }
	public static SDL_DisplayMode malloc() { return new SDL_DisplayMode(); }
	public static SDL_DisplayMode calloc() { return new SDL_DisplayMode(); }
	public static SDL_DisplayMode create() { return new SDL_DisplayMode(); }
	public static SDL_DisplayMode create(long address) { return new SDL_DisplayMode(); }
	public static SDL_DisplayMode createSafe(long address) { return address == 0L ? null : new SDL_DisplayMode(); }
	public static SDL_DisplayMode malloc(MemoryStack stack) { return new SDL_DisplayMode(); }
	public static SDL_DisplayMode calloc(MemoryStack stack) { return new SDL_DisplayMode(); }
}

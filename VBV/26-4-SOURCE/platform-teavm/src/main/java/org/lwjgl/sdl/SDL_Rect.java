package org.lwjgl.sdl;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.Struct;

public class SDL_Rect extends Struct {
	private int x, y, w, h;
	public SDL_Rect() {}
	public SDL_Rect(int x, int y, int w, int h) { this.x = x; this.y = y; this.w = w; this.h = h; }
	public int x() { return x; }
	public int y() { return y; }
	public int w() { return w; }
	public int h() { return h; }
	public SDL_Rect x(int v) { this.x = v; return this; }
	public SDL_Rect y(int v) { this.y = v; return this; }
	public SDL_Rect w(int v) { this.w = v; return this; }
	public SDL_Rect h(int v) { this.h = v; return this; }
	public SDL_Rect set(int x, int y, int w, int h) { this.x = x; this.y = y; this.w = w; this.h = h; return this; }
	public static SDL_Rect malloc() { return new SDL_Rect(); }
	public static SDL_Rect calloc() { return new SDL_Rect(); }
	public static SDL_Rect create() { return new SDL_Rect(); }
	public static SDL_Rect create(long address) { return new SDL_Rect(); }
	public static SDL_Rect malloc(MemoryStack stack) { return new SDL_Rect(); }
	public static SDL_Rect calloc(MemoryStack stack) { return new SDL_Rect(); }
	public static Buffer malloc(int count) { return new Buffer(count); }
	public static Buffer calloc(int count) { return new Buffer(count); }
	public static Buffer malloc(int count, MemoryStack stack) { return new Buffer(count); }
	public static Buffer calloc(int count, MemoryStack stack) { return new Buffer(count); }

	public static class Buffer {
		private final SDL_Rect[] items;
		public Buffer(int count) {
			items = new SDL_Rect[count];
			for (int i = 0; i < count; ++i) items[i] = new SDL_Rect();
		}
		public SDL_Rect get(int index) { return items[index]; }
		public int x() { return items[0].x(); }
		public int y() { return items[0].y(); }
		public int w() { return items[0].w(); }
		public int h() { return items[0].h(); }
		public Buffer x(int v) { items[0].x(v); return this; }
		public Buffer y(int v) { items[0].y(v); return this; }
		public Buffer w(int v) { items[0].w(v); return this; }
		public Buffer h(int v) { items[0].h(v); return this; }
	}
}

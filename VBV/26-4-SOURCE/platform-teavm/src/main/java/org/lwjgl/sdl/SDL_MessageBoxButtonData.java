package org.lwjgl.sdl;

import java.nio.ByteBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.Struct;

public class SDL_MessageBoxButtonData extends Struct {
	private int flags, buttonID;
	private ByteBuffer text;
	public int flags() { return flags; }
	public int buttonID() { return buttonID; }
	public ByteBuffer text() { return text; }
	public SDL_MessageBoxButtonData flags(int v) { this.flags = v; return this; }
	public SDL_MessageBoxButtonData buttonID(int v) { this.buttonID = v; return this; }
	public SDL_MessageBoxButtonData text(ByteBuffer v) { this.text = v; return this; }
	public static SDL_MessageBoxButtonData malloc() { return new SDL_MessageBoxButtonData(); }
	public static SDL_MessageBoxButtonData calloc() { return new SDL_MessageBoxButtonData(); }
	public static SDL_MessageBoxButtonData malloc(MemoryStack stack) { return new SDL_MessageBoxButtonData(); }
	public static SDL_MessageBoxButtonData calloc(MemoryStack stack) { return new SDL_MessageBoxButtonData(); }
	public static Buffer malloc(int count) { return new Buffer(count); }
	public static Buffer calloc(int count) { return new Buffer(count); }
	public static Buffer malloc(int count, MemoryStack stack) { return new Buffer(count); }
	public static Buffer calloc(int count, MemoryStack stack) { return new Buffer(count); }

	public static class Buffer {
		private final SDL_MessageBoxButtonData[] items;
		public Buffer(int count) {
			items = new SDL_MessageBoxButtonData[count];
			for (int i = 0; i < count; ++i) items[i] = new SDL_MessageBoxButtonData();
		}
		public Struct get(int index) { return items[index]; }
		public SDL_MessageBoxButtonData get() { return items[0]; }
	}
}

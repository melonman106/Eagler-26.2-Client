package org.lwjgl.sdl;

import java.nio.ByteBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.Struct;

public class SDL_MessageBoxData extends Struct {
	private int flags, numbuttons;
	private long window;
	private ByteBuffer title, message;
	private SDL_MessageBoxButtonData.Buffer buttons;
	public SDL_MessageBoxData flags(int v) { this.flags = v; return this; }
	public SDL_MessageBoxData window(long v) { this.window = v; return this; }
	public SDL_MessageBoxData title(ByteBuffer v) { this.title = v; return this; }
	public SDL_MessageBoxData message(ByteBuffer v) { this.message = v; return this; }
	public SDL_MessageBoxData buttons(SDL_MessageBoxButtonData.Buffer v) { this.buttons = v; return this; }
	public static SDL_MessageBoxData malloc(MemoryStack stack) { return new SDL_MessageBoxData(); }
	public static SDL_MessageBoxData calloc(MemoryStack stack) { return new SDL_MessageBoxData(); }
}

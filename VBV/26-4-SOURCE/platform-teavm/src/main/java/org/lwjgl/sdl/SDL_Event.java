package org.lwjgl.sdl;

public class SDL_Event {
	private final SDL_KeyboardEvent key = new SDL_KeyboardEvent();
	private final SDL_MouseButtonEvent button = new SDL_MouseButtonEvent();
	private final SDL_MouseMotionEvent motion = new SDL_MouseMotionEvent();
	private final SDL_MouseWheelEvent wheel = new SDL_MouseWheelEvent();
	private final SDL_TextEditingEvent edit = new SDL_TextEditingEvent();
	private final SDL_TextInputEvent text = new SDL_TextInputEvent();
	private final SDL_DropEvent drop = new SDL_DropEvent();
	private final SDL_DisplayEvent display = new SDL_DisplayEvent();
	private final SDL_WindowEvent window = new SDL_WindowEvent();

	private int type;

	public static SDL_Event malloc() { return new SDL_Event(); }
	public static SDL_Event calloc() { return new SDL_Event(); }
	public int type() { return type; }
	void setWindow(final int eventType, final int data1, final int data2) {
		this.type = eventType;
		this.window.setData(data1, data2);
	}
	public void close() {}
	public SDL_KeyboardEvent key() { return key; }
	public SDL_MouseButtonEvent button() { return button; }
	public SDL_MouseMotionEvent motion() { return motion; }
	public SDL_MouseWheelEvent wheel() { return wheel; }
	public SDL_TextEditingEvent edit() { return edit; }
	public SDL_TextInputEvent text() { return text; }
	public SDL_DropEvent drop() { return drop; }
	public SDL_DisplayEvent display() { return display; }
	public SDL_WindowEvent window() { return window; }
}

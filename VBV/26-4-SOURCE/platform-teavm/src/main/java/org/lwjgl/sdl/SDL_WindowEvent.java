package org.lwjgl.sdl;

public class SDL_WindowEvent {
	private int data1;
	private int data2;

	public int data1() {
		return data1;
	}

	public int data2() {
		return data2;
	}

	void setData(final int data1, final int data2) {
		this.data1 = data1;
		this.data2 = data2;
	}
}

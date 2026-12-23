package org.lwjgl.sdl;
public interface SDL_LogOutputFunctionI {
	void invoke(long userdata, int category, int priority, long message);
}

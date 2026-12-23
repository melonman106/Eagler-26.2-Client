package org.lwjgl.sdl;
public abstract class SDL_LogOutputFunction implements SDL_LogOutputFunctionI {
	protected SDL_LogOutputFunction() {}
	public static SDL_LogOutputFunction create(final SDL_LogOutputFunctionI delegate) {
		return new SDL_LogOutputFunction() {
			@Override
			public void invoke(long userdata, int category, int priority, long message) {
				if (delegate != null) delegate.invoke(userdata, category, priority, message);
			}
		};
	}
}

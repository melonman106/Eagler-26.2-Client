package org.lwjgl.sdl;

import net.lax1dude.eaglercraft.v1_8.internal.PlatformRuntime;

public class SDLTimer {
	public static final int SDL_MS_PER_SECOND = 1000;
	public static final int SDL_US_PER_SECOND = 1000000;
	public static final long SDL_NS_PER_SECOND = 1000000000L;
	public static final int SDL_NS_PER_MS = 1000000;
	public static final int SDL_NS_PER_US = 1000;

	public static long SDL_GetTicks() { return (long) PlatformRuntime.steadyTimeMillisTeaVM(); }
	public static long SDL_GetTicksNS() { return (long) (PlatformRuntime.steadyTimeMillisTeaVM() * 1000000.0); }
	public static long SDL_GetPerformanceCounter() { return SDL_GetTicksNS(); }
	public static long SDL_GetPerformanceFrequency() { return SDL_NS_PER_SECOND; }
	public static void SDL_Delay(int ms) {}
	public static void SDL_DelayNS(long ns) {}
	public static void SDL_DelayPrecise(long ns) {}
}

package org.lwjgl.sdl;
public class SDLLog {
	public static final int SDL_LOG_CATEGORY_APPLICATION = 0;
	public static final int SDL_LOG_CATEGORY_ERROR = 1;
	public static final int SDL_LOG_CATEGORY_ASSERT = 2;
	public static final int SDL_LOG_CATEGORY_SYSTEM = 3;
	public static final int SDL_LOG_CATEGORY_AUDIO = 4;
	public static final int SDL_LOG_CATEGORY_VIDEO = 5;
	public static final int SDL_LOG_CATEGORY_RENDER = 6;
	public static final int SDL_LOG_CATEGORY_INPUT = 7;
	public static final int SDL_LOG_CATEGORY_TEST = 8;
	public static final int SDL_LOG_CATEGORY_GPU = 9;
	public static final int SDL_LOG_PRIORITY_INVALID = 0;
	public static final int SDL_LOG_PRIORITY_TRACE = 1;
	public static final int SDL_LOG_PRIORITY_VERBOSE = 2;
	public static final int SDL_LOG_PRIORITY_DEBUG = 3;
	public static final int SDL_LOG_PRIORITY_INFO = 4;
	public static final int SDL_LOG_PRIORITY_WARN = 5;
	public static final int SDL_LOG_PRIORITY_ERROR = 6;
	public static final int SDL_LOG_PRIORITY_CRITICAL = 7;
	public static void SDL_SetLogPriorities(int priority) {}
	public static void SDL_SetLogPriority(int category, int priority) {}
	public static int SDL_GetLogPriority(int category) { return SDL_LOG_PRIORITY_INFO; }
	public static void SDL_ResetLogPriorities() {}
	public static void SDL_SetLogOutputFunction(SDL_LogOutputFunctionI callback, long userdata) {}
	public static void SDL_Log(CharSequence message) {}
	public static void SDL_LogMessage(int category, int priority, CharSequence message) {}
}

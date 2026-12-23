package com.melonman106.vbvclient;

import net.minecraft.core.Holder;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.level.Level;

/**
 * Client-side only time and weather overrides for the Time &amp; Weather screen.
 *
 * <p>Nothing here sends a packet or a command. The overworld clock gets a local tick offset, and the
 * local rain and thunder levels can be replaced. The server and other players keep their own time
 * and weather. A new world starts with no override.</p>
 */
public final class VBVClientTimeWeather {
    public static final int WEATHER_CLEAR = 0;
    public static final int WEATHER_RAIN = 1;
    public static final int WEATHER_THUNDER = 2;

    private static long overworldTimeOffset;
    private static boolean timeOverridden;
    private static int weatherMode = -1;

    private VBVClientTimeWeather() {}

    /** Called from the ClientClockManager hook so the timelines and clock display see the local time. */
    public static long adjustClockTicks(final Holder<WorldClock> definition, final long serverTicks) {
        if (!timeOverridden || definition == null || !definition.is(WorldClocks.OVERWORLD)) {
            return serverTicks;
        }
        return serverTicks + overworldTimeOffset;
    }

    public static boolean hasOverride() {
        return timeOverridden || weatherMode >= 0;
    }

    /** Called when a connection opens, so each world starts with the server's real time and weather. */
    public static void onConnectionOpened() {
        clearState();
    }

    private static void clearState() {
        timeOverridden = false;
        overworldTimeOffset = 0L;
        weatherMode = -1;
    }

    /** Moves the local overworld clock to the given day time (0..23999) without contacting the server. */
    public static boolean setTime(final Level level, final int targetTicks) {
        if (level == null) {
            return false;
        }
        try {
            var clock = level.registryAccess().get(WorldClocks.OVERWORLD);
            if (clock.isEmpty()) {
                return false;
            }
            int target = Math.floorMod(targetTicks, 24000);
            long current = level.clockManager().getInstance(clock.get()).totalTicks();
            overworldTimeOffset += (long) target - Math.floorMod(current, 24000L);
            timeOverridden = true;
            refresh(level);
            return true;
        } catch (Throwable t) {
            System.err.println("[VBV Time & Weather] could not set the client time: " + t);
            return false;
        }
    }

    /** Replaces the local rain and thunder levels with the chosen client weather. */
    public static boolean setWeather(final Level level, final int mode) {
        if (level == null || !level.canHaveWeather()
            || mode < WEATHER_CLEAR || mode > WEATHER_THUNDER) {
            return false;
        }
        weatherMode = mode;
        refresh(level);
        return true;
    }

    /** Removes all client overrides, so the server's real time and weather show again. */
    public static void resetAll(final Level level) {
        clearState();
        refresh(level);
    }

    private static void refresh(final Level level) {
        if (level == null) {
            return;
        }
        try {
            level.environmentAttributes().invalidateTickCache();
            level.updateSkyBrightness();
        } catch (Throwable t) {
            // The next client tick refreshes sky light and attributes anyway.
            System.err.println("[VBV Time & Weather] could not refresh the local sky: " + t);
        }
    }

    /** Called from the ClientLevel rain hook. */
    public static float rainLevel(final Level level, final float vanilla) {
        if (weatherMode < 0 || !level.canHaveWeather()) {
            return vanilla;
        }
        return weatherMode == WEATHER_CLEAR ? 0.0F : 1.0F;
    }

    /** Called from the ClientLevel thunder hook. */
    public static float thunderLevel(final Level level, final float vanilla) {
        if (weatherMode < 0 || !level.canHaveWeather()) {
            return vanilla;
        }
        return weatherMode == WEATHER_THUNDER ? 1.0F : 0.0F;
    }
}

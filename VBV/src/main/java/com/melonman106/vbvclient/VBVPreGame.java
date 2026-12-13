package com.melonman106.vbvclient;

import java.util.LinkedHashSet;
import java.util.Set;
import org.teavm.jso.JSBody;

/**
 * Carries the pre-game launcher's choice into the game.
 *
 * <p>The launcher is a plain HTML page, so it cannot call the Java client. Its Play button writes
 * {@code instanceId|modId,modId,...} to {@code window.__vbvPreGameLaunch}. This class reads that
 * once, updates the named instance's built-in switches and starts the normal game boot.</p>
 */
public final class VBVPreGame {
    private VBVPreGame() {}

    @JSBody(script = "try { return typeof window.__vbvPreGameLaunch === 'string' ? window.__vbvPreGameLaunch : ''; } catch (e) { return ''; }")
    private static native String readLaunchChoice();

    @JSBody(script = "try { window.__vbvPreGameLaunch = null; } catch (e) {}")
    private static native void clearLaunchChoice();

    /** Reads the launcher choice once. A missing or malformed value changes nothing. */
    public static void apply() {
        String raw;
        try {
            raw = readLaunchChoice();
        } catch (Throwable t) {
            return;
        }
        if (raw == null || raw.isEmpty()) return;
        try {
            applyRaw(raw);
            clearLaunchChoice();
        } catch (Throwable t) {
            System.err.println("[VBV Launcher] could not apply the pre-game choice: " + t);
        }
    }

    /** Parses {@code instance|id,id,...}. Package-private so a plain-JVM smoke test can cover it. */
    static void applyRaw(String raw) {
        if (raw == null) return;
        int split = raw.indexOf('|');
        if (split < 0) return;
        String instanceId = raw.substring(0, split).trim();
        Set<String> builtins = new LinkedHashSet<>();
        String list = raw.substring(split + 1);
        for (String id : list.split(",")) {
            String clean = id.trim();
            if (!clean.isEmpty()) builtins.add(clean);
        }
        VBVInstances.applyLauncherChoice(instanceId, builtins);
    }
}

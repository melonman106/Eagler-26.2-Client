package com.melonman106.vbvclient;

import java.util.LinkedHashSet;
import java.util.Set;

import com.melonman106.vbvclient.mods.ModStore;
import org.teavm.jso.JSBody;

/**
 * Carries the pre-game launcher's choice into the game.
 *
 * <p>The launcher is a plain HTML page, so it cannot call the Java client. Its Play button writes
 * {@code instanceId|builtinId,builtinId|importedId,importedId} to
 * {@code window.__vbvPreGameLaunch}. Built-in switches are live, so the client applies them once it
 * starts. Imported mods are registered much earlier, while the registries are filled, so
 * {@link #applyImportedBeforeLoad(ModStore)} writes those switches to the mod store from
 * {@code ModBootstrap} before it plans the mod list.</p>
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

    /**
     * Writes the launcher's imported-mod switches to the store before {@code ModBootstrap} plans
     * this start. The store is read after this, so a switch changes what loads in this boot.
     */
    public static void applyImportedBeforeLoad(ModStore store) {
        if (store == null) return;
        Set<String> imported = importedIds(readLaunchChoice());
        if (imported == null) return;
        try {
            for (ModStore.Installed mod : store.installed()) {
                boolean wanted = imported.contains(mod.id());
                if (mod.enabled() != wanted) {
                    store.setEnabled(mod.id(), wanted);
                }
            }
        } catch (Throwable t) {
            System.err.println("[VBV Launcher] imported mod switches could not be applied: " + t);
        }
    }

    /** Parses the built-in part and updates the named instance. Package-private for a plain-JVM test. */
    static void applyRaw(String raw) {
        if (raw == null) return;
        String[] parts = raw.split("\\|", -1);
        if (parts.length < 2) return;
        String instanceId = parts[0].trim();
        Set<String> builtins = splitIds(parts[1]);
        VBVInstances.applyLauncherChoice(instanceId, builtins);
    }

    /** The imported ids in {@code instance|builtins|imported}, or null for the old two-part form. */
    static Set<String> importedIds(String raw) {
        if (raw == null) return null;
        String[] parts = raw.split("\\|", -1);
        return parts.length > 2 ? splitIds(parts[2]) : null;
    }

    private static Set<String> splitIds(String list) {
        Set<String> out = new LinkedHashSet<>();
        if (list == null) return out;
        for (String id : list.split(",")) {
            String clean = id.trim();
            if (!clean.isEmpty()) out.add(clean);
        }
        return out;
    }
}

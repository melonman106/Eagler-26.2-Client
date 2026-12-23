package com.melonman106.vbvclient;

import java.util.LinkedHashSet;
import java.util.Set;

import com.melonman106.vbvclient.mods.ModStore;
import org.teavm.jso.JSBody;

/**
 * Carries the pre-game launcher's choice into the game.
 *
 * <p>The launcher is a plain HTML page, so it cannot call the Java client. Its Play button writes
 * {@code instanceId|builtinId,builtinId|importedId,importedId|flags} to
 * {@code window.__vbvPreGameLaunch}. The flags say which lists are authoritative: bit 1 (value 1)
 * for the built-in switches, bit 2 (value 2) for the imported switches and bit 4 (value 4) for
 * built-in edits ({@code id:1} on, {@code id:0} off) made on an older profile whose live list the
 * page does not know yet. The page sets a bit only when it has the switch list, so a copy saved
 * by the launcher cannot turn a mod off. A value without the flags part comes from an older page;
 * both lists are applied, as before. Built-in
 * switches are live, so the client applies them once it starts. Imported mods are registered much
 * earlier, while the registries are filled, so {@link #applyImportedBeforeLoad(ModStore)} writes
 * those switches to the mod store from {@code ModBootstrap} before it plans the mod list.</p>
 */
public final class VBVPreGame {
    private static final int BUILTINS = 1;
    private static final int IMPORTED = 2;
    /** The built-ins field lists only switches changed on the page, as {@code id:1} or {@code id:0}. */
    private static final int BUILTINS_DELTA = 4;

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
        int flags = flags(parts);
        if (parts.length >= 4 && (flags & BUILTINS_DELTA) != 0) {
            // An older profile has no saved live list yet: apply only what the player changed on the page.
            Set<String> wanted = new LinkedHashSet<>(VBVInstances.clientBuiltins());
            applyBuiltinEdits(wanted, parts[1]);
            VBVInstances.applyLauncherChoice(instanceId, wanted);
            return;
        }
        boolean builtinsKnown = parts.length < 4 || (flags & BUILTINS) != 0;
        VBVInstances.applyLauncherChoice(instanceId, builtinsKnown ? splitIds(parts[1]) : null);
    }

    /** Applies {@code id:1} (on) and {@code id:0} (off) edits to a copy of the live switches. */
    private static void applyBuiltinEdits(Set<String> wanted, String list) {
        if (list == null) return;
        for (String entry : list.split(",")) {
            String clean = entry.trim();
            if (clean.isEmpty()) continue;
            String[] pair = clean.split(":", -1);
            if (pair.length != 2) continue;
            String id = pair[0].trim();
            if (!VBVModToggles.canToggle(id)) continue;
            String state = pair[1].trim();
            if ("1".equals(state) || "true".equals(state)) wanted.add(id);
            else if ("0".equals(state) || "false".equals(state)) wanted.remove(id);
        }
    }

    /**
     * The imported ids in {@code instance|builtins|imported|flags}, or null when the launcher did
     * not send an authoritative imported list (including the old two-part form).
     */
    static Set<String> importedIds(String raw) {
        if (raw == null) return null;
        String[] parts = raw.split("\\|", -1);
        if (parts.length < 3) return null;
        if (parts.length >= 4 && (flags(parts) & IMPORTED) == 0) return null;
        return splitIds(parts[2]);
    }

    private static int flags(String[] parts) {
        if (parts.length < 4) return 0;
        try {
            return Integer.parseInt(parts[3].trim());
        } catch (RuntimeException ignored) {
            return 0;
        }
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

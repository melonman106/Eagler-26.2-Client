package com.melonman106.vbvclient;

import java.util.HashSet;
import java.util.Set;

/**
 * On/off state for the resource packs bundled from {@code ModsPack/}. A disabled pack is omitted
 * from the pack repository on the next resource reload, so the game stops reading its files
 * without any files being removed or rewritten.
 */
public final class VBVEmbeddedPacks {
    private static final Set<String> DISABLED = new HashSet<>();
    private static boolean loaded;

    private VBVEmbeddedPacks() {}

    public static synchronized VBVEmbeddedPack[] all() {
        return VBVGeneratedPackMods.packs();
    }

    public static synchronized boolean isPackId(String id) {
        if (id == null) return false;
        for (VBVEmbeddedPack pack : all()) {
            if (pack != null && id.equals(pack.id())) return true;
        }
        return false;
    }

    public static synchronized boolean isEnabled(String id) {
        ensureLoaded();
        return id != null && !DISABLED.contains(id);
    }

    public static synchronized void setEnabled(String id, boolean enabled) {
        if (id == null) return;
        ensureLoaded();
        if (enabled) DISABLED.remove(id);
        else DISABLED.add(id);
    }

    /** Reads the disabled ids saved in the config store. Unknown or missing ids mean "enabled". */
    public static synchronized void loadFromConfig(String csv) {
        DISABLED.clear();
        if (csv != null) {
            for (String part : csv.split(",")) {
                String id = part.trim();
                if (!id.isEmpty()) DISABLED.add(id);
            }
        }
        loaded = true;
    }

    /** Saves the disabled ids in registry order so the config value is stable. */
    public static synchronized String disabledCsv() {
        ensureLoaded();
        StringBuilder out = new StringBuilder();
        for (VBVEmbeddedPack pack : all()) {
            if (pack == null || !DISABLED.contains(pack.id())) continue;
            if (out.length() > 0) out.append(',');
            out.append(pack.id());
        }
        return out.toString();
    }

    private static void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        try {
            loadFromConfig(VBVConfigStore.readString("packs.disabled", ""));
        } catch (Throwable ignored) {
            // Keep every pack enabled when the config store is not ready yet.
        }
    }
}

package com.melonman106.vbvclient.mods;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The live half of {@link ModInterop}: the values the loaded mods publish (and change while playing) and the one place
 * that raises an interop channel.
 *
 * <p>Values start from {@code interop.json} and are then stored in the mod store's {@code state.json} under
 * {@code "interop"}, so a counter survives a reload. A mod may only write its own values, which {@link ModInterop#owns}
 * enforces both when the action is parsed and here. Everything is bounded: a number is clamped to the range
 * {@link ModEvents} accepts and text is cut to 128 characters.</p>
 *
 * <p>No game classes are used here, so the store and the merge rule are checked on a plain JVM.</p>
 */
public final class ModInteropRuntime {
    public static final double MAX_NUMBER = 1.0E6;
    private static final int MAX_PERSISTED = 512;

    private static final ModInterop.Values VALUES = new ModInterop.Values();
    private static final long SAVE_INTERVAL_MS = 5000L;
    private static boolean loaded;
    private static boolean dirty;
    private static long lastSaveAt;

    private ModInteropRuntime() {}

    /** Merges every loaded mod's published values; the stored state then overrides them. Called once per start-up. */
    public static synchronized void load(List<ModPackage> mods) {
        if (loaded) return;
        loaded = true;
        VALUES.all().clear();
        for (ModPackage pkg : mods) {
            if (pkg.interop == null) continue;
            for (ModInterop.Value value : pkg.interop.values()) VALUES.putAll(value);
        }
        ModStore store = ModPlatform.store();
        if (store == null) return;
        try {
            for (Map.Entry<String, Double> entry : store.interopNumbers().entrySet()) {
                ModInterop.Value base = VALUES.get(entry.getKey());
                String modId = entry.getKey().contains(":") ? entry.getKey().substring(0, entry.getKey().indexOf(':')) : "";
                VALUES.putAll(new ModInterop.Value(entry.getKey(), base == null ? modId : base.modId(),
                    entry.getValue(), base == null ? null : base.text(), false, 'n'));
            }
            for (Map.Entry<String, String> entry : store.interopText().entrySet()) {
                ModInterop.Value base = VALUES.get(entry.getKey());
                String modId = entry.getKey().contains(":") ? entry.getKey().substring(0, entry.getKey().indexOf(':')) : "";
                VALUES.putAll(new ModInterop.Value(entry.getKey(), base == null ? modId : base.modId(), 0, entry.getValue(),
                    false, 't'));
            }
        } catch (Throwable t) {
            System.err.println("[VBV mods] the stored interop values could not be read: " + t);
        }
    }

    /** Only values, no mods: used by tests and by a session without mods. */
    public static synchronized void loadEmpty() {
        loaded = true;
        VALUES.all().clear();
    }

    /** The published values (a live view; {@link #get} and {@link #set} are the safe way in). */
    public static ModInterop.Values values() {
        return VALUES;
    }

    /** A value as a number, or {@code fallback} when it is not published or is text. */
    public static double number(String key, double fallback) {
        ModInterop.Value value = VALUES.get(key);
        return value == null || !value.isNumber() ? fallback : value.number();
    }

    /** A value as text (numbers and flags included), or "" when it is not published. */
    public static String text(String key) {
        ModInterop.Value value = VALUES.get(key);
        return value == null ? "" : value.asText();
    }

    /**
     * Sets or adds to one of {@code modId}'s own values. Returns false (and changes nothing) when the key belongs to
     * another mod or the mod did not publish it, so a mod cannot invent state under someone else's name.
     */
    public static synchronized boolean write(String modId, String key, double amount, boolean add) {
        if (!ModInterop.owns(modId, key)) return false;
        String id = ModInterop.resolve(modId, key).toLowerCase(Locale.ROOT);
        ModInterop.Value existing = VALUES.get(id);
        double base = existing == null || !existing.isNumber() ? 0.0 : existing.number();
        double value = add ? base + amount : amount;
        if (Double.isNaN(value) || Double.isInfinite(value)) return false;
        value = Math.max(-MAX_NUMBER, Math.min(MAX_NUMBER, value));
        VALUES.putAll(new ModInterop.Value(id, modId, value, null, false, 'n'));
        dirty = true;
        flushIfDirty();
        return true;
    }

    /**
     * Writes the changed numbers to the mod store, at most once every five seconds. Called after a write and from the
     * frame path ({@link ModHud#render}), so a value a server or a mod changes survives a reload without a disk write
     * per action.
     */
    public static synchronized void flushIfDirty() {
        if (!dirty) return;
        long now = System.currentTimeMillis();
        if (lastSaveAt != 0 && now - lastSaveAt < SAVE_INTERVAL_MS) return;
        ModStore store = ModPlatform.store();
        if (store == null) return;
        if (store.saveInterop(changedNumbers())) {
            dirty = false;
            lastSaveAt = now;
        }
    }

    /** The values that changed since the last save (the store writes them once in a while, not per action). */
    public static synchronized Map<String, Double> changedNumbers() {
        if (!dirty) return Map.of();
        Map<String, Double> out = new LinkedHashMap<>();
        for (Map.Entry<String, ModInterop.Value> entry : VALUES.all().entrySet()) {
            ModInterop.Value value = entry.getValue();
            if (!value.isNumber()) continue;
            if (!ModInterop.owns(value.modId(), value.key())) continue;
            out.put(entry.getKey(), value.number());
            if (out.size() >= MAX_PERSISTED) break;
        }
        return out;
    }

    /** Marks the values as saved. */
    public static synchronized void saved() {
        dirty = false;
    }

    /** Puts the values a mod published back to what its interop.json said (a fresh world). */
    public static synchronized void reset(List<ModPackage> mods) {
        VALUES.all().clear();
        for (ModPackage pkg : mods) {
            if (pkg.interop == null) continue;
            for (ModInterop.Value value : pkg.interop.values()) VALUES.putAll(value);
        }
        dirty = true;
    }
}

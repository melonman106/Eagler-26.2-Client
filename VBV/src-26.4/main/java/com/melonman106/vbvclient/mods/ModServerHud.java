package com.melonman106.vbvclient.mods;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The HUD panels a server pushed through {@code vbvclient:mod_data}. The game draws them above the hotbar like a mod's
 * own {@code content.json} panel, but the text comes from the server.
 *
 * <p>A panel is kept until the server sends a new one for the same mod or {@value #LIFETIME_MS} milliseconds pass without
 * an update, so a server that stops talking (or a player who leaves) does not leave a stale panel on screen. A server
 * cannot push a panel into a mod that did not list {@code "hud"} in its {@code info.json} {@code "server"} list.</p>
 */
public final class ModServerHud {
    /** A panel disappears when no update arrives for this long. */
    public static final long LIFETIME_MS = 30_000L;
    private static final int MAX_LINES = ModServerMessages.MAX_HUD_LINES;

    /** One panel: who sent it, its heading and its lines, and when it last arrived. */
    public record Panel(String modId, String title, List<String> lines, long at) {}

    private static final Map<String, Panel> PANELS = new LinkedHashMap<>();

    private ModServerHud() {}

    /** Replaces the panel of one mod. Called on the render thread. */
    public static synchronized void set(String modId, String title, List<String> lines) {
        List<String> copy = new ArrayList<>();
        for (int i = 0; i < lines.size() && i < MAX_LINES; i++) copy.add(lines.get(i));
        PANELS.put(modId, new Panel(modId, title, Collections.unmodifiableList(copy), System.currentTimeMillis()));
    }

    /** Removes a mod's panel (the server sent {@code clear}). */
    public static synchronized void clear(String modId) {
        PANELS.remove(modId);
    }

    /** The panels that are still fresh, in the order the server first sent them. */
    public static synchronized List<Panel> active() {
        long now = System.currentTimeMillis();
        PANELS.entrySet().removeIf(entry -> now - entry.getValue().at() > LIFETIME_MS);
        return Collections.unmodifiableList(new ArrayList<>(PANELS.values()));
    }

    /** Drops every panel (a new world, or leaving a server). */
    public static synchronized void clearAll() {
        PANELS.clear();
    }

    /** How many panels are showing (for the details page and tests). */
    public static synchronized int count() {
        return PANELS.size();
    }
}

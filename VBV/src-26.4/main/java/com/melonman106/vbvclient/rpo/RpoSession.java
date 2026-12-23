package com.melonman106.vbvclient.rpo;

import java.util.List;

/**
 * One pack's options while the player is editing them. Changes are made on the values at once, written to storage a
 * moment after the last change (and when a screen closes), and the resources are reloaded once when the player leaves
 * the pack's top screen if something that needs a reload changed. The reload does not depend on the selected flag:
 * the pack may have been switched on after this session opened.
 */
public final class RpoSession {
    /** Ticks (20 a second) to wait after the last change before writing it. */
    private static final int WRITE_DELAY = 10;

    private final String title;
    private final String repositoryId;
    private final RpoPacks.Info info;
    private final boolean selected;
    private boolean dirty;
    private boolean needsReload;
    private boolean writeFailed;
    private int idle;
    private String saveError = "";

    public RpoSession(String title, String repositoryId, RpoPacks.Info info, boolean selected) {
        this.title = title;
        this.repositoryId = repositoryId;
        this.info = info;
        this.selected = selected;
    }

    public String title() {
        return title;
    }

    /** The pack's id in the game's resource pack list. */
    public String repositoryId() {
        return repositoryId;
    }

    public RpoPacks.Info info() {
        return info;
    }

    public boolean selected() {
        return selected;
    }

    public boolean usable() {
        return info.usable();
    }

    public RpoPack pack() {
        return info.pack();
    }

    public RpoConfig config() {
        return info.pack().config();
    }

    public RpoValues values() {
        return info.values();
    }

    public List<String> problems() {
        return info.problems();
    }

    /** Remembers that an option changed; null means "everything" (a reset or a preset). */
    public void changed(RpoConfig.Entry entry) {
        dirty = true;
        writeFailed = false;
        idle = 0;
        if (entry == null || entry.reloadsResources()) needsReload = true;
    }

    /** Called every tick by the open screen: writes the change once the player has stopped for a moment. */
    public void tick() {
        if (dirty && !writeFailed && ++idle >= WRITE_DELAY) flush();
    }

    /** Writes unsaved changes now. A failure is remembered in {@link #saveError()} and not retried until the next change. */
    public void flush() {
        if (!dirty) return;
        if (RpoStore.save(values())) {
            dirty = false;
            saveError = "";
        } else {
            writeFailed = true;
            saveError = "The change could not be saved (browser storage may be full or blocked).";
        }
    }

    public String saveError() {
        return saveError;
    }

    /**
     * True when leaving should reload the resource packs. A changed option is enough: the pack may
     * have been switched on from the resource-pack screen after this session was opened, and the
     * old selected flag would then suppress the reload that makes the setting visible.
     */
    public boolean reloadNeeded() {
        return needsReload;
    }

    /** Called when the reload was started, so entering the pack's options again does not reload twice. */
    public void reloadStarted() {
        needsReload = false;
    }
}

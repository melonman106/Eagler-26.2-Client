package com.melonman106.vbvclient;

import java.util.Calendar;
import java.util.Locale;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The Worlds page of the storage area: world backups in the folder, and per-server pack sets.
 *
 * <p>Backups are written by {@link VBVWorldBackup} when a singleplayer world closes, and on demand with the
 * button here. A restore always lands in a new world folder, so it cannot overwrite a world that is already
 * there. The Server packs page captures the packs selected right now for that server and applies them on
 * the next join.</p>
 */
public final class VBVWorldsScreen extends Screen {
    private static final int MAX_ROWS = 5;
    private final Screen parent;
    private int tab;
    private VBVWorldFiles.Archive[] archives = new VBVWorldFiles.Archive[0];
    private String[] profiles = new String[0];
    private String note = "";
    private String lastStatus = "";
    private int generation = -1;

    public VBVWorldsScreen(Screen parent) {
        super(Component.literal("World Backups"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        rebuild();
    }

    /**
     * Called from the game tick: the folder scan is asynchronous and a restore finishes in the
     * background, so the rows and the line follow their real state instead of the one at the click.
     */
    void tickFromGame() {
        String live = tab == 0 ? VBVWorldBackup.status() : VBVServerPacks.status();
        if (!live.equals(lastStatus)) {
            lastStatus = live;
            note = "";
            rebuild();
            return;
        }
        if (tab != 0) return;
        if (VBVWorldFiles.generation() != generation) rebuild();
    }

    private void rebuild() {
        clearWidgets();
        generation = VBVWorldFiles.generation();
        addRenderableWidget(Button.builder(Component.literal((tab == 0 ? "■ " : "") + "WORLDS"),
            button -> { tab = 0; note = ""; rebuild(); }).bounds(width / 2 - 155, 46, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal((tab == 1 ? "■ " : "") + "SERVER PACKS"),
            button -> { tab = 1; note = ""; rebuild(); }).bounds(width / 2 - 50, 46, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("BACK"), button -> VBVNav.open(parent))
            .bounds(width / 2 + 55, 46, 100, 20).build());
        profiles = VBVStorage.profiles();
        if (tab == 0) buildWorlds();
        else buildPacks();
        addRenderableWidget(Button.builder(Component.literal("DONE"), button -> VBVNav.open(parent))
            .bounds(width / 2 - 100, height - 30, 200, 20).build());
    }

    private void buildWorlds() {
        archives = VBVWorldFiles.list();
        VBVWorldFiles.refresh();
        addRenderableWidget(Button.builder(Component.literal("BACK UP MY WORLD"),
            button -> { VBVWorldBackup.backUpLastPlayed(); note = VBVWorldBackup.status(); archives = VBVWorldFiles.list(); rebuild(); })
            .bounds(width / 2 - 155, 72, 150, 20).build());
        addRenderableWidget(Button.builder(Component.literal("REFRESH"),
            button -> { archives = VBVWorldFiles.list(); note = ""; rebuild(); })
            .bounds(width / 2 + 5, 72, 150, 20).build());
        int shown = Math.min(archives.length, MAX_ROWS);
        for (int i = 0; i < shown; i++) {
            VBVWorldFiles.Archive archive = archives[i];
            int y = 102 + i * 24;
            addRenderableWidget(Button.builder(Component.literal(trim(archive.name(), 34) + "  •  " + size(archive.size()) + "  •  " + when(archive.at())),
                button -> { note = "Restore " + archive.name() + "?"; })
                .bounds(width / 2 - 155, y, 190, 20).build());
            addRenderableWidget(Button.builder(Component.literal("RESTORE"),
                button -> { VBVWorldBackup.restore(archive.name()); note = VBVWorldBackup.status(); })
                .bounds(width / 2 + 40, y, 72, 20).build());
            addRenderableWidget(Button.builder(Component.literal("DELETE"),
                button -> {
                    VBVWorldFiles.delete(archive.name());
                    archives = VBVWorldFiles.list();
                    note = "Deleted " + archive.name() + ".";
                    rebuild();
                })
                .bounds(width / 2 + 117, y, 72, 20).build());
        }
    }

    private void buildPacks() {
        int shown = Math.min(profiles.length, MAX_ROWS);
        for (int i = 0; i < shown; i++) {
            String[] fields = profiles[i].split("\\t", -1);
            if (fields.length < 2) continue;
            String name = fields[0];
            String address = fields[1];
            int y = 102 + i * 24;
            addRenderableWidget(Button.builder(Component.literal(trim(name, 22) + "  •  " + trim(address, 22)),
                button -> note = "Profile " + name + " (" + address + ")")
                .bounds(width / 2 - 155, y, 160, 20).build());
            addRenderableWidget(Button.builder(Component.literal("SAVE PACKS"),
                button -> { VBVServerPacks.capture(address); note = VBVServerPacks.status(); })
                .bounds(width / 2 + 10, y, 84, 20).build());
            addRenderableWidget(Button.builder(Component.literal("APPLY"),
                button -> { VBVServerPacks.applyFor(address); note = VBVServerPacks.status(); })
                .bounds(width / 2 + 99, y, 50, 20).build());
            addRenderableWidget(Button.builder(Component.literal("FOLDER"),
                button -> { VBVServerPacks.importServerFolder(address); note = VBVServerPacks.status(); })
                .bounds(width / 2 + 154, y, 66, 20).build());
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        super.extractRenderState(graphics);
        String title = tab == 0 ? "WORLD BACKUPS" : "SERVER PACKS";
        graphics.text(font, title, width / 2 - font.width(title) / 2, 24, 0xFFFFFFFF, true);
        String folder = VBVWorldFiles.connected() ? "Folder: " + VBVStorage.folderName() : "No storage folder is connected";
        graphics.text(font, folder, width / 2 - font.width(folder) / 2, 88, VBVWorldFiles.connected() ? 0xFF55FF55 : 0xFFFFD27A, false);
        if (tab == 0) {
            if (archives.length == 0) {
                String empty;
                if (!VBVWorldFiles.connected()) empty = "Connect a folder in Storage, then leave a world to back it up.";
                else if ("working".equals(VBVWorldFiles.scanState())) empty = "Reading Worlds/ from the folder...";
                else empty = "No world backups yet. Leave a singleplayer world and one is written here.";
                graphics.text(font, empty, width / 2 - font.width(empty) / 2, 108, 0xFF888888, false);
            }
            String hint = "A backup runs when you leave a world. A restore makes a new world; nothing is overwritten.";
            graphics.text(font, hint, width / 2 - font.width(hint) / 2, height - 56, 0xFFAAAAAA, false);
        } else {
            String hint = "FOLDER queues Resource Packs/Servers/<address>/ zips for the game importer.";
            graphics.text(font, hint, width / 2 - font.width(hint) / 2, height - 56, 0xFFAAAAAA, false);
            if (profiles.length == 0) {
                String empty = "No server profiles yet. Make one in Storage > Profiles.";
                graphics.text(font, empty, width / 2 - font.width(empty) / 2, 108, 0xFF888888, false);
            }
        }
        String line = note.isEmpty() ? (tab == 0 ? VBVWorldBackup.status() : VBVServerPacks.status()) : note;
        graphics.text(font, trim(line, 96), width / 2 - Math.min(160, font.width(trim(line, 96)) / 2), height - 46, 0xFFFFD27A, false);
    }

    @Override
    public void onClose() {
        VBVNav.open(parent);
    }

    private static String trim(String text, int max) {
        if (text == null) return "";
        return text.length() > max ? text.substring(0, Math.max(0, max - 3)) + "..." : text;
    }

    private static String size(long bytes) {
        if (bytes <= 0) return "0 KB";
        long kb = (bytes + 1023) / 1024;
        return kb >= 1024 ? String.format(Locale.ROOT, "%.1f MB", kb / 1024.0D) : kb + " KB";
    }

    private static String when(long at) {
        if (at <= 0) return "unknown";
        Calendar time = Calendar.getInstance();
        time.setTimeInMillis(at);
        return String.format(Locale.ROOT, "%04d-%02d-%02d %02d:%02d",
            time.get(Calendar.YEAR), time.get(Calendar.MONTH) + 1, time.get(Calendar.DAY_OF_MONTH),
            time.get(Calendar.HOUR_OF_DAY), time.get(Calendar.MINUTE));
    }
}

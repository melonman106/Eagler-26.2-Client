package com.melonman106.vbvclient;

import com.melonman106.vbvclient.mods.ModPlatform;
import com.melonman106.vbvclient.mods.ModStore;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Modrinth-styled launcher: dark cards, a green accent, a left navigation rail and named instances.
 *
 * <p>It owns the on/off switches now. The Mods screen only lists the mods that are on, so switching a mod off
 * here makes it disappear there. Built-ins change at once; imported mods are registered at start-up, so changing
 * one shows a Reload button. Instances store those switches together (for example PvP or Shaders).</p>
 *
 * <p>The web page opens the pre-game launcher before the game boots. This screen is the in-game manager, opened
 * from the Mods screen's Launcher button, the Imported Mods screen or the Modded Settings Tools page.</p>
 */
public final class VBVModrinthLauncherScreen extends Screen {
    public enum Page {
        HOME("Home"), INSTANCES("Instances"), MODS("Mods"), STORAGE("Storage"), SETTINGS("Settings");
        final String label;
        Page(String label) { this.label = label; }
    }

    private static final int GREEN = 0xFF1BD96A;
    private static final int BG = 0xFF0F1419;
    private static final int SIDEBAR = 0xFF151B22;
    private static final int CARD = 0xFF1A2027;
    private static final int CARD_EDGE = 0xFF2A323B;
    private static final int TEXT = 0xFFF2F5F7;
    private static final int DIM = 0xFF9BA6B2;
    private static final int RED = 0xFFFF7B7B;

    private final Screen parent;
    private Page page;
    private int sidebarW;
    private int contentX;
    private int contentRight;
    private int contentY;
    private int contentBottom;
    private int modPage;
    private int instancePage;
    private String status = "";
    private boolean statusGood;
    private boolean reloadNeeded;
    private String confirmDelete = "";
    private EditBox nameBox;
    private final List<Hot> hots = new ArrayList<>();
    private final List<ModRow> modRows = new ArrayList<>();

    private record Hot(int x, int y, int w, int h, Runnable action) {}
    private record ModRow(String id, String name, boolean imported, boolean enabled, boolean toggleable) {}

    public VBVModrinthLauncherScreen(Screen parent, Page page) {
        super(Component.literal("VBV Launcher"));
        this.parent = parent;
        this.page = page == null ? Page.HOME : page;
    }

    public VBVModrinthLauncherScreen(Screen parent) {
        this(parent, Page.HOME);
    }

    // ------------------------------------------------------------------ frame

    @Override
    protected void init() {
        super.init();
        VBVClient.init();
        VBVInstances.load();
        computeLayout();
        rebuild();
    }

    private void computeLayout() {
        sidebarW = Math.max(88, Math.min(126, width / 4));
        contentX = sidebarW + 16;
        contentRight = width - 14;
        contentY = 52;
        contentBottom = height - 34;
    }

    private void rebuild() {
        clearWidgets();
        hots.clear();
        if (page == Page.INSTANCES) buildInstances();
        else if (page == Page.MODS) buildMods();
        else if (page == Page.STORAGE) buildStorage();
        else if (page == Page.SETTINGS) buildSettings();
        else buildHome();
    }

    private void switchPage(Page next) {
        if (next == page) return;
        page = next;
        status = "";
        reloadNeeded = false;
        confirmDelete = "";
        rebuild();
    }

    private void addAction(int x, int y, int w, int h, String label, Tone tone, Runnable action) {
        addRenderableWidget(new FlatButton(x, y, w, h, label, tone, button -> action.run()));
    }

    private int buttonH() { return height < 220 ? 16 : 18; }

    // ------------------------------------------------------------------ pages

    private void buildHome() {
        int y = contentY + 26;
        int cardH = Math.min(88, Math.max(64, contentBottom - y - 52));
        int cardW = contentRight - contentX;
        int gap = 4;
        int actionW = Math.max(30, (cardW - 12 - gap * 2) / 3);
        boolean reload = reloadNeeded || VBVInstances.importedPending();
        addAction(contentX + 6, y + cardH - 28, actionW, buttonH(), reload ? "RELOAD" : "PLAY",
            reload ? Tone.RED : Tone.GREEN, reload ? ModPlatform::reloadPage : this::play);
        addAction(contentX + 6 + actionW + gap, y + cardH - 28, actionW, buttonH(),
            cardW < 160 ? "SETS" : "INSTANCES", Tone.DARK, () -> switchPage(Page.INSTANCES));
        addAction(contentX + 6 + (actionW + gap) * 2, y + cardH - 28, actionW, buttonH(), "MODS", Tone.DARK,
            () -> switchPage(Page.MODS));
        int quickY = y + cardH + 16;
        if (quickY + buttonH() <= contentBottom) {
            int quickW = Math.max(52, (cardW - 16) / 3);
            addAction(contentX, quickY, quickW, buttonH(), "IMPORT", Tone.DARK,
                () -> VBVNav.open(new VBVImportedModsScreen(this)));
            addAction(contentX + quickW + 8, quickY, quickW, buttonH(), "STORAGE", Tone.DARK,
                VBVStorage::chooseFolder);
            addAction(contentX + (quickW + 8) * 2, quickY, quickW, buttonH(), "EXTRAS", Tone.DARK,
                () -> VBVNav.open(new VBVLauncherScreen(this)));
        }
    }

    private void buildInstances() {
        nameBox = new EditBox(font, contentX, contentY + 18, Math.max(40, contentRight - contentX - 74), buttonH(),
            Component.literal("New instance name"));
        nameBox.setValue("New Instance");
        addRenderableWidget(nameBox);
        addAction(contentRight - 66, contentY + 18, 66, buttonH(), "CREATE", Tone.GREEN, this::createInstance);

        List<VBVInstances.Instance> instances = VBVInstances.all();
        int rowH = height < 220 ? 24 : 34;
        int top = contentY + 48;
        int perPage = Math.max(1, (contentBottom - top - 20) / rowH);
        int maxPage = Math.max(0, (instances.size() - 1) / perPage);
        instancePage = Math.max(0, Math.min(instancePage, maxPage));
        int start = instancePage * perPage;
        VBVInstances.Instance active = VBVInstances.active();
        for (int i = 0; i < perPage; i++) {
            int index = start + i;
            if (index >= instances.size()) break;
            VBVInstances.Instance instance = instances.get(index);
            int ry = top + i * rowH;
            boolean current = instance.id.equals(active.id);
            int useW = Math.min(58, Math.max(34, (contentRight - contentX - 8) / 3));
            int delW = useW;
            addAction(contentRight - useW - delW - 8, ry + 4, useW, Math.min(16, buttonH()),
                current ? "ACTIVE" : "USE", current ? Tone.GREEN : Tone.DARK, () -> useInstance(instance));
            addAction(contentRight - delW, ry + 4, delW, Math.min(16, buttonH()),
                confirmDelete.equals(instance.id) ? "SURE?" : "DELETE", Tone.RED, () -> deleteInstance(instance));
        }
        if (instances.size() > perPage) {
            addAction(contentX, contentBottom - 20, 34, 16, "<", Tone.DARK, () -> {
                instancePage = Math.max(0, instancePage - 1); rebuild();
            });
            addAction(contentX + 40, contentBottom - 20, 34, 16, ">", Tone.DARK, () -> {
                instancePage = Math.min(maxPage, instancePage + 1); rebuild();
            });
        }
    }

    private void buildMods() {
        buildModRows();
        int rowH = 24;
        int top = contentY + 38;
        int perPage = Math.max(1, (contentBottom - top - 34) / rowH);
        int maxPage = Math.max(0, (modRows.size() - 1) / perPage);
        modPage = Math.max(0, Math.min(modPage, maxPage));
        int start = modPage * perPage;
        for (int i = 0; i < perPage; i++) {
            int index = start + i;
            if (index >= modRows.size()) break;
            ModRow row = modRows.get(index);
            int y = top + i * rowH;
            if (row.toggleable) {
                addAction(contentRight - 66, y + 3, 62, 16, row.enabled ? "ON" : "OFF",
                    row.enabled ? Tone.GREEN : Tone.DARK, () -> toggleMod(row));
            }
        }
        if (modRows.size() > perPage) {
            addAction(contentX, contentBottom - 26, 34, 16, "<", Tone.DARK, () -> {
                modPage = Math.max(0, modPage - 1); rebuild();
            });
            addAction(contentX + 40, contentBottom - 26, 34, 16, ">", Tone.DARK, () -> {
                modPage = Math.min(maxPage, modPage + 1); rebuild();
            });
        }
        if (reloadNeeded || VBVInstances.importedPending()) addAction(contentRight - 92, contentBottom - 26, 92, 16,
            "RELOAD", Tone.RED, ModPlatform::reloadPage);
    }

    private void buildStorage() {
        int y = contentY + 26;
        int half = Math.max(40, (contentRight - contentX - 8) / 2);
        addAction(contentX, y, half, buttonH(), "FOLDER", Tone.GREEN, VBVStorage::chooseFolder);
        addAction(contentX + half + 8, y, half, buttonH(), "RECONNECT", Tone.DARK, VBVStorage::reconnect);
        addAction(contentX, y + 26, half, buttonH(), "IMPORT", Tone.DARK,
            () -> VBVNav.open(new VBVImportedModsScreen(this)));
        addAction(contentX + half + 8, y + 26, half, buttonH(), "TOOLS", Tone.DARK,
            () -> VBVNav.open(new VBVStorageScreen(this)));
    }

    private void buildSettings() {
        int y = contentY + 26;
        int w = Math.min(150, contentRight - contentX);
        addAction(contentX, y, w, buttonH(), "MODDED SETTINGS", Tone.DARK,
            () -> VBVNav.open(new VBVModdedSettingsScreen(this)));
        addAction(contentX, y + 26, w, buttonH(), contentRight - contentX < 140 ? "EXTRAS" : "EXTRAS (SKIN, FRIENDS)",
            Tone.DARK, () -> VBVNav.open(new VBVLauncherScreen(this)));
        addAction(contentX, y + 52, w, buttonH(), "MAIN MENU", Tone.GREEN, this::mainMenu);
    }

    private void buildModRows() {
        modRows.clear();
        Set<String> seen = new HashSet<>();
        List<VBVModInfo> builtins = new ArrayList<>();
        for (VBVModInfo info : VBVClient.getMods()) {
            if (info.resourcePackMod()) continue;
            if (!seen.add(info.id())) continue;
            builtins.add(info);
        }
        builtins.sort(Comparator.comparing(VBVModInfo::name, String.CASE_INSENSITIVE_ORDER));
        for (VBVModInfo info : builtins) {
            boolean can = VBVModToggles.canToggle(info.id());
            modRows.add(new ModRow(info.id(), info.name(), false, can && VBVModToggles.isEnabled(info.id()), can));
        }
        ModStore store = ModPlatform.store();
        if (store != null) {
            List<ModStore.Installed> imported = new ArrayList<>(store.installed());
            imported.sort(Comparator.comparing(mod -> mod.pkg() != null ? mod.pkg().manifest.name : mod.id(),
                String.CASE_INSENSITIVE_ORDER));
            for (ModStore.Installed mod : imported) {
                if (!seen.add(mod.id())) continue;
                String name = mod.pkg() != null ? mod.pkg().manifest.name : mod.id();
                boolean on = VBVInstances.active().imported.contains(mod.id());
                modRows.add(new ModRow(mod.id(), name, true, on, true));
            }
        }
    }

    // ------------------------------------------------------------------ actions

    private void play() {
        VBVInstances.Applied applied = VBVInstances.applyActive();
        if (applied.importedChanged) {
            reloadNeeded = true;
            status = "Imported mods changed. Reload to apply them.";
            statusGood = false;
            rebuild();
            return;
        }
        if (applied.failed) {
            status = "Some switches could not be saved.";
            statusGood = false;
            rebuild();
            return;
        }
        VBVNav.open(new VBVDungeonsTitleScreen());
    }

    private void useInstance(VBVInstances.Instance instance) {
        VBVInstances.setActive(instance.id);
        VBVInstances.Applied applied = VBVInstances.applyActive();
        reloadNeeded = applied.importedChanged;
        status = applied.importedChanged ? "Instance switched. Reload to apply imported mods."
            : applied.failed ? "Instance switched, but some switches could not be saved."
            : "Instance switched: " + instance.name;
        statusGood = !applied.importedChanged && !applied.failed;
        confirmDelete = "";
        rebuild();
    }

    private void createInstance() {
        String name = nameBox == null ? "" : nameBox.getValue();
        VBVInstances.create(name);
        status = "Instance created from the active mod set.";
        statusGood = true;
        rebuild();
    }

    private void deleteInstance(VBVInstances.Instance instance) {
        if (!confirmDelete.equals(instance.id)) {
            confirmDelete = instance.id;
            status = "Press DELETE again to remove " + instance.name + ".";
            statusGood = false;
            rebuild();
            return;
        }
        boolean wasActive = VBVInstances.active().id.equals(instance.id);
        if (!VBVInstances.delete(instance.id)) {
            status = "The last instance cannot be deleted.";
            statusGood = false;
        } else if (wasActive) {
            // The fallback instance must match the live switches, not just the saved active id.
            VBVInstances.Applied applied = VBVInstances.applyActive();
            reloadNeeded = applied.importedChanged;
            status = applied.importedChanged ? "Instance removed. Reload to apply imported mods."
                : applied.failed ? "Instance removed, but some switches could not be saved."
                : "Instance removed. The first remaining instance is active.";
            statusGood = !applied.importedChanged && !applied.failed;
        } else {
            status = "Instance removed.";
            statusGood = true;
        }
        confirmDelete = "";
        rebuild();
    }

    private void toggleMod(ModRow row) {
        if (row.imported) {
            reloadNeeded |= VBVInstances.setImported(row.id, !row.enabled);
            status = "Imported mod switched. Reload to apply it.";
            statusGood = false;
        } else {
            VBVInstances.setBuiltin(row.id, !row.enabled);
            status = row.name + (row.enabled ? " switched off." : " switched on.");
            statusGood = true;
        }
        rebuild();
    }

    private void mainMenu() {
        VBVNav.open(new VBVDungeonsTitleScreen());
    }

    // ------------------------------------------------------------------ draw

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (graphics.guiWidth() != width || graphics.guiHeight() != height) {
            this.init(graphics.guiWidth(), graphics.guiHeight());
        }
        hots.clear();

        graphics.fill(0, 0, width, height, BG);
        graphics.fill(0, 0, width, 2, GREEN);
        drawSidebar(graphics);
        drawHeader(graphics);

        switch (page) {
            case HOME -> drawHome(graphics);
            case INSTANCES -> drawInstances(graphics);
            case MODS -> drawMods(graphics);
            case STORAGE -> drawStorage(graphics);
            case SETTINGS -> drawSettings(graphics);
        }
        if (!status.isEmpty()) {
            graphics.text(font, VBVUi.fit(font, status, contentRight - contentX), contentX, contentY - 6,
                statusGood ? GREEN : 0xFFFFB86B, false);
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private void drawSidebar(GuiGraphicsExtractor graphics) {
        graphics.fill(0, 0, sidebarW, height, SIDEBAR);
        graphics.fill(sidebarW - 1, 0, sidebarW, height, 0xFF0B0F13);
        int logoY = 16;
        graphics.text(font, "VBV", 14, logoY, GREEN, true);
        graphics.text(font, "LAUNCHER", 14, logoY + 12, TEXT, true);
        int y = 64;
        int navGap = Math.max(18, Math.min(26, (height - 120) / 5));
        for (Page item : Page.values()) {
            boolean active = item == page;
            if (active) {
                graphics.fill(0, y - 3, 3, y + 19, GREEN);
                graphics.fill(3, y - 3, sidebarW - 1, y + 19, 0xFF19251E);
            }
            graphics.text(font, item.label, 14, y + 2, active ? GREEN : DIM, active);
            hots.add(new Hot(0, y - 3, sidebarW, 22, () -> switchPage(item)));
            y += navGap;
        }
        if (height >= 220) {
            int bottom = height - 48;
            graphics.fill(12, bottom - 9, sidebarW - 12, bottom - 8, 0xFF2A323B);
            graphics.text(font, "EXTRAS", 14, bottom, DIM, false);
            hots.add(new Hot(0, bottom - 4, sidebarW, 16, () -> VBVNav.open(new VBVLauncherScreen(this))));
            graphics.text(font, "MAIN MENU", 14, bottom + 18, DIM, false);
            hots.add(new Hot(0, bottom + 14, sidebarW, 16, this::mainMenu));
        }
    }

    private void drawHeader(GuiGraphicsExtractor graphics) {
        String title = switch (page) {
            case HOME -> "Launcher";
            case INSTANCES -> "Instances";
            case MODS -> "Mods";
            case STORAGE -> "Storage";
            case SETTINGS -> "Settings";
        };
        graphics.text(font, title, contentX, 16, TEXT, true);
        graphics.fill(contentX, 30, contentRight, 31, 0xFF2A323B);
        String subtitle = switch (page) {
            case HOME -> "Manage your mod set, then press Play.";
            case INSTANCES -> "Each instance remembers its own mod switches.";
            case MODS -> "Switches here. The Mods menu shows only the mods that are on.";
            case STORAGE -> "Choose the computer folder VBV uses, or import a mod zip.";
            case SETTINGS -> "Client settings and the older Extras pages.";
        };
        graphics.text(font, VBVUi.fit(font, subtitle, contentRight - contentX), contentX, 36, DIM, false);
    }

    private void drawHome(GuiGraphicsExtractor graphics) {
        int y = contentY + 26;
        int cardH = Math.min(88, Math.max(64, contentBottom - y - 52));
        card(graphics, contentX, y, contentRight - contentX, cardH, true);
        VBVInstances.Instance active = VBVInstances.active();
        graphics.text(font, "ACTIVE INSTANCE", contentX + 14, y + 10, GREEN, false);
        graphics.text(font, VBVUi.fit(font, active.name, contentRight - contentX - 28), contentX + 14, y + 24, TEXT, true);
        boolean reload = reloadNeeded || VBVInstances.importedPending();
        if (cardH >= 72) {
            if (reload) {
                graphics.text(font, VBVUi.fit(font, "Reload to apply imported changes.", contentRight - contentX - 28),
                    contentX + 14, y + 38, 0xFFFFB86B, false);
            } else {
                String count = active.builtinCount() + " built-in · " + active.importedCount() + " imported";
                graphics.text(font, count, contentX + 14, y + 38, DIM, false);
            }
        }
        int quickY = y + cardH + 16;
        if (quickY + buttonH() <= contentBottom) {
            graphics.text(font, "Quick actions", contentX, y + cardH + 4, DIM, false);
        }
    }

    private void drawInstances(GuiGraphicsExtractor graphics) {
        List<VBVInstances.Instance> instances = VBVInstances.all();
        int rowH = height < 220 ? 24 : 34;
        int top = contentY + 48;
        int perPage = Math.max(1, (contentBottom - top - 20) / rowH);
        instancePage = Math.max(0, Math.min(instancePage, Math.max(0, (instances.size() - 1) / perPage)));
        int start = instancePage * perPage;
        VBVInstances.Instance active = VBVInstances.active();
        for (int i = 0; i < perPage; i++) {
            int index = start + i;
            if (index >= instances.size()) break;
            VBVInstances.Instance instance = instances.get(index);
            int ry = top + i * rowH;
            boolean current = instance.id.equals(active.id);
            card(graphics, contentX, ry, contentRight - contentX, rowH - 4, current);
            int useW = Math.min(58, Math.max(34, (contentRight - contentX - 8) / 3));
            int nameW = Math.max(20, contentRight - contentX - useW * 2 - 24);
            graphics.text(font, VBVUi.fit(font, instance.name, nameW), contentX + 12, ry + 6,
                current ? GREEN : TEXT, true);
            if (contentRight - contentX >= 160) {
                graphics.text(font, VBVUi.fit(font,
                    instance.builtinCount() + " built-in · " + instance.importedCount() + " imported", nameW),
                    contentX + 12, ry + 18, DIM, false);
            }
        }
        if (instances.size() <= perPage) {
            graphics.text(font, "Create a named set from the active switches.", contentX, contentBottom - 14, DIM, false);
        }
    }

    private void drawMods(GuiGraphicsExtractor graphics) {
        VBVInstances.Instance active = VBVInstances.active();
        graphics.text(font, "Instance: " + active.name, contentX, contentY + 14, GREEN, false);
        String info = modRows.size() + " mods · " + VBVInstances.active().builtinCount() + " built-in on";
        graphics.text(font, info, contentX, contentY + 24, DIM, false);
        int rowH = 24;
        int top = contentY + 38;
        int perPage = Math.max(1, (contentBottom - top - 34) / rowH);
        modPage = Math.max(0, Math.min(modPage, Math.max(0, (modRows.size() - 1) / perPage)));
        int start = modPage * perPage;
        for (int i = 0; i < perPage; i++) {
            int index = start + i;
            if (index >= modRows.size()) break;
            ModRow row = modRows.get(index);
            int y = top + i * rowH;
            card(graphics, contentX, y, contentRight - contentX, rowH - 4, row.enabled && !row.imported);
            graphics.text(font, VBVUi.fit(font, row.name, contentRight - contentX - 82), contentX + 10, y + 5,
                row.enabled ? TEXT : DIM, false);
            String kind = row.imported ? "Imported" : row.toggleable ? "Built-in" : "Always on";
            graphics.text(font, kind, contentX + 10, y + 15, row.imported ? 0xFF7FB3FF : DIM, false);
            if (!row.toggleable) {
                graphics.text(font, "ALWAYS", contentRight - 60, y + 8, DIM, false);
            }
        }
        if (modRows.isEmpty()) {
            graphics.text(font, "No mods found. Import a zip from Storage.", contentX, top + 8, DIM, false);
        }
        if (modRows.size() > perPage) {
            graphics.text(font, (modPage + 1) + "/" + (maxPage() + 1), contentX + 82, contentBottom - 22, DIM, false);
        }
    }

    private int maxPage() {
        int rowH = 24;
        int top = contentY + 38;
        int perPage = Math.max(1, (contentBottom - top - 34) / rowH);
        return Math.max(0, (modRows.size() - 1) / perPage);
    }

    private void drawStorage(GuiGraphicsExtractor graphics) {
        int y = contentY + 26;
        boolean connected = VBVStorage.connected();
        card(graphics, contentX, y - 20, contentRight - contentX, 18, connected);
        graphics.text(font, connected ? "CONNECTED: " + VBVStorage.folderName() : "NO STORAGE FOLDER CONNECTED",
            contentX + 10, y - 14, connected ? GREEN : 0xFFFFB86B, false);
        graphics.text(font, "Import, remove and allow imported mods in the Imported Mods screen.",
            contentX, y + 58, DIM, false);
    }

    private void drawSettings(GuiGraphicsExtractor graphics) {
        int y = contentY + 26 + 78;
        if (y + 9 <= contentBottom) {
            graphics.text(font, VBVUi.fit(font, "Menu Style, keybinds, shader packs and diagnostics live in Modded Settings.",
                contentRight - contentX), contentX, y, DIM, false);
        }
    }

    private void card(GuiGraphicsExtractor graphics, int x, int y, int w, int h, boolean green) {
        if (w <= 0 || h <= 0) return;
        graphics.fill(x, y, x + w, y + h, CARD);
        graphics.outline(x, y, w, h, green ? GREEN : CARD_EDGE);
        if (green) graphics.fill(x, y, x + 2, y + h, GREEN);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent click, boolean doubleClick) {
        if (super.mouseClicked(click, doubleClick)) return true;
        for (Hot hot : hots) {
            if (click.x() >= hot.x && click.x() < hot.x + hot.w && click.y() >= hot.y && click.y() < hot.y + hot.h) {
                hot.action.run();
                return true;
            }
        }
        return false;
    }

    @Override
    public void onClose() {
        if (parent != null) VBVNav.open(parent);
        else mainMenu();
    }

    // ------------------------------------------------------------------ widget

    private enum Tone { GREEN, DARK, RED }

    /** Small flat button in the launcher's own green/dark palette. */
    private static final class FlatButton extends Button {
        private final Tone tone;

        FlatButton(int x, int y, int w, int h, String label, Tone tone, Button.OnPress press) {
            super(x, y, w, h, Component.literal(label), press, DEFAULT_NARRATION);
            this.tone = tone;
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            int w = getWidth();
            int h = getHeight();
            boolean hover = isHoveredOrFocused();
            int fill = tone == Tone.GREEN ? GREEN : tone == Tone.RED ? 0xFF3B2026 : 0xFF1A2027;
            int edge = tone == Tone.GREEN ? 0xFF7BF2B0 : tone == Tone.RED ? 0xFF8F414A : 0xFF34404B;
            if (hover) fill = tone == Tone.GREEN ? 0xFF38E982 : tone == Tone.RED ? 0xFF522A32 : 0xFF24303A;
            graphics.fill(x, y, x + w, y + h, fill);
            graphics.outline(x, y, w, h, edge);
            Font font = Minecraft.getInstance().font;
            String label = getMessage().getString();
            int color = tone == Tone.GREEN ? 0xFF07120B : tone == Tone.RED ? 0xFFFFC2C2 : TEXT;
            graphics.text(font, VBVUi.fit(font, label, Math.max(1, w - 6)),
                x + Math.max(3, (w - font.width(VBVUi.fit(font, label, Math.max(1, w - 6)))) / 2),
                y + (h - font.lineHeight) / 2 + 1, color, false);
        }
    }
}

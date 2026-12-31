package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.tabs.MenuTabBar;
import net.minecraft.client.gui.components.tabs.Tab;
import net.minecraft.client.gui.components.tabs.TabManager;
import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.layouts.Layout;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/**
 * "Modded Settings", reached from the Options menu. Holds VBV's own client settings that do not
 * belong in vanilla's video or controls screens.
 *
 * <p>The screen uses the same tab bar as the Create World screen: transparent, slightly raised
 * tabs over a header separator, with the selected one joined to the page below. The page itself
 * stays transparent, so the menu background continues under the controls.</p>
 */
public final class VBVModdedSettingsScreen extends Screen {
    private static final int TEXT_DIM = 0xFFB8B0A0;
    private static final int ERROR = 0xFFFF6B6B;
    private static final int COPY_LABEL_TICKS = 40;
    private static final String GITHUB_URL = "https://github.com/" + VBVNotifications.REPO;
    private static final String DISCORD_URL = "https://discord.gg/dfrAzB4QHt";

    /** One page of settings, in tab order. */
    private enum Page {
        PERFORMANCE("Performance"),
        VISUALS("Visuals"),
        UI("UI"),
        TOOLS("Tools");

        final String label;

        Page(String label) {
            this.label = label;
        }
    }

    /** Reopens on the page that was open last; the Create World tabs always start at the first. */
    private static Page lastPage = Page.PERFORMANCE;

    private final Screen parent;
    private Page page;

    private TabManager tabManager;
    private MenuTabBar tabBar;
    private PageTab performanceTab;
    private PageTab visualsTab;
    private PageTab interfaceTab;
    private PageTab toolsTab;
    private Button doneButton;

    private Button menuStyleButton;
    private Button lodButton;
    private Button cullingButton;
    private Button meterButton;
    private Button autoQualityButton;
    private Button lowEndButton;
    private Button longViewButton;
    private Button ghostButton;
    private Button copyReportButton;
    private int copyLabelTicks;

    public VBVModdedSettingsScreen(Screen parent) {
        super(Component.literal("Modded Settings"));
        this.parent = parent;
        this.page = lastPage;
    }

    // ------------------------------------------------------------------ tabs

    @Override
    protected void init() {
        super.init();
        performanceTab = new PageTab(Page.PERFORMANCE);
        buildPerformance(performanceTab);
        visualsTab = new PageTab(Page.VISUALS);
        buildVisuals(visualsTab);
        interfaceTab = new PageTab(Page.UI);
        buildInterface(interfaceTab);
        toolsTab = new PageTab(Page.TOOLS);
        buildTools(toolsTab);
        PageTab[] pages = {performanceTab, visualsTab, interfaceTab, toolsTab};

        tabManager = new TabManager(this::addRenderableWidget, this::removeWidget,
            tab -> {
                if (tab instanceof PageTab) {
                    page = ((PageTab) tab).page;
                    lastPage = page;
                }
            },
            tab -> {});
        tabBar = MenuTabBar.builder(tabManager, width)
            .addTab(Component.literal(Page.PERFORMANCE.label), performanceTab)
            .addTab(Component.literal(Page.VISUALS.label), visualsTab)
            .addTab(Component.literal(Page.UI.label), interfaceTab)
            .addTab(Component.literal(Page.TOOLS.label), toolsTab).build();
        addRenderableWidget(tabBar);
        tabManager.setCurrentTab(pages[page.ordinal()], false);
        tabBar.arrangeElements(width);
        int top = tabBar.getRectangle().bottom();
        tabManager.setTabArea(new ScreenRectangle(0, top, width, height - top));

        addDoneButton();
    }

    private void addDoneButton() {
        int doneH = height < 210 ? 16 : 20;
        int doneW = Math.min(200, width - 16);
        doneButton = Button.builder(Component.literal("Done"), button -> onClose())
            .bounds(width / 2 - doneW / 2, height - doneH - (height < 210 ? 4 : 7), doneW, doneH).build();
        addRenderableWidget(doneButton);
    }

    @Override
    protected void repositionElements() {
        super.repositionElements();
        if (tabBar != null && tabManager != null) {
            tabBar.arrangeElements(width);
            int top = tabBar.getRectangle().bottom();
            tabManager.setTabArea(new ScreenRectangle(0, top, width, height - top));
        }
        if (doneButton != null) {
            int doneH = height < 210 ? 16 : 20;
            int doneW = Math.min(200, width - 16);
            doneButton.setX(width / 2 - doneW / 2);
            doneButton.setY(height - doneH - (height < 210 ? 4 : 7));
            doneButton.setWidth(doneW);
            doneButton.setHeight(doneH);
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        // Ctrl+Tab and Ctrl+Shift+Tab move between the tabs, as on the Create World screen.
        if (tabBar != null && tabBar.keyPressed(event)) return true;
        return super.keyPressed(event);
    }

    @Override
    public void tick() {
        super.tick();
        if (copyLabelTicks > 0 && --copyLabelTicks == 0 && copyReportButton != null) {
            copyReportButton.setMessage(Component.literal("Copy Perf Report"));
        }
    }

    /**
     * A page of the tab bar: it owns its widgets, notes and layout. The bar adds the widgets to
     * the screen and removes the old page's widgets, so a page that is not shown cannot be clicked.
     */
    private final class PageTab implements Tab {
        private final Page page;
        private final List<AbstractWidget> children = new ArrayList<>();
        private final List<String> notes = new ArrayList<>();
        /** Filled by {@link #layoutPage}; only this tab's values are used for drawing. */
        private int noteX;
        private int noteY;
        private int noteMax;
        private int noteWidth;
        // Tab requires a layout; this screen places its controls itself, so the grid stays empty.
        private final Layout layout = new GridLayout();

        private PageTab(Page page) {
            this.page = page;
        }

        @Override
        public Component getTabExtraNarration() {
            return Component.empty();
        }

        @Override
        public void visitChildren(Consumer<AbstractWidget> childrenConsumer) {
            for (AbstractWidget child : children) {
                childrenConsumer.accept(child);
            }
        }

        @Override
        public void doLayout(ScreenRectangle area) {
            layoutPage(this);
        }

        @Override
        public Layout getLayout() {
            return layout;
        }
    }

    // -------------------------------------------------------------- controls

    private void buildPerformance(PageTab tab) {
        lodButton = addButton(tab, lodLabel(), button -> {
            VBVLod.cycle(1);
            VBVConfigStore.saveAll();
            refreshLabels();
        });
        cullingButton = addButton(tab, cullingLabel(), button -> {
            VBVEntityCulling.toggle();
            VBVConfigStore.saveAll();
            refreshLabels();
        });
        meterButton = addButton(tab, meterLabel(), button -> {
            VBVPerf.toggleMeter();
            VBVConfigStore.saveAll();
            refreshLabels();
        });
        autoQualityButton = addButton(tab, autoQualityLabel(), button -> {
            VBVAdaptive.toggle();
            VBVConfigStore.saveAll();
            refreshLabels();
        });
        lowEndButton = addButton(tab, lowEndLabel(), button -> {
            VBVPerf.applyLowEndMode();
            refreshLabels();
        });
        longViewButton = addButton(tab, longViewLabel(), button -> {
            VBVPerf.applyLongViewMode();
            refreshLabels();
        });
        copyReportButton = addButton(tab, "Copy Perf Report", button -> {
            VBVPerf.copyReport();
            button.setMessage(Component.literal("Copied!"));
            copyLabelTicks = COPY_LABEL_TICKS;
        });
    }

    private void buildVisuals(PageTab tab) {
        addButton(tab, "Shader Packs...", button -> VBVNav.open(new VBVShaderPackScreen(this)));
    }

    private void buildInterface(PageTab tab) {
        menuStyleButton = addButton(tab, menuStyleLabel(), button -> {
            VBVMenuStyle.cycle();
            VBVConfigStore.saveAll();
            refreshLabels();
        });
        addButton(tab, "Menu Colour...", button ->
            VBVNav.open(new VBVLauncherScreen(this, VBVLauncherScreen.Tab.APPEARANCE)));
        addButton(tab, "Keybinds...", button -> VBVNav.open(new VBVKeybindConfigScreen(this)));
    }

    private void buildTools(PageTab tab) {
        addButton(tab, "Mod Settings...", button -> VBVNav.open(new VBVModsScreen(this)));
        addButton(tab, "Schematics...", button -> VBVNav.open(new VBVLitematicaScreen(this)));
        ghostButton = addButton(tab, ghostLabel(), button -> {
            VBVLitematica.toggleGhost();
            button.setMessage(ghostLabel());
        });
        ghostButton.active = VBVLitematica.hasSchematic();
        addButton(tab, "Time & Weather...", button -> VBVNav.open(new VBVTimeWeatherScreen(this)))
            .setTooltip(Tooltip.create(Component.literal("Change the time and weather on your client only. The server and other players do not change.")));
        addButton(tab, "Diagnostics...", button -> VBVNav.open(new VBVDiagnosticsScreen(this)));
        addLink(tab, "GitHub Repo", GITHUB_URL);
        addLink(tab, "Join Discord", DISCORD_URL);
    }

    /** A Tools button that opens an external page; the tooltip shows the full address. */
    private void addLink(PageTab tab, String label, String url) {
        addButton(tab, label, button -> VBVNotifications.openUrl(url))
            .setTooltip(Tooltip.create(Component.literal(url)));
    }

    private Button addButton(PageTab tab, String label, Button.OnPress press) {
        return addButton(tab, Component.literal(label), press);
    }

    private Button addButton(PageTab tab, Component label, Button.OnPress press) {
        Button button = Button.builder(label, press).bounds(0, 0, 1, 1).build();
        tab.children.add(button);
        return button;
    }

    /** Keeps every switch's label in step when a profile changes more than one setting. */
    private void refreshLabels() {
        if (menuStyleButton != null) menuStyleButton.setMessage(menuStyleLabel());
        if (lodButton != null) lodButton.setMessage(lodLabel());
        if (cullingButton != null) cullingButton.setMessage(cullingLabel());
        if (meterButton != null) meterButton.setMessage(meterLabel());
        if (autoQualityButton != null) autoQualityButton.setMessage(autoQualityLabel());
        if (lowEndButton != null) lowEndButton.setMessage(lowEndLabel());
        if (longViewButton != null) longViewButton.setMessage(longViewLabel());
        if (ghostButton != null) {
            ghostButton.setMessage(ghostLabel());
            ghostButton.active = VBVLitematica.hasSchematic();
        }
    }

    /** State of the schematic ghost; the button is off while no file is loaded. */
    private static Component ghostLabel() {
        if (!VBVLitematica.hasSchematic()) {
            return Component.literal("Ghost: no schematic");
        }
        return Component.literal("Ghost: " + (VBVLitematica.ghostOn() ? "On" : "Off"));
    }

    private static Component cullingLabel() {
        return Component.literal("Entity Culling: " + (VBVEntityCulling.isEnabled() ? "ON" : "OFF"));
    }

    private static Component longViewLabel() {
        return Component.literal(VBVPerf.isLongViewMode()
            ? "20 Chunk Mode: ON (extras off, view kept)" : "20 Chunk Mode (long view, small heap)");
    }

    private static Component lowEndLabel() {
        return Component.literal(VBVPerf.isLowEndMode() ? "Low-End Mode: on" : "Low-End Mode");
    }

    private static Component autoQualityLabel() {
        return Component.literal("Auto Quality: " + (VBVAdaptive.isEnabled() ? "ON" : "OFF"));
    }

    private static Component meterLabel() {
        return Component.literal("FPS Meter: " + (VBVPerf.isMeter() ? "ON" : "OFF"));
    }

    private static Component lodLabel() {
        return Component.literal("Level of Detail (LOD): " + VBVLod.name());
    }

    private static Component menuStyleLabel() {
        return Component.literal("Menu Style: " + VBVMenuStyle.name());
    }

    // ---------------------------------------------------------------- layout

    private void layoutPage(PageTab tab) {
        int w = Math.min(320, Math.max(120, width - 24));
        int left = width / 2 - w / 2;
        int top = (tabBar == null ? 24 : tabBar.getRectangle().bottom()) + 8;
        int bottom = height - (height < 210 ? 22 : 32);
        boolean tiny = height < 210;
        boolean compact = height < 260;
        int bh = tiny ? 16 : (compact ? 18 : 20);
        int gap = tiny ? 1 : (compact ? 2 : 4);
        tab.noteX = left;
        tab.noteWidth = w;

        if (tab.page == Page.PERFORMANCE) {
            layoutPerformance(tab, left, w, top, bottom, bh, gap);
        } else if (tab.page == Page.TOOLS) {
            layoutTools(tab, left, w, top, bottom, bh, gap);
        } else {
            layoutStack(tab, left, w, top, bottom, bh, gap);
        }
    }

    /** Tools is a stack too, but the Schematics button and the Ghost switch share one row. */
    private void layoutTools(PageTab tab, int left, int w, int top, int bottom, int bh, int gap) {
        int y = top;
        int half = (w - 4) / 2;
        for (int i = 0; i < tab.children.size(); i++) {
            AbstractWidget child = tab.children.get(i);
            if (child == ghostButton) {
                continue;
            }
            if (i + 1 < tab.children.size() && tab.children.get(i + 1) == ghostButton) {
                place(child, left, y, half, bh);
                place(ghostButton, left + half + 4, y, w - half - 4, bh);
            } else {
                place(child, left, y, w, bh);
            }
            y += bh + gap;
        }
        tab.notes.clear();
        for (String text : notesFor(tab.page)) {
            tab.notes.addAll(wrap(text, w));
        }
        tab.noteY = y + 4;
        tab.noteMax = Math.max(0,
            Math.min(tab.notes.size(), (bottom - tab.noteY) / (font.lineHeight + 1)));
    }

    private void layoutPerformance(PageTab tab, int left, int w, int top, int bottom, int bh, int gap) {
        int lineH = font.lineHeight + 1;
        int fixed = 5 * bh + 3 * gap + 2;
        int descSpace = bottom - top - fixed - 6;
        int descLines = Math.max(0, Math.min(5, descSpace / lineH));

        int y = top;
        place(lodButton, left, y, w, bh);
        y += bh + 2;
        tab.noteY = y;
        tab.noteMax = descLines;
        y += descLines * lineH + (descLines > 0 ? 4 : 0);

        int half = (w - 4) / 2;
        int right = left + half + 4;
        int rightW = w - half - 4;
        place(cullingButton, left, y, half, bh);
        place(meterButton, right, y, rightW, bh);
        y += bh + gap;
        place(lowEndButton, left, y, half, bh);
        place(autoQualityButton, right, y, rightW, bh);
        y += bh + gap;
        place(longViewButton, left, y, w, bh);
        y += bh + gap;
        place(copyReportButton, left, y, w, bh);
    }

    /** Visuals, UI and Tools are a stack of full-width buttons with a short note under them. */
    private void layoutStack(PageTab tab, int left, int w, int top, int bottom, int bh, int gap) {
        int y = top;
        for (AbstractWidget child : tab.children) {
            place(child, left, y, w, bh);
            y += bh + gap;
        }
        tab.notes.clear();
        for (String text : notesFor(tab.page)) {
            tab.notes.addAll(wrap(text, w));
        }
        tab.noteY = y + 4;
        tab.noteMax = Math.max(0,
            Math.min(tab.notes.size(), (bottom - tab.noteY) / (font.lineHeight + 1)));
    }

    private static String[] notesFor(Page page) {
        return switch (page) {
            case VISUALS -> new String[] {
                "Shader packs are experimental and not known to work in the game yet: terrain and water only, "
                    + "no entities, shadows or weather."
            };
            case UI -> new String[] {
                "Menu Style switches the main menu between the normal VBV menu and the Bedrock-style one.",
                "Menu Colour sets the accent used by the VBV menus.",
                "Keybinds rebinds the VBV hotkeys: Mods, World Map, Zoom, Gamma, Sort, Voice mute, Voice chat menu, Schematics and Ghost toggle."
            };
            case TOOLS -> new String[] {
                "Mod Settings opens the mod list; its crossed-out button turns a mod on and off, and Config opens each mod's page.",
                "Schematics loads a .litematic ghost; the Ghost button (or its key) shows and hides it.",
                "Diagnostics shows what loaded, the frame breakdown and the memory used.",
                "GitHub Repo and Join Discord open the source code and the community chat in a new tab; hover to see the address."
            };
            default -> new String[0];
        };
    }

    private static void place(AbstractWidget widget, int x, int y, int w, int h) {
        if (widget == null) return;
        widget.setX(x);
        widget.setY(y);
        widget.setWidth(w);
        widget.setHeight(h);
    }

    // --------------------------------------------------------------- drawing

    @Override
    public void onClose() {
        VBVConfigStore.saveAll();
        VBVNav.open(parent);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        super.extractRenderState(graphics);
        if (tabManager == null || !(tabManager.getCurrentTab() instanceof PageTab)) return;
        PageTab tab = (PageTab) tabManager.getCurrentTab();
        List<String> lines = tab.page == Page.PERFORMANCE ? lodNote(tab.noteWidth) : tab.notes;
        int color = tab.page == Page.PERFORMANCE && !VBVLod.failure().isEmpty() ? ERROR : TEXT_DIM;
        int lineH = font.lineHeight + 1;
        for (int i = 0; i < lines.size() && i < tab.noteMax; i++) {
            graphics.text(font, lines.get(i), tab.noteX, tab.noteY + i * lineH, color, true);
        }
    }

    private List<String> lodNote(int maxWidth) {
        List<String> lines = new ArrayList<>();
        int level = VBVLod.getLevel();
        String failure = VBVLod.failure();
        if (!failure.isEmpty()) {
            lines.addAll(wrap("LOD switched itself off after an error: " + failure + " Pick a level again to retry.",
                maxWidth));
        } else if (level == VBVLod.OFF) {
            lines.addAll(wrap(VBVLod.detail(level), maxWidth));
            lines.addAll(wrap("Turn it on to draw simplified terrain far past your render distance.", maxWidth));
        } else {
            lines.addAll(wrap(VBVLod.detail(level), maxWidth));
            lines.addAll(wrap("Reach " + VBVLod.rangeChunks() + " chunks. Draws beyond your Render Distance ("
                + minecraft.options.getEffectiveRenderDistance() + ").", maxWidth));
            lines.addAll(wrap("Remembered terrain: " + VBVLodCache.size() + " chunks (fills in as you explore).",
                maxWidth));
        }
        return lines;
    }

    private List<String> wrap(String text, int maxWidth) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String candidate = line.length() == 0 ? word : line + " " + word;
            if (font.width(candidate) > maxWidth && line.length() > 0) {
                out.add(line.toString());
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(candidate);
            }
        }
        if (line.length() > 0) {
            out.add(line.toString());
        }
        return out;
    }
}

package com.melonman106.vbvclient;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/**
 * VBV main menu, laid out like a sci-fi launcher: the animated panorama behind a left-aligned
 * wordmark and a compact list of wide-spaced capitals (PLAY, SINGLEPLAYER, MODS, OPTIONS), with
 * EXTRAS tucked into the bottom-right corner. The selected row gets a light highlight bar with a
 * slanted edge. Hover or the up/down keys move the selection; Enter or a click opens it.
 *
 * The first time the menu is reached after launch, {@link VBVSplashScreen} ("press any button to
 * begin") is shown on top of the same panorama and opens this screen once a key is pressed.
 * Hero, Party, Storage, Panoramas and Appearance live in {@link VBVLauncherScreen}, the Extras screen.
 * {@link VBVBedrockTitleScreen} is the optional console-style layout; when someone picks it in
 * Options &gt; Modded Settings &gt; UI &gt; Menu Style, this screen redirects there, and the
 * Bedrock screen redirects back when Normal is picked again. Both draw the same panorama.
 *
 * The backdrop is drawn by {@code Screen.extractPanorama()}: the selected stored frame replaces the
 * 3D camera panorama, or the vanilla one is used when "Minecraft" is selected. Everything here is
 * layered on top of it. Layout is computed in one place ({@link #computeLayout()}). Sizes follow the GUI height, so the menu keeps
 * the proportions of the design it copies (row pitch about 5.6% of the screen height, label capitals
 * about 1.9%, wordmark capitals about 5%) whatever the window size or GUI scale, and the scale is
 * snapped to whole screen pixels per font pixel so the text stays crisp.
 */
public class VBVDungeonsTitleScreen extends TitleScreen {
    /**
     * Set only while the last-resort startup path opens the plain vanilla title screen, so the
     * generated screen hook does not swap it straight back to this class after it failed.
     */
    public static boolean bypass;
    /** PLAY, SINGLEPLAYER, MODS and OPTIONS form the list; the fifth item is EXTRAS in the bottom-right corner. */
    private static final int LIST_COUNT = 4;
    private static final int ITEM_COUNT = 5;
    private static final int EXTRAS = 4;

    private int layoutWidth = -1;
    private int layoutHeight = -1;

    // Computed by computeLayout().
    private int left;
    private int menuW;
    private int rowH;
    private int gap;
    private float textScale;
    private int textPad;
    private int endPad;
    private int accentW;
    private int subGap;
    private int listGap;
    private float markScale;
    private int markY;
    private int markH;
    private boolean showSubtitle;
    private int subtitleY;
    private int menuY;
    private int extrasX;
    private int extrasY;
    private int extrasW;
    private int storagePromptY;
    private boolean storagePromptShown;
    /** No / dismiss lasts for this launch; a connected folder hides the prompt by itself. */
    private static boolean storagePromptDismissed;

    private final ZenithItem[] items = new ZenithItem[ITEM_COUNT];
    private final Runnable[] actions = new Runnable[ITEM_COUNT];
    private int selected;
    private int lastMouseX = -1;
    private int lastMouseY = -1;

    public VBVDungeonsTitleScreen() { super(); }

    @Override protected void init() {
        // VBVClient.init() loads the saved settings, so the style is only known after it runs.
        VBVClient.init();
        VBVBoot.menuReached();
        if (!VBVSplashScreen.isDone()) {
            // First visit this launch: show "press any button to begin" first. Pressing a button
            // opens a fresh copy of this screen.
            VBVSplashScreen.show(this);
            return;
        }
        if (VBVMenuStyle.isBedrock()) {
            // The title-screen hook always opens this class first; the saved style picks the layout.
            VBVNav.open(new VBVBedrockTitleScreen());
            return;
        }
        super.init();
        VBVParty.initialize();
        clearWidgets();
        computeLayout();

        // First renderable: the vignette sits above the panorama but underneath every row.
        addRenderableOnly((graphics, mouseX, mouseY, a) -> renderAtmosphere(graphics));
        // The storage invitation is part of the background layer, so its buttons stay clickable.
        storagePromptShown = !storagePromptDismissed && !VBVStorage.connected();
        addRenderableOnly((graphics, mouseX, mouseY, a) -> renderStoragePrompt(graphics));

        String[] labels = { "PLAY", "SINGLEPLAYER", "MODS", "OPTIONS", "EXTRAS" };
        actions[0] = () -> VBVNav.openMultiplayer(this);
        actions[1] = () -> VBVNav.openSingleplayer(this);
        actions[2] = () -> VBVNav.open(new VBVModsScreen(this));
        actions[3] = () -> VBVNav.openOptions(this);
        actions[4] = () -> VBVNav.open(new VBVLauncherScreen(this));

        int y = menuY;
        for (int i = 0; i < ITEM_COUNT; i++) {
            final int index = i;
            boolean corner = i == EXTRAS;
            items[i] = corner
                ? new ZenithItem(extrasX, extrasY, extrasW, rowH, labels[i], true, b -> {
                    selected = index;
                    actions[index].run();
                })
                : new ZenithItem(left, y, menuW, rowH, labels[i], false, b -> {
                    selected = index;
                    actions[index].run();
                });
            addRenderableWidget(items[i]);
            if (!corner) y += rowH + gap;
        }
        selected = Math.max(0, Math.min(ITEM_COUNT - 1, selected));

        // Notification bell in the top-right corner. It is part of this screen only, so it never
        // covers the in-game HUD or another menu; the release check starts once the real menu is up.
        addRenderableWidget(VBVNotifications.createButton(this, width - 26, 4));
        VBVNotifications.onMainMenuShown();

        if (storagePromptShown) {
            int panelW = Math.min(300, width - 20);
            int panelX = (width - panelW) / 2;
            storagePromptY = Math.max(96, height - 92);
            addRenderableWidget(Button.builder(Component.literal("YES"), button -> {
                storagePromptDismissed = true;
                storagePromptShown = false;
                VBVStorage.chooseFolder();
                rebuildWidgets();
            }).bounds(panelX + 16, storagePromptY + 28, 92, 20).build());
            addRenderableWidget(Button.builder(Component.literal("NO"), button -> {
                storagePromptDismissed = true;
                storagePromptShown = false;
                rebuildWidgets();
            }).bounds(panelX + panelW - 108, storagePromptY + 28, 92, 20).build());
        }

        layoutWidth = width;
        layoutHeight = height;
    }

    /**
     * {@code super.init()} for {@link VBVBedrockTitleScreen}: a subclass cannot skip this class's
     * init to reach {@code TitleScreen.init()}, so it calls this instead.
     */
    final void initTitleScreen() {
        super.init();
    }

    /**
     * {@code super.extractRenderState(...)} for {@link VBVBedrockTitleScreen}, which draws its own
     * layout instead of this screen's rows.
     */
    final void extractTitleScreen(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    /** {@code super.keyPressed(...)} for {@link VBVBedrockTitleScreen}. */
    final boolean titleKeyPressed(KeyEvent event) {
        return super.keyPressed(event);
    }

    /** Real screen pixels per GUI pixel (1 when it cannot be read). */
    private static float guiScale() {
        float scale = 1.0F;
        try {
            scale = (float) Minecraft.getInstance().getWindow().getGuiScale();
        } catch (RuntimeException ignored) {
            // keep 1
        }
        return scale > 0.0F ? scale : 1.0F;
    }

    /** Rounds a font scale so each font pixel covers a whole number (at least {@code minReal}) of screen pixels. */
    private static float snapScale(float target, float gui, int minReal) {
        return Math.max(minReal, Math.round(target * gui)) / gui;
    }

    /** Sizes the wordmark and list from the GUI height, shrinking further if the block still does not fit. */
    private void computeLayout() {
        // u is 1.0 when the GUI is 425 px tall, the height of the picture this menu is modelled on. In that
        // picture a row is about 20 px tall with a 24 px pitch, label capitals are about 8 px high, the
        // wordmark capitals about 22 px, the bar starts 12 px before its label and ends 15 px after it.
        float u = height / 425.0F;
        float gui = guiScale();
        textScale = snapScale(8.0F / 7.0F * u, gui, 1);
        markScale = snapScale(22.0F / 7.0F * u, gui, 2);
        textPad = Math.max(4, Math.round(12.0F * u));
        endPad = Math.max(4, Math.round(15.0F * u));
        accentW = Math.max(1, Math.round(2.5F * u));
        subGap = Math.max(3, Math.round(6.0F * u));
        listGap = Math.max(5, Math.round(14.0F * u));

        // Compact column hugging the left edge.
        left = Math.max(6, width / 40);
        int widest = Math.round(VBVUi.trackedWidth(font, "SINGLEPLAYER", 2) * textScale);
        menuW = Math.min(textPad + widest + endPad, Math.max(60, width - left - 10));

        int edge = Math.max(6, Math.round(10.0F * u));
        int avail = height - 2 * edge;

        int textH = (int) Math.ceil(font.lineHeight * textScale);
        int minRow = textH + 2;
        int rh = Math.max(Math.round(20.0F * u), textH + 4);
        int g = Math.max(1, Math.round(4.0F * u));
        boolean sub = true;
        for (int guard = 0; guard < 64 && blockHeight(sub, rh, g) > avail; guard++) {
            if (sub) {
                sub = false;
            } else if (g > 1) {
                g--;
            } else if (rh > minRow) {
                rh--;
            } else {
                break;
            }
        }

        rowH = rh;
        gap = g;
        showSubtitle = sub;
        markH = (int) (font.lineHeight * markScale);
        int total = blockHeight(sub, rh, g);
        markY = edge + Math.max(0, (avail - total) / 2);
        subtitleY = markY + markH + subGap;
        menuY = markY + markH + (sub ? subGap + textH : 0) + listGap;

        // EXTRAS sits alone in the bottom-right corner, the same size as the other rows.
        int extrasText = Math.round(VBVUi.trackedWidth(font, "EXTRAS", 2) * textScale);
        extrasW = textPad + extrasText + endPad;
        extrasX = width - extrasW - edge;
        extrasY = height - rh - edge;
    }

    private int blockHeight(boolean subtitle, int rowH, int gap) {
        return (int) (font.lineHeight * markScale)
            + (subtitle ? subGap + (int) Math.ceil(font.lineHeight * textScale) : 0)
            + listGap + LIST_COUNT * (rowH + gap);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (VBVNotifications.isPanelOpen() && event.isEscape()) {
            // Escape closes the notification overlay first, not the menu behind it.
            VBVNotifications.closePanel();
            return true;
        }
        int key = event.key();
        if (key == 265) { // up
            selected = (selected + ITEM_COUNT - 1) % ITEM_COUNT;
            return true;
        }
        if (key == 264) { // down
            selected = (selected + 1) % ITEM_COUNT;
            return true;
        }
        if ((key == 257 || key == 335 || key == 32) && actions[selected] != null) { // enter, keypad enter, space
            actions[selected].run();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        int currentWidth = graphics.guiWidth();
        int currentHeight = graphics.guiHeight();
        if (currentWidth != layoutWidth || currentHeight != layoutHeight) {
            // Browser fullscreen can resize the canvas without a normal window event.
            // Rebuild all bounds against the new GUI dimensions before drawing.
            this.init(currentWidth, currentHeight);
            if (layoutWidth != currentWidth) {
                return; // the splash screen took over; nothing to draw for this screen
            }
        }

        // The mouse moves the selection only when it actually moves, so the arrow keys still work
        // while the pointer rests over a row.
        if (mouseX != lastMouseX || mouseY != lastMouseY) {
            lastMouseX = mouseX;
            lastMouseY = mouseY;
            for (int i = 0; i < ITEM_COUNT; i++) {
                if (items[i] != null && items[i].isMouseOver(mouseX, mouseY)) {
                    selected = i;
                    break;
                }
            }
        }
        for (int i = 0; i < ITEM_COUNT; i++) {
            if (items[i] != null) items[i].selectedRow = i == selected;
        }

        super.extractRenderState(graphics, mouseX, mouseY, partialTick);

        // Wordmark: big wide-spaced letters, an accent rule and the edition line.
        int tracking = 3;
        graphics.pose().pushMatrix();
        graphics.pose().translate(left, markY);
        graphics.pose().scale(markScale, markScale);
        VBVUi.trackedText(graphics, font, "VBV", 0, 0, 0xFFFFFFFF, tracking, true);
        graphics.pose().popMatrix();
        if (showSubtitle) {
            graphics.pose().pushMatrix();
            graphics.pose().translate(left, subtitleY);
            graphics.pose().scale(textScale, textScale);
            graphics.fill(0, 4, 10, 5, VBVTheme.accent());
            VBVUi.trackedText(graphics, font, "EAGLER 26.2 EDITION", 15, 0, VBVUi.TEXT_DIM, 1, true);
            graphics.pose().popMatrix();
        }

        renderPartyPanel(graphics);
        // Drawn after the widgets and the menu rows so the panel sits above both.
        VBVNotifications.renderPanel(graphics);
    }

    @Override
    public void tick() {
        super.tick();
        VBVNotifications.tick();
    }

    @Override
    public void removed() {
        // Leaving the menu closes the overlay, so it never reappears over a later visit.
        VBVNotifications.closePanel();
        super.removed();
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent click, boolean doubleClick) {
        // The panel is an overlay, not a widget: route its clicks before the menu rows see them.
        if (VBVNotifications.clickPanel(click.x(), click.y())) return true;
        return super.mouseClicked(click, doubleClick);
    }

    /** A one-time invitation when no storage folder has been chosen yet. */
    private void renderStoragePrompt(GuiGraphicsExtractor graphics) {
        if (!storagePromptShown) return;
        int panelW = Math.min(300, width - 20);
        int panelX = (width - panelW) / 2;
        graphics.fill(panelX, storagePromptY, panelX + panelW, storagePromptY + 58, VBVTheme.panel(0xE8));
        graphics.fill(panelX, storagePromptY, panelX + 2, storagePromptY + 58, VBVTheme.accent());
        String title = "Would you like to add some storage?";
        graphics.text(font, title, panelX + (panelW - font.width(title)) / 2, storagePromptY + 7, 0xFFFFFFFF, true);
        String note = "Choose a folder for worlds, packs and screenshots.";
        graphics.text(font, note, panelX + (panelW - font.width(note)) / 2, storagePromptY + 19,
            VBVUi.TEXT_DIM, false);
    }

    /** Left-hand vignette and top/bottom shading so the menu reads on any panorama. */
    private void renderAtmosphere(GuiGraphicsExtractor graphics) {
        int w = graphics.guiWidth();
        int h = graphics.guiHeight();

        // Horizontal fade: darkest at the left edge, gone by the end of the menu column.
        int vigW = Math.min(w, left + menuW + w / 6);
        // One full-height quad per step. 16 is visually smooth for a wide fade and is a third of the
        // draw calls the menu used to spend on it, which matters on a low-end browser GPU.
        int steps = Math.min(16, Math.max(1, vigW));
        for (int i = 0; i < steps; i++) {
            float t = 1.0F - (float) i / steps;
            int alpha = (int) (0xB8 * t * t);
            if (alpha <= 0) continue;
            int x0 = i * vigW / steps;
            int x1 = (i + 1) * vigW / steps;
            if (x1 > x0) graphics.fill(x0, 0, x1, h, alpha << 24);
        }
        graphics.fillGradient(0, 0, w, Math.min(h, 40), 0x99000000, 0x00000000);
        graphics.fillGradient(0, Math.max(0, h - 52), w, h, 0x00000000, 0xB0000000);
    }

    private void renderPartyPanel(GuiGraphicsExtractor graphics) {
        String[] party = VBVParty.players();
        if (party.length == 0) return;
        int shown = Math.min(4, party.length);
        // Below the notification bell in the top-right corner.
        int py = 30;
        graphics.fill(width - 188, py - 4, width - 10, py + shown * 18 + 16, VBVTheme.panel(0xB0));
        graphics.fill(width - 188, py - 4, width - 186, py + shown * 18 + 16, VBVTheme.accent());
        graphics.text(font, "PARTY", width - 176, py, VBVTheme.accentLight(), true);
        py += 14;
        for (int i = 0; i < shown; i++) {
            graphics.text(font, party[i], width - 166, py, VBVUi.TEXT, false);
            py += 18;
        }
    }

    /**
     * One menu row: plain wide-spaced text; the selected row slides in a light bar with a slanted
     * edge, and its text turns dark. The corner item (EXTRAS) is right-aligned and its bar slants the
     * other way so it points into the screen.
     */
    private final class ZenithItem extends Button {
        boolean selectedRow;
        private final boolean corner;
        private float glow;

        ZenithItem(int x, int y, int w, int h, String label, boolean corner, Button.OnPress onPress) {
            super(x, y, w, h, Component.literal(label), onPress, DEFAULT_NARRATION);
            this.corner = corner;
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
            Font f = VBVDungeonsTitleScreen.this.font;
            int x = this.getX();
            int y = this.getY();
            int w = this.getWidth();
            int h = this.getHeight();

            // Ease toward the target so the bar slides in instead of snapping.
            glow += ((selectedRow ? 1.0F : 0.0F) - glow) * 0.4F;
            if (glow < 0.01F) glow = 0.0F;

            if (glow > 0.0F) {
                int bar = VBVTheme.mix(0xFFFFFFFF, VBVTheme.accentLight(), 0.22F);
                int alpha = (int) (0xB4 * glow);
                int barW = (int) (w * (0.7F + 0.3F * glow));
                int color = (alpha << 24) | (bar & 0xFFFFFF);
                if (corner) {
                    VBVUi.slantedBarFromRight(graphics, x + w - barW, y, barW, h, h / 2, color);
                    graphics.fill(x + w - accentW, y, x + w, y + h, VBVTheme.accent());
                } else {
                    VBVUi.slantedBar(graphics, x, y, barW, h, h / 2, color);
                    graphics.fill(x, y, x + accentW, y + h, VBVTheme.accent());
                }
            }

            boolean lit = glow > 0.5F;
            int color = lit ? 0xFF14110A : 0xFFFFFFFF;
            String text = getMessage().getString();
            float scale = textScale;
            float textW = VBVUi.trackedWidth(f, text, 2) * scale;
            float textX = corner ? x + w - textPad - textW : x + textPad;
            // The capitals sit in the top 7 rows of the 9-row line, so centre those 7 rows on the bar.
            float textY = y + h / 2.0F - 3.5F * scale;
            graphics.pose().pushMatrix();
            graphics.pose().translate(textX, textY);
            graphics.pose().scale(scale, scale);
            VBVUi.trackedText(graphics, f, text, 0, 0, color, 2, !lit);
            graphics.pose().popMatrix();
        }
    }
}

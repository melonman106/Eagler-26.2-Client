package com.melonman106.vbvclient;

import net.lax1dude.eaglercraft.v1_8.profile.EaglerProfile;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Bedrock-style main menu: a column of light grey buttons on the left (Play, Settings, Mods,
 * Extras), the player standing on the right with a Social button above and Dressing Room below.
 * The backdrop is the same panorama as the normal VBV menu.
 *
 * <p>Play opens a small chooser so both worlds and servers stay one click away; the other three
 * buttons keep the actions of their normal-menu rows. Picked with Options &gt; Modded Settings &gt;
 * UI &gt; Menu Style; {@link VBVDungeonsTitleScreen} is the Normal layout and redirects here when
 * Bedrock is selected.</p>
 *
 * <p>Only the skin texture is read: the player is drawn as a flat front view built from the skin's
 * head, body, arms and legs, so the menu needs no world or entity renderer. Every position comes
 * from {@link #computeLayout()}, and the screen reinitializes when the browser canvas changes
 * size.</p>
 */
public final class VBVBedrockTitleScreen extends VBVDungeonsTitleScreen {
    private static final int BORDER = 0xFF000000;
    private static final int BUTTON = 0xFFC6C6C6;
    private static final int BUTTON_HOVER = 0xFFE6E6E6;
    private static final int LABEL = 0xFF3B3B3B;
    private static final int ICON_NONE = 0;
    private static final int ICON_SOCIAL = 1;

    private int layoutWidth = -1;
    private int layoutHeight = -1;

    // Computed by computeLayout().
    private int margin;
    private int markY;
    private int markScale;
    private int buttonX;
    private int buttonY;
    private int buttonW;
    private int buttonH;
    private int buttonGap;
    private int socialX;
    private int socialY;
    private int socialW;
    private int socialH;
    private int dressX;
    private int dressY;
    private int dressW;
    private int dressH;
    private int heroX;
    private int heroFeetY;
    private int heroScale;
    private int onlineCount;
    private int chooserX;
    private int chooserY;
    private int chooserW;
    private int chooserH;

    private final BedrockButton[] menu = new BedrockButton[4];
    private final BedrockButton[] chooser = new BedrockButton[3];
    private int selected;
    private int lastMouseX = -1;
    private int lastMouseY = -1;
    /** The Play chooser replaces the menu until Back or a destination is picked. */
    private boolean chooserOpen;

    public VBVBedrockTitleScreen() {
        super();
    }

    @Override
    protected void init() {
        // VBVClient.init() loads the saved settings, so the style is only known after it runs.
        VBVClient.init();
        if (!VBVMenuStyle.isBedrock()) {
            // The style was set back to Normal while this screen was the parent of Options.
            VBVNav.open(new VBVDungeonsTitleScreen());
            return;
        }
        VBVBoot.menuReached();
        if (!VBVSplashScreen.isDone()) {
            // Same one-time "press any button to begin" screen as the normal menu.
            VBVSplashScreen.show(this);
            return;
        }
        initTitleScreen();
        VBVParty.initialize();
        clearWidgets();
        computeLayout();
        if (chooserOpen) {
            buildChooser();
        } else {
            buildMenu();
        }
        layoutWidth = width;
        layoutHeight = height;
    }

    // ------------------------------------------------------------------- layout

    /** Sizes the wordmark, the button column, the player and the corner buttons from the GUI size. */
    private void computeLayout() {
        boolean tiny = height < 210;
        margin = Math.max(6, Math.min(28, width / 24));
        markScale = Math.max(2, Math.min(10, Math.round(height / 80.0F)));
        int markH = font.lineHeight * markScale;
        int subH = font.lineHeight;
        int gap = Math.max(2, Math.round(height * 0.012F));
        int bh = Math.max(tiny ? 16 : 20, Math.min(56, Math.round(height * 0.082F)));
        int afterMark = Math.max(10, Math.round(height * 0.05F));

        socialH = Math.max(18, Math.min(28, Math.round(height * 0.045F)));
        onlineCount = onlineFriends();
        socialW = 18 + font.width("Social (" + onlineCount + ")") + 18;
        socialW = Math.min(socialW, Math.max(70, width - margin * 2 - width / 2));
        socialX = width - margin - socialW;
        socialY = margin;

        dressH = socialH;
        dressW = Math.min(Math.max(Math.round(width * 0.28F), 96), 220);
        dressX = width - margin - dressW;
        dressY = height - margin - dressH;

        int blockH = markH + 4 + subH + afterMark + 4 * bh + 3 * gap;
        int top = Math.max(margin, (height - blockH) / 2);
        // Shrink the rows first, then the gaps, so the column stays above Dressing Room.
        for (int guard = 0; guard < 48 && top + blockH > dressY - 4; guard++) {
            if (bh > (tiny ? 16 : 18)) {
                bh--;
            } else if (gap > 1) {
                gap--;
            } else if (markScale > 2) {
                markScale--;
                markH = font.lineHeight * markScale;
            } else if (afterMark > 6) {
                afterMark--;
            } else {
                break;
            }
            blockH = markH + 4 + subH + afterMark + 4 * bh + 3 * gap;
            top = Math.max(margin, (height - blockH) / 2);
        }

        markY = top;
        buttonY = markY + markH + 4 + subH + afterMark;
        buttonGap = gap;
        buttonH = bh;
        buttonX = margin;
        // About a third of the width, like the console menu, but never wider than half the screen.
        buttonW = Math.min(Math.max(Math.round(width * 0.34F), 112),
            Math.min(300, Math.max(90, width / 2 - margin)));

        // 32 skin pixels tall (head + body + legs) at this scale.
        heroScale = Math.max(2, Math.min(8, Math.round(height / 110.0F)));
        int heroW = 16 * heroScale;
        int heroH = 32 * heroScale;
        heroX = Math.max(buttonX + buttonW + heroW / 2 + 8, Math.round(width * 0.80F));
        heroX = Math.min(heroX, width - margin - heroW / 2 - 4);
        heroFeetY = Math.round(height * 0.80F);
        heroFeetY = Math.min(heroFeetY, dressY - 8);
        heroFeetY = Math.max(heroFeetY, heroH + 26);

        chooserW = Math.min(320, Math.max(120, width - 24));
        chooserH = Math.min(height - 8, 156);
        chooserX = width / 2 - chooserW / 2;
        chooserY = height / 2 - chooserH / 2;
    }

    // ------------------------------------------------------------------ widgets

    private void buildMenu() {
        // The scene draws under every widget: shading, the player and the party list.
        addRenderableOnly((graphics, mouseX, mouseY, partialTick) -> renderScene(graphics));

        menu[0] = menuButton("Play", ICON_NONE, this::openChooser);
        menu[1] = menuButton("Settings", ICON_NONE, () -> VBVNav.openOptions(this));
        menu[2] = menuButton("Mods", ICON_NONE, () -> VBVNav.open(new VBVModsScreen(this)));
        menu[3] = menuButton("Extras", ICON_NONE, () -> VBVNav.open(new VBVLauncherScreen(this)));
        for (int i = 0; i < menu.length; i++) {
            place(menu[i], buttonX, buttonY + i * (buttonH + buttonGap), buttonW, buttonH);
            addRenderableWidget(menu[i]);
        }

        BedrockButton social = menuButton("Social (" + onlineCount + ")", ICON_SOCIAL,
            () -> VBVNav.open(new VBVFriendsScreen(this)));
        place(social, socialX, socialY, socialW, socialH);
        addRenderableWidget(social);

        BedrockButton dressing = menuButton("Dressing Room", ICON_NONE,
            () -> VBVNav.open(new VBVProfileScreen(this)));
        place(dressing, dressX, dressY, dressW, dressH);
        addRenderableWidget(dressing);

        // The notification bell keeps its top-right home, just left of Social.
        addRenderableWidget(VBVNotifications.createButton(this, socialX - 30, socialY));
        VBVNotifications.onMainMenuShown();
        selected = Math.max(0, Math.min(menu.length - 1, selected));
    }

    private void buildChooser() {
        addRenderableOnly((graphics, mouseX, mouseY, partialTick) -> renderScene(graphics));
        int bw = chooserW - 32;
        int bx = chooserX + 16;
        int bh = Math.max(14, Math.min(24, (chooserH - 42) / 3 - 6));
        int gap = bh >= 22 ? 6 : 4;
        int by = chooserY + Math.max(34, (chooserH - (3 * bh + 2 * gap)) / 2);
        chooser[0] = menuButton("Singleplayer", ICON_NONE, () -> VBVNav.openSingleplayer(this));
        chooser[1] = menuButton("Multiplayer", ICON_NONE, () -> VBVNav.openMultiplayer(this));
        chooser[2] = menuButton("Back", ICON_NONE, this::closeChooser);
        for (int i = 0; i < chooser.length; i++) {
            place(chooser[i], bx, by + i * (bh + gap), bw, bh);
            addRenderableWidget(chooser[i]);
        }
        selected = 0;
    }

    private BedrockButton menuButton(String label, int icon, Runnable action) {
        return new BedrockButton(label, icon, action);
    }

    private static void place(Button button, int x, int y, int w, int h) {
        button.setX(x);
        button.setY(y);
        button.setWidth(w);
        button.setHeight(h);
    }

    private void openChooser() {
        chooserOpen = true;
        selected = 0;
        rebuildWidgets();
    }

    private void closeChooser() {
        chooserOpen = false;
        selected = 0;
        rebuildWidgets();
    }

    /** Online friends for the Social badge; the menu must still open when Friends is unavailable. */
    private static int onlineFriends() {
        try {
            VBVFriends.initialize();
            return Math.max(0, VBVFriends.onlineCount());
        } catch (Throwable ignored) {
            return 0;
        }
    }

    // ------------------------------------------------------------------- render

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        int currentWidth = graphics.guiWidth();
        int currentHeight = graphics.guiHeight();
        if (currentWidth != layoutWidth || currentHeight != layoutHeight) {
            // Browser fullscreen can resize the canvas without a normal window event.
            this.init(currentWidth, currentHeight);
            if (layoutWidth != currentWidth) {
                return; // the splash screen took over; nothing to draw for this screen
            }
        }

        // Mouse hover moves the keyboard selection only when the pointer actually moves.
        if (mouseX != lastMouseX || mouseY != lastMouseY) {
            lastMouseX = mouseX;
            lastMouseY = mouseY;
            BedrockButton[] active = chooserOpen ? chooser : menu;
            for (int i = 0; i < active.length; i++) {
                if (active[i] != null && active[i].isMouseOver(mouseX, mouseY)) {
                    selected = i;
                    break;
                }
            }
        }
        BedrockButton[] active = chooserOpen ? chooser : menu;
        for (int i = 0; i < active.length; i++) {
            if (active[i] != null) {
                active[i].selectedRow = i == selected;
            }
        }

        extractTitleScreen(graphics, mouseX, mouseY, partialTick);

        if (chooserOpen) {
            renderChooserText(graphics);
        } else {
            renderWordmark(graphics);
        }
        VBVNotifications.renderPanel(graphics);
    }

    /** Shades the panorama, draws the player and (when closed) the Play chooser's panel. */
    private void renderScene(GuiGraphicsExtractor graphics) {
        int w = graphics.guiWidth();
        int h = graphics.guiHeight();

        // Soft left vignette so the light buttons read on a bright panorama.
        int vigW = Math.min(w, Math.max(buttonX + buttonW + w / 8, w / 3));
        int steps = Math.min(12, Math.max(1, vigW));
        for (int i = 0; i < steps; i++) {
            float t = 1.0F - (float) i / steps;
            int alpha = (int) (0x92 * t * t);
            if (alpha <= 0) continue;
            int x0 = i * vigW / steps;
            int x1 = (i + 1) * vigW / steps;
            if (x1 > x0) graphics.fill(x0, 0, x1, h, alpha << 24);
        }
        graphics.fillGradient(0, 0, w, Math.min(h, 30), 0x66000000, 0x00000000);
        graphics.fillGradient(0, Math.max(0, h - 40), w, h, 0x00000000, 0x88000000);

        if (chooserOpen) {
            renderChooserBackdrop(graphics);
        } else {
            renderHero(graphics);
            renderParty(graphics);
        }
    }

    /** VBV wordmark above the button column, with the edition line under it. */
    private void renderWordmark(GuiGraphicsExtractor graphics) {
        graphics.pose().pushMatrix();
        graphics.pose().translate(margin, markY);
        graphics.pose().scale(markScale, markScale);
        VBVUi.trackedText(graphics, font, "VBV", 0, 0, 0xFFFFFFFF, 2, true);
        graphics.pose().popMatrix();

        int subY = markY + font.lineHeight * markScale + 4;
        graphics.fill(margin, subY + 4, margin + 10, subY + 5, VBVTheme.accent());
        VBVUi.trackedText(graphics, font, "EAGLER 26.2 EDITION", margin + 15, subY, VBVUi.TEXT_DIM, 1, true);
    }

    /** The player as a flat front view built from the skin, with the name above the head. */
    private void renderHero(GuiGraphicsExtractor graphics) {
        int s = heroScale;
        int left = heroX - 8 * s;
        int bodyTop = heroFeetY - 24 * s;
        int headTop = bodyTop - 8 * s;
        int legsTop = bodyTop + 12 * s;

        // Shadow under the feet.
        for (int row = 0; row < 3; row++) {
            int half = 7 * s - row * 2 * s;
            if (half <= 0) break;
            graphics.fill(heroX - half, heroFeetY + row * 2, heroX + half, heroFeetY + row * 2 + 1, 0x33000000);
        }

        EaglerProfile.readIfNeeded();
        Identifier skin = EaglerProfile.getActiveSkinResourceLocation();
        if (skin != null) {
            // Legs, body, arms, head; then the hat and the clothing overlays.
            skin(graphics, skin, left + 4 * s, legsTop, 4, 20, 4, 12);
            skin(graphics, skin, left + 8 * s, legsTop, 20, 52, 4, 12);
            skin(graphics, skin, left + 4 * s, bodyTop, 20, 20, 8, 12);
            skin(graphics, skin, left, bodyTop, 44, 20, 4, 12);
            skin(graphics, skin, left + 12 * s, bodyTop, 36, 52, 4, 12);
            skin(graphics, skin, left, headTop, 8, 8, 8, 8);
            skin(graphics, skin, left, headTop, 40, 8, 8, 8);
            skin(graphics, skin, left + 4 * s, bodyTop, 20, 36, 8, 12);
            skin(graphics, skin, left, bodyTop, 44, 36, 4, 12);
            skin(graphics, skin, left + 12 * s, bodyTop, 52, 52, 4, 12);
            skin(graphics, skin, left + 4 * s, legsTop, 4, 36, 4, 12);
            skin(graphics, skin, left + 8 * s, legsTop, 4, 52, 4, 12);
        } else {
            // No skin texture yet: a simple Steve-coloured stand-in so the layout still reads.
            graphics.fill(left + 4 * s, headTop, left + 12 * s, headTop + 8 * s, 0xFFC79A6B);
            graphics.fill(left + 4 * s, headTop, left + 12 * s, headTop + 2 * s, 0xFF3B2A1A);
            graphics.fill(left + 4 * s, bodyTop, left + 12 * s, bodyTop + 12 * s, 0xFF3FA9A9);
            graphics.fill(left, bodyTop, left + 4 * s, bodyTop + 12 * s, 0xFFC79A6B);
            graphics.fill(left + 12 * s, bodyTop, left + 16 * s, bodyTop + 12 * s, 0xFFC79A6B);
            graphics.fill(left + 4 * s, legsTop, left + 8 * s, legsTop + 12 * s, 0xFF3B4A8C);
            graphics.fill(left + 8 * s, legsTop, left + 12 * s, legsTop + 12 * s, 0xFF3B4A8C);
        }

        String name = VBVProfile.name();
        if (name == null || name.isEmpty()) name = "Player";
        int tagW = Math.min(font.width(name) + 16, 16 * s + 24);
        int tagH = font.lineHeight + 6;
        int tagX = heroX - tagW / 2;
        int tagY = headTop - tagH - 8;
        graphics.fill(tagX, tagY, tagX + tagW, tagY + tagH, 0xD9000000);
        graphics.fill(tagX, tagY, tagX + 2, tagY + tagH, VBVTheme.accent());
        String shown = VBVUi.fit(font, name, tagW - 12);
        graphics.text(font, shown, tagX + (tagW - font.width(shown)) / 2, tagY + 3, 0xFFFFFFFF, true);
    }

    private void skin(GuiGraphicsExtractor graphics, Identifier skin, int x, int y, int u, int v, int uw, int uh) {
        int s = heroScale;
        graphics.blit(RenderPipelines.GUI_TEXTURED, skin, x, y, u, v, uw * s, uh * s, uw, uh, 64, 64);
    }

    /** Party members under Social, when a party exists. */
    private void renderParty(GuiGraphicsExtractor graphics) {
        String[] party = VBVParty.players();
        if (party.length == 0 || height < 240) return;
        int shown = Math.min(3, party.length);
        int w = Math.min(170, Math.max(110, width / 3));
        int x = width - margin - w;
        int y = socialY + socialH + 8;
        int h = shown * 12 + 14;
        graphics.fill(x, y, x + w, y + h, 0x66000000);
        graphics.fill(x, y, x + 2, y + h, VBVTheme.accent());
        graphics.text(font, "PARTY", x + 6, y + 3, VBVTheme.accentLight(), true);
        for (int i = 0; i < shown; i++) {
            graphics.text(font, VBVUi.fit(font, party[i], w - 12), x + 6, y + 13 + i * 12, VBVUi.TEXT, false);
        }
    }

    /** Dim behind the Play chooser and the light panel the chooser buttons sit on. */
    private void renderChooserBackdrop(GuiGraphicsExtractor graphics) {
        int w = graphics.guiWidth();
        int h = graphics.guiHeight();
        graphics.fillGradient(0, 0, w, h, 0x66000000, 0xCC000000);
        graphics.fill(chooserX - 2, chooserY - 2, chooserX + chooserW + 2, chooserY + chooserH + 2, BORDER);
        graphics.fill(chooserX, chooserY, chooserX + chooserW, chooserY + chooserH, 0xFFD6D6D6);
        graphics.fill(chooserX, chooserY, chooserX + chooserW, chooserY + 1, 0xFFFFFFFF);
    }

    /** The chooser's title and hint; the buttons are widgets, so this text must not overlap them. */
    private void renderChooserText(GuiGraphicsExtractor graphics) {
        String title = "Play";
        graphics.text(font, title, chooserX + (chooserW - font.width(title)) / 2, chooserY + 10, 0xFF303030, true);
        String hint = "Choose a world or a server.";
        graphics.text(font, hint, chooserX + (chooserW - font.width(hint)) / 2, chooserY + 22,
            0xFF6B6B6B, false);
    }

    // -------------------------------------------------------------------- input

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (VBVNotifications.isPanelOpen() && event.isEscape()) {
            // Escape closes the notification overlay first, not the menu behind it.
            VBVNotifications.closePanel();
            return true;
        }
        int key = event.key();
        if (chooserOpen) {
            if (key == 256) { // escape
                closeChooser();
                return true;
            }
            if (key == 264 || key == 265) { // down, up
                moveSelection(key == 265 ? -1 : 1);
                return true;
            }
            if (key == 257 || key == 335 || key == 32) { // enter, keypad enter, space
                pressSelected();
                return true;
            }
            return titleKeyPressed(event);
        }
        if (key == 264 || key == 265) {
            moveSelection(key == 265 ? -1 : 1);
            return true;
        }
        if (key == 257 || key == 335 || key == 32) {
            pressSelected();
            return true;
        }
        return titleKeyPressed(event);
    }

    private void moveSelection(int step) {
        BedrockButton[] active = chooserOpen ? chooser : menu;
        if (active.length == 0) return;
        selected = Math.floorMod(selected + step, active.length);
    }

    private void pressSelected() {
        BedrockButton[] active = chooserOpen ? chooser : menu;
        if (selected >= 0 && selected < active.length && active[selected] != null) {
            active[selected].action.run();
        }
    }

    @Override
    public void removed() {
        // Returning from a world or a server shows the menu again, not the chooser.
        chooserOpen = false;
        super.removed();
    }

    /** A light grey console button with a dark outline and label. */
    private final class BedrockButton extends Button {
        private final Runnable action;
        private final int icon;
        boolean selectedRow;

        BedrockButton(String label, int icon, Runnable action) {
            super(0, 0, 1, 1, Component.literal(label), button -> action.run(), DEFAULT_NARRATION);
            this.action = action;
            this.icon = icon;
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
            int x = getX();
            int y = getY();
            int w = getWidth();
            int h = getHeight();
            boolean over = isMouseOver(mouseX, mouseY) || selectedRow;
            graphics.fill(x, y, x + w, y + h, BORDER);
            graphics.fill(x + 2, y + 2, x + w - 2, y + h - 2, over ? BUTTON_HOVER : BUTTON);
            if (selectedRow) {
                graphics.outline(x + 2, y + 2, w - 4, h - 4, 0xFFFFFFFF);
            }
            int iconW = icon == ICON_SOCIAL ? 16 : 0;
            String text = VBVUi.fit(font, getMessage().getString(), Math.max(0, w - iconW - 8));
            int textX = x + iconW + (w - iconW - font.width(text)) / 2;
            int textY = y + (h - font.lineHeight) / 2;
            graphics.text(font, text, textX, textY, LABEL, false);
            if (icon == ICON_SOCIAL) {
                drawSocialIcon(graphics, x + 8, y + h / 2 - 5);
            }
        }
    }

    /** Two small people for the Social button. */
    private void drawSocialIcon(GuiGraphicsExtractor graphics, int x, int y) {
        graphics.fill(x + 1, y, x + 3, y + 2, LABEL);
        graphics.fill(x, y + 3, x + 4, y + 8, LABEL);
        graphics.fill(x + 5, y + 1, x + 7, y + 3, LABEL);
        graphics.fill(x + 4, y + 4, x + 8, y + 8, LABEL);
    }
}

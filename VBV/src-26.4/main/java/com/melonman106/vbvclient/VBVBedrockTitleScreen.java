package com.melonman106.vbvclient;

import net.lax1dude.eaglercraft.v1_8.profile.EaglerProfile;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

/**
 * Bedrock-style main menu: a column of dark buttons on the left (Play, Settings, Mods, Extras),
 * the player standing on the right with a Social button above and Dressing Room below. The
 * backdrop is the same panorama as the normal VBV menu.
 *
 * <p>The buttons and the Play chooser use the dark-mode Bedrock texture pack, and Play gets a
 * blue recolour of that pack's button. The player is a 3D 26.2 model whose head turns toward the
 * mouse, like the skin-editor preview. Play opens a small chooser so both worlds and servers stay
 * one click away; the other three buttons keep the actions of their normal-menu rows. Picked with
 * Options &gt; Modded Settings &gt; UI &gt; Menu Style; {@link VBVDungeonsTitleScreen} is the Normal
 * layout and redirects here when Bedrock is selected.</p>
 *
 * <p>Every position comes from {@link #computeLayout()}, and the screen reinitializes when the
 * browser canvas changes size.</p>
 */
public final class VBVBedrockTitleScreen extends VBVDungeonsTitleScreen {
    private static final Identifier BUTTON_DARK =
        Identifier.parse("vbvclient:textures/gui/bedrock/button_dark.png");
    private static final Identifier BUTTON_BLUE =
        Identifier.parse("vbvclient:textures/gui/bedrock/button_blue.png");
    private static final Identifier BUTTON_BLUE_HOVER =
        Identifier.parse("vbvclient:textures/gui/bedrock/button_blue_hover.png");
    private static final Identifier PANEL =
        Identifier.parse("vbvclient:textures/gui/bedrock/panel.png");
    private static final int LABEL = 0xFFFFFFFF;
    private static final int ICON_NONE = 0;
    private static final int ICON_SOCIAL = 1;
    private static final float MODEL_HEIGHT = 2.125F;
    private static final float FIT_SCALE = 0.97F;
    /** A slight three-quarter pose, so the player reads as a 3D model instead of a flat cut-out. */
    private static final float BODY_YAW = 15.0F;
    private static final float BODY_PITCH = -5.0F;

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

    private Model.Simple wideModel;
    private Model.Simple slimModel;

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
        ensureSkinModels();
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
        menu[0] = menuButton("Play", ICON_NONE, this::openChooser, true);
        menu[1] = menuButton("Settings", ICON_NONE, () -> VBVNav.openOptions(this), false);
        menu[2] = menuButton("Mods", ICON_NONE, () -> VBVNav.open(new VBVModsScreen(this)), false);
        menu[3] = menuButton("Extras", ICON_NONE, () -> VBVNav.open(new VBVLauncherScreen(this)), false);
        for (int i = 0; i < menu.length; i++) {
            place(menu[i], buttonX, buttonY + i * (buttonH + buttonGap), buttonW, buttonH);
            addRenderableWidget(menu[i]);
        }

        BedrockButton social = menuButton("Social (" + onlineCount + ")", ICON_SOCIAL,
            () -> VBVNav.open(new VBVFriendsScreen(this)), false);
        place(social, socialX, socialY, socialW, socialH);
        addRenderableWidget(social);

        BedrockButton dressing = menuButton("Dressing Room", ICON_NONE,
            () -> VBVNav.open(new VBVProfileScreen(this)), false);
        place(dressing, dressX, dressY, dressW, dressH);
        addRenderableWidget(dressing);

        // The notification bell keeps its top-right home, just left of Social.
        addRenderableWidget(VBVNotifications.createButton(this, socialX - 30, socialY));
        VBVNotifications.onMainMenuShown();
        selected = Math.max(0, Math.min(menu.length - 1, selected));
    }

    private void buildChooser() {
        int bw = chooserW - 32;
        int bx = chooserX + 16;
        int bh = Math.max(14, Math.min(24, (chooserH - 42) / 3 - 6));
        int gap = bh >= 22 ? 6 : 4;
        int by = chooserY + Math.max(34, (chooserH - (3 * bh + 2 * gap)) / 2);
        chooser[0] = menuButton("Singleplayer", ICON_NONE, () -> VBVNav.openSingleplayer(this), false);
        chooser[1] = menuButton("Multiplayer", ICON_NONE, () -> VBVNav.openMultiplayer(this), false);
        chooser[2] = menuButton("Back", ICON_NONE, this::closeChooser, false);
        for (int i = 0; i < chooser.length; i++) {
            place(chooser[i], bx, by + i * (bh + gap), bw, bh);
            addRenderableWidget(chooser[i]);
        }
        selected = 0;
    }

    private BedrockButton menuButton(String label, int icon, Runnable action, boolean primary) {
        return new BedrockButton(label, icon, action, primary);
    }

    /** Bakes both player models once; the slim/wide choice follows the active profile skin. */
    private void ensureSkinModels() {
        if (wideModel != null && slimModel != null) return;
        if (minecraft == null) return;
        EntityModelSet models = minecraft.getEntityModels();
        if (models == null) return;
        wideModel = new Model.Simple(models.bakeLayer(ModelLayers.PLAYER), RenderTypes::entityTranslucent);
        slimModel = new Model.Simple(models.bakeLayer(ModelLayers.PLAYER_SLIM), RenderTypes::entityTranslucent);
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
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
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

        // The scene draws under every widget: shading, the player and the party list.
        renderScene(graphics, mouseX, mouseY);
        extractTitleScreen(graphics, mouseX, mouseY, partialTick);

        if (chooserOpen) {
            renderChooserText(graphics);
        } else {
            renderWordmark(graphics);
        }
        VBVNotifications.renderPanel(graphics);
    }

    /** Shades the panorama, draws the player and (when closed) the Play chooser's panel. */
    private void renderScene(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        int w = graphics.guiWidth();
        int h = graphics.guiHeight();

        // Soft left vignette so the dark buttons keep their edge on a bright panorama.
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
            // The 3D skin is a picture-in-picture pass drawn over the notification overlay, so
            // hide the hero while that panel is open instead of letting it cover the panel.
            if (!VBVNotifications.isPanelOpen()) renderHero(graphics, mouseX, mouseY);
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

    /**
     * The player as a 3D 26.2 model in the skin-editor style. The head yaw and pitch follow the
     * mouse, so the player looks toward the pointer, and the full name tag sits above the head.
     */
    private void renderHero(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        int s = heroScale;
        int heroW = 16 * s;
        int heroH = 32 * s;
        int boxX = heroX - heroW / 2;
        int boxY = heroFeetY - heroH;

        // Shadow under the feet.
        for (int row = 0; row < 3; row++) {
            int half = 7 * s - row * 2 * s;
            if (half <= 0) break;
            graphics.fill(heroX - half, heroFeetY + row * 2, heroX + half, heroFeetY + row * 2 + 1, 0x33000000);
        }

        EaglerProfile.readIfNeeded();
        ensureSkinModels();
        PlayerSkin playerSkin = EaglerProfile.getPlayerSkin();
        Model.Simple model = playerSkin.model() == PlayerModelType.SLIM ? slimModel : wideModel;
        if (model != null && playerSkin.body() != null && playerSkin.body().texturePath() != null) {
            // Positive model yaw turns the face to the left, so invert the pointer offset. The
            // body's resting three-quarter angle is removed again, so the face still points at
            // the pointer instead of always looking 15 degrees off.
            float yaw = clamp((mouseX - heroX) * 1.1F, -50.0F, 50.0F);
            float pitch = clamp((mouseY - (boxY + heroH * 0.18F)) * 0.45F, -24.0F, 24.0F);
            ModelPart head = model.root().getChild("head");
            head.yRot = (float) Math.toRadians(-yaw + BODY_YAW);
            head.xRot = (float) Math.toRadians(-pitch - BODY_PITCH);

            float scale = FIT_SCALE * heroH / MODEL_HEIGHT;
            graphics.skin(model, playerSkin.body().texturePath(), scale, BODY_PITCH, BODY_YAW, -1.0625F,
                boxX, boxY, boxX + heroW, boxY + heroH);
        }

        String name = VBVProfile.name();
        if (name == null || name.isEmpty()) name = "Player";
        int nameW = font.width(name);
        int tagW = nameW + 16;
        int tagH = font.lineHeight + 6;
        int tagX = Math.max(4, Math.min(width - tagW - 4, heroX - tagW / 2));
        int tagY = Math.max(2, boxY - tagH - 8);
        graphics.fill(tagX, tagY, tagX + tagW, tagY + tagH, 0xD9000000);
        graphics.fill(tagX, tagY, tagX + 2, tagY + tagH, VBVTheme.accent());
        // Show the whole name: no width cap and no ellipsis.
        graphics.text(font, name, tagX + (tagW - nameW) / 2, tagY + 3, 0xFFFFFFFF, true);
    }

    private static float clamp(float value, float min, float max) {
        return value < min ? min : (value > max ? max : value);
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

    /** Dim behind the Play chooser and the dark pack panel the chooser buttons sit on. */
    private void renderChooserBackdrop(GuiGraphicsExtractor graphics) {
        int w = graphics.guiWidth();
        int h = graphics.guiHeight();
        graphics.fillGradient(0, 0, w, h, 0x66000000, 0xCC000000);
        nineSlice(graphics, PANEL, 16, 16, chooserX, chooserY, chooserW, chooserH, 1, 3);
    }

    /** The chooser's title and hint; the buttons are widgets, so this text must not overlap them. */
    private void renderChooserText(GuiGraphicsExtractor graphics) {
        String title = "Play";
        graphics.text(font, title, chooserX + (chooserW - font.width(title)) / 2, chooserY + 10, 0xFFFFFFFF, true);
        String hint = "Choose a world or a server.";
        graphics.text(font, hint, chooserX + (chooserW - font.width(hint)) / 2, chooserY + 22,
            VBVUi.TEXT_DIM, false);
    }

    // -------------------------------------------------------------------- input

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (VBVNotifications.isPanelOpen() && event.isEscape()) {
            // Escape closes the notification overlay first, not the menu behind it.
            VBVNotifications.closePanel();
            return true;
        }
        // 26.4.1 key events use SDL HID scancodes; these helpers check the right codes.
        boolean confirm = event.isConfirmation() || event.key() == VBVKeybinds.sdlScancode(32); // enter, keypad enter, space
        if (chooserOpen) {
            if (event.isEscape()) {
                closeChooser();
                return true;
            }
            if (event.isDown() || event.isUp()) {
                moveSelection(event.isUp() ? -1 : 1);
                return true;
            }
            if (confirm) {
                pressSelected();
                return true;
            }
            return titleKeyPressed(event);
        }
        if (event.isDown() || event.isUp()) {
            moveSelection(event.isUp() ? -1 : 1);
            return true;
        }
        if (confirm) {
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

    /** A dark-mode pack button; the primary Play row uses the blue recolour of the same pack. */
    private final class BedrockButton extends Button {
        private final Runnable action;
        private final int icon;
        private final boolean primary;
        boolean selectedRow;

        BedrockButton(String label, int icon, Runnable action, boolean primary) {
            super(0, 0, 1, 1, Component.literal(label), button -> action.run(), DEFAULT_NARRATION);
            this.action = action;
            this.icon = icon;
            this.primary = primary;
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics) {
            int mouseX = graphics.mouseX();
            int mouseY = graphics.mouseY();
            float a = 0.0F;
            int x = getX();
            int y = getY();
            int w = getWidth();
            int h = getHeight();
            boolean over = isMouseOver(mouseX, mouseY) || selectedRow;
            if (primary) {
                nineSlice(graphics, over ? BUTTON_BLUE_HOVER : BUTTON_BLUE, 9, 9, x, y, w, h, 1, 2);
            } else {
                nineSlice(graphics, BUTTON_DARK, 9, 9, x, y, w, h, 1, 2);
                if (over) {
                    graphics.fill(x + 1, y + 1, x + w - 1, y + h - 2, 0x18FFFFFF);
                }
            }
            if (selectedRow) {
                graphics.outline(x, y, w, h, primary ? 0xFFFFFFFF : 0x66FFFFFF);
            }
            int iconW = icon == ICON_SOCIAL ? 16 : 0;
            String text = VBVUi.fit(font, getMessage().getString(), Math.max(0, w - iconW - 12));
            int textX = x + iconW + (w - iconW - font.width(text)) / 2;
            int textY = y + (h - font.lineHeight) / 2;
            graphics.text(font, text, textX, textY, LABEL, true);
            if (icon == ICON_SOCIAL) {
                drawSocialIcon(graphics, x + 8, y + h / 2 - 5);
            }
        }
    }

    /**
     * Draws a small dark-mode pack texture as a nine-slice: fixed corners, stretched edges and
     * centre. {@code bottom} is the taller dark shadow row under the pack's button textures.
     */
    private static void nineSlice(GuiGraphicsExtractor graphics, Identifier texture, int texW, int texH,
                                  int x, int y, int w, int h, int border, int bottom) {
        int innerW = w - border * 2;
        int innerH = h - border - bottom;
        if (innerW <= 0 || innerH <= 0) {
            // Too small to slice: fall back to the pack's mid grey.
            graphics.fill(x, y, x + w, y + h, 0xFF393939);
            return;
        }
        int midW = texW - border * 2;
        int midH = texH - border - bottom;
        // Corners.
        blit(graphics, texture, x, y, 0, 0, border, border, border, border, texW, texH);
        blit(graphics, texture, x + w - border, y, texW - border, 0,
            border, border, border, border, texW, texH);
        blit(graphics, texture, x, y + h - bottom, 0, texH - bottom,
            border, bottom, border, bottom, texW, texH);
        blit(graphics, texture, x + w - border, y + h - bottom, texW - border, texH - bottom,
            border, bottom, border, bottom, texW, texH);
        // Edges.
        blit(graphics, texture, x + border, y, border, 0, innerW, border, midW, 1, texW, texH);
        blit(graphics, texture, x + border, y + h - bottom, border, texH - bottom,
            innerW, bottom, midW, bottom, texW, texH);
        blit(graphics, texture, x, y + border, 0, border, border, innerH, 1, midH, texW, texH);
        blit(graphics, texture, x + w - border, y + border, texW - border, border,
            border, innerH, 1, midH, texW, texH);
        // Centre.
        blit(graphics, texture, x + border, y + border, border, border,
            innerW, innerH, midW, midH, texW, texH);
    }

    private static void blit(GuiGraphicsExtractor graphics, Identifier texture, int x, int y,
                             int u, int v, int w, int h, int srcW, int srcH, int texW, int texH) {
        graphics.blit(GuiPipeline.TEXTURED, texture, x, y, u, v, w, h, srcW, srcH, texW, texH);
    }

    /** Two small people for the Social button. */
    private void drawSocialIcon(GuiGraphicsExtractor graphics, int x, int y) {
        graphics.fill(x + 1, y, x + 3, y + 2, LABEL);
        graphics.fill(x, y + 3, x + 4, y + 8, LABEL);
        graphics.fill(x + 5, y + 1, x + 7, y + 3, LABEL);
        graphics.fill(x + 4, y + 4, x + 8, y + 8, LABEL);
    }
}

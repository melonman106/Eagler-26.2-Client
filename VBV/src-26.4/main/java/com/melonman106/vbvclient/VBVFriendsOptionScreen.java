package com.melonman106.vbvclient;

import net.lax1dude.eaglercraft.v1_8.profile.EaglerProfile;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Friend options: the "Player Options" screen of the official 26.4 friends menu. It follows the
 * vanilla {@code PlayerOptionsScreen} layout: the title at y = 6, a 110 x 160 player portrait on
 * the left and a 200 px column of buttons on the right, with the Done button in the footer.
 * It holds the VBV actions: join the friend's voice chat and remove the friend (after the dark
 * friends confirm screen).
 */
public final class VBVFriendsOptionScreen extends Screen {
    private static final int HEADER_HEIGHT = 21;
    private static final int FOOTER_HEIGHT = 33;
    private static final int PORTRAIT_W = 110;
    private static final int PORTRAIT_H = 160;
    private static final int COLUMN_W = 200;
    private static final int SPACING = 10;
    private static final int PROFILE_H = 26;
    private static final int PROFILE_BOTTOM_PADDING = 14;
    private static final int BUTTON_SPACING = 6;
    private static final int ON_FF00FF00 = 0xFF00FF00;
    private static final int OFF_A0A0A0 = 0xFFA0A0A0;

    private final VBVFriendsScreen parent;
    private final String friendId;
    private final String friendName;
    private final boolean online;
    private final String server;
    private final int voice;

    // Layout, recomputed from the current size.
    private int portraitX;
    private int portraitY;
    private int colX;
    private int colY;
    private int joinY = -1;
    private int removeY = -1;

    public VBVFriendsOptionScreen(VBVFriendsScreen parent, String friendId, String friendName, boolean online,
                                  String server, int voice) {
        super(Component.literal("Player Options"));
        this.parent = parent;
        this.friendId = friendId;
        this.friendName = friendName == null ? "" : friendName;
        this.online = online;
        this.server = server == null ? "" : server;
        this.voice = voice;
    }

    private void computeLayout() {
        boolean canJoin = voice > 0 && !VBVVoice.inCall();
        int buttons = (canJoin ? 1 : 0) + 1;
        int columnH = PROFILE_H + PROFILE_BOTTOM_PADDING + buttons * 20 + (buttons - 1) * BUTTON_SPACING;
        int contentW = PORTRAIT_W + SPACING + COLUMN_W;
        int contentH = Math.max(PORTRAIT_H, columnH);
        int left = width / 2 - contentW / 2;
        int areaTop = HEADER_HEIGHT;
        int areaH = height - HEADER_HEIGHT - FOOTER_HEIGHT;
        int top = areaTop + Math.max(0, (areaH - contentH) / 2);
        portraitX = left;
        portraitY = top + (contentH - PORTRAIT_H) / 2;
        colX = left + PORTRAIT_W + SPACING;
        colY = top + (contentH - columnH) / 2;
        int y = colY + PROFILE_H + PROFILE_BOTTOM_PADDING;
        if (canJoin) {
            joinY = y;
            y += 20 + BUTTON_SPACING;
        } else {
            joinY = -1;
        }
        removeY = y;
    }

    @Override
    protected void init() {
        super.init();
        computeLayout();
        if (joinY >= 0) {
            addRenderableWidget(Button.builder(Component.literal("Join Voice Chat"), b -> {
                VBVVoice.join(friendId);
                VBVNav.open(parent);
            }).bounds(colX, joinY, COLUMN_W, 20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("Remove Friend"), b -> VBVNav.open(
            new VBVFriendsConfirmScreen("Remove Friend",
                "Are you sure you want to remove " + friendName + " from your Friends List?",
                "Remove", result -> {
                    if (result) {
                        VBVFriends.remove(friendId);
                    }
                    VBVNav.open(parent);
                }))).bounds(colX, removeY, COLUMN_W, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
            .bounds(colX, height - FOOTER_HEIGHT + (FOOTER_HEIGHT - 20) / 2, COLUMN_W, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        computeLayout();
        // Footer strip, as the vanilla PlayerOptionsScreen leaves its menu list background behind.
        graphics.fill(0, HEADER_HEIGHT, width, height - FOOTER_HEIGHT, 0x40000000);
        String title = "Player Options";
        graphics.text(font, title, width / 2 - font.width(title) / 2, 6, 0xFFFFFFFF, true);
        drawPortrait(graphics, portraitX, portraitY);

        // Profile widget: the 24 px face with 1 px frame, name and presence line (26 px high).
        drawFace(graphics, colX, colY, 24, friendName);
        int textX = colX + 26 + 5;
        int textW = COLUMN_W - 31;
        graphics.text(font, VBVUi.fit(font, friendName, textW), textX, colY + 3, 0xFFFFFFFF, true);
        boolean live = online || voice > 0;
        String status = voice > 0 ? "In a voice chat" : (online ? (server.isEmpty() ? "Online (World)" : "Online (Server)") : "Offline");
        graphics.text(font, VBVUi.fit(font, status, textW), textX, colY + 14, live ? ON_FF00FF00 : OFF_A0A0A0, false);

        super.extractRenderState(graphics);
    }

    private void drawPortrait(GuiGraphicsExtractor graphics, int x, int y) {
        graphics.fill(x, y, x + PORTRAIT_W, y + PORTRAIT_H, 0xFF000000);
        graphics.fill(x + 1, y + 1, x + PORTRAIT_W - 1, y + PORTRAIT_H - 1, 0xFF2B2B2B);
        graphics.fill(x + 12, y + PORTRAIT_H - 26, x + PORTRAIT_W - 12, y + PORTRAIT_H - 10, 0xFF1A1A1A);
        drawFace(graphics, x + (PORTRAIT_W - 74) / 2, y + 34, 72, friendName);
    }

    /** A default player face, or your own Eagler skin head for yourself. */
    private void drawFace(GuiGraphicsExtractor graphics, int x, int y, int size, String name) {
        graphics.fill(x, y, x + size + 2, y + size + 2, 0xFF000000);
        int fx = x + 1;
        int fy = y + 1;
        Identifier skin = null;
        if (name.equalsIgnoreCase(VBVFriends.name())) {
            EaglerProfile.readIfNeeded();
            skin = EaglerProfile.getActiveSkinResourceLocation();
        }
        if (skin != null) {
            graphics.blit(GuiPipeline.TEXTURED, skin, fx, fy, 8, 8, size, size, 8, 8, 64, 64);
            graphics.blit(GuiPipeline.TEXTURED, skin, fx, fy, 40, 8, size, size, 8, 8, 64, 64);
            return;
        }
        int hash = name == null ? 0 : Math.abs(name.hashCode());
        int[] skins = {0xFFC69C6D, 0xFFD8A47F, 0xFFB07A4E, 0xFFE0B58A, 0xFF9C6B45, 0xFFCFA37A};
        int[] hairs = {0xFF3B2A1A, 0xFF5A3A1E, 0xFF2A2A2A, 0xFF6B4A2B, 0xFF8A5A2B, 0xFF1E1E1E};
        int skinColor = skins[hash % skins.length];
        int hairColor = hairs[(hash / 7) % hairs.length];
        float u = size / 24.0F;
        graphics.fill(fx, fy, fx + size, fy + size, skinColor);
        part(graphics, fx, fy, u, 0, 0, 24, 8, hairColor);
        part(graphics, fx, fy, u, 0, 0, 3, 13, hairColor);
        part(graphics, fx, fy, u, 21, 0, 24, 13, hairColor);
        part(graphics, fx, fy, u, 6, 11, 9, 14, 0xFFFFFFFF);
        part(graphics, fx, fy, u, 15, 11, 18, 14, 0xFFFFFFFF);
        part(graphics, fx, fy, u, 7, 12, 9, 14, 0xFF2B2B2B);
        part(graphics, fx, fy, u, 16, 12, 18, 14, 0xFF2B2B2B);
        part(graphics, fx, fy, u, 10, 18, 14, 19, 0xFF8A5A45);
    }

    private static void part(GuiGraphicsExtractor graphics, int fx, int fy, float u, int x0, int y0, int x1, int y1,
                             int color) {
        graphics.fill(fx + Math.round(x0 * u), fy + Math.round(y0 * u), fx + Math.round(x1 * u),
            fy + Math.round(y1 * u), color);
    }

    @Override
    public void onClose() {
        VBVNav.open(parent);
    }
}

package com.melonman106.vbvclient;

import net.minecraft.resources.Identifier;

/**
 * Texture locations of Better Advancements (way2muchnoise/BetterAdvancements, "Don't Be a Jerk"
 * license). The files live in {@code assets/betteradvancements/textures/gui/} and are copied
 * unchanged from the upstream mod so the screen looks exactly like it does upstream.
 */
public final class BetterAdvancementsResources {
    public static final String ID = "betteradvancements";

    private static Identifier resourceLocation(String location) {
        return Identifier.fromNamespaceAndPath(ID, location);
    }

    public static final Identifier GUI_WINDOW = resourceLocation("textures/gui/window.png");
    public static final Identifier GUI_TABS = resourceLocation("textures/gui/tabs.png");
    public static final Identifier GUI_WIDGETS = resourceLocation("textures/gui/widgets.png");

    private BetterAdvancementsResources() {}
}

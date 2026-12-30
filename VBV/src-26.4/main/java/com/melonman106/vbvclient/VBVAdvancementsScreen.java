package com.melonman106.vbvclient;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientAdvancements;

/**
 * Advancements screen: a 1:1 port of Better Advancements by way2muchnoise
 * (see {@link BetterAdvancementsScreen} and the other {@code Better*} / {@code Criterion*} classes).
 * The upstream layout, textures, tooltips and controls are kept exactly as they are; the only
 * additions are the parent screen to return to (pause menu or game) and the switches on the Mods
 * page, which map onto Better Advancements' own settings.
 */
public final class VBVAdvancementsScreen extends BetterAdvancementsScreen {
    public VBVAdvancementsScreen(ClientAdvancements advancements, Screen lastScreen) {
        super(advancements, lastScreen);
    }
}

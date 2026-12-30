package com.melonman106.vbvclient;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.advancements.AdvancementsScreen;
import net.minecraft.client.multiplayer.ClientAdvancements;

/**
 * Opens the Better Advancements screen and holds the switches that the Mods page changes.
 *
 * <p>When the feature is turned off, the game's own {@link AdvancementsScreen} is opened, so the
 * switch is a real fallback and not just a hidden drawing path. The switches map onto Better
 * Advancements' own settings: requirement details select the criteria detail level, "on Shift only"
 * sets {@code requiresShift}, and "Sort tabs A-Z" sets {@code orderTabsAlphabetically}.</p>
 */
public final class VBVAdvancements {
    public static boolean enabled = true;
    public static boolean showCriteria = true;
    public static boolean criteriaOnShift = false;
    public static boolean alphabetical = false;

    private VBVAdvancements() {}

    public static void loadSettings(boolean active, boolean criteria, boolean shift, boolean sort) {
        enabled = active;
        showCriteria = criteria;
        criteriaOnShift = shift;
        alphabetical = sort;
    }

    /** Called from the patched advancement-screen open sites. */
    public static Screen open(ClientAdvancements advancements, Screen lastScreen) {
        if (!enabled) {
            return new AdvancementsScreen(advancements, lastScreen);
        }
        CriterionGrid.detailLevel = showCriteria ? CriteriaDetail.DEFAULT : CriteriaDetail.OFF;
        CriterionGrid.requiresShift = criteriaOnShift;
        BetterAdvancementsScreen.orderTabsAlphabetically = alphabetical;
        return new VBVAdvancementsScreen(advancements, lastScreen);
    }
}

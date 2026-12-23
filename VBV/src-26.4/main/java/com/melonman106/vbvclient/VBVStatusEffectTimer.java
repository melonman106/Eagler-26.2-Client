package com.melonman106.vbvclient;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;

/**
 * Native port of Status Effect Timer: prints each active effect's remaining time under its
 * vanilla HUD icon and its amplifier level in the icon's top-right corner.
 */
public final class VBVStatusEffectTimer {
    /** The mod is on by default, like the original Fabric mod with no config switch. */
    public static boolean enabled = true;
    private static final int TEXT_COLOR = -1711276033; // 0x99FFFFFF

    private VBVStatusEffectTimer() {}

    /** Called from {@code Hud.extractEffects} after each effect icon is drawn. */
    public static void drawOverlay(Minecraft client, GuiGraphicsExtractor graphics, MobEffectInstance effect, int x, int y) {
        if (!enabled || client == null || client.font == null || effect == null || graphics == null) return;
        String duration = durationText(effect);
        int durationWidth = client.font.width(duration);
        graphics.text(client.font, duration, x + 13 - durationWidth / 2, y + 14, TEXT_COLOR);
        int amplifier = effect.getAmplifier();
        if (amplifier > 0) {
            String amplifierText = amplifier < 10 ? I18n.get("enchantment.level." + (amplifier + 1)) : "**";
            int amplifierWidth = client.font.width(amplifierText);
            graphics.text(client.font, amplifierText, x + 22 - amplifierWidth, y + 3, TEXT_COLOR);
        }
    }

    static String durationText(MobEffectInstance effect) {
        if (effect.isInfiniteDuration()) return I18n.get("effect.duration.infinite");
        int ticks = Mth.floor(effect.getDuration());
        int seconds = ticks / 20;
        if (seconds >= 3600) return seconds / 3600 + "h";
        return seconds >= 60 ? seconds / 60 + "m" : String.valueOf(seconds);
    }
}

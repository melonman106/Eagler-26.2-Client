package com.melonman106.vbvclient.mods;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import java.util.List;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;

/** Draws the HUD panels declared by imported mods, using only data from content.json. */
public final class ModHud {
    private static final int PANEL = 0xB8101820;
    private static final int ACCENT = 0xFF66D9FF;
    private static final int TEXT = 0xFFFFFFFF;
    private static final int DIM = 0xFFB8D8E0;

    private ModHud() {}

    public static void render(GuiGraphicsExtractor graphics) {
        ModInteropRuntime.flushIfDirty();
        ModServerHandler.flushMapIfDue();
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null || minecraft.font == null) return;
        int stacked = 0;
        for (ModContent.HudDef def : ModContentBootstrap.huds()) {
            // A mod the player did not allow on this server shows nothing there (always allowed with no server).
            if (!ModServerContext.allowedHere(def.modId())) continue;
            Holder<MobEffect> effect = ModContentBootstrap.effect(def.effect());
            MobEffectInstance instance = effect == null ? null : minecraft.player.getEffect(effect);
            if (instance == null && !def.alwaysShow()) continue;

            Font font = minecraft.font;
            int nearby = -1;
            if (def.nearbyEntity() != null && minecraft.level != null) {
                EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.parse(def.nearbyEntity()));
                if (type != null) {
                    nearby = minecraft.level.getEntitiesOfClass(Entity.class,
                        minecraft.player.getBoundingBox().inflate(16.0D),
                        entity -> entity.isAlive() && entity.getType() == type).size();
                }
            }

            String timer = instance == null ? "Inactive" : duration(instance.getDuration());
            String nearbyLine = nearby < 0 ? "" : "Nearby: " + nearby;
            int textWidth = Math.max(font.width(def.title()), def.showTimer() ? font.width(timer) + 8 : 0);
            if (!nearbyLine.isEmpty()) textWidth = Math.max(textWidth, font.width(nearbyLine));
            int panelWidth = Math.max(132, 25 + textWidth + 8);
            int panelHeight = nearbyLine.isEmpty() ? 24 : 36;
            int x = (graphics.guiWidth() - panelWidth) / 2;
            int y = graphics.guiHeight() - 48 - panelHeight - stacked;
            if (y < 4) y = 4;
            stacked += panelHeight + 4;

            graphics.fill(x, y, x + panelWidth, y + panelHeight, PANEL);
            graphics.fill(x, y, x + 2, y + panelHeight, ACCENT);
            if (effect != null) {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, Hud.getMobEffectSprite(effect), x + 5, y + 4, 16, 16);
            }
            graphics.text(font, def.title(), x + 25, y + 5, TEXT, true);
            if (def.showTimer()) {
                graphics.text(font, timer, x + panelWidth - 5 - font.width(timer), y + 5, DIM, false);
            }
            if (!nearbyLine.isEmpty()) {
                graphics.text(font, nearbyLine, x + 25, y + 17, DIM, false);
            }
        }
        renderServerPanels(graphics, minecraft.font, graphics.guiWidth());
        if (minecraft.gui.screen() == null) {
            renderButtons(graphics, minecraft.font, graphics.guiWidth(), graphics.guiHeight());
        }
    }

    /** Draws the HUD panels a server pushed through vbvclient:mod_data, above the mod's own panels. */
    private static void renderServerPanels(GuiGraphicsExtractor graphics, Font font, int width) {
        List<ModServerHud.Panel> panels = ModServerHud.active();
        if (panels.isEmpty()) return;
        int y = 4;
        for (ModServerHud.Panel panel : panels) {
            // Turning a mod off on this server hides what the server pushed for it too, not only its own HUD.
            if (!ModServerContext.allowedHere(panel.modId())) continue;
            int textWidth = font.width(panel.title());
            for (String line : panel.lines()) textWidth = Math.max(textWidth, font.width(line));
            int panelWidth = Math.min(Math.max(80, width - 8), Math.max(96, textWidth + 10));
            int panelHeight = 17 + panel.lines().size() * 10;
            graphics.fill(4, y, 4 + panelWidth, y + panelHeight, PANEL);
            graphics.fill(4, y, 4 + panelWidth, y + 1, ACCENT);
            graphics.text(font, font.plainSubstrByWidth(panel.title(), panelWidth - 8), 8, y + 4, TEXT, true);
            int lineY = y + 15;
            for (String line : panel.lines()) {
                graphics.text(font, font.plainSubstrByWidth(line, panelWidth - 8), 8, lineY, DIM, false);
                lineY += 10;
            }
            y += panelHeight + 4;
            if (y > graphics.guiHeight() / 2) break;
        }
    }

    /** Draws the loaded mods' on-screen buttons. Returns true when at least one was drawn. */
    public static boolean renderButtons(GuiGraphicsExtractor graphics, Font font, int width, int height) {
        int drawn = 0;
        for (ModContent.ButtonDef def : ModContentBootstrap.buttons()) {
            if (!ModServerContext.allowedHere(def.modId())) continue;
            int x = buttonX(def, width);
            int y = buttonY(def, height);
            graphics.fill(x, y, x + def.width(), y + def.height(), PANEL);
            graphics.fill(x, y, x + def.width(), y + 1, ACCENT);
            graphics.fill(x, y + def.height() - 1, x + def.width(), y + def.height(), ACCENT);
            graphics.fill(x, y, x + 1, y + def.height(), ACCENT);
            graphics.fill(x + def.width() - 1, y, x + def.width(), y + def.height(), ACCENT);
            String label = font.plainSubstrByWidth(def.label(), Math.max(1, def.width() - 6));
            graphics.text(font, label, x + (def.width() - font.width(label)) / 2, y + (def.height() - 8) / 2, TEXT, false);
            drawn++;
        }
        return drawn > 0;
    }

    /** Runs the first button under the cursor. Used by the transparent mod-buttons screen. */
    public static boolean pressAt(double mouseX, double mouseY, int width, int height) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.player.connection == null) return false;
        List<ModContent.ButtonDef> buttons = ModContentBootstrap.buttons();
        for (int index = buttons.size() - 1; index >= 0; index--) {
            ModContent.ButtonDef def = buttons.get(index);
            if (!ModServerContext.allowedHere(def.modId())) continue;
            int x = buttonX(def, width);
            int y = buttonY(def, height);
            if (mouseX < x || mouseX >= x + def.width() || mouseY < y || mouseY >= y + def.height()) continue;
            if (def.command() != null) {
                String refusal = CommandGuard.check(def.command());
                if (refusal != null) {
                    minecraft.player.sendSystemMessage(Component.literal("That mod button's command is not allowed."));
                    return true;
                }
                minecraft.player.connection.sendCommand(def.command());
            } else {
                minecraft.player.sendSystemMessage(Component.literal(def.message()));
            }
            return true;
        }
        return false;
    }

    private static int buttonX(ModContent.ButtonDef def, int width) {
        switch (def.anchor()) {
            case "top_right": case "bottom_right": return width - def.width() - def.x();
            case "center": return (width - def.width()) / 2 + def.x();
            default: return def.x();
        }
    }

    private static int buttonY(ModContent.ButtonDef def, int height) {
        switch (def.anchor()) {
            case "bottom_left": case "bottom_right": return height - def.height() - def.y();
            case "center": return (height - def.height()) / 2 + def.y();
            default: return def.y();
        }
    }

    private static String duration(int ticks) {
        int seconds = Math.max(0, ticks) / 20;
        return (seconds / 60) + ":" + (seconds % 60 < 10 ? "0" : "") + (seconds % 60);
    }
}

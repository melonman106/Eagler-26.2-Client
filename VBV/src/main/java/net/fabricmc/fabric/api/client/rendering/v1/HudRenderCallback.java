package net.fabricmc.fabric.api.client.rendering.v1;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Eagler-native HUD callback, fired after vanilla HUD extraction while the HUD is shown. */
@FunctionalInterface
public interface HudRenderCallback {
    Event<HudRenderCallback> EVENT = EventFactory.createArrayBacked(
        HudRenderCallback.class, callbacks -> (client, graphics, tickCounter) -> {
            for (HudRenderCallback callback : callbacks) callback.onHudRender(client, graphics, tickCounter);
        });

    void onHudRender(Minecraft client, GuiGraphicsExtractor graphics, DeltaTracker tickCounter);

    static void fire(Minecraft client, GuiGraphicsExtractor graphics, DeltaTracker tickCounter) {
        // F1 (keyToggleGui) hides the vanilla HUD; hide the VBV HUD overlays with it.
        if (client.gui == null || client.gui.hud == null || client.gui.hud.isHidden()) return;
        EVENT.invoker().onHudRender(client, graphics, tickCounter);
    }
}

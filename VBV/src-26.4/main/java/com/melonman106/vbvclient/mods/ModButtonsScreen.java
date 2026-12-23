package com.melonman106.vbvclient.mods;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import com.melonman106.vbvclient.VBVClient;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * A transparent overlay that shows the loaded mods' on-screen buttons and makes them clickable while the mouse cursor
 * is free. It is opened with the "Mod buttons" key (M by default) because the normal in-game HUD has no cursor; the
 * same buttons are drawn on the HUD all the time so a player can see what a mod offers.
 */
public final class ModButtonsScreen extends Screen {
    public ModButtonsScreen() {
        super(Component.literal("Mod Buttons"));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        super.extractRenderState(graphics);
        graphics.fill(0, 0, this.width, this.height, 0x66000000);
        if (!ModHud.renderButtons(graphics, this.font, this.width, this.height)) {
            String empty = "No mod buttons are loaded.";
            graphics.text(this.font, empty, (this.width - this.font.width(empty)) / 2, this.height / 2, 0xFFFFFFFF, true);
        }
        String hint = "Click a mod button  -  the Mod buttons key or Esc closes this";
        graphics.text(this.font, hint, (this.width - this.font.width(hint)) / 2, this.height - 18, 0xFFB8D8E0, false);
    }

    @Override
    public boolean keyPressed(final KeyEvent event) {
        // The key that opens this overlay closes it again, even after rebinding; Esc is handled by Screen.
        if (VBVClient.isModButtonsKey(event)) {
            this.onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseClicked(final MouseButtonEvent click, final boolean doubleClick) {
        if (super.mouseClicked(click, doubleClick)) return true;
        return ModHud.pressAt(click.x(), click.y(), this.width, this.height);
    }
}

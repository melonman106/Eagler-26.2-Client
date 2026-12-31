package com.melonman106.vbvclient;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/**
 * Options &gt; Modded Settings &gt; Keybinds...: rebinds every VBV client hotkey.
 *
 * <p>Click a row, press the key you want, and the change is applied and written to the VBV settings
 * immediately. Escape cancels the key that is being captured (a second Escape closes the screen).
 * If two actions end up on the same key a warning is shown above the buttons; both still fire.</p>
 */
public final class VBVKeybindConfigScreen extends Screen {
    private static final int WARN = 0xFFFFC46B;

    private final Screen parent;
    private int listening = -1;
    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int footerY;

    public VBVKeybindConfigScreen(Screen parent) {
        super(Component.literal("VBV Keybinds"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        listening = -1;
        int rowW = Math.min(300, width - 24);
        int left = width / 2 - rowW / 2;
        // Kept below the hint line: the card's top separator must not cut through the text.
        int top = 42;
        int footerH = height < 220 ? 18 : 20;
        footerY = height - footerH - 8;
        int available = Math.max(60, footerY - 18 - top);
        int gap = available >= VBVKeybinds.COUNT * 24 ? 4 : available >= VBVKeybinds.COUNT * 15 ? 2 : 1;
        // 9, not 14: with nine actions the rows must still end above the footer on a 180 px GUI.
        int rowH = Math.max(9, Math.min(20, (available - gap * (VBVKeybinds.COUNT - 1)) / VBVKeybinds.COUNT));
        int y = top;
        for (int action = 0; action < VBVKeybinds.COUNT; action++) {
            final int index = action;
            addRenderableWidget(new VBVUi.OptionButton(left, y, rowW, rowH,
                () -> VBVKeybinds.name(index),
                () -> listening == index ? "Press a key..." : VBVKeybinds.keyName(VBVKeybinds.code(index)),
                button -> beginListening(index)));
            y += rowH + gap;
        }
        int bottom = y - gap;
        panelX = left - 6;
        panelY = top - 6;
        panelW = rowW + 12;
        panelH = bottom - top + 12;
        int half = (rowW - 4) / 2;
        addRenderableWidget(Button.builder(Component.literal("Reset to Defaults"), button -> {
            VBVKeybinds.resetAll();
            applyAndSave();
        }).bounds(left, footerY, half, footerH).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
            .bounds(left + half + 4, footerY, rowW - half - 4, footerH).build());
    }

    private void beginListening(int action) {
        listening = action;
    }

    private static void applyAndSave() {
        VBVExtraFeatures.applyConfiguredBindings();
        VBVConfigStore.saveAll();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (listening >= 0) {
            int action = listening;
            listening = -1;
            // Escape cancels the capture instead of closing the screen.
            if (!event.isEscape()) {
                // KeyEvent.key() is a 26.4.1 SDL HID scancode; saved settings hold GLFW key codes.
                int keyCode = VBVKeybinds.glfwFromScancode(event.key());
                if (keyCode >= VBVKeybinds.MIN_CODE && keyCode <= VBVKeybinds.MAX_CODE) {
                    VBVKeybinds.set(action, keyCode);
                    applyAndSave();
                }
            }
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        listening = -1;
        VBVConfigStore.saveAll();
        VBVNav.open(parent);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        VBVUi.panel(graphics, panelX, panelY, panelW, panelH);
        super.extractRenderState(graphics);
        String heading = title.getString();
        graphics.text(font, heading, width / 2 - font.width(heading) / 2, 10, VBVUi.TEXT, true);
        String hint = listening >= 0
            ? "Press the key you want, or Escape to cancel."
            : "Click a key, then press the new one. Escape closes this menu.";
        hint = VBVUi.fit(font, hint, width - 16);
        graphics.text(font, hint, width / 2 - font.width(hint) / 2, 23, VBVUi.TEXT_DIM, true);
        String conflict = conflictWarning();
        if (!conflict.isEmpty() && height >= 210) {
            conflict = VBVUi.fit(font, conflict, width - 16);
            graphics.text(font, conflict, width / 2 - font.width(conflict) / 2, footerY - 12, WARN, true);
        }
    }

    private static String conflictWarning() {
        for (int a = 0; a < VBVKeybinds.COUNT; a++) {
            for (int b = a + 1; b < VBVKeybinds.COUNT; b++) {
                if (VBVKeybinds.code(a) == VBVKeybinds.code(b)) {
                    return VBVKeybinds.name(a) + " and " + VBVKeybinds.name(b) + " share a key";
                }
            }
        }
        return "";
    }
}

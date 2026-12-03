package com.melonman106.vbvclient;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Settings for the Punchy resource-pack hand animation port. It replaces the old
 * first-person hand position area in Modded Settings; the native fallback is still
 * available to the renderer but Punchy is the mod-facing control now.
 */
public final class VBVPunchyConfigScreen extends Screen {
    private final Screen parent;

    public VBVPunchyConfigScreen(Screen parent) {
        super(Component.literal("Punchy"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        int rowH = Math.max(22, Math.min(28, (height - 96) / 5));
        int y = Math.max(48, height / 2 - rowH * 2);

        addRenderableWidget(Button.builder(toggleLabel(), button -> {
            VBVPunchy.toggle();
            VBVConfigStore.saveAll();
            button.setMessage(toggleLabel());
        }).bounds(width / 2 - 130, y, 260, 20).build());
        y += rowH;

        addAxisRow(y, "Side (X)", 0); y += rowH;
        addAxisRow(y, "Height (Y)", 1); y += rowH;
        addAxisRow(y, "Depth (Z)", 2); y += rowH;

        addRenderableWidget(Button.builder(Component.literal("Reset item position"), button -> {
            VBVPunchy.resetOffsets();
            VBVConfigStore.saveAll();
            VBVNav.open(new VBVPunchyConfigScreen(parent));
        }).bounds(width / 2 - 130, y, 260, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
            .bounds(width / 2 - 50, height - 28, 100, 20).build());
    }

    private void addAxisRow(int y, String label, int axis) {
        int cx = width / 2;
        Button value = Button.builder(axisLabel(label, axis), button -> { })
            .bounds(cx - 70, y, 140, 20).build();
        value.active = false;
        addRenderableWidget(value);
        addStep(cx - 130, y, "-5", axis, -5, label, value);
        addStep(cx - 100, y, "-1", axis, -1, label, value);
        addStep(cx + 70, y, "+1", axis, 1, label, value);
        addStep(cx + 100, y, "+5", axis, 5, label, value);
    }

    private void addStep(int x, int y, String text, int axis, int delta, String label, Button value) {
        addRenderableWidget(Button.builder(Component.literal(text), button -> {
            int px = VBVPunchy.getOffsetX();
            int py = VBVPunchy.getOffsetY();
            int pz = VBVPunchy.getOffsetZ();
            if (axis == 0) px += delta;
            else if (axis == 1) py += delta;
            else pz += delta;
            VBVPunchy.setOffsets(px, py, pz);
            VBVConfigStore.saveAll();
            value.setMessage(axisLabel(label, axis));
        }).bounds(x, y, 30, 20).build());
    }

    private static Component axisLabel(String label, int axis) {
        int v = axis == 0 ? VBVPunchy.getOffsetX() : axis == 1 ? VBVPunchy.getOffsetY() : VBVPunchy.getOffsetZ();
        return Component.literal(label + ": " + (v > 0 ? "+" : "") + v);
    }

    private static Component toggleLabel() {
        return Component.literal("Punchy pack animations: " + (VBVPunchy.isEnabled() ? "ON" : "OFF"));
    }

    @Override
    public void onClose() {
        VBVConfigStore.saveAll();
        VBVNav.open(parent);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        String heading = title.getString();
        graphics.text(font, heading, width / 2 - font.width(heading) / 2, 14, 0xFFFFFFFF, true);
        String note = "Put a Punchy pack in your resource packs, then press F3+T.";
        graphics.text(font, note, width / 2 - font.width(note) / 2, 30, 0xFFAAAAAA, false);
        String status = "Loaded: " + VBVPunchy.status();
        graphics.text(font, status, width / 2 - font.width(status) / 2, height - 52,
            VBVPunchy.isActive() ? 0xFF7BE07B : 0xFFAAAAAA, true);
        String units = "Units are 1/100 block. Depth + = closer, Height + = higher.";
        graphics.text(font, units, width / 2 - font.width(units) / 2, height - 40, 0xFFAAAAAA, false);
    }
}

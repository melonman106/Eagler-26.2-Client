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
    /** Rows stay 24 px apart so five controls, the status line and Done fit a 240 px GUI. */
    private static final int ROW = 24;
    private final Screen parent;
    /** Top of the status line, set by {@link #init()}. */
    private int statusY;

    public VBVPunchyConfigScreen(Screen parent) {
        super(Component.literal("Punchy"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        int y = controlsTop();

        addRenderableWidget(Button.builder(toggleLabel(), button -> {
            VBVPunchy.toggle();
            VBVConfigStore.saveAll();
            button.setMessage(toggleLabel());
        }).bounds(width / 2 - 130, y, 260, 20).build());
        y += ROW;

        addAxisRow(y, "Side (X)", 0); y += ROW;
        addAxisRow(y, "Height (Y)", 1); y += ROW;
        addAxisRow(y, "Depth (Z)", 2); y += ROW;

        addRenderableWidget(Button.builder(Component.literal("Reset item position"), button -> {
            VBVPunchy.resetOffsets();
            VBVConfigStore.saveAll();
            VBVNav.open(new VBVPunchyConfigScreen(parent));
        }).bounds(width / 2 - 130, y, 260, 20).build());
        statusY = y + 28;

        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
            .bounds(width / 2 - 50, height - 28, 100, 20).build());
    }

    /** First control row: low enough for the heading and note, leaving room for status and Done. */
    private int controlsTop() {
        return Math.max(52, height / 2 - 60);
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
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        int panelX = Math.max(2, width / 2 - 136);
        int panelRight = Math.min(width - 2, width / 2 + 136);
        int panelTop = controlsTop() - 6;
        int panelBottom = Math.min(height - 34, controlsTop() + 5 * ROW);
        VBVUi.panel(graphics, panelX, panelTop, panelRight - panelX, panelBottom - panelTop);
        super.extractRenderState(graphics);
        String heading = title.getString();
        graphics.text(font, heading, width / 2 - font.width(heading) / 2, 14, 0xFFFFFFFF, true);
        String note = VBVUi.fit(font, "Put a Punchy pack in your resource packs, then press F3+T.", width - 16);
        graphics.text(font, note, width / 2 - font.width(note) / 2, 30, 0xFFAAAAAA, false);
        // An error message can be long; ellipsize it instead of running off both edges.
        String status = VBVUi.fit(font, "Loaded: " + VBVPunchy.status(), width - 16);
        graphics.text(font, status, width / 2 - font.width(status) / 2, statusY,
            VBVPunchy.isActive() ? 0xFF7BE07B : 0xFFAAAAAA, true);
        String units = VBVUi.fit(font, "Units are 1/100 block. Depth + = closer, Height + = higher.", width - 16);
        graphics.text(font, units, width / 2 - font.width(units) / 2, statusY + font.lineHeight + 2,
            0xFFAAAAAA, false);
    }
}

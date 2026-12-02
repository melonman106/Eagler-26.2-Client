package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * "Modded Settings", reached from the Options menu. Holds VBV's own client settings that do not
 * belong in vanilla's video or controls screens, starting with Level of Detail (LOD).
 */
public final class VBVModdedSettingsScreen extends Screen {
    private static final int TEXT_DIM = 0xFFB8B0A0;
    private static final int ERROR = 0xFFFF6B6B;

    private final Screen parent;
    private Button lodButton;
    private Button cullingButton;
    private Button meterButton;
    private Button cemButton;
    private Button cemAnimButton;
    private Button ctmButton;
    private Button autoQualityButton;
    private int lodDescY;
    private int descMax = 5;
    private int headingY = 14;

    public VBVModdedSettingsScreen(Screen parent) {
        super(Component.literal("Modded Settings"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        int cx = width / 2;
        int rowW = Math.min(280, width - 24);
        int left = cx - rowW / 2;
        // Three layouts so the full button grid still fits: tiny (GUI scale 4), compact and roomy.
        int mode = height < 250 ? 0 : (height < 300 ? 1 : 2);
        int btnH = mode == 0 ? 18 : 20;
        int gap = mode == 0 ? 1 : (mode == 1 ? 2 : 4);
        int y = mode == 0 ? 20 : (mode == 1 ? 24 : 34);
        descMax = mode == 0 ? 2 : (mode == 1 ? 3 : 5);
        headingY = mode == 0 ? 6 : (mode == 1 ? 8 : 14);

        lodButton = Button.builder(lodLabel(), button -> {
            VBVLod.cycle(1);
            VBVConfigStore.saveAll();
            button.setMessage(lodLabel());
        }).bounds(left, y, rowW, btnH).build();
        addRenderableWidget(lodButton);
        y += btnH + gap;
        lodDescY = y;

        // The description block is drawn between the LOD button and the link buttons.
        y += descMax * (font.lineHeight + 1) + (mode == 0 ? 4 : 6);

        // Two-column grid: links on the first rows, then the performance tools.
        int half = (rowW - 4) / 2;
        int right = left + half + 4;
        addRenderableWidget(Button.builder(Component.literal("Mod Settings..."),
            button -> VBVNav.open(new VBVModsScreen(this))).bounds(left, y, half, btnH).build());
        addRenderableWidget(Button.builder(Component.literal("Hand Position..."),
            button -> VBVNav.open(new VBVFirstPersonAnimationsConfigScreen(this))).bounds(right, y, half, btnH).build());
        y += btnH + gap;
        addRenderableWidget(Button.builder(Component.literal("Menu Colour..."),
            button -> VBVNav.open(new VBVLauncherScreen(this, VBVLauncherScreen.Tab.APPEARANCE))).bounds(left, y, half, btnH).build());
        cullingButton = Button.builder(cullingLabel(), button -> {
            VBVEntityCulling.toggle();
            VBVConfigStore.saveAll();
            button.setMessage(cullingLabel());
        }).bounds(right, y, half, btnH).build();
        addRenderableWidget(cullingButton);
        y += btnH + gap;
        meterButton = Button.builder(meterLabel(), button -> {
            VBVPerf.toggleMeter();
            VBVConfigStore.saveAll();
            button.setMessage(meterLabel());
        }).bounds(left, y, half, btnH).build();
        addRenderableWidget(meterButton);
        addRenderableWidget(Button.builder(Component.literal("Copy Perf Report"), button -> {
            VBVPerf.copyReport();
            button.setMessage(Component.literal("Copied!"));
        }).bounds(right, y, half, btnH).build());
        y += btnH + gap;
        // Three short buttons so the CEM/CTM row still fits on a small window. Models and CTM are
        // both baked into the resource reload, so a change shows after F3+T; the README says so.
        int third = (rowW - 8) / 3;
        int thirdMid = left + third + 4;
        int thirdRight = thirdMid + third + 4;
        cemButton = Button.builder(cemLabel(), button -> {
            VBVCem.toggle();
            VBVConfigStore.saveAll();
            button.setMessage(cemLabel());
        }).bounds(left, y, third, btnH).build();
        addRenderableWidget(cemButton);
        // The animation formulas of a custom model apply immediately, no resource reload needed.
        cemAnimButton = Button.builder(cemAnimLabel(), button -> {
            VBVCem.cycleAnimations();
            VBVConfigStore.saveAll();
            button.setMessage(cemAnimLabel());
        }).bounds(thirdMid, y, third, btnH).build();
        addRenderableWidget(cemAnimButton);
        // Connected textures replace full block faces; their tiles are added to the block atlas
        // during a resource reload, so turning this on takes effect after F3+T.
        ctmButton = Button.builder(ctmLabel(), button -> {
            VBVCtm.toggle();
            VBVConfigStore.saveAll();
            button.setMessage(ctmLabel());
        }).bounds(thirdRight, y, third, btnH).build();
        addRenderableWidget(ctmButton);
        y += btnH + gap;
        addRenderableWidget(Button.builder(Component.literal("Keybinds..."),
            button -> VBVNav.open(new VBVKeybindConfigScreen(this))).bounds(left, y, half, btnH).build());
        addRenderableWidget(Button.builder(lowEndLabel(), button -> {
            VBVPerf.applyLowEndMode();
            button.setMessage(lowEndLabel());
            // The profile changes several rows' settings, so keep their labels in step with it.
            if (meterButton != null) meterButton.setMessage(meterLabel());
            if (lodButton != null) lodButton.setMessage(lodLabel());
            if (cemButton != null) cemButton.setMessage(cemLabel());
            if (cemAnimButton != null) cemAnimButton.setMessage(cemAnimLabel());
            if (ctmButton != null) ctmButton.setMessage(ctmLabel());
            if (autoQualityButton != null) autoQualityButton.setMessage(autoQualityLabel());
        }).bounds(right, y, half, btnH).build());

        // A long view and a small heap: the profile keeps 20 chunks and drops the optional extras
        // that cost the most, without touching sky, particles, shadows or the render distance itself.
        y += btnH + gap;
        addRenderableWidget(Button.builder(longViewLabel(), button -> {
            VBVPerf.applyLongViewMode();
            button.setMessage(longViewLabel());
            if (meterButton != null) meterButton.setMessage(meterLabel());
            if (lodButton != null) lodButton.setMessage(lodLabel());
            if (cemButton != null) cemButton.setMessage(cemLabel());
            if (cemAnimButton != null) cemAnimButton.setMessage(cemAnimLabel());
            if (ctmButton != null) ctmButton.setMessage(ctmLabel());
            if (cullingButton != null) cullingButton.setMessage(cullingLabel());
            if (autoQualityButton != null) autoQualityButton.setMessage(autoQualityLabel());
        }).bounds(left, y, rowW, btnH).build());

        // Diagnostics shows what the client actually loaded (models, layers, LOD mesh) and the
        // automatic quality governor can be switched off here without hunting through menus.
        y += btnH + gap;
        addRenderableWidget(Button.builder(Component.literal("Diagnostics..."),
            button -> VBVNav.open(new VBVDiagnosticsScreen(this))).bounds(left, y, half, btnH).build());
        autoQualityButton = addRenderableWidget(Button.builder(autoQualityLabel(), button -> {
            VBVAdaptive.toggle();
            VBVConfigStore.saveAll();
            button.setMessage(autoQualityLabel());
        }).bounds(right, y, half, btnH).build());

        int doneH = mode == 0 ? 18 : 20;
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
            .bounds(cx - 100, height - (mode == 0 ? 21 : 27), 200, doneH).build());
    }

    private static Component cullingLabel() {
        return Component.literal("Entity Culling: " + (VBVEntityCulling.isEnabled() ? "ON" : "OFF"));
    }

    private static Component cemLabel() {
        return Component.literal("Models: " + (VBVCem.isEnabled() ? "ON" : "OFF"));
    }

    private static Component ctmLabel() {
        return Component.literal("CTM: " + (VBVCtm.isEnabled() ? "ON" : "OFF"));
    }

    private static Component cemAnimLabel() {
        return Component.literal("Anim: " + VBVCem.animationsLabel());
    }

    private static Component longViewLabel() {
        return Component.literal(VBVPerf.isLongViewMode()
            ? "20 Chunk Mode: ON (extras off, view kept)" : "20 Chunk Mode (long view, small heap)");
    }

    private static Component lowEndLabel() {
        return Component.literal(VBVPerf.isLowEndMode() ? "Low-End Mode: on" : "Low-End Mode");
    }

    private static Component autoQualityLabel() {
        return Component.literal("Auto Quality: " + (VBVAdaptive.isEnabled() ? "ON" : "OFF"));
    }

    private static Component meterLabel() {
        return Component.literal("FPS Meter: " + (VBVPerf.isMeter() ? "ON" : "OFF"));
    }

    private static Component lodLabel() {
        return Component.literal("Level of Detail (LOD): " + VBVLod.name());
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
        graphics.text(font, heading, width / 2 - font.width(heading) / 2, headingY, 0xFFFFFFFF, true);

        int rowW = Math.min(280, width - 24);
        int left = width / 2 - rowW / 2;
        int level = VBVLod.getLevel();
        List<String> lines = new ArrayList<>();
        String failure = VBVLod.failure();
        if (!failure.isEmpty()) {
            lines.addAll(wrap("LOD switched itself off after an error: " + failure + " Pick a level again to retry.", rowW));
        } else if (level == VBVLod.OFF) {
            lines.addAll(wrap(VBVLod.detail(level), rowW));
            lines.addAll(wrap("Turn it on to draw simplified terrain far past your render distance.", rowW));
        } else {
            lines.addAll(wrap(VBVLod.detail(level), rowW));
            lines.addAll(wrap("Reach " + VBVLod.rangeChunks() + " chunks. Draws beyond your Render Distance ("
                + minecraft.options.getEffectiveRenderDistance() + ").", rowW));
            lines.addAll(wrap("Remembered terrain: " + VBVLodCache.size() + " chunks (fills in as you explore).", rowW));
        }
        int maxLines = descMax;
        int color = failure.isEmpty() ? TEXT_DIM : ERROR;
        for (int i = 0; i < lines.size() && i < maxLines; i++) {
            graphics.text(font, lines.get(i), left, lodDescY + i * (font.lineHeight + 1), color, true);
        }
    }

    private List<String> wrap(String text, int maxWidth) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String candidate = line.length() == 0 ? word : line + " " + word;
            if (font.width(candidate) > maxWidth && line.length() > 0) {
                out.add(line.toString());
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(candidate);
            }
        }
        if (line.length() > 0) {
            out.add(line.toString());
        }
        return out;
    }
}

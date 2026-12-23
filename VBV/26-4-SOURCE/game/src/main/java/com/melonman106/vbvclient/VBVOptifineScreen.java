package com.melonman106.vbvclient;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * OptiFine-format resource-pack settings. Connected textures and custom entity
 * models used to live in Modded Settings; they belong with the OptiFine entry in
 * the Mods list, where a pack's OptiFine features are described.
 */
public final class VBVOptifineScreen extends Screen {
    private final Screen parent;
    private boolean wasEmissive;
    private boolean wasCit;

    public VBVOptifineScreen(Screen parent) {
        super(Component.literal("OptiFine"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        wasEmissive = VBVEmissive.isEnabled();
        wasCit = VBVCit.isEnabled();
        int cx = width / 2;
        int w = Math.min(300, width - 24);
        int y = 58;

        addRenderableWidget(Button.builder(modelsLabel(), button -> {
            VBVCem.toggle();
            VBVConfigStore.saveAll();
            button.setMessage(modelsLabel());
        }).bounds(cx - w / 2, y, w, 20).build());
        y += 26;

        addRenderableWidget(Button.builder(animationLabel(), button -> {
            VBVCem.cycleAnimations();
            VBVConfigStore.saveAll();
            button.setMessage(animationLabel());
        }).bounds(cx - w / 2, y, w, 20).build());
        y += 26;

        addRenderableWidget(Button.builder(ctmLabel(), button -> {
            VBVCtm.toggle();
            VBVConfigStore.saveAll();
            button.setMessage(ctmLabel());
        }).bounds(cx - w / 2, y, w, 20).build());
        y += 26;

        addRenderableWidget(Button.builder(emissiveLabel(), button -> {
            VBVEmissive.toggle();
            VBVConfigStore.saveAll();
            button.setMessage(emissiveLabel());
        }).bounds(cx - w / 2, y, w, 20).build());
        y += 26;

        addRenderableWidget(Button.builder(citLabel(), button -> {
            VBVCit.toggle();
            VBVConfigStore.saveAll();
            button.setMessage(citLabel());
        }).bounds(cx - w / 2, y, w, 20).build());
        y += 32;

        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
            .bounds(cx - 100, height - 28, 200, 20).build());
    }

    private static Component modelsLabel() {
        return Component.literal("Custom Entity Models (EMF): " + (VBVCem.isEnabled() ? "ON" : "OFF"));
    }

    private static Component animationLabel() {
        return Component.literal("Model Anim: " + VBVCem.animationsLabel());
    }

    private static Component ctmLabel() {
        return Component.literal("Connected Textures (CTM): " + (VBVCtm.isEnabled() ? "ON" : "OFF"));
    }

    private static Component emissiveLabel() {
        return Component.literal("Emissive Textures: " + (VBVEmissive.isEnabled() ? "ON" : "OFF"));
    }

    private static Component citLabel() {
        return Component.literal("Custom Item Textures (CIT): " + (VBVCit.isEnabled() ? "ON" : "OFF"));
    }

    @Override
    public void onClose() {
        VBVConfigStore.saveAll();
        boolean changed = wasEmissive != VBVEmissive.isEnabled() || wasCit != VBVCit.isEnabled();
        VBVNav.open(parent);
        if (changed) minecraft.reloadResourcePacks();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        super.extractRenderState(graphics);
        String heading = title.getString();
        graphics.text(font, heading, width / 2 - font.width(heading) / 2, 14, 0xFFFFFFFF, true);
        String note = "Models, connected textures, emissive maps and CIT rules are read during a resource reload; closing this page reloads them when a switch changed.";
        int wrap = Math.min(320, width - 24);
        int left = width / 2 - wrap / 2;
        int y = 32;
        for (String line : wrap(note, wrap)) {
            graphics.text(font, line, left, y, 0xFFAAAAAA, false);
            y += font.lineHeight + 1;
        }
    }

    private java.util.List<String> wrap(String text, int maxWidth) {
        java.util.List<String> out = new java.util.ArrayList<>();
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
        if (line.length() > 0) out.add(line.toString());
        return out;
    }
}

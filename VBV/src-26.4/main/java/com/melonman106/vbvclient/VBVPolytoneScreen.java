package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The Polytone page behind the Mods list: one switch and an honest report of what the selected
 * packs provided and what this port does not read.
 */
public final class VBVPolytoneScreen extends Screen {
    private static final int TEXT = 0xFFAAAAAA;
    private static final int HEADING = 0xFFFFFFFF;
    private static final int NOTE = 0xFFFFB070;

    private final Screen parent;
    private Button toggle;
    private boolean wasEnabled;
    private String selfTestResult = "";

    public VBVPolytoneScreen(Screen parent) {
        super(Component.literal("Polytone"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        wasEnabled = VBVPolytone.isEnabled();
        int cx = width / 2;
        int buttonWidth = Math.min(220, width - 24);
        toggle = addRenderableWidget(Button.builder(toggleLabel(), button -> {
            VBVPolytone.toggle();
            VBVConfigStore.saveAll();
            button.setMessage(toggleLabel());
        }).bounds(cx - buttonWidth / 2, 34, buttonWidth, 20).build());
        int configWidth = Math.min(150, (buttonWidth - 4) / 2);
        boolean hasConfig = !VBVPolytone.configEntries().isEmpty();
        if (hasConfig) {
            addRenderableWidget(Button.builder(Component.literal("Configure..."), button ->
                VBVNav.open(new VBVPolytoneConfigScreen(this)))
                .bounds(cx - configWidth - 2, 58, configWidth, 20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("Self-test"), button -> {
            selfTestResult = VBVPolytone.selfTest();
            button.setMessage(Component.literal("Self-test done"));
        }).bounds(hasConfig ? cx + 2 : cx - 60, 58, hasConfig ? configWidth : 120, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
            .bounds(cx - 100, height - 28, 200, 20).build());
    }

    private static Component toggleLabel() {
        return Component.literal("Polytone: " + (VBVPolytone.isEnabled() ? "ON" : "OFF"));
    }

    @Override
    public void onClose() {
        VBVConfigStore.saveAll();
        boolean changed = wasEnabled != VBVPolytone.isEnabled();
        VBVNav.open(parent);
        // Turning the feature on or off only changes the next resource scan.
        if (changed) minecraft.reloadResourcePacks();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        super.extractRenderState(graphics);
        String title = "Polytone";
        graphics.text(font, title, width / 2 - font.width(title) / 2, 8, HEADING, true);

        int wrapWidth = Math.min(340, width - 32);
        int left = width / 2 - wrapWidth / 2;
        int y = 86;
        int lineHeight = font.lineHeight + 1;
        List<String> lines = new ArrayList<>();
        lines.addAll(wrap(VBVPolytone.summary(), wrapWidth));
        if (!selfTestResult.isEmpty()) lines.addAll(wrap(selfTestResult, wrapWidth));
        lines.add("");
        lines.addAll(wrap("Ported: config entries and conditional overlays, block and fluid colormaps, the four biome_colors functions, map.* palette colours and per-block map_color, biome and dimension environment attributes (sky, fog, cloud, water fog, sunrise, fog distances), custom particles and their texture lists, block and entity particle emitters (including block tags), nested emitters and particle modifiers. Modloaded answers yes for polytone.", wrapWidth));
        lines.addAll(wrap("Not ported: custom lightmaps and sky textures, post shaders, 3-D particle models (drawn flat), GPU particle shaders (drawn flat), particle sounds, GUI edits, item modifiers, fluid fog overrides, legacy block_properties, biome-compound colormaps, color_modifier, block tags on tint modifiers, and custom noise seeds (the built-in value noise is used). Attribute modifiers are evaluated after the vanilla layers, so unusual blend operations can differ.", wrapWidth));
        List<String> notes = VBVPolytone.notes();
        if (!notes.isEmpty()) {
            lines.add("");
            lines.add("Pack notes");
            for (String note : notes) lines.addAll(wrap("- " + note, wrapWidth));
        }
        int limit = Math.max(1, (height - 34 - y) / lineHeight);
        if (lines.size() > limit) {
            int hidden = lines.size() - limit + 1;
            lines = new ArrayList<>(lines.subList(0, limit));
            lines.set(limit - 1, "... " + hidden + " more line(s); the full list is in the log");
        }
        for (int i = 0; i < lines.size() && i < limit; i++) {
            String line = lines.get(i);
            int color = line.startsWith("- ") || "Pack notes".equals(line) ? NOTE : TEXT;
            if (i == 0) color = HEADING;
            graphics.text(font, line, left, y + i * lineHeight, color, false);
        }
    }

    private List<String> wrap(String text, int maxWidth) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (word.isEmpty()) continue;
            String candidate = line.length() == 0 ? word : line + " " + word;
            if (font.width(candidate) <= maxWidth) {
                line.setLength(0);
                line.append(candidate);
            } else {
                if (line.length() > 0) out.add(line.toString());
                line.setLength(0);
                line.append(word);
            }
        }
        if (line.length() > 0) out.add(line.toString());
        return out;
    }
}

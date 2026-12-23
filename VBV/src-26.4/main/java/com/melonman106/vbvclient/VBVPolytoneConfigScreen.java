package com.melonman106.vbvclient;

import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The pack config entries behind the Polytone page. Each row is one option: {@code <} and {@code >}
 * move a choice or a number, a boolean toggles, and a string with no allowed values is read-only.
 * Closing the screen reloads the packs when a value changed, because overlay conditions depend on
 * these values.
 */
public final class VBVPolytoneConfigScreen extends Screen {
    private static final int ROWS = 5;
    private static final int TEXT = 0xFFAAAAAA;
    private static final int HEADING = 0xFFFFFFFF;

    private final Screen parent;
    private int page;
    private boolean changed;

    public VBVPolytoneConfigScreen(Screen parent) {
        super(Component.literal("Polytone Config"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        List<VBVPolytoneMeta.ConfigEntry> entries = VBVPolytone.configEntries();
        int pages = Math.max(1, (entries.size() + ROWS - 1) / ROWS);
        page = Math.max(0, Math.min(page, pages - 1));
        int cx = width / 2;
        int rowWidth = Math.min(300, width - 40);
        int left = cx - rowWidth / 2;
        int y = 46;
        int from = page * ROWS;
        int to = Math.min(entries.size(), from + ROWS);
        for (int i = from; i < to; i++) {
            VBVPolytoneMeta.ConfigEntry entry = entries.get(i);
            int rowY = y + (i - from) * 24;
            addRenderableWidget(Button.builder(Component.literal("<"), button -> step(entry.id, -1))
                .bounds(left, rowY, 20, 20).build());
            addRenderableWidget(Button.builder(Component.literal(label(entry)), button -> step(entry.id, 1))
                .bounds(left + 24, rowY, rowWidth - 92, 20).build());
            addRenderableWidget(Button.builder(Component.literal(">"), button -> step(entry.id, 1))
                .bounds(left + rowWidth - 64, rowY, 20, 20).build());
            addRenderableWidget(Button.builder(Component.literal("Reset"), button -> {
                VBVPolytone.resetConfig(entry.id);
                changed = true;
                rebuild();
            }).bounds(left + rowWidth - 40, rowY, 40, 20).build());
        }
        if (pages > 1) {
            addRenderableWidget(Button.builder(Component.literal("< Page"), button -> {
                page = Math.max(0, page - 1);
                rebuild();
            }).bounds(cx - 154, height - 28, 70, 20).build());
            addRenderableWidget(Button.builder(Component.literal("Page >"), button -> {
                page = Math.min(pages - 1, page + 1);
                rebuild();
            }).bounds(cx + 84, height - 28, 70, 20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
            .bounds(cx - 40, height - 28, 80, 20).build());
    }

    private void step(String id, int direction) {
        if (!VBVPolytone.stepConfig(id, direction)) return;
        changed = true;
        rebuild();
    }

    private void rebuild() {
        rebuildWidgets();
    }

    private static String label(VBVPolytoneMeta.ConfigEntry entry) {
        String value = VBVPolytone.configValue(entry.id);
        String name = entry.id;
        if (name.length() > 44) name = "..." + name.substring(name.length() - 41);
        String suffix;
        if (entry.type == VBVPolytoneMeta.BOOLEAN) {
            suffix = value;
        } else if (!entry.allowed.isEmpty()) {
            int index = entry.allowed.indexOf(value);
            suffix = value + " (" + (index < 0 ? "custom" : (index + 1) + "/" + entry.allowed.size()) + ")";
        } else if (entry.type == VBVPolytoneMeta.NUMBER) {
            suffix = value + " [" + number(entry.min) + ".." + number(entry.max) + "]";
        } else {
            suffix = value + " (pack value)";
        }
        String text = name + ": " + suffix;
        return text.length() > 58 ? text.substring(0, 57) + "..." : text;
    }

    private static String number(double value) {
        return value == Math.rint(value) && Math.abs(value) < 1.0E9D
            ? Long.toString((long) value) : Double.toString(Math.round(value * 1000.0D) / 1000.0D);
    }

    @Override
    public void onClose() {
        if (changed) minecraft.reloadResourcePacks();
        VBVNav.open(parent);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        super.extractRenderState(graphics);
        String title = "Polytone Config";
        graphics.text(font, title, width / 2 - font.width(title) / 2, 10, HEADING, true);
        List<VBVPolytoneMeta.ConfigEntry> entries = VBVPolytone.configEntries();
        String hint;
        if (entries.isEmpty()) {
            hint = "No config entries loaded. Add polytone/config_entries/<name>.json to a selected pack and press F3+T.";
        } else {
            hint = "< and > change a value; a value with no choices is read-only. Closing reloads the packs.";
        }
        int wrapWidth = Math.min(340, width - 32);
        int left = width / 2 - wrapWidth / 2;
        int y = 28;
        for (String line : wrap(hint, wrapWidth)) {
            graphics.text(font, line, left, y, TEXT, false);
            y += font.lineHeight + 1;
        }
        if (!entries.isEmpty()) {
            String pageText = "Page " + (page + 1) + " / " + Math.max(1, (entries.size() + ROWS - 1) / ROWS)
                + "  (" + entries.size() + " option" + (entries.size() == 1 ? "" : "s") + ")";
            graphics.text(font, pageText, width / 2 - font.width(pageText) / 2, height - 44, TEXT, false);
        }
    }

    private List<String> wrap(String text, int maxWidth) {
        List<String> out = new java.util.ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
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

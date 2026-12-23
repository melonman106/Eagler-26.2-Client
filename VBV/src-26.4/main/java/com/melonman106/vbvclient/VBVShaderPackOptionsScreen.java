package com.melonman106.vbvclient;

import com.melonman106.vbvclient.shaderpack.ShaderOptions;
import com.melonman106.vbvclient.shaderpack.ShaderPack;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The options a shader pack declares on its own screens, sliders and profiles: switches, choices and constants with a list, plus
 * its profiles. Internal macros that no screen names are left out. Changes are saved per pack and the pack starts again when this
 * screen closes. Options without a list (promoted constants) are left to the pack's own sliders, which are not drawn here yet.
 */
public final class VBVShaderPackOptionsScreen extends Screen {
    private static final int PAGE = 5;
    private static final int TEXT = 0xFFDDDDDD;
    private static final int DIM = 0xFFB8B0A0;

    private final Screen parent;
    private final String packName;
    private final ShaderPack pack;
    private List<ShaderOptions.Option> options = new ArrayList<>();
    private int first;
    private boolean changed;

    public VBVShaderPackOptionsScreen(Screen parent, String packName, ShaderPack pack) {
        super(Component.literal("Shader Pack Options"));
        this.parent = parent;
        this.packName = packName;
        this.pack = pack;
    }

    @Override
    protected void init() {
        super.init();
        options = new ArrayList<>();
        for (ShaderOptions.Option o : pack.screenOptions()) {
            if (!o.locked && (o.kind == ShaderOptions.Kind.TOGGLE || !o.values.isEmpty())) options.add(o);
        }
        int rowW = Math.min(320, width - 24);
        int left = width / 2 - rowW / 2;
        int btnH = 20;
        int y = 40;
        if (first > Math.max(0, options.size() - PAGE)) first = Math.max(0, options.size() - PAGE);
        for (int i = first; i < Math.min(options.size(), first + PAGE); i++) {
            final ShaderOptions.Option o = options.get(i);
            addRenderableWidget(new VBVUi.OptionButton(left, y, rowW, btnH,
                () -> optionLabel(o), () -> valueLabel(o), b -> cycle(o)));
            y += btnH + 2;
        }
        if (options.size() > PAGE) {
            int half = (rowW - 4) / 2;
            Button up = Button.builder(Component.literal("Previous"), button -> {
                first = Math.max(0, first - PAGE);
                rebuildWidgets();
            }).bounds(left, y, half, btnH).build();
            up.active = first > 0;
            addRenderableWidget(up);
            Button down = Button.builder(Component.literal("Next"), button -> {
                first = Math.min(options.size() - 1, first + PAGE);
                rebuildWidgets();
            }).bounds(left + half + 4, y, half, btnH).build();
            down.active = first + PAGE < options.size();
            addRenderableWidget(down);
        }
        int third = (rowW - 8) / 3;
        Map<String, List<String>> profiles = pack.properties().profiles();
        Button profile = Button.builder(Component.literal(profileLabel(profiles)), button -> cycleProfile(profiles))
            .bounds(left, height - 27, third, btnH).build();
        profile.active = !profiles.isEmpty();
        addRenderableWidget(profile);
        addRenderableWidget(Button.builder(Component.literal("Reset defaults"), button -> {
            pack.options.reset();
            changed = true;
            save();
            rebuildWidgets();
        }).bounds(left + third + 4, height - 27, third, btnH).build());
        addRenderableWidget(Button.builder(Component.literal("Back"), button -> onClose())
            .bounds(left + 2 * (third + 4), height - 27, third, btnH).build());
    }

    private String optionLabel(ShaderOptions.Option o) {
        String label = pack.lang.option(o.name);
        return label == null || label.isEmpty() ? o.name : label;
    }

    private String valueLabel(ShaderOptions.Option o) {
        String value = pack.options.value(o.name);
        if (o.kind == ShaderOptions.Kind.TOGGLE) return "true".equals(value) ? "ON" : "OFF";
        if (value == null) return "";
        String label = pack.lang.value(o.name, value);
        return label == null || label.isEmpty() ? value : label;
    }

    private void cycle(ShaderOptions.Option o) {
        String current = pack.options.value(o.name);
        String next;
        if (o.kind == ShaderOptions.Kind.TOGGLE) {
            next = "true".equals(current) ? "false" : "true";
        } else {
            int i = o.values.indexOf(current);
            next = o.values.get((i + 1) % o.values.size());
        }
        if (pack.options.set(o.name, next)) {
            changed = true;
            save();
        }
    }

    private String profileLabel(Map<String, List<String>> profiles) {
        String current = pack.options.matchProfile(profiles);
        if (current == null) return "Profile: custom";
        String label = pack.lang.profile(current);
        return "Profile: " + (label == null || label.isEmpty() ? current : label);
    }

    private void cycleProfile(Map<String, List<String>> profiles) {
        if (profiles.isEmpty()) return;
        List<String> names = new ArrayList<>(profiles.keySet());
        String current = pack.options.matchProfile(profiles);
        int next = current == null ? 0 : (names.indexOf(current) + 1) % names.size();
        pack.options.applyProfile(names.get(next), profiles);
        changed = true;
        save();
        rebuildWidgets();
    }

    private void save() {
        VBVShaderPack.saveOptions(packName, pack.options.overrides());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        String heading = VBVUi.fit(font, title.getString(), width - 16);
        graphics.text(font, heading, width / 2 - font.width(heading) / 2, 12, VBVUi.TEXT, true);
        String hint = VBVUi.fit(font, "Changes apply when this screen closes.", width - 16);
        graphics.text(font, hint, width / 2 - font.width(hint) / 2, 24, DIM, true);
        super.extractRenderState(graphics);
        if (options.isEmpty()) {
            String empty = VBVUi.fit(font, "This pack has no options to change here.", width - 16);
            graphics.text(font, empty, width / 2 - font.width(empty) / 2, 48, TEXT, true);
        }
    }

    @Override
    public void onClose() {
        if (changed) VBVShaderPack.select(packName);
        VBVNav.open(parent);
    }
}

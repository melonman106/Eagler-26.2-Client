package com.melonman106.vbvclient;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Details page for a native Eagler client mod. */
public final class VBVModDetailsScreen extends Screen {
    private final Screen parent;
    private final VBVModInfo info;
    private int labelY;

    public VBVModDetailsScreen(Screen parent, VBVModInfo info) {
        super(Component.literal(info.name()));
        this.parent = parent;
        this.info = info;
    }

    /** True for a mod that was imported as a .zip (and is not shadowed by a built-in mod with the same id). */
    private boolean isImported() {
        for (VBVModInfo builtIn : VBVClient.getMods()) {
            if (builtIn == info || builtIn.id().equals(info.id())) return false;
        }
        for (com.melonman106.vbvclient.mods.ModPackage pkg : com.melonman106.vbvclient.mods.ModBootstrap.loaded()) {
            if (pkg.manifest.id.equals(info.id())) return true;
        }
        return false;
    }

    private void label(String text) {
        Button b = Button.builder(Component.literal(text), button -> { })
            .bounds(20, labelY, Math.min(520, width - 40), 20).build();
        b.active = false;
        addRenderableWidget(b);
        labelY += 24;
    }

    @Override
    protected void init() {
        super.init();
        labelY = 16;
        label(info.name());
        label("ID: " + info.id());
        label("Version: " + info.version());
        label("Authors: " + info.authors());
        label(isImported() ? "Type: Imported mod" : info.resourcePackMod() ? "Type: Resource-pack client mod" : "Type: Native client mod");
        label("pack.png: " + info.iconPath());

        if ("simple-hud-enhanced".equals(info.id())) {
            addRenderableWidget(Button.builder(
                Component.literal("Config"),
                button -> VBVNav.open(new VBVSimpleHudConfigScreen(this))
            ).bounds(width / 2 - 50, labelY + 4, 100, 20).build());
            labelY += 28;
        }

        if ("ukus-armor-hud".equals(info.id())) {
            addRenderableWidget(Button.builder(
                Component.literal("Config"),
                button -> VBVNav.open(new VBVArmorHudConfigScreen(this))
            ).bounds(width / 2 - 50, labelY + 4, 100, 20).build());
            labelY += 28;
        }

        if ("litematica".equals(info.id())) {
            addRenderableWidget(Button.builder(
                Component.literal("Config"),
                button -> VBVNav.open(new VBVLitematicaScreen(this))
            ).bounds(width / 2 - 50, labelY + 4, 100, 20).build());
            labelY += 28;
        }

        if (java.util.Arrays.asList("shieldfixes", "shieldstatus", "statuseffecttimer").contains(info.id())) {
            addRenderableWidget(Button.builder(Component.literal("Config"),
                button -> VBVNav.open(new VBVFeatureConfigScreen(this, info.id(), info.name())))
                .bounds(width / 2 - 50, labelY + 4, 100, 20).build());
            labelY += 28;
        }

        if ("custom-crosshair".equals(info.id())) {
            addRenderableWidget(Button.builder(Component.literal("Open Editor"),
                button -> VBVNav.open(new VBVCrosshairScreen(this)))
                .bounds(width / 2 - 50, labelY + 4, 100, 20).build());
            labelY += 28;
        } else if (java.util.Arrays.asList("gamma-utils", "zoomify", "betterf3", "mouse-tweaks", "appleskin", "vbv-minimap", "jade", "betteradvancements", "enchdesc", "shulkerboxtooltip").contains(info.id())) {
            addRenderableWidget(Button.builder(Component.literal("Config"),
                button -> VBVNav.open(new VBVFeatureConfigScreen(this, info.id(), info.name())))
                .bounds(width / 2 - 50, labelY + 4, 100, 20).build());
            labelY += 28;
        }

        String text = String.valueOf(info.description());
        while (!text.isEmpty() && labelY < height - 50) {
            int cut = Math.min(text.length(), 60);
            if (cut < text.length()) {
                int space = text.lastIndexOf(' ', cut);
                if (space > 20) cut = space;
            }
            label(text.substring(0, cut).trim());
            text = text.substring(cut).trim();
        }

        addRenderableWidget(Button.builder(Component.literal("Back"), button -> VBVNav.open(parent))
            .bounds(width / 2 - 50, height - 30, 100, 20).build());
    }
}

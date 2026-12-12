package com.melonman106.vbvclient;

import java.util.function.Supplier;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The world map's settings page, laid out like the rest of the client: one column of switches and a
 * Done button. Every change is saved at once, so the map opens with the same look next time.
 */
public final class VBVWorldMapSettingsScreen extends Screen {
    private final Screen parent;

    public VBVWorldMapSettingsScreen(Screen parent) {
        super(Component.literal("World Map Settings"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        int columnWidth = Math.min(280, Math.max(180, width - 40));
        int x = width / 2 - columnWidth / 2;
        int top = Math.max(40, height / 2 - 84);
        int rowHeight = Math.max(22, Math.min(26, (height - top - 50) / 8));
        int y = top;
        option(x, y, columnWidth, () -> "Coordinates: " + onOff(VBVWorldMapOptions.coordinates),
            VBVWorldMapOptions::toggleCoordinates);
        y += rowHeight;
        option(x, y, columnWidth, () -> "Display Zoom: " + onOff(VBVWorldMapOptions.zoomLabel),
            VBVWorldMapOptions::toggleZoomLabel);
        y += rowHeight;
        option(x, y, columnWidth, () -> "Chunk Grid: " + onOff(VBVWorldMapOptions.chunkGrid),
            VBVWorldMapOptions::toggleChunkGrid);
        y += rowHeight;
        option(x, y, columnWidth, () -> "Waypoints: " + onOff(VBVWorldMapOptions.waypoints),
            VBVWorldMapOptions::toggleWaypoints);
        y += rowHeight;
        option(x, y, columnWidth, () -> "Waypoint Names: " + onOff(VBVWorldMapOptions.waypointNames),
            VBVWorldMapOptions::toggleWaypointNames);
        y += rowHeight;
        option(x, y, columnWidth, () -> "Terrain Capture: " + onOff(VBVWorldMap.isTerrainCaptureEnabled()),
            () -> {
                VBVWorldMap.setTerrainCaptureEnabled(!VBVWorldMap.isTerrainCaptureEnabled());
                if (VBVWorldMap.isTerrainCaptureEnabled()) VBVWorldMap.captureCurrentChunk();
            });
        y += rowHeight;
        addRenderableWidget(Button.builder(Component.literal("Keybinds"),
                button -> VBVNav.open(new VBVKeybindConfigScreen(this)))
            .bounds(x, y, columnWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> VBVNav.open(parent))
            .bounds(x, Math.min(height - 30, y + rowHeight + 4), columnWidth, 20).build());
    }

    private void option(int x, int y, int w, Supplier<String> text, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(text.get()), button -> {
            action.run();
            VBVConfigStore.saveAll();
            button.setMessage(Component.literal(text.get()));
        }).bounds(x, y, w, 20).build());
    }

    private static String onOff(boolean value) {
        return value ? "ON" : "OFF";
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0xFF0B0B0F);
        graphics.fill(0, 0, width, 1, VBVTheme.accentAlpha(0xB0));
        String heading = title.getString();
        graphics.text(font, heading, width / 2 - font.width(heading) / 2, 16, 0xFFFFFFFF, true);
        if (height >= 220) {
            String note = "Opened with the settings gear on the world map.";
            graphics.text(font, note, width / 2 - font.width(note) / 2, height - 48, VBVUi.TEXT_DIM, false);
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }
}

package com.melonman106.vbvclient;

import java.util.function.BooleanSupplier;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Config page of Simple HUD Enhanced: a card of ON/OFF rows, plus the HUD size and the reset. */
public final class VBVSimpleHudConfigScreen extends Screen {
    /** One HUD element: its name, the value it shows and the switch that flips it. */
    private record Toggle(String label, BooleanSupplier on, Runnable flip) {}

    private static final Toggle[] TOGGLES = {
        toggle("Simple HUD", () -> VBVSimpleHudConfig.enabled, () -> VBVSimpleHudConfig.enabled = !VBVSimpleHudConfig.enabled),
        toggle("FPS", () -> VBVSimpleHudConfig.fps, () -> VBVSimpleHudConfig.fps = !VBVSimpleHudConfig.fps),
        toggle("Coords", () -> VBVSimpleHudConfig.coordinates, () -> VBVSimpleHudConfig.coordinates = !VBVSimpleHudConfig.coordinates),
        toggle("Facing", () -> VBVSimpleHudConfig.direction, () -> VBVSimpleHudConfig.direction = !VBVSimpleHudConfig.direction),
        toggle("Velocity", () -> VBVSimpleHudConfig.velocity, () -> VBVSimpleHudConfig.velocity = !VBVSimpleHudConfig.velocity),
        toggle("Chunk", () -> VBVSimpleHudConfig.chunkCoordinates, () -> VBVSimpleHudConfig.chunkCoordinates = !VBVSimpleHudConfig.chunkCoordinates),
        toggle("Sub-chunk", () -> VBVSimpleHudConfig.subChunkCoordinates, () -> VBVSimpleHudConfig.subChunkCoordinates = !VBVSimpleHudConfig.subChunkCoordinates),
        toggle("Light", () -> VBVSimpleHudConfig.lightLevel, () -> VBVSimpleHudConfig.lightLevel = !VBVSimpleHudConfig.lightLevel),
        toggle("Ping", () -> VBVSimpleHudConfig.ping, () -> VBVSimpleHudConfig.ping = !VBVSimpleHudConfig.ping),
        toggle("Biome", () -> VBVSimpleHudConfig.biome, () -> VBVSimpleHudConfig.biome = !VBVSimpleHudConfig.biome),
        toggle("TPS", () -> VBVSimpleHudConfig.tps, () -> VBVSimpleHudConfig.tps = !VBVSimpleHudConfig.tps),
        toggle("Game time", () -> VBVSimpleHudConfig.gameTime, () -> VBVSimpleHudConfig.gameTime = !VBVSimpleHudConfig.gameTime),
        toggle("Day count", () -> VBVSimpleHudConfig.dayCounter, () -> VBVSimpleHudConfig.dayCounter = !VBVSimpleHudConfig.dayCounter),
        toggle("System", () -> VBVSimpleHudConfig.systemTime, () -> VBVSimpleHudConfig.systemTime = !VBVSimpleHudConfig.systemTime),
        toggle("Nether", () -> VBVSimpleHudConfig.netherConversion, () -> VBVSimpleHudConfig.netherConversion = !VBVSimpleHudConfig.netherConversion),
        toggle("Effects", () -> VBVSimpleHudConfig.effectTimers, () -> VBVSimpleHudConfig.effectTimers = !VBVSimpleHudConfig.effectTimers),
        toggle("Movement", () -> VBVSimpleHudConfig.movement, () -> VBVSimpleHudConfig.movement = !VBVSimpleHudConfig.movement),
        toggle("12-hour", () -> VBVSimpleHudConfig.twelveHourTime, () -> VBVSimpleHudConfig.twelveHourTime = !VBVSimpleHudConfig.twelveHourTime)
    };

    private final Screen parent;
    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;

    public VBVSimpleHudConfigScreen(Screen parent) {
        super(Component.literal("Simple HUD Enhanced Config"));
        this.parent = parent;
    }

    private static Toggle toggle(String label, BooleanSupplier on, Runnable flip) {
        return new Toggle(label, on, flip);
    }

    private static String hudSizeLabel() {
        return "HUD size: " + Math.round(VBVSimpleHudConfig.hudScale * 100) + "%";
    }

    @Override
    protected void init() {
        super.init();
        final int columns = 3;
        int rows = (TOGGLES.length + columns - 1) / columns;
        int footerH = height < 220 ? 18 : 20;
        int footerY = height - footerH - 8;
        int top = height < 200 ? 34 : 40;
        int available = Math.max(rows * 14, footerY - 14 - top);
        int rowH = Math.max(14, Math.min(22, available / rows));
        int buttonH = Math.min(20, rowH - 2);
        int gap = 6;
        int colW = Math.min(170, (width - 24 - gap * (columns - 1)) / columns);
        int totalW = colW * columns + gap * (columns - 1);
        int left = width / 2 - totalW / 2;
        for (int i = 0; i < TOGGLES.length; i++) {
            final Toggle item = TOGGLES[i];
            int col = i / rows;
            int row = i % rows;
            addRenderableWidget(new VBVUi.OptionButton(left + col * (colW + gap), top + row * rowH,
                colW, buttonH,
                item::label,
                () -> item.on().getAsBoolean() ? "ON" : "OFF",
                button -> {
                    item.flip().run();
                    VBVConfigStore.saveAll();
                }));
        }
        panelX = left - 6;
        panelY = top - 6;
        panelW = totalW + 12;
        panelH = rows * rowH + 12;
        int widthEach = Math.min(150, (width - 24) / 3);
        int bx = width / 2 - (widthEach * 3 + 8) / 2;
        addRenderableWidget(Button.builder(Component.literal(hudSizeLabel()), button -> {
            VBVSimpleHudConfig.hudScale = VBVSimpleHudConfig.hudScale >= 1.5F ? 0.75F : VBVSimpleHudConfig.hudScale + 0.25F;
            VBVConfigStore.saveAll();
            button.setMessage(Component.literal(hudSizeLabel()));
        }).bounds(bx, footerY, widthEach, footerH).build());
        addRenderableWidget(Button.builder(Component.literal("Reset defaults"), button -> {
            VBVSimpleHudConfig.reset();
            VBVConfigStore.saveAll();
            VBVNav.open(new VBVSimpleHudConfigScreen(parent));
        }).bounds(bx + widthEach + 4, footerY, widthEach, footerH).build());
        addRenderableWidget(Button.builder(Component.literal("Back"), button -> VBVNav.open(parent))
            .bounds(bx + (widthEach + 4) * 2, footerY, widthEach, footerH).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        VBVUi.panel(graphics, panelX, panelY, panelW, panelH);
        super.extractRenderState(graphics);
        String heading = VBVUi.fit(font, title.getString(), width - 16);
        graphics.text(font, heading, width / 2 - font.width(heading) / 2, 12, VBVUi.TEXT, true);
    }
}

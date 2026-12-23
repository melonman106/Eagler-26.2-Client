package com.melonman106.vbvclient;

import java.util.List;
import java.util.Random;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Dungeons II-inspired multiplayer connection/loading screen. */
public final class VBVServerLoadingScreen extends Screen {
    // Rewritten by apply_dungeons_ui.py from the LoadingScreen*.png files.
    private static final List<Identifier> BACKDROPS = List.of(
        Identifier.parse("vbvclient:textures/loadingscreen/loadingscreen1.png")
    );
    private static final Identifier[] SLIME_FRAMES = buildSlimeFrames();
    private final Identifier backdrop;
    private int ticks;

    public VBVServerLoadingScreen() {
        super(Component.literal("Loading..."));
        backdrop = BACKDROPS.get(new Random().nextInt(BACKDROPS.size()));
    }

    private static final Identifier CONNECTION_BACKDROP = BACKDROPS.get(new Random().nextInt(BACKDROPS.size()));

    /** Draws custom art behind the real ConnectScreen without replacing it. */
    public static void renderConnectionBackground(GuiGraphicsExtractor graphics, int width, int height) {
        graphics.blit(GuiPipeline.TEXTURED, CONNECTION_BACKDROP, 0, 0, 0, 0,
            width, height, width, height, width, height);

        if (SLIME_FRAMES.length == 0) {
            return;
        }
        int frame = (int)((System.currentTimeMillis() / 85L) % SLIME_FRAMES.length);
        int size = Math.min(42, Math.max(28, height / 18));
        int x = width - size - 16;
        int y = height - size - 14;
        try {
            graphics.blit(GuiPipeline.TEXTURED, SLIME_FRAMES[frame], x, y, 0, 0,
                size, size, size, size, size, size);
        } catch (RuntimeException ignored) {
            // Slime animation frames are optional.
        }
    }

    /** Draws the simple animated connection message requested for the custom screen. */
    public static void renderConnectionStatus(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font,
            int width, int height) {
        long phase = (System.currentTimeMillis() / 650L) % 4L;
        String label;
        if (phase == 0L) {
            label = "Joining server";
        } else {
            int dots = (int) phase;
            label = "Loading" + ".".repeat(dots);
        }
        graphics.centeredText(font, Component.literal(label), width / 2, height / 2 - 50, -1);
    }

    private static Identifier[] buildSlimeFrames() {
        return new Identifier[] {
            Identifier.parse("vbvclient:textures/loadingscreen/slime/frame_0.png")
        };
    }

    @Override
    public void tick() {
        ticks++;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        graphics.blit(GuiPipeline.TEXTURED, backdrop, 0, 0, 0, 0,
            width, height, width, height, width, height);

        String label = "Loading...";
        int frame = SLIME_FRAMES.length == 0 ? 0 : (ticks / 2) % SLIME_FRAMES.length;
        int size = Math.min(42, Math.max(28, height / 18));
        int x = width - size - 16;
        int y = height - size - 14;
        if (SLIME_FRAMES.length > 0) {
            try {
                graphics.blit(GuiPipeline.TEXTURED, SLIME_FRAMES[frame], x, y, 0, 0,
                    size, size, size, size, size, size);
            } catch (RuntimeException ignored) {
                // The slime animation is optional.
            }
        }
        graphics.text(font, label, x - font.width(label) - 8, y + size - font.lineHeight,
            0xFFFFFFFF, true);
    }
}

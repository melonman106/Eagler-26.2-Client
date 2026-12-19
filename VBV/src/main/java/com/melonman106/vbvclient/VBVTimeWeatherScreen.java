package com.melonman106.vbvclient;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Changes the world time and weather through the server commands {@code time set} and {@code weather}.
 *
 * <p>Works in singleplayer and on servers where the player has command permission. The buttons only send a
 * command; the server decides whether it applies. Opening the screen outside a world leaves the buttons off.</p>
 */
public final class VBVTimeWeatherScreen extends Screen {
    private static final int WHITE = 0xFFFFFFFF;
    private static final int TEXT = 0xFFE0E0E0;
    private static final int DIM = 0xFFAAAAAA;
    private static final int GOOD = 0xFF7FD67F;
    private static final int WARN = 0xFFFFD166;

    private static final int[] PRESET_TICKS = {23000, 1000, 6000, 12000, 13000, 18000};
    private static final String[] PRESET_LABELS = {"Dawn", "Day", "Noon", "Sunset", "Night", "Midnight"};

    private final Screen parent;
    private TimeSlider timeSlider;
    private String status = "";
    private int statusColor = DIM;
    private int statusY;
    private int panelLeft;
    private int panelWidth;

    public VBVTimeWeatherScreen(Screen parent) {
        super(Component.literal("Time & Weather"));
        this.parent = parent;
    }

    // ---- commands ----

    private boolean canSend() {
        return this.minecraft != null && this.minecraft.player != null && this.minecraft.player.connection != null;
    }

    private void send(String command) {
        if (!canSend()) {
            status = "Join a world to change time and weather.";
            statusColor = WARN;
            return;
        }
        try {
            this.minecraft.player.connection.sendCommand(command);
            status = "Sent /" + command + " (the server needs to allow it).";
            statusColor = GOOD;
        } catch (Throwable t) {
            status = "The command could not be sent.";
            statusColor = WARN;
        }
    }

    // ---- layout ----

    private int footerY() {
        return height - (height < 210 ? 20 : 27);
    }

    @Override
    protected void init() {
        super.init();
        panelWidth = Math.min(320, Math.max(140, width - 24));
        panelLeft = (width - panelWidth) / 2;
        boolean compact = height < 260;
        boolean tiny = height < 210;
        int bh = tiny ? 16 : (compact ? 18 : 20);
        int gap = tiny ? 2 : (compact ? 3 : 4);
        int y = 32;
        int cols = 3;
        int cell = (panelWidth - gap * (cols - 1)) / cols;
        for (int i = 0; i < PRESET_LABELS.length; i++) {
            int col = i % cols;
            int row = i / cols;
            int px = panelLeft + col * (cell + gap);
            int py = y + row * (bh + gap);
            final int value = PRESET_TICKS[i];
            addActionButton(PRESET_LABELS[i], px, py, cell, bh, () -> send("time set " + value));
        }
        int rows = (PRESET_LABELS.length + cols - 1) / cols;
        y += rows * (bh + gap);
        timeSlider = new TimeSlider(panelLeft, y, panelWidth, bh, currentTicks());
        timeSlider.active = canSend();
        addRenderableWidget(timeSlider);
        y += bh + gap;
        addActionButton("Set Time", panelLeft, y, panelWidth, bh,
            () -> send("time set " + timeSlider.ticks()));
        y += bh + gap;

        int weatherGap = gap;
        int weatherW = (panelWidth - weatherGap * 2) / 3;
        addActionButton("Clear", panelLeft, y, weatherW, bh, () -> send("weather clear"));
        addActionButton("Rain", panelLeft + weatherW + weatherGap, y, weatherW, bh, () -> send("weather rain"));
        addActionButton("Thunder", panelLeft + (weatherW + weatherGap) * 2, y,
            panelWidth - (weatherW + weatherGap) * 2, bh, () -> send("weather thunder"));
        y += bh + gap;

        statusY = y + 4;
        if (!canSend()) {
            status = "Join a world to change time and weather.";
            statusColor = WARN;
        }
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
            .bounds(panelLeft, footerY(), panelWidth, tiny ? 16 : 20).build());
    }

    private Button addActionButton(String label, int x, int y, int w, int h, Runnable action) {
        Button button = addRenderableWidget(Button.builder(Component.literal(label), clicked -> action.run())
            .bounds(x, y, w, h).build());
        button.active = canSend();
        return button;
    }

    private int currentTicks() {
        try {
            if (this.minecraft != null && this.minecraft.level != null) {
                long time = this.minecraft.level.getDefaultClockTime();
                return (int) Math.floorMod(time, 24000L);
            }
        } catch (Throwable ignored) {
            // fall through to the default
        }
        return 1000;
    }

    private static String formatClock(int ticks) {
        int day = Math.floorMod(ticks, 24000);
        int clock = (day + 6000) % 24000;
        int hours = clock / 1000;
        int minutes = (clock % 1000) * 60 / 1000;
        return String.format("%02d:%02d", hours, minutes);
    }

    // ---- drawing ----

    private String fit(String text, int maxWidth) {
        if (font.width(text) <= maxWidth) return text;
        String cut = text;
        while (cut.length() > 1 && font.width(cut + "...") > maxWidth) cut = cut.substring(0, cut.length() - 1);
        return cut + "...";
    }

    private String currentWeather() {
        try {
            if (this.minecraft != null && this.minecraft.level != null) {
                if (this.minecraft.level.isThundering()) return "Thunder";
                if (this.minecraft.level.isRaining()) return "Rain";
                return "Clear";
            }
        } catch (Throwable ignored) {
            // no world yet
        }
        return "Unknown";
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        String title = fit(getTitle().getString(), panelWidth);
        graphics.text(font, title, width / 2 - font.width(title) / 2, 8, WHITE, true);
        int ticks = currentTicks();
        String now = "Now " + formatClock(ticks) + " (" + ticks + ")  -  Weather: " + currentWeather();
        graphics.text(font, fit(now, panelWidth), panelLeft, 20, DIM, false);
        graphics.text(font, fit("Uses /time and /weather; needs op (allow cheats in singleplayer).", panelWidth),
            panelLeft, statusY, TEXT, false);
        if (!status.isEmpty()) {
            graphics.text(font, fit(status, panelWidth), panelLeft, statusY + font.lineHeight + 1, statusColor, false);
        }
    }

    @Override
    public void onClose() {
        VBVNav.open(parent);
    }

    /** Slider over a whole Minecraft day, shown as an in-game clock time and tick count. */
    private static final class TimeSlider extends AbstractSliderButton {
        TimeSlider(int x, int y, int width, int height, int initialTicks) {
            super(x, y, width, height, Component.empty(), Math.floorMod(initialTicks, 24000) / 24000.0);
            updateMessage();
        }

        int ticks() {
            int valueTicks = (int) Math.round(this.value * 24000.0);
            return Math.floorMod(valueTicks, 24000);
        }

        @Override
        protected void updateMessage() {
            int valueTicks = ticks();
            setMessage(Component.literal("Time: " + formatClock(valueTicks) + " (" + valueTicks + ")"));
        }

        @Override
        protected void applyValue() {
            updateMessage();
        }
    }
}

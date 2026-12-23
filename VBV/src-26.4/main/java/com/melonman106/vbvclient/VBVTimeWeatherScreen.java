package com.melonman106.vbvclient;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Changes the visible world time and weather on this client only.
 *
 * <p>The controls never send a command or packet. Time moves the local overworld clock, and
 * weather replaces the local rain and thunder levels. The server and other players keep their own
 * time and weather. Opening the screen outside a world leaves the controls off.</p>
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
    private Button resetButton;
    private String status = "";
    private int statusColor = DIM;
    private int statusY;
    private int panelLeft;
    private int panelWidth;
    private boolean showNotes = true;

    public VBVTimeWeatherScreen(Screen parent) {
        super(Component.literal("Time & Weather"));
        this.parent = parent;
    }

    // ---- client-side actions ----

    private boolean canApply() {
        return this.minecraft != null && this.minecraft.level != null;
    }

    private boolean canWeather() {
        try {
            return canApply() && this.minecraft.level.canHaveWeather();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void finish(boolean ok, String success, String failure, int successColor) {
        status = ok ? success : failure;
        statusColor = ok ? successColor : WARN;
        refreshResetButton();
    }

    private void applyTime(int ticks) {
        boolean ok = canApply() && VBVClientTimeWeather.setTime(this.minecraft.level, ticks);
        finish(ok, "Client time set to " + formatClock(ticks) + " (only you see it).",
            "Join a world to change time and weather.", GOOD);
    }

    private void applyWeather(int mode, String label) {
        boolean ok = canWeather() && VBVClientTimeWeather.setWeather(this.minecraft.level, mode);
        finish(ok, "Client weather set to " + label + " (only you see it).",
            canApply() ? "Weather needs an overworld-like dimension."
                : "Join a world to change time and weather.", GOOD);
    }

    private void resetToServer() {
        VBVClientTimeWeather.resetAll(canApply() ? this.minecraft.level : null);
        finish(true, "Showing the server's real time and weather.", "", GOOD);
    }

    private void refreshResetButton() {
        if (resetButton != null) {
            resetButton.active = canApply() && VBVClientTimeWeather.hasOverride();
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
            addActionButton(PRESET_LABELS[i], px, py, cell, bh, () -> applyTime(value));
        }
        int rows = (PRESET_LABELS.length + cols - 1) / cols;
        y += rows * (bh + gap);
        timeSlider = new TimeSlider(panelLeft, y, panelWidth, bh, currentTicks());
        timeSlider.active = canApply();
        addRenderableWidget(timeSlider);
        y += bh + gap;
        addActionButton("Set Time", panelLeft, y, panelWidth, bh,
            () -> applyTime(timeSlider.ticks()));
        y += bh + gap;

        int weatherGap = gap;
        int weatherW = (panelWidth - weatherGap * 2) / 3;
        addActionButton("Clear", panelLeft, y, weatherW, bh,
            () -> applyWeather(VBVClientTimeWeather.WEATHER_CLEAR, "Clear")).active = canWeather();
        addActionButton("Rain", panelLeft + weatherW + weatherGap, y, weatherW, bh,
            () -> applyWeather(VBVClientTimeWeather.WEATHER_RAIN, "Rain")).active = canWeather();
        addActionButton("Thunder", panelLeft + (weatherW + weatherGap) * 2, y,
            panelWidth - (weatherW + weatherGap) * 2, bh,
            () -> applyWeather(VBVClientTimeWeather.WEATHER_THUNDER, "Thunder")).active = canWeather();
        y += bh + gap;

        resetButton = addRenderableWidget(Button.builder(
            Component.literal("Use Server Time & Weather"), button -> resetToServer())
            .bounds(panelLeft, y, panelWidth, bh).build());
        y += bh + gap;

        statusY = y + 4;
        refreshResetButton();
        if (!canApply()) {
            status = "Join a world to change time and weather.";
            statusColor = WARN;
        } else if (!canWeather()) {
            status = "Weather needs an overworld-like dimension.";
            statusColor = WARN;
        }
        showNotes = statusY + (font.lineHeight + 1) * 3 + 1 <= footerY() - 1;
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
            .bounds(panelLeft, footerY(), panelWidth, tiny ? 16 : 20).build());
    }

    private Button addActionButton(String label, int x, int y, int w, int h, Runnable action) {
        Button button = addRenderableWidget(Button.builder(Component.literal(label), clicked -> action.run())
            .bounds(x, y, w, h).build());
        button.active = canApply();
        return button;
    }

    private int currentTicks() {
        try {
            if (this.minecraft != null && this.minecraft.level != null) {
                long time = this.minecraft.level.getOverworldClockTime();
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
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        super.extractRenderState(graphics);
        refreshResetButton();
        String title = fit(getTitle().getString(), panelWidth);
        graphics.text(font, title, width / 2 - font.width(title) / 2, 8, WHITE, true);
        int ticks = currentTicks();
        String now = "Now " + formatClock(ticks) + " (" + ticks + ")  -  Weather: " + currentWeather();
        graphics.text(font, fit(now, panelWidth), panelLeft, 20, DIM, false);
        int lineH = font.lineHeight + 1;
        int statusLine = statusY;
        if (showNotes) {
            graphics.text(font, fit("Client-side only. Your game changes.", panelWidth),
                panelLeft, statusY, TEXT, false);
            graphics.text(font, fit("The server and other players do not change.", panelWidth),
                panelLeft, statusY + lineH, TEXT, false);
            statusLine = statusY + lineH * 2 + 1;
        }
        if (!status.isEmpty()) {
            graphics.text(font, fit(status, panelWidth), panelLeft, statusLine, statusColor, false);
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

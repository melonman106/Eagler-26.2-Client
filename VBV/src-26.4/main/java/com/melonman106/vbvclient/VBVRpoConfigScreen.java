package com.melonman106.vbvclient;

import com.melonman106.vbvclient.rpo.RpoConfig;
import com.melonman106.vbvclient.rpo.RpoLabels;
import com.melonman106.vbvclient.rpo.RpoScript;
import com.melonman106.vbvclient.rpo.RpoSession;
import com.melonman106.vbvclient.rpo.RpoValues;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

/**
 * The options of one resource pack (or of one category of them): a toggle, a choice that cycles, a slider, a number or
 * text box, or a category that opens one level down. Names and hover texts come from the pack's own language keys
 * ({@code rpo.<id>.<option>}) and fall back to the option's name written out as words.
 *
 * <p>Changes apply to the values at once and are saved a moment later by {@link RpoSession}; leaving the pack's top
 * screen reloads the resources if the pack is on and an option that needs it changed. The rules (limits, saving, what a
 * value means) are in the {@code rpo} package and its plain-JVM tests; this class only does layout and input.</p>
 */
public final class VBVRpoConfigScreen extends Screen {
    private static final int ROW = 24;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int TEXT = 0xFFE0E0E0;
    private static final int DIM = 0xFFAAAAAA;
    private static final int GOOD = 0xFF7FD67F;
    private static final int WARN = 0xFFFFD166;
    private static final int ERROR = 0xFFFF7B7B;

    private record Caption(String text, int x, int y) {}

    private final Screen parent;
    private final RpoSession session;
    private final RpoConfig.Entry category;
    private final List<RpoConfig.Entry> items;
    private final List<Caption> captions = new ArrayList<>();
    private int page;
    private int listTop;
    private int rowsPerPage = 1;
    private String message = "";

    /** {@code category} is null for the pack's top level. */
    public VBVRpoConfigScreen(Screen parent, RpoSession session, RpoConfig.Entry category) {
        super(Component.literal(session.title() + (category == null ? "" : " > " + labelOf(session, category))));
        this.parent = parent;
        this.session = session;
        this.category = category;
        this.items = category == null ? session.config().entries() : category.children();
    }

    // ---- text ----

    private static String labelOf(RpoSession session, RpoConfig.Entry entry) {
        Language language = Language.getInstance();
        String key = RpoLabels.labelKey(session.config().id(), entry.path());
        return language.has(key) ? language.getOrDefault(key) : RpoLabels.prettify(entry.name());
    }

    private static String tooltipOf(RpoSession session, RpoConfig.Entry entry) {
        Language language = Language.getInstance();
        String key = RpoLabels.tooltipKey(session.config().id(), entry.path());
        return language.has(key) ? language.getOrDefault(key) : null;
    }

    private static String choiceOf(RpoSession session, RpoConfig.Entry entry, String choice) {
        Language language = Language.getInstance();
        String key = RpoLabels.valueKey(session.config().id(), entry.path(), choice);
        return language.has(key) ? language.getOrDefault(key) : RpoLabels.prettify(choice);
    }

    private static Tooltip tooltipWidget(String text) {
        return text == null ? null : Tooltip.create(Component.literal(text));
    }

    private String fit(String text, int maxWidth) {
        if (font.width(text) <= maxWidth) return text;
        String cut = text;
        while (cut.length() > 1 && font.width(cut + "...") > maxWidth) cut = cut.substring(0, cut.length() - 1);
        return cut + "...";
    }

    private int pageCount() {
        return Math.max(1, (items.size() + rowsPerPage - 1) / rowsPerPage);
    }

    // ---- layout ----

    @Override
    protected void init() {
        super.init();
        captions.clear();
        int panelW = Math.min(360, width - 16);
        int left = (width - panelW) / 2;
        int footerY = height - 28;
        int pagerY = footerY - 24;
        listTop = 40;
        rowsPerPage = Math.max(1, (pagerY - listTop - 2) / ROW);
        page = Math.max(0, Math.min(page, pageCount() - 1));

        for (int k = 0; k < rowsPerPage; k++) {
            int index = page * rowsPerPage + k;
            if (index >= items.size()) break;
            addRow(items.get(index), left, listTop + k * ROW, panelW);
        }

        Button previous = addRenderableWidget(Button.builder(Component.literal("<"), button -> {
            page--;
            rebuildWidgets();
        }).bounds(left, pagerY, 24, 20).build());
        Button following = addRenderableWidget(Button.builder(Component.literal(">"), button -> {
            page++;
            rebuildWidgets();
        }).bounds(left + panelW - 24, pagerY, 24, 20).build());
        previous.active = page > 0;
        following.active = page < pageCount() - 1;

        if (category != null) {
            addRenderableWidget(Button.builder(Component.literal("Back"), button -> onClose()).bounds(left, footerY, panelW, 20).build());
            return;
        }
        boolean presets = !session.pack().presets().isEmpty();
        int buttons = presets ? 3 : 2;
        int each = (panelW - 4 * (buttons - 1)) / buttons;
        int x = left;
        if (presets) {
            addRenderableWidget(Button.builder(Component.literal("Presets"), button -> VBVNav.open(new VBVRpoPresetsScreen(this, session)))
                .bounds(x, footerY, each, 20).tooltip(tooltipWidget("Set several options at once")).build());
            x += each + 4;
        }
        addRenderableWidget(Button.builder(Component.literal("Reset all"), button -> {
            session.values().resetAll();
            session.changed(null);
            message = "Every option is back at its default.";
            rebuildWidgets();
        }).bounds(x, footerY, each, 20).build());
        x += each + 4;
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose()).bounds(x, footerY, panelW - (x - left), 20).build());
    }

    private void addRow(RpoConfig.Entry entry, int left, int y, int panelW) {
        String label = labelOf(session, entry);
        String tip = tooltipOf(session, entry);
        RpoConfig.Type type = entry.type();
        if (type == RpoConfig.Type.CATEGORY) {
            addButton(left, y, panelW, label + "  >", tip, () -> VBVNav.open(new VBVRpoConfigScreen(this, session, entry)));
        } else if (type == RpoConfig.Type.BOOLEAN) {
            boolean on = Boolean.TRUE.equals(session.values().get(entry.path()));
            addButton(left, y, panelW, label + ": " + (on ? "ON" : "OFF"), tip, () -> {
                session.values().set(entry.path(), !on);
                session.changed(entry);
                rebuildWidgets();
            });
        } else if (type == RpoConfig.Type.ENUM) {
            String current = String.valueOf(session.values().get(entry.path()));
            addButton(left, y, panelW, label + ": " + choiceOf(session, entry, current), tip, () -> {
                session.values().cycle(entry.path(), 1);
                session.changed(entry);
                rebuildWidgets();
            });
        } else if (entry.isSlider()) {
            OptionSlider slider = new OptionSlider(left, y, panelW, entry);
            slider.setTooltip(tooltipWidget(tip));
            addRenderableWidget(slider);
        } else {
            addBox(entry, left, y, panelW, label + RpoLabels.rangeNote(entry), tip);
        }
    }

    private void addButton(int x, int y, int w, String text, String tip, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(fit(text, w - 12)), button -> action.run())
            .bounds(x, y, w, 20).tooltip(tooltipWidget(tip)).build());
    }

    /** A box for a number or a text, with its name to the left. */
    private void addBox(RpoConfig.Entry entry, int left, int y, int panelW, String label, String tip) {
        int labelW = Math.max(60, panelW * 45 / 100);
        captions.add(new Caption(fit(label, labelW - 6), left + 2, y + 6));
        EditBox box = new EditBox(font, left + labelW, y, panelW - labelW, 20, Component.literal(label));
        boolean text = entry.type() == RpoConfig.Type.STRING;
        box.setMaxLength(text ? RpoConfig.MAX_TEXT : 30);
        Object value = session.values().get(entry.path());
        box.setValue(value instanceof Number ? RpoScript.number(((Number) value).doubleValue()) : String.valueOf(value));
        if (tip != null) box.setTooltip(tooltipWidget(tip));
        if (text) {
            box.setResponder(typed -> {
                if (session.values().set(entry.path(), typed)) session.changed(entry);
            });
        } else {
            box.setResponder(typed -> {
                Double number = RpoValues.parseNumber(typed);
                box.setTextColor(number == null ? ERROR : TEXT);
                if (number != null && session.values().set(entry.path(), number)) session.changed(entry);
            });
        }
        addRenderableWidget(box);
    }

    /** A slider over an option's range: whole steps for a whole-number option, hundredths otherwise. */
    private final class OptionSlider extends AbstractSliderButton {
        private final RpoConfig.Entry entry;
        private final double min;
        private final double max;

        OptionSlider(int x, int y, int width, RpoConfig.Entry entry) {
            super(x, y, width, 20, Component.empty(), 0);
            this.entry = entry;
            this.min = entry.min();
            this.max = entry.max();
            this.value = position(number());
            updateMessage();
        }

        private double number() {
            Object current = session.values().get(entry.path());
            return current instanceof Number ? ((Number) current).doubleValue() : min;
        }

        private double position(double number) {
            return max > min ? Math.max(0.0, Math.min(1.0, (number - min) / (max - min))) : 0.0;
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.literal(fit(labelOf(session, entry) + ": " + RpoScript.number(number()), getWidth() - 8)));
        }

        @Override
        protected void applyValue() {
            double raw = min + value * (max - min);
            double stepped = entry.type() == RpoConfig.Type.INTEGER ? Math.rint(raw) : Math.round(raw * 100.0) / 100.0;
            if (session.values().set(entry.path(), stepped)) session.changed(entry);
            value = position(number());
        }
    }

    // ---- drawing and input ----

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        super.extractRenderState(graphics);
        int panelW = Math.min(360, width - 16);
        int left = (width - panelW) / 2;
        String title = fit(getTitle().getString(), panelW);
        graphics.text(font, title, width / 2 - font.width(title) / 2, 8, WHITE, true);

        String status;
        int color = DIM;
        if (!session.saveError().isEmpty()) {
            status = session.saveError();
            color = ERROR;
        } else if (category == null && !session.problems().isEmpty()) {
            status = session.problems().size() + " problem(s) in this pack's option files: " + session.problems().get(0);
            color = WARN;
        } else if (!message.isEmpty()) {
            status = message;
            color = GOOD;
        } else if (!session.selected()) {
            status = "This pack is off. These options are saved and used when it is on.";
        } else {
            status = "Saved automatically. Leaving this screen reloads the packs if something changed.";
        }
        graphics.text(font, fit(status, panelW), left, 24, color, false);

        for (Caption caption : captions) graphics.text(font, caption.text(), caption.x(), caption.y(), WHITE, false);
        if (items.isEmpty()) graphics.text(font, "This pack has no options to set.", left, listTop + 4, DIM, false);
        if (pageCount() > 1) {
            String pager = "Page " + (page + 1) + " of " + pageCount();
            graphics.text(font, pager, width / 2 - font.width(pager) / 2, height - 28 - 24 + 6, DIM, false);
        }
    }

    @Override
    public void tick() {
        super.tick();
        session.tick();
    }

    @Override
    public void removed() {
        super.removed();
        session.flush();
    }

    @Override
    public void onClose() {
        session.flush();
        VBVNav.open(parent);
        if (category == null && session.reloadNeeded()) {
            session.reloadStarted();
            minecraft.reloadResourcePacks();
        }
    }
}

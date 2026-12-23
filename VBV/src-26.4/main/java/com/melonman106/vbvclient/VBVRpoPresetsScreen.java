package com.melonman106.vbvclient;

import com.melonman106.vbvclient.rpo.RpoSession;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The presets a pack ships (files in {@code assets/respackopts/presets/}): picking one sets the options it mentions and
 * leaves the others as they are. Values in a preset that match no option or do not fit are skipped, and the screen says
 * how many, because the Respackopts docs warn that a typo in a preset is otherwise silent.
 */
public final class VBVRpoPresetsScreen extends Screen {
    private static final int ROW = 24;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int DIM = 0xFFAAAAAA;
    private static final int GOOD = 0xFF7FD67F;
    private static final int WARN = 0xFFFFD166;

    private final Screen parent;
    private final RpoSession session;
    private final List<String> names;
    private int page;
    private int listTop;
    private int rowsPerPage = 1;
    private String message = "";
    private boolean messageIsWarning;

    public VBVRpoPresetsScreen(Screen parent, RpoSession session) {
        super(Component.literal("Presets of " + session.title()));
        this.parent = parent;
        this.session = session;
        this.names = new ArrayList<>(session.pack().presets().keySet());
    }

    private int pageCount() {
        return Math.max(1, (names.size() + rowsPerPage - 1) / rowsPerPage);
    }

    private void apply(String name) {
        int skipped = session.values().applyPreset(session.pack().presets().get(name));
        session.changed(null);
        message = skipped == 0 ? "Applied \"" + name + "\"." : "Applied \"" + name + "\", but " + skipped + " value(s) in it were skipped (unknown option or a value that does not fit).";
        messageIsWarning = skipped != 0;
    }

    @Override
    protected void init() {
        super.init();
        int panelW = Math.min(360, width - 16);
        int left = (width - panelW) / 2;
        int footerY = height - 28;
        int pagerY = footerY - 24;
        listTop = 44;
        rowsPerPage = Math.max(1, (pagerY - listTop - 14) / ROW);
        page = Math.max(0, Math.min(page, pageCount() - 1));

        for (int k = 0; k < rowsPerPage; k++) {
            int index = page * rowsPerPage + k;
            if (index >= names.size()) break;
            String name = names.get(index);
            addRenderableWidget(Button.builder(Component.literal(fit(name, panelW - 12)), button -> {
                apply(name);
            }).bounds(left, listTop + k * ROW, panelW, 20).build());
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

        addRenderableWidget(Button.builder(Component.literal("Back"), button -> onClose()).bounds(left, footerY, panelW, 20).build());
    }

    private String fit(String text, int maxWidth) {
        if (font.width(text) <= maxWidth) return text;
        String cut = text;
        while (cut.length() > 1 && font.width(cut + "...") > maxWidth) cut = cut.substring(0, cut.length() - 1);
        return cut + "...";
    }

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
        graphics.text(font, fit("A preset sets the options it mentions and leaves the rest.", panelW), left, 24, DIM, false);
        if (!message.isEmpty()) graphics.text(font, fit(message, panelW), left, 34, messageIsWarning ? WARN : GOOD, false);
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
    }
}

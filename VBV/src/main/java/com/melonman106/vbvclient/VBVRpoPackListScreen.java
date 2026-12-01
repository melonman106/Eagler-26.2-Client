package com.melonman106.vbvclient;

import com.melonman106.vbvclient.rpo.RpoPackResources;
import com.melonman106.vbvclient.rpo.RpoSession;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackRepository;

/**
 * The resource packs that come with Respackopts options, opened from the "Pack options" button of the resource pack
 * screen. A pack is listed when it has a {@code respackopts.json5} at its root, switched on or not: options of a pack that
 * is off are kept and used when it is switched on.
 *
 * <p>Finding, parsing and applying the options is {@code com.melonman106.vbvclient.rpo}; this class only does layout.</p>
 */
public final class VBVRpoPackListScreen extends Screen {
    private static final int ROW = 24;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int DIM = 0xFFAAAAAA;
    private static final int WARN = 0xFFFFD166;
    private static final int ERROR = 0xFFFF7B7B;

    private final Screen parent;
    private final List<RpoSession> sessions = new ArrayList<>();
    private boolean loaded;
    private int page;
    private int listTop;
    private int rowsPerPage = 1;
    private String message = "";

    public VBVRpoPackListScreen(Screen parent) {
        super(Component.literal("Pack options"));
        this.parent = parent;
    }

    private void load() {
        sessions.clear();
        try {
            PackRepository repository = minecraft.getResourcePackRepository();
            Set<String> selected = new HashSet<>(repository.getSelectedIds());
            for (Pack pack : repository.getAvailablePacks()) {
                try (PackResources resources = pack.open()) {
                    if (!(resources instanceof RpoPackResources)) continue;
                    RpoSession session = new RpoSession(pack.getTitle().getString(), pack.getId(), ((RpoPackResources) resources).info(), selected.contains(pack.getId()));
                    sessions.add(session);
                    if (session.info().error() != null) System.err.println("[VBV rpo] " + session.title() + ": " + session.info().error());
                    for (String problem : session.problems()) System.err.println("[VBV rpo] " + session.title() + ": " + problem);
                } catch (Throwable t) {
                    System.err.println("[VBV rpo] a pack could not be checked for options: " + t);
                }
            }
        } catch (Throwable t) {
            System.err.println("[VBV rpo] the pack list could not be read: " + t);
        }
        sessions.sort(Comparator.comparing((RpoSession s) -> !s.selected()).thenComparing(s -> s.title().toLowerCase(Locale.ROOT)));
    }

    private int pageCount() {
        return Math.max(1, (sessions.size() + rowsPerPage - 1) / rowsPerPage);
    }

    @Override
    protected void init() {
        super.init();
        if (!loaded) {
            loaded = true;
            load();
        }
        int panelW = Math.min(360, width - 16);
        int left = (width - panelW) / 2;
        int footerY = height - 28;
        int pagerY = footerY - 24;
        listTop = 44;
        rowsPerPage = Math.max(1, (pagerY - listTop - 2) / ROW);
        page = Math.max(0, Math.min(page, pageCount() - 1));

        for (int k = 0; k < rowsPerPage; k++) {
            int index = page * rowsPerPage + k;
            if (index >= sessions.size()) break;
            RpoSession session = sessions.get(index);
            String status = !session.usable() ? "  [problem]" : session.selected() ? "" : "  (off)";
            Tooltip tip = !session.usable() ? Tooltip.create(Component.literal(session.info().error()))
                : session.selected() ? null : Tooltip.create(Component.literal("This pack is not switched on. Its options are saved and used when it is."));
            addRenderableWidget(Button.builder(Component.literal(fit(session.title() + status, panelW - 12)), button -> open(session))
                .bounds(left, listTop + k * ROW, panelW, 20).tooltip(tip).build());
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

        addRenderableWidget(Button.builder(Component.literal("Back"), button -> onClose())
            .bounds(left, footerY, panelW, 20).build());
    }

    private void open(RpoSession session) {
        if (!session.usable()) {
            message = session.info().error();
            return;
        }
        message = "";
        VBVNav.open(new VBVRpoConfigScreen(this, session, null));
    }

    private String fit(String text, int maxWidth) {
        if (font.width(text) <= maxWidth) return text;
        String cut = text;
        while (cut.length() > 1 && font.width(cut + "...") > maxWidth) cut = cut.substring(0, cut.length() - 1);
        return cut + "...";
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        int panelW = Math.min(360, width - 16);
        int left = (width - panelW) / 2;
        graphics.text(font, "Pack options", width / 2 - font.width("Pack options") / 2, 8, WHITE, true);
        graphics.text(font, fit("Resource packs that come with options (a respackopts.json5 file).", panelW), left, 22, DIM, false);
        graphics.text(font, fit("Options are applied while the pack is on. Changes reload the packs.", panelW), left, 32, DIM, false);
        if (sessions.isEmpty()) {
            graphics.text(font, fit("None of your resource packs has options.", panelW), left, listTop + 4, WARN, false);
        }
        if (pageCount() > 1) {
            String pager = "Page " + (page + 1) + " of " + pageCount();
            graphics.text(font, pager, width / 2 - font.width(pager) / 2, height - 28 - 24 + 6, DIM, false);
        }
        if (!message.isEmpty()) {
            graphics.text(font, fit(message, panelW), left, height - 28 - 24 - 12, ERROR, false);
        }
    }

    @Override
    public void onClose() {
        VBVNav.open(parent);
    }
}

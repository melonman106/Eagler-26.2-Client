package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.lax1dude.eaglercraft.v1_8.profile.EaglerProfile;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Social: the friends list, requests and voice chat, opened from Extras &gt; Friends and from the
 * Social button on the pause menu.
 *
 * <p>The layout follows the console-style Social screen: a profile band with your own head, a row of
 * translucent breadcrumb tabs (Friends, Requests, Add Friend) and one card under them. On a wide
 * screen the friend list shares the card with a details pane for the selected friend; on a narrow
 * screen the list takes the full width and keeps its row buttons. Rows are drawn and hit-tested by
 * hand so the list can scroll and filter without rebuilding the screen, which would drop the text
 * being typed. The only widgets are the text boxes.</p>
 */
public final class VBVFriendsScreen extends Screen {
    private static final int ONLINE = 0xFF63E08A;
    private static final int OFFLINE = 0xFF6E6A63;
    private static final int LINE = 0x2EFFFFFF;
    private static final int ROW_H = 30;
    private static final int NOTE_H = 22;

    private enum Kind { NOTE, REQUEST, FRIEND, SENT }

    private enum Tab { FRIENDS, REQUESTS, ADD }

    private enum Filter { ALL, ONLINE, CALL }

    private record Row(Kind kind, String id, String name, boolean online, String server, int voice, String room) {
        static Row note(String text) {
            return new Row(Kind.NOTE, "", text, false, "", 0, "");
        }
    }

    /** A clickable rectangle of the last frame and what clicking it does. */
    private record Hot(int x, int y, int w, int h, Runnable action) {}

    private final Screen parent;
    private final List<Row> incoming = new ArrayList<>();
    private final List<Row> friends = new ArrayList<>();
    private final List<Row> sent = new ArrayList<>();
    private final List<Row> friendView = new ArrayList<>();
    private final List<Row> requestView = new ArrayList<>();
    private final List<Hot> hots = new ArrayList<>();

    private EditBox addBox;
    private EditBox nameBox;
    private EditBox keyBox;
    private EditBox apiBox;

    private Tab tab = Tab.FRIENDS;
    private Filter filter = Filter.ALL;
    private int cachedVersion = -1;
    private boolean signedInAtInit;
    private String typedAdd = "";
    private String typedName = "";
    private String typedKey = "";
    private String typedApi = "";
    private String selectedId = "";

    private int countOnline;
    private int countCall;
    private int countAll;

    // Layout, recomputed from the current size.
    private int pageLeft;
    private int pageW;
    private int titleY;
    private int tabsTop;
    private int tabsH;
    private int cardTop;
    private int cardBottom;
    private int headerH;
    private int contentTop;
    private int listTop;
    private int listBottom;
    private int voiceTop;
    private int voiceH;
    private int footerY;
    private int statusY;
    private int paneX;
    private int paneW;
    private int detailX;
    private int detailW;
    private int addX;
    private int addY;
    private int addW;
    private boolean wide;
    private int scrollPx;
    private int mx;
    private int my;

    private String confirmId = "";
    private long confirmAt;
    private boolean signOutArmed;
    private long signOutAt;

    public VBVFriendsScreen(Screen parent) {
        super(Component.literal("Social"));
        this.parent = parent;
        VBVFriends.initialize();
        VBVVoice.initialize();
        // Once per visit, here and not in init(): init() also runs on every resize, and a refresh
        // changes the bridge's version, which would rebuild the screen again, over and over.
        VBVFriends.watch(true);
        VBVFriends.refresh();
    }

    @Override
    protected void init() {
        super.init();
        signedInAtInit = VBVFriends.signedIn();
        cachedVersion = VBVFriends.version();
        fillRows();
        layout();
        if (signedInAtInit) {
            buildSignedIn();
        } else {
            buildSignedOut();
        }
    }

    // ------------------------------------------------------------------- layout

    /** Every position for the current GUI size; the renderer uses the same values. */
    private void layout() {
        boolean tiny = height < 210;
        boolean signedIn = VBVFriends.signedIn();
        pageW = Math.min(width - 12, 620);
        pageLeft = width / 2 - pageW / 2;
        titleY = tiny ? 4 : 8;
        tabsH = signedIn ? (tiny ? 14 : 18) : 0;
        tabsTop = titleY + (tiny ? 11 : 15);
        cardTop = tabsTop + tabsH;
        cardBottom = height - 6;
        int footerH = tiny ? 14 : 18;
        footerY = cardBottom - footerH - 4;
        statusY = footerY - (tiny ? 9 : 11);
        headerH = signedIn ? (tiny ? 24 : 30) : 0;
        contentTop = cardTop + headerH;
        voiceH = signedIn ? (tiny ? 14 : 18) : 0;
        voiceTop = statusY - (voiceH > 0 ? voiceH + 4 : 0);
        listTop = contentTop + 21;
        listBottom = (voiceH > 0 ? voiceTop - 4 : statusY - 2);
        wide = signedIn && pageW >= 430 && height >= 220;
        detailW = wide ? Math.min(200, pageW * 36 / 100) : 0;
        paneX = pageLeft + 2;
        paneW = pageW - 4 - (wide ? detailW : 0);
        detailX = pageLeft + pageW - detailW;

        addW = Math.max(80, Math.min(210, contentW() - 100));
        addX = pageLeft + pageW / 2 - (addW + 60) / 2;
        // Keep the name box above the voice strip on very short screens.
        addY = Math.min(contentTop + (tiny ? 50 : 60), listBottom - 24);
        addY = Math.max(addY, contentTop + 32);
    }

    private int contentW() {
        return pageW - 20;
    }

    private void buildSignedIn() {
        addBox = null;
        if (tab != Tab.ADD) {
            return;
        }
        addBox = new EditBox(font, addX, addY, addW, 18, Component.literal("Add a friend"));
        addBox.setMaxLength(16);
        addBox.setHint(Component.literal("Friends name"));
        addBox.setValue(typedAdd);
        addBox.setResponder(value -> typedAdd = value);
        addRenderableWidget(addBox);
    }

    private void buildSignedOut() {
        boolean tiny = height < 210;
        int x = pageLeft + 12;
        int w = pageW - 24;
        int nameLabelY = cardTop + (tiny ? 20 : 26);
        int nameY = nameLabelY + 11;
        int keyLabelY = nameY + (tiny ? 22 : 24);
        int keyY = keyLabelY + 11;

        nameBox = new EditBox(font, x, nameY, w, 18, Component.literal("Friends name"));
        nameBox.setMaxLength(16);
        nameBox.setHint(Component.literal("Letters, numbers and _"));
        nameBox.setValue(typedName.isEmpty() ? VBVProfile.name() : typedName);
        nameBox.setResponder(value -> typedName = value);
        addRenderableWidget(nameBox);

        keyBox = new EditBox(font, x, keyY, w, 18, Component.literal("Account key"));
        keyBox.setMaxLength(64);
        keyBox.setHint(Component.literal("Account key from your other browser"));
        keyBox.setValue(typedKey);
        keyBox.setResponder(value -> typedKey = value);
        addRenderableWidget(keyBox);

        if (height >= 220) {
            apiBox = new EditBox(font, x, footerY - 18, w - 56, 16, Component.literal("Service address"));
            apiBox.setMaxLength(200);
            apiBox.setValue(typedApi.isEmpty() ? VBVFriends.api() : typedApi);
            apiBox.setResponder(value -> typedApi = value);
            addRenderableWidget(apiBox);
        }
    }

    // --------------------------------------------------------------------- data

    private void fillRows() {
        incoming.clear();
        friends.clear();
        sent.clear();
        for (String raw : VBVFriends.incomingRows()) {
            String[] f = raw.split("\\t", -1);
            incoming.add(new Row(Kind.REQUEST, f[0], f.length > 1 ? f[1] : "?", false, "", 0, ""));
        }
        for (String raw : VBVFriends.friendRows()) {
            String[] f = raw.split("\\t", -1);
            int voice = 0;
            if (f.length > 4) {
                try {
                    voice = Integer.parseInt(f[4]);
                } catch (NumberFormatException ignored) {
                    voice = 0;
                }
            }
            friends.add(new Row(Kind.FRIEND, f[0], f.length > 1 ? f[1] : "?", f.length > 2 && "1".equals(f[2]),
                f.length > 3 ? f[3] : "", voice, f.length > 5 ? f[5] : ""));
        }
        // In a call first, then online, then alphabetically: the people you can act on are at the top.
        friends.sort((a, b) -> {
            if ((a.voice() > 0) != (b.voice() > 0)) return a.voice() > 0 ? -1 : 1;
            if (a.online() != b.online()) return a.online() ? -1 : 1;
            return a.name().compareToIgnoreCase(b.name());
        });
        countAll = friends.size();
        countOnline = 0;
        countCall = 0;
        for (Row row : friends) {
            if (row.online()) countOnline++;
            if (row.voice() > 0) countCall++;
        }
        for (String raw : VBVFriends.outgoingRows()) {
            String[] f = raw.split("\\t", -1);
            sent.add(new Row(Kind.SENT, f[0], f.length > 1 ? f[1] : "?", false, "", 0, ""));
        }
        if (findFriend(selectedId) == null) {
            selectedId = friends.isEmpty() ? "" : friends.get(0).id();
        }
        rebuildFriendView();
        requestView.clear();
        if (incoming.isEmpty()) {
            requestView.add(Row.note("No new requests. Friends who add you show up here."));
        } else {
            requestView.addAll(incoming);
        }
        requestView.add(new Row(Kind.NOTE, "sent", "", false, "", 0, ""));
        if (sent.isEmpty()) {
            requestView.add(Row.note("You have not sent any requests."));
        } else {
            requestView.addAll(sent);
        }
    }

    /** Applies the filter chips to the list; the network rows themselves never change. */
    private void rebuildFriendView() {
        friendView.clear();
        for (Row row : friends) {
            if (filter == Filter.ONLINE && !row.online()) continue;
            if (filter == Filter.CALL && row.voice() <= 0) continue;
            friendView.add(row);
        }
    }

    private void setFilter(Filter next) {
        filter = next;
        scrollPx = 0;
        rebuildFriendView();
    }

    private Row findFriend(String id) {
        for (Row row : friends) {
            if (row.id().equals(id)) return row;
        }
        return null;
    }

    // ------------------------------------------------------------------- render

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        mx = mouseX;
        my = mouseY;
        hots.clear();
        layout();

        boolean signedIn = VBVFriends.signedIn();
        boolean tiny = height < 210;
        String title = "SOCIAL";
        graphics.text(font, title, pageLeft, titleY, 0xFFFFFFFF, true);
        graphics.fill(pageLeft, titleY + 11, pageLeft + font.width(title) + 2, titleY + 12, VBVTheme.accent());

        String sub = signedIn
            ? VBVFriends.name() + "  ·  " + countOnline + " of " + countAll + " online"
            : "Friends and voice chat";
        String shown = VBVUi.fit(font, sub, pageW - font.width(title) - 16);
        if (!tiny) {
            graphics.text(font, shown, pageLeft + pageW - font.width(shown), titleY, VBVUi.TEXT_DIM, false);
        }

        // The translucent page, joined by the selected breadcrumb above it.
        graphics.fill(pageLeft, cardTop, pageLeft + pageW, cardBottom, VBVTheme.panel(0xDC));
        graphics.fill(pageLeft, cardTop, pageLeft + pageW, cardTop + 1, VBVTheme.accentAlpha(0x88));
        graphics.outline(pageLeft, cardTop, pageW, cardBottom - cardTop, 0x33FFFFFF);

        if (signedIn) {
            renderProfile(graphics);
            renderTabs(graphics);
            switch (tab) {
                case FRIENDS -> renderFriends(graphics);
                case REQUESTS -> renderRequests(graphics);
                case ADD -> renderAdd(graphics);
            }
            renderVoice(graphics);
            renderFooter(graphics);
        } else {
            renderSignedOut(graphics);
        }

        super.extractRenderState(graphics);
    }

    /** Your own head, name and online count, like the profile tile of the console Social screen. */
    private void renderProfile(GuiGraphicsExtractor graphics) {
        int head = headerH - 8;
        int x = pageLeft + 10;
        EaglerProfile.readIfNeeded();
        Identifier skin = EaglerProfile.getActiveSkinResourceLocation();
        if (skin != null) {
            VBVUi.head(graphics, skin, x, cardTop + 4, head);
        } else {
            avatar(graphics, x, cardTop + 4, head, VBVFriends.name(), true);
        }
        String name = VBVFriends.name().isEmpty() ? "Player" : VBVFriends.name();
        int tx = x + head + 8;
        String online = countOnline + " / " + countAll + " online";
        int nameRoom = pageLeft + pageW - 10 - font.width(online) - 12 - tx;
        graphics.text(font, VBVUi.fit(font, name, nameRoom), tx, cardTop + 6, 0xFFFFFFFF, true);
        graphics.text(font, online, pageLeft + pageW - 10 - font.width(online), cardTop + 6, ONLINE, false);
        if (headerH >= 30) {
            String line = VBVFriends.hidden() ? "Hidden from friends" : "Signed in on this browser";
            graphics.text(font, VBVUi.fit(font, line, pageW / 2), tx, cardTop + 17, VBVUi.TEXT_DIM, false);
            if (VBVFriends.busy()) {
                String busy = "working...";
                graphics.text(font, busy, pageLeft + pageW - 10 - font.width(busy), cardTop + 17,
                    VBVUi.TEXT_DIM, false);
            }
        }
        graphics.fill(pageLeft + 2, cardTop + headerH, pageLeft + pageW - 1, cardTop + headerH + 1, LINE);
    }

    /** The breadcrumb tabs, in the same translucent style as Modded Settings. */
    private void renderTabs(GuiGraphicsExtractor graphics) {
        Tab[] tabs = Tab.values();
        int gap = 2;
        int tabW = Math.max(24, (pageW - gap * (tabs.length - 1)) / tabs.length);
        int x = pageLeft;
        for (Tab t : tabs) {
            boolean active = t == tab;
            boolean over = mx >= x && mx < x + tabW && my >= tabsTop && my < tabsTop + tabsH;
            int fill = active ? VBVTheme.panel(0xDC) : (over ? VBVTheme.panel(0x9A) : VBVTheme.panel(0x5E));
            graphics.fill(x, tabsTop, x + tabW, tabsTop + tabsH, fill);
            graphics.outline(x, tabsTop, tabW, tabsH, active ? 0x55FFFFFF : 0x2AFFFFFF);
            if (active) {
                graphics.fill(x, tabsTop, x + tabW, tabsTop + 1, VBVTheme.accent());
                // Cover the page's top edge so the selected tab joins it without a seam.
                graphics.fill(x + 1, cardTop, x + tabW - 1, cardTop + 1, fill);
            }
            String label = tabLabel(t);
            float scale = Math.min(1.0F, (tabW - 6) / (float) Math.max(1, font.width(label)));
            int lw = Math.round(font.width(label) * scale);
            int lh = Math.round(font.lineHeight * scale);
            graphics.pose().pushMatrix();
            graphics.pose().translate(x + (tabW - lw) / 2, tabsTop + (tabsH - lh) / 2);
            graphics.pose().scale(scale, scale);
            graphics.text(font, label, 0, 0, active || over ? 0xFFFFFFFF : VBVUi.TEXT_DIM, true);
            graphics.pose().popMatrix();
            final Tab target = t;
            hots.add(new Hot(x, tabsTop, tabW, tabsH, () -> switchTab(target)));
            x += tabW + gap;
        }
    }

    private String tabLabel(Tab t) {
        return switch (t) {
            case FRIENDS -> "FRIENDS";
            case REQUESTS -> incoming.isEmpty() ? "REQUESTS" : "REQUESTS " + incoming.size();
            case ADD -> "ADD FRIEND";
        };
    }

    private void switchTab(Tab next) {
        if (next == tab) return;
        tab = next;
        scrollPx = 0;
        rebuildWidgets();
    }

    // ------------------------------------------------------------------ friends

    private void renderFriends(GuiGraphicsExtractor graphics) {
        int chipX = paneX + 6;
        chipX += chip(graphics, chipX, contentTop + 2, "ALL " + countAll, filter == Filter.ALL,
            () -> setFilter(Filter.ALL)) + 4;
        chipX += chip(graphics, chipX, contentTop + 2, "ONLINE " + countOnline, filter == Filter.ONLINE,
            () -> setFilter(Filter.ONLINE)) + 4;
        chip(graphics, chipX, contentTop + 2, "IN CALL " + countCall, filter == Filter.CALL,
            () -> setFilter(Filter.CALL));

        List<Row> rows = friendView;
        int contentH = rows.isEmpty() ? NOTE_H : rows.size() * ROW_H;
        int viewport = Math.max(0, listBottom - listTop);
        int maxScroll = Math.max(0, contentH - viewport);
        scrollPx = Math.max(0, Math.min(maxScroll, scrollPx));

        graphics.enableScissor(paneX, listTop, paneX + paneW, listBottom);
        if (rows.isEmpty()) {
            String note = switch (filter) {
                case ALL -> "No friends yet. Open Add Friend to send a request.";
                case ONLINE -> "None of your friends is online right now.";
                case CALL -> "Nobody on your list is in a voice chat right now.";
            };
            graphics.text(font, VBVUi.fit(font, note, paneW - 12), paneX + 6, listTop + 6, VBVUi.TEXT_DIM, false);
        }
        int y = listTop - scrollPx;
        for (Row row : rows) {
            if (y + ROW_H > listTop && y < listBottom) {
                boolean whole = y >= listTop && y + ROW_H <= listBottom;
                renderFriendRow(graphics, row, y, row.id().equals(selectedId), whole);
            }
            y += ROW_H;
        }
        graphics.disableScissor();

        if (maxScroll > 0) {
            int barX = paneX + paneW - 4;
            int thumbH = Math.max(14, viewport * viewport / contentH);
            int thumbY = listTop + (viewport - thumbH) * scrollPx / maxScroll;
            graphics.fill(barX, listTop, barX + 2, listBottom, 0x33FFFFFF);
            graphics.fill(barX, thumbY, barX + 2, thumbY + thumbH, VBVTheme.accent());
        }
        if (wide) {
            renderDetail(graphics);
        }
    }

    private void renderFriendRow(GuiGraphicsExtractor graphics, Row row, int y, boolean selected, boolean whole) {
        int x = paneX + 2;
        int w = paneW - 4;
        boolean over = whole && mx >= x && mx < x + w && my >= y && my < y + ROW_H;
        if (selected) {
            graphics.fill(x, y + 1, x + w, y + ROW_H - 1, VBVTheme.accentAlpha(0x2A));
            graphics.fill(x, y + 1, x + 2, y + ROW_H - 1, VBVTheme.accent());
        } else if (over) {
            graphics.fill(x, y + 1, x + w, y + ROW_H - 1, 0x1AFFFFFF);
        }
        if (mx >= x && mx < x + w && my >= y && my < y + ROW_H) {
            hots.add(new Hot(x, y, w, ROW_H, () -> selectedId = row.id()));
        }

        int actionRoom = wide ? 0 : (row.voice() > 0 && !VBVVoice.inCall() ? 106 : 62);
        avatar(graphics, x + 5, y + 6, 18, row.name(), row.online());
        int textRight = x + w - actionRoom;
        graphics.text(font, VBVUi.fit(font, row.name(), textRight - (x + 28)), x + 28, y + 5,
            row.online() ? 0xFFFFFFFF : VBVUi.TEXT_DIM, true);
        String where = presence(row);
        graphics.text(font, VBVUi.fit(font, where, Math.max(24, textRight - (x + 28))), x + 28, y + 16,
            row.voice() > 0 ? VBVTheme.accentLight() : (row.online() ? ONLINE : OFFLINE), false);

        if (wide) {
            return;
        }
        int bx = x + w - 58;
        boolean arming = confirmId.equals(row.id()) && System.currentTimeMillis() < confirmAt;
        drawButton(graphics, bx, y + 6, 54, 18, arming ? "SURE?" : "REMOVE", false, whole, () -> {
            if (confirmId.equals(row.id()) && System.currentTimeMillis() < confirmAt) {
                confirmId = "";
                VBVFriends.remove(row.id());
            } else {
                confirmId = row.id();
                confirmAt = System.currentTimeMillis() + 4000L;
            }
        });
        if (row.voice() > 0 && !VBVVoice.inCall()) {
            drawButton(graphics, bx - 46, y + 6, 42, 18, "JOIN", true, whole, () -> VBVVoice.join(row.id()));
        }
    }

    private String presence(Row row) {
        if (row.voice() > 0) return "in a voice chat";
        if (!row.online()) return "offline";
        if (!row.server().isEmpty()) return "playing " + row.server();
        return "online";
    }

    /** The selected friend's profile and actions; only on a wide screen. */
    private void renderDetail(GuiGraphicsExtractor graphics) {
        graphics.fill(detailX, contentTop, pageLeft + pageW - 1, listBottom, 0x14000000);
        graphics.fill(detailX, contentTop, detailX + 1, listBottom, LINE);
        int x = detailX + 12;
        int w = detailW - 24;
        Row row = findFriend(selectedId);
        if (row == null) {
            graphics.text(font, "NO FRIEND CHOSEN", x, contentTop + 12, 0xFFFFFFFF, true);
            wrapText(graphics, "Pick someone from the list to see their profile and actions.",
                x, contentTop + 26, w, VBVUi.TEXT_DIM);
            bodyLine(graphics, "Your Friends name", VBVFriends.name(), contentTop + 62, x, w);
            if (incoming.size() > 0) {
                String pending = incoming.size() + " request" + (incoming.size() == 1 ? "" : "s") + " waiting";
                graphics.text(font, VBVUi.fit(font, pending, w), x, contentTop + 84, VBVTheme.accentLight(), false);
            }
            return;
        }

        avatar(graphics, x, contentTop + 10, 30, row.name(), row.online());
        graphics.text(font, VBVUi.fit(font, row.name(), w - 40), x + 38, contentTop + 12, 0xFFFFFFFF, true);
        int dotColor = row.voice() > 0 ? VBVTheme.accent() : (row.online() ? ONLINE : OFFLINE);
        graphics.fill(x + 38, contentTop + 25, x + 43, contentTop + 30, dotColor);
        String where = presence(row);
        graphics.text(font, VBVUi.fit(font, where, w - 50), x + 47, contentTop + 23,
            row.online() ? ONLINE : OFFLINE, false);

        String roomLine = row.voice() > 0
            ? (VBVVoice.inCall() ? "You are in a voice call" : "In a voice chat - join to talk")
            : "Not in a voice chat";
        graphics.text(font, VBVUi.fit(font, roomLine, w), x, contentTop + 46, VBVUi.TEXT_DIM, false);

        int by = listBottom - 24;
        boolean arming = confirmId.equals(row.id()) && System.currentTimeMillis() < confirmAt;
        drawButton(graphics, x, by, w, 18, arming ? "SURE? REMOVE" : "REMOVE FRIEND", false, true, () -> {
            if (confirmId.equals(row.id()) && System.currentTimeMillis() < confirmAt) {
                confirmId = "";
                VBVFriends.remove(row.id());
            } else {
                confirmId = row.id();
                confirmAt = System.currentTimeMillis() + 4000L;
            }
        });
        if (row.voice() > 0 && !VBVVoice.inCall()) {
            drawButton(graphics, x, by - 22, w, 18, "JOIN VOICE CHAT", true, true, () -> VBVVoice.join(row.id()));
        }
    }

    // ----------------------------------------------------------------- requests

    private void renderRequests(GuiGraphicsExtractor graphics) {
        sectionLabel(graphics, "REQUESTS", paneX + 6, contentTop + 3);
        String count = incoming.size() + " waiting";
        graphics.text(font, count, paneX + paneW - 8 - font.width(count), contentTop + 3, VBVUi.TEXT_DIM, false);

        List<Row> rows = requestView;
        int contentH = 0;
        for (Row row : rows) contentH += row.kind() == Kind.NOTE ? NOTE_H : ROW_H;
        int viewport = Math.max(0, listBottom - listTop);
        int maxScroll = Math.max(0, contentH - viewport);
        scrollPx = Math.max(0, Math.min(maxScroll, scrollPx));

        graphics.enableScissor(pageLeft + 2, listTop, pageLeft + pageW - 2, listBottom);
        int y = listTop - scrollPx;
        for (Row row : rows) {
            int h = row.kind() == Kind.NOTE ? NOTE_H : ROW_H;
            if (y + h > listTop && y < listBottom) {
                boolean whole = y >= listTop && y + h <= listBottom;
                if (row.kind() == Kind.NOTE) {
                    if ("sent".equals(row.id())) {
                        graphics.text(font, "SENT REQUESTS", paneX + 6, y + 5, VBVUi.TEXT_DIM, true);
                        graphics.fill(paneX + 90, y + 9, pageLeft + pageW - 10, y + 10, LINE);
                    } else {
                        graphics.text(font, VBVUi.fit(font, row.name(), paneW - 12), paneX + 8, y + 5,
                            VBVUi.TEXT_DIM, false);
                    }
                } else {
                    renderRequestRow(graphics, row, y, whole);
                }
            }
            y += h;
        }
        graphics.disableScissor();

        if (maxScroll > 0) {
            int thumbH = Math.max(14, viewport * viewport / contentH);
            int thumbY = listTop + (viewport - thumbH) * scrollPx / maxScroll;
            graphics.fill(pageLeft + pageW - 5, listTop, pageLeft + pageW - 3, listBottom, 0x33FFFFFF);
            graphics.fill(pageLeft + pageW - 5, thumbY, pageLeft + pageW - 3, thumbY + thumbH, VBVTheme.accent());
        }
    }

    private void renderRequestRow(GuiGraphicsExtractor graphics, Row row, int y, boolean whole) {
        int x = paneX + 2;
        int w = paneW - 4;
        avatar(graphics, x + 5, y + 6, 18, row.name(), true);
        int room = Math.max(24, w - 132 - 28);
        graphics.text(font, VBVUi.fit(font, row.name(), room), x + 28, y + 5, 0xFFFFFFFF, true);
        String line = row.kind() == Kind.REQUEST ? "wants to be your friend" : "waiting for an answer";
        graphics.text(font, VBVUi.fit(font, line, room), x + 28, y + 16, VBVUi.TEXT_DIM, false);
        int bx = x + w - 58;
        if (row.kind() == Kind.REQUEST) {
            drawButton(graphics, bx, y + 6, 54, 18, "DECLINE", false, whole, () -> VBVFriends.decline(row.id()));
            drawButton(graphics, bx - 62, y + 6, 58, 18, "ACCEPT", true, whole, () -> VBVFriends.accept(row.id()));
        } else {
            drawButton(graphics, bx, y + 6, 54, 18, "CANCEL", false, whole, () -> VBVFriends.decline(row.id()));
        }
    }

    // ---------------------------------------------------------------------- add

    private void renderAdd(GuiGraphicsExtractor graphics) {
        boolean tiny = height < 210;
        sectionLabel(graphics, "ADD A FRIEND", pageLeft + 10, contentTop + 3);
        int cardW2 = Math.min(contentW(), 330);
        int cardX = pageLeft + pageW / 2 - cardW2 / 2;
        int top = contentTop + (tiny ? 16 : 18);
        int h = Math.max(60, listBottom - top - 4);
        graphics.fill(cardX, top, cardX + cardW2, top + h, 0x33000000);
        graphics.outline(cardX, top, cardW2, h, LINE);
        graphics.fill(cardX, top, cardX + 2, top + h, VBVTheme.accent());

        graphics.text(font, "TYPE THEIR FRIENDS NAME", cardX + 12, top + 10, 0xFFFFFFFF, true);
        graphics.text(font, VBVUi.fit(font, "They must accept your request first.", cardW2 - 24),
            cardX + 12, top + 25, VBVUi.TEXT_DIM, false);

        drawButton(graphics, addX + addW + 6, addY, 54, 18, "ADD", true, true, this::submitAdd);
        if (incoming.size() > 0 && addY + 34 < listBottom) {
            String pending = incoming.size() + " request" + (incoming.size() == 1 ? "" : "s")
                + " waiting in the Requests tab.";
            graphics.text(font, VBVUi.fit(font, pending, cardW2 - 24), cardX + 12, addY + 26,
                VBVTheme.accentLight(), false);
        }
    }

    // -------------------------------------------------------------------- voice

    /** The pinned voice strip: state, actions and the call's member count. */
    private void renderVoice(GuiGraphicsExtractor graphics) {
        if (voiceH <= 0) return;
        String phase = VBVVoice.phase();
        boolean inCall = !"idle".equals(phase);
        int x = pageLeft + 2;
        int w = pageW - 4;
        graphics.fill(x, voiceTop, x + w, voiceTop + voiceH, 0x33000000);
        graphics.fill(x, voiceTop, x + 2, voiceTop + voiceH, VBVTheme.accent());

        int lineY = voiceTop + (voiceH - font.lineHeight) / 2;
        graphics.fill(x + 10, lineY + 2, x + 15, lineY + 7, inCall ? (VBVVoice.isMuted() ? OFFLINE : ONLINE) : OFFLINE);
        graphics.text(font, "VOICE", x + 20, lineY, 0xFFFFFFFF, true);
        String message = VBVVoice.message();
        StringBuilder names = new StringBuilder();
        int others = 0;
        for (String raw : VBVVoice.memberRows()) {
            String[] f = raw.split("\\t", -1);
            if (f.length < 2 || (f.length > 3 && "you".equals(f[3]))) continue;
            if (others < 3) {
                if (others > 0) names.append(", ");
                names.append(f[1]);
            }
            others++;
        }
        String state;
        if ("live".equals(phase)) {
            state = others == 0
                ? "waiting for others"
                : "with " + names + (others > 3 ? " +" + (others - 3) : "");
            if (VBVVoice.isMuted()) state += "  ·  muted";
        } else if ("starting".equals(phase)) {
            state = "connecting...";
        } else if (!message.isEmpty()) {
            state = message;
        } else {
            state = "not in a call";
        }
        int stateX = x + 20 + font.width("VOICE") + 8;
        graphics.text(font, VBVUi.fit(font, "·  " + state, w - (stateX - x) - 70), stateX, lineY,
            VBVUi.TEXT_DIM, false);

        int by = voiceTop + (voiceH - 16) / 2;
        if (!inCall) {
            drawButton(graphics, x + w - 60, by, 54, 16, "START", true, true, VBVVoice::start);
            return;
        }
        drawButton(graphics, x + w - 116, by, 54, 16, VBVVoice.isMuted() ? "UNMUTE" : "MUTE", false, true,
            VBVVoice::toggleMute);
        drawButton(graphics, x + w - 58, by, 52, 16, "LEAVE", false, true, VBVVoice::leave);
    }

    // ------------------------------------------------------------------- footer

    private void renderFooter(GuiGraphicsExtractor graphics) {
        String status = VBVFriends.status();
        if (status.isEmpty()) {
            status = "Requests and presence refresh automatically.";
        }
        graphics.text(font, VBVUi.fit(font, status, pageW - 8), pageLeft + 2, statusY, VBVUi.TEXT_DIM, false);

        int gap = 4;
        int bw = Math.max(50, (pageW - 4 - gap * 3) / 4);
        int x = pageLeft + 2;
        drawButton(graphics, x, footerY, bw, 18, VBVFriends.hidden() ? "APPEAR ON" : "APPEAR OFF", false, true, () -> {
            VBVFriends.setHidden(!VBVFriends.hidden());
        });
        x += bw + gap;
        drawButton(graphics, x, footerY, bw, 18, "COPY KEY", false, true, VBVFriends::copyKey);
        x += bw + gap;
        boolean arming = signOutArmed && System.currentTimeMillis() < signOutAt;
        drawButton(graphics, x, footerY, bw, 18, arming ? "SURE?" : "SIGN OUT", false, true, () -> {
            if (signOutArmed && System.currentTimeMillis() < signOutAt) {
                signOutArmed = false;
                VBVFriends.signOut();
            } else {
                signOutArmed = true;
                signOutAt = System.currentTimeMillis() + 4000L;
            }
        });
        x += bw + gap;
        drawButton(graphics, x, footerY, pageLeft + pageW - 2 - x, 18, "BACK", false, true, this::onClose);
    }

    // --------------------------------------------------------------- signed out

    private void renderSignedOut(GuiGraphicsExtractor graphics) {
        boolean tiny = height < 210;
        int x = pageLeft + 12;
        int w = pageW - 24;
        int nameLabelY = cardTop + (tiny ? 20 : 26);
        int nameY = nameLabelY + 11;
        int keyLabelY = nameY + (tiny ? 22 : 24);
        int keyY = keyLabelY + 11;
        int btnY = keyY + 22;

        String intro = "One account for your friends list and voice chat.";
        graphics.text(font, VBVUi.fit(font, intro, w), x, cardTop + 6, VBVUi.TEXT_DIM, false);

        graphics.text(font, "YOUR NAME", x, nameLabelY, 0xFFFFFFFF, true);
        String nameHint = "Your friends add you by this name.";
        graphics.text(font, VBVUi.fit(font, nameHint, w - 76), x + 76, nameLabelY, VBVUi.TEXT_DIM, false);

        graphics.text(font, "ACCOUNT KEY", x, keyLabelY, 0xFFFFFFFF, true);
        String keyHint = "Only when you return from another browser.";
        graphics.text(font, VBVUi.fit(font, keyHint, w - 88), x + 88, keyLabelY, VBVUi.TEXT_DIM, false);

        int half = (w - 4) / 2;
        drawButton(graphics, x, btnY, half, 20, "CREATE ACCOUNT", true, true, this::createAccount);
        drawButton(graphics, x + half + 4, btnY, w - half - 4, 20, "SIGN IN", false, true, this::signIn);

        String status = VBVFriends.status();
        if (!status.isEmpty()) {
            graphics.text(font, VBVUi.fit(font, status, w), x, btnY + 26, VBVUi.TEXT_DIM, false);
        }

        if (apiBox != null) {
            graphics.text(font, "SERVICE ADDRESS", x, footerY - 29, VBVUi.TEXT_DIM, false);
            drawButton(graphics, pageLeft + pageW - 62, footerY - 18, 50, 16, "SAVE", false, true,
                () -> VBVFriends.setApi(apiBox == null ? "" : apiBox.getValue()));
        }
        int bw = Math.min(140, pageW - 16);
        drawButton(graphics, pageLeft + pageW / 2 - bw / 2, footerY, bw, 16, "BACK", false, true, this::onClose);
    }

    // ------------------------------------------------------------- small drawing

    /** A themed button drawn by hand; {@code action} also makes it clickable. */
    private void drawButton(GuiGraphicsExtractor graphics, int x, int y, int w, int h, String label, boolean primary,
                            boolean active, Runnable action) {
        boolean over = mx >= x && mx < x + w && my >= y && my < y + h;
        int fill = primary
            ? (over ? VBVTheme.accentLight() : VBVTheme.accent())
            : (over ? 0x38FFFFFF : 0x1CFFFFFF);
        int border = primary ? VBVTheme.accentLight() : (over ? 0x66FFFFFF : 0x33FFFFFF);
        int textColor = primary ? VBVTheme.onAccent() : (over ? 0xFFFFFFFF : VBVUi.TEXT_DIM);
        graphics.fill(x, y, x + w, y + h, fill);
        graphics.outline(x, y, w, h, border);
        String shown = VBVUi.fit(font, label, w - 6);
        graphics.text(font, shown, x + (w - font.width(shown)) / 2, y + (h - font.lineHeight) / 2, textColor, false);
        if (action != null && active) {
            hots.add(new Hot(x, y, w, h, action));
        }
    }

    /** A filter chip; returns the width it used. */
    private int chip(GuiGraphicsExtractor graphics, int x, int y, String label, boolean active, Runnable action) {
        int w = font.width(label) + 12;
        boolean over = mx >= x && mx < x + w && my >= y && my < y + 14;
        graphics.fill(x, y, x + w, y + 14, active ? VBVTheme.accentAlpha(0x3A) : (over ? 0x2AFFFFFF : 0x14000000));
        graphics.outline(x, y, w, 14, active ? VBVTheme.accent() : 0x2AFFFFFF);
        graphics.text(font, label, x + 6, y + 3, active ? 0xFFFFFFFF : VBVUi.TEXT_DIM, false);
        hots.add(new Hot(x, y, w, 14, action));
        return w;
    }

    private void sectionLabel(GuiGraphicsExtractor graphics, String text, int x, int y) {
        graphics.text(font, text, x, y, VBVTheme.accentLight(), true);
        graphics.fill(x, y + 10, x + font.width(text), y + 11, VBVTheme.accentAlpha(0x88));
    }

    private void bodyLine(GuiGraphicsExtractor graphics, String label, String value, int y, int x, int w) {
        graphics.text(font, label, x, y, VBVUi.TEXT_DIM, false);
        graphics.text(font, VBVUi.fit(font, value, w), x, y + 11, 0xFFFFFFFF, false);
    }

    /** Draws wrapped dim text and returns the y after the last line. */
    private int wrapText(GuiGraphicsExtractor graphics, String text, int x, int y, int w, int color) {
        int lineY = y;
        for (String line : wrap(text, w)) {
            graphics.text(font, line, x, lineY, color, false);
            lineY += font.lineHeight + 1;
        }
        return lineY;
    }

    private List<String> wrap(String text, int maxWidth) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String candidate = line.length() == 0 ? word : line + " " + word;
            if (font.width(candidate) > maxWidth && line.length() > 0) {
                out.add(line.toString());
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(candidate);
            }
        }
        if (line.length() > 0) out.add(line.toString());
        return out;
    }

    private void avatar(GuiGraphicsExtractor graphics, int x, int y, int size, String name, boolean online) {
        graphics.fill(x, y, x + size, y + size, online ? 0xFF2A3441 : 0xFF202024);
        graphics.outline(x, y, size, size, online ? VBVTheme.accentDark() : 0x44FFFFFF);
        String initial = name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT);
        graphics.text(font, initial, x + (size - font.width(initial)) / 2, y + (size - font.lineHeight) / 2,
            online ? 0xFFFFFFFF : VBVUi.TEXT_DIM, false);
        if (size >= 18) {
            int d = 5;
            graphics.fill(x + size - d, y + size - d, x + size, y + size, online ? ONLINE : OFFLINE);
            graphics.outline(x + size - d, y + size - d, d, d, 0xFF101013);
        }
    }

    // -------------------------------------------------------------------- input

    private void submitAdd() {
        String name = addBox == null ? "" : addBox.getValue().trim();
        if (name.isEmpty()) {
            return;
        }
        VBVFriends.request(name);
        typedAdd = "";
        addBox.setValue("");
    }

    private void createAccount() {
        String name = nameBox == null ? "" : nameBox.getValue().trim();
        typedName = name;
        VBVFriends.register(name);
    }

    private void signIn() {
        String name = nameBox == null ? "" : nameBox.getValue().trim();
        String key = keyBox == null ? "" : keyBox.getValue().trim();
        typedName = name;
        typedKey = key;
        VBVFriends.login(name, key);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.isConfirmation()) { // enter or keypad enter (SDL scancodes on 26.4.1)
            if (addBox != null && addBox.isFocused()) {
                submitAdd();
                return true;
            }
            if (nameBox != null && nameBox.isFocused()) {
                createAccount();
                return true;
            }
            if (keyBox != null && keyBox.isFocused()) {
                signIn();
                return true;
            }
            if (apiBox != null && apiBox.isFocused()) {
                typedApi = apiBox.getValue();
                VBVFriends.setApi(typedApi);
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0) {
            for (int i = hots.size() - 1; i >= 0; i--) {
                Hot hot = hots.get(i);
                if (event.x() >= hot.x() && event.x() < hot.x() + hot.w()
                    && event.y() >= hot.y() && event.y() < hot.y() + hot.h()) {
                    hot.action().run();
                    clearFocus();
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        boolean overList = mouseX >= pageLeft && mouseX < pageLeft + pageW
            && mouseY >= listTop && mouseY < listBottom;
        if (VBVFriends.signedIn() && overList && scrollY != 0.0) {
            scrollPx -= (int) Math.round(scrollY * 30.0);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void tick() {
        super.tick();
        if (VBVFriends.version() != cachedVersion) {
            cachedVersion = VBVFriends.version();
            fillRows();
            if (VBVFriends.signedIn() != signedInAtInit) {
                rebuildWidgets();
            }
        }
    }

    @Override
    public void removed() {
        VBVFriends.watch(false);
        super.removed();
    }

    @Override
    public void onClose() {
        VBVNav.open(parent);
    }
}

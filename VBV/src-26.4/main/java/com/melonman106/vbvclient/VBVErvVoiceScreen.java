package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Voice chat screen for servers that run the Eaglercraft Ranked Voice (ERV) plugin. Opened from the
 * Voice button in the pause menu.
 *
 * <p>The Voice tab shows the connection state, microphone state, mute/join/leave controls, the automatic
 * join setting and the players ERV has sent voice from. The Groups tab lists the server's Simple Voice
 * Chat groups and lets the player create one, join a selected group with the shared password box, or
 * leave the current group.</p>
 */
public final class VBVErvVoiceScreen extends Screen {
    private static final int LINKED = 0xFF63E08A;
    private static final int WARN = 0xFFFFB86B;
    private static final int ERROR = 0xFFFF6B6B;
    private static final String[] TYPES = {"normal", "open", "isolated"};

    private enum Tab { VOICE, GROUPS }

    private record Hot(int x, int y, int w, int h, Runnable action) {}

    private record PeerRow(String name, int level, boolean speaking) {}

    private record GroupRow(String id, String name, String type, boolean hasPassword, boolean in, int count,
                            String members) {}

    private final Screen parent;
    private final List<Hot> hots = new ArrayList<>();
    private final List<PeerRow> peers = new ArrayList<>();
    private final List<GroupRow> groups = new ArrayList<>();

    private EditBox nameBox;
    private EditBox passBox;

    private Tab tab = Tab.VOICE;
    private int groupType;
    private String typedName = "";
    private String typedPass = "";
    private String selectedGroupId = "";
    private int cachedVersion = -1;
    private int groupScrollPx;
    private int peerScrollPx;
    private int mx;
    private int my;

    // Layout for the current GUI size.
    private int pageLeft;
    private int pageW;
    private int titleY;
    private int tabsTop;
    private int tabsH;
    private int cardTop;
    private int cardBottom;
    private int footerY;
    private int contentLeft;
    private int contentW;
    private int contentTop;
    private int contentBottom;
    private int peerListTop;
    private int peerListBottom;
    private int currentGroupY;
    private int joinRowY;
    private int groupListHeaderY;
    private int groupListTop;
    private int groupListBottom;
    private int groupMessageY;
    private int createRowY;
    private int createBoxH;
    private int createNameX;
    private int createNameW;
    private int createPassX;
    private int createPassW;
    private int createTypeX;
    private int createTypeW;
    private int createBtnX;
    private int createBtnW;

    public VBVErvVoiceScreen(Screen parent) {
        super(Component.literal("Voice Chat"));
        this.parent = parent;
        VBVErvVoice.initialize();
    }

    @Override
    protected void init() {
        super.init();
        cachedVersion = VBVErvVoice.version();
        fillGroups();
        layout();
        nameBox = null;
        passBox = null;
        if (tab == Tab.GROUPS) {
            nameBox = new EditBox(font, createNameX, createRowY, createNameW, createBoxH, Component.literal("Group name"));
            nameBox.setMaxLength(24);
            nameBox.setHint(Component.literal("Group name"));
            nameBox.setValue(typedName);
            nameBox.setResponder(value -> typedName = value);
            addRenderableWidget(nameBox);

            passBox = new EditBox(font, createPassX, createRowY, createPassW, createBoxH, Component.literal("Group password"));
            passBox.setMaxLength(24);
            passBox.setHint(Component.literal("Password"));
            passBox.setValue(typedPass);
            passBox.setResponder(value -> typedPass = value);
            addRenderableWidget(passBox);
        }
    }

    // ------------------------------------------------------------------- layout / data

    private void layout() {
        boolean tiny = height < 220;
        pageW = Math.min(width - 12, 620);
        pageLeft = width / 2 - pageW / 2;
        titleY = tiny ? 4 : 7;
        tabsH = tiny ? 14 : 18;
        tabsTop = titleY + (tiny ? 11 : 14);
        cardTop = tabsTop + tabsH;
        cardBottom = height - (tiny ? 22 : 26);
        footerY = cardBottom + 4;
        contentLeft = pageLeft + 8;
        contentW = pageW - 16;
        contentTop = cardTop + 5;
        contentBottom = cardBottom - 5;
        if (tab == Tab.GROUPS) {
            int stripH = tiny ? 14 : 16;
            currentGroupY = contentTop;
            joinRowY = currentGroupY + stripH + 2;
            groupListHeaderY = joinRowY + stripH + 2;
            groupListTop = groupListHeaderY + 11;
            createBoxH = tiny ? 16 : 18;
            createRowY = contentBottom - createBoxH;
            groupMessageY = createRowY - 11;
            groupListBottom = groupMessageY - 3;
            int gap = contentW >= 180 ? 4 : 2;
            createBtnW = contentW >= 180 ? 52 : Math.max(30, contentW / 5);
            createTypeW = contentW >= 180 ? (tiny ? 56 : 66) : Math.max(34, contentW / 4);
            int fieldsW = Math.max(4, contentW - createBtnW - createTypeW - 3 * gap);
            createNameW = Math.max(2, fieldsW * 52 / 100);
            createPassW = Math.max(0, fieldsW - createNameW);
            createNameX = contentLeft;
            createPassX = createNameX + createNameW + gap;
            createTypeX = createPassX + createPassW + gap;
            createBtnX = createTypeX + createTypeW + gap;
        }
    }

    private void fillGroups() {
        groups.clear();
        for (String raw : VBVErvVoice.groupRows()) {
            String[] f = raw.split("\t", -1);
            if (f.length < 7) continue;
            int count = 0;
            try {
                count = Integer.parseInt(f[5]);
            } catch (NumberFormatException ignored) {}
            groups.add(new GroupRow(f[0], f[1], f[2], "1".equals(f[3]), "1".equals(f[4]), count, f[6]));
        }
        selectedGroupId = normalizeSelection();
    }

    private void fillPeers() {
        peers.clear();
        for (String raw : VBVErvVoice.peerRows()) {
            String[] f = raw.split("\t", -1);
            if (f.length < 3) continue;
            int level = 0;
            try {
                level = Integer.parseInt(f[1]);
            } catch (NumberFormatException ignored) {}
            peers.add(new PeerRow(f[0], Math.max(0, Math.min(100, level)), "1".equals(f[2])));
        }
    }

    private String normalizeSelection() {
        if (selectedGroupId != null && !selectedGroupId.isEmpty() && findGroup(selectedGroupId) != null) {
            return selectedGroupId;
        }
        String in = VBVErvVoice.inGroup();
        if (!in.isEmpty() && findGroup(in) != null) return in;
        return groups.isEmpty() ? "" : groups.get(0).id();
    }

    private GroupRow findGroup(String id) {
        if (id == null || id.isEmpty()) return null;
        for (GroupRow g : groups) {
            if (g.id().equals(id)) return g;
        }
        return null;
    }

    private static String typeLabel(String type) {
        if ("open".equals(type)) return "Open";
        if ("isolated".equals(type)) return "Isolated";
        return "Normal";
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
        fillPeers();
        layout();

        String title = "VOICE CHAT";
        graphics.text(font, title, pageLeft, titleY, 0xFFFFFFFF, true);
        graphics.fill(pageLeft, titleY + 11, pageLeft + font.width(title) + 2, titleY + 12, VBVTheme.accent());
        String sub = tab == Tab.VOICE ? "ERV proximity voice" : "ERV groups";
        String shownSub = VBVUi.fit(font, sub, pageW - font.width(title) - 16);
        graphics.text(font, shownSub, pageLeft + pageW - font.width(shownSub), titleY, VBVUi.TEXT_DIM, false);

        graphics.fill(pageLeft, cardTop, pageLeft + pageW, cardBottom, VBVTheme.panel(0xDC));
        graphics.fill(pageLeft, cardTop, pageLeft + pageW, cardTop + 1, VBVTheme.accentAlpha(0x88));
        graphics.outline(pageLeft, cardTop, pageW, cardBottom - cardTop, 0x33FFFFFF);

        renderTabs(graphics);
        if (tab == Tab.VOICE) renderVoiceTab(graphics);
        else renderGroupsTab(graphics);
        renderFooter(graphics);

        super.extractRenderState(graphics);
    }

    private void renderTabs(GuiGraphicsExtractor graphics) {
        Tab[] tabs = Tab.values();
        int gap = 2;
        int tabW = Math.max(24, (pageW - gap * (tabs.length - 1)) / tabs.length);
        int x = pageLeft;
        for (Tab t : tabs) {
            boolean active = t == tab;
            boolean over = inRect(mx, my, x, tabsTop, tabW, tabsH);
            int fill = active ? VBVTheme.panel(0xDC) : (over ? VBVTheme.panel(0x9A) : VBVTheme.panel(0x5E));
            graphics.fill(x, tabsTop, x + tabW, tabsTop + tabsH, fill);
            graphics.outline(x, tabsTop, tabW, tabsH, active ? 0x55FFFFFF : 0x2AFFFFFF);
            if (active) {
                graphics.fill(x, tabsTop, x + tabW, tabsTop + 1, VBVTheme.accent());
                graphics.fill(x + 1, cardTop, x + tabW - 1, cardTop + 1, fill);
            }
            String label = t == Tab.VOICE ? "VOICE" : (groups.isEmpty() ? "GROUPS" : "GROUPS " + groups.size());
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

    private void switchTab(Tab next) {
        if (next == tab) return;
        tab = next;
        groupScrollPx = 0;
        peerScrollPx = 0;
        rebuildWidgets();
    }

    private void renderFooter(GuiGraphicsExtractor graphics) {
        int bw = Math.min(140, pageW - 16);
        drawButton(graphics, pageLeft + pageW / 2 - bw / 2, footerY, bw, 16, "BACK", false, true, this::onClose);
    }

    // ------------------------------------------------------------------- voice tab

    private void renderVoiceTab(GuiGraphicsExtractor graphics) {
        int x = contentLeft;
        int w = contentW;
        int y = contentTop;
        int lineH = font.lineHeight + 2;
        boolean live = VBVErvVoice.isLive();
        boolean available = VBVErvVoice.available();
        boolean muted = VBVErvVoice.isMuted();
        boolean canTalk = "on".equals(VBVErvVoice.mic()) && !muted;
        String phase = VBVErvVoice.phase();
        String notice = VBVErvVoice.notice();
        String micMessage = VBVErvVoice.micMessage();

        String status;
        int statusColor;
        if (live) {
            String who = VBVErvVoice.selfName().isEmpty() ? "Connected" : "Connected as " + VBVErvVoice.selfName();
            status = who + "  -  Range " + VBVErvVoice.range() + " blocks";
            statusColor = LINKED;
        } else if ("connecting".equals(phase)) {
            status = "Joining ERV voice chat...";
            statusColor = WARN;
        } else if (available) {
            status = "Voice chat is available on this server.";
            statusColor = LINKED;
        } else {
            status = "No ERV voice chat on this server.";
            statusColor = VBVUi.TEXT_DIM;
        }

        int dot = 5;
        graphics.fill(x, y + 4, x + dot, y + 4 + dot,
            live ? (canTalk ? LINKED : WARN) : (available ? LINKED : WARN));
        String autoLabel = "AUTO-JOIN: " + (VBVErvVoice.autoJoin() ? "ON" : "OFF");
        int autoW = font.width(autoLabel) + 12;
        boolean autoOn = VBVErvVoice.autoJoin();
        boolean autoOver = inRect(mx, my, x + w - autoW, y, autoW, 14);
        graphics.fill(x + w - autoW, y, x + w, y + 14,
            autoOn ? VBVTheme.accentAlpha(0x38) : (autoOver ? 0x2AFFFFFF : 0x14000000));
        graphics.outline(x + w - autoW, y, autoW, 14, autoOn ? VBVTheme.accent() : 0x2AFFFFFF);
        graphics.text(font, autoLabel, x + w - autoW + 6, y + 3, autoOn ? 0xFFFFFFFF : VBVUi.TEXT_DIM, false);
        hots.add(new Hot(x + w - autoW, y, autoW, 14, VBVErvVoice::toggleAutoJoin));
        graphics.text(font, VBVUi.fit(font, status, w - dot - autoW - 14), x + dot + 6, y, statusColor, true);
        y += 18;

        if (live) {
            String detail = "Proximity voice via ERV. Speak to talk; "
                + (muted ? "you are muted." : "the voice key toggles mute.");
            graphics.text(font, VBVUi.fit(font, detail, w), x, y, VBVUi.TEXT_DIM, false);
        } else {
            String hint = available ? "Press Join Voice below to join." : "This server does not run the ERV voice plugin.";
            graphics.text(font, VBVUi.fit(font, hint, w), x, y, VBVUi.TEXT_DIM, false);
        }
        y += lineH + 1;

        int btnH = 18;
        int gap = 4;
        boolean canJoin = available && "idle".equals(phase);
        boolean canLeave = live || "connecting".equals(phase);
        int btnW = Math.max(60, (w - gap * 2) / 3);
        int bx = x;
        int by = y;
        drawButton(graphics, bx, by, btnW, btnH, muted ? "UNMUTE" : "MUTE", false, live, VBVErvVoice::toggleMute);
        bx += btnW + gap;
        if (canLeave) {
            drawButton(graphics, bx, by, btnW, btnH, "LEAVE VOICE", false, true, VBVErvVoice::leave);
        } else {
            drawButton(graphics, bx, by, btnW, btnH, "JOIN VOICE", true, canJoin, VBVErvVoice::join);
        }
        bx += btnW + gap;
        int lastW = Math.max(24, x + w - bx);
        String mic = VBVErvVoice.mic();
        if (live && !"on".equals(mic) && !"starting".equals(mic)) {
            drawButton(graphics, bx, by, lastW, btnH, "RETRY MIC", false, true, VBVErvVoice::retryMic);
        } else {
            drawChip(graphics, bx, by, lastW, btnH, "MIC: " + micStateLabel(), "on".equals(mic) && !muted);
        }
        y += btnH + 5;

        if (!notice.isEmpty() && !notice.equals(micMessage)) {
            graphics.text(font, VBVUi.fit(font, notice, w), x, y, ERROR, true);
            y += lineH;
        }
        if (live) {
            String micInfo;
            int micColor;
            if (!micMessage.isEmpty()) {
                micInfo = micMessage;
                micColor = ERROR;
            } else if (muted) {
                micInfo = "Microphone is muted. Press Unmute or the voice key to talk.";
                micColor = WARN;
            } else if ("on".equals(mic)) {
                micInfo = "Microphone is on. Voice activates automatically when you speak.";
                micColor = LINKED;
            } else if ("starting".equals(mic)) {
                micInfo = "Asking the browser for microphone permission...";
                micColor = WARN;
            } else {
                micInfo = "Microphone is off. Use Retry Mic if it does not start.";
                micColor = VBVUi.TEXT_DIM;
            }
            graphics.text(font, "MIC", x, y, VBVTheme.accentLight(), true);
            graphics.text(font, VBVUi.fit(font, micInfo, w - 30), x + 28, y, micColor, false);
            y += lineH + 1;
        }

        int headerY = y + 2;
        sectionLabel(graphics, "NEARBY PLAYERS", x, headerY);
        String count = peers.size() + (peers.size() == 1 ? " voice" : " voices");
        graphics.text(font, count, x + w - font.width(count), headerY, VBVUi.TEXT_DIM, false);
        peerListTop = headerY + 12;
        peerListBottom = contentBottom;
        renderPeers(graphics, x, peerListTop, w, peerListBottom);
    }

    private String micStateLabel() {
        String mic = VBVErvVoice.mic();
        if ("on".equals(mic)) return VBVErvVoice.isMuted() ? "MUTED" : "ON";
        if ("starting".equals(mic)) return "STARTING";
        if ("off".equals(mic)) return VBVErvVoice.isLive() ? "OFF" : "IDLE";
        return "LISTEN ONLY";
    }

    private void renderPeers(GuiGraphicsExtractor graphics, int x, int top, int w, int bottom) {
        int viewport = bottom - top;
        if (viewport <= 0) return;
        boolean live = VBVErvVoice.isLive();
        boolean muted = VBVErvVoice.isMuted();
        String mic = VBVErvVoice.mic();
        boolean canTalk = live && "on".equals(mic) && !muted;
        int rowH = 22;
        int count = (live ? 1 : 0) + peers.size();
        int extra = live && peers.isEmpty() ? 16 : 0;
        int contentH = Math.max(rowH, count * rowH + extra);
        int maxScroll = Math.max(0, contentH - viewport);
        peerScrollPx = Math.max(0, Math.min(maxScroll, peerScrollPx));
        graphics.enableScissor(x, top, x + w, bottom);
        if (!live) {
            String note = VBVErvVoice.available()
                ? "Join voice chat to see nearby players."
                : "No voice chat is active on this server.";
            graphics.text(font, VBVUi.fit(font, note, w - 8), x + 4, top + 5, VBVUi.TEXT_DIM, false);
        } else {
            int y = top - peerScrollPx;
            int level = canTalk ? VBVErvVoice.localLevel() : 0;
            String statusText = !"on".equals(mic) ? "listen only"
                : (muted ? "muted" : (level >= 4 ? "speaking" : "listening"));
            if (y + rowH > top && y < bottom) {
                drawPeerRow(graphics, x, y, w, "You", level, level >= 4 && canTalk, statusText, true);
            }
            y += rowH;
            if (peers.isEmpty()) {
                if (y + 14 > top && y < bottom) {
                    String note = "No other voices heard yet. Talk to someone nearby.";
                    graphics.text(font, VBVUi.fit(font, note, w - 8), x + 4, y + 3, VBVUi.TEXT_DIM, false);
                }
            } else {
                for (PeerRow peer : peers) {
                    if (y + rowH > top && y < bottom) {
                        drawPeerRow(graphics, x, y, w, peer.name(), peer.level(), peer.speaking(),
                            peer.speaking() ? "speaking" : "in range", false);
                    }
                    y += rowH;
                }
            }
        }
        graphics.disableScissor();
        if (maxScroll > 0) drawScrollbar(graphics, x + w - 3, top, viewport, contentH, peerScrollPx);
    }

    private void drawPeerRow(GuiGraphicsExtractor graphics, int x, int y, int w, String name, int level,
                             boolean speaking, String status, boolean self) {
        int rowH = 22;
        graphics.fill(x, y + 1, x + w - 4, y + rowH - 1, speaking ? 0x1C63E08A : 0x14000000);
        int av = 16;
        int ax = x + 3;
        int ay = y + 3;
        graphics.fill(ax, ay, ax + av, ay + av, self ? 0xFF2A3441 : 0xFF202024);
        graphics.outline(ax, ay, av, av, speaking ? LINKED : 0x44FFFFFF);
        String initial = name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT);
        graphics.text(font, initial, ax + (av - font.width(initial)) / 2, ay + (av - font.lineHeight) / 2,
            self ? 0xFFFFFFFF : VBVUi.TEXT_DIM, false);
        int nameX = ax + av + 6;
        String shownStatus = VBVUi.fit(font, status, 56);
        graphics.text(font, shownStatus, x + w - 6 - font.width(shownStatus), y + 3,
            speaking ? LINKED : VBVUi.TEXT_DIM, false);
        int nameRoom = Math.max(20, w - (nameX - x) - font.width(shownStatus) - 12);
        graphics.text(font, VBVUi.fit(font, name, nameRoom), nameX, y + 3, 0xFFFFFFFF, self);
        int barY = y + 14;
        int barW = Math.max(20, w - (nameX - x) - 8);
        graphics.fill(nameX, barY, nameX + barW, barY + 4, 0x33FFFFFF);
        int fillW = (int) Math.round(barW * Math.max(0, Math.min(100, level)) / 100.0);
        if (fillW > 0) graphics.fill(nameX, barY, nameX + fillW, barY + 4, speaking ? LINKED : VBVTheme.accent());
    }

    // ------------------------------------------------------------------- groups tab

    private void renderGroupsTab(GuiGraphicsExtractor graphics) {
        boolean tiny = height < 220;
        boolean live = VBVErvVoice.isLive();
        boolean groupsOn = VBVErvVoice.groupsOn();
        String inGroup = VBVErvVoice.inGroup();
        int x = contentLeft;
        int w = contentW;
        int rowH = tiny ? 18 : 22;
        int stripH = tiny ? 14 : 16;

        GroupRow inRow = findGroup(inGroup);
        String curLabel = inRow != null ? "YOUR GROUP: " + inRow.name()
            : (inGroup.isEmpty() ? "You are not in a group." : "You are in a group.");
        graphics.fill(x, currentGroupY, x + w, currentGroupY + stripH, 0x14000000);
        graphics.fill(x, currentGroupY, x + 2, currentGroupY + stripH,
            inGroup.isEmpty() ? 0x55FFFFFF : VBVTheme.accent());
        graphics.text(font, VBVUi.fit(font, curLabel, w - 92), x + 7,
            currentGroupY + (stripH - font.lineHeight) / 2, 0xFFFFFFFF, !inGroup.isEmpty());
        if (!inGroup.isEmpty()) {
            drawButton(graphics, x + w - 84, currentGroupY, 84, stripH, "LEAVE GROUP", false, true,
                VBVErvVoice::groupLeave);
        }

        GroupRow sel = findGroup(selectedGroupId);
        String selLabel;
        if (sel == null) {
            selLabel = "No group selected.";
        } else {
            String members = sel.members().isEmpty() ? "empty" : sel.members();
            selLabel = "Selected: " + sel.name() + "  -  " + typeLabel(sel.type()) + "  -  "
                + sel.count() + (sel.count() == 1 ? " player" : " players") + "  -  " + members;
        }
        graphics.fill(x, joinRowY, x + w, joinRowY + stripH, 0x0C000000);
        graphics.text(font, VBVUi.fit(font, selLabel, w - 92), x + 7,
            joinRowY + (stripH - font.lineHeight) / 2, VBVUi.TEXT_DIM, false);
        boolean canJoin = live && groupsOn && sel != null && !sel.in();
        drawButton(graphics, x + w - 84, joinRowY, 84, stripH,
            sel != null && sel.in() ? "IN GROUP" : "JOIN GROUP", false, canJoin, this::submitJoin);

        sectionLabel(graphics, "GROUPS", x, groupListHeaderY);
        String count = groups.size() + (groups.size() == 1 ? " group" : " groups");
        graphics.text(font, count, x + w - font.width(count), groupListHeaderY, VBVUi.TEXT_DIM, false);

        int viewport = Math.max(0, groupListBottom - groupListTop);
        if (viewport > 4) {
            int contentH = Math.max(rowH, groups.size() * rowH);
            int maxScroll = Math.max(0, contentH - viewport);
            groupScrollPx = Math.max(0, Math.min(maxScroll, groupScrollPx));
            graphics.enableScissor(x, groupListTop, x + w, groupListBottom);
            if (groups.isEmpty()) {
                String note;
                if (!live) note = "Join voice chat to see groups for this server.";
                else if (!groupsOn) note = "Groups are disabled on this server.";
                else note = "No groups yet. Create the first one below.";
                graphics.text(font, VBVUi.fit(font, note, w - 8), x + 4, groupListTop + 6, VBVUi.TEXT_DIM, false);
            } else {
                int y = groupListTop - groupScrollPx;
                for (GroupRow g : groups) {
                    if (y + rowH > groupListTop && y < groupListBottom) {
                        boolean whole = y >= groupListTop && y + rowH <= groupListBottom;
                        drawGroupRow(graphics, x, y, w, rowH, g, g.id().equals(selectedGroupId), whole);
                    }
                    y += rowH;
                }
            }
            graphics.disableScissor();
            if (maxScroll > 0) drawScrollbar(graphics, x + w - 3, groupListTop, viewport, contentH, groupScrollPx);
        }

        String msg = VBVErvVoice.groupMessage();
        if (!msg.isEmpty()) {
            int color = VBVErvVoice.groupTone() == 2 ? ERROR : (VBVErvVoice.groupTone() == 1 ? LINKED : VBVUi.TEXT_DIM);
            graphics.text(font, VBVUi.fit(font, msg, w), x, groupMessageY, color, false);
        } else {
            String hint;
            if (!live) hint = "Join voice chat to create or join groups.";
            else if (!groupsOn) hint = "Groups are turned off by the server.";
            else hint = "Select a group to join it, or type a new name and password to create one.";
            graphics.text(font, VBVUi.fit(font, hint, w), x, groupMessageY, VBVUi.TEXT_DISABLED, false);
        }

        drawButton(graphics, createTypeX, createRowY, createTypeW, createBoxH,
            typeLabel(TYPES[groupType]).toUpperCase(Locale.ROOT), false, true, () -> {
                groupType = (groupType + 1) % TYPES.length;
            });
        drawButton(graphics, createBtnX, createRowY, createBtnW, createBoxH, "CREATE", true,
            live && groupsOn, this::submitCreate);
    }

    private void drawGroupRow(GuiGraphicsExtractor graphics, int x, int y, int w, int rowH, GroupRow g,
                              boolean selected, boolean whole) {
        boolean over = whole && inRect(mx, my, x, y, w - 4, rowH);
        int fill = selected ? VBVTheme.accentAlpha(0x30) : (over ? 0x24FFFFFF : 0x10000000);
        graphics.fill(x, y + 1, x + w - 4, y + rowH - 1, fill);
        if (selected) graphics.fill(x, y + 1, x + 2, y + rowH - 1, VBVTheme.accent());
        int textY = y + (rowH - font.lineHeight) / 2;
        String right = (g.in() ? "IN  " : "") + typeLabel(g.type()) + "  " + g.count()
            + (g.count() == 1 ? " player" : " players");
        int rightW = font.width(right) + 8;
        String lock = g.hasPassword() ? "[PW]" : "";
        int lockW = lock.isEmpty() ? 0 : font.width(lock) + 5;
        graphics.text(font, VBVUi.fit(font, g.name(), w - 16 - lockW - rightW - 8), x + 9, textY,
            0xFFFFFFFF, selected);
        if (!lock.isEmpty()) {
            graphics.text(font, lock, x + w - 8 - rightW - lockW, textY, WARN, false);
        }
        graphics.text(font, right, x + w - 8 - font.width(right), textY, g.in() ? LINKED : VBVUi.TEXT_DIM, false);
        if (whole) hots.add(new Hot(x, y, w - 4, rowH, () -> selectedGroupId = g.id()));
    }

    // ------------------------------------------------------------- small drawing

    private void drawButton(GuiGraphicsExtractor graphics, int x, int y, int w, int h, String label,
                            boolean primary, boolean active, Runnable action) {
        boolean over = active && inRect(mx, my, x, y, w, h);
        int fill = primary
            ? (active ? (over ? VBVTheme.accentLight() : VBVTheme.accent()) : 0x55222222)
            : (over ? 0x38FFFFFF : 0x1CFFFFFF);
        int border = primary ? (active ? VBVTheme.accentLight() : 0x33FFFFFF)
            : (over ? 0x66FFFFFF : 0x33FFFFFF);
        int textColor = primary
            ? (active ? VBVTheme.onAccent() : VBVUi.TEXT_DISABLED)
            : (active ? (over ? 0xFFFFFFFF : VBVUi.TEXT_DIM) : VBVUi.TEXT_DISABLED);
        graphics.fill(x, y, x + w, y + h, fill);
        graphics.outline(x, y, w, h, border);
        String shown = VBVUi.fit(font, label, w - 6);
        graphics.text(font, shown, x + (w - font.width(shown)) / 2, y + (h - font.lineHeight) / 2, textColor, false);
        if (action != null && active) hots.add(new Hot(x, y, w, h, action));
    }

    private void drawChip(GuiGraphicsExtractor graphics, int x, int y, int w, int h, String label, boolean active) {
        graphics.fill(x, y, x + w, y + h, active ? VBVTheme.accentAlpha(0x30) : 0x14000000);
        graphics.outline(x, y, w, h, active ? VBVTheme.accent() : 0x2AFFFFFF);
        String shown = VBVUi.fit(font, label, w - 6);
        graphics.text(font, shown, x + (w - font.width(shown)) / 2, y + (h - font.lineHeight) / 2,
            active ? 0xFFFFFFFF : VBVUi.TEXT_DIM, false);
    }

    private void sectionLabel(GuiGraphicsExtractor graphics, String text, int x, int y) {
        graphics.text(font, text, x, y, VBVTheme.accentLight(), true);
        graphics.fill(x, y + 10, x + font.width(text), y + 11, VBVTheme.accentAlpha(0x88));
    }

    private void drawScrollbar(GuiGraphicsExtractor graphics, int x, int top, int viewport, int contentH, int scrollPx) {
        int maxScroll = Math.max(1, contentH - viewport);
        int thumbH = Math.max(14, viewport * viewport / Math.max(1, contentH));
        int thumbY = top + (viewport - thumbH) * scrollPx / maxScroll;
        graphics.fill(x, top, x + 2, top + viewport, 0x33FFFFFF);
        graphics.fill(x, thumbY, x + 2, thumbY + thumbH, VBVTheme.accent());
    }

    private static boolean inRect(double px, double py, int x, int y, int w, int h) {
        return px >= x && px < x + w && py >= y && py < y + h;
    }

    // ------------------------------------------------------------------- input

    private void submitJoin() {
        GroupRow sel = findGroup(selectedGroupId);
        if (sel == null || sel.in() || !VBVErvVoice.isLive() || !VBVErvVoice.groupsOn()) return;
        VBVErvVoice.groupJoin(selectedGroupId, passBox == null ? "" : passBox.getValue());
        if (passBox != null) passBox.setValue("");
        typedPass = "";
    }

    private void submitCreate() {
        if (!VBVErvVoice.isLive() || !VBVErvVoice.groupsOn()) return;
        VBVErvVoice.groupNew(nameBox == null ? "" : nameBox.getValue().trim(),
            passBox == null ? "" : passBox.getValue(), TYPES[groupType]);
        if (nameBox != null) nameBox.setValue("");
        if (passBox != null) passBox.setValue("");
        typedName = "";
        typedPass = "";
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.isConfirmation()) { // enter or keypad enter (SDL scancodes on 26.4.1)
            if (tab == Tab.GROUPS) {
                if (nameBox != null && nameBox.isFocused()) {
                    submitCreate();
                    return true;
                }
                if (passBox != null && passBox.isFocused()) {
                    boolean hasName = nameBox != null && !nameBox.getValue().trim().isEmpty();
                    if (hasName || selectedGroupId.isEmpty()) submitCreate();
                    else submitJoin();
                    return true;
                }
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
        if (scrollY != 0.0) {
            if (tab == Tab.VOICE && inRect(mouseX, mouseY, contentLeft, peerListTop, contentW,
                Math.max(0, peerListBottom - peerListTop))) {
                peerScrollPx -= (int) Math.round(scrollY * 30.0);
                return true;
            }
            if (tab == Tab.GROUPS && inRect(mouseX, mouseY, contentLeft, groupListTop, contentW,
                Math.max(0, groupListBottom - groupListTop))) {
                groupScrollPx -= (int) Math.round(scrollY * 30.0);
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void tick() {
        super.tick();
        if (VBVErvVoice.version() != cachedVersion) {
            cachedVersion = VBVErvVoice.version();
            fillGroups();
        }
    }

    @Override
    public void onClose() {
        VBVNav.open(parent);
    }
}

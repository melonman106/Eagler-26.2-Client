package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.lax1dude.eaglercraft.v1_8.profile.EaglerProfile;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.WidgetSprites;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Friends: the list, friend requests and voice chat, opened from Extras &gt; Friends, the
 * launcher/title screens and the Social button on the pause menu.
 *
 * <p>The screen is built in the official Minecraft 26.4 friends-menu style, using the game's own
 * {@code friends/*} sprites: a centred 220 px overlay with the "Friends" title, the Friends /
 * Requests tabs, the profile strip, the add-friend row (sort, name box, send), 29 px friend rows
 * with the 24 px face and presence line, Received / Sent headers on the Requests tab, the empty
 * state illustration and a dark confirm screen for removing friends and signing out. Behind the
 * look is the VBV Friends service ({@link VBVFriends}) for the account, list and presence, and
 * {@link VBVVoice} for the friend voice chat.</p>
 *
 * <p>Rows, tab buttons and the account links are drawn and hit-tested by hand so the list can
 * scroll and filter without rebuilding the screen (which would drop the text being typed). The
 * only widgets are the text boxes and the fixed icon buttons.</p>
 */
public final class VBVFriendsScreen extends Screen {
    // Official 26.4 friends overlay geometry.
    private static final int OVERLAY_W = 220;
    private static final int LIST_W = 208;
    private static final int LIST_MARGIN = 6;
    private static final int TAB_W = 110;
    private static final int TAB_H = 20;
    private static final int TAB_GAP = 8;
    private static final int TITLE_H = 21;
    private static final int ROW_H = 29;
    private static final int HEADER_H = 33;
    private static final int ADD_ROW_H = 20;
    private static final int TAB_Y = 19;
    private static final int STATUS_H = 12;
    private static final int CALL_H = 36;
    private static final int LIST_TOP_OFFSET = 62;

    private static final int ONLINE = 0xFF00FF00;
    private static final int OFFLINE = 0xFFA0A0A0;
    private static final int TEXT_WHITE = 0xFFFFFFFF;
    private static final int HOVER_OUTLINE = 0xFF808080;
    private static final int PROFILE_FILL = 0xA05E5E60;

    private static final Identifier BACKGROUND = sprite("friends/background");
    private static final Identifier BACKGROUND_LIGHT = sprite("friends/background_light");
    private static final Identifier LIST_SEPARATOR_TOP = sprite("friends/list_separator_top");
    private static final Identifier ILLUSTRATION = sprite("friends/illustrations_00");

    private static final WidgetSprites SORT_PRESENCE = new WidgetSprites(sprite("friends/sort_presence"));
    private static final WidgetSprites SORT_ALPHABETICAL = new WidgetSprites(sprite("friends/sort_alphabetical"));
    private static final WidgetSprites SEND_REQUEST = new WidgetSprites(sprite("friends/send_request"));
    private static final WidgetSprites PRESENCE_ALL = new WidgetSprites(sprite("friends/presence_all"));
    private static final WidgetSprites PRESENCE_NONE = new WidgetSprites(sprite("friends/presence_none"));
    private static final WidgetSprites ACCEPT = new WidgetSprites(sprite("friends/accept"), sprite("friends/accept_highlighted"));
    private static final WidgetSprites REJECT = new WidgetSprites(sprite("friends/reject"), sprite("friends/reject_highlighted"));
    private static final WidgetSprites CANCEL = new WidgetSprites(sprite("friends/cancel"));
    private static final WidgetSprites PROFILE = new WidgetSprites(sprite("friends/profile"), sprite("friends/profile_highlighted"));

    private record FriendRow(String id, String name, boolean online, String server, int voice, String room) {}

    private record RequestRow(String id, String name) {}

    /** A clickable rectangle of the last frame and what clicking it does. */
    private record Hot(int x, int y, int w, int h, Runnable action) {}

    /** The 20x20 icon button of the official menus: vanilla button frame with a sprite icon. */
    private static final class SpriteButton extends AbstractButton {
        private WidgetSprites icon;
        private final int iconW;
        private final int iconH;
        private final Runnable action;

        private SpriteButton(int x, int y, int w, int h, WidgetSprites icon, int iconW, int iconH, String narration,
                             String tooltip, Runnable action) {
            super(x, y, w, h, Component.literal(narration));
            this.icon = icon;
            this.iconW = iconW;
            this.iconH = iconH;
            this.action = action;
            if (tooltip != null) {
                setTooltip(Tooltip.create(Component.literal(tooltip)));
            }
        }

        private void setIcon(WidgetSprites icon) {
            this.icon = icon;
        }

        @Override
        public void onPress(InputWithModifiers input) {
            action.run();
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics) {
            extractDefaultSprite(graphics);
            graphics.blitSprite(GuiPipeline.TEXTURED, icon.get(true, isHovered()),
                getX() + (getWidth() - iconW) / 2, getY() + (getHeight() - iconH) / 2, iconW, iconH);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }

    private static Identifier sprite(String path) {
        return Identifier.withDefaultNamespace(path);
    }

    private final Screen parent;
    private final List<FriendRow> friends = new ArrayList<>();
    private final List<RequestRow> incoming = new ArrayList<>();
    private final List<RequestRow> outgoing = new ArrayList<>();
    private final List<Hot> hots = new ArrayList<>();

    private EditBox addBox;
    private EditBox nameBox;
    private EditBox keyBox;
    private EditBox apiBox;
    private SpriteButton sortButton;
    private SpriteButton sendButton;
    private SpriteButton presenceButton;
    private Button createButton;
    private Button signInButton;
    private Button saveApiButton;
    private Button backButton;

    private int tab; // 0 = Friends, 1 = Requests
    private boolean sortAlphabetical;
    private boolean signedIn;
    private boolean signedInAtInit;
    private int cachedVersion = -1;
    private String typedAdd = "";
    private String typedName = "";
    private String typedKey = "";
    private String typedApi = "";
    private int scrollPx;
    private int mx;
    private int my;
    private String localNotice = "";

    // Layout, recomputed from the current size.
    private int colX;
    private int colH;
    private int tabsY;
    private int contentY;
    private int contentBottom;
    private int listX;
    private int viewTop;
    private int viewBottom;
    private int statusY;

    public VBVFriendsScreen(Screen parent) {
        super(Component.literal("Friends"));
        this.parent = parent;
        VBVFriends.initialize();
        VBVVoice.initialize();
        // Once per visit, here and not in init(): init() also runs on every resize, and a refresh
        // changes the bridge's version, which would rebuild the screen again, over and over.
        VBVFriends.watch(true);
        VBVFriends.refresh();
    }

    @Override
    public void added() {
        super.added();
        // added() also runs when another screen returns to this instance (Player Options, Confirm).
        VBVFriends.watch(true);
        VBVFriends.refresh();
    }

    @Override
    protected void init() {
        super.init();
        signedIn = VBVFriends.signedIn();
        signedInAtInit = signedIn;
        cachedVersion = VBVFriends.version();
        fillRows();
        computeLayout();
        buildWidgets();
    }

    // ------------------------------------------------------------------- layout

    private void computeLayout() {
        // Official FriendsOverlayScreen: tabs at y = 19, content at y = 47, height - 65.
        colX = width / 2 - OVERLAY_W / 2;
        tabsY = TAB_Y;
        contentY = tabsY + TAB_H + TAB_GAP;
        colH = height - 65;
        contentBottom = contentY + colH;
        listX = colX + LIST_MARGIN;
        if (signedIn && tab == 0) {
            viewTop = contentY + LIST_TOP_OFFSET;
        } else {
            viewTop = contentY;
        }
        statusY = contentBottom - 10;
        int reserved = (signedIn ? STATUS_H : 0) + (signedIn && tab == 0 ? CALL_H : 0);
        viewBottom = contentBottom - reserved;
    }

    private int listRight() {
        return listX + LIST_W;
    }

    private void buildWidgets() {
        addBox = null;
        sortButton = null;
        sendButton = null;
        presenceButton = null;
        nameBox = null;
        keyBox = null;
        apiBox = null;
        createButton = null;
        signInButton = null;
        saveApiButton = null;
        backButton = null;

        if (signedIn) {
            presenceButton = new SpriteButton(listRight() - 20, contentY + 7, 20, 20,
                VBVFriends.hidden() ? PRESENCE_NONE : PRESENCE_ALL, 16, 16, "Presence",
                VBVFriends.hidden() ? "Appear online" : "Appear offline", () -> {
                    VBVFriends.setHidden(!VBVFriends.hidden());
                    if (presenceButton != null) {
                        presenceButton.setIcon(VBVFriends.hidden() ? PRESENCE_NONE : PRESENCE_ALL);
                        presenceButton.setTooltip(Tooltip.create(Component.literal(
                            VBVFriends.hidden() ? "Appear online" : "Appear offline")));
                    }
                });
            addRenderableWidget(presenceButton);
            if (tab == 0) {
                int rowY = contentY + HEADER_H + 2 + 3;
                sortButton = new SpriteButton(listX, rowY, 20, 20,
                    sortAlphabetical ? SORT_ALPHABETICAL : SORT_PRESENCE, 16, 16, "Sort Players",
                    sortAlphabetical ? "Sort by alphabetical order" : "Sort by who's online", this::toggleSort);
                addRenderableWidget(sortButton);

                addBox = new EditBox(font, listX + 24, rowY, LIST_W - 48, 20, Component.literal("Enter Profile Name"));
                addBox.setMaxLength(16);
                addBox.setHint(Component.literal("Enter Profile Name"));
                addBox.setValue(typedAdd);
                addBox.setResponder(value -> {
                    typedAdd = value;
                    localNotice = "";
                    scrollPx = 0;
                    if (sendButton != null) {
                        sendButton.active = !value.trim().isEmpty();
                    }
                });
                addRenderableWidget(addBox);

                sendButton = new SpriteButton(listX + LIST_W - 20, rowY, 20, 20, SEND_REQUEST, 15, 15,
                    "Send friend request", "Send friend request", this::submitAdd);
                sendButton.active = !typedAdd.trim().isEmpty();
                addRenderableWidget(sendButton);
            }
        } else {
            int x = listX;
            int w = LIST_W;
            nameBox = new EditBox(font, x, contentY + 27, w, 20, Component.literal("Friends name"));
            nameBox.setMaxLength(16);
            nameBox.setHint(Component.literal("Letters, numbers and _"));
            nameBox.setValue(typedName.isEmpty() ? VBVProfile.name() : typedName);
            nameBox.setResponder(value -> typedName = value);
            addRenderableWidget(nameBox);

            keyBox = new EditBox(font, x, contentY + 64, w, 20, Component.literal("Account key"));
            keyBox.setMaxLength(64);
            keyBox.setHint(Component.literal("Account key from another browser"));
            keyBox.setValue(typedKey);
            keyBox.setResponder(value -> typedKey = value);
            addRenderableWidget(keyBox);

            createButton = Button.builder(Component.literal("Create Account"), b -> createAccount())
                .bounds(x, contentY + 90, w, 20).build();
            addRenderableWidget(createButton);

            signInButton = Button.builder(Component.literal("Sign In"), b -> signIn())
                .bounds(x, contentY + 114, w, 20).build();
            addRenderableWidget(signInButton);

            if (height >= 280) {
                int apiY = contentBottom - 50;
                apiBox = new EditBox(font, x, apiY, w - 60, 20, Component.literal("Service address"));
                apiBox.setMaxLength(200);
                apiBox.setValue(typedApi.isEmpty() ? VBVFriends.api() : typedApi);
                apiBox.setResponder(value -> typedApi = value);
                addRenderableWidget(apiBox);

                saveApiButton = Button.builder(Component.literal("Save"), b -> saveApi())
                    .bounds(x + w - 56, apiY, 56, 20).build();
                addRenderableWidget(saveApiButton);
            }
            backButton = Button.builder(Component.literal("Back"), b -> onClose())
                .bounds(x, contentBottom - 24, w, 20).build();
            addRenderableWidget(backButton);
        }
    }

    private void toggleSort() {
        sortAlphabetical = !sortAlphabetical;
        sortFriends();
        scrollPx = 0;
        if (sortButton != null) {
            sortButton.setIcon(sortAlphabetical ? SORT_ALPHABETICAL : SORT_PRESENCE);
            sortButton.setTooltip(Tooltip.create(Component.literal(
                sortAlphabetical ? "Sort by alphabetical order" : "Sort by who's online")));
        }
    }

    // --------------------------------------------------------------------- data

    private void fillRows() {
        incoming.clear();
        friends.clear();
        outgoing.clear();
        for (String raw : VBVFriends.incomingRows()) {
            String[] f = raw.split("\\t", -1);
            incoming.add(new RequestRow(f[0], f.length > 1 ? f[1] : "?"));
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
            friends.add(new FriendRow(f[0], f.length > 1 ? f[1] : "?", f.length > 2 && "1".equals(f[2]),
                f.length > 3 ? f[3] : "", voice, f.length > 5 ? f[5] : ""));
        }
        sortFriends();
        for (String raw : VBVFriends.outgoingRows()) {
            String[] f = raw.split("\\t", -1);
            outgoing.add(new RequestRow(f[0], f.length > 1 ? f[1] : "?"));
        }
        scrollPx = 0;
    }

    /** Official presence order (in a voice chat or on a server first, offline last), then A-Z. */
    private void sortFriends() {
        friends.sort((a, b) -> {
            if (!sortAlphabetical) {
                int ra = presenceRank(a);
                int rb = presenceRank(b);
                if (ra != rb) return Integer.compare(ra, rb);
            }
            return a.name().compareToIgnoreCase(b.name());
        });
    }

    private static int presenceRank(FriendRow row) {
        if (row.voice() > 0) return 0;
        if (row.online()) return row.server().isEmpty() || "Singleplayer".equalsIgnoreCase(row.server()) ? 1 : 0;
        return 2;
    }

    private List<FriendRow> friendView() {
        String query = typedAdd.trim().toLowerCase(Locale.ROOT);
        if (query.isEmpty()) {
            return friends;
        }
        List<FriendRow> view = new ArrayList<>();
        for (FriendRow row : friends) {
            if (row.name().toLowerCase(Locale.ROOT).contains(query)) {
                view.add(row);
            }
        }
        return view;
    }

    // ------------------------------------------------------------------- render

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        mx = graphics.mouseX();
        my = graphics.mouseY();
        hots.clear();
        computeLayout();

        // The official overlay frame: a 236 px wide background around the 220 px column.
        graphics.blitSprite(GuiPipeline.TEXTURED, BACKGROUND, colX - 8, contentY - 8, OVERLAY_W + 16, colH + 16 + 1);

        String title = "Friends";
        graphics.text(font, title, colX + (OVERLAY_W - font.width(title)) / 2, 6, TEXT_WHITE, true);

        if (signedIn) {
            drawTabs(graphics);
            if (tab == 0) {
                drawFriendsTab(graphics);
            } else {
                drawRequestsTab(graphics);
            }
            String status = localNotice.isEmpty() ? VBVFriends.status() : localNotice;
            if (!status.isEmpty()) {
                String line = VBVUi.fit(font, status, LIST_W);
                graphics.text(font, line, listX + (LIST_W - font.width(line)) / 2, statusY, OFFLINE, false);
            }
        } else {
            drawSignedOut(graphics);
        }

        super.extractRenderState(graphics);
    }

    private void drawTabs(GuiGraphicsExtractor graphics) {
        String friendsLabel = "Friends";
        String requestsLabel = "Requests (" + incoming.size() + ")";
        drawTab(graphics, 0, friendsLabel, tab == 0);
        drawTab(graphics, 1, requestsLabel, tab == 1);
    }

    private void drawTab(GuiGraphicsExtractor graphics, int index, String label, boolean selected) {
        int x = colX + index * TAB_W;
        boolean hover = in(mx, my, x, tabsY, TAB_W, TAB_H);
        Identifier texture = selected ? sprite("friends/tab_selected")
            : (hover ? sprite("friends/tab_highlighted") : sprite("friends/tab"));
        graphics.blitSprite(GuiPipeline.TEXTURED, texture, x, tabsY, TAB_W, TAB_H);
        int textY = tabsY + (selected ? 0 : 1) + 5;
        graphics.text(font, label, x + (TAB_W - font.width(label)) / 2, textY, TEXT_WHITE, true);
        if (selected) {
            int underline = Math.min(font.width(label), TAB_W - 4);
            int ux = x + (TAB_W - underline) / 2;
            graphics.fill(ux, tabsY + TAB_H - 2, ux + underline, tabsY + TAB_H - 1, TEXT_WHITE);
        }
        if (!selected) {
            hots.add(new Hot(x, tabsY, TAB_W, TAB_H, () -> switchTab(index)));
        }
    }

    private void switchTab(int next) {
        if (next == tab) return;
        tab = next;
        scrollPx = 0;
        rebuildWidgets();
    }

    // ------------------------------------------------------------------ friends

    private void drawFriendsTab(GuiGraphicsExtractor graphics) {
        // Profile strip: background_light behind the 24 px face, name and presence line.
        graphics.blitSprite(GuiPipeline.TEXTURED, BACKGROUND_LIGHT, colX, contentY, OVERLAY_W, HEADER_H);

        String name = VBVFriends.name().isEmpty() ? "Player" : VBVFriends.name();
        drawFace(graphics, listX, contentY + 4, name, true);
        int textX = listX + 26 + 5;
        int textW = listRight() - 24 - textX;
        graphics.text(font, VBVUi.fit(font, name, textW), textX, contentY + 7, TEXT_WHITE, true);
        String presence = VBVFriends.hidden() ? "Offline" : "Online";
        graphics.text(font, VBVUi.fit(font, presence, textW), textX, contentY + 18,
            VBVFriends.hidden() ? OFFLINE : ONLINE, false);

        graphics.blitSprite(GuiPipeline.TEXTURED, LIST_SEPARATOR_TOP, colX, contentY + HEADER_H, OVERLAY_W, 2);

        // The list area below the add-friend row.
        List<FriendRow> view = friendView();
        boolean search = !typedAdd.trim().isEmpty();

        if (friends.isEmpty()) {
            drawEmptyState(graphics, ILLUSTRATION, "Friends you add will be listed here.");
            return;
        }
        if (view.isEmpty()) {
            drawCenteredMessage(graphics, "No players found.");
            return;
        }

        int footerH = search ? 0 : 20;
        int contentH = view.size() * ROW_H + footerH;
        int viewport = Math.max(0, viewBottom - viewTop);
        int maxScroll = Math.max(0, contentH - viewport);
        scrollPx = Math.max(0, Math.min(maxScroll, scrollPx));

        graphics.enableScissor(colX, viewTop, colX + OVERLAY_W, viewBottom);
        int y = viewTop - scrollPx;
        for (FriendRow row : view) {
            if (y + ROW_H > viewTop && y < viewBottom) {
                boolean whole = y >= viewTop && y + ROW_H <= viewBottom;
                drawFriendRow(graphics, row, y, whole);
            }
            y += ROW_H;
        }
        if (footerH > 0) {
            int linkY = y + 5;
            if (linkY + 10 > viewTop && linkY < viewBottom) {
                drawAccountLinks(graphics, linkY, linkY >= viewTop && linkY + 10 <= viewBottom);
            }
        }
        graphics.disableScissor();
        drawScrollbar(graphics, viewport, contentH, maxScroll);
        drawCallStrip(graphics);
    }

    /** Friend voice call strip below the list: state, members and START / MUTE / LEAVE. */
    private void drawCallStrip(GuiGraphicsExtractor graphics) {
        int stripY = viewBottom;
        graphics.blitSprite(GuiPipeline.TEXTURED, LIST_SEPARATOR_TOP, colX, stripY, OVERLAY_W, 2);
        String phase = VBVVoice.phase();
        boolean inCall = !"idle".equals(phase);
        int y0 = stripY + 2;
        int textY = y0 + 9;
        graphics.fill(listX + 2, textY + 2, listX + 7, textY + 7, inCall ? (VBVVoice.isMuted() ? OFFLINE : ONLINE) : OFFLINE);
        graphics.text(font, "Voice Chat", listX + 11, textY, TEXT_WHITE, true);
        StringBuilder names = new StringBuilder();
        int others = 0;
        for (String raw : VBVVoice.memberRows()) {
            String[] f = raw.split("\t", -1);
            if (f.length < 2 || (f.length > 3 && "you".equals(f[3]))) continue;
            if (others < 3) {
                if (others > 0) names.append(", ");
                names.append(f[1]);
            }
            others++;
        }
        String state;
        if ("live".equals(phase)) {
            state = others == 0 ? "Waiting for others" : "With " + names + (others > 3 ? " +" + (others - 3) : "");
            if (VBVVoice.isMuted()) state += " \u00b7 Muted";
        } else if ("starting".equals(phase)) {
            state = "Connecting...";
        } else if (!VBVVoice.message().isEmpty()) {
            state = VBVVoice.message();
        } else {
            state = "Not in a call";
        }
        int stateX = listX + 11 + font.width("Voice Chat") + 8;
        int buttonsLeft = listRight() - (inCall ? 116 : 60);
        int stateW = Math.max(0, buttonsLeft - stateX - 4);
        graphics.text(font, VBVUi.fit(font, state, stateW), stateX, textY, OFFLINE, false);
        int by = textY - 5;
        if (!inCall) {
            drawCallButton(graphics, listRight() - 58, by, 54, 16, "START", VBVVoice::start);
        } else {
            drawCallButton(graphics, listRight() - 114, by, 54, 16, VBVVoice.isMuted() ? "UNMUTE" : "MUTE",
                VBVVoice::toggleMute);
            drawCallButton(graphics, listRight() - 56, by, 52, 16, "LEAVE", VBVVoice::leave);
        }
    }

    private void drawCallButton(GuiGraphicsExtractor graphics, int x, int y, int w, int h, String label, Runnable action) {
        boolean hover = in(mx, my, x, y, w, h);
        graphics.fill(x, y, x + w, y + h, 0xFF000000);
        graphics.fill(x + 1, y + 1, x + w - 1, y + h - 1, hover ? 0xFF5A5A5A : 0xFF4A4A4A);
        int tw = font.width(label);
        graphics.text(font, label, x + (w - tw) / 2, y + (h - 9) / 2, hover ? TEXT_WHITE : 0xFFE0E0E0, false);
        hots.add(new Hot(x, y, w, h, action));
    }

    private void drawFriendRow(GuiGraphicsExtractor graphics, FriendRow row, int y, boolean whole) {
        boolean over = whole && in(mx, my, listX, y, LIST_W, ROW_H);
        drawFace(graphics, listX, y + 1, row.name(), false);
        int textX = listX + 26 + 5;
        int textW = listRight() - textX - 2;
        graphics.text(font, VBVUi.fit(font, row.name(), textW), textX, y + 5, TEXT_WHITE, true);
        boolean online = row.online() || row.voice() > 0;
        graphics.text(font, VBVUi.fit(font, presenceText(row), textW), textX, y + 16,
            online ? ONLINE : OFFLINE, false);
        if (over) {
            graphics.fill(listX + 1, y + 2, listX + 25, y + 26, PROFILE_FILL);
            graphics.blitSprite(GuiPipeline.TEXTURED, PROFILE.get(true, true), listX + 5, y + 6, 16, 16);
            graphics.outline(listX - 1, y, LIST_W + 1, ROW_H - 1, HOVER_OUTLINE);
        }
        if (whole) {
            hots.add(new Hot(listX, y, LIST_W, ROW_H, () -> openOptions(row)));
        }
    }

    private static String presenceText(FriendRow row) {
        if (row.voice() > 0) return "In a voice chat";
        if (!row.online()) return "Offline";
        if (row.server().isEmpty() || "Singleplayer".equalsIgnoreCase(row.server())) return "Online (World)";
        return "Online (Server)";
    }

    private void openOptions(FriendRow row) {
        VBVNav.open(new VBVFriendsOptionScreen(this, row.id(), row.name(), row.online(), row.server(), row.voice()));
    }

    /** The "Manage online safety" style footer of the official tab, wired to the VBV account. */
    private void drawAccountLinks(GuiGraphicsExtractor graphics, int y, boolean whole) {
        String[] links = {
            VBVFriends.hidden() ? "Appear online" : "Appear offline",
            "Copy key",
            "Sign out"
        };
        Runnable[] actions = {
            () -> VBVFriends.setHidden(!VBVFriends.hidden()),
            VBVFriends::copyKey,
            () -> VBVNav.open(new VBVFriendsConfirmScreen("Sign Out",
                "Sign out of Friends on this browser? Your account key still works if you saved it.",
                "Sign Out", result -> {
                    if (result) VBVFriends.signOut();
                    VBVNav.open(this);
                }))
        };
        String gap = " | ";
        int gapW = font.width(gap);
        int total = gapW * (links.length - 1);
        for (String link : links) total += font.width(link);
        int x = listX + (LIST_W - total) / 2;
        for (int i = 0; i < links.length; i++) {
            String link = links[i];
            int w = font.width(link);
            if (i > 0) {
                graphics.text(font, gap, x, y, OFFLINE, false);
                x += gapW;
            }
            boolean hover = whole && in(mx, my, x, y - 2, w, 12);
            int color = hover ? TEXT_WHITE : OFFLINE;
            graphics.text(font, link, x, y, color, false);
            graphics.fill(x, y + 9, x + w, y + 10, color);
            if (whole) {
                final Runnable action = actions[i];
                hots.add(new Hot(x, y - 2, w, 12, action));
            }
            x += w;
        }
    }

    private void drawScrollbar(GuiGraphicsExtractor graphics, int viewport, int contentH, int maxScroll) {
        if (maxScroll <= 0 || viewport <= 0) return;
        int barX = colX + OVERLAY_W - 2;
        int thumbH = Math.max(14, viewport * viewport / contentH);
        int thumbY = viewTop + (viewport - thumbH) * scrollPx / maxScroll;
        graphics.fill(barX, viewTop, barX + 2, viewBottom, 0x40000000);
        graphics.fill(barX, thumbY, barX + 2, thumbY + thumbH, 0xFF808080);
    }

    // ----------------------------------------------------------------- requests

    private void drawRequestsTab(GuiGraphicsExtractor graphics) {
        if (incoming.isEmpty() && outgoing.isEmpty()) {
            drawCenteredMessage(graphics, "No pending friend requests");
            return;
        }
        int headerH = 16;
        int contentH = (incoming.isEmpty() ? 0 : headerH + incoming.size() * ROW_H)
            + (outgoing.isEmpty() ? 0 : headerH + outgoing.size() * ROW_H);
        int viewport = Math.max(0, viewBottom - viewTop);
        int maxScroll = Math.max(0, contentH - viewport);
        scrollPx = Math.max(0, Math.min(maxScroll, scrollPx));

        graphics.enableScissor(colX, viewTop, colX + OVERLAY_W, viewBottom);
        int y = viewTop - scrollPx;
        if (!incoming.isEmpty()) {
            drawSectionHeader(graphics, "Received", y, headerH);
            y += headerH;
            for (RequestRow row : incoming) {
                if (y + ROW_H > viewTop && y < viewBottom) {
                    drawRequestRow(graphics, row, y, y >= viewTop && y + ROW_H <= viewBottom, true);
                }
                y += ROW_H;
            }
        }
        if (!outgoing.isEmpty()) {
            drawSectionHeader(graphics, "Sent", y, headerH);
            y += headerH;
            for (RequestRow row : outgoing) {
                if (y + ROW_H > viewTop && y < viewBottom) {
                    drawRequestRow(graphics, row, y, y >= viewTop && y + ROW_H <= viewBottom, false);
                }
                y += ROW_H;
            }
        }
        graphics.disableScissor();
        drawScrollbar(graphics, viewport, contentH, maxScroll);
    }

    private void drawSectionHeader(GuiGraphicsExtractor graphics, String label, int y, int headerH) {
        int w = font.width(label);
        int x = listX + (LIST_W - w) / 2;
        int ty = y + (headerH - 9) / 2;
        graphics.text(font, label, x, ty, TEXT_WHITE, true);
        graphics.fill(x, ty + 9, x + w, ty + 10, TEXT_WHITE);
    }

    private void drawRequestRow(GuiGraphicsExtractor graphics, RequestRow row, int y, boolean whole, boolean incomingRow) {
        drawFace(graphics, listX, y + 1, row.name(), false);
        int textX = listX + 26 + 5;
        int textW = listRight() - (incomingRow ? 48 : 24) - textX;
        graphics.text(font, VBVUi.fit(font, row.name(), textW), textX, y + 10, TEXT_WHITE, true);
        int top = y + (ROW_H - 20) / 2;
        if (incomingRow) {
            int rejectX = listRight() - 20;
            int acceptX = rejectX - 24;
            drawRowButton(graphics, acceptX, top, ACCEPT, 18, whole, () -> VBVFriends.accept(row.id()));
            drawRowButton(graphics, rejectX, top, REJECT, 18, whole, () -> VBVFriends.decline(row.id()));
        } else {
            drawRowButton(graphics, listRight() - 20, top, CANCEL, 12, whole, () -> VBVFriends.decline(row.id()));
        }
    }

    /** A 20x20 icon button inside a list row: vanilla button frame with an official friends sprite. */
    private void drawRowButton(GuiGraphicsExtractor graphics, int x, int y, WidgetSprites icon, int iconSize,
                               boolean whole, Runnable action) {
        boolean hover = whole && in(mx, my, x, y, 20, 20);
        Identifier frame = sprite(hover ? "widget/button_highlighted" : "widget/button");
        graphics.blitSprite(GuiPipeline.TEXTURED, frame, x, y, 20, 20);
        graphics.blitSprite(GuiPipeline.TEXTURED, icon.get(true, hover), x + (20 - iconSize) / 2,
            y + (20 - iconSize) / 2, iconSize, iconSize);
        if (whole) {
            hots.add(new Hot(x, y, 20, 20, action));
        }
    }

    // --------------------------------------------------------------- empty state

    private void drawEmptyState(GuiGraphicsExtractor graphics, Identifier illustration, String message) {
        int areaTop = viewTop;
        int areaBottom = viewBottom;
        int boxH = 48 + 8 + 9;
        int top = areaTop + Math.max(0, (areaBottom - areaTop - boxH) / 2);
        graphics.blitSprite(GuiPipeline.TEXTURED, illustration, colX + (OVERLAY_W - 128) / 2, top, 128, 48);
        String shown = VBVUi.fit(font, message, LIST_W);
        graphics.text(font, shown, listX + (LIST_W - font.width(shown)) / 2, top + 56, OFFLINE, false);
    }

    private void drawCenteredMessage(GuiGraphicsExtractor graphics, String message) {
        String shown = VBVUi.fit(font, message, LIST_W);
        int y = viewTop + Math.max(0, (viewBottom - viewTop - 9) / 2);
        graphics.text(font, shown, listX + (LIST_W - font.width(shown)) / 2, y, OFFLINE, false);
    }

    // --------------------------------------------------------------- signed out

    private void drawSignedOut(GuiGraphicsExtractor graphics) {
        String intro = "One account for your friends list and voice chat.";
        String shownIntro = VBVUi.fit(font, intro, LIST_W);
        graphics.text(font, shownIntro, listX + (LIST_W - font.width(shownIntro)) / 2, contentY, OFFLINE, false);
        graphics.text(font, "Friends name", listX, contentY + 16, TEXT_WHITE, true);
        graphics.text(font, "Account key", listX, contentY + 53, TEXT_WHITE, true);
        String status = VBVFriends.status();
        if (!status.isEmpty()) {
            List<String> lines = wrap(status, LIST_W);
            int y = contentY + 138;
            for (int i = 0; i < lines.size() && i < 2; i++) {
                String line = lines.get(i);
                graphics.text(font, line, listX + (LIST_W - font.width(line)) / 2, y, OFFLINE, false);
                y += 10;
            }
        }
        if (apiBox != null) {
            graphics.text(font, "Service address", listX, contentBottom - 61, OFFLINE, false);
        }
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

    // ------------------------------------------------------------- small drawing

    private static boolean in(int px, int py, int x, int y, int w, int h) {
        return px >= x && px < x + w && py >= y && py < y + h;
    }

    /**
     * Draws the 24 px player face with its 1 px black frame at (x, y) (the 26x26 official
     * {@code PlayerFaceWidget(24, 1)}). Your own face is your Eagler skin; friends have no skin
     * service on the web client, so they get a small default face tinted from their name.
     */
    private void drawFace(GuiGraphicsExtractor graphics, int x, int y, String name, boolean self) {
        graphics.fill(x, y, x + 26, y + 26, 0xFF000000);
        int fx = x + 1;
        int fy = y + 1;
        Identifier skin = null;
        if (self) {
            EaglerProfile.readIfNeeded();
            skin = EaglerProfile.getActiveSkinResourceLocation();
        }
        if (skin != null) {
            graphics.blit(GuiPipeline.TEXTURED, skin, fx, fy, 8, 8, 24, 24, 8, 8, 64, 64);
            graphics.blit(GuiPipeline.TEXTURED, skin, fx, fy, 40, 8, 24, 24, 8, 8, 64, 64);
            return;
        }
        int hash = name == null ? 0 : Math.abs(name.hashCode());
        int[] skins = {0xFFC69C6D, 0xFFD8A47F, 0xFFB07A4E, 0xFFE0B58A, 0xFF9C6B45, 0xFFCFA37A};
        int[] hairs = {0xFF3B2A1A, 0xFF5A3A1E, 0xFF2A2A2A, 0xFF6B4A2B, 0xFF8A5A2B, 0xFF1E1E1E};
        int skinColor = skins[hash % skins.length];
        int hairColor = hairs[(hash / 7) % hairs.length];
        graphics.fill(fx, fy, fx + 24, fy + 24, skinColor);
        graphics.fill(fx, fy, fx + 24, fy + 8, hairColor);
        graphics.fill(fx, fy, fx + 3, fy + 13, hairColor);
        graphics.fill(fx + 21, fy, fx + 24, fy + 13, hairColor);
        int eye = 0xFF2B2B2B;
        graphics.fill(fx + 6, fy + 11, fx + 9, fy + 14, 0xFFFFFFFF);
        graphics.fill(fx + 15, fy + 11, fx + 18, fy + 14, 0xFFFFFFFF);
        graphics.fill(fx + 7, fy + 12, fx + 9, fy + 14, eye);
        graphics.fill(fx + 16, fy + 12, fx + 18, fy + 14, eye);
        graphics.fill(fx + 10, fy + 18, fx + 14, fy + 19, 0xFF8A5A45);
    }

    // -------------------------------------------------------------------- input

    private void submitAdd() {
        String name = addBox == null ? "" : addBox.getValue().trim();
        if (name.isEmpty()) {
            return;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        String me = VBVFriends.name();
        if (!me.isEmpty() && me.equalsIgnoreCase(name)) {
            toastStatus("You cannot send a friend request to yourself.");
            return;
        }
        for (FriendRow f : friends) {
            if (f.name().equalsIgnoreCase(name)) {
                toastStatus(name + " is already on your Friends List.");
                return;
            }
        }
        for (RequestRow r : outgoing) {
            if (r.name().equalsIgnoreCase(name)) {
                toastStatus("You've already sent a friend request to " + name + ".");
                return;
            }
        }
        for (RequestRow r : incoming) {
            if (r.name().equalsIgnoreCase(name)) {
                toastStatus(name + " has already sent you a friend request.");
                return;
            }
        }
        VBVFriends.request(name);
        typedAdd = "";
        if (addBox != null) {
            addBox.setValue("");
        }
        if (sendButton != null) {
            sendButton.active = false;
        }
        scrollPx = 0;
    }

    /** Shows a one-line notice in the status line under the list. */
    private void toastStatus(String text) {
        localNotice = text;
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

    private void saveApi() {
        typedApi = apiBox == null ? "" : apiBox.getValue().trim();
        VBVFriends.setApi(typedApi);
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
                saveApi();
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        // 26.4.1 numbers mouse buttons like SDL: 1 is the left button (event.isLeftMouse()).
        if (event.isLeftMouse()) {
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
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        // Like the official overlay: a click outside the panel (with its 8 px border) closes it.
        if (event.isLeftMouse() && !in((int) event.x(), (int) event.y(),
            colX - 8, contentY - 8, OVERLAY_W + 16, colH + 16)) {
            onClose();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        boolean overList = mouseX >= colX && mouseX < colX + OVERLAY_W
            && mouseY >= viewTop && mouseY < viewBottom;
        if (signedIn && overList && scrollY != 0.0) {
            scrollPx -= (int) Math.round(scrollY * 29.0);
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

package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.lax1dude.eaglercraft.v1_8.profile.EaglerProfile;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

/**
 * Voice chat screen for servers that run the Eaglercraft Ranked Voice (ERV) plugin. Opened from the
 * Voice chat menu keybind (J by default, rebindable in Options &gt; Modded Settings &gt; Keybinds). The
 * pause menu has no Voice button.
 *
 * <p>The screen follows the layout of Simple Voice Chat (de.maxhenkel.voicechat) by Max Henkel:
 * light grey container-style panels with a dark title, 20x20 icon buttons at the bottom, the
 * Voice Chat panel (Settings / Group), Voice Chat Settings with full-width button rows, Create
 * Group with the Group Type cycle button, Enter Group Password, and the Join or Create Group /
 * Group Management list panels with 36 px entries and a dark inset list. All drawing code and icons
 * here are this project's own; no Simple Voice Chat code or textures are used. The data comes from
 * {@link VBVErvVoice}.</p>
 */
public final class VBVErvVoiceScreen extends Screen {
    /** Simple Voice Chat's dark title colour on the light grey panels. */
    private static final int FONT_COLOR = -12566464;
    private static final int TEXT_WHITE = 0xFFFFFFFF;
    private static final int TEXT_GRAY = 0xFFA0A0A0;
    private static final int TEXT_DARK_RED = 0xFFA01010;
    private static final int TEXT_DARK = 0xFF404040;
    private static final int LIST_BG = 0xFF4A4A4A;
    private static final int LIST_BG_SELECTED = 0xFF5A5A5A;
    private static final int INSET_BG = 0xFF373737;
    private static final int INSET_BORDER = 0xFF1E1E1E;

    private enum Mode { HOME, SETTINGS, JOIN_CREATE, CREATE, PASSWORD, GROUP }

    private enum GroupChoice {
        NORMAL("Normal", "Players who are not in your group can't hear you, but you can hear them."),
        OPEN("Open", "Players who are not in your group can hear you, and you can hear them too."),
        ISOLATED("Isolated", "Players who are not in your group can't hear you, and you can't hear them either.");

        final String label;
        final String description;
        final String key;

        GroupChoice(String label, String description) {
            this.label = label;
            this.description = description;
            this.key = name().toLowerCase(Locale.ROOT);
        }
    }

    /** Our own 16x16 pixel icons, drawn with rectangles (no Simple Voice Chat artwork is used). */
    private enum Glyph { MIC, MIC_MUTED, SPEAKER, SPEAKER_OFF, VOLUMES, HIDE, LOCK, LEAVE }

    private record GroupRow(String id, String name, String type, boolean hasPassword, boolean in, String members) {}

    private record PeerRow(String name, int level, boolean speaking) {}

    private record Hot(int x, int y, int w, int h, Runnable action) {}

    private static final int ICON_DARK = 0xFF2B2B2B;
    private static final int ICON_WHITE = 0xFFFFFFFF;
    private static final int ICON_RED = 0xFFD32F2F;

    private static final String[] MIC_BITMAP = {
        ".....######.....",
        "....#WWWWWW#....",
        "....#WWWWWW#....",
        "....#WWWWWW#....",
        "....#WWWWWW#....",
        "....#WWWWWW#....",
        "....#WWWWWW#....",
        "....#WWWWWW#....",
        "....#WWWWWW#....",
        "..###WWWWWW###..",
        ".#WWW##WW##WWW#.",
        ".#WWW##WW##WWW#.",
        "..####W##W####..",
        "......#WW#......",
        "......#WW#......",
        "....########...."
    };

    private static final String[] SPEAKER_BITMAP = {
        "................",
        "......##........",
        ".....##W#.......",
        "....#WWWW#...#..",
        "...#WWWWW#..#W#.",
        "##.#WWWWW#.#W#W#",
        "#WW##WWWW#.#W#W#",
        "#WWW#WWWW#.#W#W#",
        "#WWW#WWWW#.#W#W#",
        "#WWW#WWWW#.#W#W#",
        "##.#WWWWW#.#W#W#",
        "...#WWWWW#..#W#.",
        "....#WWWW#...#..",
        ".....##W#.......",
        "......##........",
        "................"
    };

    private static final String[] LOCK_BITMAP = {
        "................",
        ".....######.....",
        "....#WWWWWW#....",
        "....#W####W#....",
        "....#W#..#W#....",
        "....#W#..#W#....",
        "...##########...",
        "...#WWWWWWWW#...",
        "...#WWW##WWW#...",
        "...#WWW##WWW#...",
        "...#WWWWWWWW#...",
        "...#WWWWWWWW#...",
        "...#WWWWWWWW#...",
        "...##########...",
        "................",
        "................"
    };

    private static final String[] LEAVE_BITMAP = {
        "................",
        "..######........",
        "..#WWWW#........",
        "..#WWWW#.....#..",
        "..#WWWW#....##..",
        "..#WWWW#...#WW#.",
        "..#WWWW#..#WWW#.",
        "..#WWWW#.#WWWWW#",
        "..#WWWW#.#WWWWW#",
        "..#WWWW#..#WWW#.",
        "..#WWWW#...#WW#.",
        "..#WWWW#....##..",
        "..#WWWW#.....#..",
        "..######........",
        "................",
        "................"
    };

    private static final class IconButton extends AbstractButton {
        private Glyph glyph;
        private final Runnable action;

        private IconButton(int x, int y, Glyph glyph, String tooltip, Runnable action) {
            super(x, y, 20, 20, Component.literal(tooltip));
            this.glyph = glyph;
            this.action = action;
            setTooltip(Tooltip.create(Component.literal(tooltip)));
        }

        private void setGlyph(Glyph glyph) {
            this.glyph = glyph;
        }

        private void setTip(String tooltip) {
            setTooltip(Tooltip.create(Component.literal(tooltip)));
        }

        @Override
        public void onPress(InputWithModifiers input) {
            action.run();
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics) {
            extractDefaultSprite(graphics);
            drawGlyph(graphics, glyph, getX() + 2, getY() + 2);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }

    private final Screen parent;
    private final List<GroupRow> groups = new ArrayList<>();
    private final List<PeerRow> peers = new ArrayList<>();
    private final List<Hot> hots = new ArrayList<>();

    private Mode mode = Mode.HOME;
    private int groupType = 0;
    private String typedName = "";
    private String typedPass = "";
    private String typedGroupPass = "";
    private String passwordGroupId = "";
    private String passwordGroupName = "";
    private int joinScrollPx;
    private int groupScrollPx;
    private int mx;
    private int my;
    private int cachedVersion = -1;

    // Panel geometry for the current mode and GUI size.
    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int units;

    // Widgets.
    private IconButton micIcon;
    private IconButton speakerIcon;
    private IconButton volumesIcon;
    private IconButton hideIcon;
    private IconButton groupLeaveButton;
    private Button settingsButton;
    private Button groupButton;
    private Button micToggleButton;
    private Button micAccessButton;
    private Button autoJoinButton;
    private Button joinButton;
    private Button leaveButton;
    private Button backButton;
    private Button createButton;
    private Button joinGroupButton;
    private EditBox nameBox;
    private EditBox passBox;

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
        fillPeers();
        if (mode == Mode.GROUP && VBVErvVoice.inGroup().isEmpty()) {
            mode = Mode.JOIN_CREATE;
        }
        layout();
        buildWidgets();
    }

    // ------------------------------------------------------------------- layout / data

    private void layout() {
        switch (mode) {
            case HOME -> {
                panelW = 195;
                panelH = 76;
                panelX = (width - panelW) / 2;
                panelY = (height - panelH) / 2;
            }
            case SETTINGS -> {
                panelW = 248;
                panelH = 219;
                panelX = (width - panelW) / 2;
                panelY = (height - panelH) / 2;
            }
            case CREATE -> {
                panelW = 195;
                panelH = 124;
                panelX = (width - panelW) / 2;
                panelY = (height - panelH) / 2;
            }
            case PASSWORD -> {
                panelW = 195;
                panelH = 74;
                panelX = (width - panelW) / 2;
                panelY = (height - panelH) / 2;
            }
            case JOIN_CREATE, GROUP -> {
                panelW = 236;
                panelX = (width - panelW) / 2;
                panelY = 32;
                int minUnits = Mth.ceil((float) (36 + 4) / 18F);
                units = Math.max(minUnits, (height - 16 - 32 - panelY * 2) / 18);
                panelH = 16 + units * 18 + 32;
            }
        }
    }

    private int listLeft() {
        return panelX + 8;
    }

    private int listTop() {
        return panelY + 16;
    }

    private int listHeight() {
        return units * 18;
    }

    private void fillGroups() {
        groups.clear();
        for (String raw : VBVErvVoice.groupRows()) {
            String[] f = raw.split("\\t", -1);
            if (f.length < 7) continue;
            groups.add(new GroupRow(f[0], f[1], f[2], "1".equals(f[3]), "1".equals(f[4]), f[6]));
        }
    }

    private void fillPeers() {
        peers.clear();
        for (String raw : VBVErvVoice.peerRows()) {
            String[] f = raw.split("\\t", -1);
            if (f.length < 3) continue;
            int level = 0;
            try {
                level = Integer.parseInt(f[1]);
            } catch (NumberFormatException ignored) {}
            peers.add(new PeerRow(f[0], Math.max(0, Math.min(100, level)), "1".equals(f[2])));
        }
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

    private String groupTitle(GroupRow g) {
        String name = g == null ? "Group Management" : g.name();
        if (g == null || "normal".equals(g.type())) {
            return name;
        }
        return name + " (" + typeLabel(g.type()) + ")";
    }

    // -------------------------------------------------------------------- widgets

    private void buildWidgets() {
        micIcon = null;
        speakerIcon = null;
        volumesIcon = null;
        hideIcon = null;
        groupLeaveButton = null;
        settingsButton = null;
        groupButton = null;
        micToggleButton = null;
        micAccessButton = null;
        autoJoinButton = null;
        joinButton = null;
        leaveButton = null;
        backButton = null;
        createButton = null;
        joinGroupButton = null;
        nameBox = null;
        passBox = null;

        switch (mode) {
            case HOME -> {
                int ix = panelX + 6;
                int iy = panelY + panelH - 6 - 20;
                micIcon = new IconButton(ix, iy, Glyph.MIC, "Mute microphone", VBVErvVoice::toggleMute);
                addRenderableWidget(micIcon);
                speakerIcon = new IconButton(ix + 22, iy, Glyph.SPEAKER, "Join voice chat", () -> {
                    if (VBVErvVoice.isLive() || "connecting".equals(VBVErvVoice.phase())) {
                        VBVErvVoice.leave();
                    } else {
                        VBVErvVoice.join();
                    }
                });
                addRenderableWidget(speakerIcon);
                volumesIcon = new IconButton(ix + 44, iy, Glyph.VOLUMES, "Voice Chat Settings",
                    () -> setMode(Mode.SETTINGS));
                addRenderableWidget(volumesIcon);
                hideIcon = new IconButton(panelX + panelW - 6 - 20, iy, Glyph.HIDE, "Close", this::onClose);
                addRenderableWidget(hideIcon);

                settingsButton = Button.builder(Component.literal("Settings"), b -> setMode(Mode.SETTINGS))
                    .bounds(panelX + 6, panelY + 21, 75, 20).build();
                addRenderableWidget(settingsButton);
                groupButton = Button.builder(Component.literal("Group"), b -> {
                    if (!VBVErvVoice.inGroup().isEmpty()) {
                        setMode(Mode.GROUP);
                    } else {
                        setMode(Mode.JOIN_CREATE);
                    }
                }).bounds(panelX + panelW - 6 - 75 + 1, panelY + 21, 75, 20).build();
                addRenderableWidget(groupButton);
            }
            case SETTINGS -> {
                int x = panelX + 10;
                int y = panelY + 20;
                int w = panelW - 20;
                micToggleButton = Button.builder(Component.literal("Microphone"), b -> VBVErvVoice.toggleMute())
                    .bounds(x, y, w, 20).build();
                addRenderableWidget(micToggleButton);
                micAccessButton = Button.builder(Component.literal("Microphone Access"), b -> VBVErvVoice.retryMic())
                    .bounds(x, y + 21, w, 20).build();
                addRenderableWidget(micAccessButton);
                autoJoinButton = Button.builder(Component.literal("Automatic Join"), b -> VBVErvVoice.toggleAutoJoin())
                    .bounds(x, y + 42, w, 20).build();
                addRenderableWidget(autoJoinButton);
                joinButton = Button.builder(Component.literal("Join Voice Chat"), b -> VBVErvVoice.join())
                    .bounds(x, y + 63, (w / 2) - 1, 20).build();
                addRenderableWidget(joinButton);
                leaveButton = Button.builder(Component.literal("Leave Voice Chat"), b -> VBVErvVoice.leave())
                    .bounds(panelX + panelW / 2 + 1, y + 63, (w / 2) - 1, 20).build();
                addRenderableWidget(leaveButton);
                backButton = Button.builder(Component.literal("Back"), b -> setMode(Mode.HOME))
                    .bounds(x, y + 84, w, 20).build();
                addRenderableWidget(backButton);
            }
            case CREATE -> {
                nameBox = new EditBox(font, panelX + 7, panelY + 30, panelW - 14, 14, Component.literal("Group Name"));
                nameBox.setMaxLength(24);
                nameBox.setValue(typedName);
                nameBox.setResponder(value -> typedName = value);
                addRenderableWidget(nameBox);

                passBox = new EditBox(font, panelX + 7, panelY + 56, panelW - 14, 14,
                    Component.literal("Password (Optional)"));
                passBox.setMaxLength(24);
                passBox.setValue(typedPass);
                passBox.setResponder(value -> typedPass = value);
                addRenderableWidget(passBox);

                addRenderableWidget(CycleButton.builder((GroupChoice choice) -> Component.literal(choice.label),
                        GroupChoice.values()[groupType])
                    .withValues(GroupChoice.values())
                    .withTooltip(choice -> Tooltip.create(Component.literal(choice.description)))
                    .create(panelX + 6, panelY + 74, panelW - 12, 20, Component.literal("Group Type"),
                        (button, choice) -> groupType = choice.ordinal()));

                createButton = Button.builder(Component.literal("Create"), b -> createGroup())
                    .bounds(panelX + 6, panelY + panelH - 27, panelW - 12, 20).build();
                addRenderableWidget(createButton);
            }
            case PASSWORD -> {
                passBox = new EditBox(font, panelX + 7, panelY + 30, panelW - 14, 14, Component.literal("Password"));
                passBox.setMaxLength(24);
                passBox.setValue(typedGroupPass);
                passBox.setResponder(value -> typedGroupPass = value);
                addRenderableWidget(passBox);

                joinGroupButton = Button.builder(Component.literal("Join Group"), b -> enterPasswordAndJoin())
                    .bounds(panelX + 7, panelY + panelH - 27, panelW - 14, 20).build();
                addRenderableWidget(joinGroupButton);
            }
            case JOIN_CREATE -> {
                createButton = Button.builder(Component.literal("Create Group"), b -> setMode(Mode.CREATE))
                    .bounds(panelX + 7, panelY + panelH - 27, panelW - 14, 20).build();
                addRenderableWidget(createButton);
            }
            case GROUP -> {
                int by = panelY + panelH - 27;
                micIcon = new IconButton(panelX + 7, by, Glyph.MIC, "Mute microphone", VBVErvVoice::toggleMute);
                addRenderableWidget(micIcon);
                groupLeaveButton = new IconButton(panelX + panelW - 7 - 20, by, Glyph.LEAVE, "Press to leave the group.",
                    VBVErvVoice::groupLeave);
                addRenderableWidget(groupLeaveButton);
            }
        }
    }

    private void setMode(Mode next) {
        if (mode == next) return;
        mode = next;
        joinScrollPx = 0;
        groupScrollPx = 0;
        rebuildWidgets();
    }

    // -------------------------------------------------------------------- actions

    private void createGroup() {
        if (nameBox == null) return;
        String name = nameBox.getValue().strip();
        if (name.isEmpty()) return;
        String pass = passBox == null ? "" : passBox.getValue();
        VBVErvVoice.groupNew(name, pass.isEmpty() ? "" : pass, GroupChoice.values()[groupType].key);
        typedName = "";
        typedPass = "";
        setMode(Mode.HOME);
    }

    private void enterPasswordAndJoin() {
        VBVErvVoice.groupJoin(passwordGroupId, typedGroupPass);
        typedGroupPass = "";
        passwordGroupId = "";
        setMode(Mode.HOME);
    }

    private void joinGroup(GroupRow group) {
        if (group.hasPassword()) {
            passwordGroupId = group.id();
            passwordGroupName = group.name();
            typedGroupPass = "";
            setMode(Mode.PASSWORD);
        } else {
            VBVErvVoice.groupJoin(group.id(), "");
            setMode(Mode.HOME);
        }
    }

    private void back() {
        switch (mode) {
            case SETTINGS, JOIN_CREATE, GROUP -> setMode(Mode.HOME);
            case CREATE, PASSWORD -> setMode(Mode.JOIN_CREATE);
            default -> onClose();
        }
    }

    // --------------------------------------------------------------------- render

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        mx = graphics.mouseX();
        my = graphics.mouseY();
        hots.clear();
        fillGroups();
        fillPeers();
        updateWidgets();

        drawPanel(graphics, panelX, panelY, panelW, panelH);
        switch (mode) {
            case HOME -> drawHome(graphics);
            case SETTINGS -> drawSettings(graphics);
            case JOIN_CREATE -> drawJoinCreate(graphics);
            case CREATE -> drawCreate(graphics);
            case PASSWORD -> drawPassword(graphics);
            case GROUP -> drawGroup(graphics);
        }

        super.extractRenderState(graphics);
    }

    private void updateWidgets() {
        boolean live = VBVErvVoice.isLive();
        boolean connecting = "connecting".equals(VBVErvVoice.phase());
        boolean muted = VBVErvVoice.isMuted();
        String mic = VBVErvVoice.mic();
        if (mode == Mode.HOME) {
            if (micIcon != null) {
                micIcon.active = live;
                micIcon.setGlyph(muted ? Glyph.MIC_MUTED : Glyph.MIC);
                micIcon.setTip(muted ? "Press to unmute your microphone." : "Press to mute your microphone.");
            }
            if (speakerIcon != null) {
                boolean inVoice = live || connecting;
                speakerIcon.setGlyph(inVoice ? Glyph.SPEAKER_OFF : Glyph.SPEAKER);
                speakerIcon.setTip(inVoice ? "Press to leave voice chat." : "Press to join voice chat.");
                speakerIcon.active = inVoice || (!connecting && VBVErvVoice.available());
            }
            if (groupButton != null) {
                groupButton.active = live && VBVErvVoice.groupsOn();
            }
        } else if (mode == Mode.SETTINGS) {
            if (micToggleButton != null) {
                micToggleButton.setMessage(Component.literal("Microphone: " + (muted ? "Muted" : (live ? "On" : "Off"))));
                micToggleButton.active = live;
            }
            if (micAccessButton != null) {
                micAccessButton.setMessage(Component.literal("Microphone Access: " + micLabel(mic)));
                micAccessButton.active = live && !"on".equals(mic) && !"starting".equals(mic);
            }
            if (autoJoinButton != null) {
                autoJoinButton.setMessage(Component.literal("Automatic Join: " + (VBVErvVoice.autoJoin() ? "ON" : "OFF")));
            }
            if (joinButton != null) {
                joinButton.active = !live && !connecting && VBVErvVoice.available();
            }
            if (leaveButton != null) {
                leaveButton.active = live || connecting;
            }
        } else if (mode == Mode.CREATE) {
            if (createButton != null) {
                createButton.active = nameBox != null && !nameBox.getValue().isBlank();
            }
        } else if (mode == Mode.PASSWORD) {
            if (joinGroupButton != null) {
                joinGroupButton.active = passBox != null && !passBox.getValue().isEmpty();
            }
        } else if (mode == Mode.GROUP) {
            if (micIcon != null) {
                micIcon.active = live;
                micIcon.setGlyph(muted ? Glyph.MIC_MUTED : Glyph.MIC);
                micIcon.setTip(muted ? "Press to unmute your microphone." : "Press to mute your microphone.");
            }
        }
    }

    private static String micLabel(String mic) {
        return switch (mic) {
            case "on" -> "On";
            case "starting" -> "Starting...";
            case "error" -> "Error";
            case "blocked" -> "Blocked";
            case "listen" -> "Listen only";
            case "off" -> "Off";
            default -> mic;
        };
    }

    private int fontColor() {
        // Simple Voice Chat only uses white titles on its settings screen outside a world.
        if (mode == Mode.SETTINGS && (minecraft == null || minecraft.level == null)) {
            return TEXT_WHITE;
        }
        return FONT_COLOR;
    }

    private void drawHome(GuiGraphicsExtractor graphics) {
        String title = "Voice Chat";
        graphics.text(font, title, panelX + (panelW - font.width(title)) / 2, panelY + 7, fontColor(), false);

        boolean live = VBVErvVoice.isLive();
        boolean connecting = "connecting".equals(VBVErvVoice.phase());
        String status = live ? (VBVErvVoice.isMuted() ? "Muted" : "Voice connected")
            : (connecting ? "Connecting..." : "Not connected");
        int color = live ? (VBVErvVoice.isMuted() ? TEXT_DARK_RED : TEXT_DARK) : TEXT_DARK;
        int statusLeft = panelX + 74;
        int statusRight = panelX + panelW - 6 - 20 - 4;
        String shown = VBVUi.fit(font, status, statusRight - statusLeft);
        graphics.text(font, shown, statusLeft + (statusRight - statusLeft - font.width(shown)) / 2,
            panelY + panelH - 6 - 20 + 6, color, false);
    }

    private void drawSettings(GuiGraphicsExtractor graphics) {
        String title = "Voice Chat Settings";
        graphics.text(font, title, panelX + (panelW - font.width(title)) / 2, panelY + 7, fontColor(), false);

        int x = panelX + 10;
        int y = panelY + 20 + 84 + 20 + 8;
        int w = panelW - 20;
        List<String> lines = new ArrayList<>();
        String notice = VBVErvVoice.notice();
        String micMessage = VBVErvVoice.micMessage();
        if (!micMessage.isEmpty()) lines.add(micMessage);
        else if (!notice.isEmpty()) lines.add(notice);
        String groupMessage = VBVErvVoice.groupMessage();
        if (!groupMessage.isEmpty()) lines.add(groupMessage);
        lines.add("Microphone: " + microphoneHelp());
        int lineY = y;
        for (String line : lines) {
            if (lineY + 9 > panelY + panelH - 6) break;
            boolean error = line.equals(micMessage) || line.equals(notice);
            graphics.text(font, VBVUi.fit(font, line, w), x, lineY, error ? TEXT_DARK_RED : TEXT_DARK, false);
            lineY += 11;
        }
    }

    private String microphoneHelp() {
        if (!VBVErvVoice.isLive()) {
            return "Join voice chat on an ERV server to talk.";
        }
        return switch (VBVErvVoice.mic()) {
            case "on" -> "Voice activates automatically when you speak.";
            case "starting" -> "Asking the browser for microphone permission...";
            case "error", "blocked" -> "Microphone unavailable. Press Microphone Access to retry.";
            default -> "Microphone is off. Press Microphone Access to retry.";
        };
    }

    private void drawCreate(GuiGraphicsExtractor graphics) {
        String title = "Create Group";
        graphics.text(font, title, panelX + (panelW - font.width(title)) / 2, panelY + 7, fontColor(), false);
        graphics.text(font, "Group Name", panelX + 8, panelY + 7 + font.lineHeight + 5, fontColor(), false);
        graphics.text(font, "Password (Optional)", panelX + 8,
            panelY + 7 + (font.lineHeight + 5) * 2 + 10 + 2, fontColor(), false);
    }

    private void drawPassword(GuiGraphicsExtractor graphics) {
        String title = "Enter Group Password";
        graphics.text(font, title, panelX + (panelW - font.width(title)) / 2, panelY + 7, fontColor(), false);
        graphics.text(font, "Password", panelX + 8, panelY + 7 + font.lineHeight + 5, fontColor(), false);
        if (!passwordGroupName.isEmpty()) {
            String sub = VBVUi.fit(font, "Group: " + passwordGroupName, panelW - 16);
            graphics.text(font, sub, panelX + (panelW - font.width(sub)) / 2, panelY + panelH - 27 - 11,
                TEXT_DARK, false);
        }
    }

    // ------------------------------------------------------------ join / create group

    private void drawJoinCreate(GuiGraphicsExtractor graphics) {
        String title = "Join or Create Group";
        graphics.text(font, title, panelX + (panelW - font.width(title)) / 2, panelY + 5, fontColor(), false);
        drawInset(graphics, listLeft(), listTop(), panelW - 16, listHeight());
        if (groups.isEmpty()) {
            String empty = "No existing groups";
            graphics.text(font, empty, panelX + (panelW - font.width(empty)) / 2,
                listTop() + listHeight() / 2 - font.lineHeight / 2, TEXT_WHITE, false);
            return;
        }
        graphics.enableScissor(listLeft(), listTop(), listLeft() + panelW - 16, listTop() + listHeight());
        int contentH = groups.size() * 36;
        int maxScroll = Math.max(0, contentH - listHeight());
        joinScrollPx = Math.max(0, Math.min(maxScroll, joinScrollPx));
        int y = listTop() - joinScrollPx;
        for (GroupRow group : groups) {
            if (y + 36 > listTop() && y < listTop() + listHeight()) {
                boolean whole = y >= listTop() && y + 36 <= listTop() + listHeight();
                drawGroupEntry(graphics, group, y, whole);
            }
            y += 36;
        }
        graphics.disableScissor();
    }

    private void drawGroupEntry(GuiGraphicsExtractor graphics, GroupRow group, int y, boolean whole) {
        int left = listLeft();
        int width = panelW - 16;
        boolean hover = whole && in(mx, my, left, y + 1, width, 34);
        graphics.fill(left + 1, y + 1, left + width - 1, y + 35, hover ? LIST_BG_SELECTED : LIST_BG);

        int textX = left + 4;
        if (group.hasPassword()) {
            drawGlyph(graphics, Glyph.LOCK, left + 4, y + 10);
            textX += 20;
        }
        int textW = left + width - 8 - 4 - textX;
        String label = VBVUi.fit(font, group.name(), Math.max(20, textW - 40));
        graphics.text(font, label, textX, y + 18 - font.lineHeight / 2, TEXT_WHITE, false);

        // Member heads on the right: two rows of small default faces, like the SVC group list.
        String[] members = group.members().isEmpty() ? new String[0] : group.members().split(", ");
        int shown = Math.min(members.length, 6);
        int headsW = shown == 0 ? 0 : (shown + 1) / 2 * 13;
        int headX = left + width - 4 - headsW;
        for (int i = 0; i < shown; i++) {
            int col = i / 2;
            int row = i % 2;
            drawSmallHead(graphics, headX + col * 13, y + 18 - 13 + row * 13, members[i]);
        }
        if (hover) {
            List<FormattedCharSequence> tooltip = new ArrayList<>();
            tooltip.add(Component.literal(groupTitle(group)).getVisualOrderText());
            if (members.length == 0) {
                tooltip.add(Component.literal("Empty group").withStyle(ChatFormatting.GRAY).getVisualOrderText());
            } else {
                tooltip.add(Component.literal("Group members:").withStyle(ChatFormatting.GRAY).getVisualOrderText());
                for (int i = 0; i < members.length && i < 10; i++) {
                    tooltip.add(Component.literal("  " + members[i]).withStyle(ChatFormatting.GRAY).getVisualOrderText());
                }
                if (members.length > 10) {
                    tooltip.add(Component.literal("and " + (members.length - 10) + " more...")
                        .withStyle(ChatFormatting.GRAY).getVisualOrderText());
                }
            }
            graphics.setTooltipForNextFrame(font, tooltip, mx, my);
        }
        if (whole) {
            hots.add(new Hot(left + 1, y + 1, width - 2, 34, () -> joinGroup(group)));
        }
    }

    private void drawGroup(GuiGraphicsExtractor graphics) {
        GroupRow group = findGroup(VBVErvVoice.inGroup());
        String title = groupTitle(group);
        graphics.text(font, VBVUi.fit(font, title, panelW - 12), panelX + (panelW - font.width(VBVUi.fit(font, title, panelW - 12))) / 2,
            panelY + 5, fontColor(), false);
        drawInset(graphics, listLeft(), listTop(), panelW - 16, listHeight());

        // Members: yourself first, then the voices ERV hears around you.
        String self = VBVErvVoice.selfName();
        List<PeerRow> rows = new ArrayList<>();
        rows.add(new PeerRow(self.isEmpty() ? "You" : self, Math.max(0, Math.min(100, VBVErvVoice.localLevel())), false));
        rows.addAll(peers);
        int contentH = rows.size() * 36;
        int maxScroll = Math.max(0, contentH - listHeight());
        groupScrollPx = Math.max(0, Math.min(maxScroll, groupScrollPx));

        graphics.enableScissor(listLeft(), listTop(), listLeft() + panelW - 16, listTop() + listHeight());
        int y = listTop() - groupScrollPx;
        for (int i = 0; i < rows.size(); i++) {
            if (y + 36 > listTop() && y < listTop() + listHeight()) {
                boolean whole = y >= listTop() && y + 36 <= listTop() + listHeight();
                drawMemberEntry(graphics, rows.get(i), i == 0, y, whole);
            }
            y += 36;
        }
        graphics.disableScissor();
    }

    private void drawMemberEntry(GuiGraphicsExtractor graphics, PeerRow row, boolean self, int y, boolean whole) {
        int left = listLeft();
        int width = panelW - 16;
        boolean hover = whole && !self && in(mx, my, left, y + 1, width, 34);
        graphics.fill(left + 1, y + 1, left + width - 1, y + 35, hover ? LIST_BG_SELECTED : LIST_BG);

        int headX = left + 4;
        int headY = y + 4;
        boolean speaking = self ? !VBVErvVoice.isMuted() && row.level() >= 4 && VBVErvVoice.isLive() : row.speaking();
        if (speaking) {
            graphics.fill(headX - 2, headY - 2, headX + 30, headY + 30, 0xFFE8E8E8);
        }
        drawHead(graphics, headX, headY, 28, self ? VBVErvVoice.selfName() : row.name(), self);
        String label = row.name() + (self ? " (You)" : "");
        graphics.text(font, VBVUi.fit(font, label, width - 46), left + 4 + 28 + 4, y + 18 - font.lineHeight / 2,
            TEXT_WHITE, false);
        if (hover) {
            // Speaking indicator in place of the volume slider: this client has no per-player volume.
            graphics.fill(left + width - 44, y + 12, left + width - 8, y + 24, 0xFF2E2E2E);
            graphics.text(font, VBVUi.fit(font, row.speaking() ? "Speaking" : "Listening", 34),
                left + width - 41, y + 15, row.speaking() ? 0xFF8CFF8C : TEXT_GRAY, false);
        }
    }

    // ------------------------------------------------------------- drawing helpers

    /** A Simple Voice Chat style container: light grey body, black rounded edge, white/shadow bevel. */
    private static void drawPanel(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        int black = 0xFF000000;
        int white = 0xFFFFFFFF;
        int body = 0xFFC6C6C6;
        int shadow = 0xFF555555;
        // Body first so no pixel of the panel can stay transparent.
        g.fill(x, y, x + w, y + h, body);
        // 2 px bevel: white on the top and left, shadow on the bottom and right.
        g.fill(x + 1, y + 1, x + w - 1, y + 3, white);
        g.fill(x + 1, y + 1, x + 3, y + h - 1, white);
        g.fill(x + 1, y + h - 3, x + w - 1, y + h - 1, shadow);
        g.fill(x + w - 3, y + 1, x + w - 1, y + h - 1, shadow);
        g.fill(x + 3, y + 3, x + w - 3, y + h - 3, body);
        // 1 px black edge.
        g.fill(x + 1, y, x + w - 1, y + 1, black);
        g.fill(x + 1, y + h - 1, x + w - 1, y + h, black);
        g.fill(x, y + 1, x + 1, y + h - 1, black);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, black);
    }

    /** The dark inset list area of the group screens. */
    private static void drawInset(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, INSET_BORDER);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, INSET_BG);
    }

    private static boolean in(int px, int py, int x, int y, int w, int h) {
        return px >= x && px < x + w && py >= y && py < y + h;
    }

    private static void drawGlyph(GuiGraphicsExtractor g, Glyph glyph, int x, int y) {
        switch (glyph) {
            case MIC -> drawBitmap(g, x, y, MIC_BITMAP);
            case MIC_MUTED -> {
                drawBitmap(g, x, y, MIC_BITMAP);
                drawSlash(g, x, y);
            }
            case SPEAKER -> drawBitmap(g, x, y, SPEAKER_BITMAP);
            case SPEAKER_OFF -> {
                drawBitmap(g, x, y, SPEAKER_BITMAP);
                drawSlash(g, x, y);
            }
            case VOLUMES -> drawVolumes(g, x, y);
            case HIDE -> drawCross(g, x, y);
            case LOCK -> drawBitmap(g, x, y, LOCK_BITMAP);
            case LEAVE -> drawBitmap(g, x, y, LEAVE_BITMAP);
        }
    }

    private static void drawBitmap(GuiGraphicsExtractor g, int x, int y, String[] bitmap) {
        for (int row = 0; row < bitmap.length; row++) {
            String line = bitmap[row];
            for (int col = 0; col < line.length(); col++) {
                int color = switch (line.charAt(col)) {
                    case '#' -> ICON_DARK;
                    case 'W' -> ICON_WHITE;
                    default -> 0;
                };
                if (color != 0) {
                    g.fill(x + col, y + row, x + col + 1, y + row + 1, color);
                }
            }
        }
    }

    private static void drawSlash(GuiGraphicsExtractor g, int x, int y) {
        for (int i = 2; i <= 12; i++) {
            g.fill(x + i, y + i, x + i + 2, y + i + 2, ICON_RED);
        }
    }

    private static void drawCross(GuiGraphicsExtractor g, int x, int y) {
        for (int i = 3; i <= 11; i++) {
            g.fill(x + i, y + i, x + i + 2, y + i + 2, ICON_DARK);
            g.fill(x + i, y + 13 - i, x + i + 2, y + 15 - i, ICON_DARK);
        }
        for (int i = 4; i <= 11; i++) {
            g.fill(x + i, y + i, x + i + 1, y + i + 1, ICON_WHITE);
            g.fill(x + i, y + 13 - i, x + i + 1, y + 14 - i, ICON_WHITE);
        }
    }

    private static void drawVolumes(GuiGraphicsExtractor g, int x, int y) {
        int[] knobs = {10, 5, 9};
        for (int s = 0; s < 3; s++) {
            int by = y + 2 + s * 5;
            g.fill(x + 1, by, x + 15, by + 4, ICON_DARK);
            g.fill(x + 2, by + 1, x + 14, by + 3, ICON_WHITE);
            g.fill(x + knobs[s], by - 1, x + knobs[s] + 3, by + 5, ICON_DARK);
            g.fill(x + knobs[s] + 1, by, x + knobs[s] + 2, by + 4, ICON_WHITE);
        }
    }

    /** A 13x13 default player head drawn from the name, or the Eagler skin for yourself. */
    private static void drawSmallHead(GuiGraphicsExtractor g, int x, int y, String name) {
        drawHead(g, x, y, 13, name, false);
    }

    private static void drawHead(GuiGraphicsExtractor g, int x, int y, int size, String name, boolean self) {
        if (self) {
            EaglerProfile.readIfNeeded();
            Identifier skin = EaglerProfile.getActiveSkinResourceLocation();
            if (skin != null) {
                g.blit(GuiPipeline.TEXTURED, skin, x, y, 8, 8, size, size, 8, 8, 64, 64);
                g.blit(GuiPipeline.TEXTURED, skin, x, y, 40, 8, size, size, 8, 8, 64, 64);
                return;
            }
        }
        int hash = name == null ? 0 : Math.abs(name.hashCode());
        int[] skins = {0xFFC69C6D, 0xFFD8A47F, 0xFFB07A4E, 0xFFE0B58A, 0xFF9C6B45, 0xFFCFA37A};
        int[] hairs = {0xFF3B2A1A, 0xFF5A3A1E, 0xFF2A2A2A, 0xFF6B4A2B, 0xFF8A5A2B, 0xFF1E1E1E};
        int skinColor = skins[hash % skins.length];
        int hairColor = hairs[(hash / 7) % hairs.length];
        int third = Math.max(1, size / 8);
        int hairH = Math.max(1, size / 3);
        g.fill(x, y, x + size, y + size, skinColor);
        g.fill(x, y, x + size, y + hairH, hairColor);
        g.fill(x, y, x + third, y + size / 2, hairColor);
        g.fill(x + size - third, y, x + size, y + size / 2, hairColor);
        int eyeY = y + size / 2;
        g.fill(x + size / 4 - third / 2, eyeY, x + size / 4 + third, eyeY + third, 0xFFFFFFFF);
        g.fill(x + size * 3 / 4 - third, eyeY, x + size * 3 / 4 + third / 2, eyeY + third, 0xFFFFFFFF);
        g.fill(x + size / 4, eyeY + third / 3, x + size / 4 + third, eyeY + third, 0xFF2B2B2B);
        g.fill(x + size * 3 / 4 - third, eyeY + third / 3, x + size * 3 / 4, eyeY + third, 0xFF2B2B2B);
        g.fill(x + size * 3 / 8, y + size * 3 / 4, x + size * 5 / 8, y + size * 3 / 4 + Math.max(1, third / 2), 0xFF8A5A45);
    }

    // ---------------------------------------------------------------------- input

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.isEscape()) {
            back();
            return true;
        }
        if (event.isConfirmation()) {
            if (mode == Mode.CREATE && nameBox != null && (nameBox.isFocused() || passBox == null || !passBox.isFocused())) {
                createGroup();
                return true;
            }
            if (mode == Mode.PASSWORD && passBox != null && passBox.isFocused()) {
                if (!passwordGroupId.isEmpty()) enterPasswordAndJoin();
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
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        boolean overList = mouseX >= listLeft() && mouseX < listLeft() + panelW - 16
            && mouseY >= listTop() && mouseY < listTop() + listHeight();
        if (overList && scrollY != 0.0) {
            if (mode == Mode.JOIN_CREATE) {
                joinScrollPx -= (int) Math.round(scrollY * 36.0);
                return true;
            }
            if (mode == Mode.GROUP) {
                groupScrollPx -= (int) Math.round(scrollY * 36.0);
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
            fillPeers();
            if (mode == Mode.GROUP && VBVErvVoice.inGroup().isEmpty()) {
                setMode(Mode.JOIN_CREATE);
            }
        }
    }

    @Override
    public void onClose() {
        VBVNav.open(parent);
    }
}

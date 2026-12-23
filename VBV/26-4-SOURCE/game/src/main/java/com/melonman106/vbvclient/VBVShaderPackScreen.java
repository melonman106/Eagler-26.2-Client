package com.melonman106.vbvclient;

import com.melonman106.vbvclient.shaderpack.ShaderPack;
import java.util.ArrayList;
import java.util.List;
import net.lax1dude.eaglercraft.v1_8.EagRuntime;
import net.lax1dude.eaglercraft.v1_8.internal.FileChooserResult;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * "Shader Packs", reached from Modded Settings: pick an OptiFine-format shader pack (.zip) that was imported, import another, or turn the
 * pack off. The pack starts when the player is in a world; this screen shows how it is doing. Options opens the pack's own options
 * (its switches, choices and profiles).
 */
public final class VBVShaderPackScreen extends Screen {
    private static final int PAGE = 5;
    private static final int TEXT = 0xFFDDDDDD;
    private static final int DIM = 0xFFB8B0A0;
    private static final int BAD = 0xFFFF6B6B;
    private static final int GOOD = 0xFF8CE08C;

    private final Screen parent;
    private List<String> packs = new ArrayList<>();
    private int first;
    private boolean waitingForFile;
    private boolean readingNoticeShown;
    private String notice = "";
    private boolean noticeBad;
    private Button debugButton;

    public VBVShaderPackScreen(Screen parent) {
        super(Component.literal("Shader Packs"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        packs = new ArrayList<>(VBVShaderPack.installed());
        int cx = width / 2;
        int rowW = Math.min(300, width - 24);
        int left = cx - rowW / 2;
        int btnH = 20;
        int y = 34;
        if (first > Math.max(0, packs.size() - PAGE)) first = Math.max(0, packs.size() - PAGE);

        addRenderableWidget(Button.builder(Component.literal(label("Off", VBVShaderPack.selectedName().isEmpty())), button -> choose("")).bounds(left, y, rowW, btnH).build());
        y += btnH + 2;
        for (int i = first; i < Math.min(packs.size(), first + PAGE); i++) {
            String name = packs.get(i);
            addRenderableWidget(Button.builder(Component.literal(label(shorten(name, rowW - 24), name.equals(VBVShaderPack.selectedName()))), button -> choose(name))
                .bounds(left, y, rowW, btnH).build());
            y += btnH + 2;
        }
        if (packs.size() > PAGE) {
            int half = (rowW - 4) / 2;
            Button up = Button.builder(Component.literal("Previous"), button -> {
                first = Math.max(0, first - PAGE);
                rebuildWidgets();
            }).bounds(left, y, half, btnH).build();
            up.active = first > 0;
            addRenderableWidget(up);
            Button down = Button.builder(Component.literal("Next"), button -> {
                first = Math.min(packs.size() - 1, first + PAGE);
                rebuildWidgets();
            }).bounds(left + half + 4, y, half, btnH).build();
            down.active = first + PAGE < packs.size();
            addRenderableWidget(down);
            y += btnH + 2;
        }
        int third = (rowW - 8) / 3;
        addRenderableWidget(Button.builder(Component.literal("Import Pack..."), button -> startImport()).bounds(left, y, third, btnH).build());
        addRenderableWidget(Button.builder(Component.literal("Options..."), button -> openOptions()).bounds(left + third + 4, y, third, btnH).build());
        debugButton = addRenderableWidget(Button.builder(debugLabel(), button -> {
            VBVShaderPack.cycleDebugView();
            button.setMessage(debugLabel());
        }).bounds(left + 2 * (third + 4), y, third, btnH).build());
        // the bottom row keeps its width: the shadow and sky switches share it with Done, so the rows above and the status lines do not move
        addRenderableWidget(Button.builder(shadowsLabel(), button -> {
            VBVShaderPack.toggleShadows();
            button.setMessage(shadowsLabel());
        }).bounds(left, height - 27, third, btnH).build());
        addRenderableWidget(Button.builder(skyLabel(), button -> {
            VBVShaderPack.toggleSky();
            button.setMessage(skyLabel());
        }).bounds(left + third + 4, height - 27, third, btnH).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose()).bounds(left + 2 * (third + 4), height - 27, third, btnH).build());
    }

    private static Component skyLabel() {
        return Component.literal("Sky: " + (VBVShaderPack.skyEnabled() ? "On" : "Off"));
    }

    private static Component shadowsLabel() {
        return Component.literal("Shadows: " + (VBVShaderPack.shadowsEnabled() ? "On" : "Off"));
    }

    private static String label(String text, boolean on) {
        return (on ? "> " : "  ") + text + (on ? " <" : "");
    }

    private String shorten(String name, int maxWidth) {
        if (font.width(name) <= maxWidth) return name;
        String s = name;
        while (s.length() > 4 && font.width(s + "...") > maxWidth) s = s.substring(0, s.length() - 1);
        return s + "...";
    }

    private static Component debugLabel() {
        String v = VBVShaderPack.debugView();
        return Component.literal("View: " + (v.isEmpty() ? "final" : v));
    }

    private void choose(String name) {
        VBVShaderPack.select(name);
        notice = name.isEmpty() ? "Shader pack off." : "Chosen. It starts when you are in a world.";
        noticeBad = false;
        rebuildWidgets();
    }

    private void openOptions() {
        String name = VBVShaderPack.selectedName();
        if (name.isEmpty()) {
            notice = "Choose a shader pack first.";
            noticeBad = true;
            return;
        }
        ShaderPack pack = VBVShaderPack.readPack(name);
        if (pack == null) {
            notice = "The pack could not be read for its options.";
            noticeBad = true;
            return;
        }
        VBVNav.open(new VBVShaderPackOptionsScreen(this, name, pack));
    }

    private void startImport() {
        waitingForFile = true;
        readingNoticeShown = false;
        notice = "Choose a shader pack .zip file...";
        noticeBad = false;
        EagRuntime.displayFileChooser(null, "zip");
    }

    private void importResult(FileChooserResult result) {
        if (result == null || result.fileData == null) {
            notice = "Import cancelled.";
            noticeBad = false;
            return;
        }
        String[] problem = new String[1];
        String stored = VBVShaderPack.importPack(result.fileName, result.fileData, problem);
        if (stored == null) {
            notice = problem[0];
            noticeBad = true;
            return;
        }
        VBVShaderPack.select(stored);
        notice = "Imported " + stored + ". It starts when you are in a world.";
        noticeBad = false;
        rebuildWidgets();
    }

    @Override
    public void tick() {
        super.tick();
        if (!waitingForFile) return;
        if (EagRuntime.fileChooserHasResult()) {
            waitingForFile = false;
            FileChooserResult result = EagRuntime.getFileChooserResult();
            EagRuntime.clearFileChooserResult();
            importResult(result);
        } else if (EagRuntime.fileChooserIsReading() && !readingNoticeShown) {
            readingNoticeShown = true;
            notice = "Reading the file...";
            noticeBad = false;
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        String heading = title.getString();
        graphics.text(font, heading, width / 2 - font.width(heading) / 2, 12, 0xFFFFFFFF, true);
        String hint = "OptiFine-format packs, e.g. Complementary Reimagined. Needs a fast computer.";
        graphics.text(font, hint, width / 2 - font.width(hint) / 2, 23, DIM, true);
        super.extractRenderState(graphics);
        int y = height - 27 - (font.lineHeight + 2) * 3 - 6;
        VBVShaderPack.State state = VBVShaderPack.state();
        int statusColour = state == VBVShaderPack.State.FAILED ? BAD : state == VBVShaderPack.State.RUNNING ? GOOD : TEXT;
        for (String line : wrap(VBVShaderPack.statusLine())) {
            graphics.text(font, line, 12, y, statusColour, true);
            y += font.lineHeight + 2;
        }
        if (!notice.isEmpty()) {
            for (String line : wrap(notice)) {
                graphics.text(font, line, 12, y, noticeBad ? BAD : DIM, true);
                y += font.lineHeight + 2;
            }
        }
    }

    private List<String> wrap(String raw) {
        List<String> out = new ArrayList<>();
        int max = Math.max(120, width - 24);
        StringBuilder line = new StringBuilder();
        for (String word : raw.split(" ")) {
            String candidate = line.length() == 0 ? word : line + " " + word;
            if (font.width(candidate) > max && line.length() > 0) {
                out.add(line.toString());
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(candidate);
            }
        }
        if (line.length() > 0) out.add(line.toString());
        if (out.size() > 3) {
            List<String> cut = new ArrayList<>(out.subList(0, 3));
            cut.set(2, cut.get(2) + "...");
            return cut;
        }
        return out;
    }

    @Override
    public void onClose() {
        VBVNav.open(parent);
    }
}

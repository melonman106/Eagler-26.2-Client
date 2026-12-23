package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;
import net.lax1dude.eaglercraft.v1_8.EagRuntime;
import net.lax1dude.eaglercraft.v1_8.internal.FileChooserResult;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/**
 * "Schematics": load a {@code .litematic} file, place its ghost, turn it, look at one layer and
 * turn Place blocks on or off.
 *
 * <p>The screen is opened with the Schematics key (default {@code N}) while the player is in a
 * world, or from Modded Settings &gt; Tools (see {@link VBVLitematica#tick}). The file chooser is the
 * same one the shader-pack screen uses, so a file is read straight from the computer and never
 * uploaded anywhere.</p>
 */
public final class VBVLitematicaScreen extends Screen {
    private static final int TEXT = 0xFFDDDDDD;
    private static final int DIM = 0xFFB8B0A0;
    private static final int BAD = 0xFFFF6B6B;
    private static final int GOOD = 0xFF8CE08C;

    private final Screen parent;
    private boolean waitingForFile;
    private boolean readingNoticeShown;
    private String notice = "";
    private boolean noticeBad;

    public VBVLitematicaScreen(Screen parent) {
        super(Component.literal("Schematics"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        int rowW = Math.min(320, width - 24);
        int left = width / 2 - rowW / 2;
        int half = (rowW - 4) / 2;
        int height20 = 20;
        int y = 44;

        addRenderableWidget(Button.builder(Component.literal("Load .litematic..."), button -> startImport())
            .bounds(left, y, rowW, height20).build());
        y += height20 + 2;
        addRenderableWidget(Button.builder(ghostLabel(), button -> {
            VBVLitematica.toggleGhost();
            button.setMessage(ghostLabel());
        }).bounds(left, y, half, height20).build());
        Button rotate = Button.builder(Component.literal("Rotate 90\u00b0"), button -> VBVLitematica.rotate())
            .bounds(left + half + 4, y, half, height20).build();
        rotate.active = VBVLitematica.hasSchematic();
        addRenderableWidget(rotate);
        y += height20 + 2;
        addRenderableWidget(Button.builder(Component.literal("Layer -"), button -> {
            VBVLitematica.moveLayer(-1);
            rebuildWidgets();
        }).bounds(left, y, half, height20).build());
        addRenderableWidget(Button.builder(Component.literal("Layer +"), button -> {
            VBVLitematica.moveLayer(1);
            rebuildWidgets();
        }).bounds(left + half + 4, y, half, height20).build());
        y += height20 + 2;
        addRenderableWidget(Button.builder(Component.literal("Move here"), button -> {
            if (VBVLitematica.moveToPlayer(Minecraft.getInstance())) {
                notice = "The ghost moved to your feet.";
                noticeBad = false;
            } else {
                notice = "Join a world first; there is no player to move the ghost to.";
                noticeBad = true;
            }
        }).bounds(left, y, half, height20).build());
        Button clear = Button.builder(Component.literal("Clear"), button -> {
            VBVLitematica.clear();
            notice = "Schematic cleared.";
            noticeBad = false;
            rebuildWidgets();
        }).bounds(left + half + 4, y, half, height20).build();
        clear.active = VBVLitematica.hasSchematic();
        addRenderableWidget(clear);
        y += height20 + 2;
        Button place = Button.builder(placeLabel(), button -> {
            VBVLitematica.togglePlaceBlocks();
            notice = VBVLitematica.placeBlocksOn()
                ? "Place blocks is on. Keep matching blocks in your hotbar and stay near the ghost."
                : "Place blocks is off.";
            noticeBad = false;
            rebuildWidgets();
        }).bounds(left, y, rowW, height20).build();
        place.active = VBVLitematica.hasSchematic();
        addRenderableWidget(place);
        y += height20 + 2;
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
            .bounds(left, height - 27, rowW, height20).build());
    }

    private static Component ghostLabel() {
        return Component.literal("Ghost: " + (VBVLitematica.ghostOn() ? "On" : "Off"));
    }

    private static Component placeLabel() {
        return Component.literal("Place blocks: " + (VBVLitematica.placeBlocksOn() ? "On" : "Off"));
    }

    private void startImport() {
        waitingForFile = true;
        readingNoticeShown = false;
        notice = "Choose a .litematic file...";
        noticeBad = false;
        EagRuntime.displayFileChooser(null, "litematic");
    }

    private void importResult(FileChooserResult result) {
        if (result == null || result.fileData == null) {
            notice = "Load cancelled.";
            noticeBad = false;
            return;
        }
        Minecraft client = Minecraft.getInstance();
        BlockPos at = client.player == null ? BlockPos.ZERO : client.player.blockPosition();
        VBVLitematica.load(result.fileName, result.fileData, at);
        String problem = VBVLitematica.problem();
        if (!problem.isEmpty()) {
            notice = problem;
            noticeBad = true;
        } else {
            notice = "Loaded " + VBVLitematica.fileName() + ". Turn on Place blocks to build it from your hotbar.";
            noticeBad = false;
        }
        rebuildWidgets();
    }

    @Override
    public void tick() {
        super.tick();
        if (!waitingForFile) {
            return;
        }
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
        String hint = VBVUi.fit(font, "Ghost and block placement. " + VBVKeybinds.keyName(VBVKeybinds.code(VBVKeybinds.SCHEMATIC))
            + " opens this screen; " + VBVKeybinds.keyName(VBVKeybinds.code(VBVKeybinds.GHOST)) + " turns the ghost on or off.",
            width - 16);
        graphics.text(font, hint, width / 2 - font.width(hint) / 2, 24, DIM, true);
        super.extractRenderState(graphics);
        int y = height - 27 - (font.lineHeight + 2) * 5 - 6;
        String status = VBVLitematica.statusLine();
        for (String line : wrap(status, 2)) {
            graphics.text(font, line, 12, y, TEXT, true);
            y += font.lineHeight + 2;
        }
        String ghost = VBVLitematica.ghostLine();
        if (!ghost.isEmpty()) {
            for (String line : wrap(ghost, 1)) {
                graphics.text(font, line, 12, y, DIM, true);
                y += font.lineHeight + 2;
            }
        }
        String place = VBVLitematica.placeLine();
        if (!place.isEmpty()) {
            for (String line : wrap(place, 1)) {
                graphics.text(font, line, 12, y, VBVLitematica.placeBlocksOn() ? GOOD : DIM, true);
                y += font.lineHeight + 2;
            }
        }
        String palette = VBVLitematica.paletteLine();
        if (!palette.isEmpty()) {
            for (String line : wrap(palette, 1)) {
                graphics.text(font, line, 12, y, DIM, true);
                y += font.lineHeight + 2;
            }
        }
        String problem = VBVLitematica.problem();
        if (!problem.isEmpty()) {
            for (String line : wrap(problem, 2)) {
                graphics.text(font, line, 12, y, BAD, true);
                y += font.lineHeight + 2;
            }
        }
        String renderFailure = VBVLitematicaRenderer.failure();
        if (!renderFailure.isEmpty()) {
            for (String line : wrap("Drawing stopped: " + renderFailure, 1)) {
                graphics.text(font, line, 12, y, BAD, true);
                y += font.lineHeight + 2;
            }
        }
        if (VBVLitematica.schematic() != null && !VBVLitematica.schematic().warnings().isEmpty()) {
            for (String line : wrap(VBVLitematica.schematic().warnings().get(0), 1)) {
                graphics.text(font, line, 12, y, DIM, true);
                y += font.lineHeight + 2;
            }
        }
        if (!notice.isEmpty()) {
            for (String line : wrap(notice, 2)) {
                graphics.text(font, line, 12, y, noticeBad ? BAD : GOOD, true);
                y += font.lineHeight + 2;
            }
        }
    }

    private List<String> wrap(String raw, int maxLines) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) {
            return out;
        }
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
        if (line.length() > 0) {
            out.add(line.toString());
        }
        if (out.size() > maxLines) {
            List<String> cut = new ArrayList<>(out.subList(0, maxLines));
            cut.set(maxLines - 1, cut.get(maxLines - 1) + "...");
            return cut;
        }
        return out;
    }

    @Override
    public void onClose() {
        VBVNav.open(parent);
    }
}

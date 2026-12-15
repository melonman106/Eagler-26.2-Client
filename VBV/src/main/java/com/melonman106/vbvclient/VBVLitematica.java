package com.melonman106.vbvclient;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import com.mojang.blaze3d.platform.InputConstants;

/**
 * The one loaded {@code .litematic} and where its ghost sits in the world.
 *
 * <p>This class holds state only: the file reader is {@link VBVLitematicFile} and the drawing is
 * {@link VBVLitematicaRenderer}. The ghost is client-side and read-only. There is no placement
 * here on purpose: a placement would have to turn every palette entry's properties back into a
 * real block state and write it into the world, and a half-applied schematic is worse than none.
 * The screen instead offers the block count and the layer view so the build can be checked.</p>
 *
 * <p>The Schematics key (default {@code N}) opens the screen while the player is in a world and no
 * other screen is open. The ghost toggle key (default {@code H}) shows or hides a loaded ghost
 * without opening the screen. Both are entries in {@link VBVKeybinds}, so they can be changed in
 * Options &gt; Modded Settings &gt; Keybinds... The screen and a Ghost on/off button are also in
 * Modded Settings &gt; Tools.</p>
 */
public final class VBVLitematica {
    /** Most blocks the layer view draws in one layer; a dense layer beyond this is cut off. */
    public static final int SLICE_LIMIT = 6000;

    private static VBVLitematicFile.Schematic schematic;
    private static String fileName = "";
    private static String problem = "";
    private static BlockPos origin = BlockPos.ZERO;
    private static int rotation;
    private static int layer = -1;
    private static boolean ghost = true;
    private static int meshVersion;
    private static boolean openKeyWasDown;
    private static boolean ghostKeyWasDown;
    private static List<SliceBlock> sliceCache = List.of();
    private static int sliceCacheLayer = Integer.MIN_VALUE;
    private static VBVLitematicFile.Schematic sliceCacheSchematic;

    /** One block of the selected layer, in schematic space. The renderer applies the rotation. */
    public record SliceBlock(int x, int y, int z, int palette) {}

    private VBVLitematica() {}

    /**
     * Called once per client tick from {@code Minecraft.tick()}. A fresh press of the Schematics key
     * opens the screen; a fresh press of the ghost toggle key shows or hides a loaded ghost.
     */
    public static void tick(Minecraft minecraft) {
        if (minecraft == null || minecraft.gui == null) {
            return;
        }
        boolean open = false;
        boolean toggle = false;
        try {
            if (minecraft.getWindow() != null) {
                open = InputConstants.isKeyDown(minecraft.getWindow(), VBVKeybinds.code(VBVKeybinds.SCHEMATIC));
                toggle = InputConstants.isKeyDown(minecraft.getWindow(), VBVKeybinds.code(VBVKeybinds.GHOST));
            }
        } catch (RuntimeException ignored) {
            open = false;
            toggle = false;
        }
        // Both keys are tracked even while a screen is open, so letting go after closing does not
        // count as a fresh press and a key does not fire again by itself. With no screen open and
        // a world loaded, the keys only act in the game, never while typing in chat.
        boolean free = minecraft.level != null && minecraft.gui.screen() == null && minecraft.gui.overlay() == null;
        if (free && open && !openKeyWasDown) {
            openScreen(null);
        } else if (free && toggle && !ghostKeyWasDown && schematic != null) {
            ghost = !ghost;
            bumpMesh();
        }
        openKeyWasDown = open;
        ghostKeyWasDown = toggle;
    }

    /** Opens the schematic screen. */
    public static void openScreen(Screen parent) {
        VBVNav.open(new VBVLitematicaScreen(parent));
    }

    /**
     * Reads a file and starts showing its ghost at {@code at}. A failed read keeps the schematic
     * that is already loaded and only sets the problem text.
     */
    public static void load(String name, byte[] data, BlockPos at) {
        try {
            VBVLitematicFile.Schematic parsed = VBVLitematicFile.read(data);
            schematic = parsed;
            fileName = name == null || name.isEmpty() ? "schematic.litematic" : name;
            origin = at == null ? BlockPos.ZERO : at;
            rotation = 0;
            layer = -1;
            ghost = true;
            problem = "";
            bumpMesh();
        } catch (IOException e) {
            problem = e.getMessage() == null ? "The file could not be read." : e.getMessage();
        }
    }

    public static void clear() {
        schematic = null;
        fileName = "";
        problem = "";
        rotation = 0;
        layer = -1;
        bumpMesh();
    }

    /** Moves the ghost to the player's feet. False when no world is loaded, so nothing happened. */
    public static boolean moveToPlayer(Minecraft minecraft) {
        if (minecraft == null || minecraft.player == null) {
            return false;
        }
        origin = minecraft.player.blockPosition();
        bumpMesh();
        return true;
    }

    public static void rotate() {
        if (schematic == null) {
            return;
        }
        rotation = (rotation + 1) & 3;
        bumpMesh();
    }

    public static void toggleGhost() {
        ghost = !ghost;
        bumpMesh();
    }

    /** Steps the layer view: whole box, then layer 0 up to the last layer, then back to the box. */
    public static void moveLayer(int delta) {
        if (schematic == null) {
            return;
        }
        int last = schematic.sizeY() - 1;
        if (layer < 0) {
            layer = delta > 0 ? 0 : -1;
        } else {
            layer += delta;
            if (layer > last) {
                layer = -1;
            } else if (layer < 0) {
                layer = -1;
            }
        }
        bumpMesh();
    }

    private static void bumpMesh() {
        meshVersion++;
        sliceCacheSchematic = null;
    }

    public static VBVLitematicFile.Schematic schematic() {
        return schematic;
    }

    public static String fileName() {
        return fileName;
    }

    public static String problem() {
        return problem;
    }

    public static BlockPos origin() {
        return origin;
    }

    public static int rotation() {
        return rotation;
    }

    /** -1 shows the whole box; 0 and up select one layer. */
    public static int layer() {
        return layer;
    }

    public static boolean ghostOn() {
        return ghost;
    }

    public static boolean hasSchematic() {
        return schematic != null;
    }

    /** True when the renderer should draw something. */
    public static boolean isActive() {
        return schematic != null && ghost;
    }

    public static int version() {
        return meshVersion;
    }

    /** Width along world X after the rotation. */
    public static int width() {
        if (schematic == null) {
            return 0;
        }
        return (rotation & 1) == 0 ? schematic.sizeX() : schematic.sizeZ();
    }

    /** Depth along world Z after the rotation. */
    public static int depth() {
        if (schematic == null) {
            return 0;
        }
        return (rotation & 1) == 0 ? schematic.sizeZ() : schematic.sizeX();
    }

    public static int height() {
        return schematic == null ? 0 : schematic.sizeY();
    }

    /** Rotated X of a schematic-space block, in 0 .. width()-1. */
    public static int rotatedX(int x, int z) {
        switch (rotation & 3) {
            case 1:
                return schematic.sizeZ() - 1 - z;
            case 2:
                return schematic.sizeX() - 1 - x;
            case 3:
                return z;
            default:
                return x;
        }
    }

    /** Rotated Z of a schematic-space block, in 0 .. depth()-1. */
    public static int rotatedZ(int x, int z) {
        switch (rotation & 3) {
            case 1:
                return x;
            case 2:
                return schematic.sizeZ() - 1 - z;
            case 3:
                return schematic.sizeX() - 1 - x;
            default:
                return z;
        }
    }

    /** The blocks of the selected layer, cached until the layer or the schematic changes. */
    public static List<SliceBlock> slice() {
        if (schematic == null || layer < 0 || layer >= schematic.sizeY()) {
            return List.of();
        }
        if (sliceCacheSchematic == schematic && sliceCacheLayer == layer) {
            return sliceCache;
        }
        List<SliceBlock> out = new ArrayList<>();
        for (VBVLitematicFile.Region region : schematic.regions()) {
            if (layer < region.offsetY() || layer >= region.offsetY() + region.sizeY()) {
                continue;
            }
            int localY = layer - region.offsetY();
            for (int localZ = 0; localZ < region.sizeZ(); localZ++) {
                for (int localX = 0; localX < region.sizeX(); localX++) {
                    int palette = region.paletteAt(localX, localY, localZ);
                    if (palette < 0 || region.palette().get(palette).air()) {
                        continue;
                    }
                    out.add(new SliceBlock(region.offsetX() + localX, region.offsetY() + localY,
                        region.offsetZ() + localZ, palette));
                    if (out.size() >= SLICE_LIMIT) {
                        sliceCache = Collections.unmodifiableList(out);
                        sliceCacheSchematic = schematic;
                        sliceCacheLayer = layer;
                        return sliceCache;
                    }
                }
            }
        }
        sliceCache = Collections.unmodifiableList(out);
        sliceCacheSchematic = schematic;
        sliceCacheLayer = layer;
        return sliceCache;
    }

    /** One line for the screen: the file, its size and what is drawn. */
    public static String statusLine() {
        if (schematic == null) {
            return "No schematic loaded.";
        }
        StringBuilder out = new StringBuilder();
        out.append(fileName).append(": ")
            .append(schematic.sizeX()).append('x').append(schematic.sizeY()).append('x').append(schematic.sizeZ())
            .append(", ").append(schematic.regions().size()).append(schematic.regions().size() == 1 ? " region" : " regions")
            .append(", ").append(schematic.placed()).append(" blocks");
        if (!schematic.name().isEmpty()) {
            out.append(" - ").append(schematic.name());
        }
        return out.toString();
    }

    /** Where the ghost is and which layer it shows, for the screen. */
    public static String ghostLine() {
        if (schematic == null) {
            return "";
        }
        String face = switch (rotation & 3) {
            case 1 -> "90 deg";
            case 2 -> "180 deg";
            case 3 -> "270 deg";
            default -> "0 deg";
        };
        String slice = layer < 0 ? "whole box" : "layer " + (layer + 1) + " of " + schematic.sizeY();
        return "Ghost " + (ghost ? "on" : "off") + " at " + origin.getX() + " " + origin.getY() + " " + origin.getZ()
            + " - " + face + " - " + slice;
    }

    /** The palette line for the screen: how many states the file uses and their names, capped. */
    public static String paletteLine() {
        if (schematic == null || schematic.regions().isEmpty()) {
            return "";
        }
        List<VBVLitematicFile.Block> palette = schematic.regions().get(0).palette();
        StringBuilder out = new StringBuilder("Palette: ");
        out.append(palette.size()).append(palette.size() == 1 ? " state" : " states");
        int shown = 0;
        for (VBVLitematicFile.Block block : palette) {
            if (block.air()) {
                continue;
            }
            out.append(shown == 0 ? " - " : ", ").append(block.id());
            if (++shown == 3) {
                break;
            }
        }
        if (palette.size() > shown) {
            out.append(" ...");
        }
        return out.toString();
    }
}

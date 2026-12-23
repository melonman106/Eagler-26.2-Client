package com.melonman106.vbvclient;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import com.mojang.blaze3d.platform.InputConstants;

/**
 * The one loaded {@code .litematic} and where its ghost sits in the world.
 *
 * <p>This class holds state only: the file reader is {@link VBVLitematicFile} and the drawing is
 * {@link VBVLitematicaRenderer}. The ghost is client-side. With <b>Place blocks</b> on, the client
 * also looks for schematic blocks near the player that are air or replaceable in the world and
 * puts them with normal right-click placement: it picks the matching block item from the hotbar,
 * switches to that slot and calls the game's own use-on-block path, so the server sees a normal
 * player placement. Blocks with no matching hotbar item are skipped; block-state properties are
 * not copied, so stairs, logs and similar blocks face the default way for the clicked face.</p>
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
    /** Ticks between two block placement tries while Place blocks is on. */
    public static final int PLACE_INTERVAL = 2;
    /** Ticks a target that failed to place is skipped before it is tried again. */
    public static final int PLACE_RETRY_TICKS = 20;
    /** Order in which a free face next to the target block is tried for placement. */
    private static final Direction[] SUPPORT_FACES = {
        Direction.UP, Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST
    };
    /** Blocks whose right-click opens a menu or toggles something, so they are not clicked as support. */
    private static final java.util.List<String> INTERACTIVE_SUPPORT_IDS = java.util.Arrays.asList(
        "minecraft:crafting_table", "minecraft:smithing_table", "minecraft:cartography_table",
        "minecraft:fletching_table", "minecraft:loom", "minecraft:stonecutter", "minecraft:grindstone",
        "minecraft:anvil", "minecraft:chipped_anvil", "minecraft:damaged_anvil", "minecraft:note_block",
        "minecraft:respawn_anchor", "minecraft:bell", "minecraft:composter", "minecraft:lectern",
        "minecraft:campfire", "minecraft:soul_campfire", "minecraft:lever");

    private static boolean enabled = true;
    private static VBVLitematicFile.Schematic schematic;
    private static String fileName = "";
    private static String problem = "";
    private static BlockPos origin = BlockPos.ZERO;
    private static int rotation;
    private static int layer = -1;
    private static boolean ghost = true;
    private static int meshVersion;
    private static boolean placeBlocks;
    private static int placeCooldown;
    private static int placedCount;
    private static String missingItem = "";
    private static long placeClock;
    /** Targets that just failed to place (player in the way, no support, server refusal), by expiry tick. */
    private static final java.util.Map<BlockPos, Long> placeBlockedUntil = new java.util.HashMap<>();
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
                open = InputConstants.isKeyDown(VBVKeybinds.actionScancode(VBVKeybinds.SCHEMATIC));
                toggle = InputConstants.isKeyDown(VBVKeybinds.actionScancode(VBVKeybinds.GHOST));
            }
        } catch (RuntimeException ignored) {
            open = false;
            toggle = false;
        }
        placeClock++;
        // Both keys are tracked even while a screen is open, so letting go after closing does not
        // count as a fresh press and a key does not fire again by itself. With no screen open and
        // a world loaded, the keys only act in the game, never while typing in chat.
        boolean free = minecraft.level != null && minecraft.gui.screen() == null && minecraft.gui.overlay() == null;
        if (enabled && free && open && !openKeyWasDown) {
            openScreen(null);
        } else if (enabled && free && toggle && !ghostKeyWasDown && schematic != null) {
            ghost = !ghost;
            bumpMesh();
        }
        openKeyWasDown = open;
        ghostKeyWasDown = toggle;
        if (!enabled || !free || !placeBlocks || schematic == null) {
            placeCooldown = 0;
            return;
        }
        if (placeCooldown > 0) {
            placeCooldown--;
            return;
        }
        placeCooldown = PLACE_INTERVAL - 1;
        placeOne(minecraft);
    }

    /**
     * Tries to place one schematic block near the player with normal right-click placement: the
     * nearest schematic block inside the player's reach that is missing or different in the world,
     * has a matching block item in the hotbar and has a solid neighbour to click on.
     */
    private static void placeOne(Minecraft minecraft) {
        LocalPlayer player = minecraft.player;
        Level level = minecraft.level;
        if (player == null || level == null || minecraft.gameMode == null || minecraft.gameMode.isSpectator()) {
            return;
        }
        if (!placeBlockedUntil.isEmpty()) {
            java.util.Iterator<java.util.Map.Entry<BlockPos, Long>> blocked = placeBlockedUntil.entrySet().iterator();
            while (blocked.hasNext()) {
                if (blocked.next().getValue() <= placeClock) {
                    blocked.remove();
                }
            }
        }
        double reach = player.blockInteractionRange() - 0.5D;
        if (reach < 1.0D) {
            reach = 1.0D;
        }
        double reachSq = reach * reach;
        Vec3 eye = player.getEyePosition();
        BlockPos feet = player.blockPosition();
        Inventory inventory = player.getInventory();
        int radius = (int) Math.ceil(reach) + 1;
        int minY = feet.getY() - 3;
        int maxY = feet.getY() + radius;
        BlockPos bestPos = null;
        Direction bestFace = null;
        int bestSlot = -1;
        double bestDistance = Double.MAX_VALUE;
        String missing = "";
        double missingDistance = Double.MAX_VALUE;
        String cachedId = null;
        int cachedSlot = -1;
        for (int y = minY; y <= maxY; y++) {
            int sy = y - origin.getY();
            if (sy < 0 || sy >= schematic.sizeY()) {
                continue;
            }
            for (int z = feet.getZ() - radius; z <= feet.getZ() + radius; z++) {
                int rotatedZ = z - origin.getZ();
                if (rotatedZ < 0 || rotatedZ >= depth()) {
                    continue;
                }
                for (int x = feet.getX() - radius; x <= feet.getX() + radius; x++) {
                    int rotatedX = x - origin.getX();
                    if (rotatedX < 0 || rotatedX >= width()) {
                        continue;
                    }
                    VBVLitematicFile.Block wanted = schematicBlockAt(unrotatedX(rotatedX, rotatedZ),
                        sy, unrotatedZ(rotatedX, rotatedZ));
                    if (wanted == null) {
                        continue;
                    }
                    BlockPos pos = new BlockPos(x, y, z);
                    Long retryAt = placeBlockedUntil.get(pos);
                    if (retryAt != null && retryAt.longValue() > placeClock) {
                        continue;
                    }
                    double distance = eye.distanceToSqr(Vec3.atCenterOf(pos));
                    if (distance > reachSq) {
                        continue;
                    }
                    BlockState current = level.getBlockState(pos);
                    if (!current.isAir() && !current.canBeReplaced()) {
                        continue;
                    }
                    String id = wanted.id();
                    if (id.equals(blockId(current.getBlock()))) {
                        continue;
                    }
                    if (!id.equals(cachedId)) {
                        cachedId = id;
                        cachedSlot = hotbarSlot(inventory, id);
                    }
                    if (cachedSlot < 0) {
                        if (distance < missingDistance) {
                            missingDistance = distance;
                            missing = id;
                        }
                        continue;
                    }
                    if (distance >= bestDistance) {
                        continue;
                    }
                    Direction face = supportFace(level, pos);
                    if (face == null) {
                        continue;
                    }
                    bestDistance = distance;
                    bestPos = pos;
                    bestFace = face;
                    bestSlot = cachedSlot;
                }
            }
        }
        if (bestPos == null) {
            missingItem = missing;
            return;
        }
        if (inventory.getSelectedSlot() != bestSlot) {
            inventory.setSelectedSlot(bestSlot);
        }
        BlockPos neighbour = bestPos.relative(bestFace.getOpposite());
        Vec3 hitVec = Vec3.atCenterOf(neighbour).add(bestFace.getStepX() * 0.5D,
            bestFace.getStepY() * 0.5D, bestFace.getStepZ() * 0.5D);
        BlockHitResult hit = new BlockHitResult(hitVec, bestFace, neighbour, false);
        String beforeId = blockId(level.getBlockState(bestPos).getBlock());
        InteractionResult result = minecraft.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
        // Client-side prediction places the block at once, so the target changing means it worked.
        // A refusal (player in the way, no support, block use instead) skips this target for a while.
        BlockState after = level.getBlockState(bestPos);
        boolean placed = !after.isAir() && !blockId(after.getBlock()).equals(beforeId);
        if (placed) {
            placedCount++;
            missingItem = "";
            player.swing(InteractionHand.MAIN_HAND, net.minecraft.world.item.component.SwingAnimation.DEFAULT, false);
        } else {
            placeBlockedUntil.put(bestPos, Long.valueOf(placeClock + PLACE_RETRY_TICKS));
            missingItem = "";
        }
    }

    /** The schematic block at a position in the schematic's own unrotated box, or null for air. */
    private static VBVLitematicFile.Block schematicBlockAt(int x, int y, int z) {
        if (schematic == null) {
            return null;
        }
        VBVLitematicFile.Block found = null;
        for (VBVLitematicFile.Region region : schematic.regions()) {
            int localX = x - region.offsetX();
            int localY = y - region.offsetY();
            int localZ = z - region.offsetZ();
            if (localX < 0 || localY < 0 || localZ < 0
                || localX >= region.sizeX() || localY >= region.sizeY() || localZ >= region.sizeZ()) {
                continue;
            }
            VBVLitematicFile.Block block = region.blockAt(localX, localY, localZ);
            if (block != null && !block.air()) {
                found = block;
            }
        }
        return found;
    }

    /** Registration id of a block, such as {@code minecraft:stone}; "" when it has none. */
    private static String blockId(net.minecraft.world.level.block.Block block) {
        if (block == null) {
            return "";
        }
        Identifier id = BuiltInRegistries.BLOCK.getKey(block);
        return id == null ? "" : id.toString();
    }

    /** Hotbar slot that holds a block item for the id, or -1 when no hotbar stack matches. */
    private static int hotbarSlot(Inventory inventory, String id) {
        for (int slot = 0; slot < Inventory.getSelectionSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            if (stack.getItem() instanceof BlockItem blockItem && id.equals(blockId(blockItem.getBlock()))) {
                return slot;
            }
        }
        return -1;
    }

    /**
     * Face of a solid neighbour that can be clicked to place at {@code pos}: the neighbour is in the
     * opposite direction and its face towards the target must be sturdy. Null when there is none.
     */
    private static Direction supportFace(Level level, BlockPos pos) {
        for (Direction face : SUPPORT_FACES) {
            BlockPos neighbour = pos.relative(face.getOpposite());
            BlockState state = level.getBlockState(neighbour);
            if (state.isAir() || state.canBeReplaced() || isInteractiveSupport(state)) {
                continue;
            }
            if (state.isFaceSturdy(level, neighbour, face)) {
                return face;
            }
        }
        return null;
    }

    /**
     * True for blocks that right-click would open or toggle (chests and other block entities,
     * crafting tables, doors, buttons, levers, signs and similar). Clicking their face would use the
     * block instead of placing on it, so they are skipped as support.
     */
    private static boolean isInteractiveSupport(BlockState state) {
        if (state.hasBlockEntity()) {
            return true;
        }
        String id = blockId(state.getBlock());
        if (INTERACTIVE_SUPPORT_IDS.contains(id)) {
            return true;
        }
        return id.endsWith("_door") || id.endsWith("_trapdoor") || id.endsWith("_fence_gate")
            || id.endsWith("_button") || id.endsWith("_sign") || id.endsWith("_hanging_sign")
            || id.endsWith("_candle") || id.endsWith("_candle_cake") || id.endsWith("_bed")
            || id.endsWith("_banner") || id.startsWith("minecraft:potted_");
    }

    /** Schematic X of a column in the rotated box, the inverse of {@link #rotatedX(int, int)}. */
    private static int unrotatedX(int rotatedX, int rotatedZ) {
        if (schematic == null) {
            return rotatedX;
        }
        switch (rotation & 3) {
            case 1:
                return rotatedZ;
            case 2:
                return schematic.sizeX() - 1 - rotatedX;
            case 3:
                return schematic.sizeX() - 1 - rotatedZ;
            default:
                return rotatedX;
        }
    }

    /** Schematic Z of a column in the rotated box, the inverse of {@link #rotatedZ(int, int)}. */
    private static int unrotatedZ(int rotatedX, int rotatedZ) {
        if (schematic == null) {
            return rotatedZ;
        }
        switch (rotation & 3) {
            case 1:
                return schematic.sizeZ() - 1 - rotatedX;
            case 2:
                return schematic.sizeZ() - 1 - rotatedZ;
            case 3:
                return rotatedX;
            default:
                return rotatedZ;
        }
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
            placeBlocks = false;
            placeCooldown = 0;
            placedCount = 0;
            missingItem = "";
            placeBlockedUntil.clear();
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
        placeBlocks = false;
        placeCooldown = 0;
        placedCount = 0;
        missingItem = "";
        placeBlockedUntil.clear();
        bumpMesh();
    }

    /** Moves the ghost to the player's feet. False when no world is loaded, so nothing happened. */
    public static boolean moveToPlayer(Minecraft minecraft) {
        if (minecraft == null || minecraft.player == null) {
            return false;
        }
        origin = minecraft.player.blockPosition();
        missingItem = "";
        placeCooldown = 0;
        placeBlockedUntil.clear();
        bumpMesh();
        return true;
    }

    public static void rotate() {
        if (schematic == null) {
            return;
        }
        rotation = (rotation + 1) & 3;
        missingItem = "";
        placeCooldown = 0;
        placeBlockedUntil.clear();
        bumpMesh();
    }

    /** Whether the Litematica mod is on; the Mods list switch flips this. */
    public static boolean isEnabled() {
        return enabled;
    }

    /** Turns the Litematica mod on or off. Turning it off also stops Place blocks. */
    public static void setEnabled(boolean on) {
        enabled = on;
        if (!on) {
            placeBlocks = false;
            placeCooldown = 0;
            placeBlockedUntil.clear();
        }
    }

    public static boolean placeBlocksOn() {
        return placeBlocks;
    }

    /** Turns Place blocks on or off; needs a loaded schematic to turn on. */
    public static void togglePlaceBlocks() {
        if (schematic == null) {
            placeBlocks = false;
            return;
        }
        placeBlocks = !placeBlocks;
        placeCooldown = 0;
        missingItem = "";
        placeBlockedUntil.clear();
        if (placeBlocks) {
            placedCount = 0;
        }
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
        return enabled && schematic != null && ghost;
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

    /** Place blocks state and what it has done, for the screen. */
    public static String placeLine() {
        if (schematic == null) {
            return "Place blocks: load a schematic first.";
        }
        StringBuilder out = new StringBuilder("Place blocks: ").append(placeBlocks ? "On" : "Off");
        if (placedCount > 0) {
            out.append(" - ").append(placedCount).append(placedCount == 1 ? " block placed" : " blocks placed");
        }
        if (placeBlocks && !missingItem.isEmpty()) {
            String shortId = missingItem.startsWith("minecraft:")
                ? missingItem.substring("minecraft:".length()) : missingItem;
            out.append(" - no ").append(shortId).append(" in the hotbar");
        }
        return out.toString();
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

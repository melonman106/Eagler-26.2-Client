package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * Mouse Tweaks, ported to the client's own container screens.
 *
 * <p>The rules follow the original mod: right-drag places one item per entered slot and repeats when
 * a slot is entered again, left-drag with an item picks up matching stacks (quick-moving them with
 * Shift), left-drag with Shift and an empty cursor quick-moves, and the wheel moves items one at a
 * time between the hovered inventory and the other one.</p>
 *
 * <p>The screen adds small public helpers for this class: {@code vbvTweakMenu()},
 * {@code vbvTweakSlotAt(x, y)}, {@code vbvTweakClick(slot, button, quickMove)} and
 * {@code vbvTweakEndDrag()}. They only forward to members the screen already has, so the mod does
 * nothing the player could not do with the same clicks.</p>
 */
public final class VBVMouseTweaks {
    private static int dragButton = -1;
    private static int lastSlot = -1;
    private static boolean dragOwned;

    private VBVMouseTweaks() {}

    public static void loadSettings(boolean rmb, boolean withItem, boolean withoutItem, boolean wheel,
                                    int searchOrder, int scrollDirection) {
        VBVMouseTweakRules.load(rmb, withItem, withoutItem, wheel, searchOrder, scrollDirection);
    }

    public static boolean isRmbTweakEnabled() { return VBVMouseTweakRules.rmbTweak(); }
    public static boolean isLmbTweakWithItemEnabled() { return VBVMouseTweakRules.lmbTweakWithItem(); }
    public static boolean isLmbTweakWithoutItemEnabled() { return VBVMouseTweakRules.lmbTweakWithoutItem(); }
    public static boolean isWheelTweakEnabled() { return VBVMouseTweakRules.wheelTweak(); }
    public static int getWheelSearchOrder() { return VBVMouseTweakRules.wheelSearchOrder(); }
    public static int getWheelScrollDirection() { return VBVMouseTweakRules.wheelScrollDirection(); }

    public static void setRmbTweakEnabled(boolean value) { VBVMouseTweakRules.setRmbTweak(value); }
    public static void setLmbTweakWithItemEnabled(boolean value) { VBVMouseTweakRules.setLmbTweakWithItem(value); }
    public static void setLmbTweakWithoutItemEnabled(boolean value) { VBVMouseTweakRules.setLmbTweakWithoutItem(value); }
    public static void setWheelTweakEnabled(boolean value) { VBVMouseTweakRules.setWheelTweak(value); }
    public static void setWheelSearchOrder(int value) { VBVMouseTweakRules.setWheelSearchOrder(value); }
    public static void setWheelScrollDirection(int value) { VBVMouseTweakRules.setWheelScrollDirection(value); }
    public static void cycleWheelSearchOrder() { VBVMouseTweakRules.cycleWheelSearchOrder(); }
    public static void cycleWheelScrollDirection() { VBVMouseTweakRules.cycleWheelScrollDirection(); }

    public static boolean anyEnabled() { return VBVMouseTweakRules.anyEnabled(); }
    public static void setAll(boolean enabled) { VBVMouseTweakRules.setAll(enabled); }

    /**
     * Kept so the mods screen still understands the old two names. Quick move is on when either
     * left-drag helper is on; even dragging is the vanilla behaviour that is left when the helper
     * with a held item is off.
     */
    public static boolean isQuickMoveEnabled() {
        return VBVMouseTweakRules.lmbTweakWithItem() || VBVMouseTweakRules.lmbTweakWithoutItem();
    }

    public static boolean isDragEvenlyEnabled() {
        return !VBVMouseTweakRules.lmbTweakWithItem();
    }

    /** Called by the container screen after its own widgets declined the click. */
    public static void onMouseClicked(AbstractContainerScreen<?> screen, MouseButtonEvent event) {
        dragButton = -1;
        lastSlot = -1;
        dragOwned = false;
        if (screen == null || event == null) {
            return;
        }
        int button = tweakButton(event);
        if (button < 0) {
            return;
        }
        int slot = screen.vbvTweakSlotAt(event.x(), event.y());
        if (slot >= 0) {
            dragButton = button;
            lastSlot = slot;
        }
    }

    /**
     * Runs before the vanilla drag logic. True means Mouse Tweaks owns this drag, so vanilla must
     * not also distribute the held stack.
     */
    public static boolean onMouseDragged(AbstractContainerScreen<?> screen, MouseButtonEvent event) {
        if (screen == null || event == null || dragButton < 0) {
            return false;
        }
        if (tweakButton(event) != dragButton) {
            resetDrag();
            return false;
        }
        AbstractContainerMenu menu = screen.vbvTweakMenu();
        if (menu == null) {
            resetDrag();
            return false;
        }
        int slot = screen.vbvTweakSlotAt(event.x(), event.y());
        if (slot < 0 || slot >= menu.slots.size()) {
            lastSlot = -1;
            return dragOwned;
        }
        boolean carriedEmpty = menu.getCarried().isEmpty();
        boolean shiftDown = event.hasShiftDown();
        boolean owns = VBVMouseTweakRules.ownsDrag(dragButton, carriedEmpty, shiftDown);
        if (!owns && !dragOwned) {
            return false;
        }
        if (slot == lastSlot) {
            return true;
        }
        lastSlot = slot;
        ItemStack carried = menu.getCarried();
        ItemStack inSlot = menu.getSlot(slot).getItem();
        boolean sameItem = !carriedEmpty && !inSlot.isEmpty()
            && ItemStack.isSameItemSameComponents(carried, inSlot);
        switch (VBVMouseTweakRules.dragAction(dragButton, carriedEmpty, shiftDown, sameItem)) {
            case PLACE_ONE:
                screen.vbvTweakClick(slot, 1, false);
                break;
            case PICK_SAME:
                screen.vbvTweakClick(slot, 0, false);
                break;
            case QUICK_MOVE:
                screen.vbvTweakClick(slot, 0, true);
                break;
            default:
                return dragOwned || owns;
        }
        dragOwned = true;
        return true;
    }

    /** Runs before the vanilla release. True skips vanilla's release click and its drag clean-up. */
    public static boolean onMouseReleased(AbstractContainerScreen<?> screen, MouseButtonEvent event) {
        boolean owned = dragOwned;
        resetDrag();
        if (owned) {
            if (screen != null) {
                screen.vbvTweakEndDrag();
            }
            return true;
        }
        return false;
    }

    /**
     * One wheel notch moves one item between the hovered slot and the other inventory. The three
     * clicks are ordinary pick-up clicks, so the server sees a normal player action.
     */
    public static boolean onMouseScrolled(AbstractContainerScreen<?> screen, double mouseX, double mouseY,
                                          double scrollY) {
        if (screen == null || scrollY == 0.0D || !VBVMouseTweakRules.wheelTweak()) {
            return false;
        }
        AbstractContainerMenu menu = screen.vbvTweakMenu();
        int hovered = screen.vbvTweakSlotAt(mouseX, mouseY);
        if (menu == null || hovered < 0 || hovered >= menu.slots.size() || !menu.getCarried().isEmpty()) {
            return false;
        }
        List<Integer> other = otherSlots(menu, hovered);
        if (other.isEmpty()) {
            return false;
        }
        boolean otherAbove = otherAbove(menu, hovered, other);
        if (VBVMouseTweakRules.wheelPushes(scrollY, otherAbove)) {
            pushOne(screen, menu, hovered, other);
        } else {
            pullOne(screen, menu, hovered, other);
        }
        // The wheel belongs to the tweak while it hovers a slot, even when nothing could move.
        return true;
    }

    private static void resetDrag() {
        dragButton = -1;
        lastSlot = -1;
        dragOwned = false;
    }

    /**
     * Maps a 26.4.1 mouse event (1 = left, 3 = right) to the tweak's own 0 = left, 1 = right
     * button numbers used by {@link VBVMouseTweakRules}. Other buttons return -1.
     */
    private static int tweakButton(MouseButtonEvent event) {
        if (event.isLeftMouse()) {
            return 0;
        }
        if (event.isRightMouse()) {
            return 1;
        }
        return -1;
    }

    /** The slots of the inventory the hovered slot does not belong to, in the configured order. */
    private static List<Integer> otherSlots(AbstractContainerMenu menu, int hovered) {
        List<Integer> found = new ArrayList<>();
        Slot hoveredSlot = menu.getSlot(hovered);
        Inventory inventory = playerInventory();
        boolean hoveredInPlayer = hoveredSlot.container == inventory;
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            if (i == hovered || !slot.isActive()) {
                continue;
            }
            boolean inPlayer = slot.container == inventory;
            if (!VBVMouseTweakRules.otherSide(hoveredInPlayer, inPlayer)) {
                continue;
            }
            // Only the hotbar and the 27 main slots take wheel moves; armor, offhand and the
            // crafting grid stay out of it, as in the original mod.
            if (inPlayer && !VBVMouseTweakRules.playerStorageSlot(slot.getContainerSlot())) {
                continue;
            }
            found.add(i);
        }
        List<Integer> ordered = new ArrayList<>(found.size());
        int order = VBVMouseTweakRules.wheelSearchOrder();
        for (int i = 0; i < found.size(); i++) {
            int index = VBVMouseTweakRules.wheelSlot(i, found.size(), order);
            ordered.add(found.get(index));
        }
        return ordered;
    }

    private static boolean otherAbove(AbstractContainerMenu menu, int hovered, List<Integer> other) {
        int total = 0;
        for (int index : other) {
            total += menu.getSlot(index).y;
        }
        return total / other.size() < menu.getSlot(hovered).y;
    }

    private static boolean pushOne(AbstractContainerScreen<?> screen, AbstractContainerMenu menu, int hovered,
                                   List<Integer> other) {
        Slot hoveredSlot = menu.getSlot(hovered);
        ItemStack stack = hoveredSlot.getItem();
        if (stack.isEmpty()) {
            return false;
        }
        for (int index : other) {
            Slot target = menu.getSlot(index);
            ItemStack existing = target.getItem();
            boolean sameItem = !existing.isEmpty() && ItemStack.isSameItemSameComponents(existing, stack);
            if (!target.mayPlace(stack)) {
                continue;
            }
            if (!VBVMouseTweakRules.accepts(existing.getCount(), target.getMaxStackSize(stack), sameItem)) {
                continue;
            }
            // Pick the stack up, put one item into the target, then put the remainder back.
            screen.vbvTweakClick(hovered, 0, false);
            screen.vbvTweakClick(index, 1, false);
            screen.vbvTweakClick(hovered, 0, false);
            return true;
        }
        return false;
    }

    private static boolean pullOne(AbstractContainerScreen<?> screen, AbstractContainerMenu menu, int hovered,
                                   List<Integer> other) {
        Slot hoveredSlot = menu.getSlot(hovered);
        ItemStack existing = hoveredSlot.getItem();
        Minecraft minecraft = Minecraft.getInstance();
        for (int index : other) {
            Slot source = menu.getSlot(index);
            ItemStack stack = source.getItem();
            if (stack.isEmpty()) {
                continue;
            }
            if (minecraft.player != null && !source.mayPickup(minecraft.player)) {
                continue;
            }
            if (!hoveredSlot.mayPlace(stack)) {
                continue;
            }
            boolean sameItem = !existing.isEmpty() && ItemStack.isSameItemSameComponents(existing, stack);
            if (!existing.isEmpty() && !sameItem) {
                continue;
            }
            if (!VBVMouseTweakRules.accepts(existing.getCount(), hoveredSlot.getMaxStackSize(stack), sameItem)) {
                continue;
            }
            // Pick the source up, drop one item into the hovered slot, then return the remainder.
            screen.vbvTweakClick(index, 0, false);
            screen.vbvTweakClick(hovered, 1, false);
            screen.vbvTweakClick(index, 0, false);
            return true;
        }
        return false;
    }

    private static Inventory playerInventory() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.player == null ? null : minecraft.player.getInventory();
    }
}

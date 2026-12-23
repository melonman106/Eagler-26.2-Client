package com.melonman106.vbvclient;

/**
 * The decisions behind the Mouse Tweaks port, kept free of game classes so plain-JVM tests can
 * cover them.
 *
 * <p>The names and the defaults are the ones from the Mouse Tweaks config file, so a player who
 * knows the mod finds the same switches here: {@code RMBTweak}, {@code LMBTweakWithItem},
 * {@code LMBTweakWithoutItem}, {@code WheelTweak}, {@code WheelSearchOrder} and
 * {@code WheelScrollDirection}.</p>
 */
public final class VBVMouseTweakRules {
    /** Scroll down pushes items into the other inventory, scroll up pulls them. */
    public static final int SCROLL_DEFAULT = 0;
    /** The default actions are swapped. */
    public static final int SCROLL_INVERTED = 1;
    /** Up pushes when the other inventory sits above the slot, and pulls when it is below. */
    public static final int SCROLL_POSITION_AWARE = 2;
    public static final int DIRECTION_COUNT = 3;

    /** Search the other inventory from its last slot to its first one. */
    public static final int ORDER_LAST_TO_FIRST = 1;
    /** Search the other inventory from its first slot to its last one. */
    public static final int ORDER_FIRST_TO_LAST = 0;

    /** What a drag over a slot should do. */
    public enum DragAction {
        /** No Mouse Tweaks action; vanilla handling continues. */
        NONE,
        /** Right-drag: put one item from the held stack into the slot. */
        PLACE_ONE,
        /** Left-drag with an item: pick up the matching stack in this slot. */
        PICK_SAME,
        /** Shift-drag: quick-move the slot. */
        QUICK_MOVE
    }

    private static boolean rmbTweak = true;
    private static boolean lmbTweakWithItem = true;
    private static boolean lmbTweakWithoutItem = true;
    private static boolean wheelTweak = true;
    private static int wheelSearchOrder = ORDER_LAST_TO_FIRST;
    private static int wheelScrollDirection = SCROLL_DEFAULT;

    private VBVMouseTweakRules() {}

    /** Applies saved settings; the numbers are clamped to the values the mod accepts. */
    public static void load(boolean rmb, boolean withItem, boolean withoutItem, boolean wheel,
                            int searchOrder, int scrollDirection) {
        rmbTweak = rmb;
        lmbTweakWithItem = withItem;
        lmbTweakWithoutItem = withoutItem;
        wheelTweak = wheel;
        wheelSearchOrder = searchOrder == ORDER_FIRST_TO_LAST ? ORDER_FIRST_TO_LAST : ORDER_LAST_TO_FIRST;
        wheelScrollDirection = scrollDirection < 0 || scrollDirection >= DIRECTION_COUNT
            ? SCROLL_DEFAULT : scrollDirection;
    }

    public static boolean rmbTweak() { return rmbTweak; }
    public static boolean lmbTweakWithItem() { return lmbTweakWithItem; }
    public static boolean lmbTweakWithoutItem() { return lmbTweakWithoutItem; }
    public static boolean wheelTweak() { return wheelTweak; }
    public static int wheelSearchOrder() { return wheelSearchOrder; }
    public static int wheelScrollDirection() { return wheelScrollDirection; }

    public static void setRmbTweak(boolean value) { rmbTweak = value; }
    public static void setLmbTweakWithItem(boolean value) { lmbTweakWithItem = value; }
    public static void setLmbTweakWithoutItem(boolean value) { lmbTweakWithoutItem = value; }
    public static void setWheelTweak(boolean value) { wheelTweak = value; }

    public static void setWheelSearchOrder(int value) {
        wheelSearchOrder = value == ORDER_FIRST_TO_LAST ? ORDER_FIRST_TO_LAST : ORDER_LAST_TO_FIRST;
    }

    public static void setWheelScrollDirection(int value) {
        wheelScrollDirection = value < 0 || value >= DIRECTION_COUNT ? SCROLL_DEFAULT : value;
    }

    public static void cycleWheelSearchOrder() {
        wheelSearchOrder = wheelSearchOrder == ORDER_LAST_TO_FIRST ? ORDER_FIRST_TO_LAST : ORDER_LAST_TO_FIRST;
    }

    public static void cycleWheelScrollDirection() {
        wheelScrollDirection = (wheelScrollDirection + 1) % DIRECTION_COUNT;
    }

    /** True when at least one Mouse Tweaks switch is on. */
    public static boolean anyEnabled() {
        return rmbTweak || lmbTweakWithItem || lmbTweakWithoutItem || wheelTweak;
    }

    public static void setAll(boolean enabled) {
        rmbTweak = enabled;
        lmbTweakWithItem = enabled;
        lmbTweakWithoutItem = enabled;
        wheelTweak = enabled;
    }

    /**
     * The mod's "very similar to the standard dragging mechanic" rule:
     * <ul>
     *   <li>right-drag with a held stack puts one item into every slot it enters, again and again;</li>
     *   <li>left-drag with a held stack picks up matching stacks, or quick-moves them with Shift;</li>
     *   <li>left-drag with Shift and an empty cursor quick-moves every slot it enters.</li>
     * </ul>
     *
     * @param button       0 for the left button, 1 for the right one
     * @param carriedEmpty true when no stack is on the cursor
     * @param shiftDown    true while Shift is held
     * @param sameItem     true when the slot holds the same item as the cursor
     */
    public static DragAction dragAction(int button, boolean carriedEmpty, boolean shiftDown, boolean sameItem) {
        if (button == 1) {
            return rmbTweak && !carriedEmpty ? DragAction.PLACE_ONE : DragAction.NONE;
        }
        if (button != 0) {
            return DragAction.NONE;
        }
        if (carriedEmpty) {
            return shiftDown && lmbTweakWithoutItem ? DragAction.QUICK_MOVE : DragAction.NONE;
        }
        if (!lmbTweakWithItem || !sameItem) {
            return DragAction.NONE;
        }
        return shiftDown ? DragAction.QUICK_MOVE : DragAction.PICK_SAME;
    }

    /**
     * True when the drag belongs to Mouse Tweaks, so vanilla's even distribution must not also run.
     * Vanilla's right-drag is replaced by {@code RMBTweak}; a left-drag with a held stack is owned by
     * {@code LMBTweakWithItem}, and a Shift-drag with an empty cursor by {@code LMBTweakWithoutItem}.
     */
    public static boolean ownsDrag(int button, boolean carriedEmpty, boolean shiftDown) {
        if (button == 1) {
            return rmbTweak;
        }
        if (button != 0) {
            return false;
        }
        return carriedEmpty ? shiftDown && lmbTweakWithoutItem : lmbTweakWithItem;
    }

    /**
     * Whether a wheel notch pushes items into the other inventory or pulls them from it.
     *
     * @param scrollY    positive for scroll up, negative for scroll down
     * @param otherAbove true when the other inventory is above the hovered slot
     */
    public static boolean wheelPushes(double scrollY, boolean otherAbove) {
        if (scrollY == 0.0D) {
            return false;
        }
        boolean up = scrollY > 0.0D;
        switch (wheelScrollDirection) {
            case SCROLL_INVERTED:
                return up;
            case SCROLL_POSITION_AWARE:
                return up == otherAbove;
            default:
                return !up;
        }
    }

    /** Position in the other inventory to try, following the configured search order. */
    public static int wheelSlot(int attempt, int slotCount, int searchOrder) {
        if (slotCount <= 0) {
            return -1;
        }
        int index = attempt % slotCount;
        return searchOrder == ORDER_FIRST_TO_LAST ? index : slotCount - 1 - index;
    }

    /** True when a slot belongs to the other inventory, not the one the hovered slot is in. */
    public static boolean otherSide(boolean hoveredInPlayer, boolean slotInPlayer) {
        return hoveredInPlayer != slotInPlayer;
    }

    /** The hotbar and the 27 main inventory slots are 0-35; armor, offhand and crafting stay out. */
    public static boolean playerStorageSlot(int containerSlot) {
        return containerSlot >= 0 && containerSlot <= 35;
    }

    /** True when a slot can take one more item: it is empty, or it holds the same item with room. */
    public static boolean accepts(int existingCount, int maxStack, boolean sameItem) {
        if (existingCount <= 0) {
            return true;
        }
        return sameItem && maxStack > 0 && existingCount < maxStack;
    }

}

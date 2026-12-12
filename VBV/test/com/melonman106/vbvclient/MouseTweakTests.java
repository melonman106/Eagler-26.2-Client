package com.melonman106.vbvclient;

/**
 * Plain-JVM checks for the Mouse Tweaks rules. The class under test imports no game type, so the
 * four interaction rules can be checked without the Minecraft tree:
 * {@code VBV/test/run-vbv-core-tests.sh}.
 */
public final class MouseTweakTests {
    private static int checks;
    private static int failures;

    private MouseTweakTests() {}

    public static void main(String[] args) {
        defaults();
        rightDrag();
        leftDragWithItem();
        leftDragWithoutItem();
        ownership();
        wheelDirection();
        wheelOrder();
        capacity();
        otherInventory();
        clampedSettings();
        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }

    private static void defaults() {
        VBVMouseTweakRules.load(true, true, true, true, 1, 0);
        check(VBVMouseTweakRules.rmbTweak(), "RMBTweak defaults to 1");
        check(VBVMouseTweakRules.lmbTweakWithItem(), "LMBTweakWithItem defaults to 1");
        check(VBVMouseTweakRules.lmbTweakWithoutItem(), "LMBTweakWithoutItem defaults to 1");
        check(VBVMouseTweakRules.wheelTweak(), "WheelTweak defaults to 1");
        check(VBVMouseTweakRules.wheelSearchOrder() == 1, "WheelSearchOrder defaults to 1");
        check(VBVMouseTweakRules.wheelScrollDirection() == 0, "WheelScrollDirection defaults to 0");
        check(VBVMouseTweakRules.anyEnabled(), "the mod reads as on by default");
    }

    private static void rightDrag() {
        VBVMouseTweakRules.load(true, true, true, true, 1, 0);
        check(VBVMouseTweakRules.dragAction(1, false, false, false) == VBVMouseTweakRules.DragAction.PLACE_ONE,
            "right-drag with a held stack places one item");
        check(VBVMouseTweakRules.dragAction(1, true, false, false) == VBVMouseTweakRules.DragAction.NONE,
            "right-drag with an empty cursor does nothing");
        check(VBVMouseTweakRules.dragAction(1, false, true, false) == VBVMouseTweakRules.DragAction.PLACE_ONE,
            "Shift does not change right-drag placement");
        VBVMouseTweakRules.setRmbTweak(false);
        check(VBVMouseTweakRules.dragAction(1, false, false, false) == VBVMouseTweakRules.DragAction.NONE,
            "RMBTweak=0 turns right-drag placement off");
        VBVMouseTweakRules.setRmbTweak(true);
    }

    private static void leftDragWithItem() {
        VBVMouseTweakRules.load(true, true, true, true, 1, 0);
        check(VBVMouseTweakRules.dragAction(0, false, false, true) == VBVMouseTweakRules.DragAction.PICK_SAME,
            "left-drag picks up a matching stack");
        check(VBVMouseTweakRules.dragAction(0, false, true, true) == VBVMouseTweakRules.DragAction.QUICK_MOVE,
            "Shift-left-drag quick-moves a matching stack");
        check(VBVMouseTweakRules.dragAction(0, false, false, false) == VBVMouseTweakRules.DragAction.NONE,
            "a different item is left alone");
        check(VBVMouseTweakRules.dragAction(0, false, true, false) == VBVMouseTweakRules.DragAction.NONE,
            "Shift does not quick-move a different item");
        VBVMouseTweakRules.setLmbTweakWithItem(false);
        check(VBVMouseTweakRules.dragAction(0, false, false, true) == VBVMouseTweakRules.DragAction.NONE,
            "LMBTweakWithItem=0 turns the matching pick-up off");
        VBVMouseTweakRules.setLmbTweakWithItem(true);
    }

    private static void leftDragWithoutItem() {
        VBVMouseTweakRules.load(true, true, true, true, 1, 0);
        check(VBVMouseTweakRules.dragAction(0, true, true, false) == VBVMouseTweakRules.DragAction.QUICK_MOVE,
            "Shift-drag with an empty cursor quick-moves");
        check(VBVMouseTweakRules.dragAction(0, true, false, false) == VBVMouseTweakRules.DragAction.NONE,
            "a plain left-drag stays vanilla");
        VBVMouseTweakRules.setLmbTweakWithoutItem(false);
        check(VBVMouseTweakRules.dragAction(0, true, true, false) == VBVMouseTweakRules.DragAction.NONE,
            "LMBTweakWithoutItem=0 turns Shift-drag off");
        VBVMouseTweakRules.setLmbTweakWithoutItem(true);
    }

    private static void ownership() {
        VBVMouseTweakRules.load(true, true, true, true, 1, 0);
        check(VBVMouseTweakRules.ownsDrag(1, false, false), "right-drag is owned while RMBTweak is on");
        check(VBVMouseTweakRules.ownsDrag(0, false, false), "left-drag with an item is owned");
        check(VBVMouseTweakRules.ownsDrag(0, true, true), "Shift-drag with an empty cursor is owned");
        check(!VBVMouseTweakRules.ownsDrag(0, true, false), "a plain empty-cursor drag is not owned");
        VBVMouseTweakRules.setRmbTweak(false);
        check(!VBVMouseTweakRules.ownsDrag(1, false, false), "right-drag is vanilla with RMBTweak=0");
        VBVMouseTweakRules.setRmbTweak(true);
    }

    private static void wheelDirection() {
        VBVMouseTweakRules.load(true, true, true, true, 1, 0);
        check(VBVMouseTweakRules.wheelPushes(-1.0D, false), "default: scroll down pushes");
        check(!VBVMouseTweakRules.wheelPushes(1.0D, true), "default: scroll up pulls");
        VBVMouseTweakRules.setWheelScrollDirection(1);
        check(!VBVMouseTweakRules.wheelPushes(-1.0D, false), "WheelScrollDirection=1: scroll down pulls");
        check(VBVMouseTweakRules.wheelPushes(1.0D, false), "WheelScrollDirection=1: scroll up pushes");
        VBVMouseTweakRules.setWheelScrollDirection(2);
        check(VBVMouseTweakRules.wheelPushes(1.0D, true), "direction 2: up pushes when the other inventory is above");
        check(!VBVMouseTweakRules.wheelPushes(1.0D, false), "direction 2: up pulls when it is below");
        check(!VBVMouseTweakRules.wheelPushes(-1.0D, true), "direction 2: down pulls when it is above");
        check(VBVMouseTweakRules.wheelPushes(-1.0D, false), "direction 2: down pushes when it is below");
        VBVMouseTweakRules.setWheelScrollDirection(0);
        check(!VBVMouseTweakRules.wheelPushes(0.0D, false), "a zero scroll does nothing");
        check(VBVMouseTweakRules.wheelScrollDirection() == 0, "direction cycles back to 0");
        VBVMouseTweakRules.cycleWheelScrollDirection();
        check(VBVMouseTweakRules.wheelScrollDirection() == 1, "direction cycles to 1");
        VBVMouseTweakRules.cycleWheelScrollDirection();
        check(VBVMouseTweakRules.wheelScrollDirection() == 2, "direction cycles to 2");
        VBVMouseTweakRules.cycleWheelScrollDirection();
    }

    private static void wheelOrder() {
        check(VBVMouseTweakRules.wheelSlot(0, 3, 0) == 0, "search order 0 starts at the first slot");
        check(VBVMouseTweakRules.wheelSlot(1, 3, 0) == 1, "search order 0 moves forward");
        check(VBVMouseTweakRules.wheelSlot(2, 3, 0) == 2, "search order 0 reaches the last slot");
        check(VBVMouseTweakRules.wheelSlot(0, 3, 1) == 2, "search order 1 starts at the last slot");
        check(VBVMouseTweakRules.wheelSlot(1, 3, 1) == 1, "search order 1 moves back");
        check(VBVMouseTweakRules.wheelSlot(2, 3, 1) == 0, "search order 1 reaches the first slot");
        check(VBVMouseTweakRules.wheelSlot(0, 0, 1) == -1, "an empty inventory has no slot");
        VBVMouseTweakRules.cycleWheelSearchOrder();
        check(VBVMouseTweakRules.wheelSearchOrder() == 0, "WheelSearchOrder cycles 1 to 0");
        VBVMouseTweakRules.cycleWheelSearchOrder();
        check(VBVMouseTweakRules.wheelSearchOrder() == 1, "WheelSearchOrder cycles 0 to 1");
    }

    private static void capacity() {
        check(VBVMouseTweakRules.accepts(0, 64, false), "an empty slot accepts any item");
        check(VBVMouseTweakRules.accepts(10, 64, true), "a matching stack with room accepts one");
        check(!VBVMouseTweakRules.accepts(64, 64, true), "a full stack accepts nothing");
        check(!VBVMouseTweakRules.accepts(10, 64, false), "a different item accepts nothing");
        check(!VBVMouseTweakRules.accepts(1, 0, true), "a zero stack limit accepts nothing");
    }

    private static void otherInventory() {
        check(VBVMouseTweakRules.otherSide(false, true), "a player slot is the other inventory of a block slot");
        check(VBVMouseTweakRules.otherSide(true, false), "a block slot is the other inventory of a player slot");
        check(!VBVMouseTweakRules.otherSide(true, true), "another player slot is not the other inventory");
        check(!VBVMouseTweakRules.otherSide(false, false), "another block slot is not the other inventory");
        check(VBVMouseTweakRules.playerStorageSlot(0), "hotbar slot 0 is storage");
        check(VBVMouseTweakRules.playerStorageSlot(35), "main slot 35 is storage");
        check(!VBVMouseTweakRules.playerStorageSlot(36), "armor slot 36 is not storage");
        check(!VBVMouseTweakRules.playerStorageSlot(-1), "an invalid slot is not storage");
    }

    private static void clampedSettings() {
        VBVMouseTweakRules.load(true, true, true, true, 7, -3);
        check(VBVMouseTweakRules.wheelSearchOrder() == 1, "an unknown search order falls back to 1");
        check(VBVMouseTweakRules.wheelScrollDirection() == 0, "an unknown scroll direction falls back to 0");
        VBVMouseTweakRules.setWheelScrollDirection(9);
        check(VBVMouseTweakRules.wheelScrollDirection() == 0, "a saved direction above 2 falls back to 0");
        VBVMouseTweakRules.setAll(false);
        check(!VBVMouseTweakRules.anyEnabled(), "turning the mod off turns every switch off");
        VBVMouseTweakRules.setAll(true);
        check(VBVMouseTweakRules.anyEnabled(), "turning the mod on turns every switch on");
        VBVMouseTweakRules.load(true, true, true, true, 1, 0);
    }
}

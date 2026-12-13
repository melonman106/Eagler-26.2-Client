package com.melonman106.vbvclient;

/**
 * Which layout the main menu uses. {@link #NORMAL} is the left-aligned VBV menu that has always
 * been the title screen; {@link #BEDROCK} is the console-style menu with light grey buttons on the
 * left, the player on the right and Social / Dressing Room in the corners. Both screens draw the
 * same panorama. The choice is stored by {@link VBVConfigStore} as "menu.style" and toggled from
 * Options &gt; Modded Settings &gt; UI.
 */
public final class VBVMenuStyle {
    public static final int NORMAL = 0;
    public static final int BEDROCK = 1;

    private static final String[] NAMES = { "Normal", "Bedrock" };

    private static int style = NORMAL;

    private VBVMenuStyle() {}

    /** Used by VBVConfigStore when loading; out-of-range values fall back to Normal. */
    public static void load(int value) {
        style = value == BEDROCK ? BEDROCK : NORMAL;
    }

    public static int get() {
        return style;
    }

    public static boolean isBedrock() {
        return style == BEDROCK;
    }

    public static String name() {
        return NAMES[style];
    }

    /** Flips to the other layout for the next title-screen visit. */
    public static void cycle() {
        style = style == NORMAL ? BEDROCK : NORMAL;
    }
}

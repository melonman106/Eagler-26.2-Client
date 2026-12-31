package com.melonman106.vbvclient;

import net.minecraft.client.input.KeyEvent;

/**
 * The configurable VBV client hotkeys.
 *
 * <p>Every VBV hotkey is a plain GLFW key code kept in {@link VBVConfigStore}, so the player can
 * change it in Options &gt; Modded Settings &gt; Keybinds... The Mods and World Map keys are read by the
 * generated {@code KeyboardHandler} hook; the Zoom, Gamma, Voice mute and Voice chat menu keys are
 * pushed into their native {@code KeyMapping} objects by {@link VBVExtraFeatures#applyConfiguredBindings()};
 * the Schematics key and the ghost toggle are polled in the client tick by {@link VBVLitematica#tick}.</p>
 *
 * <p>Eaglercraft 26.4.1 identifies a key by its SDL HID scancode: {@code KeyEvent.key()}, the
 * {@code KeyMapping} bindings and {@code InputConstants.isKeyDown(int)} all use scancodes, not
 * GLFW key codes. {@link #sdlScancode(int)} and {@link #glfwFromScancode(int)} are the only places
 * that translate between the saved GLFW code and the 26.4.1 key code.</p>
 */
public final class VBVKeybinds {
    public static final int MODS = 0;
    public static final int MAP = 1;
    public static final int ZOOM = 2;
    public static final int GAMMA = 3;
    public static final int SORT = 4;
    public static final int VOICE = 5;
    public static final int SCHEMATIC = 6;
    public static final int GHOST = 7;
    public static final int VOICE_MENU = 8;
    public static final int COUNT = 9;

    public static final int DEFAULT_MODS = 86;   // V
    public static final int DEFAULT_MAP = 77;    // M
    public static final int DEFAULT_ZOOM = 67;   // C
    public static final int DEFAULT_GAMMA = 71;  // G
    public static final int DEFAULT_SORT = 82;   // R
    public static final int DEFAULT_VOICE = 66;  // B
    // N, not L: L is vanilla's Advancements key, and N is free in both vanilla and VBV.
    public static final int DEFAULT_SCHEMATIC = 78; // N
    public static final int DEFAULT_GHOST = 72;  // H
    // J, not V: V is the default Mods menu key, and J is free in both vanilla and VBV.
    public static final int DEFAULT_VOICE_MENU = 74; // J

    /** Bounds of GLFW key codes; only codes with a 26.4.1 SDL scancode are accepted as bindings. */
    public static final int MIN_CODE = 32;
    public static final int MAX_CODE = 348;

    private static final String[] NAMES = { "Mods menu", "World map", "Zoom", "Gamma", "Sort inventory", "Voice mute",
        "Schematics", "Ghost toggle", "Voice chat menu" };
    private static final int[] DEFAULTS = { DEFAULT_MODS, DEFAULT_MAP, DEFAULT_ZOOM, DEFAULT_GAMMA, DEFAULT_SORT, DEFAULT_VOICE,
        DEFAULT_SCHEMATIC, DEFAULT_GHOST, DEFAULT_VOICE_MENU };
    private static final int[] CODES = DEFAULTS.clone();

    /**
     * GLFW key code to SDL HID scancode pairs. They mirror the browser key registrations in
     * Eaglercraft 26.4.1's {@code KeyboardConstants}, so a saved GLFW code selects the same
     * physical key. Keys that Eaglercraft receives no browser event for (Print Screen, F13-F25,
     * Super, Menu, World 1/2) are not in the table and are not accepted as bindings.
     */
    private static final int[] GLFW_TO_SDL_PAIRS = {
        32, 44, 39, 52, 44, 54, 45, 45, 46, 55, 47, 56,
        48, 39, 49, 30, 50, 31, 51, 32, 52, 33, 53, 34,
        54, 35, 55, 36, 56, 37, 57, 38, 59, 51, 61, 46,
        65, 4, 66, 5, 67, 6, 68, 7, 69, 8, 70, 9,
        71, 10, 72, 11, 73, 12, 74, 13, 75, 14, 76, 15,
        77, 16, 78, 17, 79, 18, 80, 19, 81, 20, 82, 21,
        83, 22, 84, 23, 85, 24, 86, 25, 87, 26, 88, 27,
        89, 28, 90, 29, 91, 47, 92, 49, 93, 48, 96, 53,
        256, 41, 257, 40, 258, 43, 259, 42, 260, 73, 261, 76,
        262, 79, 263, 80, 264, 81, 265, 82, 266, 75, 267, 78,
        268, 74, 269, 77, 280, 57, 281, 71, 282, 83, 284, 72,
        290, 58, 291, 59, 292, 60, 293, 61, 294, 62, 295, 63,
        296, 64, 297, 65, 298, 66, 299, 67, 300, 68, 301, 69,
        320, 98, 321, 89, 322, 90, 323, 91, 324, 92, 325, 93,
        326, 94, 327, 95, 328, 96, 329, 97, 330, 99, 331, 84,
        332, 85, 333, 86, 334, 87, 335, 88, 336, 103, 340, 225,
        341, 224, 342, 226, 344, 229, 345, 228, 346, 230
    };
    private static final int[] GLFW_TO_SDL = new int[MAX_CODE + 1];
    private static final int[] SDL_TO_GLFW = new int[256];

    static {
        for (int i = 0; i + 1 < GLFW_TO_SDL_PAIRS.length; i += 2) {
            int glfw = GLFW_TO_SDL_PAIRS[i];
            int sdl = GLFW_TO_SDL_PAIRS[i + 1];
            GLFW_TO_SDL[glfw] = sdl;
            SDL_TO_GLFW[sdl] = glfw;
        }
    }

    private VBVKeybinds() {}

    /** Restores every key from saved settings, falling back to the default for anything invalid. */
    public static void load(int modsCode, int mapCode, int zoomCode, int gammaCode, int sortCode, int voiceCode,
                            int schematicCode, int ghostCode, int voiceMenuCode) {
        CODES[MODS] = valid(modsCode, DEFAULT_MODS);
        CODES[MAP] = valid(mapCode, DEFAULT_MAP);
        CODES[ZOOM] = valid(zoomCode, DEFAULT_ZOOM);
        CODES[GAMMA] = valid(gammaCode, DEFAULT_GAMMA);
        CODES[SORT] = valid(sortCode, DEFAULT_SORT);
        CODES[VOICE] = valid(voiceCode, DEFAULT_VOICE);
        CODES[SCHEMATIC] = valid(schematicCode, DEFAULT_SCHEMATIC);
        CODES[GHOST] = valid(ghostCode, DEFAULT_GHOST);
        CODES[VOICE_MENU] = valid(voiceMenuCode, DEFAULT_VOICE_MENU);
    }

    public static int code(int action) {
        return CODES[checked(action)];
    }

    public static void set(int action, int keyCode) {
        CODES[checked(action)] = valid(keyCode, DEFAULTS[checked(action)]);
    }

    public static void resetAll() {
        System.arraycopy(DEFAULTS, 0, CODES, 0, CODES.length);
    }

    /** Display name of an action, such as "World map". */
    public static String name(int action) {
        return NAMES[checked(action)];
    }

    /** "Mods menu: V", used by the keybind screen and the settings button. */
    public static String label(int action) {
        return NAMES[checked(action)] + ": " + keyName(code(action));
    }

    /** SDL HID scancode for the saved GLFW key of an action, or 0 when the key is not mapped. */
    public static int actionScancode(int action) {
        return sdlScancode(CODES[checked(action)]);
    }

    /** SDL HID scancode used by 26.4.1 keyboard events for a GLFW key code, or 0 when unknown. */
    public static int sdlScancode(int glfwKey) {
        return glfwKey >= 0 && glfwKey <= MAX_CODE ? GLFW_TO_SDL[glfwKey] : 0;
    }

    /** GLFW key code for a 26.4.1 keyboard event key (SDL HID scancode), or 0 when unknown. */
    public static int glfwFromScancode(int scancode) {
        return scancode > 0 && scancode < SDL_TO_GLFW.length ? SDL_TO_GLFW[scancode] : 0;
    }

    /** True when the event is the configured Mods-menu key. */
    public static boolean mods(KeyEvent event) {
        return matches(MODS, event);
    }

    /** True when the event is the configured world-map key. */
    public static boolean map(KeyEvent event) {
        return matches(MAP, event);
    }

    /** True when the event is the configured key of an action. */
    public static boolean matches(int action, KeyEvent event) {
        int scancode = actionScancode(action);
        return event != null && scancode != 0 && event.key() == scancode;
    }

    /** Readable name for a GLFW key code, short enough to fit in a button. */
    public static String keyName(int keyCode) {
        if (keyCode >= 65 && keyCode <= 90) return String.valueOf((char) keyCode);
        if (keyCode >= 48 && keyCode <= 57) return String.valueOf((char) keyCode);
        if (keyCode >= 290 && keyCode <= 313) return "F" + (keyCode - 289);
        switch (keyCode) {
            case 32: return "Space";
            case 39: return "Apostrophe";
            case 44: return "Comma";
            case 45: return "Minus";
            case 46: return "Period";
            case 47: return "Slash";
            case 59: return "Semicolon";
            case 61: return "Equals";
            case 91: return "Left Bracket";
            case 92: return "Backslash";
            case 93: return "Right Bracket";
            case 96: return "Grave";
            case 257: return "Enter";
            case 258: return "Tab";
            case 259: return "Backspace";
            case 261: return "Delete";
            case 262: return "Right";
            case 263: return "Left";
            case 264: return "Down";
            case 265: return "Up";
            case 266: return "Page Up";
            case 267: return "Page Down";
            case 268: return "Home";
            case 269: return "End";
            case 280: return "Caps Lock";
            case 340: return "Left Shift";
            case 341: return "Left Ctrl";
            case 342: return "Left Alt";
            case 344: return "Right Shift";
            case 345: return "Right Ctrl";
            case 346: return "Right Alt";
            default: return "Key " + keyCode;
        }
    }

    private static int checked(int action) {
        if (action < 0 || action >= CODES.length) {
            throw new IllegalArgumentException("Unknown VBV keybind action: " + action);
        }
        return action;
    }

    private static int valid(int keyCode, int fallback) {
        if (keyCode < MIN_CODE || keyCode > MAX_CODE || GLFW_TO_SDL[keyCode] == 0) {
            return fallback;
        }
        return keyCode;
    }
}

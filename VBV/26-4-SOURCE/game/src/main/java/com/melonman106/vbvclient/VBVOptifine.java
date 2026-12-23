package com.melonman106.vbvclient;

/**
 * Groups the switchable OptiFine pack features behind the OptiFine master switch.
 *
 * <p>Custom sky layers have no switch of their own, so they are not part of this group.</p>
 */
public final class VBVOptifine {
    private VBVOptifine() {}

    /** True when at least one switchable OptiFine feature is on. */
    public static boolean isEnabled() {
        return VBVCem.isEnabled() || VBVCtm.isEnabled()
            || VBVEmissive.isEnabled() || VBVCit.isEnabled();
    }

    /** Turns all switchable OptiFine features on or off. The caller saves the config. */
    public static void setEnabled(boolean enabled) {
        VBVCem.setEnabled(enabled);
        VBVCtm.setEnabled(enabled);
        VBVEmissive.restoreEnabled(enabled);
        VBVCit.setEnabled(enabled);
    }
}

package com.melonman106.vbvclient;

/**
 * Reads and runs a built-in mod's on/off switch for the pre-game launcher, the mod config pages
 * and the saved config.
 *
 * <p>It flips the same switch the mod's own config page uses, so the two can never disagree:
 * turning Armor HUD off with the launcher leaves its config page showing Off, and turning it back
 * on there is seen here. The in-game Mods screen only reads the state. Bundled resource packs are
 * switchable through their own pack registry. A mod with nothing to switch off (the client entry
 * itself and the screenshot manager, which only adds a screen) reports
 * {@link #canToggle(String)} false, so the launcher hides its switch instead of pretending to do
 * something.</p>
 */
public final class VBVModToggles {
    /** Every mod with a runtime switch, in the order the config lists them. */
    private static final String[] TOGGLEABLE_IDS = {
        "ukus-armor-hud", "simple-hud-enhanced", "mouse-tweaks", "appleskin", "gamma-utils", "zoomify",
        "betterf3", "vbv-minimap", "jade", "betteradvancements", "enchdesc", "shulkerboxtooltip",
        "custom-crosshair", "vbv-potion-hud", "vbv-inventory-sorter", "chatheads", "punchy",
        "vbv-optifine", "vbv-first-person-animations", "vbv-polytone", "visuality", "litematica",
        "shieldfixes", "shieldstatus", "statuseffecttimer"
    };

    private VBVModToggles() {}

    /** True when this mod has a runtime switch. */
    public static boolean canToggle(String id) {
        if (id == null) return false;
        for (String candidate : TOGGLEABLE_IDS) if (candidate.equals(id)) return true;
        return VBVEmbeddedPacks.isPackId(id);
    }

    /** Whether the mod is on now. Unknown or always-on mods read as on. */
    public static boolean isEnabled(String id) {
        if (id == null) return true;
        switch (id) {
            case "ukus-armor-hud": return VBVArmorHudConfig.enabled;
            case "simple-hud-enhanced": return VBVSimpleHudConfig.enabled;
            // Mouse Tweaks is on when any of its switches is on, since that is when it changes anything.
            case "mouse-tweaks": return VBVMouseTweaks.anyEnabled();
            case "appleskin": return VBVAppleSkin.isEnabled();
            case "gamma-utils": return VBVExtraFeatures.isGammaFeatureEnabled();
            case "zoomify": return VBVExtraFeatures.isZoomEnabled();
            case "betterf3": return VBVExtraFeatures.isBetterF3Enabled();
            case "vbv-minimap": return VBVMiniMap.enabled;
            case "jade": return VBVJadeHud.enabled;
            case "betteradvancements": return VBVAdvancements.enabled;
            case "enchdesc": return VBVEnchantDescriptions.enabled;
            case "shulkerboxtooltip": return VBVShulkerViewer.enabled;
            case "custom-crosshair": return VBVCrosshairConfig.enabled;
            case "vbv-potion-hud": return VBVPotionHud.enabled;
            case "vbv-inventory-sorter": return VBVInventorySorter.enabled;
            case "chatheads": return VBVChatHeads.enabled;
            case "punchy": return VBVPunchy.isEnabled();
            case "vbv-optifine": return VBVOptifine.isEnabled();
            case "vbv-first-person-animations": return VBVFirstPersonAnimations.isEnabled();
            case "vbv-polytone": return VBVPolytone.isEnabled();
            case "visuality": return VBVVisuality.enabled;
            case "litematica": return VBVLitematica.isEnabled();
            case "shieldfixes": return VBVShieldFixes.enabled;
            case "shieldstatus": return VBVShieldStatus.enabled;
            case "statuseffecttimer": return VBVStatusEffectTimer.enabled;
            default:
                if (VBVEmbeddedPacks.isPackId(id)) return VBVEmbeddedPacks.isEnabled(id);
                return true;
        }
    }

    /**
     * The ids of every switchable mod that is on now, separated by commas. Saved as
     * {@code mods.enabled} so the pre-game launcher shows the switches the game really has.
     */
    public static String enabledCsv() {
        StringBuilder out = new StringBuilder();
        for (String id : TOGGLEABLE_IDS) {
            if (!isEnabled(id)) continue;
            if (out.length() > 0) out.append(',');
            out.append(id);
        }
        for (VBVEmbeddedPack pack : VBVEmbeddedPacks.all()) {
            if (pack == null || !VBVEmbeddedPacks.isEnabled(pack.id())) continue;
            if (out.length() > 0) out.append(',');
            out.append(pack.id());
        }
        return out.toString();
    }

    /** Switches the mod on or off, turns its feature off at once and saves the choice. */
    public static void setEnabled(String id, boolean enabled) {
        setEnabled(id, enabled, true);
    }

    /** Same, but a launcher that changes many mods can save once at the end. */
    public static void setEnabled(String id, boolean enabled, boolean save) {
        if (!canToggle(id)) return;
        if (VBVEmbeddedPacks.isPackId(id)) {
            VBVEmbeddedPacks.setEnabled(id, enabled);
            if (!save) return;
            try {
                VBVConfigStore.saveAll();
            } catch (Throwable ignored) {
            }
            return;
        }
        switch (id) {
            case "ukus-armor-hud":
                VBVArmorHudConfig.enabled = enabled;
                if (enabled) VBVArmorHud.clearFailure();
                break;
            case "simple-hud-enhanced": VBVSimpleHudConfig.enabled = enabled; break;
            case "mouse-tweaks":
                VBVMouseTweaks.setAll(enabled);
                break;
            case "appleskin": VBVAppleSkin.setEnabled(enabled); break;
            case "gamma-utils": VBVExtraFeatures.setGammaFeatureEnabled(enabled); break;
            case "zoomify": VBVExtraFeatures.setZoomEnabled(enabled); break;
            case "betterf3": VBVExtraFeatures.setBetterF3Enabled(enabled); break;
            case "vbv-minimap": VBVMiniMap.enabled = enabled; break;
            case "jade": VBVJadeHud.enabled = enabled; break;
            case "betteradvancements": VBVAdvancements.enabled = enabled; break;
            case "enchdesc": VBVEnchantDescriptions.enabled = enabled; break;
            case "shulkerboxtooltip": VBVShulkerViewer.enabled = enabled; break;
            case "custom-crosshair": VBVCrosshairConfig.enabled = enabled; break;
            case "vbv-potion-hud": VBVPotionHud.enabled = enabled; break;
            case "vbv-inventory-sorter": VBVInventorySorter.enabled = enabled; break;
            case "chatheads": VBVChatHeads.enabled = enabled; break;
            case "punchy": VBVPunchy.setEnabled(enabled); break;
            case "vbv-optifine": VBVOptifine.setEnabled(enabled); break;
            case "vbv-first-person-animations": VBVFirstPersonAnimations.setEnabled(enabled); break;
            case "vbv-polytone": VBVPolytone.setEnabled(enabled); break;
            case "visuality": VBVVisuality.enabled = enabled; break;
            case "litematica": VBVLitematica.setEnabled(enabled); break;
            case "shieldfixes": VBVShieldFixes.enabled = enabled; break;
            case "shieldstatus": VBVShieldStatus.enabled = enabled; break;
            case "statuseffecttimer": VBVStatusEffectTimer.enabled = enabled; break;
            default: return;
        }
        // The screen can be closed without going through a config page, so write the choice now.
        if (!save) return;
        try {
            VBVConfigStore.saveAll();
        } catch (Throwable ignored) {
            // A blocked browser store only means the choice lasts until the page is closed.
        }
    }
}

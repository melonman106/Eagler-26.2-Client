package com.melonman106.vbvclient;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import net.lax1dude.eaglercraft.v1_8.EagRuntime;

/** Durable browser-side persistence for the native VBV feature configuration. */
public final class VBVConfigStore {
    private static final String STORAGE_KEY = "vbv_feature_config_v2";
    private static final Map<String, String> VALUES = new HashMap<>();
    private static boolean loaded;
    /** A session that could not read the store must not write its defaults over the saved ones. */
    private static boolean storageReadFailed;
    /** Set when the settings could not be applied after the store was read; keep this session out of storage. */
    private static boolean loadFailed;
    /**
     * Applies saved values after a transient storage failure, registered by the client boot. The
     * dedicated server TeaVM target has no client feature classes and never registers it; the pack
     * metadata scan can reach ensureLoaded(), and calling loadAll() there failed the server link
     * with "Class net.minecraft.client.KeyMapping/Minecraft was not found".
     */
    private static Runnable afterStorageRecovery;
    private VBVConfigStore() {}

    /** Registered by {@link VBVClient} so the client, not the server, decides when to re-apply settings. */
    public static void setAfterStorageRecovery(Runnable action) {
        afterStorageRecovery = action;
    }

    private static void ensureLoaded() {
        if (loaded) return;
        boolean recovered = false;
        try {
            byte[] bytes = EagRuntime.getStorage(STORAGE_KEY);
            Map<String, String> parsed = new HashMap<>();
            if (bytes != null && bytes.length > 0) {
                String raw = new String(bytes, StandardCharsets.UTF_8);
                for (String line : raw.split("\\n")) {
                    int split = line.indexOf('=');
                    if (split > 0) parsed.put(line.substring(0, split), VBVConfigText.decode(line.substring(split + 1)));
                }
            }
            VALUES.putAll(parsed);
            // Only now is the store known: an empty map is a new profile, not a read failure.
            loaded = true;
            recovered = storageReadFailed;
            storageReadFailed = false;
        } catch (Throwable ignored) {
            // Browser storage was not ready (or the bytes were unreadable). Leave loaded false so
            // a later read retries; marking it loaded here made the store look empty, and the next
            // saveAll() then overwrote every saved switch with its default. Until the session has
            // actually read the store, flush() keeps its defaults in memory instead of on disk.
            if (!storageReadFailed) {
                storageReadFailed = true;
                System.err.println("[VBV Config] browser storage could not be read; settings are kept for this session only");
            }
            return;
        }
        if (recovered) {
            // The first read failed and the session started from defaults. The real bytes are in
            // VALUES now, so apply them before a save can write those defaults back. This runs
            // outside the storage try: a failure here is an apply failure, not a read failure.
            Runnable apply = afterStorageRecovery;
            if (apply != null) {
                System.err.println("[VBV Config] browser storage is readable again; reloading the saved settings");
                try {
                    apply.run();
                } catch (Throwable t) {
                    loadFailed = true;
                    System.err.println("[VBV Config] could not apply the saved settings after the store recovered: " + t);
                }
            }
        }
    }

    private static String read(String key, String fallback) {
        ensureLoaded();
        return VALUES.getOrDefault(key, fallback);
    }

    /** A string stored by another feature (pack configs use this). */
    static String readString(String key, String fallback) {
        return read(key, fallback);
    }

    /** Stores a string now, so a pack config survives a reload or a restart. */
    static void writeString(String key, String value) {
        if (key == null || value == null) return;
        write(key, value);
        flush();
    }

    /** Accepts primitive config values and serializes them consistently. */
    private static void write(String key, Object value) {
        ensureLoaded();
        VALUES.put(key, String.valueOf(value));
    }

    /** Called when loading the values failed after the storage read itself succeeded. */
    public static void markLoadFailed() {
        loadFailed = true;
    }

    private static void flush() {
        ensureLoaded();
        // The in-memory values started from defaults when the read failed; writing them would
        // replace the player's saved switches. Keep them for this session instead.
        if (loadFailed || storageReadFailed) return;
        try {
            StringBuilder raw = new StringBuilder();
            for (Map.Entry<String, String> entry : VALUES.entrySet()) {
                raw.append(entry.getKey()).append('=').append(VBVConfigText.encode(entry.getValue())).append('\n');
            }
            EagRuntime.setStorage(STORAGE_KEY, raw.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }

    private static boolean bool(String key, boolean fallback) {
        String value = read(key, Boolean.toString(fallback));
        return "true".equalsIgnoreCase(value) || (!"false".equalsIgnoreCase(value) && fallback);
    }

    private static int integer(String key, int fallback, int min, int max) {
        try { return Math.max(min, Math.min(max, Integer.parseInt(read(key, Integer.toString(fallback))))); }
        catch (RuntimeException ignored) { return fallback; }
    }

    private static double decimal(String key, double fallback, double min, double max) {
        try { return Math.max(min, Math.min(max, Double.parseDouble(read(key, Double.toString(fallback))))); }
        catch (RuntimeException ignored) { return fallback; }
    }

    private static int color(String key, int fallback) {
        try { return (int) Long.parseLong(read(key, Integer.toUnsignedString(fallback)).trim()); }
        catch (RuntimeException ignored) { return fallback; }
    }

    private static void writeColor(String key, int argb) {
        write(key, Integer.toUnsignedString(argb));
    }

    public static void loadAll() {
        ensureLoaded();
        // A store with no keys at all is a genuinely new profile. Only that one
        // gets the hardware guess; an existing install keeps what it saved.
        boolean freshProfile = VALUES.isEmpty();
        VBVArmorHudConfig.enabled = bool("armor.enabled", true);
        VBVArmorHudConfig.anchor = integer("armor.anchor", 4, 0, 4);
        VBVArmorHudConfig.side = integer("armor.side", 0, 0, 1);
        VBVArmorHudConfig.offsetX = integer("armor.x", 0, -2000, 2000);
        VBVArmorHudConfig.offsetY = integer("armor.y", 8, -2000, 2000);
        VBVArmorHudConfig.style = integer("armor.style", 0, 0, 3);
        VBVArmorHudConfig.orientation = integer("armor.orientation", 0, 0, 1);
        VBVArmorHudConfig.widgetShown = integer("armor.widgetShown", 0, 0, 3);
        VBVArmorHudConfig.offhandBehavior = integer("armor.offhandBehavior", 1, 0, 2);
        VBVArmorHudConfig.durabilityDisplay = integer("armor.durabilityDisplay", 0, 0, 2);
        VBVArmorHudConfig.offHandDurability = bool("armor.offHandDurability", true);
        VBVArmorHudConfig.mainHandDurability = bool("armor.mainHandDurability", false);
        VBVArmorHudConfig.reversed = bool("armor.reversed", false);
        VBVArmorHudConfig.iconsShown = bool("armor.iconsShown", true);
        VBVArmorHudConfig.warningShown = bool("armor.warningShown", true);
        VBVArmorHudConfig.minDurabilityValue = integer("armor.minDurabilityValue", 20, 0, 100000);
        VBVArmorHudConfig.minDurabilityPercent = integer("armor.minDurabilityPercent", 10, 0, 100);
        VBVArmorHudConfig.warningBobIntensity = integer("armor.warningBobIntensity", 3, 0, 10);
        VBVSimpleHudConfig.load(read("simpleHud", ""));
        VBVMiniMap.loadSettings(
            bool("minimap.enabled", false), integer("minimap.x", 0, -2000, 2000),
            integer("minimap.y", 0, -2000, 2000), integer("minimap.size", 64, 48, 96),
            integer("minimap.radius", 4, 3, 5), bool("minimap.frame", true),
            bool("minimap.marker", true), bool("minimap.north", true));

        VBVAppleSkin.loadSettings(
            bool("appleskin.enabled", true), bool("appleskin.foodText", false),
            bool("appleskin.saturationText", false), integer("appleskin.x", 4, -2000, 2000),
            integer("appleskin.y", 4, -2000, 2000));

        VBVJadeHud.loadSettings(
            bool("jade.enabled", true), bool("jade.coordinates", true),
            bool("jade.health", true), bool("jade.hardness", true),
            bool("jade.name", true), bool("jade.modname", true),
            integer("jade.x", 0, -2000, 2000), integer("jade.y", 0, -2000, 2000));

        VBVAdvancements.loadSettings(
            bool("advancements.enabled", true), bool("advancements.criteria", true),
            bool("advancements.shift", false), bool("advancements.alphabetical", false));
        VBVEnchantDescriptions.loadSettings(
            bool("enchdesc.enabled", true), bool("enchdesc.books", false),
            bool("enchdesc.table", false), bool("enchdesc.shift", false),
            bool("enchdesc.hint", true));

        // The names match the Mouse Tweaks config file, so the switches are recognisable.
        VBVMouseTweaks.loadSettings(
            bool("mouseTweaks.RMBTweak", true), bool("mouseTweaks.LMBTweakWithItem", true),
            bool("mouseTweaks.LMBTweakWithoutItem", true), bool("mouseTweaks.WheelTweak", true),
            integer("mouseTweaks.WheelSearchOrder", 1, 0, 1),
            integer("mouseTweaks.WheelScrollDirection", 0, 0, 2));

        String crosshairPattern = read("crosshair.pattern", "");
        VBVCrosshairConfig.loadSettings(
            bool("crosshair.enabled", false), integer("crosshair.size", 2, 1, 4),
            integer("crosshair.color", 0xFFFFFFFF, Integer.MIN_VALUE, Integer.MAX_VALUE), crosshairPattern);

        // The arm layer is opt-in now, but older builds saved the old default ("true") on every
        // launch, so a one-time flag ignores that stored value. Toggling it from here on is kept.
        boolean armDefaultApplied = bool("firstPerson.defaultOff", false);
        VBVFirstPersonAnimations.setEnabled(armDefaultApplied && bool("firstPerson.enabled", false));
        if (!armDefaultApplied) {
            write("firstPerson.defaultOff", true);
            // Persisted by the single flush at the end, after every later read succeeds.
        }
        VBVFirstPersonAnimations.setOffsets(
            integer("firstPerson.x", VBVFirstPersonAnimations.DEFAULT_X, VBVFirstPersonAnimations.OFFSET_MIN, VBVFirstPersonAnimations.OFFSET_MAX),
            integer("firstPerson.y", VBVFirstPersonAnimations.DEFAULT_Y, VBVFirstPersonAnimations.OFFSET_MIN, VBVFirstPersonAnimations.OFFSET_MAX),
            integer("firstPerson.z", VBVFirstPersonAnimations.DEFAULT_Z, VBVFirstPersonAnimations.OFFSET_MIN, VBVFirstPersonAnimations.OFFSET_MAX));
        VBVPunchy.setEnabled(bool("punchy.enabled", false));
        VBVPunchy.setOffsets(
            integer("punchy.x", 0, VBVPunchy.OFFSET_MIN, VBVPunchy.OFFSET_MAX),
            integer("punchy.y", 0, VBVPunchy.OFFSET_MIN, VBVPunchy.OFFSET_MAX),
            integer("punchy.z", 0, VBVPunchy.OFFSET_MIN, VBVPunchy.OFFSET_MAX));
        VBVShulkerViewer.enabled = bool("shulker.enabled", true);
        VBVAppleSkin.setFoodPreview(bool("appleskin.preview", true));
        VBVTheme.load(integer("theme.preset", 0, 0, VBVTheme.CUSTOM_INDEX),
            integer("theme.custom", 0xA66BFF, 0, 0xFFFFFF));
        VBVMenuStyle.load(integer("menu.style", VBVMenuStyle.NORMAL, VBVMenuStyle.NORMAL, VBVMenuStyle.BEDROCK));
        VBVLod.load(integer("lod.level", VBVLod.OFF, VBVLod.OFF, VBVLod.FULL));
        VBVEntityCulling.setEnabled(bool("entityCulling.enabled", true));
        VBVPerf.setMeter(bool("perf.meter", false));
        VBVPerf.offsetX = integer("perf.x", 0, -2000, 2000);
        VBVPerf.offsetY = integer("perf.y", 0, -2000, 2000);
        VBVAdaptive.setEnabled(bool("adaptive.enabled", true));
        VBVMemory.setEnabled(bool("memory.watchdog", true));
        VBVCem.setEnabled(bool("cem.enabled", true));
        VBVCem.setAnimationsEnabled(bool("cem.animations", true));
        VBVCem.setAnimationRange(integer("cem.animRange", 48, 0, 512));
        VBVCtm.setEnabled(bool("ctm.enabled", true));
        VBVEmissive.restoreEnabled(bool("emissive.enabled", true));
        VBVCit.setEnabled(bool("cit.enabled", true));
        VBVPolytone.setEnabled(bool("polytone.enabled", true));
        VBVVisuality.enabled = bool("visuality.enabled", true);
        VBVVisuality.waterEnabled = bool("visuality.water", true);
        VBVVisuality.waterColored = bool("visuality.waterColored", true);
        VBVVisuality.waterDensity = integer("visuality.waterDensity", 10, 1, 20);
        VBVVisuality.waterRadius = integer("visuality.waterRadius", 16, 4, 32);
        VBVVisuality.slimeEnabled = bool("visuality.slime", true);
        VBVVisuality.chargeEnabled = bool("visuality.charge", true);
        VBVVisuality.sparkleEnabled = bool("visuality.sparkle", true);
        VBVVisuality.soulEnabled = bool("visuality.soul", true);
        VBVVisuality.hitEnabled = bool("visuality.hit", true);
        VBVVisuality.shinyArmorEnabled = bool("visuality.shinyArmor", true);
        VBVVisuality.shinyBlocksEnabled = bool("visuality.shinyBlocks", true);
        VBVPanoramaOverlay.selectById(read("panorama.selected", VBVPanoramaOverlay.DEFAULT_ID));
        // A still backdrop costs one blit; a moving one costs a decode and an upload on every frame.
        // Low-end machines start still and can turn Motion back on in Extras > Panoramas.
        VBVPanoramaOverlay.setMotion(bool("panorama.motion", !VBVHardware.lowEnd()));
        VBVWorldMap.setTerrainCaptureEnabled(bool("worldmap.terrain", false));
        VBVWorldMapOptions.coordinates = bool("worldmap.coordinates", true);
        VBVWorldMapOptions.zoomLabel = bool("worldmap.zoomLabel", true);
        VBVWorldMapOptions.chunkGrid = bool("worldmap.chunkGrid", false);
        VBVWorldMapOptions.waypoints = bool("worldmap.waypoints", true);
        VBVWorldMapOptions.waypointNames = bool("worldmap.waypointNames", true);
        VBVWorldMapOptions.caveMode = bool("worldmap.caveMode", false);
        VBVWorldMapOptions.caveLayer = integer("worldmap.caveLayer", 64, -2048, 2048);

        VBVExtraFeatures.loadSettings(
            bool("gamma.enabled", true), decimal("gamma.strength", 4.0D, 1.0D, 8.0D),
            bool("gamma.status", true), bool("zoom.enabled", true),
            bool("zoom.toggle", false), integer("zoom.fov", 30, 20, 50),
            bool("betterF3.enabled", true), bool("betterF3.overlay", false),
            bool("betterF3.performance", true), bool("betterF3.world", true),
            bool("betterF3.player", true), bool("betterF3.compact", false),
            bool("betterF3.target", true), bool("betterF3.system", true));

        VBVPotionHud.enabled = bool("potionHud.enabled", true);
        VBVPotionHud.showTimer = bool("potionHud.timer", true);
        VBVPotionHud.showAmplifier = bool("potionHud.amplifier", true);
        VBVPotionHud.compact = bool("potionHud.compact", false);
        VBVPotionHud.offsetX = integer("potionHud.x", 0, -2000, 2000);
        VBVPotionHud.offsetY = integer("potionHud.y", 0, -2000, 2000);
        VBVShieldFixes.enabled = bool("shieldFixes.enabled", true);
        VBVShieldFixes.factorDelay = bool("shieldFixes.factorDelay", false);
        VBVShieldStatus.enabled = bool("shieldStatus.enabled", true);
        VBVShieldStatus.colorInterpolation = bool("shieldStatus.interpolate", false);
        VBVShieldStatus.grayscaleTexture = bool("shieldStatus.grayscale", false);
        VBVShieldStatus.shownPlayers = VBVShieldStatus.parseShownPlayers(read("shieldStatus.shownPlayers", "all"));
        VBVShieldStatus.customEnabledShieldColor = bool("shieldStatus.enabledTint", true);
        VBVShieldStatus.enabledColor = color("shieldStatus.enabledColor", 0xFF00FF00);
        VBVShieldStatus.customDisabledShieldColor = bool("shieldStatus.disabledTint", true);
        VBVShieldStatus.disabledColor = color("shieldStatus.disabledColor", 0xFFFF0000);
        VBVShieldStatus.customRisingShieldColor = bool("shieldStatus.risingTint", false);
        VBVShieldStatus.risingColor = color("shieldStatus.risingColor", 0xFFFFFF00);
        VBVShieldStatus.customUsingShieldColor = bool("shieldStatus.activeTint", false);
        VBVShieldStatus.usingColor = color("shieldStatus.activeColor", 0xFF00FF00);
        VBVStatusEffectTimer.enabled = bool("statusEffectTimer.enabled", true);
        VBVEmbeddedPacks.loadFromConfig(read("packs.disabled", ""));
        VBVInventorySorter.enabled = bool("sorter.enabled", true);
        VBVLitematica.setEnabled(bool("litematica.enabled", true));
        VBVChatHeads.enabled = bool("chatHeads.enabled", true);
        VBVNotifications.seenTag = read("notifications.seen", "");
        VBVModrinth.loadInstalled(read("modrinth.installed", ""));

        VBVKeybinds.load(
            integer("keys.mods", VBVKeybinds.DEFAULT_MODS, VBVKeybinds.MIN_CODE, VBVKeybinds.MAX_CODE),
            integer("keys.map", VBVKeybinds.DEFAULT_MAP, VBVKeybinds.MIN_CODE, VBVKeybinds.MAX_CODE),
            integer("keys.zoom", VBVKeybinds.DEFAULT_ZOOM, VBVKeybinds.MIN_CODE, VBVKeybinds.MAX_CODE),
            integer("keys.gamma", VBVKeybinds.DEFAULT_GAMMA, VBVKeybinds.MIN_CODE, VBVKeybinds.MAX_CODE),
            integer("keys.sort", VBVKeybinds.DEFAULT_SORT, VBVKeybinds.MIN_CODE, VBVKeybinds.MAX_CODE),
            integer("keys.voice", VBVKeybinds.DEFAULT_VOICE, VBVKeybinds.MIN_CODE, VBVKeybinds.MAX_CODE),
            integer("keys.schematic", VBVKeybinds.DEFAULT_SCHEMATIC, VBVKeybinds.MIN_CODE, VBVKeybinds.MAX_CODE),
            integer("keys.ghost", VBVKeybinds.DEFAULT_GHOST, VBVKeybinds.MIN_CODE, VBVKeybinds.MAX_CODE),
            integer("keys.voiceMenu", VBVKeybinds.DEFAULT_VOICE_MENU, VBVKeybinds.MIN_CODE, VBVKeybinds.MAX_CODE));

        // The stored format is versioned so a later build can migrate a key whose
        // meaning changed instead of guessing from its value. Version 2 added the
        // one-shot hardware profile and safe mode; older stores are simply read.
        if (integer("config.schema", 1, 1, 99) < 2) {
            write("config.schema", 2);
            // Persisted by the single flush at the end, so a later read failure cannot save a
            // half-loaded config over the player's settings.
        }

        // Safe mode (?safe) is a rescue session for a machine that froze last
        // time: the optional expensive work is off and saveAll() refuses to
        // write, so a rescue cannot overwrite settings that were working.
        if (VBVSafeMode.requested()) {
            VBVCem.setEnabled(false);
            VBVCem.setAnimationsEnabled(false);
            VBVCtm.setEnabled(false);
            VBVPolytone.setEnabled(false);
            VBVLod.setLevel(VBVLod.OFF);
            VBVWorldMap.setTerrainCaptureEnabled(false);
            VBVPanoramaOverlay.setMotion(false);
            VBVAdaptive.setEnabled(false);
            VBVEntityCulling.setEnabled(true);
            VBVPerf.setMeter(true);
            return;
        }

        // First run only: pick the cheap VBV-side defaults on a machine the
        // browser describes as small. Render distance is left alone here because
        // the options object is not reliably available at this point; the
        // Performance Preset button still sets it once a world is loaded.
        if (freshProfile && !bool("hardware.auto", false)) {
            write("hardware.auto", true);
            write("hardware.memGb", VBVHardware.memoryGb());
            write("hardware.cores", VBVHardware.cores());
            if (VBVHardware.lowEnd()) {
                write("hardware.profile", "low");
                // LOD is the largest optional render cost, so a low-end first run leaves it off until
                // the player asks for it; turning it on by default made single-digit-FPS machines worse.
                VBVEntityCulling.setEnabled(true);
                VBVAdaptive.setEnabled(true);
                if (VBVCem.isEnabled()) VBVCem.setAnimationRange(16);
                VBVWorldMap.setTerrainCaptureEnabled(false);
            } else {
                write("hardware.profile", "default");
            }
        }

        // The low-end start-up profile needs the game's Options object, which does not exist yet.
        // Record that it is due now; the constructor hook (or the first HUD frame) applies it once.
        // The flag is one-way, so a player who raises a setting later keeps it on the next launch.
        boolean lowProfile = "low".equals(read("hardware.profile", ""));
        if (lowProfile) {
            if (!bool("lowend.safeApplied", false)) {
                write("lowend.safeApplied", true);
                writeLowEndSafetySwitches();
                VBVPerf.setBootProfilePending(true);
            } else if (VBVPerf.wasBootProfileApplied()) {
                // The constructor hook ran before this load and the saved values just replaced its
                // options; ask for one more pass from the first HUD frame.
                VBVPerf.setBootProfilePending(true);
            }
        }

        // The pre-game launcher reads this list to show the switches the game really has. It is
        // written here and in saveAll(), so a switch changed on any page is followed, not undone.
        write("mods.enabled", VBVModToggles.enabledCsv());

        // One write after every value was read successfully. The earlier per-step flush could
        // persist a partially loaded config when a later read threw mid-way through loadAll().
        flush();
    }

    /**
     * True once when this browser is a low-end machine that has never had the start-up safety
     * profile. Called from the {@code Minecraft} constructor before the atlas and the resource
     * reload exist, so it also writes the hardware guess for a brand-new profile. A storage read
     * that is not ready yet returns false and leaves the later config load to set the pending flag.
     */
    public static boolean consumeLowEndBootProfile() {
        // A rescue session must not write settings. loadAll() already returns early for it.
        if (VBVSafeMode.requested()) {
            return false;
        }
        ensureLoaded();
        if (!loaded || storageReadFailed) {
            return false;
        }
        // Two launches in a row that never reached "loaded" is a crash loop, not a preference:
        // apply the same safety profile even if the first-run flag is already set.
        boolean crashRescue = VBVSafeMode.previousFailures() >= 2;
        boolean hardwareLow = VBVHardware.lowEnd();
        if (bool("lowend.safeApplied", false) && !crashRescue) {
            return false;
        }
        if (!crashRescue && !hardwareLow && !"low".equals(read("hardware.profile", ""))) {
            return false;
        }
        // This may be the first key ever written: record the hardware guess now so loadAll() does
        // not treat the store as fresh and write a conflicting profile later. A crash rescue on a
        // stronger machine must not label it low-end forever.
        if (!VALUES.containsKey("hardware.profile")) {
            write("hardware.auto", true);
            write("hardware.memGb", VBVHardware.memoryGb());
            write("hardware.cores", VBVHardware.cores());
            write("hardware.profile", hardwareLow ? "low" : "default");
        }
        write("lowend.safeApplied", true);
        writeLowEndSafetySwitches();
        flush();
        return true;
    }

    /**
     * The one-time switches used by both the constructor hook and a normal config load. Persisting
     * them is what makes the change survive the next launch: the boot profile also disables the
     * features in memory, but only these keys are read back after a restart. They are ordinary
     * switches the player can turn on again from Options &gt; Modded Settings.
     */
    private static void writeLowEndSafetySwitches() {
        write("cem.enabled", false);
        write("cem.animations", false);
        write("ctm.enabled", false);
        write("polytone.enabled", false);
        write("emissive.enabled", false);
        write("cit.enabled", false);
        write("lod.level", VBVLod.OFF);
        write("worldmap.terrain", false);
        write("panorama.motion", false);
        write("entityCulling.enabled", true);
        write("adaptive.enabled", true);
        write("memory.watchdog", true);
    }

    /** Comma-separated mod ids the player starred in the Mods screen. */
    public static String modsFavorites() {
        return read("mods.favorites", "");
    }

    public static void setModsFavorites(String ids) {
        write("mods.favorites", ids == null ? "" : ids);
        flush();
    }

    public static String modsSelected() {
        return read("mods.selected", "");
    }

    public static void setModsSelected(String id) {
        write("mods.selected", id == null ? "" : id);
        flush();
    }

    public static int modsScroll() {
        return integer("mods.scroll", 0, 0, 100000);
    }

    public static void setModsScroll(int value) {
        write("mods.scroll", Math.max(0, value));
        flush();
    }

    public static void saveAll() {
        // A safe-mode session is for getting back to a working client, not for
        // rewriting the settings the previous session had.
        if (VBVSafeMode.requested()) return;
        write("armor.enabled", VBVArmorHudConfig.enabled);
        write("armor.anchor", VBVArmorHudConfig.anchor); write("armor.side", VBVArmorHudConfig.side);
        write("armor.x", VBVArmorHudConfig.offsetX); write("armor.y", VBVArmorHudConfig.offsetY);
        write("armor.style", VBVArmorHudConfig.style); write("armor.orientation", VBVArmorHudConfig.orientation);
        write("armor.widgetShown", VBVArmorHudConfig.widgetShown);
        write("armor.offhandBehavior", VBVArmorHudConfig.offhandBehavior);
        write("armor.durabilityDisplay", VBVArmorHudConfig.durabilityDisplay);
        write("armor.offHandDurability", VBVArmorHudConfig.offHandDurability);
        write("armor.mainHandDurability", VBVArmorHudConfig.mainHandDurability);
        write("armor.reversed", VBVArmorHudConfig.reversed); write("armor.iconsShown", VBVArmorHudConfig.iconsShown);
        write("armor.warningShown", VBVArmorHudConfig.warningShown);
        write("armor.minDurabilityValue", VBVArmorHudConfig.minDurabilityValue);
        write("armor.minDurabilityPercent", VBVArmorHudConfig.minDurabilityPercent);
        write("armor.warningBobIntensity", VBVArmorHudConfig.warningBobIntensity);
        write("simpleHud", VBVSimpleHudConfig.serialize());
        write("minimap.enabled", VBVMiniMap.enabled);
        write("minimap.x", VBVMiniMap.offsetX); write("minimap.y", VBVMiniMap.offsetY);
        write("minimap.size", VBVMiniMap.size); write("minimap.radius", VBVMiniMap.scanRadius);
        write("minimap.frame", VBVMiniMap.showFrame); write("minimap.marker", VBVMiniMap.showPlayerMarker);
        write("minimap.north", VBVMiniMap.showNorth);

        write("appleskin.enabled", VBVAppleSkin.isEnabled());
        write("appleskin.foodText", VBVAppleSkin.isShowFoodText());
        write("appleskin.saturationText", VBVAppleSkin.isShowSaturationText());
        write("appleskin.x", VBVAppleSkin.x); write("appleskin.y", VBVAppleSkin.y);

        write("jade.enabled", VBVJadeHud.enabled); write("jade.coordinates", VBVJadeHud.showCoordinates);
        write("jade.health", VBVJadeHud.showEntityHealth); write("jade.hardness", VBVJadeHud.showBlockHardness);
        write("jade.name", VBVJadeHud.showTargetName); write("jade.modname", VBVJadeHud.showModName);
        write("jade.x", VBVJadeHud.offsetX);
        write("jade.y", VBVJadeHud.offsetY);
        write("advancements.enabled", VBVAdvancements.enabled);
        write("advancements.criteria", VBVAdvancements.showCriteria);
        write("advancements.shift", VBVAdvancements.criteriaOnShift);
        write("advancements.alphabetical", VBVAdvancements.alphabetical);
        write("enchdesc.enabled", VBVEnchantDescriptions.enabled);
        write("enchdesc.books", VBVEnchantDescriptions.onlyOnBooks);
        write("enchdesc.table", VBVEnchantDescriptions.onlyInEnchantingTable);
        write("enchdesc.shift", VBVEnchantDescriptions.requireShift);
        write("enchdesc.hint", VBVEnchantDescriptions.showHint);

        write("mouseTweaks.RMBTweak", VBVMouseTweaks.isRmbTweakEnabled());
        write("mouseTweaks.LMBTweakWithItem", VBVMouseTweaks.isLmbTweakWithItemEnabled());
        write("mouseTweaks.LMBTweakWithoutItem", VBVMouseTweaks.isLmbTweakWithoutItemEnabled());
        write("mouseTweaks.WheelTweak", VBVMouseTweaks.isWheelTweakEnabled());
        write("mouseTweaks.WheelSearchOrder", VBVMouseTweaks.getWheelSearchOrder());
        write("mouseTweaks.WheelScrollDirection", VBVMouseTweaks.getWheelScrollDirection());

        write("crosshair.enabled", VBVCrosshairConfig.enabled);
        write("crosshair.size", VBVCrosshairConfig.size); write("crosshair.color", VBVCrosshairConfig.color);
        StringBuilder pattern = new StringBuilder(225);
        for (boolean pixel : VBVCrosshairConfig.pixels) pattern.append(pixel ? '1' : '0');
        write("crosshair.pattern", pattern.toString());

        write("firstPerson.enabled", VBVFirstPersonAnimations.isEnabled());
        write("firstPerson.x", VBVFirstPersonAnimations.getOffsetX());
        write("firstPerson.y", VBVFirstPersonAnimations.getOffsetY());
        write("firstPerson.z", VBVFirstPersonAnimations.getOffsetZ());
        write("punchy.enabled", VBVPunchy.isEnabled());
        write("punchy.x", VBVPunchy.getOffsetX());
        write("punchy.y", VBVPunchy.getOffsetY());
        write("punchy.z", VBVPunchy.getOffsetZ());
        write("shulker.enabled", VBVShulkerViewer.enabled);
        write("appleskin.preview", VBVAppleSkin.isFoodPreview());
        write("theme.preset", VBVTheme.getPreset());
        write("theme.custom", VBVTheme.getCustomRgb());
        write("menu.style", VBVMenuStyle.get());
        write("lod.level", VBVLod.getLevel());
        write("entityCulling.enabled", VBVEntityCulling.isEnabled());
        write("perf.meter", VBVPerf.isMeter());
        write("perf.x", VBVPerf.offsetX);
        write("perf.y", VBVPerf.offsetY);
        write("adaptive.enabled", VBVAdaptive.isEnabled());
        write("memory.watchdog", VBVMemory.isEnabled());
        write("cem.enabled", VBVCem.isEnabled());
        write("cem.animations", VBVCem.isAnimationsEnabled());
        write("cem.animRange", VBVCem.animationRange());
        write("ctm.enabled", VBVCtm.isEnabled());
        write("emissive.enabled", VBVEmissive.isEnabled());
        write("cit.enabled", VBVCit.isEnabled());
        write("polytone.enabled", VBVPolytone.isEnabled());
        write("visuality.enabled", VBVVisuality.enabled);
        write("visuality.water", VBVVisuality.waterEnabled);
        write("visuality.waterColored", VBVVisuality.waterColored);
        write("visuality.waterDensity", VBVVisuality.waterDensity);
        write("visuality.waterRadius", VBVVisuality.waterRadius);
        write("visuality.slime", VBVVisuality.slimeEnabled);
        write("visuality.charge", VBVVisuality.chargeEnabled);
        write("visuality.sparkle", VBVVisuality.sparkleEnabled);
        write("visuality.soul", VBVVisuality.soulEnabled);
        write("visuality.hit", VBVVisuality.hitEnabled);
        write("visuality.shinyArmor", VBVVisuality.shinyArmorEnabled);
        write("visuality.shinyBlocks", VBVVisuality.shinyBlocksEnabled);
        write("chatHeads.enabled", VBVChatHeads.enabled);
        write("panorama.selected", VBVPanoramaOverlay.selectedId());
        write("panorama.motion", VBVPanoramaOverlay.isMotion());
        write("worldmap.terrain", VBVWorldMap.isTerrainCaptureEnabled());
        write("worldmap.coordinates", VBVWorldMapOptions.coordinates);
        write("worldmap.zoomLabel", VBVWorldMapOptions.zoomLabel);
        write("worldmap.chunkGrid", VBVWorldMapOptions.chunkGrid);
        write("worldmap.waypoints", VBVWorldMapOptions.waypoints);
        write("worldmap.waypointNames", VBVWorldMapOptions.waypointNames);
        write("worldmap.caveMode", VBVWorldMapOptions.caveMode);
        write("worldmap.caveLayer", VBVWorldMapOptions.caveLayer);

        write("gamma.enabled", VBVExtraFeatures.isGammaFeatureEnabled());
        write("gamma.strength", VBVExtraFeatures.gammaLevel());
        write("gamma.status", VBVExtraFeatures.isGammaStatusEnabled());
        write("zoom.enabled", VBVExtraFeatures.isZoomEnabled());
        write("zoom.toggle", VBVExtraFeatures.isZoomToggleMode());
        write("zoom.fov", VBVExtraFeatures.zoomFov());
        write("betterF3.enabled", VBVExtraFeatures.isBetterF3Enabled());
        write("betterF3.overlay", VBVExtraFeatures.isDebugHudEnabled());
        write("betterF3.performance", VBVExtraFeatures.debugShowPerformance());
        write("betterF3.world", VBVExtraFeatures.debugShowWorld());
        write("betterF3.player", VBVExtraFeatures.debugShowPlayer());
        write("betterF3.compact", VBVExtraFeatures.debugCompact());
        write("betterF3.target", VBVExtraFeatures.debugShowTarget());
        write("betterF3.system", VBVExtraFeatures.debugShowSystem());
        write("potionHud.enabled", VBVPotionHud.enabled);
        write("potionHud.timer", VBVPotionHud.showTimer);
        write("potionHud.amplifier", VBVPotionHud.showAmplifier);
        write("potionHud.compact", VBVPotionHud.compact);
        write("potionHud.x", VBVPotionHud.offsetX);
        write("potionHud.y", VBVPotionHud.offsetY);
        write("shieldFixes.enabled", VBVShieldFixes.enabled);
        write("shieldFixes.factorDelay", VBVShieldFixes.factorDelay);
        write("shieldStatus.enabled", VBVShieldStatus.enabled);
        write("shieldStatus.interpolate", VBVShieldStatus.colorInterpolation);
        write("shieldStatus.grayscale", VBVShieldStatus.grayscaleTexture);
        write("shieldStatus.shownPlayers", VBVShieldStatus.shownPlayersKey());
        write("shieldStatus.enabledTint", VBVShieldStatus.customEnabledShieldColor);
        writeColor("shieldStatus.enabledColor", VBVShieldStatus.enabledColor);
        write("shieldStatus.disabledTint", VBVShieldStatus.customDisabledShieldColor);
        writeColor("shieldStatus.disabledColor", VBVShieldStatus.disabledColor);
        write("shieldStatus.risingTint", VBVShieldStatus.customRisingShieldColor);
        writeColor("shieldStatus.risingColor", VBVShieldStatus.risingColor);
        write("shieldStatus.activeTint", VBVShieldStatus.customUsingShieldColor);
        writeColor("shieldStatus.activeColor", VBVShieldStatus.usingColor);
        write("statusEffectTimer.enabled", VBVStatusEffectTimer.enabled);
        write("packs.disabled", VBVEmbeddedPacks.disabledCsv());
        write("sorter.enabled", VBVInventorySorter.enabled);
        write("litematica.enabled", VBVLitematica.isEnabled());
        write("notifications.seen", VBVNotifications.seenTag);
        write("modrinth.installed", VBVModrinth.installedText());
        write("keys.mods", VBVKeybinds.code(VBVKeybinds.MODS));
        write("keys.map", VBVKeybinds.code(VBVKeybinds.MAP));
        write("keys.zoom", VBVKeybinds.code(VBVKeybinds.ZOOM));
        write("keys.gamma", VBVKeybinds.code(VBVKeybinds.GAMMA));
        write("keys.sort", VBVKeybinds.code(VBVKeybinds.SORT));
        write("keys.voice", VBVKeybinds.code(VBVKeybinds.VOICE));
        write("keys.schematic", VBVKeybinds.code(VBVKeybinds.SCHEMATIC));
        write("keys.ghost", VBVKeybinds.code(VBVKeybinds.GHOST));
        write("keys.voiceMenu", VBVKeybinds.code(VBVKeybinds.VOICE_MENU));
        write("mods.enabled", VBVModToggles.enabledCsv());
        flush();
    }
}
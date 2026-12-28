package com.melonman106.vbvclient;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import com.mojang.blaze3d.platform.InputConstants;
import com.melonman106.vbvclient.mods.ModButtonsScreen;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientResourceEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.input.KeyEvent;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;

/** Native Eagler client mod registry and shared Fabric-shaped event wiring. */
public final class VBVClient {
    public static final String MOD_ID = "viabackportvisuals-client";
    public static final String VERSION = "2.0.0";
    private static final Map<String, VBVModInfo> MODS = new LinkedHashMap<>();
    private static boolean callbacksRegistered;
    /** Opens the overlay in which imported mods' on-screen buttons can be clicked. */
    private static final KeyMapping MOD_BUTTONS_KEY = KeyBindingHelper.registerKeyBinding(
        new KeyMapping("key.vbv.mod_buttons", InputConstants.Type.KEYBOARD, VBVKeybinds.sdlScancode(77), KeyMapping.Category.MISC));

    private VBVClient() {}

    /** True when a key event is the key the player bound to open the mod-buttons overlay. */
    public static boolean isModButtonsKey(final KeyEvent event) {
        return MOD_BUTTONS_KEY.matches(event);
    }

    public static synchronized void init() {
        // The instances class is shared with the server worker, which has no client classes, so
        // it reads the built-in switches through this supplier instead of calling this class.
        VBVInstances.setBuiltinSeed(VBVInstances::clientBuiltins);
        // Visuality's particle code uses client classes, so the shared hook class calls it only after
        // the client installs these hooks. The dedicated server never registers them.
        VBVVisuality.setClientHooks(VBVVisualityClient.INSTANCE);
        // Publish early and retry on a later init: the first call may run before the mod store
        // is ready, and the early return below would otherwise skip the cache forever.
        VBVLauncherMods.publish();
        if (!MODS.isEmpty()) return;
        // The start-up profile screen is skipped, so read Eagler's saved name before any
        // login path can read it. Otherwise the first login sees an empty username. A missing
        // or blocked profile store must not abort client init: that left the client on a black
        // frame because none of the mods or screens were registered.
        try {
            net.lax1dude.eaglercraft.v1_8.profile.EaglerProfile.readIfNeeded();
        } catch (Throwable t) {
            System.err.println("[VBV] could not read the saved profile at startup: " + t);
        }
        try {
            // Only the client applies feature settings after a recovered storage read. The server
            // target has no client classes, so ensureLoaded() must not reach this method itself.
            VBVConfigStore.setAfterStorageRecovery(VBVConfigStore::loadAll);
            VBVConfigStore.loadAll();
        } catch (Throwable t) {
            // A malformed or unreadable saved setting must not stop the rest of client init:
            // the game would otherwise keep a black frame because no menu code was installed.
            // Keep the session defaults out of storage so a partial load cannot overwrite them.
            VBVConfigStore.markLoadFailed();
            System.err.println("[VBV] could not load saved settings at startup: " + t);
        }
        // The description logic lives in a common item class, so it must not reference client
        // screens or the keyboard by itself. Install the client-only checks here.
        VBVEnchantDescriptions.setClientChecks(
            stack -> (!VBVEnchantDescriptions.onlyOnBooks
                        || stack.getItem() == net.minecraft.world.item.Items.ENCHANTED_BOOK)
                && (!VBVEnchantDescriptions.onlyInEnchantingTable
                    || net.minecraft.client.Minecraft.getInstance().gui.screen()
                        instanceof net.minecraft.client.gui.screens.inventory.EnchantmentScreen),
            () -> net.minecraft.client.Minecraft.getInstance().hasShiftDown());

        reg(MOD_ID, "ViaBackportVisuals Client", VERSION, "melonman106",
            "A native Eaglercraft 26.2 client enhancement suite with performance, interface, rendering and quality-of-life features.",
            "vbvclient:textures/mods/viabackportvisuals-client.png");
        reg("ukus-armor-hud", "Uku's Armor HUD", "1.5.3", "Uku3lig",
            "Displays equipped armor pieces and their remaining durability directly on the HUD.", "vbvclient:textures/mods/ukus-armor-hud.png");
        reg("simple-hud-enhanced", "Simple HUD Enhanced", "1.5.3", "SoRadGaming",
            "A configurable information HUD for coordinates, direction, FPS, server tick rate, velocity, light level, ping, biome, world time, day count, chunk position, active effects and movement statistics.",
            "vbvclient:textures/mods/simple-hud-enhanced.png");
        reg("mouse-tweaks", "Mouse Tweaks", "1.5.3", "YaLTeR",
            "Right-drag places one item per slot and repeats on every pass; left-drag with an item picks up matching stacks (Shift quick-moves them); Shift-drag with an empty hand quick-moves; and the wheel moves items one at a time between the two inventories.", "vbvclient:textures/mods/mouse-tweaks.png");
        reg("appleskin", "AppleSkin", "1.5.3", "Eagler client port",
            "Adds food-level, saturation and hunger-preview information to the in-game HUD using the AppleSkin-style icon atlas.", "vbvclient:textures/mods/appleskin.png");
        reg("gamma-utils", "Gamma Utils", "1.5.3", "Sjouwer",
            "Provides adjustable gamma and brightness controls for clearer visibility in dark environments.", "vbvclient:textures/mods/gamma-utils.png");
        reg("zoomify", "Zoomify", "1.5.3", "Xander",
            "Adds configurable hold or toggle zoom with adjustable field of view.", "vbvclient:textures/mods/zoomify.png");
        reg("betterf3", "BetterF3", "1.5.3", "TreyRuffy",
            "Reorganizes technical debug information into a clearer, configurable on-screen layout.", "vbvclient:textures/mods/betterf3.png");
        reg("vbv-minimap", "Xaero's World Map", "1.5.3", "melonman106",
            "Displays explored terrain, saved waypoints and the player's explored world map. The minimap HUD overlay is disabled.", "vbvclient:textures/mods/vbv-minimap.png");
        reg("jade", "Jade", "1.5.3", "Snownee",
            "Shows contextual information about the block or entity under the crosshair, including optional coordinates.", "vbvclient:textures/mods/jade.png");
        reg("betteradvancements", "Better Advancements", "0.6.0.72", "way2muchnoise (design), VBV (port)",
            "Uses the whole window for the advancement tree, with tabs on both sides, drag and zoom, per-tab scroll positions and a requirement list in every tooltip.", "vbvclient:textures/mods/betteradvancements.png");
        reg("enchdesc", "Enchantment Descriptions", "26.2.0.2", "Darkhax (design), VBV (port)",
            "Adds a short description under each enchantment name in an item tooltip, with book, enchanting-table and Shift-only modes.", "vbvclient:textures/mods/enchdesc.png");
        reg("shulkerboxtooltip", "ShulkerBoxTooltip", "1.5.3", "MisterPeModder",
            "Previews the contents of shulker boxes in a 9×3 inventory grid when Shift-hovering a box in a container.", "vbvclient:textures/mods/shulkerboxtooltip.png");
        reg("litematica", "Litematica", "port", "masa (design), VBV (port)",
            "Loads .litematic schematics as a see-through ghost with a layer view and 90° rotation, and Place blocks builds the schematic near you with the matching block items from your hotbar.", "vbvclient:textures/mods/litematica.png");
        reg("custom-crosshair", "Custom Crosshair", "1.5.3", "melonman106",
            "Edit a 15×15 pixel crosshair with configurable scale, color, presets and locally saved patterns.", "vbvclient:textures/mods/crosshair.png");
        reg("vbv-potion-hud", "Potion HUD", "1.5.3", "melonman106",
            "Lists active status effects with their icon, amplifier and remaining time in a compact HUD panel, replacing the vanilla effect icons while it is enabled.", "vbvclient:textures/mods/vbv-potion-hud.png");
        reg("vbv-inventory-sorter", "Inventory Sorter", "1.5.3", "melonman106",
            "Sorts the 27 backpack slots, or the open chest, barrel, ender chest or shulker box, by item name and merges partial stacks; the hotbar is left alone.", "vbvclient:textures/mods/vbv-inventory-sorter.png");
        reg("vbv-screenshot-manager", "Screenshot Manager", "1.5.3", "melonman106",
            "Saves every screenshot as a PNG in the managed storage folder and lists, opens, downloads or deletes them.", "vbvclient:textures/mods/vbv-screenshot-manager.png");
        reg("chatheads", "Chat Heads", "1.5.3", "dzwdz",
            "Draws each player's skin head beside their chat messages in a reserved gutter, with the chat text shifted right so heads never cover a message. The Tab player list shows the same faces; vanilla only fills it on online-mode connections.", "vbvclient:textures/mods/chatheads.png");
        reg("shieldfixes", "Shield Fixes", "2.1.0", "Walksy (design), VBV (port)",
            "Keeps remote shields visually in sync, fixes remote shield arm poses and plays shield block and break sounds for remote players and explosions.", "vbvclient:textures/mods/shieldfixes.png");
        reg("shieldstatus", "Shield Status", "4.2.1", "Walksy (design), VBV (port)",
            "Colours shields by state: enabled, rising, blocking and disabled by an axe, with optional colour interpolation and greyscale textures.", "vbvclient:textures/mods/shieldstatus.png");
        reg("statuseffecttimer", "Status Effect Timer", "2.0.0", "magicus (design), VBV (port)",
            "Shows each active effect's remaining time under its HUD icon and its amplifier level at the icon's top right. While on, it replaces the Potion HUD panel so the two do not overlap.", "vbvclient:textures/mods/statuseffecttimer.png");
        reg("punchy", "Punchy", "port", "Punchy team (pack format), VBV (port)",
            "First-person arm and item animations from Punchy resource packs: the pack's animation clips and item rules replace the vanilla hand pose, with adjustable item offsets.", "vbvclient:textures/mods/punchy.png");
        // OptiFine and Polytone are not separate mods here: the client reads their pack formats
        // itself. The entries only say what is supported, so the list matches what is installed.
        reg("vbv-optifine", "OptiFine", "26.3 HD U K3", "sp614x (format), VBV (implementation)",
            "Built-in compatibility for OptiFine 26.3 HD U K3 resource packs: custom entity models (.jem/.jpm) with variant rules and random entity textures, connected textures (including an optional bundled pack with OptiFine's default glass, pane, bookshelf and sandstone CTM sets), custom sky layers, emissive textures and custom item textures (CIT). This is not the OptiFine mod; OptiFine shader packs are not supported.",
            "vbvclient:textures/mods/optifine.png");
        reg("visuality", "Visuality", "0.7.15+26.3", "PinkGoosik (design), VBV (port)",
            "Particles from Visuality, rebuilt with the mod's own textures: rain circles on water, coloured slime blobs, charged creeper bolts, sparkles on gold and diamond armour and shiny blocks, souls above soul sand, and bone, feather or emerald hits. Each group can be switched in its config page.",
            "vbvclient:textures/mods/visuality.png");
        reg("vbv-polytone", "Polytone", "port", "MehVahdJukaar (format), VBV (port)",
            "Reads Polytone resource packs: config entries and conditional overlays, block and biome colours, biome sky/fog/cloud attributes, custom particles, particle emitters and particle modifiers. Custom sky textures, lightmaps, post shaders, 3-D and GPU particle models, sounds and GUI edits are not ported; core shaders from selected overlays load through the engine.",
            "vbvclient:textures/mods/polytone.png");
        VBVGeneratedPackMods.register();
        registerFabricCallbacks();
    }

    private static void registerFabricCallbacks() {
        if (callbacksRegistered) return;
        callbacksRegistered = true;

        // Register Gamma Utils and Zoomify through Fabric's native keybinding API.
        VBVExtraFeatures.initializeKeyBindings();

        // Zoomify restores the player's normal FOV as soon as a screen opens.
        ScreenEvents.AFTER_INIT.register((screen, width, height) -> VBVExtraFeatures.onScreenOpened());
        ClientResourceEvents.RELOAD.register(client -> {
            VBVShieldStatus.onResourceReload();
            VBVVisualityClient.onReload();
        });

        // Shared post-vanilla HUD phase for the native HUD ports.
        HudRenderCallback.EVENT.register((client, graphics, tickCounter) -> {
            VBVSimpleHud.render(graphics);
            VBVArmorHud.render(graphics);
            VBVExtraFeatures.renderGammaStatus(graphics);
            VBVAppleSkin.render(graphics);
            VBVJadeHud.render(graphics);
            VBVPotionHud.render(graphics);
            com.melonman106.vbvclient.mods.ModHud.render(graphics);
            VBVCrosshair.render(graphics);
            VBVPerf.render(graphics);
            if (VBVErvVoice.showing()) VBVErvVoice.render(graphics);
            else VBVVoice.render(graphics);
        });

        // The explored map records the local player's current chunk at end tick.
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (MOD_BUTTONS_KEY.consumeClick()) {
                if (client.gui.screen() == null) client.setScreenAndShow(new ModButtonsScreen());
            }
            VBVExtraFeatures.tick(client);
            VBVFriends.tick(client);
            VBVVoice.tick();
            VBVErvVoice.tick();
            VBVInventorySorter.tick(client);
            VBVShieldState.tick();
            VBVPolytone.tick();
            VBVVisualityClient.tick(client);
            VBVWorldMap.tick();
            // The HUD hook does not run on the world-loading screen. Checking here too means a heap
            // spike while chunks are loading can still shed caches before the browser kills the tab.
            VBVMemory.tick();
        });

        // The pre-game page writes its instance and switch choice before it starts the boot.
        // Apply it now, after every mod is registered, so the first title screen already uses it.
        try {
            VBVPreGame.apply();
        } catch (Throwable t) {
            System.err.println("[VBV Launcher] pre-game choice was not applied: " + t);
        }

        // Packs added in the pre-game page are installed once the client can write to the
        // game's filesystem. Shaders are written and chosen now; resource packs wait for
        // the Resource Packs screen's importer, which is the game's own tested path.
        try {
            VBVLauncherPacks.install();
        } catch (Throwable t) {
            System.err.println("[VBV Launcher] launcher packs were not installed: " + t);
        }
    }

    private static void reg(String id, String name, String version, String authors,
                            String description, String icon) {
        registerMod(new VBVModInfo(id, name, version, authors, description, icon, false));
    }

    public static void registerMod(VBVModInfo info) {
        MODS.put(info.id(), info);
        HerzVBVBridge.register(info);
    }

    public static Collection<VBVModInfo> getMods() {
        return Collections.unmodifiableCollection(MODS.values());
    }
}

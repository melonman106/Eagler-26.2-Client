package com.melonman106.vbvclient;

import com.melonman106.vbvclient.punchy.BonePose;
import com.melonman106.vbvclient.punchy.Mat4;
import com.melonman106.vbvclient.punchy.PunchyController;
import com.melonman106.vbvclient.punchy.PunchyLibrary;
import com.melonman106.vbvclient.punchy.PunchyRig;
import com.melonman106.vbvclient.punchy.PunchyRules;
import com.mojang.blaze3d.vertex.PoseStack;
import java.io.BufferedReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.joml.Matrix4f;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * Punchy resource-pack support: first-person arm and item animations driven by a pack's Blockbench animation files.
 *
 * <p>The pack supplies {@code assets/minecraft/punchy/animations/*.animation.json} (the clips) and
 * {@code assets/minecraft/punchy/compat/**.json} (which clip plays for which action and item); an optional
 * {@code punchy/geo/player.geo.json} replaces the built-in arm rig. All parsing and maths live in the game-free
 * {@code punchy} package (plain-JVM tested); this class only reads the pack, collects the player's state and
 * draws the result through the vanilla arm model.
 *
 * <p>While switched on and a pack is loaded, {@link #submit} replaces vanilla's whole first-person arm-and-item
 * pose, except for maps (vanilla keeps drawing those) and an invisible player. When no clip is playing the rig's
 * rest pose is drawn, so an idle hand does not jump when an animation starts.
 */
public final class VBVPunchy {
    private static final String LOG = "[VBV Punchy] ";
    private static final int RIGHT = 0;
    private static final int LEFT = 1;

    /** Item offsets are in hundredths of a block, in the camera-aligned frame vanilla draws held items in. */
    public static final int OFFSET_MIN = -40;
    public static final int OFFSET_MAX = 40;

    private static boolean enabled = false;
    /** A render error pauses Punchy for this session without changing the player's saved switch. */
    private static boolean renderFaulted;
    private static int offsetX = 0;
    private static int offsetY = 0;
    private static int offsetZ = 0;

    private static PunchyLibrary library = new PunchyLibrary();
    private static PunchyRules rules = new PunchyRules();
    private static PunchyRig rig = PunchyRig.defaultRig();
    private static boolean loaded = false;
    private static boolean customRig = false;
    private static String status = "No Punchy pack loaded";

    private static final PunchyController[] controllers = new PunchyController[2];
    private static final boolean[] attackDown = new boolean[2];
    private static final boolean[] useDown = new boolean[2];
    private static final long[] lastNanos = new long[2];
    private static final PunchyController.Input input = new PunchyController.Input();
    private static final Map<String, BonePose> posed = new HashMap<>();

    // The last stack's categories, so the lookup is not repeated every frame.
    private static Item categoryItem;
    private static List<String> categoryList = List.of("EMPTY_HAND");
    private static final List<String> EMPTY_HAND = List.of("EMPTY_HAND");

    private VBVPunchy() {}

    // ------------------------------------------------------------------------------------------------ settings

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
        if (value) renderFaulted = false;
    }

    public static void toggle() {
        setEnabled(!enabled);
    }

    /** True when the renderer should use Punchy: switched on and a pack with clips and rules is loaded. */
    public static boolean isActive() {
        return enabled && loaded && !renderFaulted;
    }

    public static String status() {
        return status;
    }

    public static int getOffsetX() { return offsetX; }
    public static int getOffsetY() { return offsetY; }
    public static int getOffsetZ() { return offsetZ; }

    public static void setOffsets(int x, int y, int z) {
        offsetX = Math.max(OFFSET_MIN, Math.min(OFFSET_MAX, x));
        offsetY = Math.max(OFFSET_MIN, Math.min(OFFSET_MAX, y));
        offsetZ = Math.max(OFFSET_MIN, Math.min(OFFSET_MAX, z));
    }

    public static void resetOffsets() {
        offsetX = 0;
        offsetY = 0;
        offsetZ = 0;
    }

    // ----------------------------------------------------------------------------------------------- loading

    /** Called from the entity renderer dispatcher's reload (every resource reload): reads the pack's Punchy files. */
    public static void reload(ResourceManager manager) {
        // A new pack may not hit whatever the last render choked on, so give it a fresh try.
        renderFaulted = false;
        try {
            PunchyLibrary lib = new PunchyLibrary();
            PunchyRules ruleSet = new PunchyRules();
            int files = 0;

            List<Map.Entry<Identifier, Resource>> animations = new ArrayList<>(
                manager.listResources("punchy/animations", id -> id.getPath().endsWith(".json")).entrySet());
            animations.sort((a, b) -> a.getKey().toString().compareTo(b.getKey().toString()));
            for (Map.Entry<Identifier, Resource> e : animations) {
                String text = read(e.getValue());
                if (text != null) {
                    lib.add(e.getKey().getPath(), text);
                    files++;
                }
            }

            // default_tuning.json first: the more specific compat files override it.
            List<Map.Entry<Identifier, Resource>> compat = new ArrayList<>(
                manager.listResources("punchy/compat", id -> id.getPath().endsWith(".json")).entrySet());
            compat.sort((a, b) -> {
                boolean da = a.getKey().getPath().endsWith("default_tuning.json");
                boolean db = b.getKey().getPath().endsWith("default_tuning.json");
                if (da != db) return da ? -1 : 1;
                return a.getKey().toString().compareTo(b.getKey().toString());
            });
            for (Map.Entry<Identifier, Resource> e : compat) {
                String text = read(e.getValue());
                if (text != null) ruleSet.add(e.getKey().getPath(), text);
            }

            PunchyRig geo = null;
            Optional<Resource> geoFile = manager.getResource(Identifier.withDefaultNamespace("punchy/geo/player.geo.json"));
            if (geoFile.isEmpty()) geoFile = manager.getResource(Identifier.fromNamespaceAndPath("punchy", "geo/player.geo.json"));
            if (geoFile.isPresent()) {
                String text = read(geoFile.get());
                if (text != null) geo = PunchyRig.parse(text);
            }

            library = lib;
            rules = ruleSet;
            customRig = geo != null;
            rig = geo != null ? geo : PunchyRig.defaultRig();
            loaded = lib.size() > 0 && !ruleSet.isEmpty();
            controllers[RIGHT] = null;
            controllers[LEFT] = null;
            categoryItem = null;
            if (loaded) {
                status = lib.size() + " animations, " + ruleSet.entryCount() + " item rules" + (customRig ? " (pack rig)" : "");
                if (!lib.problems().isEmpty() || !ruleSet.problems().isEmpty()) {
                    status += ", " + (lib.problems().size() + ruleSet.problems().size()) + " file(s) skipped";
                }
            } else {
                status = files == 0 ? "No Punchy pack loaded" : "Pack has no usable animations/rules";
            }
            System.out.println(LOG + status + " [" + files + " animation file(s)]");
            for (Map.Entry<String, String> p : lib.problems().entrySet()) System.err.println(LOG + p.getKey() + ": " + p.getValue());
            for (Map.Entry<String, String> p : ruleSet.problems().entrySet()) System.err.println(LOG + p.getKey() + ": " + p.getValue());
        } catch (Exception error) {
            loaded = false;
            status = "Failed to load: " + error;
            System.err.println(LOG + status);
        }
    }

    private static String read(Resource resource) {
        try (BufferedReader reader = resource.openAsReader()) {
            StringBuilder out = new StringBuilder();
            char[] buffer = new char[8192];
            int n;
            while ((n = reader.read(buffer)) > 0) out.append(buffer, 0, n);
            return out.toString();
        } catch (Exception error) {
            System.err.println(LOG + "could not read a pack file: " + error);
            return null;
        }
    }

    // ------------------------------------------------------------------------------------------------ rendering

    /**
     * Punchy first-person animation rendering needs the 26.2 ItemInHandRenderer API, which the
     * Eaglercraft 26.4.1 first-person renderer replaced. Punchy stays listed and configurable, but
     * its hand animation is not drawn on 26.4.1 yet; vanilla (and the VBV arm layer) draws the hand.
     */
    public static boolean submitUnavailable() {
        return false;
    }
}

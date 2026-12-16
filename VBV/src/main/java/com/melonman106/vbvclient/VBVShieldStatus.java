package com.melonman106.vbvclient;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.object.equipment.ShieldModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import net.minecraft.client.renderer.special.ShieldSpecialRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;

/**
 * Native port of ShieldStatus: tints shields by state (enabled, raising, blocking, disabled by
 * an axe) and colour-interpolates the cooldown. Custom cropped banner textures are not ported.
 */
public final class VBVShieldStatus {
    public static final Identifier SHIELD_TEXTURE =
        Identifier.withDefaultNamespace("textures/entity/shield/shield_base_nopattern.png");
    public static final int COLOR_WHITE = 0xFFFFFFFF;

    public static final int[] PALETTE = {
        0xFF00FF00, 0xFFFF0000, 0xFFFFFF00, 0xFF00FFFF, 0xFF0080FF, 0xFFFF00FF, 0xFFFFFFFF, 0xFFFF8000
    };
    public static final String[] PALETTE_NAMES = {"Green", "Red", "Yellow", "Cyan", "Blue", "Magenta", "White", "Orange"};

    public static boolean enabled = true;
    public static boolean colorInterpolation = false;
    public static boolean grayscaleTexture = false;
    /** 0 = all players, 1 = self only, 2 = other players only. */
    public static int shownPlayers = 0;
    public static boolean customEnabledShieldColor = true;
    public static boolean customUsingShieldColor = false;
    public static boolean customRisingShieldColor = false;
    public static boolean customDisabledShieldColor = true;
    public static int enabledColor = 0xFF00FF00;
    public static int usingColor = 0xFF00FF00;
    public static int risingColor = 0xFFFFFF00;
    public static int disabledColor = 0xFFFF0000;

    private static final Map<Identifier, Identifier> GRAYSCALE = new HashMap<>();
    private static Player focusedPlayer;
    private static VBVShieldSpecialSubmitter shieldSpecialSubmitter;

    private VBVShieldStatus() {}

    private static boolean shows(Player player) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean self = minecraft != null && player == minecraft.player;
        return switch (shownPlayers) {
            case 1 -> self;
            case 2 -> !self;
            default -> true;
        };
    }

    public static int getColor(Player player) {
        if (player == null || !shows(player)) return COLOR_WHITE;
        boolean cooldown = VBVShieldState.isCoolingDown(player);
        boolean active = VBVShieldState.isUsingShield(player);
        boolean rising = isShieldRising(player);
        if (rising && customRisingShieldColor) return risingColor;
        if (active && customUsingShieldColor) return usingColor;
        int currentEnabled = customEnabledShieldColor ? enabledColor : COLOR_WHITE;
        int currentDisabled = customDisabledShieldColor ? disabledColor : COLOR_WHITE;
        if (!colorInterpolation) return cooldown ? currentDisabled : currentEnabled;
        float progress = cooldown ? VBVShieldState.getCooldownProgress(player) : 0.0F;
        return lerpColor(currentEnabled, currentDisabled, progress);
    }

    private static boolean isShieldRising(Player player) {
        boolean active = VBVShieldState.isUsingShield(player);
        return VBVShieldState.isHoldingUsableShield(player) && player.isUsingItem() && !active && !VBVShieldState.isCoolingDown(player);
    }

    static int lerpColor(int from, int to, float progress) {
        float t = Math.max(0.0F, Math.min(1.0F, progress));
        int a = Math.round(((from >>> 24) & 0xFF) + (((to >>> 24) & 0xFF) - ((from >>> 24) & 0xFF)) * t);
        int r = Math.round(((from >>> 16) & 0xFF) + (((to >>> 16) & 0xFF) - ((from >>> 16) & 0xFF)) * t);
        int g = Math.round(((from >>> 8) & 0xFF) + (((to >>> 8) & 0xFF) - ((from >>> 8) & 0xFF)) * t);
        int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t);
        return (clampByte(a) << 24) | (clampByte(r) << 16) | (clampByte(g) << 8) | clampByte(b);
    }

    private static int clampByte(int value) {
        return Math.max(0, Math.min(255, value));
    }

    public static Player getFocusedPlayer() {
        return focusedPlayer;
    }

    /** Called before {@code super.submitArmWithItem} in {@code PlayerItemInHandLayer}. */
    public static void setFocusedPlayerFromEntity(int entityId) {
        if (!enabled) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.level == null) return;
        try {
            if (minecraft.level.getEntity(entityId) instanceof Player player) focusedPlayer = player;
        } catch (RuntimeException ignored) {
        }
    }

    public static void checkDisplayContext(ItemDisplayContext context) {
        if (context == null || context.firstPerson() || context == ItemDisplayContext.GUI || focusedPlayer == null) {
            Minecraft minecraft = Minecraft.getInstance();
            focusedPlayer = minecraft == null ? null : minecraft.player;
        }
    }

    public static void setupShieldSpecialSubmitter(ShieldModel model, SpriteGetter sprites) {
        shieldSpecialSubmitter = new VBVShieldSpecialSubmitter(model, sprites);
    }

    /** Called before the item render state submits its special model. */
    public static boolean redirectShieldSubmit(ItemDisplayContext context, Object specialRenderer, Object argument,
                                               com.mojang.blaze3d.vertex.PoseStack poseStack,
                                               SubmitNodeCollector collector, int lightCoords, int overlayCoords,
                                               boolean hasFoil) {
        if (!enabled || !(specialRenderer instanceof ShieldSpecialRenderer) || shieldSpecialSubmitter == null) return false;
        DataComponentMap components = argument instanceof DataComponentMap map ? map : null;
        shieldSpecialSubmitter.submit(context, components, poseStack, collector, lightCoords, overlayCoords, hasFoil);
        return true;
    }

    /** Called before {@code GuiItemAtlas.getOrUpdate} in {@code GuiRenderer.prepareItemElements}. */
    public static void animateShieldItem(TrackingItemStackRenderState state) {
        if (!enabled || state == null) return;
        Object identity = state.getModelIdentity();
        if (identity != null && String.valueOf(identity).contains("shield")) state.setAnimated();
    }

    /** Drops cached greyscale copies so a resource reload rebuilds them from the new shield texture. */
    public static void onResourceReload() {
        Minecraft client = Minecraft.getInstance();
        if (client != null) {
            for (Identifier id : GRAYSCALE.values()) {
                try {
                    client.getTextureManager().release(id);
                } catch (RuntimeException ignored) {
                }
            }
        }
        GRAYSCALE.clear();
    }

    /** Converts a texture into a greyscale copy once and caches the registered texture id. */
    public static Identifier grayscale(Identifier original) {
        Identifier cached = GRAYSCALE.get(original);
        if (cached != null) return cached;
        Minecraft client = Minecraft.getInstance();
        if (client == null) return original;
        TextureManager textureManager = client.getTextureManager();
        NativeImage originalImage = null;
        try {
            if (textureManager.getTexture(original) instanceof DynamicTexture nativeTex) {
                NativeImage copy = new NativeImage(nativeTex.getPixels().getWidth(), nativeTex.getPixels().getHeight(), false);
                copy.copyFrom(nativeTex.getPixels());
                originalImage = copy;
            }
        } catch (Exception ignored) {
        }
        if (originalImage == null) {
            try {
                Optional<Resource> resource = client.getResourceManager().getResource(original);
                if (resource.isPresent()) {
                    try (InputStream in = resource.get().open()) {
                        originalImage = NativeImage.read(in);
                    }
                }
            } catch (IOException | RuntimeException ignored) {
            }
        }
        if (originalImage == null) return original;
        NativeImage grayscale = new NativeImage(originalImage.getWidth(), originalImage.getHeight(), false);
        for (int y = 0; y < grayscale.getHeight(); y++) {
            for (int x = 0; x < grayscale.getWidth(); x++) {
                int rgba = originalImage.getPixel(x, y);
                int alpha = rgba >>> 24 & 0xFF;
                int red = rgba >>> 16 & 0xFF;
                int green = rgba >>> 8 & 0xFF;
                int blue = rgba & 0xFF;
                int gray = (int) (red * 0.299F + green * 0.587F + blue * 0.114F);
                grayscale.setPixel(x, y, alpha << 24 | gray << 16 | gray << 8 | gray);
            }
        }
        Identifier newId = Identifier.fromNamespaceAndPath(original.getNamespace(), "grayscale/" + original.getPath());
        textureManager.register(newId, new DynamicTexture(newId::toString, grayscale));
        GRAYSCALE.put(original, newId);
        return newId;
    }

    // ---- Config helpers used by the feature config screen and config store ----

    public static boolean showAllPlayers() { return shownPlayers == 0; }

    public static void cycleShownPlayers() { shownPlayers = (shownPlayers + 1) % 3; }

    public static String shownPlayersName() {
        return switch (shownPlayers) {
            case 1 -> "Self only";
            case 2 -> "Other players only";
            default -> "All";
        };
    }

    public static String shownPlayersKey() {
        return switch (shownPlayers) {
            case 1 -> "self_only";
            case 2 -> "other_players_only";
            default -> "all";
        };
    }

    public static int parseShownPlayers(String value) {
        if (value == null) return 0;
        String text = value.trim().toLowerCase(java.util.Locale.ROOT);
        if ("self_only".equals(text) || "1".equals(text)) return 1;
        if ("other_players_only".equals(text) || "2".equals(text)) return 2;
        return 0;
    }

    public static String colorName(int argb) {
        for (int i = 0; i < PALETTE.length; i++) if (PALETTE[i] == argb) return PALETTE_NAMES[i];
        return String.format(java.util.Locale.ROOT, "#%08X", argb);
    }

    public static int cyclePalette(int current) {
        for (int i = 0; i < PALETTE.length; i++) if (PALETTE[i] == current) return PALETTE[(i + 1) % PALETTE.length];
        return PALETTE[0];
    }

    public static String enabledColorName() { return colorName(enabledColor); }
    public static String usingColorName() { return colorName(usingColor); }
    public static String risingColorName() { return colorName(risingColor); }
    public static String disabledColorName() { return colorName(disabledColor); }
    public static void cycleEnabledColor() { enabledColor = cyclePalette(enabledColor); }
    public static void cycleUsingColor() { usingColor = cyclePalette(usingColor); }
    public static void cycleRisingColor() { risingColor = cyclePalette(risingColor); }
    public static void cycleDisabledColor() { disabledColor = cyclePalette(disabledColor); }
}

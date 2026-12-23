package com.melonman106.vbvclient;

import net.minecraft.core.BlockPos;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Native port of the Visuality mod (0.7.15+26.3): little visual particles from the mod's own textures and assets.
 *
 * <p>Water circles fall on rain-hit water, slimes leave coloured blobs, charged creepers crackle, shiny armour and
 * shiny blocks sparkle, soul sand in the nether base blocks sends up souls, hits pop bones or feathers or emeralds,
 * and sprinting over soul blocks kicks up a soul. The switches match the mod's config page; the master switch is the
 * {@code visuality} built-in mod in the launcher and the Mods screen.</p>
 *
 * <p>The particle code lives in {@link VBVVisualityClient}. Common entity classes call the three entry points below
 * on the dedicated server too, and the server TeaVM target has no {@code net.minecraft.client} classes, so this class
 * must not reference any client types. The client installs its hooks in {@code VBVClient.init}; without them the
 * hooks return false and the server keeps the vanilla particles.</p>
 */
public final class VBVVisuality {
    public static boolean enabled = true;
    public static boolean waterEnabled = true;
    public static boolean waterColored = true;
    public static int waterDensity = 10;
    public static int waterRadius = 16;
    public static boolean slimeEnabled = true;
    public static int slimeColor = 8978297;
    public static boolean chargeEnabled = true;
    public static boolean sparkleEnabled = true;
    public static boolean soulEnabled = true;
    public static boolean hitEnabled = true;
    public static boolean shinyArmorEnabled = true;
    public static boolean shinyBlocksEnabled = true;

    /** Client-only implementation of the entity hooks; installed by {@link VBVClient}. */
    public interface ClientHooks {
        boolean slimeLanding(Entity entity, double x, double y, double z);

        boolean sprintSoul(Level level, BlockState state, BlockPos pos, double x, double y, double z);

        void onHurt(LivingEntity entity, DamageSource source);
    }

    private static ClientHooks clientHooks;

    private VBVVisuality() {}

    /** Installed by the client half; the dedicated server never registers client particles. */
    public static void setClientHooks(ClientHooks hooks) {
        clientHooks = hooks;
    }

    /** Replaces the landing squish particles of a slime with the mod's blobs. True when it did. */
    public static boolean slimeLanding(Entity entity, double x, double y, double z) {
        ClientHooks hooks = clientHooks;
        return hooks != null && hooks.slimeLanding(entity, x, y, z);
    }

    /** Whether sprinting over a wither base block should send up a soul instead of the block dust. */
    public static boolean sprintSoul(Level level, BlockState state, BlockPos pos, double x, double y, double z) {
        ClientHooks hooks = clientHooks;
        return hooks != null && hooks.sprintSoul(level, state, pos, x, y, z);
    }

    /** Spawns the mod's hit particles when an entity takes a hit on the client. Called from LivingEntity.handleDamageEvent. */
    public static void onHurt(LivingEntity entity, DamageSource source) {
        ClientHooks hooks = clientHooks;
        if (hooks != null) hooks.onHurt(entity, source);
    }
}

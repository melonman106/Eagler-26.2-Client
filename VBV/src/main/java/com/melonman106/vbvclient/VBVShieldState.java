package com.melonman106.vbvclient;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * Native shield state tracker, replacing the subset of WalksyLib that ShieldFixes and ShieldStatus
 * used: raise ticks, the local/remote shield cooldown, the shield-disable status and break-sound
 * attribution for remote players.
 */
public final class VBVShieldState {
    private static final int ATTACK_ENTRY_TTL_TICKS = 20;
    private static final int COOLDOWN_TICKS = 100;
    private static final int BLOCKING_TICKS = 3;
    private static final int USING_TICKS = 5;
    private static final int LOCAL_COOLDOWN_GRACE_TICKS = 2;
    private static final double SOUND_MATCH_RADIUS_SQ = 6.0 * 6.0;
    private static final byte SHIELD_DISABLE_STATUS = 30;

    private static final Map<UUID, Integer> SHIELD_USE_TICKS = new HashMap<>();
    private static final Map<UUID, Integer> COOLDOWNS = new HashMap<>();
    private static final Map<UUID, AttackEntry> ATTACKS = new HashMap<>();
    private static int localShieldCooldownTicks;
    private static int currentTick;
    private static int soundTick;
    private static PendingBreak pendingBreak;
    private static ItemStack shieldStack;

    private record AttackEntry(Vec3 position, int tick, boolean blocking) {}

    private record PendingBreak(UUID target, int createdTick) {}

    private VBVShieldState() {}

    public static void tick() {
        soundTick++;
        final int tick = soundTick;
        if (!ATTACKS.isEmpty()) ATTACKS.values().removeIf(entry -> tick - entry.tick() > ATTACK_ENTRY_TTL_TICKS);

        Minecraft client = Minecraft.getInstance();
        if (client == null) return;
        ClientLevel level = client.level;
        if (level == null) return;
        currentTick++;
        int using = 0;
        for (Player player : level.players()) {
            if (isUsingShieldItem(player)) {
                SHIELD_USE_TICKS.merge(player.getUUID(), 1, Integer::sum);
                using++;
            } else if (!SHIELD_USE_TICKS.isEmpty()) {
                SHIELD_USE_TICKS.remove(player.getUUID());
            }
        }
        if (SHIELD_USE_TICKS.size() != using) {
            SHIELD_USE_TICKS.keySet().removeIf(uuid -> level.getPlayerByUUID(uuid) == null);
        }
        localShieldCooldownTicks = client.player != null && localShieldOnCooldown(client.player) ? localShieldCooldownTicks + 1 : 0;
        if (pendingBreak != null && currentTick - pendingBreak.createdTick() >= 1) {
            if (client.player == null || !localShieldOnCooldown(client.player)) {
                disable(level.getPlayerByUUID(pendingBreak.target()));
            }
            pendingBreak = null;
        }
        if (!COOLDOWNS.isEmpty()) {
            COOLDOWNS.replaceAll((uuid, ticks) -> ticks - 1);
            COOLDOWNS.values().removeIf(ticks -> ticks <= 0);
        }
    }

    public static void disable(Player player) {
        if (player == null) return;
        COOLDOWNS.put(player.getUUID(), COOLDOWN_TICKS);
    }

    public static void handleEntityStatus(Player player, byte status) {
        if (player == null || status != SHIELD_DISABLE_STATUS) return;
        Minecraft client = Minecraft.getInstance();
        if (client != null && player != client.player) disable(player);
    }

    public static void handlePlayerAttack(Player target) {
        if (target == null) return;
        Minecraft client = Minecraft.getInstance();
        LocalPlayer local = client == null ? null : client.player;
        if (local == null || !disablesShield(local)) return;
        ATTACKS.put(target.getUUID(), new AttackEntry(target.position(), soundTick, shieldUseTicks(target) >= BLOCKING_TICKS));
    }

    /** Called after a shield break sound packet; attributes it to a recorded attacked player. */
    public static void onSound(Holder<SoundEvent> sound, Vec3 position) {
        if (sound == null || position == null) return;
        String id;
        try {
            id = sound.unwrapKey().map(key -> key.identifier().toString())
                .orElseGet(() -> sound.value().location().toString()).toLowerCase(Locale.ROOT);
        } catch (RuntimeException ignored) {
            return;
        }
        if (!id.contains("shield.break")) return;
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.level == null) return;
        ClientLevel level = client.level;
        LocalPlayer local = client.player;
        if (local == null) return;

        if (localShieldCooldownTicks > LOCAL_COOLDOWN_GRACE_TICKS) {
            Player nearest = null;
            double nearestDistSq = Double.POSITIVE_INFINITY;
            for (Player player : level.players()) {
                if (player == local) continue;
                double distSq = player.position().distanceToSqr(position);
                if (distSq <= nearestDistSq) {
                    nearestDistSq = distSq;
                    nearest = player;
                }
            }
            disable(nearest);
            return;
        }

        UUID bestId = null;
        Player best = null;
        double bestDistSq = Double.POSITIVE_INFINITY;
        for (Map.Entry<UUID, AttackEntry> entry : ATTACKS.entrySet()) {
            AttackEntry value = entry.getValue();
            if (soundTick - value.tick() > ATTACK_ENTRY_TTL_TICKS) continue;
            Player player = level.getPlayerByUUID(entry.getKey());
            if (player == null || player != local && !value.blocking()) continue;
            if (player == local) continue;
            double distSq = Math.min(player.position().distanceToSqr(position), value.position().distanceToSqr(position));
            if (distSq > SOUND_MATCH_RADIUS_SQ) continue;
            if (distSq < bestDistSq || (distSq == bestDistSq && player == local)) {
                bestId = entry.getKey();
                best = player;
                bestDistSq = distSq;
            }
        }
        if (best != null) {
            ATTACKS.remove(bestId);
            if (bestDistSq < local.position().distanceToSqr(position)) {
                disable(best);
            } else {
                pendingBreak = new PendingBreak(best.getUUID(), currentTick);
            }
        }
    }

    public static boolean isCoolingDown(Player player) {
        if (player == null) return false;
        Minecraft client = Minecraft.getInstance();
        LocalPlayer local = client == null ? null : client.player;
        if (player == local) return localShieldOnCooldown(local);
        return COOLDOWNS.containsKey(player.getUUID());
    }

    public static float getCooldownProgress(Player player) {
        if (player == null) return 0.0F;
        Minecraft client = Minecraft.getInstance();
        LocalPlayer local = client == null ? null : client.player;
        if (player == local) return local.getCooldowns().getCooldownPercent(shieldStack(), 0);
        int remaining = COOLDOWNS.getOrDefault(player.getUUID(), 0);
        return Math.max(0.0F, Math.min(1.0F, remaining / (float) COOLDOWN_TICKS));
    }

    public static boolean isUsingShield(Player player) {
        return isUsingShield(player, true);
    }

    public static boolean isUsingShield(Player player, boolean factorDelay) {
        if (player == null) return false;
        if (!factorDelay) return isUsingShieldItem(player);
        return shieldUseTicks(player) >= USING_TICKS;
    }

    public static int shieldUseTicks(Player player) {
        return player == null ? 0 : SHIELD_USE_TICKS.getOrDefault(player.getUUID(), 0);
    }

    public static boolean isUsingShieldItem(Player player) {
        return player != null && player.isUsingItem()
            && (player.getItemInHand(player.getUsedItemHand()).is(Items.SHIELD) || isHoldingUsableShield(player));
    }

    public static boolean isHoldingUsableShield(Player player) {
        if (player == null) return false;
        ItemStack mainHand = player.getMainHandItem();
        boolean holdingShield = mainHand.is(Items.SHIELD) || player.getOffhandItem().is(Items.SHIELD);
        return holdingShield && (mainHand.is(Items.SHIELD) || mainHand.getUseDuration(player) == 0);
    }

    public static boolean disablesShield(Player player) {
        return player != null && player.getWeaponItem().is(ItemTags.AXES);
    }

    private static boolean localShieldOnCooldown(LocalPlayer player) {
        return player != null && player.getCooldowns().isOnCooldown(shieldStack());
    }

    private static ItemStack shieldStack() {
        if (shieldStack == null) shieldStack = new ItemStack(Items.SHIELD);
        return shieldStack;
    }
}

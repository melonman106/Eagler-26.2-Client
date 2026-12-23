package com.melonman106.vbvclient;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel.ArmPose;
import net.minecraft.core.component.DataComponents;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SwingAnimationType;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Native port of ShieldFixes: keeps remote players' raised shields in sync between the server
 * and the client ticker, fixes remote shield arm poses and item "using" state, and plays the
 * shield block/break sounds for remote players and explosions.
 */
public final class VBVShieldFixes {
    public static boolean enabled = true;
    public static boolean factorDelay = false;
    private static final int IDLE_USE_TIME = 72000;

    private VBVShieldFixes() {}

    /** Called at the start of {@code LocalPlayer.tick()}; copies remote shield use onto the player. */
    public static void syncRemoteShieldUse() {
        if (!enabled) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.level == null) return;
        for (Player player : minecraft.level.players()) {
            if (player != minecraft.player && VBVShieldState.isUsingShield(player, false)) {
                player.vbvSetActiveItem(player.getItemInHand(player.getUsedItemHand()));
                player.vbvSetItemUseTime(IDLE_USE_TIME - VBVShieldState.shieldUseTicks(player));
            }
        }
    }

    public static boolean isUsingShield(Player player, boolean delay) {
        return VBVShieldState.isUsingShield(player, delay);
    }

    public static boolean isUsingShield(Player player, Vec3 source, boolean delay) {
        if (!isUsingShield(player, delay)) return false;
        if (source == null) return true;
        Vec3 viewVector = player.getViewVector(1.0F);
        Vec3 vectorTo = source.vectorTo(player.position()).normalize();
        Vec3 flat = new Vec3(vectorTo.x, 0.0D, vectorTo.z);
        return flat.dot(viewVector) < 0.0D;
    }

    public static boolean disablesShield(Player player) {
        return VBVShieldState.disablesShield(player);
    }

    /** Called at the head of {@code LivingEntity.handleEntityEvent(byte)}. */
    public static void onEntityStatus(LivingEntity entity, byte status) {
        if (entity instanceof Player player) VBVShieldState.handleEntityStatus(player, status);
        if (status == 30 && enabled) onDisable(entity);
    }

    public static void onDisable(LivingEntity entity) {
        if (entity == null) return;
        sound(entity, SoundEvents.SHIELD_BREAK.value());
    }

    /** Called before a local attack is sent; plays the block sound when the target is blocking it. */
    public static void onAttack(Player target) {
        if (!enabled || target == null) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null) return;
        if (isUsingShield(target, minecraft.player.position(), true) && !disablesShield(minecraft.player)) {
            sound(target, SoundEvents.SHIELD_BLOCK.value());
        }
    }

    /** Called at the head of {@code ClientPacketListener.handleExplosion}. */
    public static void onExplosion(Vec3 center, Level level, float power) {
        if (!enabled || center == null || level == null || !level.isClientSide()) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null) return;
        float maxDistance = power * 2.0F;
        int x1 = Mth.floor(center.x - maxDistance - 1.0D);
        int x2 = Mth.floor(center.x + maxDistance + 1.0D);
        int y1 = Mth.floor(center.y - maxDistance - 1.0D);
        int y2 = Mth.floor(center.y + maxDistance + 1.0D);
        int z1 = Mth.floor(center.z - maxDistance - 1.0D);
        int z2 = Mth.floor(center.z + maxDistance + 1.0D);
        AABB box = new AABB(x1, y1, z1, x2, y2, z2);
        List<Player> players = level.getEntitiesOfClass(Player.class, box, player -> true);
        for (Player player : players) {
            if (!player.isAlive()) continue;
            double distance = Math.sqrt(player.distanceToSqr(center));
            if (distance < maxDistance && isUsingShield(player, center, factorDelay)) {
                sound(player, SoundEvents.SHIELD_BLOCK.value());
            }
        }
    }

    private static void sound(LivingEntity entity, SoundEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.level == null || event == null) return;
        minecraft.level.playSound(entity, entity.getX(), entity.getY(), entity.getZ(), event,
            entity.getSoundSource(), 1.0F, 0.8F + minecraft.level.getRandom().nextFloat() * 0.4F);
    }

    /** Replacement for the remote-player branch of {@code AvatarRenderer.getArmPose}. */
    public static ArmPose armPose(Avatar avatar, Player player, ItemStack stack, InteractionHand hand) {
        boolean usingShield = isUsingShield(player, factorDelay);
        if (stack.isEmpty()) {
            return ArmPose.EMPTY;
        }
        if (!player.isSwinging() && stack.is(Items.CROSSBOW) && CrossbowItem.isCharged(stack) && !usingShield) {
            return ArmPose.CROSSBOW_HOLD;
        }
        if (player.getUsedItemHand() == hand && player.getUseItemRemainingTicks() > 0) {
            ItemUseAnimation useAnimation = stack.getUseAnimation();
            if (useAnimation == ItemUseAnimation.BLOCK && (usingShield || !stack.is(Items.SHIELD))) {
                return ArmPose.BLOCK;
            }
            if (useAnimation == ItemUseAnimation.BOW) return ArmPose.BOW_AND_ARROW;
            if (useAnimation == ItemUseAnimation.SPEAR) return ArmPose.SPEAR;
            if (useAnimation == ItemUseAnimation.TRIDENT) return ArmPose.THROW_TRIDENT;
            if (useAnimation == ItemUseAnimation.CROSSBOW) return ArmPose.CROSSBOW_CHARGE;
            if (useAnimation == ItemUseAnimation.SPYGLASS) return ArmPose.SPYGLASS;
            if (useAnimation == ItemUseAnimation.TOOT_HORN) return ArmPose.TOOT_HORN;
            if (useAnimation == ItemUseAnimation.BRUSH) return ArmPose.BRUSH;
        }
        SwingAnimation swingAnimation = stack.get(DataComponents.ATTACK_ANIMATION);
        if (swingAnimation != null && swingAnimation.type() == SwingAnimationType.STAB && player.isSwinging()) {
            return ArmPose.SPEAR;
        }
        if (stack.is(ItemTags.SPEARS)) return ArmPose.SPEAR;
        return ArmPose.ITEM;
    }
}

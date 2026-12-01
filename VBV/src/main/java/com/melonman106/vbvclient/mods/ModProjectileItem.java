package com.melonman106.vbvclient.mods;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.arrow.SpectralArrow;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEgg;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownExperienceBottle;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * An item declared in a mod's {@code projectiles.json}. Using it throws a vanilla projectile entity configured with the
 * mod's speed, damage, knockback, ignition and crit settings. The entity is a game one (snowball, egg, experience
 * bottle, arrow or spectral arrow), so the integrated server already knows it and no custom entity type is needed; a
 * snowball, egg or bottle shows the item's own texture while it flies.
 */
public final class ModProjectileItem extends Item {
    private final ModProjectiles.Def projectile;

    public ModProjectileItem(final Item.Properties properties, final ModProjectiles.Def projectile) {
        super(properties);
        this.projectile = projectile;
    }

    @Override
    public InteractionResult use(final Level level, final Player player, final InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!(level instanceof ServerLevel serverLevel)) return InteractionResult.SUCCESS;
        Projectile entity = spawn(serverLevel, player, stack);
        if (entity == null) return InteractionResult.FAIL;
        if (!player.hasInfiniteMaterials()) stack.shrink(1);
        return InteractionResult.SUCCESS;
    }

    private Projectile spawn(final ServerLevel level, final Player player, final ItemStack stack) {
        Projectile entity = switch (projectile.entity()) {
            case "egg" -> new ThrownEgg(level, player, stack);
            case "experience_bottle" -> new ThrownExperienceBottle(level, player, stack);
            case "arrow" -> arrow(new Arrow(level, player, stack, player.getMainHandItem()));
            case "spectral_arrow" -> spectralArrow(new SpectralArrow(level, player, stack, player.getMainHandItem()));
            default -> new Snowball(level, player, stack);
        };
        entity.setPos(player.getX(), player.getEyeY() - 0.1, player.getZ());
        if (projectile.ignite() > 0) entity.igniteForSeconds(projectile.ignite());
        entity.shootFromRotation(player, player.getXRot(), player.getYRot(), 0.0F, projectile.speed(), 1.0F);
        level.addFreshEntity(entity);
        return entity;
    }

    private Arrow arrow(final Arrow arrow) {
        if (projectile.damage() > 0.0F) arrow.setBaseDamage(projectile.damage());
        arrow.setCritArrow(projectile.crit());
        return arrow;
    }

    private SpectralArrow spectralArrow(final SpectralArrow arrow) {
        if (projectile.damage() > 0.0F) arrow.setBaseDamage(projectile.damage());
        return arrow;
    }
}

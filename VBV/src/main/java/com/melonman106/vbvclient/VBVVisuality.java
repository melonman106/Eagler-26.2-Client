package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.animal.chicken.ChickenVariants;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.cubemob.AbstractCubeMob;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Native port of the Visuality mod (0.7.15+26.3): little visual particles from the mod's own textures and assets.
 *
 * <p>Water circles fall on rain-hit water, slimes leave coloured blobs, charged creepers crackle, shiny armour and
 * shiny blocks sparkle, soul sand in the nether base blocks sends up souls, hits pop bones or feathers or emeralds,
 * and sprinting over soul blocks kicks up a soul. The switches match the mod's config page; the master switch is the
 * {@code visuality} built-in mod in the launcher and the Mods screen.</p>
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

    private static final int MAX_BLOCK_CHECKS = 24;
    private static final Map<Integer, Long> HURT_COOLDOWN = new HashMap<>();
    private static ClientLevel lastLevel;

    private VBVVisuality() {}

    /** Called on a resource reload: the particle atlas, and so every cached sprite, is made again. */
    public static void onReload() {
        VBVVisualityParticles.clearSprites();
    }

    /** Called at the end of every client tick. Cheap and silent when off or outside a world. */
    public static void tick(Minecraft minecraft) {
        if (!enabled || minecraft == null) return;
        ClientLevel level = minecraft.level;
        if (level == null || minecraft.player == null) {
            lastLevel = null;
            HURT_COOLDOWN.clear();
            return;
        }
        if (level != lastLevel) {
            lastLevel = level;
            HURT_COOLDOWN.clear();
        }
        if (waterEnabled) waterCircles(minecraft, level);
        if (shinyArmorEnabled || chargeEnabled) entities(minecraft, level);
        if (soulEnabled || sparkleEnabled) blocks(level, minecraft.player.blockPosition());
    }

    private static void waterCircles(Minecraft minecraft, ClientLevel level) {
        if (minecraft.isPaused() || waterDensity <= 0 || waterRadius <= 0) return;
        if (minecraft.options.particles().get() == ParticleStatus.MINIMAL) return;
        if (!level.dimension().equals(Level.OVERWORLD) || !level.isRaining()) return;
        if (minecraft.player.isUnderWater()) return;
        BlockPos playerOn = minecraft.player.getOnPos();
        Biome biome = level.getBiome(playerOn).value();
        if (biome.getPrecipitationAt(playerOn, level.getSeaLevel()) != Biome.Precipitation.RAIN
            || !biome.warmEnoughToRain(playerOn, level.getSeaLevel())) return;
        RandomSource random = level.getRandom();
        int attempts = random.nextInt(waterDensity) + waterDensity / 2;
        int radius = waterRadius;
        int px = minecraft.player.getBlockX();
        int py = minecraft.player.getBlockY();
        int pz = minecraft.player.getBlockZ();
        for (int i = 0; i <= attempts; i++) {
            int x = random.nextInt(radius) - radius / 2;
            int z = random.nextInt(radius) - radius / 2;
            BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, new BlockPos(px + x, py, pz + z));
            BlockPos below = top.below();
            if (!level.getBlockState(below).is(Blocks.WATER) || !level.getBlockState(top).isAir()) continue;
            if (level.getFluidState(below).getAmount() != 8) continue;
            VBVVisualityParticles.waterCircle(level, top.getX() + random.nextDouble(), top.getY() + 0.05,
                top.getZ() + random.nextDouble(), waterColored);
        }
    }

    private static void entities(Minecraft minecraft, ClientLevel level) {
        RandomSource random = level.getRandom();
        boolean firstPersonSelf = mcFirstPerson(minecraft);
        for (Entity entity : level.entitiesForRendering()) {
            if (!(entity instanceof LivingEntity living) || !living.isAlive()) continue;
            if (chargeEnabled && living instanceof Creeper creeper && creeper.isPowered() && random.nextInt(20) == 0) {
                double x = random.nextFloat() * 2.0F - 1.0F;
                double y = random.nextFloat();
                double z = random.nextFloat() * 2.0F - 1.0F;
                VBVVisualityParticles.charge(level, living.getX() + x, living.getY() + y + 1.0, living.getZ() + z);
            }
            if (shinyArmorEnabled && (living != minecraft.player || !firstPersonSelf)) {
                shinyArmor(level, living, random);
            }
        }
    }

    private static boolean mcFirstPerson(Minecraft minecraft) {
        try {
            return minecraft.options.getCameraType().isFirstPerson();
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static void shinyArmor(ClientLevel level, LivingEntity living, RandomSource random) {
        if (living instanceof Zombie zombie && zombie.isBaby()) return;
        List<Float> heights = new ArrayList<>(4);
        if (isShinyArmor(living.getItemBySlot(EquipmentSlot.FEET))) heights.add(0.25F);
        if (isShinyArmor(living.getItemBySlot(EquipmentSlot.LEGS))) heights.add(0.65F);
        if (isShinyArmor(living.getItemBySlot(EquipmentSlot.CHEST))) heights.add(1.1F);
        if (isShinyArmor(living.getItemBySlot(EquipmentSlot.HEAD))) {
            heights.add(living.isShiftKeyDown() ? 1.65F : 1.85F);
        }
        if (heights.isEmpty()) return;
        int bound = 20 - heights.size() * 2;
        if (bound <= 0 || random.nextInt(bound) != 0) return;
        float height = heights.get(random.nextInt(heights.size()));
        double dx = random.nextFloat() - 0.5;
        double dy = (random.nextFloat() * 2.0F - 1.0F) / 5.0;
        double dz = random.nextFloat() - 0.5;
        VBVVisualityParticles.sparkle(level, living.getX() + dx, living.getY() + dy + height, living.getZ() + dz);
    }

    private static boolean isShinyArmor(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        Item item = stack.getItem();
        return item == net.minecraft.world.item.Items.GOLDEN_HELMET || item == net.minecraft.world.item.Items.GOLDEN_CHESTPLATE
            || item == net.minecraft.world.item.Items.GOLDEN_LEGGINGS || item == net.minecraft.world.item.Items.GOLDEN_BOOTS
            || item == net.minecraft.world.item.Items.DIAMOND_HELMET || item == net.minecraft.world.item.Items.DIAMOND_CHESTPLATE
            || item == net.minecraft.world.item.Items.DIAMOND_LEGGINGS || item == net.minecraft.world.item.Items.DIAMOND_BOOTS;
    }

    private static void blocks(ClientLevel level, BlockPos around) {
        RandomSource random = level.getRandom();
        int sparks = 0;
        int souls = 0;
        for (int i = 0; i < MAX_BLOCK_CHECKS; i++) {
            BlockPos pos = around.offset(random.nextInt(13) - 6, random.nextInt(9) - 4, random.nextInt(13) - 6);
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) continue;
            if (soulEnabled && souls < 2 && state.is(BlockTags.WITHER_SUMMON_BASE_BLOCKS)
                && level.getBlockState(pos.above()).isAir() && random.nextFloat() < 0.08F) {
                VBVVisualityParticles.soul(level, pos.getX() + random.nextDouble(), pos.getY() + 1.1,
                    pos.getZ() + random.nextDouble());
                souls++;
            }
            if (sparkleEnabled && sparks < 4 && isShinyBlock(state) && random.nextFloat() < 0.25F) {
                Direction direction = Direction.from3DDataValue(random.nextInt(6));
                if (!level.getBlockState(pos.relative(direction)).isSolidRender()) {
                    double fx = direction.getAxis() == Direction.Axis.X ? 0.5 + 0.5625 * direction.getStepX() : random.nextDouble();
                    double fy = direction.getAxis() == Direction.Axis.Y ? 0.5 + 0.5625 * direction.getStepY() : random.nextDouble();
                    double fz = direction.getAxis() == Direction.Axis.Z ? 0.5 + 0.5625 * direction.getStepZ() : random.nextDouble();
                    VBVVisualityParticles.sparkle(level, pos.getX() + fx, pos.getY() + fy, pos.getZ() + fz);
                    sparks++;
                }
            }
        }
    }

    private static boolean isShinyBlock(BlockState state) {
        return state.is(Blocks.AMETHYST_CLUSTER)
            || state.is(Blocks.GOLD_ORE) || state.is(Blocks.DEEPSLATE_GOLD_ORE) || state.is(Blocks.NETHER_GOLD_ORE)
            || state.is(Blocks.DIAMOND_ORE) || state.is(Blocks.DEEPSLATE_DIAMOND_ORE)
            || state.is(Blocks.EMERALD_ORE) || state.is(Blocks.DEEPSLATE_EMERALD_ORE);
    }

    /** Replaces the landing squish particles of a slime with the mod's blobs. True when it did. */
    public static boolean slimeLanding(Entity entity, double x, double y, double z) {
        if (!enabled || !slimeEnabled || entity == null || !(entity.level() instanceof ClientLevel level)) return false;
        if (!entity.getType().equals(EntityTypes.SLIME) || !(entity instanceof AbstractCubeMob cube)) return false;
        int size = cube.getSize();
        if (size <= 1) VBVVisualityParticles.slime(level, x, y, z, slimeColor, 1.0F, "small");
        else if (size == 2) VBVVisualityParticles.slime(level, x, y, z, slimeColor, 1.0F, "medium");
        else VBVVisualityParticles.slime(level, x, y, z, slimeColor, 2.0F, "big");
        return true;
    }

    /** Whether sprinting over a wither base block should send up a soul instead of the block dust. */
    public static boolean sprintSoul(Level level, BlockState state, BlockPos pos, double x, double y, double z) {
        if (!enabled || !soulEnabled || !(level instanceof ClientLevel client) || state == null || pos == null) return false;
        if (!state.is(BlockTags.WITHER_SUMMON_BASE_BLOCKS)) return false;
        if (client.getRandom().nextInt(5) != 0) return false;
        VBVVisualityParticles.soul(client, x, y, z);
        return true;
    }

    /** Spawns the mod's hit particles when an entity takes a hit on the client. Called from LivingEntity.handleDamageEvent. */
    public static void onHurt(LivingEntity entity, DamageSource source) {
        if (!enabled || !hitEnabled || entity == null || !entity.isAlive()) return;
        if (!(entity.level() instanceof ClientLevel level)) return;
        long now = level.getGameTime();
        Long last = HURT_COOLDOWN.get(entity.getId());
        if (last != null && now - last < 10L) return;
        EntityType<?> type = entity.getType();
        String sprite = null;
        if (type.equals(EntityTypes.SKELETON) || type.equals(EntityTypes.SKELETON_HORSE) || type.equals(EntityTypes.STRAY)) {
            sprite = "bone";
        } else if (type.equals(EntityTypes.WITHER_SKELETON)) {
            sprite = "wither_bone";
        } else if (type.equals(EntityTypes.CHICKEN)) {
            sprite = "feather";
            if (entity instanceof Chicken chicken) {
                try {
                    var key = chicken.getVariant().unwrapKey().orElse(null);
                    if (ChickenVariants.COLD.equals(key)) sprite = "cold_feather";
                    else if (ChickenVariants.WARM.equals(key)) sprite = "warm_feather";
                } catch (Throwable ignored) {
                }
            }
        } else if (type.equals(EntityTypes.VILLAGER) || type.equals(EntityTypes.ZOMBIE_VILLAGER)) {
            sprite = "emerald";
        }
        if (sprite == null) return;
        HURT_COOLDOWN.put(entity.getId(), now);

        RandomSource random = entity.getRandom();
        int count = random.nextInt(3);
        Entity attackerEntity = source == null ? null : source.getEntity();
        if (attackerEntity instanceof LivingEntity attacker) {
            ItemStack stack = attacker.getMainHandItem();
            if (!stack.isEmpty() && stack.getComponents().has(DataComponents.ATTRIBUTE_MODIFIERS)) {
                ItemAttributeModifiers data = stack.getComponents().get(DataComponents.ATTRIBUTE_MODIFIERS);
                if (data != null) {
                    for (ItemAttributeModifiers.Entry entry : data.modifiers()) {
                        if (entry.attribute().equals(Attributes.ATTACK_DAMAGE)) {
                            count = (int) (entry.modifier().amount() * 0.5F);
                        }
                    }
                }
            }
        }
        float height = entity.getBbHeight();
        if (height * 100.0F < 100.0F) height = 1.0F;
        else height += 0.5F;
        int top = Math.min(count, 10);
        for (int i = 0; i <= top; i++) {
            double randomHeight = random.nextInt((int) height * 10 + 1) / 10.0;
            double dx = (random.nextDouble() * 2.0 - 1.0) * 0.15;
            double dz = (random.nextDouble() * 2.0 - 1.0) * 0.15;
            if (sprite.endsWith("feather")) {
                VBVVisualityParticles.feather(level, entity.getX() + dx, entity.getY() + 0.2 + randomHeight, entity.getZ() + dz, sprite);
            } else {
                VBVVisualityParticles.falling(level, entity.getX() + dx, entity.getY() + 0.2 + randomHeight, entity.getZ() + dz, sprite);
            }
        }
    }
}

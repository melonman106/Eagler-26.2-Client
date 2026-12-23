package com.melonman106.vbvclient.mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * An item declared with a {@code tool} object in a mod's {@code items.json}. It mines the blocks the mod named at the
 * mod's speed, harvests only what its tier allows (the vanilla {@code needs_*_tool} tags), and wears out as it breaks
 * blocks, exactly like the game's own pickaxes and axes.
 */
public final class ModToolItem extends Item {
    private final ModTools.Def tool;

    public ModToolItem(final Item.Properties properties, final ModTools.Def tool) {
        super(properties);
        this.tool = tool;
    }

    @Override
    public float getDestroySpeed(final ItemStack stack, final BlockState state) {
        return correct(state) ? tool.speed() : 1.0F;
    }

    @Override
    public boolean isCorrectToolForDrops(final ItemStack stack, final BlockState state) {
        return correct(state) && harvestable(state);
    }

    @Override
    public boolean mineBlock(final ItemStack stack, final Level level, final BlockState state, final BlockPos pos,
                             final LivingEntity owner) {
        if (!level.isClientSide() && state.getDestroySpeed(level, pos) != 0.0F && tool.damagePerBlock() > 0) {
            stack.hurtAndBreak(tool.damagePerBlock(), owner, EquipmentSlot.MAINHAND);
        }
        return true;
    }

    /** True when the block is one of the tool's {@code correct_for} ids or tags. */
    private boolean correct(final BlockState state) {
        for (String entry : tool.correctFor()) {
            try {
                if (entry.startsWith("#")) {
                    if (state.is(TagKey.create(net.minecraft.core.registries.Registries.BLOCK, Identifier.parse(entry.substring(1))))) {
                        return true;
                    }
                } else {
                    Block block = BuiltInRegistries.BLOCK.getValue(Identifier.parse(entry));
                    if (block != null && state.is(block)) return true;
                }
            } catch (RuntimeException ignored) {
                // a validated entry cannot fail, and one that does must not break mining
            }
        }
        return false;
    }

    /** Respects the vanilla "this block needs a better tool" tags, so a wood pickaxe cannot harvest diamond ore. */
    private boolean harvestable(final BlockState state) {
        int level = tool.harvestLevel();
        if (state.is(BlockTags.NEEDS_DIAMOND_TOOL)) return level >= 3;
        if (state.is(BlockTags.NEEDS_IRON_TOOL)) return level >= 2;
        if (state.is(BlockTags.NEEDS_STONE_TOOL)) return level >= 1;
        return true;
    }
}

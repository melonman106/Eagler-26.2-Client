package com.melonman106.vbv.serverside;

import com.melonman106.vbv.serverside.protocol.DungeonLedger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Protects dungeon blocks. Players cannot break room blocks; they can place their own blocks and break only the
 * blocks they placed. A placed block is remembered per player in the saved ledger. Placement is detected by taking a
 * small block snapshot when a player uses a BlockItem in the dungeon and recording the blocks that changed at the end
 * of the tick.
 */
final class DungeonProtection {
    private record PendingPlacement(UUID owner, ServerLevel level, Map<BlockPos, BlockState> before) {}

    private static final List<PendingPlacement> PENDING = new ArrayList<>();
    private static final Map<UUID, Long> LAST_DENIED = new HashMap<>();
    /** Room for a door or bed plus a little headroom, so a placement never runs past the owned-block cap. */
    private static final int PLACEMENT_HEADROOM = 4;

    private DungeonProtection() {}

    static void register() {
        PlayerBlockBreakEvents.BEFORE.register(DungeonProtection::beforeBreak);
        PlayerBlockBreakEvents.AFTER.register(DungeonProtection::afterBreak);
        UseBlockCallback.EVENT.register(DungeonProtection::useBlock);
        UseItemCallback.EVENT.register(DungeonProtection::useItem);
        ServerTickEvents.END_SERVER_TICK.register(DungeonProtection::tick);
    }

    static void clear() {
        PENDING.clear();
        LAST_DENIED.clear();
    }

    private static boolean beforeBreak(Level level, Player player, BlockPos pos, BlockState state, BlockEntity blockEntity) {
        if (!(level instanceof ServerLevel serverLevel) || !serverLevel.dimension().equals(VBVDungeons.DUNGEON_LEVEL)) {
            return true;
        }
        if (!(player instanceof ServerPlayer serverPlayer)) return true;
        DungeonLedger ledger = VBVDungeons.state(serverLevel.getServer()).ledger();
        if (ledger.isPlacedBlock(serverPlayer.getUUID(), pos.getX(), pos.getY(), pos.getZ())) return true;
        long now = serverLevel.getServer().getTickCount();
        Long last = LAST_DENIED.get(serverPlayer.getUUID());
        if (last == null || now - last >= 20L) {
            LAST_DENIED.put(serverPlayer.getUUID(), now);
            overlay(serverPlayer, "You can only break blocks you placed in the dungeon.", ChatFormatting.RED);
        }
        return false;
    }

    private static void afterBreak(Level level, Player player, BlockPos pos, BlockState state, BlockEntity blockEntity) {
        if (!(level instanceof ServerLevel serverLevel) || !serverLevel.dimension().equals(VBVDungeons.DUNGEON_LEVEL)) {
            return;
        }
        if (!(player instanceof ServerPlayer serverPlayer)) return;
        DungeonState dungeonState = VBVDungeons.state(serverLevel.getServer());
        if (dungeonState.ledger().removePlacedBlock(serverPlayer.getUUID(), pos.getX(), pos.getY(), pos.getZ())) {
            dungeonState.setDirty();
        }
    }

    private static InteractionResult useBlock(Player player, Level level, InteractionHand hand, BlockHitResult hit) {
        if (!(player instanceof ServerPlayer serverPlayer) || !(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.PASS;
        }
        if (!serverLevel.dimension().equals(VBVDungeons.DUNGEON_LEVEL)) return InteractionResult.PASS;
        ItemStack stack = player.getItemInHand(hand);
        // Keep the room indestructible: no explosions, fire, fluid buckets, pistons, wither building or falling blocks.
        if (stack.getItem() == Items.TNT || stack.getItem() == Items.RESPAWN_ANCHOR || stack.getItem() == Items.END_CRYSTAL
            || stack.getItem() == Items.FLINT_AND_STEEL || stack.getItem() == Items.FIRE_CHARGE
            || stack.getItem() == Items.BUCKET || stack.getItem() == Items.WATER_BUCKET || stack.getItem() == Items.LAVA_BUCKET
            || stack.getItem() == Items.PISTON || stack.getItem() == Items.STICKY_PISTON || stack.getItem() == Items.TNT_MINECART
            || stack.getItem() == Items.SOUL_SAND || stack.getItem() == Items.WITHER_SKELETON_SKULL) {
            overlay(serverPlayer, "That item is not allowed in the dungeon.", ChatFormatting.RED);
            return InteractionResult.FAIL;
        }
        if (stack.getItem() instanceof BlockItem blockItem && blockItem.getBlock() instanceof FallingBlock) {
            overlay(serverPlayer, "Falling blocks cannot be placed in the dungeon.", ChatFormatting.RED);
            return InteractionResult.FAIL;
        }
        if (!(stack.getItem() instanceof BlockItem)) return InteractionResult.PASS;

        DungeonLedger ledger = VBVDungeons.state(serverLevel.getServer()).ledger();
        UUID owner = serverPlayer.getUUID();
        if (ledger.placedBlockCount(owner) + PLACEMENT_HEADROOM > DungeonLedger.MAX_PLACED_BLOCKS) {
            overlay(serverPlayer, "You have too many placed blocks. Break some of your blocks first.", ChatFormatting.RED);
            return InteractionResult.FAIL;
        }

        BlockPos clicked = hit.getBlockPos();
        BlockPos target = clicked.relative(hit.getDirection());
        int minX = Math.min(clicked.getX(), target.getX()) - 1;
        int minY = Math.min(clicked.getY(), target.getY()) - 1;
        int minZ = Math.min(clicked.getZ(), target.getZ()) - 1;
        int maxX = Math.max(clicked.getX(), target.getX()) + 1;
        int maxY = Math.max(clicked.getY(), target.getY()) + 1;
        int maxZ = Math.max(clicked.getZ(), target.getZ()) + 1;
        Map<BlockPos, BlockState> before = new HashMap<>();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    before.put(pos, serverLevel.getBlockState(pos));
                }
            }
        }
        PENDING.add(new PendingPlacement(owner, serverLevel, before));
        return InteractionResult.PASS;
    }

    private static InteractionResult useItem(Player player, Level level, InteractionHand hand) {
        if (!(player instanceof ServerPlayer serverPlayer) || !(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.PASS;
        }
        if (!serverLevel.dimension().equals(VBVDungeons.DUNGEON_LEVEL)) return InteractionResult.PASS;
        if (player.getItemInHand(hand).getItem() == Items.FIRE_CHARGE) {
            overlay(serverPlayer, "Explosives and fire cannot be used in the dungeon.", ChatFormatting.RED);
            return InteractionResult.FAIL;
        }
        return InteractionResult.PASS;
    }

    private static void tick(MinecraftServer server) {
        if (PENDING.isEmpty()) return;
        List<PendingPlacement> pending = new ArrayList<>(PENDING);
        PENDING.clear();
        for (PendingPlacement placement : pending) {
            DungeonState state = VBVDungeons.state(server);
            boolean changed = false;
            for (Map.Entry<BlockPos, BlockState> entry : placement.before().entrySet()) {
                BlockPos pos = entry.getKey();
                BlockState now = placement.level().getBlockState(pos);
                if (now.equals(entry.getValue()) || now.isAir()) continue;
                if (state.ledger().addPlacedBlock(placement.owner(), pos.getX(), pos.getY(), pos.getZ())) {
                    changed = true;
                }
            }
            if (changed) state.setDirty();
        }
    }

    private static void overlay(ServerPlayer player, String text, ChatFormatting color) {
        player.sendOverlayMessage(Component.literal(text).withStyle(color));
    }
}

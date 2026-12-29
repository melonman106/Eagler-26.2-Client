package com.melonman106.vbv.serverside;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.gamerules.GameRules;

/**
 * Per-player keep-inventory for dungeon deaths. The game's keepInventory rule is server-wide, so changing it would
 * also affect players outside the dungeon. Instead, this copies the player's items and experience when a dungeon
 * death starts and puts them back on the respawned player. Players outside the dungeon keep the normal death rules.
 */
final class DungeonInventory {
    private record Saved(List<ItemStack> items, int selected, int level, int totalXp, float progress, int score) {}

    private static final Map<UUID, Saved> SAVED = new HashMap<>();

    private DungeonInventory() {}

    /** Called before a player dies. Saves a copy of items and experience when the death is inside the dungeon. */
    static void capture(ServerPlayer player) {
        if (!player.level().dimension().equals(VBVDungeons.DUNGEON_LEVEL)) return;
        if (player.level().getGameRules().get(GameRules.KEEP_INVENTORY)) return;
        UUID id = player.getUUID();
        if (SAVED.containsKey(id)) return;

        Inventory inventory = player.getInventory();
        int size = inventory.getContainerSize();
        List<ItemStack> items = new ArrayList<>(size);
        for (int slot = 0; slot < size; slot++) items.add(inventory.getItem(slot).copy());
        SAVED.put(id, new Saved(items, inventory.getSelectedSlot(), player.experienceLevel,
            player.totalExperience, player.experienceProgress, player.getScore()));
    }

    /** Called after the player respawns. Puts the saved items and experience back and tells the client. */
    static void restore(ServerPlayer oldPlayer, ServerPlayer newPlayer, boolean alive) {
        Saved saved = SAVED.remove(oldPlayer.getUUID());
        if (saved == null) return;

        Inventory inventory = newPlayer.getInventory();
        inventory.clearContent();
        int slots = Math.min(saved.items().size(), inventory.getContainerSize());
        for (int slot = 0; slot < slots; slot++) inventory.setItem(slot, saved.items().get(slot).copy());
        inventory.setSelectedSlot(Math.max(0, Math.min(saved.selected(), Inventory.getSelectionSize() - 1)));
        newPlayer.experienceLevel = saved.level();
        newPlayer.totalExperience = saved.totalXp();
        newPlayer.experienceProgress = saved.progress();
        newPlayer.setScore(saved.score());
        inventory.setChanged();
        newPlayer.inventoryMenu.broadcastChanges();
        newPlayer.sendSystemMessage(Component.literal("Keep inventory kept your items after your dungeon death.")
            .withStyle(ChatFormatting.GREEN));
    }

    /** Drops a saved copy if the player is alive again without a respawn event (for example after a plugin revive). */
    static void tick(MinecraftServer server) {
        if (SAVED.isEmpty()) return;
        Iterator<Map.Entry<UUID, Saved>> iterator = SAVED.entrySet().iterator();
        while (iterator.hasNext()) {
            ServerPlayer player = server.getPlayerList().getPlayer(iterator.next().getKey());
            if (player != null && player.isAlive()) iterator.remove();
        }
    }

    static void clearAll() {
        SAVED.clear();
    }
}

package com.melonman106.vbv.serverside;

import com.melonman106.vbv.serverside.protocol.DungeonDifficulty;
import com.melonman106.vbv.serverside.protocol.DungeonLedger;
import com.melonman106.vbv.serverside.protocol.DungeonTitles;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

/**
 * A chest-style difficulty picker opened by {@code /dungeon}. Clicking a difficulty closes the menu and starts that
 * dungeon run on the next server tick. Display only: no item can be moved out of the menu.
 */
final class DungeonDifficultyMenu extends ChestMenu {
    private static final int ROWS = 3;
    private static final int SIZE = ROWS * 9;
    private static final int INFO_SLOT = 4;
    private static final int CLOSE_SLOT = 22;
    private static final int[] MODE_SLOTS = {10, 12, 14, 16};
    private static final DungeonDifficulty[] MODES = {
        DungeonDifficulty.COAL_CAVERNS, DungeonDifficulty.END_CITADEL,
        DungeonDifficulty.HARD_DUNGEON, DungeonDifficulty.BOSS_RUSH
    };
    private static final Map<UUID, DungeonDifficulty> PENDING_START = new LinkedHashMap<>();

    private final SimpleContainer menu;

    DungeonDifficultyMenu(int containerId, Inventory inventory) {
        super(MenuType.GENERIC_9x3, containerId, inventory, new SimpleContainer(SIZE), ROWS);
        this.menu = (SimpleContainer) getContainer();
        if (inventory.player instanceof ServerPlayer serverPlayer) fill(serverPlayer);
    }

    @Override
    public void clicked(int slotId, int button, ContainerInput input, Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) return;
        if (slotId < 0 || slotId >= SIZE) return;
        if (input != ContainerInput.PICKUP && input != ContainerInput.QUICK_MOVE) return;
        if (slotId == CLOSE_SLOT) {
            serverPlayer.closeContainer();
            return;
        }
        for (int i = 0; i < MODE_SLOTS.length; i++) {
            if (slotId == MODE_SLOTS[i]) {
                PENDING_START.put(serverPlayer.getUUID(), MODES[i]);
                serverPlayer.closeContainer();
                return;
            }
        }
    }

    /** Starts runs chosen from the menu after the menu click has finished. */
    static void tick(MinecraftServer server) {
        if (PENDING_START.isEmpty()) return;
        Map<UUID, DungeonDifficulty> pending = new LinkedHashMap<>(PENDING_START);
        PENDING_START.clear();
        for (Map.Entry<UUID, DungeonDifficulty> entry : pending.entrySet()) {
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            if (player == null || !player.isAlive()) continue;
            VBVDungeons.startRequested(player, entry.getValue());
        }
    }

    static void clear() {
        PENDING_START.clear();
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    private void fill(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        DungeonLedger ledger = VBVDungeons.state(server).ledger();
        UUID id = player.getUUID();
        int mask = ledger.clearedMask(id);

        ItemStack filler = named(new ItemStack(Items.STAINED_GLASS_PANE.black()), Component.literal(" "));
        for (int slot = 0; slot < SIZE; slot++) menu.setItem(slot, filler.copy());

        for (int i = 0; i < MODES.length; i++) {
            menu.setItem(MODE_SLOTS[i], modeItem(MODES[i], mask));
        }
        menu.setItem(INFO_SLOT, infoItem(ledger, id));
        menu.setItem(CLOSE_SLOT, closeItem());
    }

    private static ItemStack modeItem(DungeonDifficulty mode, int mask) {
        ItemStack stack = named(new ItemStack(icon(mode)),
            Component.literal(mode.displayName()).withStyle(colorOf(mode)));
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal(mode.difficultyLabel()).withStyle(mode.hard() ? ChatFormatting.RED : ChatFormatting.GREEN));
        lines.addAll(wrap(mode.description(), ChatFormatting.GRAY));
        lines.add(Component.literal("Rooms: " + roomCount(mode) + ", hallways: " + hallwayCount(mode)).withStyle(ChatFormatting.DARK_GRAY));
        lines.add(Component.literal("Clear reward: " + mode.tokenReward() + " tokens").withStyle(ChatFormatting.GOLD));
        boolean cleared = (mask & mode.bit()) != 0;
        lines.add(Component.literal(cleared ? "Cleared before: yes (repeatable)" : "Cleared before: no")
            .withStyle(cleared ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
        if (!cleared) {
            DungeonTitles.TitleSpec unlocked = DungeonTitles.titleFor(mask | mode.bit());
            lines.add(Component.literal("First clear unlocks: " + unlocked.name()).withStyle(ChatFormatting.LIGHT_PURPLE));
        }
        lines.add(Component.literal("Click to start").withStyle(ChatFormatting.YELLOW));
        return lore(stack, lines);
    }

    private static ItemStack infoItem(DungeonLedger ledger, UUID id) {
        ItemStack stack = named(new ItemStack(Items.BOOK), Component.literal("Pick a difficulty").withStyle(ChatFormatting.GOLD));
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal("Tokens: " + ledger.tokens(id)).withStyle(ChatFormatting.GOLD));
        lines.add(Component.literal("Total clears: " + ledger.clears(id)).withStyle(ChatFormatting.GRAY));
        lines.add(Component.literal("Hard Dungeon and Boss Rush use the Abyss theme and 10x stats.").withStyle(ChatFormatting.DARK_PURPLE));
        lines.add(Component.literal("Each run is one connected dungeon of rooms and hallways.").withStyle(ChatFormatting.GRAY));
        lines.add(Component.literal("Click a difficulty to enter. No shop is inside the dungeon.").withStyle(ChatFormatting.GRAY));
        return lore(stack, lines);
    }

    private static ItemStack closeItem() {
        ItemStack stack = named(new ItemStack(Items.BARRIER), Component.literal("Close").withStyle(ChatFormatting.WHITE));
        return lore(stack, List.of(Component.literal("Click to close.").withStyle(ChatFormatting.GRAY)));
    }

    private static List<Component> wrap(String text, ChatFormatting color) {
        List<Component> out = new ArrayList<>();
        String[] words = text.split(" ");
        StringBuilder line = new StringBuilder();
        for (String word : words) {
            if (line.length() + word.length() + 1 > 34 && line.length() > 0) {
                out.add(Component.literal(line.toString()).withStyle(color));
                line.setLength(0);
            }
            if (line.length() > 0) line.append(' ');
            line.append(word);
        }
        if (line.length() > 0) out.add(Component.literal(line.toString()).withStyle(color));
        return out;
    }

    private static int roomCount(DungeonDifficulty mode) {
        return com.melonman106.vbv.serverside.protocol.DungeonLayout.plan(mode).rooms().size();
    }

    private static int hallwayCount(DungeonDifficulty mode) {
        return com.melonman106.vbv.serverside.protocol.DungeonLayout.plan(mode).hallways().size();
    }

    private static Item icon(DungeonDifficulty mode) {
        return switch (mode) {
            case COAL_CAVERNS -> Items.COAL;
            case END_CITADEL -> Items.ENDER_EYE;
            case HARD_DUNGEON -> Items.WITHER_SKELETON_SKULL;
            case BOSS_RUSH -> Items.NETHER_STAR;
        };
    }

    private static ChatFormatting colorOf(DungeonDifficulty mode) {
        return switch (mode) {
            case COAL_CAVERNS -> ChatFormatting.GRAY;
            case END_CITADEL -> ChatFormatting.LIGHT_PURPLE;
            case HARD_DUNGEON -> ChatFormatting.DARK_PURPLE;
            case BOSS_RUSH -> ChatFormatting.RED;
        };
    }

    private static ItemStack named(ItemStack stack, Component name) {
        stack.set(DataComponents.CUSTOM_NAME, name);
        return stack;
    }

    private static ItemStack lore(ItemStack stack, List<Component> lines) {
        stack.set(DataComponents.LORE, new ItemLore(lines));
        return stack;
    }
}

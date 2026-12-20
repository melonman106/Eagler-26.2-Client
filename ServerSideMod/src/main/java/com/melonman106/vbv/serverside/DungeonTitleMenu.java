package com.melonman106.vbv.serverside;

import com.melonman106.vbv.serverside.protocol.DungeonDifficulty;
import com.melonman106.vbv.serverside.protocol.DungeonLedger;
import com.melonman106.vbv.serverside.protocol.DungeonTitles;
import java.util.ArrayList;
import java.util.List;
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
 * A chest-style menu for choosing the dungeon chat title. Titles unlock by clearing difficulties. It uses a plain
 * vanilla container, so no client mod is needed. Title items are display-only.
 */
final class DungeonTitleMenu extends ChestMenu {
    private static final int ROWS = 3;
    private static final int SIZE = ROWS * 9;
    private static final int AUTO_SLOT = 7;
    private static final int NO_TITLE_SLOT = 8;
    private static final int INFO_SLOT = 13;

    private final SimpleContainer menu;

    DungeonTitleMenu(int containerId, Inventory inventory) {
        super(MenuType.GENERIC_9x3, containerId, inventory, new SimpleContainer(SIZE), ROWS);
        this.menu = (SimpleContainer) getContainer();
        if (inventory.player instanceof ServerPlayer serverPlayer) fill(serverPlayer);
    }

    @Override
    public void clicked(int slotId, int button, ContainerInput input, Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) return;
        if (slotId < 0 || slotId >= SIZE) return;
        if (input != ContainerInput.PICKUP && input != ContainerInput.QUICK_MOVE) return;
        if (slotId == AUTO_SLOT) {
            choose(serverPlayer, "");
            return;
        }
        if (slotId == NO_TITLE_SLOT) {
            choose(serverPlayer, DungeonTitles.NO_TITLE);
            return;
        }
        List<DungeonTitles.TitleSpec> titles = DungeonTitles.titles();
        if (slotId < titles.size()) {
            DungeonTitles.TitleSpec spec = titles.get(slotId);
            int mask = clearedMaskOf(serverPlayer);
            if (!spec.unlockedBy(mask)) {
                hint(serverPlayer, "Locked: " + spec.requirement() + " to unlock " + spec.name() + ".", ChatFormatting.RED);
                return;
            }
            choose(serverPlayer, spec.id());
        }
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    private void choose(ServerPlayer player, String choice) {
        if (!VBVDungeons.chooseTitle(player, choice)) {
            hint(player, "That title is not unlocked yet.", ChatFormatting.RED);
            return;
        }
        fill(player);
        if (choice.isEmpty()) {
            message(player, "Dungeon titles set to automatic.", ChatFormatting.GREEN);
        } else if (DungeonTitles.NO_TITLE.equals(choice)) {
            message(player, "Dungeon title hidden.", ChatFormatting.GRAY);
        } else {
            DungeonTitles.TitleSpec spec = DungeonTitles.byId(choice);
            message(player, "Dungeon title set to " + (spec != null ? spec.name() : choice) + ".", ChatFormatting.GREEN);
        }
        if (!VBVDungeons.titlesActive()) {
            message(player, "LuckPerms is not installed, so the title will show once LuckPerms is added.", ChatFormatting.YELLOW);
        }
    }

    private void fill(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        DungeonLedger ledger = VBVDungeons.state(server).ledger();
        UUID id = player.getUUID();
        int mask = ledger.clearedMask(id);
        String choice = ledger.titleChoice(id);
        DungeonTitles.TitleSpec active = DungeonTitles.resolve(mask, choice);

        ItemStack filler = named(new ItemStack(Items.STAINED_GLASS_PANE.black()), Component.literal(" "));
        for (int slot = 0; slot < SIZE; slot++) menu.setItem(slot, filler.copy());

        List<DungeonTitles.TitleSpec> titles = DungeonTitles.titles();
        for (int slot = 0; slot < titles.size() && slot < SIZE; slot++) {
            DungeonTitles.TitleSpec spec = titles.get(slot);
            boolean selected = choice.equals(spec.id());
            boolean current = choice.isEmpty() && active != null && active.id().equals(spec.id());
            menu.setItem(slot, titleItem(spec, mask, selected, current));
        }
        menu.setItem(AUTO_SLOT, autoItem(choice.isEmpty(), active));
        menu.setItem(NO_TITLE_SLOT, noTitleItem(DungeonTitles.NO_TITLE.equals(choice)));
        menu.setItem(INFO_SLOT, infoItem(mask, ledger.clears(id)));
    }

    private static ItemStack titleItem(DungeonTitles.TitleSpec spec, int mask, boolean selected, boolean current) {
        if (!spec.unlockedBy(mask)) {
            ItemStack locked = named(new ItemStack(Items.STAINED_GLASS_PANE.gray()),
                Component.literal(spec.name()).withStyle(ChatFormatting.DARK_GRAY));
            return lore(locked, List.of(
                Component.literal(spec.requirement()).withStyle(ChatFormatting.GRAY),
                Component.literal("Locked - " + spec.requirement()).withStyle(ChatFormatting.RED)));
        }
        ItemStack stack = named(new ItemStack(icon(spec.id())),
            Component.literal(spec.name()).withStyle(colorOf(spec.colorCode())));
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal(spec.requirement()).withStyle(ChatFormatting.GRAY));
        if (selected) {
            lines.add(Component.literal("Selected").withStyle(ChatFormatting.GREEN));
            stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        } else if (current) {
            lines.add(Component.literal("Current title (automatic)").withStyle(ChatFormatting.GREEN));
        } else {
            lines.add(Component.literal("Click to use this title").withStyle(ChatFormatting.YELLOW));
        }
        return lore(stack, lines);
    }

    private static ItemStack autoItem(boolean selected, DungeonTitles.TitleSpec active) {
        ItemStack stack = named(new ItemStack(Items.NETHER_STAR), Component.literal("Automatic").withStyle(ChatFormatting.AQUA));
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal("Use your highest unlocked title").withStyle(ChatFormatting.GRAY));
        if (selected) {
            lines.add(Component.literal("Selected").withStyle(ChatFormatting.GREEN));
            stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        } else {
            if (active != null) {
                lines.add(Component.literal("Current title: ").withStyle(ChatFormatting.GRAY)
                    .append(Component.literal(active.name()).withStyle(colorOf(active.colorCode()))));
            }
            lines.add(Component.literal("Click to use automatic titles").withStyle(ChatFormatting.YELLOW));
        }
        return lore(stack, lines);
    }

    private static ItemStack noTitleItem(boolean selected) {
        ItemStack stack = named(new ItemStack(Items.BARRIER), Component.literal("No title").withStyle(ChatFormatting.WHITE));
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal("Hide your dungeon title").withStyle(ChatFormatting.GRAY));
        if (selected) {
            lines.add(Component.literal("Selected").withStyle(ChatFormatting.GREEN));
            stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        } else {
            lines.add(Component.literal("Click to hide your title").withStyle(ChatFormatting.YELLOW));
        }
        return lore(stack, lines);
    }

    private static ItemStack infoItem(int mask, int clears) {
        ItemStack stack = named(new ItemStack(Items.BOOK), Component.literal("Dungeon Titles").withStyle(ChatFormatting.GOLD));
        List<Component> lines = new ArrayList<>();
        int count = 0;
        for (DungeonDifficulty mode : DungeonDifficulty.all()) if ((mask & mode.bit()) != 0) count++;
        lines.add(Component.literal("Difficulties cleared: " + count + "/" + DungeonDifficulty.all().size()).withStyle(ChatFormatting.GRAY));
        lines.add(Component.literal("Total clears: " + clears).withStyle(ChatFormatting.GRAY));
        lines.add(Component.literal("Pick a title, Automatic, or No title.").withStyle(ChatFormatting.GRAY));
        if (VBVDungeons.titlesActive()) {
            lines.add(Component.literal("Click an unlocked title to use it.").withStyle(ChatFormatting.YELLOW));
        } else {
            lines.add(Component.literal("LuckPerms is not installed; choices are saved.").withStyle(ChatFormatting.YELLOW));
        }
        return lore(stack, lines);
    }

    private static ItemStack named(ItemStack stack, Component name) {
        stack.set(DataComponents.CUSTOM_NAME, name);
        return stack;
    }

    private static ItemStack lore(ItemStack stack, List<Component> lines) {
        stack.set(DataComponents.LORE, new ItemLore(lines));
        return stack;
    }

    private static Item icon(String titleId) {
        return switch (titleId) {
            case "delver" -> Items.COMPASS;
            case "coal_delver" -> Items.COAL;
            case "end_breaker" -> Items.ENDER_EYE;
            case "abyss_survivor" -> Items.SPYGLASS;
            case "rush_sovereign" -> Items.NETHER_STAR;
            case "true_demon" -> Items.WITHER_SKELETON_SKULL;
            default -> Items.PAPER;
        };
    }

    private static ChatFormatting colorOf(String code) {
        return switch (code) {
            case "&7" -> ChatFormatting.GRAY;
            case "&a" -> ChatFormatting.GREEN;
            case "&b" -> ChatFormatting.AQUA;
            case "&6" -> ChatFormatting.GOLD;
            case "&d" -> ChatFormatting.LIGHT_PURPLE;
            case "&5" -> ChatFormatting.DARK_PURPLE;
            default -> ChatFormatting.WHITE;
        };
    }

    private static int clearedMaskOf(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        return VBVDungeons.state(server).ledger().clearedMask(player.getUUID());
    }

    private static void message(ServerPlayer player, String text, ChatFormatting color) {
        player.sendSystemMessage(Component.literal(text).withStyle(color));
    }

    private static void hint(ServerPlayer player, String text, ChatFormatting color) {
        player.sendOverlayMessage(Component.literal(text).withStyle(color));
    }
}

package com.melonman106.vbv.serverside;

import com.melonman106.vbv.serverside.protocol.DungeonLedger;
import com.melonman106.vbv.serverside.protocol.DungeonShop;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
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
 * A chest-style token shop opened anywhere with {@code /dungeon shop}, for example at the server spawn. Every click
 * is handled here: clicking an offer buys the bundle with tokens and no shop item can be moved out of the menu.
 */
final class DungeonShopMenu extends ChestMenu {
    private static final int ROWS = 6;
    private static final int SIZE = ROWS * 9;
    private static final int INFO_SLOT = 4;
    private static final int CLOSE_SLOT = 8;
    private static final int OFFER_START = 9;
    private static final Set<UUID> PENDING_CLOSE = new HashSet<>();

    private final SimpleContainer menu;

    DungeonShopMenu(int containerId, Inventory inventory) {
        super(MenuType.GENERIC_9x6, containerId, inventory, new SimpleContainer(SIZE), ROWS);
        this.menu = (SimpleContainer) getContainer();
        if (inventory.player instanceof ServerPlayer serverPlayer) fill(serverPlayer);
    }

    @Override
    public void clicked(int slotId, int button, ContainerInput input, Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) return;
        if (slotId < 0 || slotId >= SIZE) return;
        if (input != ContainerInput.PICKUP && input != ContainerInput.QUICK_MOVE) return;
        if (slotId == CLOSE_SLOT) {
            PENDING_CLOSE.add(serverPlayer.getUUID());
            return;
        }
        if (slotId < OFFER_START || slotId >= OFFER_START + DungeonShop.MAX_OFFERS) return;
        buy(serverPlayer, slotId - OFFER_START);
    }

    /** Closes shop menus whose Close button was clicked. Runs at the end of the server tick. */
    static void tick(MinecraftServer server) {
        if (PENDING_CLOSE.isEmpty()) return;
        for (UUID id : new ArrayList<>(PENDING_CLOSE)) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != null && player.containerMenu instanceof DungeonShopMenu) player.closeContainer();
        }
        PENDING_CLOSE.clear();
    }

    static void clear() {
        PENDING_CLOSE.clear();
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    private void buy(ServerPlayer player, int index) {
        MinecraftServer server = player.level().getServer();
        DungeonState state = VBVDungeons.state(server);
        DungeonLedger ledger = state.ledger();
        UUID id = player.getUUID();
        if (!ledger.shopUnlocked(id)) {
            overlay(player, "Clear any dungeon difficulty to unlock the shop.", ChatFormatting.RED);
            return;
        }
        List<DungeonShop.Offer> stock = DungeonShop.stock(ledger.clears(id));
        if (index < 0 || index >= stock.size()) return;
        DungeonShop.Offer offer = stock.get(index);

        long tokens = ledger.tokens(id);
        if (tokens < offer.price()) {
            overlay(player, "Not enough tokens. You need " + (offer.price() - tokens) + " more.", ChatFormatting.RED);
            return;
        }
        Item item = itemOf(offer.itemId());
        if (item == null || item == Items.AIR) {
            message(player, "The shop could not find " + offer.itemId() + ".", ChatFormatting.RED);
            return;
        }
        if (!ledger.spendTokens(id, offer.price())) {
            overlay(player, "Not enough tokens.", ChatFormatting.RED);
            return;
        }
        state.setDirty();

        ItemStack bought = new ItemStack(item, offer.count());
        Inventory inventory = player.getInventory();
        inventory.add(bought);
        if (!bought.isEmpty()) player.drop(bought, false);
        inventory.setChanged();
        player.inventoryMenu.broadcastChanges();

        if (player.level() instanceof ServerLevel level) {
            level.playSound(null, player.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.7f, 1.0f);
        }
        fill(player);
        message(player, "Bought " + offer.count() + "x " + offer.name() + " for " + offer.price() + " tokens.", ChatFormatting.GOLD);
    }

    private void fill(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        DungeonLedger ledger = VBVDungeons.state(server).ledger();
        UUID id = player.getUUID();
        int clears = ledger.clears(id);
        long tokens = ledger.tokens(id);
        boolean unlocked = ledger.shopUnlocked(id);

        ItemStack filler = named(new ItemStack(Items.STAINED_GLASS_PANE.black()), Component.literal(" "));
        for (int slot = 0; slot < SIZE; slot++) menu.setItem(slot, filler.copy());

        menu.setItem(INFO_SLOT, infoItem(clears, tokens, unlocked));
        menu.setItem(CLOSE_SLOT, closeItem());
        if (!unlocked) return;

        List<DungeonShop.Offer> stock = DungeonShop.stock(clears);
        for (int i = 0; i < stock.size() && i < DungeonShop.MAX_OFFERS; i++) {
            menu.setItem(OFFER_START + i, offerItem(stock.get(i), tokens));
        }
    }

    private static ItemStack infoItem(int clears, long tokens, boolean unlocked) {
        ItemStack stack = named(new ItemStack(Items.EMERALD), Component.literal("Dungeon Shop").withStyle(ChatFormatting.GOLD));
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal("Tokens: " + tokens).withStyle(ChatFormatting.YELLOW));
        lines.add(Component.literal("Dungeon clears: " + clears).withStyle(ChatFormatting.GRAY));
        if (!unlocked) {
            lines.add(Component.literal("Locked: clear any dungeon to unlock the shop.").withStyle(ChatFormatting.RED));
        } else {
            lines.add(Component.literal("Stock improves with clears; prices drop every clear.").withStyle(ChatFormatting.GRAY));
            lines.add(Component.literal("10+ clears sell God Apples and other ultra items.").withStyle(ChatFormatting.LIGHT_PURPLE));
            lines.add(Component.literal("Click an offer to buy it.").withStyle(ChatFormatting.YELLOW));
        }
        return lore(stack, lines);
    }

    private static ItemStack closeItem() {
        ItemStack stack = named(new ItemStack(Items.BARRIER), Component.literal("Close").withStyle(ChatFormatting.WHITE));
        return lore(stack, List.of(Component.literal("Click to close the shop.").withStyle(ChatFormatting.GRAY)));
    }

    private static ItemStack offerItem(DungeonShop.Offer offer, long tokens) {
        Item item = itemOf(offer.itemId());
        ItemStack stack = named(new ItemStack(item == null ? Items.PAPER : item, Math.min(64, offer.count())),
            Component.literal(offer.name()).withStyle(ChatFormatting.GOLD));
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal("Buy " + offer.count() + "x for " + offer.price() + " tokens").withStyle(ChatFormatting.GRAY));
        if (offer.minClears() >= DungeonShop.ULTRA_CLEARS) {
            lines.add(Component.literal("Ultra shop item (" + DungeonShop.ULTRA_CLEARS + "+ clears)").withStyle(ChatFormatting.LIGHT_PURPLE));
        } else {
            lines.add(Component.literal("Unlocked at clear " + offer.minClears() + "+").withStyle(ChatFormatting.DARK_GRAY));
        }
        if (!offer.note().isEmpty()) lines.add(Component.literal(offer.note()).withStyle(ChatFormatting.GRAY));
        if (item == null) {
            lines.add(Component.literal("Unknown item: " + offer.itemId()).withStyle(ChatFormatting.RED));
        } else if (tokens >= offer.price()) {
            lines.add(Component.literal("Click to buy").withStyle(ChatFormatting.YELLOW));
        } else {
            lines.add(Component.literal("Not enough tokens (need " + (offer.price() - tokens) + " more)").withStyle(ChatFormatting.RED));
        }
        return lore(stack, lines);
    }

    private static Item itemOf(String itemId) {
        Identifier id = Identifier.tryParse(itemId);
        return id == null ? null : BuiltInRegistries.ITEM.getValue(id);
    }

    private static ItemStack named(ItemStack stack, Component name) {
        stack.set(DataComponents.CUSTOM_NAME, name);
        return stack;
    }

    private static ItemStack lore(ItemStack stack, List<Component> lines) {
        stack.set(DataComponents.LORE, new ItemLore(lines));
        return stack;
    }

    private static void message(ServerPlayer player, String text, ChatFormatting color) {
        player.sendSystemMessage(Component.literal(text).withStyle(color));
    }

    private static void overlay(ServerPlayer player, String text, ChatFormatting color) {
        player.sendOverlayMessage(Component.literal(text).withStyle(color));
    }
}

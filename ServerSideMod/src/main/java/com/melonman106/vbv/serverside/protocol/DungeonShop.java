package com.melonman106.vbv.serverside.protocol;

import java.util.ArrayList;
import java.util.List;

/**
 * The token shop offers, used at the server spawn through {@code /dungeon shop}. The shop is paid with tokens from
 * dungeon clears and improves with the number of clears: new stock unlocks every clear up to 10 clears, every clear
 * above an offer's first clear cuts its price by one token (down to half price), and 10 or more clears sell God Apples
 * (enchanted golden apples) and other ultra items. This class uses no game classes.
 */
public final class DungeonShop {
    /** Clears needed for the ultra stock, including God Apples. */
    public static final int ULTRA_CLEARS = 10;
    /** The shop menu has room for 36 offers (four rows of nine). */
    public static final int MAX_OFFERS = 36;

    /** One shop offer: item id, display name, bundle size, token price, first clear and a short note. */
    public record Offer(String itemId, String name, int count, long price, int minClears, String note) {}

    private static final List<Offer> CATALOG = List.of(
        // Clear 1+ starter stock.
        new Offer("minecraft:bread", "Bread", 8, 4, 1, "Simple food for the first clears."),
        new Offer("minecraft:apple", "Apples", 8, 4, 1, "A quick snack between fights."),
        new Offer("minecraft:cooked_beef", "Steak", 4, 6, 1, "Restores a lot of hunger."),
        new Offer("minecraft:arrow", "Arrows", 16, 5, 1, "Ammo for bows and crossbows."),
        new Offer("minecraft:torch", "Torches", 16, 3, 1, "Light up the room you build."),
        new Offer("minecraft:shield", "Shield", 1, 12, 1, "Blocks melee and arrow hits."),
        new Offer("minecraft:iron_sword", "Iron Sword", 1, 18, 1, "A sturdy starter blade."),
        // Clear 2+.
        new Offer("minecraft:baked_potato", "Baked Potatoes", 6, 8, 2, "Hot food for the road."),
        new Offer("minecraft:cooked_porkchop", "Cooked Porkchops", 4, 9, 2, "Restores a lot of hunger."),
        new Offer("minecraft:pumpkin_pie", "Pumpkin Pies", 4, 10, 2, "Sweet and filling."),
        new Offer("minecraft:bow", "Bow", 1, 18, 2, "A ranged weapon for the next dungeon."),
        // Clear 3+.
        new Offer("minecraft:golden_apple", "Golden Apples", 1, 30, 3, "Heals and grants absorption."),
        new Offer("minecraft:golden_carrot", "Golden Carrots", 4, 22, 3, "Great food and night vision."),
        new Offer("minecraft:honey_bottle", "Honey Bottles", 2, 12, 3, "Drink to remove poison."),
        new Offer("minecraft:crossbow", "Crossbow", 1, 24, 3, "A stronger ranged weapon."),
        // Clear 4+.
        new Offer("minecraft:cooked_mutton", "Cooked Mutton", 6, 12, 4, "Hearty food."),
        new Offer("minecraft:ender_pearl", "Ender Pearls", 2, 25, 4, "Throw to teleport."),
        new Offer("minecraft:diamond_sword", "Diamond Sword", 1, 70, 4, "A sharp diamond blade."),
        // Clear 5+.
        new Offer("minecraft:rabbit_stew", "Rabbit Stew", 1, 15, 5, "A full meal in one bowl."),
        new Offer("minecraft:cooked_salmon", "Cooked Salmon", 6, 14, 5, "Filling fish."),
        new Offer("minecraft:experience_bottle", "Bottles o' Enchanting", 8, 35, 5, "Use them to gain experience."),
        // Clear 6+.
        new Offer("minecraft:diamond_chestplate", "Diamond Chestplate", 1, 120, 6, "Strong protection for tough bosses."),
        new Offer("minecraft:cooked_beef", "Steak Bundle", 8, 12, 6, "A bigger stack of steak."),
        new Offer("minecraft:golden_apple", "Golden Apple Pair", 2, 50, 6, "Two golden apples for boss fights."),
        // Clear 7+.
        new Offer("minecraft:golden_carrot", "Golden Carrot Bundle", 8, 36, 7, "A bigger stack of golden carrots."),
        new Offer("minecraft:ender_pearl", "Ender Pearl Bundle", 4, 45, 7, "More pearls for escapes."),
        new Offer("minecraft:diamond_helmet", "Diamond Helmet", 1, 90, 7, "Strong protection for your head."),
        // Clear 8+.
        new Offer("minecraft:golden_apple", "Golden Apple Bundle", 3, 70, 8, "Three golden apples for long fights."),
        new Offer("minecraft:diamond_boots", "Diamond Boots", 1, 90, 8, "Strong protection for your feet."),
        new Offer("minecraft:experience_bottle", "Bottle o' Enchanting Bundle", 16, 60, 8, "A bigger stack of experience bottles."),
        // Clear 9+.
        new Offer("minecraft:golden_apple", "Golden Apple Crate", 4, 85, 9, "Four golden apples, ready for 10 clears."),
        new Offer("minecraft:diamond_leggings", "Diamond Leggings", 1, 110, 9, "Strong protection for your legs."),
        // Clear 10+ ultra stock.
        new Offer("minecraft:enchanted_golden_apple", "God Apple", 1, 500, ULTRA_CLEARS,
            "Ultra food: strong regeneration, absorption and fire resistance."),
        new Offer("minecraft:enchanted_golden_apple", "God Apple Bundle", 3, 1400, ULTRA_CLEARS,
            "Three God Apples for the hardest clears."),
        new Offer("minecraft:totem_of_undying", "Totem of Undying", 1, 450, ULTRA_CLEARS,
            "Saves you from one deadly hit."),
        new Offer("minecraft:golden_apple", "Golden Apple Crate", 8, 160, ULTRA_CLEARS,
            "Eight golden apples for the road past 10 clears.")
    );

    private DungeonShop() {}

    /**
     * The offers unlocked with this many dungeon clears, in catalog order (best tier last). Every clear after an
     * offer's first clear lowers its price by one token, down to half its catalog price, so the shop improves with
     * every clear. Never more than {@link #MAX_OFFERS} offers.
     */
    public static List<Offer> stock(int clears) {
        int safe = Math.max(0, clears);
        List<Offer> out = new ArrayList<>();
        for (Offer offer : CATALOG) {
            if (offer.minClears() > safe) continue;
            long discount = Math.min(offer.price() / 2L, (long) safe - offer.minClears());
            if (discount <= 0L) out.add(offer);
            else out.add(new Offer(offer.itemId(), offer.name(), offer.count(), offer.price() - discount,
                offer.minClears(), offer.note()));
        }
        if (out.size() > MAX_OFFERS) out = new ArrayList<>(out.subList(0, MAX_OFFERS));
        return List.copyOf(out);
    }

    /** True when the player has the ultra stock (God Apples and other 10-clear offers). */
    public static boolean hasUltraStock(int clears) {
        return clears >= ULTRA_CLEARS;
    }
}

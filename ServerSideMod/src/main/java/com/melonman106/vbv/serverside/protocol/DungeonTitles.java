package com.melonman106.vbv.serverside.protocol;

import java.util.List;

/**
 * Dungeon titles unlocked by clearing difficulties instead of reaching floors. Titles are applied as LuckPerms
 * prefixes with legacy colour codes. Clearing all four difficulties unlocks True Demon in dark purple.
 * This class uses no game classes, so the unlocks and colour codes are checked on a plain JVM.
 */
public final class DungeonTitles {
    /** Prefix weight used in LuckPerms; higher weights win where only one prefix is shown. */
    public static final int PREFIX_PRIORITY = 100;
    /** Choice value that hides the player's dungeon title. */
    public static final String NO_TITLE = "none";
    /** Mask with every difficulty bit set. */
    public static final int ALL_MODES_MASK = allModesMask();

    /** One title: short id, display name, legacy colour code, required difficulty mask and unlock hint. */
    public record TitleSpec(String id, String name, String colorCode, int requiredMask, String requirement) {
        /** The LuckPerms prefix value: colour code, title, a space and a format reset. */
        public String prefix() {
            return colorCode + name + " &r";
        }

        /** True when the player's cleared-difficulty mask unlocks this title. */
        public boolean unlockedBy(int clearedMask) {
            return (clearedMask & requiredMask) == requiredMask;
        }
    }

    private static final List<TitleSpec> TITLES = List.of(
        new TitleSpec("delver", "Dungeon Delver", "&7", 0, "Starter title"),
        new TitleSpec("coal_delver", "Coal Delver", "&a", DungeonDifficulty.COAL_CAVERNS.bit(),
            "Clear Coal Caverns"),
        new TitleSpec("end_breaker", "Endbreaker", "&b", DungeonDifficulty.END_CITADEL.bit(),
            "Clear the End Citadel"),
        new TitleSpec("abyss_survivor", "Abyss Survivor", "&d", DungeonDifficulty.HARD_DUNGEON.bit(),
            "Clear the Hard Dungeon"),
        new TitleSpec("rush_sovereign", "Rush Sovereign", "&6", DungeonDifficulty.BOSS_RUSH.bit(),
            "Clear Boss Rush"),
        new TitleSpec("true_demon", "True Demon", "&5", ALL_MODES_MASK,
            "Clear every difficulty")
    );

    /** Prefix values from the old floor-based titles, removed when a player's title is next synced. */
    private static final List<String> LEGACY_PREFIXES = List.of(
        "&aCrypt Breaker &r",
        "&bDeep Stalker &r",
        "&6Boss Slayer &r",
        "&dAbyss Walker &r"
    );

    private DungeonTitles() {}

    private static int allModesMask() {
        int mask = 0;
        for (DungeonDifficulty mode : DungeonDifficulty.values()) mask |= mode.bit();
        return mask;
    }

    /** The highest title unlocked by the cleared-difficulty mask. No clears gives the starter title. */
    public static TitleSpec titleFor(int clearedMask) {
        int mask = clearedMask & ALL_MODES_MASK;
        TitleSpec out = TITLES.get(0);
        for (TitleSpec spec : TITLES) {
            if (spec.unlockedBy(mask)) out = spec;
        }
        return out;
    }

    /** All titles, starter first. */
    public static List<TitleSpec> titles() {
        return TITLES;
    }

    /** The title with this short id, or null when the id is unknown. */
    public static TitleSpec byId(String id) {
        if (id == null) return null;
        for (TitleSpec spec : TITLES) {
            if (spec.id().equals(id)) return spec;
        }
        return null;
    }

    /**
     * Cleans a saved title choice. Empty text means automatic (highest unlocked title), {@link #NO_TITLE} hides the
     * title, a known title id keeps that title. Unknown text returns null.
     */
    public static String normalizeChoice(String choice) {
        if (choice == null || choice.isEmpty()) return "";
        if (NO_TITLE.equals(choice)) return NO_TITLE;
        return byId(choice) != null ? choice : null;
    }

    /**
     * The title to show for a player with this cleared-difficulty mask. A chosen title is used while it is unlocked;
     * an empty or unknown choice falls back to the highest unlocked title, and {@link #NO_TITLE} returns null.
     */
    public static TitleSpec resolve(int clearedMask, String choice) {
        if (NO_TITLE.equals(choice)) return null;
        int mask = clearedMask & ALL_MODES_MASK;
        TitleSpec chosen = byId(choice);
        if (chosen != null && chosen.unlockedBy(mask)) return chosen;
        return titleFor(mask);
    }

    /** True when the prefix value is one of the dungeon titles, current or old, so old ones can be removed. */
    public static boolean isDungeonPrefix(String prefix) {
        if (prefix == null) return false;
        for (TitleSpec spec : TITLES) {
            if (spec.prefix().equals(prefix)) return true;
        }
        return LEGACY_PREFIXES.contains(prefix);
    }
}

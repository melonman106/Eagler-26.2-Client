package com.melonman106.vbv.serverside.protocol;

import java.util.List;
import java.util.Locale;

/**
 * The four dungeon difficulties. A dungeon is one run of rooms and hallways, not a floor in a deep stack.
 * The Hard Dungeon and Boss Rush are the 10x Hard modes and use the Abyss theme. This class uses no game classes.
 */
public enum DungeonDifficulty {
    COAL_CAVERNS("coal", "Coal Caverns", "Normal",
        "Cave rooms and hallways. Kill every enemy, then defeat the Coal Caverns Colossus.",
        DungeonBalance.Theme.COAL_MINE, 40),
    END_CITADEL("end", "End Citadel", "Normal",
        "End City rooms and bridges with shulkers, endermen and endermites. Kill all enemies, then defeat the Void Sovereign.",
        DungeonBalance.Theme.END_CITY, 75),
    HARD_DUNGEON("hard", "Hard Dungeon", "Hard - 10x",
        "The HardDungeon room and hallway layout rebuilt in the Abyss theme. Illagers, Abyss mobs and 10x tougher stats.",
        DungeonBalance.Theme.ABYSS, 300),
    BOSS_RUSH("rush", "Boss Rush", "Hard - 10x",
        "Defeat all ten bosses and four stronger variants in a row in the Abyss arena. 10x boss stats.",
        DungeonBalance.Theme.ABYSS, 750);

    private final String id;
    private final String displayName;
    private final String difficultyLabel;
    private final String description;
    private final DungeonBalance.Theme hallTheme;
    private final long tokenReward;

    DungeonDifficulty(String id, String displayName, String difficultyLabel, String description,
                      DungeonBalance.Theme hallTheme, long tokenReward) {
        this.id = id;
        this.displayName = displayName;
        this.difficultyLabel = difficultyLabel;
        this.description = description;
        this.hallTheme = hallTheme;
        this.tokenReward = tokenReward;
    }

    /** Short command id, for example {@code coal} or {@code rush}. */
    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public String difficultyLabel() {
        return difficultyLabel;
    }

    public String description() {
        return description;
    }

    /** Theme of the connecting hallways and the default theme for rooms. */
    public DungeonBalance.Theme hallTheme() {
        return hallTheme;
    }

    /** Tokens paid when the final boss of this dungeon is defeated. */
    public long tokenReward() {
        return tokenReward;
    }

    /** Bit used in the saved cleared-difficulty mask and by title unlocks. */
    public int bit() {
        return 1 << ordinal();
    }

    /** True for the Hard Dungeon and Boss Rush, which use 10x stats and the Abyss theme. */
    public boolean hard() {
        return this == HARD_DUNGEON || this == BOSS_RUSH;
    }

    /** Finds a difficulty by its short command id. Returns null for unknown text. */
    public static DungeonDifficulty byId(String raw) {
        if (raw == null) return null;
        String id = raw.trim().toLowerCase(Locale.ROOT);
        for (DungeonDifficulty mode : values()) {
            if (mode.id.equals(id)) return mode;
        }
        return null;
    }

    /** All difficulties in menu order. */
    public static List<DungeonDifficulty> all() {
        return List.of(values());
    }
}

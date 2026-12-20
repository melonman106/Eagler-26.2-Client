package com.melonman106.vbv.serverside.protocol;

import java.util.List;

/**
 * Rules for the difficulty-based dungeon: room themes, mob pools, bosses, boss rush waves and stat scaling.
 * This class uses no game classes, so the numbers and pools are checked on a plain JVM.
 *
 * <p>Hard Dungeon and Boss Rush are the 10x Hard modes: ordinary mobs and bosses get 10x health and 3x damage,
 * with the final values kept inside the game's attribute caps.</p>
 */
public final class DungeonBalance {
    /** Normal bosses are 1.5 times their normal height and width. */
    public static final double BOSS_SCALE = 1.5;
    /** Variant bosses in Boss Rush are 2.0 times their normal size. */
    public static final double VARIANT_SCALE = 2.0;
    /** The Hard modes multiply health by ten. */
    public static final double HARD_MULTIPLIER = 10.0;
    /** Highest boss health allowed by the attribute cap. */
    public static final double MAX_BOSS_HEALTH = 1000.0;
    /** Highest boss attack damage used by the mod. */
    public static final double MAX_BOSS_DAMAGE = 60.0;
    /** Number of extra variant bosses in Boss Rush, after the ten base bosses. */
    public static final int BOSS_RUSH_VARIANTS = 4;

    /** One kind of ordinary mob in a room pool. */
    public record MobEntry(String id, int weight) {}

    /** One boss: its id, mob type, display name, theme, size, base stats and whether it is a Rush variant. */
    public record BossSpec(String id, String entityId, String name, Theme theme, double scale,
                           double baseHealth, double baseDamage, boolean variant) {}

    /** The room and enemy themes. The first ten come from CoalCave; End City and Abyss are the new themes. */
    public enum Theme {
        COAL_MINE("Coal Mine Entrance"),
        AZALEA_LAKE("Azalea Lake"),
        MOSSY_RUINS("Mossy Ruins"),
        DRIPSTONE_GROTTO("Dripstone Grotto"),
        MUSHROOM_HOLLOW("Mushroom Hollow"),
        DEEPSLATE_MINE("Deepslate Mine"),
        AMETHYST_GEODE("Amethyst Geode"),
        BASALT_CAVERN("Basalt Cavern"),
        RUINED_STOREHOUSE("Ruined Storehouse"),
        BOSS_ARENA("CoalCave Boss Arena"),
        END_CITY("End City"),
        ABYSS("The Abyss");

        private final String displayName;

        Theme(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }
    }

    private static final List<BossSpec> BASE_BOSSES = List.of(
        new BossSpec("bramble_behemoth", "minecraft:ravager", "Bramble Behemoth", Theme.COAL_MINE, BOSS_SCALE, 120.0, 8.0, false),
        new BossSpec("tide_reaper", "minecraft:drowned", "Tide Reaper", Theme.AZALEA_LAKE, BOSS_SCALE, 130.0, 8.5, false),
        new BossSpec("mossbound_revenant", "minecraft:husk", "Mossbound Revenant", Theme.MOSSY_RUINS, BOSS_SCALE, 140.0, 9.0, false),
        new BossSpec("dripstone_stalker", "minecraft:stray", "Dripstone Stalker", Theme.DRIPSTONE_GROTTO, BOSS_SCALE, 150.0, 9.5, false),
        new BossSpec("sporelight_oracle", "minecraft:witch", "Sporelight Oracle", Theme.MUSHROOM_HOLLOW, BOSS_SCALE, 160.0, 10.0, false),
        new BossSpec("deepslate_brute", "minecraft:piglin_brute", "Deepslate Brute", Theme.DEEPSLATE_MINE, BOSS_SCALE, 180.0, 11.0, false),
        new BossSpec("amethyst_stalker", "minecraft:enderman", "Amethyst Stalker", Theme.AMETHYST_GEODE, BOSS_SCALE, 190.0, 11.5, false),
        new BossSpec("basalt_inferno", "minecraft:blaze", "Basalt Inferno", Theme.BASALT_CAVERN, BOSS_SCALE, 200.0, 12.0, false),
        new BossSpec("ruin_keeper", "minecraft:vindicator", "Ruin Keeper", Theme.RUINED_STOREHOUSE, BOSS_SCALE, 220.0, 12.5, false),
        new BossSpec("abyss_sovereign", "minecraft:warden", "Abyss Sovereign", Theme.BOSS_ARENA, BOSS_SCALE, 260.0, 14.0, false)
    );

    private static final List<BossSpec> VARIANT_BOSSES = List.of(
        new BossSpec("abyssal_ravager", "minecraft:ravager", "Abyssal Ravager", Theme.ABYSS, VARIANT_SCALE, 320.0, 16.0, true),
        new BossSpec("void_shulker", "minecraft:shulker", "Void Shulker", Theme.END_CITY, VARIANT_SCALE, 300.0, 15.0, true),
        new BossSpec("illager_king", "minecraft:evoker", "Illager King", Theme.ABYSS, VARIANT_SCALE, 340.0, 17.0, true),
        new BossSpec("true_abyss_sovereign", "minecraft:warden", "True Abyss Sovereign", Theme.ABYSS, VARIANT_SCALE, 420.0, 20.0, true)
    );

    private static final BossSpec COAL_BOSS = new BossSpec(
        "coal_colossus", "minecraft:ravager", "Coal Caverns Colossus", Theme.COAL_MINE, BOSS_SCALE, 180.0, 10.0, false);
    private static final BossSpec END_BOSS = new BossSpec(
        "void_sovereign", "minecraft:enderman", "Void Sovereign", Theme.END_CITY, BOSS_SCALE, 240.0, 13.0, false);
    private static final BossSpec HARD_BOSS = new BossSpec(
        "abyss_warden", "minecraft:warden", "The Abyss Warden", Theme.ABYSS, 1.8, 300.0, 18.0, false);

    private DungeonBalance() {}

    /** All bosses in a Boss Rush run: the ten base bosses, then the four variants. */
    public static List<BossSpec> rushBosses() {
        java.util.ArrayList<BossSpec> out = new java.util.ArrayList<>(BASE_BOSSES);
        out.addAll(VARIANT_BOSSES);
        return List.copyOf(out);
    }

    /** The number of Boss Rush waves (ten base bosses plus four variants). */
    public static int rushWaveCount() {
        return BASE_BOSSES.size() + VARIANT_BOSSES.size();
    }

    /** The single final boss of a normal or hard dungeon. Boss Rush returns its first wave boss. */
    public static BossSpec boss(DungeonDifficulty mode) {
        return switch (mode) {
            case COAL_CAVERNS -> COAL_BOSS;
            case END_CITADEL -> END_BOSS;
            case HARD_DUNGEON -> HARD_BOSS;
            case BOSS_RUSH -> rushBosses().get(0);
        };
    }

    /** Number of ordinary mobs in a dungeon run. Boss Rush has no ordinary mobs, only waves of bosses. */
    public static int mobCount(DungeonDifficulty mode) {
        return switch (mode) {
            case COAL_CAVERNS -> 24;
            case END_CITADEL -> 30;
            case HARD_DUNGEON -> 40;
            case BOSS_RUSH -> 0;
        };
    }

    /** Ordinary mob health multiplier. Hard Dungeon and Boss Rush use the 10x Hard multiplier. */
    public static double mobHealthMultiplier(DungeonDifficulty mode) {
        return switch (mode) {
            case COAL_CAVERNS -> 1.0;
            case END_CITADEL -> 1.5;
            case HARD_DUNGEON, BOSS_RUSH -> HARD_MULTIPLIER;
        };
    }

    /** Ordinary mob attack damage multiplier. Hard modes use 3x damage on top of 10x health. */
    public static double mobDamageMultiplier(DungeonDifficulty mode) {
        return switch (mode) {
            case COAL_CAVERNS -> 1.0;
            case END_CITADEL -> 1.25;
            case HARD_DUNGEON, BOSS_RUSH -> 3.0;
        };
    }

    /** Boss health for a mode and boss spec, capped at 1000 hit points. */
    public static double bossHealth(DungeonDifficulty mode, BossSpec spec) {
        double multiplier = switch (mode) {
            case COAL_CAVERNS -> 1.0;
            case END_CITADEL -> 1.5;
            case HARD_DUNGEON, BOSS_RUSH -> HARD_MULTIPLIER;
        };
        return Math.min(MAX_BOSS_HEALTH, spec.baseHealth() * multiplier);
    }

    /** Boss attack damage for a mode and boss spec, capped at 60. */
    public static double bossDamage(DungeonDifficulty mode, BossSpec spec) {
        double multiplier = switch (mode) {
            case COAL_CAVERNS -> 1.0;
            case END_CITADEL -> 1.5;
            case HARD_DUNGEON, BOSS_RUSH -> 3.0;
        };
        return Math.min(MAX_BOSS_DAMAGE, spec.baseDamage() * multiplier);
    }

    /** Boss knockback resistance as a fraction; variants resist more than normal bosses. */
    public static double bossKnockbackResistance(BossSpec spec) {
        return spec.variant() ? 0.8 : 0.5;
    }

    /** The weighted ordinary mob pool for a mode and room theme. Boss Rush has no ordinary mobs. */
    public static List<MobEntry> pool(DungeonDifficulty mode, Theme theme) {
        return switch (mode) {
            case COAL_CAVERNS -> switch (theme) {
                case COAL_MINE -> List.of(
                    new MobEntry("minecraft:zombie", 3),
                    new MobEntry("minecraft:skeleton", 2),
                    new MobEntry("minecraft:spider", 2),
                    new MobEntry("minecraft:cave_spider", 1));
                case DRIPSTONE_GROTTO -> List.of(
                    new MobEntry("minecraft:stray", 3),
                    new MobEntry("minecraft:spider", 2),
                    new MobEntry("minecraft:skeleton", 2),
                    new MobEntry("minecraft:cave_spider", 1));
                case MOSSY_RUINS -> List.of(
                    new MobEntry("minecraft:zombie", 3),
                    new MobEntry("minecraft:skeleton", 2),
                    new MobEntry("minecraft:cave_spider", 1),
                    new MobEntry("minecraft:husk", 1));
                case DEEPSLATE_MINE -> List.of(
                    new MobEntry("minecraft:skeleton", 2),
                    new MobEntry("minecraft:zombie", 2),
                    new MobEntry("minecraft:silverfish", 2),
                    new MobEntry("minecraft:wither_skeleton", 1));
                case AMETHYST_GEODE -> List.of(
                    new MobEntry("minecraft:cave_spider", 2),
                    new MobEntry("minecraft:witch", 2),
                    new MobEntry("minecraft:enderman", 1),
                    new MobEntry("minecraft:silverfish", 1));
                default -> List.of(
                    new MobEntry("minecraft:zombie", 2),
                    new MobEntry("minecraft:skeleton", 2),
                    new MobEntry("minecraft:spider", 1));
            };
            case END_CITADEL -> List.of(
                new MobEntry("minecraft:shulker", 2),
                new MobEntry("minecraft:enderman", 2),
                new MobEntry("minecraft:endermite", 2),
                new MobEntry("minecraft:phantom", 1),
                new MobEntry("minecraft:silverfish", 1));
            case HARD_DUNGEON -> List.of(
                new MobEntry("minecraft:vindicator", 3),
                new MobEntry("minecraft:pillager", 2),
                new MobEntry("minecraft:evoker", 2),
                new MobEntry("minecraft:vex", 2),
                new MobEntry("minecraft:wither_skeleton", 2),
                new MobEntry("minecraft:shulker", 1),
                new MobEntry("minecraft:blaze", 1));
            case BOSS_RUSH -> List.of();
        };
    }

    /** Picks one weighted mob id from the mode and room pool; any whole number works as the roll. */
    public static String pickMob(DungeonDifficulty mode, Theme theme, int roll) {
        List<MobEntry> pool = pool(mode, theme);
        if (pool.isEmpty()) return "";
        int total = 0;
        for (MobEntry entry : pool) total += entry.weight();
        int left = Math.floorMod(roll, total);
        for (MobEntry entry : pool) {
            left -= entry.weight();
            if (left < 0) return entry.id();
        }
        return pool.get(0).id();
    }

    /** True when the mob id is in the mode and theme pool. */
    public static boolean poolContains(DungeonDifficulty mode, Theme theme, String id) {
        for (MobEntry entry : pool(mode, theme)) {
            if (entry.id().equals(id)) return true;
        }
        return false;
    }

    /** True when the mode uses the 10x Hard rules. */
    public static boolean isTenTimesHard(DungeonDifficulty mode) {
        return mode.hard();
    }
}

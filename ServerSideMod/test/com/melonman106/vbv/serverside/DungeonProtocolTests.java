package com.melonman106.vbv.serverside;

import com.melonman106.vbv.serverside.protocol.DungeonBalance;
import com.melonman106.vbv.serverside.protocol.DungeonDifficulty;
import com.melonman106.vbv.serverside.protocol.DungeonLayout;
import com.melonman106.vbv.serverside.protocol.DungeonLedger;
import com.melonman106.vbv.serverside.protocol.DungeonShop;
import com.melonman106.vbv.serverside.protocol.DungeonTitles;
import com.melonman106.vbv.serverside.protocol.Json;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Plain-JVM checks for the difficulty-based dungeon rules, layouts, ledger, shop and titles. */
final class DungeonProtocolTests {
    private DungeonProtocolTests() {}

    static void run() {
        dungeonBalance();
        dungeonShop();
        dungeonLayout();
        dungeonLedger();
        dungeonTitles();
    }

    private static void check(boolean ok, String what) {
        ProtocolSelfTest.check(ok, what);
    }

    private static Set<String> mobIds(DungeonDifficulty mode, DungeonBalance.Theme theme) {
        Set<String> out = new HashSet<>();
        for (DungeonBalance.MobEntry entry : DungeonBalance.pool(mode, theme)) out.add(entry.id());
        return out;
    }

    private static void dungeonBalance() {
        check(DungeonDifficulty.all().size() == 4 && DungeonDifficulty.values().length == 4,
            "there are four dungeon difficulties");
        check(DungeonDifficulty.byId("coal") == DungeonDifficulty.COAL_CAVERNS
            && DungeonDifficulty.byId("END") == DungeonDifficulty.END_CITADEL
            && DungeonDifficulty.byId(" hard ") == DungeonDifficulty.HARD_DUNGEON
            && DungeonDifficulty.byId("rush") == DungeonDifficulty.BOSS_RUSH
            && DungeonDifficulty.byId("floors") == null && DungeonDifficulty.byId(null) == null,
            "difficulties are found by their short ids");
        check(DungeonDifficulty.COAL_CAVERNS.displayName().equals("Coal Caverns")
            && DungeonDifficulty.END_CITADEL.displayName().equals("End Citadel")
            && DungeonDifficulty.HARD_DUNGEON.displayName().equals("Hard Dungeon")
            && DungeonDifficulty.BOSS_RUSH.displayName().equals("Boss Rush"),
            "the four difficulties have their own names");
        check(DungeonDifficulty.COAL_CAVERNS.hallTheme() == DungeonBalance.Theme.COAL_MINE
            && DungeonDifficulty.END_CITADEL.hallTheme() == DungeonBalance.Theme.END_CITY
            && DungeonDifficulty.HARD_DUNGEON.hallTheme() == DungeonBalance.Theme.ABYSS
            && DungeonDifficulty.BOSS_RUSH.hallTheme() == DungeonBalance.Theme.ABYSS,
            "normal dungeons use cave and End themes; hard dungeon and rush use the Abyss theme");
        check(!DungeonDifficulty.COAL_CAVERNS.hard() && !DungeonDifficulty.END_CITADEL.hard()
            && DungeonDifficulty.HARD_DUNGEON.hard() && DungeonDifficulty.BOSS_RUSH.hard(),
            "Hard Dungeon and Boss Rush are the Hard modes");
        check(DungeonDifficulty.COAL_CAVERNS.description().contains("Colossus")
            && DungeonDifficulty.END_CITADEL.description().contains("Void Sovereign")
            && DungeonDifficulty.HARD_DUNGEON.description().contains("HardDungeon")
            && DungeonDifficulty.HARD_DUNGEON.description().contains("Abyss")
            && DungeonDifficulty.BOSS_RUSH.description().contains("ten bosses")
            && DungeonDifficulty.BOSS_RUSH.description().contains("four stronger variants"),
            "each difficulty describes its own dungeon and threat");
        check(DungeonDifficulty.COAL_CAVERNS.tokenReward() > 0
            && DungeonDifficulty.END_CITADEL.tokenReward() > DungeonDifficulty.COAL_CAVERNS.tokenReward()
            && DungeonDifficulty.HARD_DUNGEON.tokenReward() > DungeonDifficulty.END_CITADEL.tokenReward()
            && DungeonDifficulty.BOSS_RUSH.tokenReward() > DungeonDifficulty.HARD_DUNGEON.tokenReward(),
            "clear rewards grow with difficulty");
        int bits = 0;
        boolean uniqueBits = true;
        for (DungeonDifficulty mode : DungeonDifficulty.all()) {
            if (Integer.bitCount(mode.bit()) != 1 || (bits & mode.bit()) != 0) uniqueBits = false;
            bits |= mode.bit();
        }
        check(uniqueBits && bits == DungeonTitles.ALL_MODES_MASK && bits == 15,
            "every difficulty bit forms the all-modes mask");

        check(DungeonBalance.mobCount(DungeonDifficulty.COAL_CAVERNS) == 24
            && DungeonBalance.mobCount(DungeonDifficulty.END_CITADEL) == 30
            && DungeonBalance.mobCount(DungeonDifficulty.HARD_DUNGEON) == 40
            && DungeonBalance.mobCount(DungeonDifficulty.BOSS_RUSH) == 0,
            "each dungeon has its mob count and Boss Rush has only bosses");
        check(DungeonBalance.mobHealthMultiplier(DungeonDifficulty.COAL_CAVERNS) == 1.0
            && DungeonBalance.mobHealthMultiplier(DungeonDifficulty.END_CITADEL) == 1.5
            && DungeonBalance.mobHealthMultiplier(DungeonDifficulty.HARD_DUNGEON) == 10.0
            && DungeonBalance.mobHealthMultiplier(DungeonDifficulty.BOSS_RUSH) == 10.0,
            "Hard Dungeon and Boss Rush mobs have 10x health");
        check(DungeonBalance.mobDamageMultiplier(DungeonDifficulty.COAL_CAVERNS) == 1.0
            && DungeonBalance.mobDamageMultiplier(DungeonDifficulty.END_CITADEL) == 1.25
            && DungeonBalance.mobDamageMultiplier(DungeonDifficulty.HARD_DUNGEON) == 3.0
            && DungeonBalance.mobDamageMultiplier(DungeonDifficulty.BOSS_RUSH) == 3.0,
            "Hard Dungeon and Boss Rush mobs have 3x damage");
        check(DungeonBalance.isTenTimesHard(DungeonDifficulty.HARD_DUNGEON)
            && DungeonBalance.isTenTimesHard(DungeonDifficulty.BOSS_RUSH)
            && !DungeonBalance.isTenTimesHard(DungeonDifficulty.COAL_CAVERNS)
            && !DungeonBalance.isTenTimesHard(DungeonDifficulty.END_CITADEL),
            "only the Hard modes use the 10x rules");

        Set<String> hardPool = mobIds(DungeonDifficulty.HARD_DUNGEON, DungeonBalance.Theme.ABYSS);
        check(hardPool.contains("minecraft:evoker") && hardPool.contains("minecraft:vindicator")
            && hardPool.contains("minecraft:pillager") && hardPool.contains("minecraft:vex"),
            "the Hard Dungeon pool uses illagers");
        check(hardPool.contains("minecraft:shulker") && hardPool.contains("minecraft:wither_skeleton")
            && hardPool.contains("minecraft:blaze"),
            "the Hard Dungeon pool uses mobs that do not spawn naturally");
        Set<String> endPool = mobIds(DungeonDifficulty.END_CITADEL, DungeonBalance.Theme.END_CITY);
        check(endPool.equals(Set.of("minecraft:shulker", "minecraft:enderman", "minecraft:endermite",
            "minecraft:phantom", "minecraft:silverfish")),
            "the End Citadel pool uses End and other non-natural mobs");
        check(mobIds(DungeonDifficulty.COAL_CAVERNS, DungeonBalance.Theme.COAL_MINE)
            .equals(Set.of("minecraft:zombie", "minecraft:skeleton", "minecraft:spider", "minecraft:cave_spider")),
            "Coal Caverns mine rooms use cave mobs");
        check(mobIds(DungeonDifficulty.COAL_CAVERNS, DungeonBalance.Theme.DRIPSTONE_GROTTO)
            .contains("minecraft:stray")
            && mobIds(DungeonDifficulty.COAL_CAVERNS, DungeonBalance.Theme.MOSSY_RUINS).contains("minecraft:husk")
            && mobIds(DungeonDifficulty.COAL_CAVERNS, DungeonBalance.Theme.DEEPSLATE_MINE).contains("minecraft:silverfish")
            && mobIds(DungeonDifficulty.COAL_CAVERNS, DungeonBalance.Theme.AMETHYST_GEODE).contains("minecraft:witch"),
            "Coal Caverns cave rooms have matching mob pools");
        check(mobIds(DungeonDifficulty.COAL_CAVERNS, DungeonBalance.Theme.END_CITY).size() == 3
            && mobIds(DungeonDifficulty.HARD_DUNGEON, DungeonBalance.Theme.COAL_MINE).equals(hardPool)
            && mobIds(DungeonDifficulty.END_CITADEL, DungeonBalance.Theme.COAL_MINE).equals(endPool),
            "mode pools ignore old room theme when the difficulty sets the pool");
        check(mobIds(DungeonDifficulty.BOSS_RUSH, DungeonBalance.Theme.ABYSS).isEmpty()
            && DungeonBalance.pickMob(DungeonDifficulty.BOSS_RUSH, DungeonBalance.Theme.ABYSS, 7).isEmpty(),
            "Boss Rush has no ordinary mob pool");
        boolean poolsValid = true;
        for (DungeonDifficulty mode : DungeonDifficulty.all()) {
            for (DungeonBalance.Theme theme : DungeonBalance.Theme.values()) {
                List<DungeonBalance.MobEntry> pool = DungeonBalance.pool(mode, theme);
                for (DungeonBalance.MobEntry entry : pool) {
                    if (entry.weight() <= 0 || !entry.id().startsWith("minecraft:")) poolsValid = false;
                }
                for (int roll = -20; roll < 25; roll++) {
                    String chosen = DungeonBalance.pickMob(mode, theme, roll * 37 - 500);
                    if (pool.isEmpty() ? !chosen.isEmpty() : !DungeonBalance.poolContains(mode, theme, chosen)) {
                        poolsValid = false;
                    }
                }
                if (!pool.isEmpty()) {
                    Set<String> picked = new HashSet<>();
                    for (int roll = 0; roll < 80; roll++) picked.add(DungeonBalance.pickMob(mode, theme, roll));
                    if (!picked.equals(mobIds(mode, theme))) poolsValid = false;
                }
            }
        }
        check(poolsValid, "every mob pick comes from its pool and every pool mob can be chosen");

        check(DungeonBalance.boss(DungeonDifficulty.COAL_CAVERNS).name().equals("Coal Caverns Colossus")
            && DungeonBalance.boss(DungeonDifficulty.COAL_CAVERNS).entityId().equals("minecraft:ravager")
            && DungeonBalance.boss(DungeonDifficulty.END_CITADEL).name().equals("Void Sovereign")
            && DungeonBalance.boss(DungeonDifficulty.END_CITADEL).entityId().equals("minecraft:enderman")
            && DungeonBalance.boss(DungeonDifficulty.HARD_DUNGEON).name().equals("The Abyss Warden")
            && DungeonBalance.boss(DungeonDifficulty.HARD_DUNGEON).entityId().equals("minecraft:warden"),
            "Coal, End and Hard dungeons have their own final boss");
        check(DungeonBalance.BOSS_SCALE == 1.5 && DungeonBalance.VARIANT_SCALE == 2.0
            && DungeonBalance.boss(DungeonDifficulty.COAL_CAVERNS).scale() == 1.5
            && DungeonBalance.boss(DungeonDifficulty.END_CITADEL).scale() == 1.5
            && DungeonBalance.boss(DungeonDifficulty.HARD_DUNGEON).scale() > 1.5,
            "final bosses are scaled up and Rush variants are 2x size");
        List<DungeonBalance.BossSpec> rush = DungeonBalance.rushBosses();
        check(DungeonBalance.rushWaveCount() == 14 && rush.size() == 14
            && DungeonBalance.rushWaveCount() == 10 + DungeonBalance.BOSS_RUSH_VARIANTS
            && DungeonBalance.BOSS_RUSH_VARIANTS == 4,
            "Boss Rush has ten bosses plus four variants");
        int variantCount = 0;
        Set<String> bossIds = new HashSet<>();
        boolean bossDataValid = true;
        for (DungeonBalance.BossSpec spec : rush) {
            if (spec.variant()) variantCount++;
            if (!bossIds.add(spec.id()) || spec.name().isEmpty() || !spec.entityId().startsWith("minecraft:")
                || spec.baseHealth() <= 0 || spec.baseDamage() <= 0) bossDataValid = false;
        }
        check(variantCount == 4 && bossDataValid, "the Rush bosses have unique ids and valid stats");
        check(rush.get(0).name().equals("Bramble Behemoth") && rush.get(9).name().equals("Abyss Sovereign")
            && rush.get(10).variant() && rush.get(10).name().equals("Abyssal Ravager")
            && rush.get(11).name().equals("Void Shulker") && rush.get(12).name().equals("Illager King")
            && rush.get(13).name().equals("True Abyss Sovereign"),
            "Boss Rush starts with the ten base bosses and ends with four variants");
        check(DungeonBalance.bossHealth(DungeonDifficulty.COAL_CAVERNS, DungeonBalance.boss(DungeonDifficulty.COAL_CAVERNS)) == 180.0
            && DungeonBalance.bossHealth(DungeonDifficulty.END_CITADEL, DungeonBalance.boss(DungeonDifficulty.END_CITADEL)) == 360.0
            && DungeonBalance.bossHealth(DungeonDifficulty.HARD_DUNGEON, DungeonBalance.boss(DungeonDifficulty.HARD_DUNGEON)) == 1000.0,
            "normal and hard final bosses use the expected health");
        check(DungeonBalance.bossDamage(DungeonDifficulty.COAL_CAVERNS, DungeonBalance.boss(DungeonDifficulty.COAL_CAVERNS)) == 10.0
            && DungeonBalance.bossDamage(DungeonDifficulty.END_CITADEL, DungeonBalance.boss(DungeonDifficulty.END_CITADEL)) == 19.5
            && DungeonBalance.bossDamage(DungeonDifficulty.HARD_DUNGEON, DungeonBalance.boss(DungeonDifficulty.HARD_DUNGEON)) == 54.0,
            "normal and hard final bosses use the expected damage");
        boolean capsOk = true;
        for (DungeonBalance.BossSpec spec : rush) {
            double health = DungeonBalance.bossHealth(DungeonDifficulty.BOSS_RUSH, spec);
            double damage = DungeonBalance.bossDamage(DungeonDifficulty.BOSS_RUSH, spec);
            if (health > DungeonBalance.MAX_BOSS_HEALTH || health != Math.min(1000.0, spec.baseHealth() * 10.0)) capsOk = false;
            if (damage > DungeonBalance.MAX_BOSS_DAMAGE || damage != Math.min(60.0, spec.baseDamage() * 3.0)) capsOk = false;
        }
        check(capsOk, "Boss Rush bosses use 10x health and 3x damage inside the attribute caps");
        check(DungeonBalance.bossKnockbackResistance(rush.get(10)) == 0.8
            && DungeonBalance.bossKnockbackResistance(rush.get(0)) == 0.5,
            "Rush variants resist more knockback than base bosses");
        check(DungeonBalance.pool(DungeonDifficulty.COAL_CAVERNS, DungeonBalance.Theme.COAL_MINE)
            .stream().noneMatch(e -> e.id().equals("minecraft:shulker")),
            "Coal Caverns keeps its cave-only mob pools");
    }

    private static void dungeonShop() {
        check(DungeonShop.stock(0).isEmpty() && DungeonShop.stock(-5).isEmpty(),
            "the shop has no stock before the first dungeon clear");
        List<DungeonShop.Offer> starter = DungeonShop.stock(1);
        check(starter.size() == 7, "one clear unlocks the seven starter offers: " + starter.size());
        boolean bread = false;
        for (DungeonShop.Offer offer : starter) {
            if (offer.itemId().equals("minecraft:bread") && offer.count() == 8 && offer.price() == 4
                && offer.minClears() == 1) bread = true;
        }
        check(bread, "the starter shop sells 8 bread for 4 tokens");
        boolean grows = true;
        int previousSize = 0;
        for (int clears = 1; clears <= 10; clears++) {
            int size = DungeonShop.stock(clears).size();
            if (clears > 1 && size <= previousSize) grows = false;
            previousSize = size;
        }
        check(grows && DungeonShop.stock(10).size() == DungeonShop.MAX_OFFERS,
            "every clear adds more shop stock up to the menu's 36 slots");
        check(!DungeonShop.hasUltraStock(9) && DungeonShop.hasUltraStock(10) && DungeonShop.hasUltraStock(11)
            && DungeonShop.hasUltraStock(1000), "10 clears unlock the ultra shop");
        boolean godAt10 = false;
        boolean godAt9 = false;
        DungeonShop.Offer singleGod = null;
        for (DungeonShop.Offer offer : DungeonShop.stock(10)) {
            if (offer.itemId().equals("minecraft:enchanted_golden_apple")) {
                godAt10 = true;
                if (offer.count() == 1) singleGod = offer;
            }
        }
        for (DungeonShop.Offer offer : DungeonShop.stock(9)) {
            if (offer.itemId().equals("minecraft:enchanted_golden_apple")) godAt9 = true;
        }
        check(godAt10 && !godAt9, "God Apples are sold from 10 clears and not before");
        check(DungeonShop.stock(11).stream().anyMatch(o -> o.itemId().equals("minecraft:enchanted_golden_apple"))
            && DungeonShop.stock(1000).stream().anyMatch(o -> o.itemId().equals("minecraft:enchanted_golden_apple")),
            "clears above 10 keep selling God Apples");
        check(singleGod != null && singleGod.price() == 500 && singleGod.minClears() == 10,
            "a single God Apple costs 500 tokens at 10 clears");
        boolean offersOk = true;
        for (DungeonShop.Offer offer : DungeonShop.stock(10)) {
            if (offer.price() <= 0 || offer.count() <= 0 || offer.minClears() < 1 || offer.minClears() > 10
                || !offer.itemId().startsWith("minecraft:") || offer.name().isEmpty()) offersOk = false;
        }
        check(offersOk, "every ultra-clear offer has a valid item, count, price and clear tier");
        check(DungeonShop.stock(2).size() > DungeonShop.stock(1).size()
            && DungeonShop.stock(4).size() > DungeonShop.stock(3).size()
            && DungeonShop.stock(9).size() > DungeonShop.stock(8).size(),
            "the shop stock grows with more clears");
        check(priceOf(1, "minecraft:bread", 8) == 4 && priceOf(2, "minecraft:bread", 8) == 3
            && priceOf(3, "minecraft:bread", 8) == 2 && priceOf(50, "minecraft:bread", 8) == 2,
            "every clear above an offer's first clear cuts its price down to half price");
        check(priceOf(10, "minecraft:enchanted_golden_apple", 1) == 500
            && priceOf(11, "minecraft:enchanted_golden_apple", 1) == 499
            && priceOf(110, "minecraft:enchanted_golden_apple", 1) == 400
            && priceOf(1000, "minecraft:enchanted_golden_apple", 1) == 250,
            "God Apple prices drop every clear from 500 to a minimum of 250 tokens");
        boolean neverCheaperThanHalf = true;
        for (int clears = 1; clears <= 200; clears++) {
            for (DungeonShop.Offer offer : DungeonShop.stock(clears)) {
                if (offer.price() <= 0) neverCheaperThanHalf = false;
            }
        }
        check(neverCheaperThanHalf, "shop prices stay positive on every clear count");
        check(priceOf(10, "minecraft:golden_apple", 8) == 160 && priceOf(11, "minecraft:golden_apple", 8) == 159,
            "10-clear ultra offers also get the per-clear discount");
    }

    private static long priceOf(int clears, String itemId, int count) {
        for (DungeonShop.Offer offer : DungeonShop.stock(clears)) {
            if (offer.itemId().equals(itemId) && offer.count() == count) return offer.price();
        }
        return -1L;
    }

    private static boolean reachable(DungeonLayout.Plan plan, int fromX, int fromZ, int toX, int toZ) {
        if (!plan.isInside(fromX, fromZ) || !plan.isInside(toX, toZ)) return false;
        Set<Long> seen = new HashSet<>();
        java.util.ArrayDeque<int[]> queue = new java.util.ArrayDeque<>();
        queue.add(new int[] {fromX, fromZ});
        seen.add(((long) fromX << 32) ^ (fromZ & 0xffffffffL));
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!queue.isEmpty()) {
            int[] cur = queue.removeFirst();
            if (cur[0] == toX && cur[1] == toZ) return true;
            for (int[] d : dirs) {
                int nx = cur[0] + d[0];
                int nz = cur[1] + d[1];
                if (!plan.isInside(nx, nz)) continue;
                long key = ((long) nx << 32) ^ (nz & 0xffffffffL);
                if (seen.add(key)) queue.addLast(new int[] {nx, nz});
            }
        }
        return false;
    }

    private static void dungeonLayout() {
        Map<DungeonDifficulty, Integer> expectedRooms = Map.of(
            DungeonDifficulty.COAL_CAVERNS, 5,
            DungeonDifficulty.END_CITADEL, 5,
            DungeonDifficulty.HARD_DUNGEON, 6,
            DungeonDifficulty.BOSS_RUSH, 2);
        Set<String> signatures = new HashSet<>();
        for (DungeonDifficulty mode : DungeonDifficulty.all()) {
            DungeonLayout.Plan plan = DungeonLayout.plan(mode);
            check(plan != null && plan.difficulty() == mode, mode + " has a plan");
            List<DungeonLayout.Room> rooms = plan.rooms();
            List<DungeonLayout.Hallway> halls = plan.hallways();
            check(rooms.size() == expectedRooms.get(mode) && halls.size() == rooms.size() - 1,
                mode + " is built from rooms joined by hallways: " + rooms.size() + " rooms, " + halls.size() + " halls");
            check(rooms.size() >= 2 && plan.bossRoom().bossRoom() && plan.bossRoom() == rooms.get(rooms.size() - 1)
                && plan.combatRooms().size() == rooms.size() - 1,
                mode + " has one final boss room");
            boolean roomsValid = true;
            for (int i = 0; i < rooms.size(); i++) {
                DungeonLayout.Room room = rooms.get(i);
                if (room.index() != i || room.halfX() < 6 || room.halfZ() < 5) roomsValid = false;
                if (room.bossRoom() != (i == rooms.size() - 1)) roomsValid = false;
                if (plan.roomAt(room.centerX(), room.centerZ()) != room) roomsValid = false;
            }
            check(roomsValid, mode + " rooms are numbered and inside the plan");
            Set<String> centres = new HashSet<>();
            for (DungeonLayout.Room room : rooms) centres.add(room.centerX() + "," + room.centerZ());
            boolean hallsValid = true;
            for (DungeonLayout.Hallway hall : halls) {
                if (!centres.contains(hall.fromX() + "," + hall.fromZ())
                    || !centres.contains(hall.toX() + "," + hall.toZ())) hallsValid = false;
                if (hall.fromX() != hall.toX() && hall.fromZ() != hall.toZ()
                    && Math.abs(hall.fromX() - hall.toX()) < 2 && Math.abs(hall.fromZ() - hall.toZ()) < 2) {
                    hallsValid = false;
                }
            }
            check(hallsValid, mode + " hallways connect room centres");
            check(plan.minX() >= -DungeonLayout.LANE_HALF_WIDTH && plan.maxX() <= DungeonLayout.LANE_HALF_WIDTH
                && plan.minZ() >= DungeonLayout.LANE_MIN_Z && plan.maxZ() <= DungeonLayout.LANE_MAX_Z,
                mode + " fits inside the lane build area: x " + plan.minX() + ".." + plan.maxX()
                    + ", z " + plan.minZ() + ".." + plan.maxZ());
            check(plan.isInside(plan.entryX(), plan.entryZ()) && plan.isInside(plan.markerX(), plan.markerZ())
                && plan.isInside(plan.bossX(), plan.bossZ()) && plan.isInside(plan.bossSpawnX(), plan.bossSpawnZ())
                && plan.isInside(plan.exitX(), plan.exitZ()),
                mode + " entry, marker, boss and exit markers are inside the walkable plan");
            check(rooms.get(0).contains(plan.entryX(), plan.entryZ())
                && rooms.get(0).contains(plan.markerX(), plan.markerZ())
                && plan.bossRoom().contains(plan.bossX(), plan.bossZ())
                && plan.bossRoom().contains(plan.bossSpawnX(), plan.bossSpawnZ())
                && plan.bossRoom().contains(plan.exitX(), plan.exitZ()),
                mode + " markers sit in the entry room and boss room");
            check(plan.protectedFloor(plan.entryX(), plan.entryZ())
                && plan.protectedFloor(plan.entryX() - 1, plan.entryZ())
                && plan.protectedFloor(plan.entryX() + 1, plan.entryZ())
                && plan.protectedFloor(plan.markerX(), plan.markerZ())
                && plan.protectedFloor(plan.exitX() - 1, plan.exitZ())
                && plan.protectedFloor(plan.exitX(), plan.exitZ())
                && plan.protectedFloor(plan.exitX() + 1, plan.exitZ()),
                mode + " protects the entry pad, rebuild marker and exit pad");
            check(!plan.protectedFloor(plan.bossX(), plan.bossZ())
                && !plan.protectedFloor(plan.bossSpawnX(), plan.bossSpawnZ())
                && plan.isExitPad(plan.exitX() - 1, plan.exitZ()) && plan.isExitPad(plan.exitX() + 1, plan.exitZ())
                && !plan.isExitPad(plan.exitX() + 2, plan.exitZ())
                && !plan.isExitPad(plan.exitX(), plan.exitZ() + 1),
                mode + " exit pad is three blocks wide and the boss area is free");
            check(reachable(plan, plan.entryX(), plan.entryZ(), plan.bossSpawnX(), plan.bossSpawnZ())
                && reachable(plan, plan.entryX(), plan.entryZ(), plan.exitX(), plan.exitZ()),
                mode + " entry is connected to the boss room and exit by walkable rooms and hallways");
            boolean allRoomsReachable = true;
            for (DungeonLayout.Room room : rooms) {
                if (!reachable(plan, plan.entryX(), plan.entryZ(), room.centerX(), room.centerZ())) {
                    allRoomsReachable = false;
                }
            }
            check(allRoomsReachable, mode + " every room centre is reachable through the connected plan");
            boolean wallsClosed = true;
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int dx = plan.minX(); dx <= plan.maxX() && wallsClosed; dx++) {
                for (int dz = plan.minZ(); dz <= plan.maxZ(); dz++) {
                    if (!plan.isInside(dx, dz)) continue;
                    for (int[] d : dirs) {
                        int nx = dx + d[0];
                        int nz = dz + d[1];
                        if (!plan.isInside(nx, nz) && !plan.isWall(nx, nz)) wallsClosed = false;
                    }
                }
            }
            check(wallsClosed, mode + " walkable cells are always closed by a wall ring");
            boolean hallwayFound = false;
            for (int dx = plan.minX(); dx <= plan.maxX() && !hallwayFound; dx++) {
                for (int dz = plan.minZ(); dz <= plan.maxZ(); dz++) {
                    if (plan.isInside(dx, dz) && plan.roomAt(dx, dz) == null) hallwayFound = true;
                }
            }
            check(hallwayFound, mode + " has walkable hallway cells between rooms");
            signatures.add(rooms.size() + ":" + halls.size() + ":" + plan.minX() + ":" + plan.maxX()
                + ":" + plan.minZ() + ":" + plan.maxZ());
        }
        check(signatures.size() == 4, "all four difficulties have different room and hallway plans");
        DungeonLayout.Plan hard = DungeonLayout.plan(DungeonDifficulty.HARD_DUNGEON);
        check(hard.rooms().size() == 6 && hard.hallways().size() == 5
            && hard.rooms().stream().allMatch(r -> r.theme() == DungeonBalance.Theme.ABYSS),
            "the Hard Dungeon uses six Abyss rooms and five hallways from the HardDungeon layout");
        check(DungeonLayout.plan(DungeonDifficulty.END_CITADEL).rooms().stream()
            .allMatch(r -> r.theme() == DungeonBalance.Theme.END_CITY),
            "the End Citadel uses End City rooms");
        check(DungeonLayout.plan(DungeonDifficulty.COAL_CAVERNS).rooms().stream().anyMatch(r ->
            r.theme() == DungeonBalance.Theme.DRIPSTONE_GROTTO)
            && DungeonLayout.plan(DungeonDifficulty.COAL_CAVERNS).rooms().stream().anyMatch(r ->
            r.theme() == DungeonBalance.Theme.AMETHYST_GEODE),
            "Coal Caverns mixes CoalCave cave room themes");
        DungeonLayout.Plan rush = DungeonLayout.plan(DungeonDifficulty.BOSS_RUSH);
        check(rush.rooms().get(1).halfX() >= 20 && rush.rooms().get(1).halfZ() >= 20
            && rush.rooms().get(1).theme() == DungeonBalance.Theme.ABYSS,
            "Boss Rush has a large Abyss boss arena");
        check(DungeonLayout.originX(0) == 0 && DungeonLayout.originX(1) == 512
            && DungeonLayout.originX(3) == 1536 && DungeonLayout.entryY() == 64.0,
            "lanes run 512 blocks apart along x and entries are at foot level");
        check(2 * DungeonLayout.LANE_HALF_WIDTH < DungeonLayout.LANE_SPACING,
            "neighbouring dungeon lanes never touch");
        DungeonLayout.Plan coal = DungeonLayout.plan(DungeonDifficulty.COAL_CAVERNS);
        int ox = DungeonLayout.originX(2);
        check(DungeonLayout.isExitPadAt(ox + coal.exitX() - 1, 64, coal.exitZ(), ox, coal)
            && DungeonLayout.isExitPadAt(ox + coal.exitX(), 64, coal.exitZ(), ox, coal)
            && DungeonLayout.isExitPadAt(ox + coal.exitX() + 1, 64, coal.exitZ(), ox, coal)
            && !DungeonLayout.isExitPadAt(ox + coal.exitX(), 63, coal.exitZ(), ox, coal)
            && !DungeonLayout.isExitPadAt(ox + coal.exitX() + 2, 64, coal.exitZ(), ox, coal),
            "all three exit pad blocks trigger at foot level");
        check(DungeonLayout.isExitPadBlock(ox + coal.exitX() - 1, 63, coal.exitZ(), ox, coal)
            && DungeonLayout.isExitPadBlock(ox + coal.exitX() + 1, 63, coal.exitZ(), ox, coal)
            && !DungeonLayout.isExitPadBlock(ox + coal.exitX() + 2, 63, coal.exitZ(), ox, coal),
            "the exit pad has three floor blocks");
        check(DungeonLayout.plans().size() == 4, "all four plans are exposed");
    }

    private static void dungeonLedger() {
        UUID a = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID b = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID c = UUID.fromString("00000000-0000-0000-0000-000000000003");
        DungeonLedger ledger = new DungeonLedger();
        check(ledger.tokens(a) == 0 && ledger.selectedDifficulty(a) == DungeonDifficulty.COAL_CAVERNS
            && ledger.lane(a) == 0 && ledger.lane(b) == 1,
            "new players start with no tokens, Coal Caverns selected and their own lane");
        check(ledger.clearedMask(a) == 0 && ledger.clears(a) == 0 && !ledger.hasCleared(a, DungeonDifficulty.COAL_CAVERNS)
            && !ledger.shopUnlocked(a), "new players have no dungeon clears and no shop");
        check(ledger.setSelectedDifficulty(a, DungeonDifficulty.END_CITADEL) == DungeonDifficulty.END_CITADEL
            && ledger.selectedDifficulty(a) == DungeonDifficulty.END_CITADEL,
            "a difficulty choice is saved");
        check(ledger.titleChoice(a).isEmpty(), "new players have automatic titles");
        check(ledger.setTitleChoice(a, "none") && ledger.titleChoice(a).equals("none"),
            "a player can hide their title before any clear");
        check(ledger.setTitleChoice(a, "") && ledger.titleChoice(a).isEmpty(), "automatic title can be restored");
        check(!ledger.setTitleChoice(a, "coal_delver") && !ledger.setTitleChoice(a, "not_a_title")
            && ledger.titleChoice(a).isEmpty(), "locked and unknown titles are refused");
        check(ledger.markModeCleared(a, DungeonDifficulty.COAL_CAVERNS)
            && ledger.hasCleared(a, DungeonDifficulty.COAL_CAVERNS) && ledger.clears(a) == 1
            && ledger.clearedMask(a) == DungeonDifficulty.COAL_CAVERNS.bit() && ledger.shopUnlocked(a),
            "first clear of Coal Caverns marks it cleared and unlocks the shop");
        check(!ledger.markModeCleared(a, DungeonDifficulty.COAL_CAVERNS)
            && ledger.clears(a) == 2 && ledger.clearedMask(a) == DungeonDifficulty.COAL_CAVERNS.bit(),
            "a repeat clear counts for the shop but does not add a new cleared bit");
        check(ledger.markModeCleared(a, DungeonDifficulty.END_CITADEL)
            && ledger.clears(a) == 3
            && ledger.clearedMask(a) == (DungeonDifficulty.COAL_CAVERNS.bit() | DungeonDifficulty.END_CITADEL.bit())
            && ledger.hasCleared(a, DungeonDifficulty.END_CITADEL)
            && !ledger.hasCleared(a, DungeonDifficulty.HARD_DUNGEON),
            "clearing the End Citadel adds its bit");
        check(ledger.setTitleChoice(a, "coal_delver") && ledger.titleChoice(a).equals("coal_delver")
            && ledger.setTitleChoice(a, "end_breaker") && ledger.titleChoice(a).equals("end_breaker"),
            "titles unlocked by clears can be chosen");
        check(!ledger.setTitleChoice(a, "abyss_survivor") && !ledger.setTitleChoice(a, "true_demon")
            && ledger.titleChoice(a).equals("end_breaker"), "titles for uncleared difficulties stay locked");
        check(ledger.setTitleChoice(a, "none") && ledger.titleChoice(a).equals("none")
            && ledger.setTitleChoice(a, "coal_delver"), "a title can be hidden and restored");
        check(ledger.markModeCleared(a, DungeonDifficulty.HARD_DUNGEON)
            && ledger.markModeCleared(a, DungeonDifficulty.BOSS_RUSH) && ledger.clears(a) == 5
            && ledger.clearedMask(a) == DungeonTitles.ALL_MODES_MASK
            && ledger.setTitleChoice(a, "true_demon") && ledger.titleChoice(a).equals("true_demon"),
            "clearing all four difficulties unlocks True Demon");
        check(ledger.addTokens(a, 25) == 25 && ledger.addTokens(a, -5) == 25 && ledger.tokens(a) == 25,
            "tokens are added and negative amounts are ignored");
        check(!ledger.spendTokens(a, 0) && !ledger.spendTokens(a, -5) && !ledger.spendTokens(a, 30),
            "shop purchases check the price and the balance");
        check(ledger.addTokens(a, 15) == 40 && ledger.spendTokens(a, 10) && ledger.tokens(a) == 30,
            "tokens are spent on a shop purchase");
        check(ledger.addTokens(a, Long.MAX_VALUE) == DungeonLedger.MAX_TOKENS,
            "a balance stops at the token cap");
        ledger.spendTokens(a, DungeonLedger.MAX_TOKENS - 30);

        check(ledger.placedBlockCount(a) == 0 && ledger.addPlacedBlock(a, 10, 64, -20)
            && ledger.addPlacedBlock(a, 11, 65, -20), "a player can own placed dungeon blocks");
        check(!ledger.addPlacedBlock(a, 30_000_001, 64, 0) && !ledger.addPlacedBlock(a, 10, 400, 20),
            "placed block positions outside the world are refused");
        check(ledger.isPlacedBlock(a, 10, 64, -20) && ledger.placedBlockCount(a) == 2
            && !ledger.isPlacedBlock(b, 10, 64, -20), "placed blocks belong to the player who placed them");
        check(ledger.removePlacedBlock(a, 10, 64, -20) && !ledger.isPlacedBlock(a, 10, 64, -20)
            && ledger.placedBlockCount(a) == 1, "a placed block can be released once");
        check(!ledger.removePlacedBlock(a, 10, 64, -20), "releasing a block twice does nothing");
        ledger.addTokens(b, 7);
        check(!ledger.shopUnlocked(c) && ledger.clears(c) == 0, "a player without a clear has no shop");
        check(ledger.markModeCleared(c, DungeonDifficulty.BOSS_RUSH) && ledger.shopUnlocked(c)
            && ledger.hasCleared(c, DungeonDifficulty.BOSS_RUSH), "clearing Boss Rush unlocks the shop");
        ledger.addTokens(c, 100);
        check(ledger.spendTokens(c, 40) && ledger.tokens(c) == 60, "a second player buys separately");

        String json = ledger.toJson();
        check(Json.asObject(Json.parse(json)) != null && json.contains("\"version\":2"),
            "the ledger saves as version 2 JSON");
        DungeonLedger read = DungeonLedger.fromJson(json);
        check(read.tokens(a) == 30 && read.selectedDifficulty(a) == DungeonDifficulty.END_CITADEL
            && read.clearedMask(a) == DungeonTitles.ALL_MODES_MASK && read.clears(a) == 5
            && read.lane(a) == 0 && read.titleChoice(a).equals("true_demon"),
            "saved difficulty progress and title are read back");
        check(read.tokens(b) == 7 && read.lane(b) == 1 && read.clears(b) == 0 && !read.shopUnlocked(b),
            "the second player is read back");
        check(read.isPlacedBlock(a, 11, 65, -20) && read.placedBlockCount(a) == 1,
            "placed blocks are saved and read back");
        check(read.tokens(c) == 60 && read.shopUnlocked(c) && read.lane(c) == 2
            && read.hasCleared(c, DungeonDifficulty.BOSS_RUSH) && read.clears(c) == 1,
            "clears and balances of another player are read back");
        check(read.lane(UUID.fromString("00000000-0000-0000-0000-000000000004")) == 3,
            "a new player gets the next lane after loading");

        UUID checkpointPlayer = UUID.fromString("00000000-0000-0000-0000-000000000007");
        String oldSaveJson = "{\"version\":1,\"nextLane\":5,\"players\":{\"" + checkpointPlayer
            + "\":{\"tokens\":50,\"floor\":31,\"clearedFloor\":0,\"rewardedBossFloor\":30,\"checkpointFloor\":30,"
            + "\"lane\":4,\"titleChoice\":\"boss_slayer\",\"placedBlocks\":[\"1,64,2\"]}}}";
        DungeonLedger oldSave = DungeonLedger.fromJson(oldSaveJson);
        check(oldSave.tokens(checkpointPlayer) == 50 && oldSave.lane(checkpointPlayer) == 4
            && oldSave.clears(checkpointPlayer) == 3 && oldSave.clearedMask(checkpointPlayer) == DungeonDifficulty.COAL_CAVERNS.bit()
            && oldSave.hasCleared(checkpointPlayer, DungeonDifficulty.COAL_CAVERNS)
            && !oldSave.hasCleared(checkpointPlayer, DungeonDifficulty.END_CITADEL)
            && oldSave.selectedDifficulty(checkpointPlayer) == DungeonDifficulty.COAL_CAVERNS
            && oldSave.placedBlockCount(checkpointPlayer) == 1 && oldSave.titleChoice(checkpointPlayer).isEmpty()
            && oldSave.nextLane() == 5,
            "a version 1 floor save keeps tokens, lane, blocks and Coal clears without old titles");
        DungeonLedger oldNoBoss = DungeonLedger.fromJson("{\"version\":1,\"nextLane\":1,\"players\":{\""
            + checkpointPlayer + "\":{\"tokens\":0,\"floor\":5,\"rewardedBossFloor\":0,\"lane\":0}}}");
        check(oldNoBoss.clears(checkpointPlayer) == 0 && oldNoBoss.clearedMask(checkpointPlayer) == 0,
            "a version 1 save with no paid boss has no dungeon clears");

        UUID capPlayer = UUID.fromString("00000000-0000-0000-0000-000000000005");
        DungeonLedger capLedger = new DungeonLedger();
        int added = 0;
        for (int i = 0; i < DungeonLedger.MAX_PLACED_BLOCKS; i++) {
            if (capLedger.addPlacedBlock(capPlayer, i, 64, 0)) added++;
        }
        check(added == DungeonLedger.MAX_PLACED_BLOCKS && capLedger.placedBlockCount(capPlayer) == DungeonLedger.MAX_PLACED_BLOCKS,
            "a player can own up to the placed-block cap");
        check(!capLedger.addPlacedBlock(capPlayer, DungeonLedger.MAX_PLACED_BLOCKS, 64, 0),
            "the placed-block cap refuses another block");
        check(capLedger.addPlacedBlock(capPlayer, 0, 64, 0) && capLedger.placedBlockCount(capPlayer) == DungeonLedger.MAX_PLACED_BLOCKS,
            "adding an owned block again does not use a slot");
        check(capLedger.clearPlacedBlocks(capPlayer) == DungeonLedger.MAX_PLACED_BLOCKS
            && capLedger.placedBlockCount(capPlayer) == 0, "clearing placed blocks frees every slot");
        UUID rangePlayer = UUID.fromString("00000000-0000-0000-0000-000000000006");
        DungeonLedger rangeLedger = new DungeonLedger();
        rangeLedger.addPlacedBlock(rangePlayer, 0, 64, 0);
        rangeLedger.addPlacedBlock(rangePlayer, 100, 64, 100);
        check(rangeLedger.clearPlacedBlocksIn(rangePlayer, -16, 61, -16, 16, 72, 16) == 1
            && !rangeLedger.isPlacedBlock(rangePlayer, 0, 64, 0)
            && rangeLedger.isPlacedBlock(rangePlayer, 100, 64, 100),
            "a dungeon rebuild clears only the placed blocks inside that lane");
        DungeonLedger repairedBlocks = DungeonLedger.fromJson("{\"version\":2,\"nextLane\":0,\"players\":{\"" + a
            + "\":{\"lane\":0,\"clearedMask\":0,\"clears\":0,\"placedBlocks\":[\"1,64,2\",\"bad\",\"1,2\",\"1,64,2\",\"999999999,64,0\"]}}}");
        check(repairedBlocks.placedBlockCount(a) == 1 && repairedBlocks.isPlacedBlock(a, 1, 64, 2),
            "saved placed blocks are cleaned on load");
        check(DungeonLedger.fromJson("not json").tokens(UUID.randomUUID()) == 0,
            "broken saved text gives an empty ledger");
        DungeonLedger wrong = DungeonLedger.fromJson(json.replace("\"version\":2", "\"version\":99"));
        check(wrong.lane(a) == 0 && wrong.tokens(a) == 0, "an unknown saved version is ignored");
        DungeonLedger skipped = DungeonLedger.fromJson("{\"version\":2,\"nextLane\":0,\"players\":{\"bad\":{\"tokens\":5,\"lane\":0},\""
            + a + "\":{\"tokens\":-4,\"selectedDifficulty\":\"bogus\",\"clearedMask\":999,\"clears\":-2,"
            + "\"lane\":0,\"titleChoice\":\"true_demon\"}}}");
        check(skipped.tokens(a) == 0 && skipped.clears(a) == 4
            && skipped.clearedMask(a) == DungeonTitles.ALL_MODES_MASK
            && skipped.selectedDifficulty(a) == DungeonDifficulty.COAL_CAVERNS
            && skipped.titleChoice(a).equals("true_demon"),
            "a damaged player entry is repaired and bad keys are skipped");
        DungeonLedger lockedChoice = DungeonLedger.fromJson("{\"version\":2,\"nextLane\":0,\"players\":{\"" + a
            + "\":{\"lane\":0,\"selectedDifficulty\":\"end\",\"clearedMask\":"
            + DungeonDifficulty.END_CITADEL.bit() + ",\"clears\":1,\"titleChoice\":\"true_demon\"}}}");
        check(lockedChoice.titleChoice(a).isEmpty()
            && lockedChoice.selectedDifficulty(a) == DungeonDifficulty.END_CITADEL,
            "a saved title that is locked by the saved clears is cleared");

        DungeonLedger many = new DungeonLedger();
        for (int i = 0; i < 400; i++) many.addTokens(new UUID(0L, i + 1L), i + 1L);
        String manyJson = many.toJson();
        check(manyJson.length() > Json.MAX_TEXT, "a large ledger exceeds the protocol message limit");
        List<String> chunks = DungeonLedger.split(manyJson, 30_000);
        check(chunks.size() > 1, "a large ledger is saved in several strings");
        boolean chunkSizes = true;
        for (String chunk : chunks) if (chunk.length() > 30_000) chunkSizes = false;
        check(chunkSizes, "every saved chunk stays under the NBT string limit");
        DungeonLedger manyRead = DungeonLedger.fromJson(DungeonLedger.join(chunks));
        check(manyRead.tokens(new UUID(0L, 1L)) == 1 && manyRead.tokens(new UUID(0L, 400L)) == 400
            && manyRead.lane(new UUID(0L, 400L)) == 399, "a large ledger is saved and read back without loss");
    }

    private static void dungeonTitles() {
        int coal = DungeonDifficulty.COAL_CAVERNS.bit();
        int end = DungeonDifficulty.END_CITADEL.bit();
        int hard = DungeonDifficulty.HARD_DUNGEON.bit();
        int rush = DungeonDifficulty.BOSS_RUSH.bit();
        int all = DungeonTitles.ALL_MODES_MASK;
        DungeonTitles.TitleSpec start = DungeonTitles.titleFor(0);
        check(start.id().equals("delver") && start.name().equals("Dungeon Delver") && start.colorCode().equals("&7")
            && start.prefix().equals("&7Dungeon Delver &r") && start.requiredMask() == 0,
            "new players get the starter title");
        check(DungeonTitles.titleFor(coal).id().equals("coal_delver")
            && DungeonTitles.titleFor(coal).name().equals("Coal Delver")
            && DungeonTitles.titleFor(coal).colorCode().equals("&a"), "clearing Coal Caverns unlocks Coal Delver");
        check(DungeonTitles.titleFor(end).id().equals("end_breaker")
            && DungeonTitles.titleFor(end).name().equals("Endbreaker")
            && DungeonTitles.titleFor(end).colorCode().equals("&b"), "clearing the End Citadel unlocks Endbreaker");
        check(DungeonTitles.titleFor(hard).id().equals("abyss_survivor")
            && DungeonTitles.titleFor(hard).name().equals("Abyss Survivor"), "clearing the Hard Dungeon unlocks Abyss Survivor");
        check(DungeonTitles.titleFor(rush).id().equals("rush_sovereign")
            && DungeonTitles.titleFor(rush).name().equals("Rush Sovereign")
            && DungeonTitles.titleFor(rush).colorCode().equals("&6"), "clearing Boss Rush unlocks Rush Sovereign");
        DungeonTitles.TitleSpec demon = DungeonTitles.titleFor(all);
        check(demon.id().equals("true_demon") && demon.name().equals("True Demon") && demon.colorCode().equals("&5")
            && demon.prefix().equals("&5True Demon &r") && demon.requiredMask() == all,
            "clearing every difficulty unlocks True Demon in dark purple");
        check(DungeonTitles.titleFor(coal | end).id().equals("end_breaker")
            && DungeonTitles.titleFor(coal | end | hard).id().equals("abyss_survivor")
            && DungeonTitles.titleFor(coal | end | hard | rush).id().equals("true_demon")
            && DungeonTitles.titleFor(all | 1024).id().equals("true_demon"),
            "automatic titles use the highest unlocked title");
        check(DungeonTitles.titleFor(16).id().equals("delver") && DungeonTitles.titleFor(0).id().equals("delver"),
            "an empty or unknown-bit mask gives the starter title");
        check(!DungeonTitles.byId("true_demon").unlockedBy(coal | end | hard)
            && DungeonTitles.byId("true_demon").unlockedBy(all),
            "True Demon needs all four difficulties");
        Set<String> ids = new HashSet<>();
        Set<String> prefixes = new HashSet<>();
        boolean ordered = true;
        int previousRequirements = 0;
        for (DungeonTitles.TitleSpec spec : DungeonTitles.titles()) {
            if (!ids.add(spec.id()) || !prefixes.add(spec.prefix())) ordered = false;
            if (spec.requiredMask() != 0 && spec.requiredMask() < previousRequirements) ordered = false;
            previousRequirements = Math.max(previousRequirements, spec.requiredMask());
            if (spec.requirement().isEmpty()) ordered = false;
        }
        check(ordered && prefixes.size() == 6 && DungeonTitles.titles().size() == 6,
            "the titles are ordered, described and every prefix is unique");
        check(DungeonTitles.isDungeonPrefix(demon.prefix()) && !DungeonTitles.isDungeonPrefix("&4Admin &r")
            && !DungeonTitles.isDungeonPrefix(null), "only dungeon title prefixes are recognised");
        check(DungeonTitles.isDungeonPrefix("&6Boss Slayer &r") && DungeonTitles.isDungeonPrefix("&dAbyss Walker &r")
            && DungeonTitles.isDungeonPrefix("&aCrypt Breaker &r") && DungeonTitles.isDungeonPrefix("&bDeep Stalker &r"),
            "old floor-title prefixes are recognised so they are removed");
        check(DungeonTitles.PREFIX_PRIORITY == 100 && DungeonTitles.ALL_MODES_MASK == (coal | end | hard | rush),
            "the title prefix priority and all-modes mask are fixed");
        check(DungeonTitles.byId("true_demon") != null && DungeonTitles.byId("nope") == null
            && DungeonTitles.byId(null) == null, "titles can be found by id");
        check(DungeonTitles.normalizeChoice(null).equals("") && DungeonTitles.normalizeChoice("").equals("")
            && DungeonTitles.normalizeChoice(DungeonTitles.NO_TITLE).equals("none")
            && "coal_delver".equals(DungeonTitles.normalizeChoice("coal_delver"))
            && DungeonTitles.normalizeChoice("bogus") == null, "title choices are validated");
        check(DungeonTitles.resolve(all, "").id().equals("true_demon")
            && DungeonTitles.resolve(0, "").id().equals("delver"),
            "automatic choice gives the highest unlocked title");
        check(DungeonTitles.resolve(all, "coal_delver").id().equals("coal_delver")
            && DungeonTitles.resolve(0, "true_demon").id().equals("delver"),
            "a chosen title is used when unlocked and falls back when locked");
        check(DungeonTitles.resolve(all, "true_demon").id().equals("true_demon")
            && DungeonTitles.resolve(all, DungeonTitles.NO_TITLE) == null,
            "True Demon can be chosen after all clears and a title can be hidden");
    }
}

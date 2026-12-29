package com.melonman106.vbv.serverside.protocol;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Layouts for the four difficulty-based dungeons. Each dungeon is one connected run of rooms joined by hallways,
 * not a single room per floor. Coordinates are relative to the player's lane origin (x) and the dungeon centre z = 0.
 * Every room and hallway uses the same floor level, so mobs and players can walk the whole run.
 *
 * <p>This class uses no game classes, so every plan can be checked on a plain JVM.</p>
 */
public final class DungeonLayout {
    /** Y of the floor block layer; players stand at {@link #FEET_Y}. */
    public static final int FLOOR_Y = 63;
    /** Y of the block a player's feet occupy while standing on the floor. */
    public static final int FEET_Y = FLOOR_Y + 1;
    /** Y of the highest interior air block. */
    public static final int ROOM_TOP_Y = 69;
    /** Y of the ceiling block layer. */
    public static final int CEILING_Y = 70;
    /** Distance along x between two players' dungeon lanes. */
    public static final int LANE_SPACING = 512;
    /** Half-width of the build and purge area around a lane origin along x. */
    public static final int LANE_HALF_WIDTH = 40;
    /** Near and far limits of the build and purge area along z. */
    public static final int LANE_MIN_Z = -130;
    public static final int LANE_MAX_Z = 130;
    /** Half-width of every hallway interior (a 3-block-wide walkway). */
    public static final int CORRIDOR_HALF_WIDTH = 1;

    /** One room of a dungeon run. Half sizes describe the walkable interior. */
    public record Room(int index, int centerX, int centerZ, int halfX, int halfZ,
                       DungeonBalance.Theme theme, boolean bossRoom) {
        public boolean contains(int dx, int dz) {
            return Math.abs(dx - centerX) <= halfX && Math.abs(dz - centerZ) <= halfZ;
        }
    }

    /** A hallway between two room centres. An L hallway turns once, at the start or at the end of the run. */
    public record Hallway(int fromX, int fromZ, int toX, int toZ, boolean xFirst) {}

    /** The complete connected floor plan of one difficulty. */
    public static final class Plan {
        private final DungeonDifficulty difficulty;
        private final List<Room> rooms;
        private final List<Hallway> hallways;
        private final int minX;
        private final int maxX;
        private final int minZ;
        private final int maxZ;
        private final boolean[][] inside;
        private final boolean[][] footprint;
        private final int entryX;
        private final int entryZ;
        private final int bossX;
        private final int bossZ;
        private final int bossSpawnX;
        private final int bossSpawnZ;
        private final int exitX;
        private final int exitZ;
        private final int markerX;
        private final int markerZ;

        private Plan(DungeonDifficulty difficulty, List<Room> rooms, List<Hallway> hallways,
                     int entryX, int entryZ, int bossX, int bossZ, int bossSpawnX, int bossSpawnZ,
                     int exitX, int exitZ, int markerX, int markerZ) {
            this.difficulty = difficulty;
            this.rooms = List.copyOf(rooms);
            this.hallways = List.copyOf(hallways);
            this.entryX = entryX;
            this.entryZ = entryZ;
            this.bossX = bossX;
            this.bossZ = bossZ;
            this.bossSpawnX = bossSpawnX;
            this.bossSpawnZ = bossSpawnZ;
            this.exitX = exitX;
            this.exitZ = exitZ;
            this.markerX = markerX;
            this.markerZ = markerZ;

            int loX = Integer.MAX_VALUE;
            int hiX = Integer.MIN_VALUE;
            int loZ = Integer.MAX_VALUE;
            int hiZ = Integer.MIN_VALUE;
            for (Room room : rooms) {
                loX = Math.min(loX, room.centerX() - room.halfX());
                hiX = Math.max(hiX, room.centerX() + room.halfX());
                loZ = Math.min(loZ, room.centerZ() - room.halfZ());
                hiZ = Math.max(hiZ, room.centerZ() + room.halfZ());
            }
            for (Hallway hall : hallways) {
                loX = Math.min(loX, Math.min(hall.fromX(), hall.toX()) - CORRIDOR_HALF_WIDTH);
                hiX = Math.max(hiX, Math.max(hall.fromX(), hall.toX()) + CORRIDOR_HALF_WIDTH);
                loZ = Math.min(loZ, Math.min(hall.fromZ(), hall.toZ()) - CORRIDOR_HALF_WIDTH);
                hiZ = Math.max(hiZ, Math.max(hall.fromZ(), hall.toZ()) + CORRIDOR_HALF_WIDTH);
            }
            // Two spare cells on every side leave room for the one-block wall ring around the walkable cells.
            this.minX = loX - 2;
            this.maxX = hiX + 2;
            this.minZ = loZ - 2;
            this.maxZ = hiZ + 2;
            int width = maxX - minX + 1;
            int depth = maxZ - minZ + 1;
            this.inside = new boolean[width][depth];
            for (Room room : rooms) {
                for (int dx = room.centerX() - room.halfX(); dx <= room.centerX() + room.halfX(); dx++) {
                    for (int dz = room.centerZ() - room.halfZ(); dz <= room.centerZ() + room.halfZ(); dz++) {
                        setInside(dx, dz, true);
                    }
                }
            }
            for (Hallway hall : hallways) markHallway(hall);
            this.footprint = new boolean[width][depth];
            for (int dx = minX; dx <= maxX; dx++) {
                for (int dz = minZ; dz <= maxZ; dz++) {
                    if (!isInside(dx, dz)) continue;
                    for (int ox = -1; ox <= 1; ox++) {
                        for (int oz = -1; oz <= 1; oz++) {
                            setFootprint(dx + ox, dz + oz, true);
                        }
                    }
                }
            }
        }

        private void markHallway(Hallway hall) {
            int fx = hall.fromX();
            int fz = hall.fromZ();
            int tx = hall.toX();
            int tz = hall.toZ();
            if (fx == tx) {
                markCorridor(fx, fz, tx, tz);
                return;
            }
            if (fz == tz) {
                markCorridor(fx, fz, tx, tz);
                return;
            }
            if (hall.xFirst()) {
                markCorridor(fx, fz, tx, fz);
                markCorridor(tx, fz, tx, tz);
            } else {
                markCorridor(fx, fz, fx, tz);
                markCorridor(fx, tz, tx, tz);
            }
        }

        private void markCorridor(int ax, int az, int bx, int bz) {
            int loX = Math.min(ax, bx) - CORRIDOR_HALF_WIDTH;
            int hiX = Math.max(ax, bx) + CORRIDOR_HALF_WIDTH;
            int loZ = Math.min(az, bz) - CORRIDOR_HALF_WIDTH;
            int hiZ = Math.max(az, bz) + CORRIDOR_HALF_WIDTH;
            for (int dx = loX; dx <= hiX; dx++) {
                for (int dz = loZ; dz <= hiZ; dz++) setInside(dx, dz, true);
            }
        }

        private void setInside(int dx, int dz, boolean value) {
            if (!inBounds(dx, dz)) return;
            inside[dx - minX][dz - minZ] = value;
        }

        private void setFootprint(int dx, int dz, boolean value) {
            if (!inBounds(dx, dz)) return;
            footprint[dx - minX][dz - minZ] = value;
        }

        public boolean inBounds(int dx, int dz) {
            return dx >= minX && dx <= maxX && dz >= minZ && dz <= maxZ;
        }

        public boolean isInside(int dx, int dz) {
            return inBounds(dx, dz) && inside[dx - minX][dz - minZ];
        }

        public boolean isFootprint(int dx, int dz) {
            return inBounds(dx, dz) && footprint[dx - minX][dz - minZ];
        }

        /** True when (dx, dz) is a solid wall cell next to the walkable interior. */
        public boolean isWall(int dx, int dz) {
            return isFootprint(dx, dz) && !isInside(dx, dz);
        }

        /** The room containing this walkable cell, or null for a hallway. */
        public Room roomAt(int dx, int dz) {
            for (Room room : rooms) {
                if (room.contains(dx, dz)) return room;
            }
            return null;
        }

        /** The block palette theme for a walkable or wall cell. Hallways use the difficulty's hallway theme. */
        public DungeonBalance.Theme themeAt(int dx, int dz) {
            Room room = roomAt(dx, dz);
            return room != null ? room.theme() : difficulty.hallTheme();
        }

        public DungeonDifficulty difficulty() {
            return difficulty;
        }

        public List<Room> rooms() {
            return rooms;
        }

        public List<Hallway> hallways() {
            return hallways;
        }

        public Room bossRoom() {
            return rooms.get(rooms.size() - 1);
        }

        /** Every room except the final boss room. */
        public List<Room> combatRooms() {
            return rooms.subList(0, rooms.size() - 1);
        }

        public int minX() { return minX; }
        public int maxX() { return maxX; }
        public int minZ() { return minZ; }
        public int maxZ() { return maxZ; }
        public int entryX() { return entryX; }
        public int entryZ() { return entryZ; }
        public int bossX() { return bossX; }
        public int bossZ() { return bossZ; }
        public int bossSpawnX() { return bossSpawnX; }
        public int bossSpawnZ() { return bossSpawnZ; }
        public int exitX() { return exitX; }
        public int exitZ() { return exitZ; }
        public int markerX() { return markerX; }
        public int markerZ() { return markerZ; }

        /** True when this cell is part of the three-wide entry pad, the rebuild marker or the exit pad. */
        public boolean protectedFloor(int dx, int dz) {
            if (Math.abs(dx - entryX) <= 1 && dz == entryZ) return true;
            if (dx == markerX && dz == markerZ) return true;
            return isExitPad(dx, dz);
        }

        /** True when this cell is one of the three exit pad blocks. */
        public boolean isExitPad(int dx, int dz) {
            return Math.abs(dx - exitX) <= 1 && dz == exitZ;
        }
    }

    private static final Map<DungeonDifficulty, Plan> PLANS = buildPlans();

    private DungeonLayout() {}

    /** The connected plan for a difficulty. */
    public static Plan plan(DungeonDifficulty mode) {
        return PLANS.get(mode);
    }

    public static List<Plan> plans() {
        return List.copyOf(PLANS.values());
    }

    public static int originX(int lane) {
        return lane * LANE_SPACING;
    }

    public static double entryY() {
        return FEET_Y;
    }

    /** True when the block position is at foot level on a dungeon's exit pad. */
    public static boolean isExitPadAt(int x, int y, int z, int originX, Plan plan) {
        return y == FEET_Y && plan.isExitPad(x - originX, z);
    }

    /** True when the block position is one of the three exit pad blocks at floor height. */
    public static boolean isExitPadBlock(int x, int y, int z, int originX, Plan plan) {
        return y == FLOOR_Y && plan.isExitPad(x - originX, z);
    }

    private static Map<DungeonDifficulty, Plan> buildPlans() {
        Map<DungeonDifficulty, Plan> out = new EnumMap<>(DungeonDifficulty.class);
        out.put(DungeonDifficulty.COAL_CAVERNS, build(
            DungeonDifficulty.COAL_CAVERNS,
            List.of(
                room(0, 0, -72, 9, 7, DungeonBalance.Theme.COAL_MINE, false),
                room(1, 0, -40, 11, 8, DungeonBalance.Theme.DRIPSTONE_GROTTO, false),
                room(2, -14, -6, 10, 8, DungeonBalance.Theme.MOSSY_RUINS, false),
                room(3, 8, 28, 11, 8, DungeonBalance.Theme.AMETHYST_GEODE, false),
                room(4, 0, 68, 14, 11, DungeonBalance.Theme.BOSS_ARENA, true)
            ),
            List.of(
                new Hallway(0, -40, 0, -72, false),
                new Hallway(0, -40, -14, -6, false),
                new Hallway(-14, -6, 8, 28, false),
                new Hallway(8, 28, 0, 68, true)
            )));
        out.put(DungeonDifficulty.END_CITADEL, build(
            DungeonDifficulty.END_CITADEL,
            List.of(
                room(0, 0, -82, 9, 7, DungeonBalance.Theme.END_CITY, false),
                room(1, -18, -48, 10, 8, DungeonBalance.Theme.END_CITY, false),
                room(2, 12, -14, 10, 8, DungeonBalance.Theme.END_CITY, false),
                room(3, -12, 20, 11, 8, DungeonBalance.Theme.END_CITY, false),
                room(4, 0, 64, 15, 11, DungeonBalance.Theme.END_CITY, true)
            ),
            List.of(
                new Hallway(0, -82, -18, -48, true),
                new Hallway(-18, -48, 12, -14, false),
                new Hallway(12, -14, -12, 20, true),
                new Hallway(-12, 20, 0, 64, true)
            )));
        out.put(DungeonDifficulty.HARD_DUNGEON, build(
            DungeonDifficulty.HARD_DUNGEON,
            List.of(
                room(0, 0, -92, 8, 7, DungeonBalance.Theme.ABYSS, false),
                room(1, 0, -60, 10, 8, DungeonBalance.Theme.ABYSS, false),
                room(2, -16, -26, 11, 9, DungeonBalance.Theme.ABYSS, false),
                room(3, 14, 8, 10, 8, DungeonBalance.Theme.ABYSS, false),
                room(4, 0, 42, 14, 10, DungeonBalance.Theme.ABYSS, false),
                room(5, 0, 84, 15, 12, DungeonBalance.Theme.ABYSS, true)
            ),
            List.of(
                new Hallway(0, -60, 0, -92, false),
                new Hallway(0, -60, -16, -26, false),
                new Hallway(-16, -26, 14, 8, false),
                new Hallway(14, 8, 0, 42, true),
                new Hallway(0, 42, 0, 84, false)
            )));
        out.put(DungeonDifficulty.BOSS_RUSH, build(
            DungeonDifficulty.BOSS_RUSH,
            List.of(
                room(0, 0, -22, 8, 7, DungeonBalance.Theme.ABYSS, false),
                room(1, 0, 24, 22, 22, DungeonBalance.Theme.ABYSS, true)
            ),
            List.of(new Hallway(0, -22, 0, 24, false))));
        return Collections.unmodifiableMap(out);
    }

    private static Room room(int index, int centerX, int centerZ, int halfX, int halfZ,
                             DungeonBalance.Theme theme, boolean bossRoom) {
        return new Room(index, centerX, centerZ, halfX, halfZ, theme, bossRoom);
    }

    private static Plan build(DungeonDifficulty mode, List<Room> rooms, List<Hallway> hallways) {
        Room first = rooms.get(0);
        Room boss = rooms.get(rooms.size() - 1);
        int entryX = first.centerX();
        int entryZ = first.centerZ() - first.halfZ() + 2;
        int markerX = first.centerX() + first.halfX() - 2;
        int markerZ = first.centerZ() - first.halfZ() + 2;
        int bossSpawnX = boss.centerX();
        int bossSpawnZ = boss.centerZ() + Math.min(2, boss.halfZ() - 3);
        int exitX = boss.centerX();
        int exitZ = boss.centerZ() + boss.halfZ() - 2;
        return new Plan(mode, rooms, hallways, entryX, entryZ, boss.centerX(), boss.centerZ(),
            bossSpawnX, bossSpawnZ, exitX, exitZ, markerX, markerZ);
    }
}

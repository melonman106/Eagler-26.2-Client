package com.melonman106.vbv.serverside;

import com.melonman106.vbv.serverside.protocol.DungeonBalance;
import com.melonman106.vbv.serverside.protocol.DungeonDifficulty;
import com.melonman106.vbv.serverside.protocol.DungeonLayout;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.AmethystClusterBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.WallBannerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import net.minecraft.world.phys.AABB;

/**
 * Builds and cleans one player's multi-room dungeon lane. The rooms and connecting hallways come from
 * {@link DungeonLayout}; this class turns the connected floor plan into themed shells, lights, banners and
 * clutter, and removes old mobs and dropped items before a run starts.
 */
final class DungeonArena {
    private record Palette(
        Block floorA, Block floorB, Block floorWorn, Block floorTrim, Block floorInlay,
        Block wallA, Block wallB, Block wallWorn, Block wallPillar, Block wallTrim,
        Block ceilingA, Block ceilingB, Block ceilingBeam, Block ceilingTrim) {}

    private static final Palette COAL_MINE = new Palette(
        Blocks.ANDESITE, Blocks.STONE, Blocks.COBBLESTONE, Blocks.MOSSY_COBBLESTONE, Blocks.COAL_ORE,
        Blocks.ANDESITE, Blocks.STONE, Blocks.COBBLESTONE, Blocks.OAK_WOOD, Blocks.MOSSY_COBBLESTONE,
        Blocks.ANDESITE, Blocks.STONE, Blocks.OAK_WOOD, Blocks.COBBLESTONE);

    private static final Palette AZALEA_LAKE = new Palette(
        Blocks.MOSS_BLOCK, Blocks.ROOTED_DIRT, Blocks.ANDESITE, Blocks.MOSSY_COBBLESTONE, Blocks.STONE,
        Blocks.STONE, Blocks.MOSSY_COBBLESTONE, Blocks.ANDESITE, Blocks.OAK_WOOD, Blocks.MOSS_BLOCK,
        Blocks.STONE, Blocks.ANDESITE, Blocks.OAK_WOOD, Blocks.MOSSY_COBBLESTONE);

    private static final Palette MOSSY_RUINS = new Palette(
        Blocks.MOSSY_STONE_BRICKS, Blocks.STONE_BRICKS, Blocks.CRACKED_STONE_BRICKS, Blocks.CONCRETE.lightGray(),
        Blocks.MOSSY_COBBLESTONE,
        Blocks.MOSSY_STONE_BRICKS, Blocks.STONE_BRICKS, Blocks.CRACKED_STONE_BRICKS, Blocks.STONE_BRICKS,
        Blocks.CONCRETE.lightGray(),
        Blocks.STONE_BRICKS, Blocks.MOSSY_STONE_BRICKS, Blocks.CRACKED_STONE_BRICKS, Blocks.CONCRETE.lightGray());

    private static final Palette DRIPSTONE_GROTTO = new Palette(
        Blocks.DYED_TERRACOTTA.lightGray(), Blocks.DRIPSTONE_BLOCK, Blocks.PACKED_MUD, Blocks.STONE, Blocks.ANDESITE,
        Blocks.DYED_TERRACOTTA.lightGray(), Blocks.STONE, Blocks.DRIPSTONE_BLOCK, Blocks.DRIPSTONE_BLOCK, Blocks.PACKED_MUD,
        Blocks.DYED_TERRACOTTA.lightGray(), Blocks.STONE, Blocks.DRIPSTONE_BLOCK, Blocks.ANDESITE);

    private static final Palette MUSHROOM_HOLLOW = new Palette(
        Blocks.PACKED_MUD, Blocks.ROOTED_DIRT, Blocks.COARSE_DIRT, Blocks.DYED_TERRACOTTA.lightGray(),
        Blocks.BROWN_MUSHROOM_BLOCK,
        Blocks.PACKED_MUD, Blocks.BROWN_MUSHROOM_BLOCK, Blocks.DYED_TERRACOTTA.lightGray(), Blocks.DRIPSTONE_BLOCK,
        Blocks.DYED_TERRACOTTA.lightGray(),
        Blocks.PACKED_MUD, Blocks.BROWN_MUSHROOM_BLOCK, Blocks.DRIPSTONE_BLOCK, Blocks.DYED_TERRACOTTA.lightGray());

    private static final Palette DEEPSLATE_MINE = new Palette(
        Blocks.DEEPSLATE, Blocks.COBBLED_DEEPSLATE, Blocks.DEEPSLATE_COAL_ORE, Blocks.SMOOTH_BASALT, Blocks.TUFF,
        Blocks.DEEPSLATE, Blocks.COBBLED_DEEPSLATE, Blocks.TUFF, Blocks.SMOOTH_BASALT, Blocks.TUFF,
        Blocks.DEEPSLATE, Blocks.COBBLED_DEEPSLATE, Blocks.SMOOTH_BASALT, Blocks.TUFF);

    private static final Palette AMETHYST_GEODE = new Palette(
        Blocks.AMETHYST_BLOCK, Blocks.DEEPSLATE, Blocks.COBBLED_DEEPSLATE, Blocks.SMOOTH_BASALT, Blocks.AMETHYST_BLOCK,
        Blocks.DEEPSLATE, Blocks.AMETHYST_BLOCK, Blocks.COBBLED_DEEPSLATE, Blocks.AMETHYST_BLOCK, Blocks.SMOOTH_BASALT,
        Blocks.AMETHYST_BLOCK, Blocks.DEEPSLATE, Blocks.TUFF, Blocks.SMOOTH_BASALT);

    private static final Palette BASALT_CAVERN = new Palette(
        Blocks.SMOOTH_BASALT, Blocks.TUFF, Blocks.COBBLED_DEEPSLATE, Blocks.DEEPSLATE, Blocks.TUFF,
        Blocks.SMOOTH_BASALT, Blocks.TUFF, Blocks.DEEPSLATE, Blocks.COBBLED_DEEPSLATE, Blocks.TUFF,
        Blocks.SMOOTH_BASALT, Blocks.BLACKSTONE, Blocks.TUFF, Blocks.COBBLED_DEEPSLATE);

    private static final Palette RUINED_STOREHOUSE = new Palette(
        Blocks.STONE_BRICKS, Blocks.CONCRETE.lightGray(), Blocks.CRACKED_STONE_BRICKS, Blocks.SPRUCE_PLANKS,
        Blocks.MOSSY_STONE_BRICKS,
        Blocks.MOSSY_STONE_BRICKS, Blocks.STONE_BRICKS, Blocks.CRACKED_STONE_BRICKS, Blocks.STONE_BRICKS,
        Blocks.CONCRETE.lightGray(),
        Blocks.STONE_BRICKS, Blocks.SPRUCE_PLANKS, Blocks.OAK_WOOD, Blocks.CONCRETE.lightGray());

    private static final Palette BOSS_ARENA = new Palette(
        Blocks.DEEPSLATE, Blocks.COBBLED_DEEPSLATE, Blocks.TUFF, Blocks.SMOOTH_BASALT, Blocks.AMETHYST_BLOCK,
        Blocks.DEEPSLATE, Blocks.COBBLED_DEEPSLATE, Blocks.SMOOTH_BASALT, Blocks.AMETHYST_BLOCK, Blocks.TUFF,
        Blocks.DEEPSLATE, Blocks.COBBLED_DEEPSLATE, Blocks.SMOOTH_BASALT, Blocks.TUFF);

    private static final Palette END_CITY = new Palette(
        Blocks.END_STONE_BRICKS, Blocks.END_STONE, Blocks.PURPUR_BLOCK, Blocks.PURPUR_PILLAR, Blocks.CONCRETE.magenta(),
        Blocks.END_STONE_BRICKS, Blocks.PURPUR_BLOCK, Blocks.END_STONE, Blocks.PURPUR_PILLAR, Blocks.OBSIDIAN,
        Blocks.END_STONE_BRICKS, Blocks.PURPUR_BLOCK, Blocks.PURPUR_PILLAR, Blocks.OBSIDIAN);

    private static final Palette ABYSS = new Palette(
        Blocks.DEEPSLATE_TILES, Blocks.BLACKSTONE, Blocks.SCULK, Blocks.POLISHED_BLACKSTONE_BRICKS, Blocks.AMETHYST_BLOCK,
        Blocks.DEEPSLATE_TILES, Blocks.BLACKSTONE, Blocks.CRYING_OBSIDIAN, Blocks.POLISHED_BLACKSTONE_BRICKS, Blocks.OBSIDIAN,
        Blocks.DEEPSLATE_TILES, Blocks.BLACKSTONE, Blocks.POLISHED_BLACKSTONE_BRICKS, Blocks.OBSIDIAN);

    private DungeonArena() {}

    // ---- lane preparation, cleaning and build checks ----

    /** Loads every chunk of the lane's dungeon area. */
    static void loadLane(ServerLevel level, int originX) {
        int minChunkX = (originX - DungeonLayout.LANE_HALF_WIDTH - 1) >> 4;
        int maxChunkX = (originX + DungeonLayout.LANE_HALF_WIDTH + 1) >> 4;
        int minChunkZ = (DungeonLayout.LANE_MIN_Z - 1) >> 4;
        int maxChunkZ = (DungeonLayout.LANE_MAX_Z + 1) >> 4;
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) level.getChunk(chunkX, chunkZ);
        }
    }

    private static AABB laneBox(int originX) {
        // Every height is covered so flying or knocked-up mobs in the lane are removed too.
        return new AABB(originX - DungeonLayout.LANE_HALF_WIDTH + 0.5, -64.0,
            DungeonLayout.LANE_MIN_Z + 0.5, originX + DungeonLayout.LANE_HALF_WIDTH + 0.5,
            320.0, DungeonLayout.LANE_MAX_Z + 0.5);
    }

    /**
     * Kills every non-player mob in the player's lane before a run starts, so no mob from an earlier run or a broken
     * session can be left behind. Items and experience orbs in the lane are removed too.
     */
    static void clearLaneBeforeEntry(ServerLevel level, int originX) {
        loadLane(level, originX);
        clearLaneMobs(level, originX);
        clearDroppedItems(level, originX);
    }

    /** Kills every non-player mob in one lane without loading chunks, for run cleanup. */
    static void clearLaneMobs(ServerLevel level, int originX) {
        AABB box = laneBox(originX);
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class, box, e -> !(e instanceof Player))) {
            entity.discard();
        }
    }

    /** Removes every dropped item and experience orb from one lane. */
    static void clearDroppedItems(ServerLevel level, int originX) {
        AABB box = laneBox(originX);
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, box)) item.discard();
        for (ExperienceOrb orb : level.getEntitiesOfClass(ExperienceOrb.class, box)) orb.discard();
    }

    /** The unique floor marker block for each difficulty, used to check whether the right dungeon is built. */
    private static Block markerBlock(DungeonDifficulty mode) {
        return switch (mode) {
            case COAL_CAVERNS -> Blocks.COAL_BLOCK;
            case END_CITADEL -> Blocks.GOLD_BLOCK;
            case HARD_DUNGEON -> Blocks.SCULK_CATALYST;
            case BOSS_RUSH -> Blocks.CRYING_OBSIDIAN;
        };
    }

    private static boolean isBuilt(ServerLevel level, int originX, DungeonDifficulty mode, DungeonLayout.Plan plan) {
        BlockPos entry = new BlockPos(originX + plan.entryX(), DungeonLayout.FLOOR_Y, plan.entryZ());
        BlockPos marker = new BlockPos(originX + plan.markerX(), DungeonLayout.FLOOR_Y, plan.markerZ());
        BlockPos bossCenter = new BlockPos(originX + plan.bossX(), DungeonLayout.FLOOR_Y, plan.bossZ());
        Palette bossPalette = palette(plan.bossRoom().theme());
        return level.getBlockState(entry).is(Blocks.SEA_LANTERN)
            && level.getBlockState(marker).is(markerBlock(mode))
            && level.getBlockState(bossCenter).is(bossPalette.floorInlay());
    }

    /**
     * Builds this difficulty's connected dungeon in the lane when it is missing or belongs to another difficulty.
     * The exit pad is reset to locked. Returns true when the dungeon was rebuilt.
     */
    static boolean ensureDungeon(ServerLevel level, int originX, DungeonDifficulty mode) {
        DungeonLayout.Plan plan = DungeonLayout.plan(mode);
        loadLane(level, originX);
        boolean rebuilt = !isBuilt(level, originX, mode, plan);
        if (rebuilt) build(level, originX, mode, plan);
        setExitPad(level, originX, plan, false);
        return rebuilt;
    }

    private static void build(ServerLevel level, int originX, DungeonDifficulty mode, DungeonLayout.Plan plan) {
        clearLaneArea(level, originX);
        buildShell(level, originX, plan);
        // Entry pad, rebuild marker and exit pad sit on top of the shell floor.
        placeEntryPad(level, originX, plan);
        set(level, originX, plan.markerX(), DungeonLayout.FLOOR_Y, plan.markerZ(),
            markerBlock(mode).defaultBlockState());
        setExitPad(level, originX, plan, false);
        decorateRooms(level, originX, plan);
        decorateHallways(level, originX, plan);
    }

    private static void clearLaneArea(ServerLevel level, int originX) {
        BlockState air = Blocks.AIR.defaultBlockState();
        for (int dx = -DungeonLayout.LANE_HALF_WIDTH; dx <= DungeonLayout.LANE_HALF_WIDTH; dx++) {
            for (int dz = DungeonLayout.LANE_MIN_Z; dz <= DungeonLayout.LANE_MAX_Z; dz++) {
                for (int y = DungeonLayout.FLOOR_Y; y <= DungeonLayout.CEILING_Y; y++) {
                    BlockPos pos = new BlockPos(originX + dx, y, dz);
                    if (!level.getBlockState(pos).isAir()) level.setBlock(pos, air, Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    private static void buildShell(ServerLevel level, int originX, DungeonLayout.Plan plan) {
        BlockState air = Blocks.AIR.defaultBlockState();
        for (int dx = plan.minX(); dx <= plan.maxX(); dx++) {
            for (int dz = plan.minZ(); dz <= plan.maxZ(); dz++) {
                if (!plan.isFootprint(dx, dz)) continue;
                boolean inside = plan.isInside(dx, dz);
                Palette pal = palette(plan.themeAt(dx, dz));
                if (inside) {
                    level.setBlock(new BlockPos(originX + dx, DungeonLayout.FLOOR_Y, dz),
                        floorState(pal, dx, dz, plan), Block.UPDATE_CLIENTS);
                    level.setBlock(new BlockPos(originX + dx, DungeonLayout.CEILING_Y, dz),
                        ceilingState(pal, dx, dz, plan), Block.UPDATE_CLIENTS);
                    for (int y = DungeonLayout.FEET_Y; y <= DungeonLayout.ROOM_TOP_Y; y++) {
                        BlockPos pos = new BlockPos(originX + dx, y, dz);
                        if (!level.getBlockState(pos).isAir()) level.setBlock(pos, air, Block.UPDATE_CLIENTS);
                    }
                } else {
                    level.setBlock(new BlockPos(originX + dx, DungeonLayout.FLOOR_Y, dz),
                        pal.floorTrim().defaultBlockState(), Block.UPDATE_CLIENTS);
                    level.setBlock(new BlockPos(originX + dx, DungeonLayout.CEILING_Y, dz),
                        pal.ceilingTrim().defaultBlockState(), Block.UPDATE_CLIENTS);
                    for (int y = DungeonLayout.FEET_Y; y <= DungeonLayout.ROOM_TOP_Y; y++) {
                        level.setBlock(new BlockPos(originX + dx, y, dz), wallState(pal, dx, y, dz), Block.UPDATE_CLIENTS);
                    }
                }
            }
        }
    }

    private static BlockState floorState(Palette pal, int dx, int dz, DungeonLayout.Plan plan) {
        DungeonLayout.Room room = plan.roomAt(dx, dz);
        if (Math.floorMod(dx * 31 + dz * 17, 100) < 7) return pal.floorWorn().defaultBlockState();
        if (room != null) {
            int rx = dx - room.centerX();
            int rz = dz - room.centerZ();
            if (rx == 0 && rz == 0) return pal.floorInlay().defaultBlockState();
            if (Math.abs(rx) == Math.abs(rz) && Math.abs(rx) >= 1 && Math.abs(rx) <= 4) {
                return pal.floorInlay().defaultBlockState();
            }
            if ((Math.abs(rx) == 3 || Math.abs(rz) == 3) && (rx == 0 || rz == 0)) {
                return pal.floorInlay().defaultBlockState();
            }
        }
        Block block = Math.floorMod(dx + dz, 2) == 0 ? pal.floorA() : pal.floorB();
        return block.defaultBlockState();
    }

    private static BlockState wallState(Palette pal, int dx, int y, int dz) {
        if (y == DungeonLayout.FEET_Y || y == DungeonLayout.ROOM_TOP_Y || y == DungeonLayout.ROOM_TOP_Y - 1) {
            return pal.wallTrim().defaultBlockState();
        }
        if (Math.floorMod(dx * 3 + dz * 5, 9) == 0) return pal.wallPillar().defaultBlockState();
        int h = Math.floorMod(dx * 31 + dz * 17 + y * 7, 100);
        Block block = h < 28 ? pal.wallA() : h < 46 ? pal.wallWorn() : pal.wallB();
        return block.defaultBlockState();
    }

    private static BlockState ceilingState(Palette pal, int dx, int dz, DungeonLayout.Plan plan) {
        DungeonLayout.Room room = plan.roomAt(dx, dz);
        if (room != null) {
            int rx = dx - room.centerX();
            int rz = dz - room.centerZ();
            if (Math.abs(rx) == 6 || Math.abs(rz) == 6 || rx == 0 || rz == 0) {
                return pal.ceilingBeam().defaultBlockState();
            }
        } else if (Math.floorMod(dx * 7 + dz * 11, 9) == 0) {
            return pal.ceilingBeam().defaultBlockState();
        }
        Block block = Math.floorMod(dx + dz, 2) == 0 ? pal.ceilingA() : pal.ceilingB();
        return block.defaultBlockState();
    }

    private static void placeEntryPad(ServerLevel level, int originX, DungeonLayout.Plan plan) {
        for (int dx = -1; dx <= 1; dx++) {
            level.setBlock(new BlockPos(originX + plan.entryX() + dx, DungeonLayout.FLOOR_Y, plan.entryZ()),
                Blocks.SEA_LANTERN.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    // ---- room and hallway dressing ----

    private static void decorateRooms(ServerLevel level, int originX, DungeonLayout.Plan plan) {
        for (DungeonLayout.Room room : plan.rooms()) decorateRoom(level, originX, plan, room);
    }

    private static void decorateRoom(ServerLevel level, int originX, DungeonLayout.Plan plan, DungeonLayout.Room room) {
        DungeonBalance.Theme theme = room.theme();
        Palette pal = palette(theme);
        int cx = room.centerX();
        int cz = room.centerZ();
        int hx = room.halfX();
        int hz = room.halfZ();
        int feet = DungeonLayout.FEET_Y;

        carpetRunner(level, originX, plan, cx, cz, hz, runnerColor(theme));
        cornerColumns(level, originX, plan, room, pal, theme);
        themeFeatures(level, originX, plan, room, pal, theme);
        wallBanners(level, originX, plan, room, theme);
        hangingRoomLights(level, originX, plan, room, theme);
        highCobwebs(level, originX, plan, room, theme);

        // A low central floor inlay is already part of the shell; here we add small edge clutter.
        int[][] clutter = {{-hx + 2, 0}, {hx - 2, 0}, {0, -hz + 2}, {0, hz - 2}};
        for (int[] p : clutter) {
            if (theme == DungeonBalance.Theme.END_CITY) {
                prop(level, originX, plan, cx + p[0], feet, cz + p[1], Blocks.PURPUR_SLAB.defaultBlockState());
            } else if (theme == DungeonBalance.Theme.ABYSS) {
                prop(level, originX, plan, cx + p[0], feet, cz + p[1], Blocks.POLISHED_BLACKSTONE.defaultBlockState());
            } else if (theme == DungeonBalance.Theme.DEEPSLATE_MINE && Math.floorMod(cx + p[0] + cz + p[1], 2) == 0) {
                prop(level, originX, plan, cx + p[0], feet, cz + p[1], Blocks.BARREL.defaultBlockState());
            }
        }
    }

    private static void cornerColumns(ServerLevel level, int originX, DungeonLayout.Plan plan, DungeonLayout.Room room,
                                      Palette pal, DungeonBalance.Theme theme) {
        int cx = room.centerX();
        int cz = room.centerZ();
        int dxOff = Math.max(3, room.halfX() - 2);
        int dzOff = Math.max(3, room.halfZ() - 2);
        for (int sx : new int[] {-1, 1}) {
            for (int sz : new int[] {-1, 1}) {
                int dx = cx + sx * dxOff;
                int dz = cz + sz * dzOff;
                int height = room.bossRoom() ? 4 : 2;
                for (int i = 0; i < height; i++) {
                    Block block = switch (theme) {
                        case COAL_MINE, DEEPSLATE_MINE -> Blocks.OAK_LOG;
                        case DRIPSTONE_GROTTO -> Blocks.DRIPSTONE_BLOCK;
                        case MOSSY_RUINS -> i == 0 ? Blocks.STONE_BRICKS : Blocks.MOSSY_STONE_BRICKS;
                        case AMETHYST_GEODE, BOSS_ARENA -> i == 0 ? Blocks.DEEPSLATE : Blocks.AMETHYST_BLOCK;
                        case END_CITY -> Blocks.PURPUR_PILLAR;
                        case ABYSS -> Blocks.POLISHED_BLACKSTONE_BRICKS;
                        default -> pal.wallPillar();
                    };
                    prop(level, originX, plan, dx, DungeonLayout.FEET_Y + i, dz, block.defaultBlockState());
                }
                int topY = DungeonLayout.FEET_Y + height;
                BlockState top = switch (theme) {
                    case AMETHYST_GEODE, BOSS_ARENA -> amethyst(Direction.UP);
                    case END_CITY -> Blocks.END_ROD.defaultBlockState();
                    case ABYSS -> hangingLanternState(true);
                    default -> lantern();
                };
                prop(level, originX, plan, dx, topY, dz, top);
            }
        }
    }

    private static void themeFeatures(ServerLevel level, int originX, DungeonLayout.Plan plan, DungeonLayout.Room room,
                                      Palette pal, DungeonBalance.Theme theme) {
        int cx = room.centerX();
        int cz = room.centerZ();
        int hx = room.halfX();
        int hz = room.halfZ();
        int feet = DungeonLayout.FEET_Y;
        switch (theme) {
            case COAL_MINE, MOSSY_RUINS, DEEPSLATE_MINE -> {
                // Mine supports, rails and working clutter along the room edges.
                for (int[] p : new int[][] {{-hx + 3, -2}, {-hx + 3, 2}, {hx - 3, -2}, {hx - 3, 2}}) {
                    prop(level, originX, plan, cx + p[0], feet, cz + p[1],
                        Blocks.OAK_FENCE.defaultBlockState());
                    prop(level, originX, plan, cx + p[0], feet + 1, cz + p[1], lantern());
                }
                if (theme == DungeonBalance.Theme.COAL_MINE) {
                    for (int dz = -Math.max(2, hz - 4); dz <= Math.max(2, hz - 4); dz++) {
                        prop(level, originX, plan, cx + hx - 3, feet, cz + dz, Blocks.RAIL.defaultBlockState());
                    }
                    prop(level, originX, plan, cx - hx + 4, feet, cz + hz - 4, Blocks.BARREL.defaultBlockState());
                    prop(level, originX, plan, cx - hx + 4, feet, cz - hz + 4, Blocks.CHEST.defaultBlockState());
                } else if (theme == DungeonBalance.Theme.MOSSY_RUINS) {
                    prop(level, originX, plan, cx - hx + 4, feet, cz + hz - 4, Blocks.MOSS_CARPET.defaultBlockState());
                    prop(level, originX, plan, cx + hx - 4, feet, cz - hz + 4, Blocks.MOSS_CARPET.defaultBlockState());
                    prop(level, originX, plan, cx + hx - 4, feet, cz + hz - 4, Blocks.LECTERN.defaultBlockState());
                } else {
                    prop(level, originX, plan, cx - hx + 4, feet, cz + hz - 4, Blocks.BARREL.defaultBlockState());
                    prop(level, originX, plan, cx + hx - 4, feet, cz - hz + 4, Blocks.FURNACE.defaultBlockState());
                    prop(level, originX, plan, cx + hx - 5, feet, cz - hz + 4, Blocks.CRAFTING_TABLE.defaultBlockState());
                }
            }
            case DRIPSTONE_GROTTO -> {
                for (int[] p : new int[][] {{-hx + 4, 0}, {hx - 4, 0}, {0, -hz + 4}, {0, hz - 4},
                    {-hx + 5, -hz + 5}, {hx - 5, hz - 5}}) {
                    prop(level, originX, plan, cx + p[0], feet, cz + p[1], dripstone(Direction.UP));
                    prop(level, originX, plan, cx + p[0], DungeonLayout.ROOM_TOP_Y, cz + p[1], dripstone(Direction.DOWN));
                }
                prop(level, originX, plan, cx - hx + 4, feet, cz + hz - 4, Blocks.BARREL.defaultBlockState());
                prop(level, originX, plan, cx + hx - 4, feet, cz - hz + 4, Blocks.CHEST.defaultBlockState());
            }
            case AMETHYST_GEODE, BOSS_ARENA -> {
                for (int[] p : new int[][] {{-hx + 4, 0}, {hx - 4, 0}, {0, -hz + 4}, {0, hz - 4},
                    {-hx + 5, -3}, {hx - 5, 3}, {-hx + 5, 3}, {hx - 5, -3}}) {
                    prop(level, originX, plan, cx + p[0], feet, cz + p[1], amethyst(Direction.UP));
                    prop(level, originX, plan, cx + p[0], DungeonLayout.ROOM_TOP_Y, cz + p[1], amethyst(Direction.DOWN));
                }
                for (int[] p : new int[][] {{-hx + 6, -hz + 6}, {hx - 6, hz - 6}}) {
                    prop(level, originX, plan, cx + p[0], feet, cz + p[1], Blocks.AMETHYST_BLOCK.defaultBlockState());
                    prop(level, originX, plan, cx + p[0], feet + 1, cz + p[1], amethyst(Direction.UP));
                }
            }
            case END_CITY -> {
                for (int[] p : new int[][] {{-hx + 4, -hz + 4}, {hx - 4, hz - 4}, {-hx + 4, hz - 4}, {hx - 4, -hz + 4}}) {
                    prop(level, originX, plan, cx + p[0], feet, cz + p[1],
                        Math.floorMod(p[0] + p[1], 2) == 0 ? Blocks.CHORUS_PLANT.defaultBlockState()
                            : Blocks.CHORUS_FLOWER.defaultBlockState());
                }
                for (int[] p : new int[][] {{-hx + 3, 0}, {hx - 3, 0}, {0, -hz + 3}, {0, hz - 3}}) {
                    prop(level, originX, plan, cx + p[0], feet, cz + p[1], Blocks.ENDER_CHEST.defaultBlockState());
                }
                for (int[] p : new int[][] {{-3, -hz + 3}, {3, hz - 3}}) {
                    prop(level, originX, plan, cx + p[0], DungeonLayout.ROOM_TOP_Y, cz + p[1],
                        Blocks.END_ROD.defaultBlockState());
                    prop(level, originX, plan, cx + p[0], DungeonLayout.ROOM_TOP_Y - 1, cz + p[1],
                        Blocks.END_ROD.defaultBlockState());
                }
            }
            case ABYSS -> {
                for (int[] p : new int[][] {{-hx + 4, -hz + 4}, {hx - 4, hz - 4}, {-hx + 4, hz - 4}, {hx - 4, -hz + 4}}) {
                    prop(level, originX, plan, cx + p[0], feet, cz + p[1], Blocks.SCULK.defaultBlockState());
                }
                for (int[] p : new int[][] {{-hx + 5, 0}, {hx - 5, 0}, {0, -hz + 5}, {0, hz - 5}}) {
                    prop(level, originX, plan, cx + p[0], feet, cz + p[1],
                        Math.floorMod(p[0] + p[1], 2) == 0 ? Blocks.CRYING_OBSIDIAN.defaultBlockState()
                            : Blocks.SCULK_CATALYST.defaultBlockState());
                }
                for (int[] p : new int[][] {{-3, -hz + 4}, {3, hz - 4}, {-hx + 4, -3}, {hx - 4, 3}}) {
                    prop(level, originX, plan, cx + p[0], feet, cz + p[1], Blocks.CHISELED_POLISHED_BLACKSTONE.defaultBlockState());
                    prop(level, originX, plan, cx + p[0], feet + 1, cz + p[1], Blocks.SOUL_LANTERN.defaultBlockState());
                }
                // A few sculk veins on the floor edges tie the Abyss palette together.
                prop(level, originX, plan, cx - hx + 3, feet, cz, Blocks.SCULK_VEIN.defaultBlockState());
                prop(level, originX, plan, cx + hx - 3, feet, cz, Blocks.SCULK_VEIN.defaultBlockState());
            }
            default -> {
                for (int[] p : new int[][] {{-hx + 4, 0}, {hx - 4, 0}}) {
                    prop(level, originX, plan, cx + p[0], feet, cz + p[1], pal.wallTrim().defaultBlockState());
                }
            }
        }
    }

    private static void wallBanners(ServerLevel level, int originX, DungeonLayout.Plan plan, DungeonLayout.Room room,
                                    DungeonBalance.Theme theme) {
        for (int sign : new int[] {-1, 1}) {
            int dz = room.centerZ() + sign * Math.max(2, room.halfZ() / 2);
            for (int side : new int[] {-1, 1}) wallBannerAt(level, originX, plan, room, side, dz, theme, sign);
        }
    }

    private static void wallBannerAt(ServerLevel level, int originX, DungeonLayout.Plan plan, DungeonLayout.Room room,
                                     int side, int dz, DungeonBalance.Theme theme, int index) {
        int x = room.centerX();
        int dir = side;
        // Walk from the room centre to the wall at this row, then place a banner in the last interior cell.
        int wx = x;
        while (plan.isInside(wx + dir, dz) && Math.abs(wx + dir - room.centerX()) <= room.halfX() + 1) wx += dir;
        int wallX = wx + dir;
        if (!plan.isWall(wallX, dz)) return;
        Direction facing;
        if (dir > 0) facing = Direction.WEST;
        else facing = Direction.EAST;
        int bannerX = wallX - dir;
        if (!plan.isInside(bannerX, dz) || plan.protectedFloor(bannerX, dz)) return;
        Block banner = switch (theme) {
            case COAL_MINE, DEEPSLATE_MINE -> index > 0 ? Blocks.WALL_BANNER.brown() : Blocks.WALL_BANNER.gray();
            case MOSSY_RUINS -> Blocks.WALL_BANNER.green();
            case END_CITY -> index > 0 ? Blocks.WALL_BANNER.magenta() : Blocks.WALL_BANNER.black();
            case ABYSS -> index > 0 ? Blocks.WALL_BANNER.purple() : Blocks.WALL_BANNER.black();
            default -> Blocks.WALL_BANNER.brown();
        };
        BlockPos pos = new BlockPos(originX + bannerX, 67, dz);
        if (!level.getBlockState(pos).isAir() || !level.getBlockState(pos.below()).isAir()) return;
        level.setBlock(pos, banner.defaultBlockState().setValue(WallBannerBlock.FACING, facing), Block.UPDATE_CLIENTS);
    }

    private static void hangingRoomLights(ServerLevel level, int originX, DungeonLayout.Plan plan, DungeonLayout.Room room,
                                          DungeonBalance.Theme theme) {
        int cx = room.centerX();
        int cz = room.centerZ();
        int ox = Math.max(2, room.halfX() / 2);
        int oz = Math.max(2, room.halfZ() / 2);
        boolean soul = theme == DungeonBalance.Theme.ABYSS || theme == DungeonBalance.Theme.DEEPSLATE_MINE
            || theme == DungeonBalance.Theme.AMETHYST_GEODE || theme == DungeonBalance.Theme.BOSS_ARENA;
        for (int[] p : new int[][] {{-ox, -oz}, {ox, oz}, {-ox, oz}, {ox, -oz}}) {
            int dx = cx + p[0];
            int dz = cz + p[1];
            if (theme == DungeonBalance.Theme.END_CITY) {
                if (prop(level, originX, plan, dx, DungeonLayout.ROOM_TOP_Y, dz, Blocks.IRON_CHAIN.defaultBlockState())) {
                    prop(level, originX, plan, dx, DungeonLayout.ROOM_TOP_Y - 1, dz, Blocks.END_ROD.defaultBlockState());
                }
            } else {
                hangingLantern(level, originX, plan, dx, dz, soul, theme);
            }
        }
    }

    private static void highCobwebs(ServerLevel level, int originX, DungeonLayout.Plan plan, DungeonLayout.Room room,
                                    DungeonBalance.Theme theme) {
        if (theme == DungeonBalance.Theme.END_CITY || theme == DungeonBalance.Theme.ABYSS) return;
        int cx = room.centerX();
        int cz = room.centerZ();
        int dx = room.halfX() - 2;
        int dz = room.halfZ() - 2;
        for (int[] p : new int[][] {{-dx, -dz}, {dx, dz}}) {
            prop(level, originX, plan, cx + p[0], 68, cz + p[1], Blocks.COBWEB.defaultBlockState());
        }
    }

    private static void decorateHallways(ServerLevel level, int originX, DungeonLayout.Plan plan) {
        for (DungeonLayout.Hallway hall : plan.hallways()) {
            List<int[]> path = corridorCentreLine(hall);
            for (int i = 0; i < path.size(); i++) {
                if (i % 8 != 4) continue;
                int dx = path.get(i)[0];
                int dz = path.get(i)[1];
                if (plan.roomAt(dx, dz) != null || !plan.isInside(dx, dz)) continue;
                DungeonBalance.Theme theme = plan.difficulty().hallTheme();
                if (theme == DungeonBalance.Theme.END_CITY) {
                    if (prop(level, originX, plan, dx, DungeonLayout.ROOM_TOP_Y, dz, Blocks.IRON_CHAIN.defaultBlockState())) {
                        prop(level, originX, plan, dx, DungeonLayout.ROOM_TOP_Y - 1, dz, Blocks.END_ROD.defaultBlockState());
                    }
                } else {
                    boolean soul = theme == DungeonBalance.Theme.ABYSS;
                    hangingLantern(level, originX, plan, dx, dz, soul, theme);
                }
            }
        }
    }

    /** Centre-line cells of a hallway from its start room to its end room, including the L turn. */
    private static List<int[]> corridorCentreLine(DungeonLayout.Hallway hall) {
        java.util.ArrayList<int[]> out = new java.util.ArrayList<>();
        int fx = hall.fromX();
        int fz = hall.fromZ();
        int tx = hall.toX();
        int tz = hall.toZ();
        if (fx == tx) {
            int step = tz >= fz ? 1 : -1;
            for (int z = fz; z != tz + step; z += step) out.add(new int[] {fx, z});
        } else if (fz == tz) {
            int step = tx >= fx ? 1 : -1;
            for (int x = fx; x != tx + step; x += step) out.add(new int[] {x, fz});
        } else if (hall.xFirst()) {
            int stepX = tx >= fx ? 1 : -1;
            for (int x = fx; x != tx + stepX; x += stepX) out.add(new int[] {x, fz});
            int stepZ = tz >= fz ? 1 : -1;
            for (int z = fz + stepZ; z != tz + stepZ; z += stepZ) out.add(new int[] {tx, z});
        } else {
            int stepZ = tz >= fz ? 1 : -1;
            for (int z = fz; z != tz + stepZ; z += stepZ) out.add(new int[] {fx, z});
            int stepX = tx >= fx ? 1 : -1;
            for (int x = fx + stepX; x != tx + stepX; x += stepX) out.add(new int[] {x, tz});
        }
        return out;
    }

    private static void hangingLantern(ServerLevel level, int originX, DungeonLayout.Plan plan, int dx, int dz,
                                       boolean soul, DungeonBalance.Theme theme) {
        if (theme == DungeonBalance.Theme.AZALEA_LAKE) return;
        if (!prop(level, originX, plan, dx, DungeonLayout.ROOM_TOP_Y, dz, Blocks.IRON_CHAIN.defaultBlockState())) return;
        prop(level, originX, plan, dx, DungeonLayout.ROOM_TOP_Y - 1, dz, hangingLanternState(soul));
    }

    private static BlockState hangingLanternState(boolean soul) {
        Block lamp = soul ? Blocks.SOUL_LANTERN : Blocks.LANTERN;
        return lamp.defaultBlockState().setValue(LanternBlock.HANGING, true);
    }

    private static BlockState runnerColor(DungeonBalance.Theme theme) {
        return switch (theme) {
            case COAL_MINE, RUINED_STOREHOUSE -> Blocks.CARPET.brown().defaultBlockState();
            case MOSSY_RUINS -> Blocks.CARPET.green().defaultBlockState();
            case DEEPSLATE_MINE -> Blocks.CARPET.gray().defaultBlockState();
            case END_CITY -> Blocks.CARPET.magenta().defaultBlockState();
            case AMETHYST_GEODE, BOSS_ARENA, ABYSS -> Blocks.CARPET.purple().defaultBlockState();
            default -> Blocks.CARPET.black().defaultBlockState();
        };
    }

    private static void carpetRunner(ServerLevel level, int originX, DungeonLayout.Plan plan, int cx, int cz,
                                     int hz, BlockState state) {
        for (int dz = cz - hz + 3; dz <= cz + hz - 3; dz++) {
            carpet(level, originX, plan, cx, dz, state);
        }
    }

    private static void carpet(ServerLevel level, int originX, DungeonLayout.Plan plan, int dx, int dz,
                               BlockState state) {
        if (!plan.isInside(dx, dz) || plan.protectedFloor(dx, dz) || nearPad(plan, dx, dz)) return;
        BlockPos pos = new BlockPos(originX + dx, DungeonLayout.FEET_Y, dz);
        if (!level.getBlockState(pos).isAir()) return;
        level.setBlock(pos, state, Block.UPDATE_CLIENTS);
    }

    private static boolean nearPad(DungeonLayout.Plan plan, int dx, int dz) {
        if (Math.abs(dx - plan.entryX()) <= 2 && Math.abs(dz - plan.entryZ()) <= 2) return true;
        if (Math.abs(dx - plan.bossSpawnX()) <= 2 && Math.abs(dz - plan.bossSpawnZ()) <= 2) return true;
        return Math.abs(dx - plan.exitX()) <= 2 && Math.abs(dz - plan.exitZ()) <= 2;
    }

    private static boolean prop(ServerLevel level, int originX, DungeonLayout.Plan plan, int dx, int dy, int dz,
                                BlockState state) {
        if (!plan.isInside(dx, dz)) return false;
        if (dy <= DungeonLayout.FEET_Y + 1 && (plan.protectedFloor(dx, dz) || nearPad(plan, dx, dz))) return false;
        BlockPos pos = new BlockPos(originX + dx, dy, dz);
        if (!level.getBlockState(pos).isAir()) return false;
        level.setBlock(pos, state, Block.UPDATE_CLIENTS);
        return true;
    }

    /** True when a mob can stand at this spot: interior floor, free feet and head space. */
    static boolean openSpawnSpace(ServerLevel level, BlockPos feet, DungeonLayout.Plan plan, int originX) {
        int dx = feet.getX() - originX;
        int dz = feet.getZ();
        if (!plan.isInside(dx, dz)) return false;
        if (feet.getY() != DungeonLayout.FEET_Y) return false;
        if (!level.getBlockState(feet).isAir() || !level.getBlockState(feet.above()).isAir()) return false;
        return !level.getBlockState(feet.below()).isAir();
    }

    // ---- exit pad ----

    /** Turns the three-block exit pad in the boss room gold once the dungeon is cleared. */
    static void setExitPad(ServerLevel level, int originX, DungeonLayout.Plan plan, boolean open) {
        BlockState state = (open ? Blocks.GOLD_BLOCK : Blocks.REDSTONE_BLOCK).defaultBlockState();
        for (int dx = -1; dx <= 1; dx++) {
            level.setBlock(new BlockPos(originX + plan.exitX() + dx, DungeonLayout.FLOOR_Y, plan.exitZ()),
                state, Block.UPDATE_CLIENTS);
        }
    }

    // ---- state helpers ----

    private static void set(ServerLevel level, int originX, int dx, int dy, int dz, BlockState state) {
        level.setBlock(new BlockPos(originX + dx, dy, dz), state, Block.UPDATE_CLIENTS);
    }

    private static BlockState lantern() {
        return Blocks.LANTERN.defaultBlockState();
    }

    private static BlockState amethyst(Direction facing) {
        return Blocks.AMETHYST_CLUSTER.defaultBlockState().setValue(AmethystClusterBlock.FACING, facing);
    }

    private static BlockState dripstone(Direction tipDirection) {
        return Blocks.POINTED_DRIPSTONE.defaultBlockState()
            .setValue(SpeleothemBlock.TIP_DIRECTION, tipDirection)
            .setValue(SpeleothemBlock.THICKNESS, SpeleothemThickness.TIP);
    }

    private static Palette palette(DungeonBalance.Theme theme) {
        return switch (theme) {
            case COAL_MINE -> COAL_MINE;
            case AZALEA_LAKE -> AZALEA_LAKE;
            case MOSSY_RUINS -> MOSSY_RUINS;
            case DRIPSTONE_GROTTO -> DRIPSTONE_GROTTO;
            case MUSHROOM_HOLLOW -> MUSHROOM_HOLLOW;
            case DEEPSLATE_MINE -> DEEPSLATE_MINE;
            case AMETHYST_GEODE -> AMETHYST_GEODE;
            case BASALT_CAVERN -> BASALT_CAVERN;
            case RUINED_STOREHOUSE -> RUINED_STOREHOUSE;
            case BOSS_ARENA -> BOSS_ARENA;
            case END_CITY -> END_CITY;
            case ABYSS -> ABYSS;
        };
    }
}

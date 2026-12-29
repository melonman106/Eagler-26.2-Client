package com.melonman106.vbv.serverside.protocol;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The server-side dungeon ledger: every player's token balance, selected difficulty, cleared-difficulty mask,
 * completion count, private lane, chosen title and the blocks the player placed in their dungeon. Tokens exist only
 * here and in the world save; they are never an item.
 *
 * <p>The ledger serialises to one JSON string for the world's saved data. Version 2 saves difficulties; a version 1
 * save from the old floor system is read for tokens, lanes, placed blocks and cleared progress, without crashing.</p>
 */
public final class DungeonLedger {
    public static final int VERSION = 2;
    /** Saved data can hold many players, so it is not bound by the 24,000-character network message limit. */
    public static final int MAX_SAVED_TEXT = 8_000_000;
    /** Lanes wrap after this many players so dungeon x positions stay inside the world border. */
    public static final int MAX_LANES = 50_000;
    /** Largest token balance: below 2^53 so it stays exact in the JSON reader's numbers. */
    public static final long MAX_TOKENS = 1_000_000_000_000_000L;
    /** Largest completion count saved; shop stock stops improving after 10 clears anyway. */
    public static final int MAX_CLEARS = 1_000_000;
    /** The most blocks one player can own at once; breaking a block frees its slot again. */
    public static final int MAX_PLACED_BLOCKS = 512;

    private static final class Mutable {
        long tokens;
        String difficulty = DungeonDifficulty.COAL_CAVERNS.id();
        int clearedMask;
        int clears;
        int lane;
        String titleChoice = "";
        final Set<String> placedBlocks = new LinkedHashSet<>();
    }

    private final Map<UUID, Mutable> players = new LinkedHashMap<>();
    private int nextLane;

    public DungeonLedger() {}

    /** Reads a ledger saved by {@link #toJson()} (version 2) or the old floor system (version 1). */
    public static DungeonLedger fromJson(String json) {
        DungeonLedger out = new DungeonLedger();
        if (json == null || json.isBlank()) return out;
        try {
            Map<String, Object> root = Json.asObject(Json.parse(json, MAX_SAVED_TEXT));
            if (root == null) return out;
            long version = Json.integer(root.get("version"), 0);
            if (version != 1 && version != VERSION) return out;
            out.nextLane = clampLane(Json.integer(root.get("nextLane"), 0));
            Map<String, Object> rawPlayers = Json.asObject(root.get("players"));
            if (rawPlayers == null) return out;
            for (Map.Entry<String, Object> item : rawPlayers.entrySet()) {
                UUID id;
                try {
                    id = UUID.fromString(item.getKey());
                } catch (RuntimeException ex) {
                    continue;
                }
                Map<String, Object> raw = Json.asObject(item.getValue());
                if (raw == null) continue;
                Mutable entry = new Mutable();
                entry.tokens = Math.min(MAX_TOKENS, Math.max(0L, Json.integer(raw.get("tokens"), 0L)));
                entry.lane = whole(raw.get("lane"), -1, -1, MAX_LANES - 1);
                if (version == VERSION) {
                    DungeonDifficulty chosen = DungeonDifficulty.byId(Json.text(raw.get("selectedDifficulty"), ""));
                    entry.difficulty = (chosen != null ? chosen : DungeonDifficulty.COAL_CAVERNS).id();
                    entry.clearedMask = whole(raw.get("clearedMask"), 0, 0, DungeonTitles.ALL_MODES_MASK)
                        & DungeonTitles.ALL_MODES_MASK;
                    entry.clears = whole(raw.get("clears"), 0, 0, MAX_CLEARS);
                    if (entry.clears < Integer.bitCount(entry.clearedMask)) {
                        entry.clears = Integer.bitCount(entry.clearedMask);
                    }
                } else {
                    // Version 1 floor saves: carry over tokens, lane and blocks. A paid floor-10 boss means Coal cleared.
                    entry.difficulty = DungeonDifficulty.COAL_CAVERNS.id();
                    int oldBoss = whole(raw.get("rewardedBossFloor"), 0, 0, 100_000);
                    if (oldBoss >= 10) {
                        entry.clearedMask = DungeonDifficulty.COAL_CAVERNS.bit();
                        entry.clears = Math.min(MAX_CLEARS, Math.max(1, oldBoss / 10));
                    }
                }
                String choice = DungeonTitles.normalizeChoice(Json.text(raw.get("titleChoice"), ""));
                if (choice != null) {
                    DungeonTitles.TitleSpec spec = DungeonTitles.byId(choice);
                    entry.titleChoice = (spec == null || spec.unlockedBy(entry.clearedMask)) ? choice : "";
                }
                java.util.List<Object> blocks = Json.asArray(raw.get("placedBlocks"));
                if (blocks != null) {
                    for (Object block : blocks) {
                        if (entry.placedBlocks.size() >= MAX_PLACED_BLOCKS) break;
                        int[] xyz = parseBlockKey(Json.text(block, null));
                        if (xyz != null) entry.placedBlocks.add(blockKey(xyz[0], xyz[1], xyz[2]));
                    }
                }
                if (entry.lane < 0) continue;
                out.players.put(id, entry);
            }
            return out;
        } catch (RuntimeException ex) {
            return new DungeonLedger();
        }
    }

    public String toJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", VERSION);
        root.put("nextLane", nextLane);
        Map<String, Object> rawPlayers = new LinkedHashMap<>();
        for (Map.Entry<UUID, Mutable> item : players.entrySet()) {
            Mutable entry = item.getValue();
            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("tokens", entry.tokens);
            raw.put("selectedDifficulty", entry.difficulty);
            raw.put("clearedMask", entry.clearedMask);
            raw.put("clears", entry.clears);
            raw.put("lane", entry.lane);
            raw.put("titleChoice", entry.titleChoice);
            raw.put("placedBlocks", new ArrayList<>(entry.placedBlocks));
            rawPlayers.put(item.getKey().toString(), raw);
        }
        root.put("players", rawPlayers);
        return Json.write(root);
    }

    /** The player's balance, creating a zero balance and lane on first use. */
    public long tokens(UUID id) {
        return getOrCreate(id).tokens;
    }

    /** The player's last selected difficulty. New players start with Coal Caverns. */
    public DungeonDifficulty selectedDifficulty(UUID id) {
        DungeonDifficulty mode = DungeonDifficulty.byId(getOrCreate(id).difficulty);
        return mode != null ? mode : DungeonDifficulty.COAL_CAVERNS;
    }

    /** Saves the difficulty the player last chose. Null is ignored. */
    public DungeonDifficulty setSelectedDifficulty(UUID id, DungeonDifficulty mode) {
        Mutable entry = getOrCreate(id);
        if (mode != null) entry.difficulty = mode.id();
        return selectedDifficulty(id);
    }

    /** Bit mask of every difficulty this player has completed at least once. */
    public int clearedMask(UUID id) {
        return getOrCreate(id).clearedMask;
    }

    /** True when this player has completed the given difficulty at least once. */
    public boolean hasCleared(UUID id, DungeonDifficulty mode) {
        return (getOrCreate(id).clearedMask & mode.bit()) != 0;
    }

    /** Total number of dungeon completions, including repeat clears. Drives the shop stock. */
    public int clears(UUID id) {
        return getOrCreate(id).clears;
    }

    /**
     * Records one completion of a difficulty. Returns true the first time this difficulty is completed, false on a
     * repeat clear. Every clear increases the total completion count, up to {@link #MAX_CLEARS}.
     */
    public boolean markModeCleared(UUID id, DungeonDifficulty mode) {
        Mutable entry = getOrCreate(id);
        boolean first = (entry.clearedMask & mode.bit()) == 0;
        entry.clearedMask |= mode.bit();
        if (entry.clears < MAX_CLEARS) entry.clears++;
        return first;
    }

    /** Adds a positive amount and returns the new balance. Non-positive amounts change nothing. */
    public long addTokens(UUID id, long amount) {
        Mutable entry = getOrCreate(id);
        if (amount > 0L) addCapped(entry, amount);
        return entry.tokens;
    }

    /** Takes {@code amount} tokens when the player can pay. Returns false for a non-positive price or too few tokens. */
    public boolean spendTokens(UUID id, long amount) {
        Mutable entry = getOrCreate(id);
        if (amount <= 0L || entry.tokens < amount) return false;
        entry.tokens -= amount;
        return true;
    }

    /** True once this player has cleared at least one dungeon, which unlocks the spawn shop. */
    public boolean shopUnlocked(UUID id) {
        return getOrCreate(id).clears > 0;
    }

    /** The player's private lane. A new player gets the next free lane. */
    public int lane(UUID id) {
        return getOrCreate(id).lane;
    }

    /** The saved title choice: empty for automatic, {@link DungeonTitles#NO_TITLE} to hide, or a title id. */
    public String titleChoice(UUID id) {
        return getOrCreate(id).titleChoice;
    }

    /**
     * Saves a title choice. Empty text selects automatic (highest unlocked title), {@code none} hides the title, and a
     * known title id must be unlocked by the player's cleared-difficulty mask. Returns false for an unknown or locked
     * choice.
     */
    public boolean setTitleChoice(UUID id, String choice) {
        Mutable entry = getOrCreate(id);
        String normalized = DungeonTitles.normalizeChoice(choice);
        if (normalized == null) return false;
        if (!normalized.isEmpty() && !DungeonTitles.NO_TITLE.equals(normalized)) {
            DungeonTitles.TitleSpec spec = DungeonTitles.byId(normalized);
            if (spec == null || !spec.unlockedBy(entry.clearedMask)) return false;
        }
        entry.titleChoice = normalized;
        return true;
    }

    /** True when this player placed the block at these dungeon coordinates. */
    public boolean isPlacedBlock(UUID id, int x, int y, int z) {
        return getOrCreate(id).placedBlocks.contains(blockKey(x, y, z));
    }

    /**
     * Records a block this player placed, so only that player can break it. Returns false when the coordinates are
     * outside the world or the player already owns {@link #MAX_PLACED_BLOCKS} blocks.
     */
    public boolean addPlacedBlock(UUID id, int x, int y, int z) {
        if (!validCoordinates(x, y, z)) return false;
        Mutable entry = getOrCreate(id);
        String key = blockKey(x, y, z);
        if (entry.placedBlocks.contains(key)) return true;
        if (entry.placedBlocks.size() >= MAX_PLACED_BLOCKS) return false;
        return entry.placedBlocks.add(key);
    }

    /** Removes one of the player's placed blocks. Returns false when the player did not own that block. */
    public boolean removePlacedBlock(UUID id, int x, int y, int z) {
        Mutable entry = players.get(id);
        return entry != null && entry.placedBlocks.remove(blockKey(x, y, z));
    }

    /** Forgets every placed block of this player. Returns how many were removed. */
    public int clearPlacedBlocks(UUID id) {
        Mutable entry = players.get(id);
        if (entry == null) return 0;
        int removed = entry.placedBlocks.size();
        entry.placedBlocks.clear();
        return removed;
    }

    /**
     * Forgets the player's placed blocks inside one box (inclusive), used when a dungeon is rebuilt. Placed blocks
     * outside the box are kept. Returns how many were removed.
     */
    public int clearPlacedBlocksIn(UUID id, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        Mutable entry = players.get(id);
        if (entry == null) return 0;
        int removed = 0;
        Iterator<String> iterator = entry.placedBlocks.iterator();
        while (iterator.hasNext()) {
            int[] xyz = parseBlockKey(iterator.next());
            if (xyz == null) continue;
            if (xyz[0] >= minX && xyz[0] <= maxX && xyz[1] >= minY && xyz[1] <= maxY
                && xyz[2] >= minZ && xyz[2] <= maxZ) {
                iterator.remove();
                removed++;
            }
        }
        return removed;
    }

    public int placedBlockCount(UUID id) {
        return getOrCreate(id).placedBlocks.size();
    }

    /** The next lane candidate; exposed for checks. */
    public int nextLane() {
        return nextLane;
    }

    /** Splits saved JSON into string pieces small enough for one NBT string. */
    public static java.util.List<String> split(String json, int size) {
        if (size < 1) throw new IllegalArgumentException("bad chunk size " + size);
        java.util.List<String> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        for (int at = 0; at < json.length(); at += size) out.add(json.substring(at, Math.min(json.length(), at + size)));
        return out;
    }

    /** Joins the string pieces written by {@link #split(String, int)}. */
    public static String join(java.util.List<String> chunks) {
        StringBuilder out = new StringBuilder();
        if (chunks != null) for (String chunk : chunks) if (chunk != null) out.append(chunk);
        return out.toString();
    }

    private static String blockKey(int x, int y, int z) {
        return x + "," + y + "," + z;
    }

    private static int[] parseBlockKey(String key) {
        if (key == null) return null;
        String[] parts = key.split(",", -1);
        if (parts.length != 3) return null;
        try {
            int x = Integer.parseInt(parts[0]);
            int y = Integer.parseInt(parts[1]);
            int z = Integer.parseInt(parts[2]);
            return validCoordinates(x, y, z) ? new int[] {x, y, z} : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static boolean validCoordinates(int x, int y, int z) {
        return y >= -64 && y <= 319 && Math.abs((long) x) <= 30_000_000L && Math.abs((long) z) <= 30_000_000L;
    }

    private static void addCapped(Mutable entry, long amount) {
        if (amount >= MAX_TOKENS - entry.tokens) entry.tokens = MAX_TOKENS;
        else entry.tokens += amount;
    }

    private Mutable getOrCreate(UUID id) {
        Mutable entry = players.get(id);
        if (entry == null) {
            entry = new Mutable();
            entry.lane = allocateLane();
            players.put(id, entry);
        }
        return entry;
    }

    private int allocateLane() {
        boolean[] used = new boolean[MAX_LANES];
        for (Mutable entry : players.values()) used[entry.lane] = true;
        for (int i = 0; i < MAX_LANES; i++) {
            int candidate = Math.floorMod(nextLane + i, MAX_LANES);
            if (!used[candidate]) {
                nextLane = (candidate + 1) % MAX_LANES;
                return candidate;
            }
        }
        int fallback = Math.floorMod(nextLane, MAX_LANES);
        nextLane = (fallback + 1) % MAX_LANES;
        return fallback;
    }

    private static int clampLane(long value) {
        if (value < 0L || value >= MAX_LANES) return 0;
        return (int) value;
    }

    private static int whole(Object value, int fallback, int min, int max) {
        long number = Json.integer(value, fallback);
        if (number < min) return min;
        if (number > max) return max;
        return (int) number;
    }
}

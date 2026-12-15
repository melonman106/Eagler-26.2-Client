package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;

import net.lax1dude.eaglercraft.v1_8.internal.vfs2.VFile2;
import net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted;
import net.lax1dude.eaglercraft.v1_8.sp.server.EaglerVFSWorldStorage;
import net.lax1dude.eaglercraft.v1_8.sp.server.WorldsDB;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

/**
 * World backups through the storage folder.
 *
 * <p>When a singleplayer world closes, its files are read from the game's own world storage (the
 * browser database), packed by {@link VBVWorldArchive} and handed to the picked folder as
 * {@code Worlds/<name>.vbvworld}. A restore unpacks that file into a new world folder and lists it
 * as a world, so it appears in Singleplayer without overwriting anything.</p>
 *
 * <p>The live save is never moved: the engine writes a world synchronously through {@code VFile2},
 * and the folder handle is asynchronous, so a redirect would mean replacing the engine's save layer.
 * A backup is the honest version of the same promise, and it is taken after the integrated server
 * has released the world, which is why {@link #tick()} retries for a moment after leaving.</p>
 *
 * <p>Only the browser client has that storage. On the desktop build the class says so instead of
 * reading a folder the game does not use.</p>
 */
public final class VBVWorldBackup {
    private static final int RETRY_TICKS = 200;

    private static String lastWorld = "";
    private static String pending = "";
    private static int retryTicks;
    private static String status = "No world backup has run yet.";
    private static boolean restorePending;
    private static int restoreTicks;

    private VBVWorldBackup() {}

    /** Called every client tick from the injected hook. */
    public static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) return;
        if (minecraft.gui != null && minecraft.gui.screen() instanceof VBVWorldsScreen worlds) {
            worlds.tickFromGame();
        }
        VBVServerPacks.tick();
        if (restorePending) restoreStep();

        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server != null) {
            if (lastWorld.isEmpty()) {
                try {
                    lastWorld = server.getWorldPath(LevelResource.ROOT).getFileName().toString();
                } catch (RuntimeException ignored) {
                    // A server that is still starting has no world path yet; try again next tick.
                }
            }
            pending = "";
            retryTicks = 0;
            return;
        }
        if (lastWorld.isEmpty()) return;
        if (pending.isEmpty()) {
            pending = lastWorld;
            lastWorld = "";
            retryTicks = 0;
        }
        if (++retryTicks > RETRY_TICKS) {
            status = "Could not back up " + pending + ". Use Worlds > Back up my world later.";
            pending = "";
            return;
        }
        // The integrated server keeps the world for a moment after it stops. Retry twice a second.
        if (retryTicks % 10 != 0) return;
        if (backup(pending)) pending = "";
    }

    /** The last backup/restore line for the Worlds screen. */
    public static String status() {
        return status;
    }

    /** True while a backup or restore is waiting for the folder. */
    public static boolean busy() {
        return !pending.isEmpty() || restorePending;
    }

    /** Backs up the most recent world in the game's list. The Worlds screen's button calls this. */
    public static void backUpLastPlayed() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) return;
        if (minecraft.getSingleplayerServer() != null || minecraft.level != null) {
            status = "Leave the world first. The backup runs after it closes.";
            return;
        }
        if (!EaglerHosted.isActive()) {
            status = "World backups read the browser world storage. This build does not have it.";
            return;
        }
        List<String> worlds;
        try {
            worlds = EaglerVFSWorldStorage.getWorldsList();
        } catch (RuntimeException e) {
            status = "The world list could not be read: " + message(e);
            return;
        }
        if (worlds == null || worlds.isEmpty()) {
            status = "No singleplayer world was found to back up.";
            return;
        }
        backup(worlds.get(worlds.size() - 1));
    }

    /** Backs up one world by its folder name, now. */
    public static boolean backup(String levelId) {
        if (levelId == null || levelId.isEmpty()) return false;
        if (!VBVWorldFiles.connected()) {
            status = "No storage folder is connected. Choose one in Storage first.";
            return false;
        }
        if (!EaglerHosted.isActive()) {
            status = "World backups read the browser world storage. This build does not have it.";
            return false;
        }
        try {
            VFile2 root = WorldsDB.newVFile("worlds", levelId);
            if (!root.exists()) {
                status = "The world " + levelId + " is not in this browser's storage.";
                return false;
            }
            String prefix = root.getPath() + "/";
            List<VFile2> files = root.listFiles(true);
            List<VBVWorldArchive.FileEntry> entries = new ArrayList<>();
            long total = 0;
            for (int i = 0; i < files.size(); i++) {
                VFile2 file = files.get(i);
                String path = file.getPath();
                if (path == null || !path.startsWith(prefix)) continue;
                String relative = path.substring(prefix.length());
                // The session lock belongs to the running game, not to the world.
                if (relative.isEmpty() || relative.equals("session.lock")) continue;
                byte[] bytes = file.getAllBytes();
                if (bytes == null) continue;
                total += bytes.length;
                if (entries.size() >= VBVWorldArchive.MAX_FILES) {
                    status = "This world has more than " + VBVWorldArchive.MAX_FILES + " files.";
                    return false;
                }
                if (total > VBVWorldArchive.MAX_PAYLOAD) {
                    status = "This world is larger than the 256 MB backup limit.";
                    return false;
                }
                entries.add(new VBVWorldArchive.FileEntry(relative, bytes));
            }
            if (entries.isEmpty()) {
                status = "The world folder " + levelId + " is empty, so there is nothing to back up.";
                return false;
            }
            byte[] archive = VBVWorldArchive.pack(levelId, System.currentTimeMillis(), entries);
            VBVWorldFiles.save(VBVWorldArchive.fileName(levelId), archive);
            status = "Backed up " + levelId + " (" + entries.size() + " files, "
                + Math.max(1, archive.length / 1024) + " KB) into Worlds/.";
            return true;
        } catch (VBVWorldArchive.ArchiveException e) {
            status = e.getMessage();
            return false;
        } catch (RuntimeException e) {
            status = "Could not read " + levelId + ": " + message(e);
            return false;
        }
    }

    /** Starts a restore of one {@code Worlds/} file; the files land in a new world folder. */
    public static void restore(String fileName) {
        if (fileName == null || fileName.isEmpty()) return;
        if (restorePending) return;
        VBVWorldFiles.clear();
        VBVWorldFiles.startRestore(fileName);
        restorePending = true;
        restoreTicks = 0;
        status = "Reading " + fileName + " from the storage folder...";
    }

    private static void restoreStep() {
        String state = VBVWorldFiles.state();
        if ("working".equals(state) || "idle".equals(state)) {
            if (++restoreTicks > 600) {
                restorePending = false;
                status = "The backup did not finish reading. Check the storage folder and try again.";
            }
            return;
        }
        restorePending = false;
        if (!"ready".equals(state)) {
            status = "Could not read the backup: " + VBVWorldFiles.error();
            VBVWorldFiles.clear();
            return;
        }
        byte[] data = VBVWorldFiles.bytes();
        VBVWorldFiles.clear();
        if (data == null || data.length == 0) {
            status = "The backup file is empty.";
            return;
        }
        VBVWorldArchive.World world;
        try {
            world = VBVWorldArchive.unpack(data);
        } catch (VBVWorldArchive.ArchiveException e) {
            status = e.getMessage();
            return;
        }
        if (!EaglerHosted.isActive()) {
            status = "World backups read the browser world storage. This build does not have it.";
            return;
        }
        try {
            String id = uniqueWorldId(VBVWorldArchive.cleanName(world.name()));
            for (VBVWorldArchive.FileEntry file : world.files()) {
                String[] parts = ("worlds/" + id + "/" + file.path()).split("/");
                WorldsDB.newVFile((Object[]) parts).setAllBytes(file.data());
            }
            EaglerVFSWorldStorage.ensureWorldListed(id);
            status = "Restored " + world.name() + " as \"" + id + "\". It is in Singleplayer now.";
        } catch (RuntimeException e) {
            status = "Could not restore " + world.name() + ": " + message(e);
        }
    }

    /** A world folder name that is not in use yet, so a restore never overwrites a world. */
    private static String uniqueWorldId(String wanted) {
        String base = wanted == null || wanted.isBlank() ? "world" : wanted.trim();
        if (base.length() > 48) base = base.substring(0, 48).trim();
        String candidate = base;
        for (int i = 2; i < 100; i++) {
            if (!WorldsDB.newVFile("worlds", candidate, "level.dat").exists()) return candidate;
            candidate = base + " (restored " + i + ")";
        }
        return base + " (restored " + System.currentTimeMillis() + ")";
    }

    private static String message(Exception e) {
        String text = e == null ? "" : e.getMessage();
        if (text == null || text.isBlank()) text = e == null ? "unknown error" : e.getClass().getSimpleName();
        return text.length() > 160 ? text.substring(0, 160) : text;
    }
}

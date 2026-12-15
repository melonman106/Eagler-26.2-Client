package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.repository.PackRepository;

/**
 * Per-server resource-pack application.
 *
 * <p>A server profile keeps the pack ids that were selected when the player captured them, plus the packs
 * stored under {@code Resource Packs/Servers/<address>/} on the connected folder. When the player joins that
 * server, {@link #applyFor(String)} adds the saved ids to the engine's pack repository and commits the
 * selection with {@code Options.updateResourcePacks}, which saves the choice and reloads exactly like the
 * Resource Packs screen. The folder's zips go through {@link VBVPackInstaller}, so they are imported by the
 * same code that imports a pack the player picks by hand.</p>
 *
 * <p>Datapacks are stored in the profile but are not applied on join: a datapack is world data that the
 * server loads, and a client cannot send one to a server it does not host. This build applies them only
 * where it can, in singleplayer.</p>
 */
public final class VBVServerPacks {
    private static boolean scanPending;
    private static int scanTicks;
    private static String status = "Capture the packs you use on a server, then they are applied when you join it.";

    private VBVServerPacks() {}

    /** Called every client tick; finishes a folder scan the screen asked for. */
    public static void tick() {
        if (!scanPending) return;
        String state = VBVWorldFiles.serverPackState();
        if ("working".equals(state) || "idle".equals(state)) {
            if (++scanTicks > 600) {
                scanPending = false;
                status = "The server pack folder did not finish reading.";
            }
            return;
        }
        scanPending = false;
        if (!"ready".equals(state)) {
            status = "Could not read Resource Packs/Servers/ from the folder.";
            return;
        }
        int count = VBVWorldFiles.serverPackCount();
        int queued = 0;
        for (int i = 0; i < count; i++) {
            String name = VBVWorldFiles.serverPackName(i);
            byte[] data = VBVWorldFiles.serverPackBytes(i);
            if (name.isEmpty() || data == null || data.length == 0) continue;
            VBVPackInstaller.queue(name, data);
            queued++;
        }
        status = queued == 0
            ? "No zip files were found for this server on the storage folder."
            : queued + " server pack(s) queued. Open Resource Packs to import and enable them.";
    }

    /** Adds the pack ids saved for this server, or the profile's global list, to the engine selection. */
    public static void applyFor(String address) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.options == null || address == null || address.trim().isEmpty()) return;
        List<String> wanted = read(address, "server");
        if (wanted.isEmpty()) wanted = read(address, "global");
        if (wanted.isEmpty()) return;
        try {
            PackRepository repository = minecraft.getResourcePackRepository();
            List<String> selected = new ArrayList<>(repository.getSelectedIds());
            boolean changed = false;
            for (String id : wanted) {
                if (!id.isEmpty() && !selected.contains(id)) {
                    selected.add(id);
                    changed = true;
                }
            }
            if (!changed) return;
            repository.setSelected(selected);
            minecraft.options.updateResourcePacks(repository);
            status = "Applied " + wanted.size() + " pack(s) saved for this server.";
        } catch (RuntimeException e) {
            status = "Could not apply the profile packs: " + message(e);
        }
    }

    /** Saves the packs selected right now into the profile of one server. */
    public static void capture(String address) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.options == null || address == null || address.trim().isEmpty()) return;
        List<String> current = new ArrayList<>(minecraft.options.resourcePacks);
        String global = rawList(VBVWorldFiles.profilePacks(address), "global");
        if (VBVWorldFiles.setProfilePacks(address, global, toJson(current))) {
            status = "Saved " + current.size() + " pack(s) for this server. APPLY adds them on join.";
        } else {
            status = "Could not save the pack list: the profile store is unavailable.";
        }
    }

    /** Queues the zips in {@code Resource Packs/Servers/<address>/} for the game's importer. */
    public static void importServerFolder(String address) {
        if (address == null || address.trim().isEmpty()) return;
        scanPending = true;
        scanTicks = 0;
        status = "Reading Resource Packs/Servers/ ...";
        VBVWorldFiles.startServerPackScan(address);
    }

    public static String status() {
        return status;
    }

    public static boolean scanning() {
        return scanPending;
    }

    private static List<String> read(String address, String key) {
        List<String> out = new ArrayList<>();
        try {
            JsonElement parsed = JsonParser.parseString(VBVWorldFiles.profilePacks(address));
            if (!parsed.isJsonObject()) return out;
            JsonObject object = parsed.getAsJsonObject();
            JsonElement list = object.get(key);
            if (list == null || !list.isJsonArray()) return out;
            JsonArray array = list.getAsJsonArray();
            for (JsonElement element : array) {
                if (element != null && !element.isJsonNull()) out.add(element.getAsString());
            }
        } catch (RuntimeException ignored) {
        }
        return out;
    }

    private static String rawList(String json, String key) {
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) return "[]";
            JsonElement list = parsed.getAsJsonObject().get(key);
            if (list == null || !list.isJsonArray()) return "[]";
            return list.toString();
        } catch (RuntimeException e) {
            return "[]";
        }
    }

    private static String toJson(List<String> list) {
        JsonArray array = new JsonArray();
        for (String id : list) array.add(id);
        return array.toString();
    }

    private static String message(RuntimeException e) {
        String text = e.getMessage();
        if (text == null || text.isBlank()) text = e.getClass().getSimpleName();
        return text.length() > 160 ? text.substring(0, 160) : text;
    }
}

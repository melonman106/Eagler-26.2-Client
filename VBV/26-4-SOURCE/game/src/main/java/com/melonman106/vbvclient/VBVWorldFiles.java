package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;

import org.teavm.jso.JSBody;
import org.teavm.jso.typedarrays.Int8Array;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * The storage-folder side of the world backups.
 *
 * <p>The browser bridge ({@code storage_manager.js}) owns the folder handle, so every file action is a
 * one-line call into it. A save is handed the finished archive bytes; a restore starts a read job and the
 * game polls it each tick (the same shape the Mods folder uses). When no folder is connected the calls
 * report that and the screen says so, instead of failing silently.</p>
 */
public final class VBVWorldFiles {
    private VBVWorldFiles() {}

    /** One file in {@code Worlds/}: its name, size and write time. */
    public record Archive(String name, long size, long at) {}

    public static boolean connected() {
        return VBVStorage.connected();
    }

    /** Starts a new folder scan. {@link #list()} returns the cache until it finishes. */
    public static void refresh() {
        try {
            refreshJS();
        } catch (Throwable ignored) {
        }
    }

    /** {@code idle}, {@code working} or {@code ready} for the {@code Worlds/} listing. */
    public static String scanState() {
        try {
            return scanStateJS();
        } catch (Throwable t) {
            return "error";
        }
    }

    /** Changes when a scan finishes, so a screen can rebuild its rows. */
    public static int generation() {
        try {
            return generationJS();
        } catch (Throwable t) {
            return 0;
        }
    }

    /** The backup files in the folder, newest first. */
    public static Archive[] list() {
        String raw;
        try {
            raw = listJS();
        } catch (Throwable t) {
            return new Archive[0];
        }
        if (raw == null || raw.isEmpty()) return new Archive[0];
        List<Archive> out = new ArrayList<>();
        try {
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonArray()) return new Archive[0];
            JsonArray array = parsed.getAsJsonArray();
            for (JsonElement element : array) {
                if (!element.isJsonObject()) continue;
                JsonObject object = element.getAsJsonObject();
                String name = object.has("name") && !object.get("name").isJsonNull() ? object.get("name").getAsString() : "";
                if (name.isEmpty()) continue;
                long size = object.has("size") ? object.get("size").getAsLong() : 0L;
                long at = object.has("at") ? object.get("at").getAsLong() : 0L;
                out.add(new Archive(name, size, at));
            }
        } catch (RuntimeException ignored) {
            return new Archive[0];
        }
        return out.toArray(new Archive[0]);
    }

    /** Writes one archive into {@code Worlds/}. The bridge reports failure through {@link #state()}. */
    public static void save(String fileName, byte[] data) {
        if (data == null || data.length == 0) return;
        try {
            saveJS(fileName, Int8Array.fromJavaArray(data));
        } catch (Throwable t) {
            System.err.println("[VBV worlds] the backup could not be handed to the storage folder: " + t);
        }
    }

    /** Starts reading one backup from the folder; poll {@link #state()} for the result. */
    public static void startRestore(String fileName) {
        try {
            readJS(fileName);
        } catch (Throwable t) {
            System.err.println("[VBV worlds] the backup could not be read: " + t);
        }
    }

    /** {@code idle}, {@code working}, {@code ready} (a read finished) or {@code error}. */
    public static String state() {
        try {
            return stateJS();
        } catch (Throwable t) {
            return "error";
        }
    }

    public static String error() {
        try {
            String message = errorJS();
            return message == null || message.isEmpty() ? "The storage folder is not available." : message;
        } catch (Throwable t) {
            return "The storage folder is not available.";
        }
    }

    /** The bytes of the finished read, or null. */
    public static byte[] bytes() {
        try {
            Int8Array view = bytesJS();
            return view == null ? null : view.copyToJavaArray();
        } catch (Throwable t) {
            return null;
        }
    }

    public static void clear() {
        try {
            clearJS();
        } catch (Throwable ignored) {
        }
    }

    public static boolean delete(String fileName) {
        try {
            return deleteJS(fileName);
        } catch (Throwable t) {
            return false;
        }
    }

    // ---- server packs (Resource Packs/Servers/<address>/) ----

    /** Starts reading the zips stored for one server. Poll {@link #serverPackState()}. */
    public static void startServerPackScan(String address) {
        try {
            serverScanJS(address == null ? "" : address);
        } catch (Throwable ignored) {
        }
    }

    public static String serverPackState() {
        try {
            return serverPackStateJS();
        } catch (Throwable t) {
            return "error";
        }
    }

    public static int serverPackCount() {
        try {
            return serverPackCountJS();
        } catch (Throwable t) {
            return 0;
        }
    }

    public static String serverPackName(int index) {
        try {
            return serverPackNameJS(index);
        } catch (Throwable t) {
            return "";
        }
    }

    public static byte[] serverPackBytes(int index) {
        try {
            Int8Array view = serverPackBytesJS(index);
            return view == null ? null : view.copyToJavaArray();
        } catch (Throwable t) {
            return null;
        }
    }

    // ---- profile pack lists ----

    /** The profile's saved pack ids as {@code {"global":[..],"server":[..]}}, or an empty object. */
    public static String profilePacks(String address) {
        try {
            return profilePacksJS(address == null ? "" : address);
        } catch (Throwable t) {
            return "{}";
        }
    }

    public static boolean setProfilePacks(String address, String globalJson, String serverJson) {
        try {
            return setProfilePacksJS(address == null ? "" : address, globalJson, serverJson);
        } catch (Throwable t) {
            return false;
        }
    }

    @JSBody(script = "try { return window.VBVStorage && window.VBVStorage.worldList ? String(window.VBVStorage.worldList() || '[]') : '[]'; } catch (e) { return '[]'; }")
    private static native String listJS();

    @JSBody(script = "try { if (window.VBVStorage && window.VBVStorage.worldRefresh) window.VBVStorage.worldRefresh(); } catch (e) { }")
    private static native void refreshJS();

    @JSBody(script = "try { return window.VBVStorage && window.VBVStorage.worldScanState ? String(window.VBVStorage.worldScanState() || 'error') : 'error'; } catch (e) { return 'error'; }")
    private static native String scanStateJS();

    @JSBody(script = "try { return window.VBVStorage && window.VBVStorage.worldListGeneration ? (window.VBVStorage.worldListGeneration() | 0) : 0; } catch (e) { return 0; }")
    private static native int generationJS();

    @JSBody(params = {"name", "view"}, script = "try { if (window.VBVStorage && window.VBVStorage.worldSave) { window.VBVStorage.worldSave(String(name), view); return true; } } catch (e) { console.error(e); } return false;")
    private static native boolean saveJS(String name, Int8Array view);

    @JSBody(params = {"name"}, script = "try { if (window.VBVStorage && window.VBVStorage.worldRead) window.VBVStorage.worldRead(String(name)); } catch (e) { }")
    private static native void readJS(String name);

    @JSBody(script = "try { return window.VBVStorage && window.VBVStorage.worldState ? String(window.VBVStorage.worldState() || 'error') : 'error'; } catch (e) { return 'error'; }")
    private static native String stateJS();

    @JSBody(script = "try { return window.VBVStorage && window.VBVStorage.worldError ? String(window.VBVStorage.worldError() || '') : ''; } catch (e) { return ''; }")
    private static native String errorJS();

    @JSBody(script = "try { return window.VBVStorage && window.VBVStorage.worldBytes ? window.VBVStorage.worldBytes() : null; } catch (e) { return null; }")
    private static native Int8Array bytesJS();

    @JSBody(script = "try { if (window.VBVStorage && window.VBVStorage.worldClear) window.VBVStorage.worldClear(); } catch (e) { }")
    private static native void clearJS();

    @JSBody(params = {"name"}, script = "try { if (window.VBVStorage && window.VBVStorage.worldDelete) return !!window.VBVStorage.worldDelete(String(name)); } catch (e) { } return false;")
    private static native boolean deleteJS(String name);

    @JSBody(params = {"address"}, script = "try { if (window.VBVStorage && window.VBVStorage.serverPackScan) window.VBVStorage.serverPackScan(String(address)); } catch (e) { }")
    private static native void serverScanJS(String address);

    @JSBody(script = "try { return window.VBVStorage && window.VBVStorage.serverPackState ? String(window.VBVStorage.serverPackState() || 'idle') : 'error'; } catch (e) { return 'error'; }")
    private static native String serverPackStateJS();

    @JSBody(script = "try { return window.VBVStorage && window.VBVStorage.serverPackCount ? (window.VBVStorage.serverPackCount() | 0) : 0; } catch (e) { return 0; }")
    private static native int serverPackCountJS();

    @JSBody(params = {"index"}, script = "try { return window.VBVStorage && window.VBVStorage.serverPackName ? String(window.VBVStorage.serverPackName(index) || '') : ''; } catch (e) { return ''; }")
    private static native String serverPackNameJS(int index);

    @JSBody(params = {"index"}, script = "try { return window.VBVStorage && window.VBVStorage.serverPackBytes ? window.VBVStorage.serverPackBytes(index) : null; } catch (e) { return null; }")
    private static native Int8Array serverPackBytesJS(int index);

    @JSBody(params = {"address"}, script = "try { return window.VBVStorage && window.VBVStorage.profilePacks ? String(window.VBVStorage.profilePacks(String(address)) || '{}') : '{}'; } catch (e) { return '{}'; }")
    private static native String profilePacksJS(String address);

    @JSBody(params = {"address", "global", "server"}, script = "try { return !!(window.VBVStorage && window.VBVStorage.setProfilePacks && window.VBVStorage.setProfilePacks(String(address), String(global), String(server))); } catch (e) { return false; }")
    private static native boolean setProfilePacksJS(String address, String global, String server);
}

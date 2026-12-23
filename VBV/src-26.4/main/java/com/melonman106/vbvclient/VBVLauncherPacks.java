package com.melonman106.vbvclient;

import org.teavm.jso.JSBody;
import org.teavm.jso.typedarrays.ArrayBuffer;
import org.teavm.jso.typedarrays.Int8Array;

/**
 * Installs the packs that the pre-game launcher added.
 *
 * <p>The launcher is plain HTML, so it cannot call Java. It keeps each pack's zip in
 * IndexedDB with a small record. {@code patch_wasm_runtime.py} waits for
 * {@code window.VBVLauncherPacks.ready()} before the game starts, and this class reads
 * those records once the client is running. Shader packs go through
 * {@link VBVShaderPack}; resource packs go through {@link VBVPackInstaller}, which the
 * Resource Packs screen already imports.</p>
 */
public final class VBVLauncherPacks {
    private static boolean installed;

    private VBVLauncherPacks() {}

    /** Runs once, after the client's mods and storage exist. */
    public static void install() {
        if (installed) return;
        installed = true;
        int count;
        try {
            count = countJS();
        } catch (Throwable t) {
            System.err.println("[VBV packs] the launcher list could not be read: " + t);
            return;
        }
        for (int i = 0; i < count; i++) {
            try {
                String kind = kindJS(i);
                String id = idJS(i);
                String fileName = fileNameJS(i);
                byte[] data = bytes(i);
                if (data == null || data.length == 0) continue;
                if ("shader".equals(kind)) {
                    String[] problem = new String[1];
                    String stored = VBVShaderPack.importPack(fileName, data, problem);
                    if (stored == null) {
                        String why = problem[0] == null ? "This is not a shader pack that can be read." : problem[0];
                        System.err.println("[VBV packs] shader pack refused: " + fileName + ": " + why);
                        failedJS(id, why);
                    } else {
                        if (enabledJS(i)) VBVShaderPack.select(stored);
                        installedJS(id);
                        System.err.println("[VBV packs] shader pack ready: " + stored);
                    }
                } else if ("resourcepack".equals(kind)) {
                    VBVPackInstaller.queue(fileName, data);
                    // The queue holds its own copy now; release the page's copy so a
                    // large pack is not kept twice until Resource Packs opens.
                    queuedJS(id);
                    System.err.println("[VBV packs] resource pack queued: " + fileName);
                }
            } catch (Throwable t) {
                System.err.println("[VBV packs] a launcher pack could not be installed: " + t);
            }
        }
    }

    /** Called by the Resource Packs hook after the game has imported a queued zip. */
    public static void imported(String fileName) {
        if (fileName == null || fileName.isEmpty()) return;
        try {
            importedJS(fileName);
        } catch (Throwable t) {
            System.err.println("[VBV packs] the imported pack could not be marked: " + t);
        }
    }

    /** Called by the Resource Packs hook when the game refused a queued zip. */
    public static void importFailed(String fileName, String message) {
        if (fileName == null || fileName.isEmpty()) return;
        try {
            importFailedJS(fileName, message == null || message.isEmpty() ? "The game could not import this pack." : message);
        } catch (Throwable t) {
            System.err.println("[VBV packs] the failed pack could not be marked: " + t);
        }
    }

    private static byte[] bytes(int index) {
        ArrayBuffer buffer = bytesJS(index);
        return buffer == null ? null : new Int8Array(buffer).copyToJavaArray();
    }

    @JSBody(script = "try { return globalThis.VBVLauncherPacks ? (globalThis.VBVLauncherPacks.count() | 0) : 0; } catch (e) { return 0; }")
    private static native int countJS();

    @JSBody(params = {"index"}, script = "try { return globalThis.VBVLauncherPacks ? String(globalThis.VBVLauncherPacks.kind(index) || '') : ''; } catch (e) { return ''; }")
    private static native String kindJS(int index);

    @JSBody(params = {"index"}, script = "try { return globalThis.VBVLauncherPacks ? String(globalThis.VBVLauncherPacks.id(index) || '') : ''; } catch (e) { return ''; }")
    private static native String idJS(int index);

    @JSBody(params = {"index"}, script = "try { return globalThis.VBVLauncherPacks ? String(globalThis.VBVLauncherPacks.fileName(index) || '') : ''; } catch (e) { return ''; }")
    private static native String fileNameJS(int index);

    @JSBody(params = {"index"}, script = "try { return !!(globalThis.VBVLauncherPacks && globalThis.VBVLauncherPacks.enabled(index)); } catch (e) { return false; }")
    private static native boolean enabledJS(int index);

    @JSBody(params = {"index"}, script = "try { return globalThis.VBVLauncherPacks ? globalThis.VBVLauncherPacks.bytes(index) : null; } catch (e) { return null; }")
    private static native ArrayBuffer bytesJS(int index);

    @JSBody(params = {"id"}, script = "try { if (globalThis.VBVLauncherPacks) globalThis.VBVLauncherPacks.installed(String(id)); } catch (e) { }")
    private static native void installedJS(String id);

    @JSBody(params = {"id"}, script = "try { if (globalThis.VBVLauncherPacks) globalThis.VBVLauncherPacks.queued(String(id)); } catch (e) { }")
    private static native void queuedJS(String id);

    @JSBody(params = {"id", "message"}, script = "try { if (globalThis.VBVLauncherPacks) globalThis.VBVLauncherPacks.failed(String(id), String(message)); } catch (e) { }")
    private static native void failedJS(String id, String message);

    @JSBody(params = {"fileName"}, script = "try { if (globalThis.VBVLauncherPacks) globalThis.VBVLauncherPacks.imported(String(fileName)); } catch (e) { }")
    private static native void importedJS(String fileName);

    @JSBody(params = {"fileName", "message"}, script = "try { if (globalThis.VBVLauncherPacks) globalThis.VBVLauncherPacks.importFailed(String(fileName), String(message)); } catch (e) { }")
    private static native void importFailedJS(String fileName, String message);
}

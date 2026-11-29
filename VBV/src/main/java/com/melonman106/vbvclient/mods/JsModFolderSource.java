package com.melonman106.vbvclient.mods;

import org.teavm.jso.JSBody;
import org.teavm.jso.typedarrays.ArrayBuffer;
import org.teavm.jso.typedarrays.Int8Array;

/**
 * The Mods folder as the browser read it: {@code window.VBVStorage} (storage_manager.js) lists the zips in the
 * storage folder's Mods directory, with their bytes, before the game starts. Everything here only reads what that
 * script already collected, so it is synchronous. Only meaningful on the page; the workers have no such object and
 * see a folder that is off.
 */
public final class JsModFolderSource implements ModFolderSource {
    @Override
    public String state() {
        return stateJS();
    }

    @Override
    public String folderName() {
        return folderNameJS();
    }

    @Override
    public String error() {
        return errorJS();
    }

    @Override
    public int count() {
        return countJS();
    }

    @Override
    public String name(int index) {
        return nameJS(index);
    }

    // A Java long is an i64 on TeaVM WASM-GC and cannot cross the boundary as a plain number, so the script returns a
    // double and the long is made here.
    @Override
    public long size(int index) {
        return (long) sizeJS(index);
    }

    @Override
    public long modified(int index) {
        return (long) modifiedJS(index);
    }

    @Override
    public boolean tooBig(int index) {
        return tooBigJS(index);
    }

    @Override
    public byte[] bytes(int index) {
        ArrayBuffer buffer = bytesJS(index);
        return buffer == null ? null : new Int8Array(buffer).copyToJavaArray();
    }

    /** Lets go of the file contents (the names, sizes and times stay), once they have been copied into the store. */
    public static void release() {
        releaseJS();
    }

    /** Starts reading the folder again; {@link #scanning()} turns false and {@link #generation()} goes up when it is done. */
    public static void scanStart() {
        scanStartJS();
    }

    public static boolean scanning() {
        return scanningJS();
    }

    /** How many reads of the folder have finished. */
    public static int generation() {
        return (int) generationJS();
    }

    @JSBody(script = "try { return window.VBVStorage && window.VBVStorage.modsState ? String(window.VBVStorage.modsState()) : 'off'; } catch (e) { return 'error'; }")
    private static native String stateJS();

    @JSBody(script = "try { return window.VBVStorage && window.VBVStorage.modsFolderName ? String(window.VBVStorage.modsFolderName()) : ''; } catch (e) { return ''; }")
    private static native String folderNameJS();

    @JSBody(script = "try { return window.VBVStorage && window.VBVStorage.modsError ? String(window.VBVStorage.modsError()) : ''; } catch (e) { return String(e); }")
    private static native String errorJS();

    @JSBody(script = "try { return window.VBVStorage && window.VBVStorage.modsCount ? (window.VBVStorage.modsCount() | 0) : 0; } catch (e) { return 0; }")
    private static native int countJS();

    @JSBody(params = {"i"}, script = "try { return String(window.VBVStorage.modsFileName(i)); } catch (e) { return ''; }")
    private static native String nameJS(int i);

    @JSBody(params = {"i"}, script = "try { return Number(window.VBVStorage.modsFileSize(i)) || 0; } catch (e) { return 0; }")
    private static native double sizeJS(int i);

    @JSBody(params = {"i"}, script = "try { return Number(window.VBVStorage.modsFileModified(i)) || 0; } catch (e) { return 0; }")
    private static native double modifiedJS(int i);

    @JSBody(params = {"i"}, script = "try { return !!window.VBVStorage.modsFileTooBig(i); } catch (e) { return false; }")
    private static native boolean tooBigJS(int i);

    @JSBody(params = {"i"}, script = "try { return window.VBVStorage.modsFileBytes(i) || null; } catch (e) { return null; }")
    private static native ArrayBuffer bytesJS(int i);

    @JSBody(script = "try { if (window.VBVStorage && window.VBVStorage.modsRelease) window.VBVStorage.modsRelease(); } catch (e) { }")
    private static native void releaseJS();

    @JSBody(script = "try { if (window.VBVStorage && window.VBVStorage.modsScanStart) window.VBVStorage.modsScanStart(); } catch (e) { console.error(e); }")
    private static native void scanStartJS();

    @JSBody(script = "try { return !!(window.VBVStorage && window.VBVStorage.modsScanning && window.VBVStorage.modsScanning()); } catch (e) { return false; }")
    private static native boolean scanningJS();

    @JSBody(script = "try { return window.VBVStorage && window.VBVStorage.modsGeneration ? Number(window.VBVStorage.modsGeneration()) || 0 : 0; } catch (e) { return 0; }")
    private static native double generationJS();
}

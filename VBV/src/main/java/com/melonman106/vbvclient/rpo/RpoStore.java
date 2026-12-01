package com.melonman106.vbvclient.rpo;

import com.melonman106.vbvclient.mods.ModFiles;
import com.melonman106.vbvclient.mods.ModPlatform;
import java.nio.charset.StandardCharsets;

/**
 * Where a pack's option values are kept: one small file per pack in the browser storage the imported mods use
 * ({@code vbv/rpo/<pack id>.json}). Only values that differ from the defaults are written, and a pack back at its
 * defaults has no file at all. Pack ids are checked by {@link RpoConfig} (letters, digits and underscores), so the name
 * is always a safe file name.
 *
 * <p>Only the page realm has this storage in a form worth using; elsewhere {@link ModPlatform#files()} is null or the
 * wrapper is never created, and every call here quietly does nothing.</p>
 */
public final class RpoStore {
    private static final String FOLDER = "rpo/";

    private RpoStore() {}

    static String path(String packId) {
        return FOLDER + packId + ".json";
    }

    /** The saved values of a pack, or its defaults when nothing was saved or the file is damaged. Never throws. */
    public static RpoValues load(RpoConfig config) {
        try {
            ModFiles files = ModPlatform.files();
            byte[] bytes = files == null ? null : files.read(path(config.id()));
            return bytes == null ? new RpoValues(config) : RpoValues.fromJson(config, new String(bytes, StandardCharsets.UTF_8));
        } catch (Throwable t) {
            System.err.println("[VBV rpo] saved options of " + config.id() + " could not be read: " + t);
            return new RpoValues(config);
        }
    }

    /** Saves the values. Returns false when the storage refused (full, blocked, or not there). */
    public static boolean save(RpoValues values) {
        try {
            ModFiles files = ModPlatform.files();
            if (files == null) return false;
            String path = path(values.config().id());
            if (values.allDefault()) {
                files.delete(path);
                return true;
            }
            return files.write(path, values.toJson().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) {
            System.err.println("[VBV rpo] options of " + values.config().id() + " could not be saved: " + t);
            return false;
        }
    }
}

package com.melonman106.vbvclient.mods;

/**
 * The mod types the Imported Mods screen can hold. A type decides what a mod zip's manifest looks like and what the
 * rest of its files mean.
 *
 * <p>No game classes are used here, so this runs on a plain JVM and in the integrated-server worker.</p>
 */
public enum ModType {
    /** Data-only content mods: {@code info.json} (or a Fabric {@code fabric.mod.json}), JSON content lists and assets. */
    VBV("VBV mod"),
    /** Eaglercraft's Zeus mod system: {@code metadata.json}, {@code main.lua}, {@code lib/*.lua} and an optional pack. */
    LUA("Lua mod (Zeus)");

    /** Text shown in the Imported Mods screen, the launcher and the mod checker. */
    public final String label;

    ModType(String label) {
        this.label = label;
    }

    /** The type a manifest format belongs to. Both VBV and Fabric manifests are VBV-type mods. */
    public static ModType of(ModManifest.Format format) {
        return format == ModManifest.Format.LUA ? LUA : VBV;
    }
}

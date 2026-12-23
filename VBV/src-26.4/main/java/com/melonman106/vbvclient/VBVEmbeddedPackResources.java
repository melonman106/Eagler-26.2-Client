package com.melonman106.vbvclient;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.AbstractPackMetadataResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.IoSupplier;

/** Serves one bundled resource pack from the hosted asset map, under its own pack id. */
final class VBVEmbeddedPackResources extends AbstractPackMetadataResources implements PackResources {
    static final String PACK_ROOT = "vbvclient_packs/";

    private final Map<String, byte[]> files;
    private final byte[] packMeta;
    private final byte[] packIcon;

    VBVEmbeddedPackResources(PackLocationInfo location, Map<String, byte[]> files, byte[] packMeta, byte[] packIcon) {
        super(location);
        this.files = files;
        this.packMeta = packMeta;
        this.packIcon = packIcon;
    }

    private static IoSupplier<InputStream> supply(byte[] bytes) {
        return bytes == null ? null : () -> new ByteArrayInputStream(bytes);
    }

    @Override
    public IoSupplier<InputStream> getRootResource(String... path) {
        String joined = String.join("/", path);
        if ("pack.mcmeta".equals(joined)) return supply(packMeta);
        if ("pack.png".equals(joined)) return supply(packIcon);
        return null;
    }

    @Override
    public IoSupplier<InputStream> getResource(PackType type, Identifier location) {
        if (type != PackType.CLIENT_RESOURCES) return null;
        return supply(files.get("assets/" + location.getNamespace() + "/" + location.getPath()));
    }

    @Override
    public void listResources(PackType type, String namespace, String directory, PackResources.ResourceOutput output) {
        if (type != PackType.CLIENT_RESOURCES) return;
        String nsPrefix = "assets/" + namespace + "/";
        String prefix = directory.isEmpty() ? nsPrefix : nsPrefix + directory + "/";
        for (Map.Entry<String, byte[]> entry : files.entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith(prefix)) continue;
            Identifier id = Identifier.tryBuild(namespace, key.substring(nsPrefix.length()));
            if (id != null) output.accept(id, supply(entry.getValue()));
        }
    }

    @Override
    public Set<String> getNamespaces(PackType type) {
        if (type != PackType.CLIENT_RESOURCES) return Collections.emptySet();
        Set<String> namespaces = new LinkedHashSet<>();
        for (String key : files.keySet()) {
            if (!key.startsWith("assets/")) continue;
            int start = "assets/".length();
            int slash = key.indexOf('/', start);
            if (slash > start) namespaces.add(key.substring(start, slash));
        }
        return namespaces;
    }

    @Override
    public void close() {
        // The files live in the shared hosted asset map.
    }

    /** Reads the files for one pack from the hosted map, stripped of the pack's storage prefix. */
    static Map<String, byte[]> loadFiles(String packId, Map<String, byte[]> assets) {
        if (assets == null || assets.isEmpty()) return Collections.emptyMap();
        String prefix = PACK_ROOT + packId + "/";
        Map<String, byte[]> files = new TreeMap<>();
        for (Map.Entry<String, byte[]> entry : assets.entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith(prefix)) continue;
            files.put(key.substring(prefix.length()), entry.getValue());
        }
        return files;
    }

    /** The pack icon is also used by the Mods screen and sits outside the pack storage prefix. */
    static byte[] loadIcon(String packId, Map<String, byte[]> assets) {
        if (assets == null) return null;
        byte[] icon = assets.get("assets/vbvclient/textures/mods/" + packId + "/pack.png");
        return icon != null ? icon : assets.get("assets/vbvclient/mods/" + packId + "/pack.png");
    }
}

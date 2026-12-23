package com.melonman106.vbvclient.rpo;

import com.melonman106.vbvclient.mods.FabricFaker;
import com.melonman106.vbvclient.mods.ModPlatform;
import com.melonman106.vbvclient.mods.ModStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.IoSupplier;

/**
 * Finds the Respackopts description of a resource pack and turns it into an {@link Info}. The hook in
 * {@code Pack.open()} calls {@link #wrap}; a pack without a {@code respackopts.json5} at its root is returned exactly as
 * it was, so packs that do not use options are never touched.
 */
public final class RpoPacks {
    public static final String ROOT_FILE = "respackopts.json5";
    private static final int MAX_ROOT_BYTES = 4_000_000;
    private static final int MAX_RULE_BYTES = 64 * 1024;
    private static final int MAX_PRESET_BYTES = 64 * 1024;
    private static final String PRESET_PREFIX = "presets/";
    private static final String PRESET_SUFFIX = ".json5";

    private RpoPacks() {}

    /** What was found in one pack. Either {@link #pack()} is set, or {@link #error()} says why not. */
    public static final class Info {
        private final RpoPack pack;
        private final RpoValues values;
        private final String error;

        private Info(RpoPack pack, RpoValues values, String error) {
            this.pack = pack;
            this.values = values;
            this.error = error;
        }

        static Info failed(String error) {
            return new Info(null, null, error);
        }

        /** True when the pack's options can be shown and applied. */
        public boolean usable() {
            return pack != null && values != null;
        }

        public RpoPack pack() {
            return pack;
        }

        /** The player's values, loaded when the pack was inspected. Null unless {@link #usable()}. */
        public RpoValues values() {
            return values;
        }

        /** Why the pack's options cannot be used, in plain words, or null. */
        public String error() {
            return error;
        }

        public List<String> problems() {
            return pack == null ? Collections.emptyList() : pack.problems();
        }
    }

    /**
     * Called by {@code Pack.open()} with the resources it just opened. Returns them unchanged unless this is the page and
     * the pack has options. Never throws: a problem here must not stop a resource pack from loading.
     */
    public static PackResources wrap(PackResources resources) {
        try {
            if (resources == null || resources.getRootResource(ROOT_FILE) == null) return resources;
            if (ModPlatform.realm() != ModPlatform.Realm.PAGE) return resources;
            return new RpoPackResources(resources);
        } catch (Throwable t) {
            System.err.println("[VBV rpo] options of a resource pack were skipped: " + t);
            return resources;
        }
    }

    /** Same as {@link #wrap(PackResources)} for the resource stream a 26.4 pack opens. */
    public static Stream<PackResources> wrap(Stream<PackResources> resources) {
        try {
            return resources.map(RpoPacks::wrap);
        } catch (Throwable t) {
            System.err.println("[VBV rpo] options of a resource pack were skipped: " + t);
            return resources;
        }
    }

    /** Reads the pack's option files. Returns null when the pack has no respackopts.json5. */
    static Info inspect(PackResources resources) {
        IoSupplier<InputStream> root = resources.getRootResource(ROOT_FILE);
        if (root == null) return null;
        String rootText = readText(root, MAX_ROOT_BYTES);
        if (rootText == null) return Info.failed(ROOT_FILE + " could not be read or is too large");

        Map<String, String> rules = new LinkedHashMap<>();
        IoSupplier<InputStream> rootRule = resources.getRootResource(".rpo");
        if (rootRule != null) {
            String text = readText(rootRule, MAX_RULE_BYTES);
            if (text != null) rules.put(".rpo", text);
        }
        for (String namespace : resources.getNamespaces(PackType.CLIENT_RESOURCES)) {
            resources.listResources(PackType.CLIENT_RESOURCES, namespace, "", (id, supplier) -> {
                String path = id.getPath();
                if (!path.endsWith(".rpo") || rules.size() >= RpoRules.MAX_RULES) return;
                String text = readText(supplier, MAX_RULE_BYTES);
                if (text != null) rules.put("assets/" + namespace + "/" + path, text);
            });
        }

        Map<String, String> presets = new LinkedHashMap<>();
        resources.listResources(PackType.CLIENT_RESOURCES, "respackopts", "presets", (id, supplier) -> {
            String path = id.getPath();
            if (!path.startsWith(PRESET_PREFIX) || !path.endsWith(PRESET_SUFFIX) || presets.size() > RpoPack.MAX_PRESETS) return;
            String name = path.substring(PRESET_PREFIX.length(), path.length() - PRESET_SUFFIX.length());
            if (name.isEmpty() || name.indexOf('/') >= 0) return;
            String text = readText(supplier, MAX_PRESET_BYTES);
            if (text != null) presets.put(name, text);
        });

        RpoPack pack;
        try {
            pack = RpoPack.parse(rootText, rules, presets);
        } catch (Json5.ParseException e) {
            return Info.failed(ROOT_FILE + " cannot be used: " + e.getMessage());
        }
        if (!pack.supported()) {
            return Info.failed("this pack uses Respackopts format " + pack.config().version() + "; format " + RpoConfig.MIN_FORMAT
                + " or newer is needed, so its options are not applied");
        }
        return new Info(pack, RpoStore.load(pack.config()), null);
    }

    /** What conditions in the pack can ask about: the player's values, the game and mod versions, the date and the time. */
    static RpoScript.Env env(RpoValues values) {
        Calendar now = Calendar.getInstance();
        int[] today = {now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH)};
        int[] time = {now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), now.get(Calendar.SECOND)};
        return values.env(new VersionLookup(), today, time);
    }

    /** Looks up "minecraft", the faked Fabric pieces and the enabled imported mods; installed mods are listed once, on first use. */
    private static final class VersionLookup implements Function<String, String> {
        private Map<String, String> installed;

        @Override
        public String apply(String id) {
            String own = ModPlatform.nativeVersion(id);
            if (own != null) return own;
            FabricFaker.Provided faked = FabricFaker.find(id);
            if (faked != null) return faked.version();
            if (installed == null) installed = installedVersions();
            return installed.get(id);
        }
    }

    private static Map<String, String> installedVersions() {
        Map<String, String> versions = new HashMap<>();
        try {
            ModStore store = ModPlatform.store();
            if (store != null) {
                for (ModStore.Installed mod : store.installed()) {
                    if (mod.enabled() && mod.pkg() != null) versions.put(mod.id(), mod.pkg().manifest.version);
                }
            }
        } catch (Throwable t) {
            System.err.println("[VBV rpo] the imported mods could not be listed for version(): " + t);
        }
        return versions;
    }

    // ---- reading ----

    /** The bytes of a stream, or null when there are more than {@code max}. */
    static byte[] readBytes(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) != -1) {
            out.write(buffer, 0, n);
            if (out.size() > max) return null;
        }
        return out.toByteArray();
    }

    /** UTF-8 text of a file, or null when it is unreadable or larger than {@code maxBytes}. */
    static String readText(IoSupplier<InputStream> supplier, int maxBytes) {
        try (InputStream in = supplier.get()) {
            byte[] bytes = readBytes(in, maxBytes);
            return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}

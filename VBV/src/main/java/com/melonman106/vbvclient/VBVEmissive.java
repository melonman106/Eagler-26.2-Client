package com.melonman106.vbvclient;

import java.io.BufferedReader;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * OptiFine emissive textures: a second texture drawn over a model with full brightness.
 *
 * <p>A pack puts {@code <texture>_e.png} next to {@code <texture>.png} (the suffix is configurable
 * with {@code optifine/emissive.properties: suffix.emissive=_e}). OptiFine draws the companion
 * texture on top of blocks, items, mobs and block entities without the lightmap. This port finds
 * every base texture that has a companion while the resource packs reload, and
 * {@link #emissiveRenderType(RenderType)} supplies the entity-format render type the patched
 * {@code SubmitNodeCollection.submitModel} uses for a second fullbright draw.</p>
 *
 * <p>The two hooks are inert when no pack provides emissive textures. Companions are resolved on
 * demand (once per base texture, cached until the next pack reload) rather than by scanning every
 * texture during loading. The switch is saved by {@link VBVConfigStore} under
 * {@code emissive.enabled}. Entity models, armour layers and
 * model-based block entities drawn through the model submit path are covered. Chunk block models
 * and ordinary item quads are not: they are submitted as atlas sprites/baked quads, where an
 * emissive companion is a separate atlas sprite rather than a texture the render type can bind.
 * Specially layered models only glow when their own layer texture has a companion. Armor trims use
 * OptiFine's material suffix scheme and are not special-cased.</p>
 */
public final class VBVEmissive {
    private static final String LOG = "[VBV Emissive] ";
    private static final String PROPERTIES_PATH = "optifine/emissive.properties";
    private static final String ENABLED_KEY = "emissive.enabled";
    private static final String DEFAULT_SUFFIX = "_e";
    /** Bounds the negative cache; a pack with more textures than this simply re-checks the rest. */
    private static final int MAX_LOOKUPS = 100_000;
    private static final int MAX_PROPERTIES_BYTES = 64 * 1024;
    private static final int MAX_SUFFIX_LENGTH = 32;
    private static final int MAX_NOTES = 8;

    private static volatile boolean enabled = true;
    private static volatile Boolean loaded;
    /** Guards the two lookup caches; both are only touched by the render/reload threads. */
    private static final Object CACHE_LOCK = new Object();
    /** Base texture id to emissive companion, filled when a render type first asks for it. */
    private static final Map<String, Identifier> companions = new HashMap<>();
    /** Base textures with no companion in the current packs, so a frame does not retry them. */
    private static final Set<String> missing = new HashSet<>();
    private static volatile ResourceManager resources;
    private static volatile String suffix = DEFAULT_SUFFIX;
    private static volatile List<String> notes = List.of();

    private VBVEmissive() {}

    // ------------------------------------------------------------------------------------------------
    // Switch and report.

    public static boolean isEnabled() {
        ensureLoaded();
        return enabled;
    }

    public static void setEnabled(boolean value) {
        restoreEnabled(value);
        try {
            VBVConfigStore.writeString(ENABLED_KEY, Boolean.toString(value));
        } catch (Throwable ignored) {
        }
    }

    /** Applies the saved switch without writing it back during start-up. */
    public static void restoreEnabled(boolean value) {
        loaded = value;
        enabled = value;
    }

    public static void toggle() {
        setEnabled(!isEnabled());
    }

    private static void ensureLoaded() {
        if (loaded != null) return;
        synchronized (VBVEmissive.class) {
            if (loaded != null) return;
            boolean value = true;
            try {
                String saved = VBVConfigStore.readString(ENABLED_KEY, "true");
                value = saved == null || !"false".equalsIgnoreCase(saved.trim());
            } catch (Throwable ignored) {
            }
            enabled = value;
            loaded = value;
        }
    }

    /** How many base textures have an emissive companion, for the Mods/diagnostics screens. */
    public static int companionCount() {
        synchronized (CACHE_LOCK) {
            return companions.size();
        }
    }

    public static String suffix() {
        return suffix;
    }

    public static String summary() {
        if (!isEnabled()) return "Emissive textures: OFF. OptiFine _e overlays are not drawn.";
        int count;
        synchronized (CACHE_LOCK) {
            count = companions.size();
        }
        return "Emissive textures: ON, " + count + " companion texture(s) resolved, suffix '"
            + suffix + "'. Companions are checked when a model first draws, so a large pack does not "
            + "scan every texture during loading.";
    }

    public static List<String> notes() {
        return notes;
    }

    // ------------------------------------------------------------------------------------------------
    // Resource scan.

    /**
     * Starts a fresh emissive lookup for the selected packs. Called from the patched
     * {@code EntityRenderDispatcher.onResourceManagerReload}. Nothing is scanned here: the old
     * implementation walked every texture in every pack during loading, which is very slow with a
     * large pack and could leave the client on a black canvas after the boot timeout. Each base
     * texture is checked once, when a model that uses it is first drawn.
     */
    public static void reload(ResourceManager manager) {
        if (manager == null) return;
        try {
            String nextSuffix = readSuffix(manager);
            resources = manager;
            synchronized (CACHE_LOCK) {
                companions.clear();
                missing.clear();
            }
            suffix = nextSuffix;
            List<String> nextNotes = new ArrayList<>();
            if (!nextSuffix.equals(DEFAULT_SUFFIX)) {
                addNote(nextNotes, "suffix.emissive is '" + nextSuffix + "' (the default is '" + DEFAULT_SUFFIX + "')");
            }
            notes = List.copyOf(nextNotes);
            log("emissive companions are resolved on demand, suffix '" + nextSuffix + "'");
        } catch (Throwable t) {
            resources = null;
            synchronized (CACHE_LOCK) {
                companions.clear();
                missing.clear();
            }
            notes = List.of("emissive textures could not be read: " + t);
            log("could not read emissive textures: " + t);
        }
    }

    private static String readSuffix(ResourceManager manager) {
        Optional<Resource> resource = Optional.empty();
        try {
            resource = manager.getResource(Identifier.withDefaultNamespace(PROPERTIES_PATH));
        } catch (Throwable ignored) {
        }
        if (resource.isEmpty()) {
            // A few packs put the properties file in their own namespace. The game only reads the
            // minecraft one; do the same unless it is absent.
            for (String namespace : manager.getNamespaces()) {
                if ("minecraft".equals(namespace)) continue;
                try {
                    Optional<Resource> candidate = manager.getResource(
                        Identifier.fromNamespaceAndPath(namespace, PROPERTIES_PATH));
                    if (candidate.isPresent()) {
                        resource = candidate;
                        break;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        if (resource.isEmpty()) return DEFAULT_SUFFIX;
        try (Reader reader = resource.get().openAsReader()) {
            return parseSuffix(reader);
        } catch (Throwable t) {
            log("could not read " + PROPERTIES_PATH + ": " + t);
            return DEFAULT_SUFFIX;
        }
    }

    private static String parseSuffix(Reader source) throws java.io.IOException {
        BufferedReader reader = source instanceof BufferedReader buffered ? buffered : new BufferedReader(source);
        String value = null;
        int read = 0;
        String line;
        while ((line = reader.readLine()) != null) {
            read += line.length() + 1;
            if (read > MAX_PROPERTIES_BYTES) break;
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!")) continue;
            int split = trimmed.indexOf('=');
            int colon = trimmed.indexOf(':');
            if (split < 0 || (colon >= 0 && colon < split)) split = colon;
            if (split <= 0) continue;
            String key = trimmed.substring(0, split).trim().toLowerCase(Locale.ROOT);
            if (!key.equals("suffix.emissive")) continue;
            value = unquote(trimmed.substring(split + 1).trim());
        }
        return validSuffix(value) ? value : DEFAULT_SUFFIX;
    }

    private static String unquote(String value) {
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    private static boolean validSuffix(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_SUFFIX_LENGTH) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!(c == '_' || c == '-' || c == '.' || (c >= 'a' && c <= 'z')
                || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9'))) {
                return false;
            }
        }
        return !value.contains("..");
    }

    // ------------------------------------------------------------------------------------------------
    // Render hook.

    /**
     * The fullbright render type for {@code base}'s emissive companion, or null when the render
     * type has no texture, the feature is off, or the pack supplies no companion. Called from the
     * patched {@code SubmitNodeCollection.submitModel}; the base model is submitted a second time
     * with this type and full block/sky light. The emissive pipeline ignores the lightmap, so the
     * companion stays bright in dark caves and at night.
     */
    public static RenderType emissiveRenderType(RenderType base) {
        if (!isEnabled() || base == null || base.isOutline()) return null;
        Identifier texture;
        try {
            texture = base.vbvTexture();
        } catch (Throwable ignored) {
            return null;
        }
        if (texture == null) return null;
        Identifier companion = companion(texture);
        if (companion == null || companion.equals(texture)) return null;
        try {
            return RenderTypes.entityTranslucentEmissive(companion);
        } catch (Throwable t) {
            // A pack can name a companion that the texture manager cannot bind. Skipping the
            // second pass keeps the model visible instead of taking the whole frame down.
            noteMissing(texture.toString());
            return null;
        }
    }

    /** The companion texture for a base texture, or null. Exposed for diagnostics and tests. */
    public static Identifier companion(Identifier baseTexture) {
        if (baseTexture == null || !isEnabled()) return null;
        String key = baseTexture.toString();
        synchronized (CACHE_LOCK) {
            Identifier cached = companions.get(key);
            if (cached != null) return cached;
            if (missing.contains(key)) return null;
        }
        ResourceManager manager = resources;
        String currentSuffix = suffix;
        if (manager == null || currentSuffix == null || currentSuffix.isEmpty()) return null;
        String path = baseTexture.getPath();
        if (!path.endsWith(".png")) {
            noteMissing(key);
            return null;
        }
        String companionPath = path.substring(0, path.length() - 4) + currentSuffix + ".png";
        try {
            Identifier candidate = Identifier.fromNamespaceAndPath(baseTexture.getNamespace(), companionPath);
            if (manager.getResource(candidate).isPresent()) {
                synchronized (CACHE_LOCK) {
                    companions.put(key, candidate);
                }
                return candidate;
            }
        } catch (Throwable ignored) {
        }
        noteMissing(key);
        return null;
    }

    private static void noteMissing(String key) {
        synchronized (CACHE_LOCK) {
            if (missing.size() < MAX_LOOKUPS) missing.add(key);
        }
    }

    private static void addNote(List<String> target, String message) {
        if (target.size() < MAX_NOTES && message != null) target.add(message);
    }

    private static void log(String message) {
        System.out.println(LOG + message);
    }
}

package com.melonman106.vbvclient;

import com.melonman106.vbvclient.mods.ModPlatform;
import com.melonman106.vbvclient.mods.ModStore;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Named launcher instances. Each one remembers which switchable built-in mods and which imported mods are on.
 *
 * <p>Built-in mods switch live through {@link VBVModToggles}. Imported mods are registered once at start-up, so a
 * change there only takes effect after the page reloads; {@link #apply(Instance)} reports that case and the launcher
 * offers the reload button.</p>
 */
public final class VBVInstances {
    private static final String KEY = "launcher.instances.v1";
    private static final String[] HUD_HEAVY = {
        "ukus-armor-hud", "simple-hud-enhanced", "vbv-minimap", "jade", "chatheads", "betterf3",
        "vbv-potion-hud", "appleskin"
    };

    private static final List<Instance> INSTANCES = new ArrayList<>();
    private static String activeId = "";
    private static boolean loaded;
    /**
     * The client's built-in switch reader. It is a supplier so the server worker, which has no
     * client classes, can compile this class and keep the empty default.
     */
    private static volatile Supplier<Set<String>> builtinSeed = () -> new LinkedHashSet<>();
    /** True after an imported switch; only a page reload can put the new set into the running game. */
    private static boolean importedPending;

    private VBVInstances() {}

    /** One saved set of mod switches. */
    public static final class Instance {
        public final String id;
        public String name;
        public final Set<String> builtins;
        public final Set<String> imported;

        Instance(String id, String name, Set<String> builtins, Set<String> imported) {
            this.id = id;
            this.name = name;
            this.builtins = new LinkedHashSet<>(builtins);
            this.imported = new LinkedHashSet<>(imported);
        }

        Instance copy(String newId, String newName) {
            return new Instance(newId, newName, builtins, imported);
        }

        public int builtinCount() { return builtins.size(); }
        public int importedCount() { return imported.size(); }
    }

    /** What applying an instance changed. */
    public static final class Applied {
        public final boolean importedChanged;
        public final boolean failed;

        Applied(boolean importedChanged, boolean failed) {
            this.importedChanged = importedChanged;
            this.failed = failed;
        }
    }

    public static synchronized void load() {
        if (loaded) return;
        loaded = true;
        try {
            String raw = VBVConfigStore.readString(KEY, "");
            for (String line : raw.split("\\n")) {
                if (line.startsWith("active=")) {
                    activeId = line.substring("active=".length()).trim();
                    continue;
                }
                String[] parts = line.split("\\t", -1);
                if (parts.length < 2 || parts[0].isEmpty() || parts[1].isEmpty()) continue;
                Set<String> builtins = new LinkedHashSet<>();
                if (parts.length > 2) for (String id : parts[2].split(",")) if (!id.isEmpty()) builtins.add(id);
                Set<String> imported = new LinkedHashSet<>();
                if (parts.length > 3) for (String id : parts[3].split(",")) if (!id.isEmpty()) imported.add(id);
                INSTANCES.add(new Instance(parts[0], parts[1], builtins, imported));
            }
        } catch (RuntimeException ignored) {
            INSTANCES.clear();
        }
        if (INSTANCES.isEmpty()) seed();
        Instance active = find(activeId);
        if (active == null) {
            active = INSTANCES.get(0);
            activeId = active.id;
            save();
        }
    }

    /** First run: a default set from the current switches, plus ready-made PvP and Shaders sets. */
    private static void seed() {
        Set<String> builtins = currentBuiltins();
        Set<String> imported = currentImported();
        Instance base = new Instance("default", "Default", builtins, imported);
        INSTANCES.add(base);

        Set<String> pvp = new LinkedHashSet<>(builtins);
        for (String id : HUD_HEAVY) pvp.remove(id);
        INSTANCES.add(new Instance("pvp", "PvP", pvp, imported));

        Set<String> visual = new LinkedHashSet<>(builtins);
        visual.add("vbv-optifine");
        visual.add("vbv-polytone");
        visual.add("punchy");
        INSTANCES.add(new Instance("shaders", "Shaders", visual, imported));
        activeId = "default";
        save();
    }

    public static synchronized List<Instance> all() {
        load();
        return INSTANCES;
    }

    public static synchronized Instance active() {
        load();
        Instance active = find(activeId);
        return active != null ? active : INSTANCES.get(0);
    }

    public static synchronized Instance find(String id) {
        for (Instance instance : INSTANCES) if (instance.id.equals(id)) return instance;
        return null;
    }

    public static synchronized void setActive(String id) {
        load();
        if (find(id) != null) {
            activeId = id;
            save();
        }
    }

    public static synchronized Instance create(String name) {
        load();
        String clean = name == null ? "" : name.replace('\t', ' ').replace('\n', ' ').trim();
        if (clean.isEmpty()) clean = "New Instance";
        if (clean.length() > 28) clean = clean.substring(0, 28);
        String id = "inst-" + System.currentTimeMillis();
        Instance source = active();
        Instance created = source.copy(id, clean);
        INSTANCES.add(created);
        activeId = id;
        save();
        return created;
    }

    public static synchronized boolean delete(String id) {
        load();
        if (INSTANCES.size() <= 1) return false;
        Instance instance = find(id);
        if (instance == null) return false;
        INSTANCES.remove(instance);
        if (activeId.equals(id)) activeId = INSTANCES.get(0).id;
        save();
        return true;
    }

    /** True while an imported switch is waiting for the page reload. */
    public static synchronized boolean importedPending() {
        return importedPending;
    }

    /** Applies the active set. Returns whether imported mods need the page reload. */
    public static synchronized Applied applyActive() {
        return apply(active());
    }

    public static synchronized Applied apply(Instance instance) {
        if (instance == null) return new Applied(false, true);
        boolean failed = false;
        List<String> builtins = new ArrayList<>();
        for (VBVModInfo info : VBVClient.getMods()) {
            if (VBVModToggles.canToggle(info.id())) builtins.add(info.id());
        }
        for (String id : builtins) {
            boolean wanted = instance.builtins.contains(id);
            if (VBVModToggles.isEnabled(id) != wanted) {
                try {
                    VBVModToggles.setEnabled(id, wanted, false);
                } catch (RuntimeException error) {
                    failed = true;
                }
            }
        }
        try {
            VBVConfigStore.saveAll();
        } catch (RuntimeException ignored) {
            failed = true;
        }

        ModStore store = ModPlatform.store();
        if (store != null) {
            for (ModStore.Installed mod : store.installed()) {
                boolean wanted = instance.imported.contains(mod.id());
                if (mod.enabled() != wanted) {
                    importedPending = true;
                    if (!store.setEnabled(mod.id(), wanted)) failed = true;
                }
            }
        }
        if (importedPending) VBVLauncherMods.refresh();
        return new Applied(importedPending, failed);
    }

    /** Switches one built-in mod in the active instance and applies it at once. */
    public static synchronized void setBuiltin(String id, boolean enabled) {
        load();
        Instance active = active();
        if (enabled) active.builtins.add(id); else active.builtins.remove(id);
        save();
        VBVModToggles.setEnabled(id, enabled);
    }

    /**
     * Applies the built-in set chosen on the pre-game launcher and makes that instance active.
     * Imported switches are written to the mod store by {@code ModBootstrap} before registration,
     * and the launcher saves its imported set with the instance, so this method leaves imported
     * mods alone. A file added to the Mods folder during this start stays in every instance.
     */
    public static synchronized void applyLauncherChoice(String id, Set<String> builtins) {
        load();
        Instance target = id == null ? null : find(id);
        if (target == null) target = active();
        target.builtins.clear();
        if (builtins != null) target.builtins.addAll(builtins);
        activeId = target.id;
        save();
        for (VBVModInfo info : VBVClient.getMods()) {
            if (!VBVModToggles.canToggle(info.id())) continue;
            boolean wanted = target.builtins.contains(info.id());
            try {
                if (VBVModToggles.isEnabled(info.id()) != wanted) {
                    VBVModToggles.setEnabled(info.id(), wanted, false);
                }
            } catch (RuntimeException ignored) {
                // A feature that cannot switch must not stop the rest of the launcher choice.
            }
        }
        try {
            VBVConfigStore.saveAll();
        } catch (RuntimeException ignored) {
            // Keep the in-memory choice for this session even if browser storage is blocked.
        }
    }

    /** Switches one imported mod in the active instance. Returns true when the page must reload. */
    public static synchronized boolean setImported(String id, boolean enabled) {
        load();
        Instance active = active();
        if (enabled) active.imported.add(id); else active.imported.remove(id);
        save();
        ModStore store = ModPlatform.store();
        if (store == null) return false;
        store.setEnabled(id, enabled);
        VBVLauncherMods.refresh();
        importedPending = true;
        return true;
    }

    /**
     * Adds mods read from the Mods folder during this start to every saved instance. It does not
     * seed instances before the client has its built-in mod list; without a saved config there is
     * nothing to update, and the normal seed reads the store after the mods are registered.
     */
    public static synchronized void addImportedToAllIfStored(Collection<String> ids) {
        if (ids == null || ids.isEmpty()) return;
        String raw;
        try {
            raw = VBVConfigStore.readString(KEY, "");
        } catch (RuntimeException e) {
            return;
        }
        if (raw == null || raw.isEmpty() || raw.indexOf('\t') < 0) return;
        load();
        boolean changed = false;
        for (String id : ids) {
            if (id == null || id.isBlank()) continue;
            for (Instance instance : INSTANCES) changed |= instance.imported.add(id);
        }
        if (changed) save();
    }

    /** A newly imported mod joins the active set and waits for the page reload. */
    public static synchronized void addImported(String id) {
        if (id == null || id.isBlank()) return;
        load();
        active().imported.add(id);
        save();
        importedPending = true;
    }

    /** A removed mod leaves every instance, so a later import starts clean. */
    public static synchronized void removeImported(String id) {
        if (id == null || id.isBlank()) return;
        load();
        boolean changed = false;
        for (Instance instance : INSTANCES) changed |= instance.imported.remove(id);
        if (changed) save();
        importedPending = true;
    }

    public static synchronized void save() {
        StringBuilder raw = new StringBuilder();
        raw.append("active=").append(activeId).append('\n');
        for (Instance instance : INSTANCES) {
            raw.append(instance.id).append('\t').append(instance.name).append('\t')
                .append(String.join(",", instance.builtins)).append('\t')
                .append(String.join(",", instance.imported)).append('\n');
        }
        VBVConfigStore.writeString(KEY, raw.toString());
    }

    /**
     * Reads the live built-in switches. Only the client calls this: it is the supplier that
     * {@link VBVClient#init()} installs, so the shared seed path never names a client class.
     */
    static Set<String> clientBuiltins() {
        Set<String> enabled = new LinkedHashSet<>();
        try {
            for (VBVModInfo info : VBVClient.getMods()) {
                if (VBVModToggles.canToggle(info.id()) && VBVModToggles.isEnabled(info.id())) enabled.add(info.id());
            }
        } catch (RuntimeException ignored) {
            // a first run before the client list is ready: an empty set is still a valid default
        }
        return enabled;
    }

    /** Installed by {@link VBVClient#init()}; the server worker keeps the empty default. */
    static void setBuiltinSeed(Supplier<Set<String>> supplier) {
        builtinSeed = supplier == null ? () -> new LinkedHashSet<>() : supplier;
    }

    private static Set<String> currentBuiltins() {
        try {
            return new LinkedHashSet<>(builtinSeed.get());
        } catch (RuntimeException ignored) {
            return new LinkedHashSet<>();
        }
    }

    private static Set<String> currentImported() {
        Set<String> enabled = new LinkedHashSet<>();
        try {
            ModStore store = ModPlatform.store();
            if (store != null) {
                for (ModStore.Installed mod : store.installed()) {
                    if (mod.enabled()) enabled.add(mod.id());
                }
            }
        } catch (RuntimeException ignored) {
            // storage may not be open yet
        }
        return enabled;
    }

}

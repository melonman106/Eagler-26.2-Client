package com.melonman106.vbvclient.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The "mods list" the client tells a server when it joins: the game, the (emulated) Fabric Loader and Fabric API, this
 * client, and every imported mod that is loaded, turned on and allowed on that server. A mod that is turned off, or whose
 * rule does not allow the server, is not in it.
 *
 * <p>Honesty about the emulation is part of the format: the loader and Fabric API are not real, so their entries say
 * {@code "emulated": true} and how much is behind them ({@code "backing"}). Nothing here changes the client brand.</p>
 *
 * <p>The list is sent as JSON text in a custom payload, and a server that does not know the payload ignores it. Vanilla
 * servers refuse custom payloads over 32767 bytes, so the list is cut to {@link #MAX_BYTES} (with
 * {@code "truncated": true}) instead of ever going over. No game classes are used here.</p>
 */
public final class ModsList {
    public static final int FORMAT = 1;
    public static final int MAX_BYTES = 24_000;
    /** The entries that are always kept when the list has to be cut: game, loader, Fabric API, this client. */
    private static final int CORE = 4;

    /** One line of the list. {@code kind} is "game", "loader", "api", "client" or "mod". */
    public record Entry(String id, String name, String version, String kind, boolean emulated, String backing) {}

    /** What to build the list from. {@code loaded} is what the game registered this session. */
    public record Input(String address, String clientVersion, String minecraftVersion, List<ModPackage> loaded,
                        Predicate<String> enabledNow, Function<ModManifest, ModServers.Rule> ruleOf) {}

    /** The list, as text and as entries, and the loaded mods that were left out with the reason. */
    public record Result(String json, List<Entry> entries, boolean truncated, Map<String, String> leftOut) {}

    private ModsList() {}

    private static Entry emulated(FabricFaker.Provided provided, String kind) {
        return new Entry(provided.id(), provided.name(), provided.version(), kind, true, provided.backing().name().toLowerCase(java.util.Locale.ROOT));
    }

    public static Result build(Input in) {
        List<Entry> core = new ArrayList<>();
        core.add(new Entry("minecraft", "Minecraft", in.minecraftVersion(), "game", false, ""));
        core.add(emulated(FabricFaker.find("fabricloader"), "loader"));
        core.add(emulated(FabricFaker.find("fabric-api"), "api"));
        core.add(new Entry("vbvclient", "ViaBackportVisuals Client", in.clientVersion(), "client", false, ""));

        List<ModPackage> loaded = new ArrayList<>(in.loaded());
        loaded.sort(Comparator.comparing((ModPackage pkg) -> pkg.manifest.id));

        Map<String, String> leftOut = new LinkedHashMap<>();
        List<Entry> mods = new ArrayList<>();
        Map<String, Entry> extras = new LinkedHashMap<>();
        for (ModPackage pkg : loaded) {
            ModManifest m = pkg.manifest;
            if (!in.enabledNow().test(m.id)) {
                leftOut.put(m.id, "turned off");
                continue;
            }
            if (!ModServers.allowed(in.ruleOf().apply(m), in.address())) {
                leftOut.put(m.id, "not allowed on this server");
                continue;
            }
            mods.add(new Entry(m.id, m.name, m.version, "mod", false, ""));
            // The emulated mods it names (Forge, a Fabric API module...) are reported too, so a server sees what it relies on.
            for (FabricFaker.Dependency dep : m.dependencies) {
                if (dep.kind() == FabricFaker.Kind.CONFLICTS || dep.kind() == FabricFaker.Kind.BREAKS) continue;
                FabricFaker.Provided provided = FabricFaker.find(dep.id());
                if (provided == null || provided.id().equals("minecraft") || provided.id().equals("java")
                    || provided.id().equals("fabricloader") || provided.id().equals("fabric-api")) continue;
                extras.putIfAbsent(provided.id(), emulated(provided, FabricFaker.isLoader(provided.id()) ? "loader" : "api"));
            }
        }

        List<Entry> entries = new ArrayList<>(core);
        entries.addAll(mods);
        List<Entry> extraList = new ArrayList<>(extras.values());
        extraList.sort(Comparator.comparing(Entry::id));
        entries.addAll(extraList);

        boolean truncated = false;
        String json = toJson(in, entries, false);
        while (json.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES && entries.size() > CORE) {
            entries.remove(entries.size() - 1);
            truncated = true;
            json = toJson(in, entries, true);
        }
        return new Result(json, List.copyOf(entries), truncated, leftOut);
    }

    private static String toJson(Input in, List<Entry> entries, boolean truncated) {
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT);
        root.addProperty("client", "vbvclient");
        root.addProperty("clientVersion", in.clientVersion());
        root.addProperty("minecraft", in.minecraftVersion());
        JsonArray array = new JsonArray();
        for (Entry entry : entries) {
            JsonObject o = new JsonObject();
            o.addProperty("id", entry.id());
            o.addProperty("name", entry.name());
            o.addProperty("version", entry.version());
            o.addProperty("kind", entry.kind());
            if (entry.emulated()) {
                o.addProperty("emulated", true);
                o.addProperty("backing", entry.backing());
            }
            array.add(o);
        }
        root.add("mods", array);
        if (truncated) root.addProperty("truncated", true);
        return root.toString();
    }
}

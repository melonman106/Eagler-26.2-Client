package com.melonman106.vbvclient.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * The imported mods: stored as the original {@code .zip} files in a {@code mods/} folder, plus one small
 * {@code state.json} (which mods are turned off, and whether safe mode is on). Both the client and the
 * integrated-server worker read the same store and compute the same {@link Plan}, so they register the same content
 * in the same order.
 *
 * <p>No game classes are used here; {@link ModFiles} is the only thing that touches storage.</p>
 */
public final class ModStore {
    public static final String FOLDER = "mods";
    private static final String STATE = FOLDER + "/state.json";

    private final ModFiles files;
    private final Function<String, String> nativeVersions;

    /**
     * @param nativeVersions version of a built-in mod of this client by id, or null (used for "requires" and to refuse
     *                       imported mods that reuse a built-in id)
     */
    public ModStore(ModFiles files, Function<String, String> nativeVersions) {
        this.files = files;
        this.nativeVersions = nativeVersions;
    }

    /** What happened to an import. */
    public record InstallResult(boolean ok, String id, String replacedVersion, List<String> problems, List<String> warnings) {}

    /** One stored mod. {@code pkg} is null when the stored zip could not be read any more. */
    public record Installed(String id, ModPackage pkg, boolean enabled, List<String> problems) {}

    /**
     * The mods that will load, why the others will not, which enabled mods are a type this client keeps but cannot run
     * (Lua mods), and what the faked Fabric pieces mean for each.
     */
    public record Plan(List<ModPackage> active, Map<String, List<String>> blocked, Map<String, FabricFaker.Resolution> resolutions,
                       Set<String> unsupported, boolean safeMode, String safeModeReason) {
        public boolean isActive(String id) {
            for (ModPackage pkg : active) if (pkg.manifest.id.equals(id)) return true;
            return false;
        }

        /** True when the mod is kept and enabled, but its mod type is not run by this client version (Lua mods). */
        public boolean isUnsupported(String id) {
            return unsupported.contains(id);
        }
    }

    // ---- state ----

    private JsonObject state() {
        byte[] bytes = files.read(STATE);
        if (bytes != null) {
            try {
                JsonElement parsed = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
                if (parsed.isJsonObject()) return parsed.getAsJsonObject();
            } catch (JsonParseException | IllegalStateException ignored) {
                // a damaged state file just means "everything on, safe mode off"
            }
        }
        return new JsonObject();
    }

    private boolean saveState(JsonObject state) {
        return files.write(STATE, state.toString().getBytes(StandardCharsets.UTF_8));
    }

    private Set<String> disabled(JsonObject state) {
        Set<String> out = new HashSet<>();
        JsonElement list = state.get("disabled");
        if (list != null && list.isJsonArray()) {
            for (JsonElement entry : list.getAsJsonArray()) if (entry.isJsonPrimitive()) out.add(entry.getAsString());
        }
        return out;
    }

    public boolean safeMode() {
        JsonElement value = state().get("safe_mode");
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean() && value.getAsBoolean();
    }

    /** Turning safe mode off also clears a tripped boot guard. */
    public boolean setSafeMode(boolean on) {
        return setSafeMode(on, "Safe mode was turned on.");
    }

    /** As {@link #setSafeMode(boolean)}; the reason is only used when safe mode was not already on with one. */
    public boolean setSafeMode(boolean on, String reason) {
        JsonObject state = state();
        state.addProperty("safe_mode", on);
        if (!on) {
            state.remove("registering");
            state.remove("safe_reason");
        } else if (!state.has("safe_reason")) {
            state.addProperty("safe_reason", reason);
        }
        return saveState(state);
    }

    // ---- interop values ----

    /**
     * The numbers imported mods published and changed while playing, from {@code state.json} under
     * {@code "interop": {"n": {...}}}. A damaged entry is simply left out.
     */
    public Map<String, Double> interopNumbers() {
        Map<String, Double> out = new java.util.LinkedHashMap<>();
        JsonElement all = state().get("interop");
        if (all == null || !all.isJsonObject()) return out;
        JsonElement numbers = all.getAsJsonObject().get("n");
        if (numbers == null || !numbers.isJsonObject()) return out;
        for (Map.Entry<String, JsonElement> entry : numbers.getAsJsonObject().entrySet()) {
            if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isNumber()) {
                out.put(entry.getKey(), entry.getValue().getAsDouble());
            }
        }
        return out;
    }

    /** The text values imported mods published, from {@code state.json} under {@code "interop": {"t": {...}}}. */
    public Map<String, String> interopText() {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        JsonElement all = state().get("interop");
        if (all == null || !all.isJsonObject()) return out;
        JsonElement texts = all.getAsJsonObject().get("t");
        if (texts == null || !texts.isJsonObject()) return out;
        for (Map.Entry<String, JsonElement> entry : texts.getAsJsonObject().entrySet()) {
            if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isString()) {
                out.put(entry.getKey(), entry.getValue().getAsString());
            }
        }
        return out;
    }

    /** Stores the numbers mods changed. Text values are left as they were. Never throws into a tick. */
    public boolean saveInterop(Map<String, Double> numbers) {
        try {
            JsonObject state = state();
            JsonElement all = state.get("interop");
            JsonObject interop = all != null && all.isJsonObject() ? all.getAsJsonObject() : new JsonObject();
            JsonObject stored = new JsonObject();
            for (Map.Entry<String, Double> entry : numbers.entrySet()) {
                if (entry.getValue() == null || entry.getValue().isNaN()) continue;
                stored.addProperty(entry.getKey(), entry.getValue());
            }
            interop.add("n", stored);
            state.add("interop", interop);
            return saveState(state);
        } catch (Throwable t) {
            return false;
        }
    }

    // ---- boot guard ----

    /**
     * Called just before mods are registered. If the previous start never reached {@link #endRegistration()}, something
     * crashed while registering mods, so safe mode is switched on (and stays on until the player turns it off).
     *
     * @return true when the guard tripped just now
     */
    public boolean beginRegistration() {
        JsonObject state = state();
        boolean tripped = state.has("registering") && state.get("registering").isJsonPrimitive() && state.get("registering").getAsBoolean();
        if (tripped) {
            state.addProperty("safe_mode", true);
            state.addProperty("safe_reason", "The last start stopped while loading mods, so mods were turned off.");
            state.remove("registering");
        } else if (!safeModeFrom(state)) {
            state.addProperty("registering", true);
        }
        saveState(state);
        return tripped;
    }

    public void endRegistration() {
        JsonObject state = state();
        if (state.has("registering")) {
            state.remove("registering");
            saveState(state);
        }
    }

    private static boolean safeModeFrom(JsonObject state) {
        JsonElement value = state.get("safe_mode");
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean() && value.getAsBoolean();
    }

    // ---- listing ----

    /**
     * True when nothing of the mods system has ever been written: no imported file, no state, no snapshot. Start-up uses
     * this to skip every write on a game that has never imported a mod (the common case), so the feature costs those
     * players nothing.
     */
    public boolean nothingStored() {
        return files.list(FOLDER).isEmpty() && files.read(APPLIED_JSON) == null && files.read(STATE) == null;
    }

    public List<Installed> installed() {
        Set<String> off = disabled(state());
        Map<String, Installed> sorted = new TreeMap<>();
        for (String name : files.list(FOLDER)) {
            if (!name.endsWith(".zip")) continue;
            String id = name.substring(0, name.length() - 4);
            if (!ModManifest.ID.matcher(id).matches()) continue;
            byte[] bytes = files.read(FOLDER + "/" + name);
            if (bytes == null) {
                sorted.put(id, new Installed(id, null, !off.contains(id), List.of("The stored file could not be read.")));
                continue;
            }
            ModPackage pkg = ModPackage.read(bytes);
            if (pkg.manifest == null || !pkg.manifest.id.equals(id)) {
                List<String> problems = new ArrayList<>(pkg.problems);
                if (pkg.manifest != null) problems.add("The stored file is named " + id + ".zip but contains the mod \"" + pkg.manifest.id + "\".");
                if (problems.isEmpty()) problems.add("The stored file is not a valid mod.");
                sorted.put(id, new Installed(id, null, !off.contains(id), problems));
            } else {
                sorted.put(id, new Installed(id, pkg, !off.contains(id), pkg.problems));
            }
        }
        return new ArrayList<>(sorted.values());
    }

    // ---- changes ----

    /**
     * Stores a mod the player imported by hand. If the same mod also came from the mods folder, that version of the
     * folder's file is from now on left alone, so the import sticks until the file in the folder changes.
     */
    public InstallResult install(byte[] zip) {
        return install(zip, null);
    }

    /**
     * Installs a download that a list (a server's required mods, or a pack) names. When {@code expectedId} is not
     * null, the zip must declare that id; anything else is refused before a byte is written, so a file cannot be
     * installed under a name the player did not confirm.
     */
    public InstallResult install(byte[] zip, String expectedId) {
        InstallResult result = installZip(zip, expectedId);
        if (result.ok()) skipFolderFilesOf(result.id());
        return result;
    }

    private InstallResult installZip(byte[] zip, String expectedId) {
        ModPackage pkg = ModPackage.read(zip);
        List<String> problems = new ArrayList<>(pkg.problems);
        if (pkg.manifest == null || !problems.isEmpty()) {
            return new InstallResult(false, pkg.manifest == null ? null : pkg.manifest.id, null, problems, new ArrayList<>(pkg.warnings));
        }
        String id = pkg.manifest.id;
        if (nativeVersions.apply(id) != null) {
            problems.add("The id \"" + id + "\" is already used by a built-in mod of this client. Change the id in the mod.");
            return new InstallResult(false, id, null, problems, new ArrayList<>(pkg.warnings));
        }
        if (expectedId != null && !expectedId.equals(id)) {
            problems.add("The download contains mod \"" + id + "\" but the list says \"" + expectedId
                + "\". Nothing was installed.");
            return new InstallResult(false, id, null, problems, new ArrayList<>(pkg.warnings));
        }
        String replaced = null;
        byte[] old = files.read(FOLDER + "/" + id + ".zip");
        if (old != null) {
            ModPackage previous = ModPackage.read(old);
            replaced = previous.manifest != null ? previous.manifest.version : "unknown";
        }
        if (!files.write(FOLDER + "/" + id + ".zip", zip)) {
            problems.add("The mod could not be saved (the browser storage may be full or blocked).");
            return new InstallResult(false, id, null, problems, new ArrayList<>(pkg.warnings));
        }
        return new InstallResult(true, id, replaced, problems, new ArrayList<>(pkg.warnings));
    }

    public boolean remove(String id) {
        if (!ModManifest.ID.matcher(id).matches()) return false;
        files.delete(FOLDER + "/" + id + ".zip");
        skipFolderFilesOf(id);
        JsonObject state = state();
        Set<String> off = disabled(state);
        boolean changed = off.remove(id);
        if (changed) writeDisabled(state, off);
        JsonElement approvals = state.get("commands");
        if (approvals != null && approvals.isJsonObject() && approvals.getAsJsonObject().has(id)) {
            approvals.getAsJsonObject().remove(id);
            changed = true;
        }
        JsonElement servers = state.get("servers");
        if (servers != null && servers.isJsonObject() && servers.getAsJsonObject().has(id)) {
            servers.getAsJsonObject().remove(id);
            changed = true;
        }
        if (changed) saveState(state);
        return true;
    }

    // ---- mods folder ----
    //
    // Zips placed in the player's Mods folder are copied into the store at start-up (see ModFolderSync). For each file
    // the store remembers which mod it gave and the size and modified time it had, so an unchanged file is not read
    // again, a deleted file takes its mod with it, and a mod the player removed or replaced by hand is not brought
    // back by the same, unchanged file.

    /**
     * What the store remembers about one file of the mods folder.
     *
     * @param skip the player removed or replaced the mod after it came from this file, so this version of the file is left alone
     */
    public record FolderEntry(String id, long size, long modified, boolean skip) {}

    /** The files of the mods folder the store has seen, by file name. */
    public Map<String, FolderEntry> folderEntries() {
        Map<String, FolderEntry> out = new TreeMap<>();
        JsonElement all = state().get("folder");
        if (all == null || !all.isJsonObject()) return out;
        for (Map.Entry<String, JsonElement> entry : all.getAsJsonObject().entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            JsonObject o = entry.getValue().getAsJsonObject();
            try {
                String id = o.get("id").getAsString();
                if (!ModManifest.ID.matcher(id).matches()) continue;
                boolean skip = o.has("skip") && o.get("skip").getAsBoolean();
                out.put(entry.getKey(), new FolderEntry(id, o.get("size").getAsLong(), o.get("modified").getAsLong(), skip));
            } catch (RuntimeException ignored) {
                // a damaged entry is forgotten; the file is simply read again
            }
        }
        return out;
    }

    /** True when a mod with this id is stored (valid or not). */
    public boolean hasMod(String id) {
        return ModManifest.ID.matcher(id).matches() && files.read(FOLDER + "/" + id + ".zip") != null;
    }

    /** True when the stored zip of this mod is byte for byte {@code zip} (a file that was only saved again, not changed). */
    public boolean storedEquals(String id, byte[] zip) {
        if (!ModManifest.ID.matcher(id).matches()) return false;
        byte[] stored = files.read(FOLDER + "/" + id + ".zip");
        return stored != null && java.util.Arrays.equals(stored, zip);
    }

    /** Stores a mod that came from a file of the mods folder and remembers the file. The mod's settings (off, allowed commands) are kept. */
    public InstallResult installFromFolder(byte[] zip, String file, long size, long modified) {
        InstallResult result = installZip(zip, null);
        if (result.ok()) putFolderEntry(file, new FolderEntry(result.id(), size, modified, false));
        return result;
    }

    /** Forgets a file of the mods folder (it is gone). */
    public boolean forgetFolderFile(String file) {
        JsonObject state = state();
        JsonElement all = state.get("folder");
        if (all == null || !all.isJsonObject() || !all.getAsJsonObject().has(file)) return true;
        all.getAsJsonObject().remove(file);
        return saveState(state);
    }

    private boolean putFolderEntry(String file, FolderEntry entry) {
        JsonObject state = state();
        JsonObject all = state.has("folder") && state.get("folder").isJsonObject() ? state.getAsJsonObject("folder") : new JsonObject();
        JsonObject o = new JsonObject();
        o.addProperty("id", entry.id());
        o.addProperty("size", entry.size());
        o.addProperty("modified", entry.modified());
        if (entry.skip()) o.addProperty("skip", true);
        all.add(file, o);
        state.add("folder", all);
        return saveState(state);
    }

    private void skipFolderFilesOf(String id) {
        JsonObject state = state();
        JsonElement all = state.get("folder");
        if (all == null || !all.isJsonObject()) return;
        boolean changed = false;
        for (Map.Entry<String, JsonElement> entry : all.getAsJsonObject().entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            JsonObject o = entry.getValue().getAsJsonObject();
            if (o.has("id") && id.equals(o.get("id").getAsString()) && !(o.has("skip") && o.get("skip").getAsBoolean())) {
                o.addProperty("skip", true);
                changed = true;
            }
        }
        if (changed) saveState(state);
    }

    // ---- command approval ----
    //
    // A mod's commands only run after the player has allowed them for that mod. What was allowed is the exact list of
    // command texts the mod had at that moment (kept in state.json), not a flag: a replaced mod that adds a command
    // that was not approved has to be allowed again, while one that only drops commands keeps its approval. Like
    // every other change, the switch takes effect at the next start (it is copied into the applied list).

    /** The command texts the player approved for a mod. */
    public Set<String> approvedCommands(String id) {
        Set<String> out = new HashSet<>();
        JsonElement all = state().get("commands");
        if (all != null && all.isJsonObject()) {
            JsonElement list = all.getAsJsonObject().get(id);
            if (list != null && list.isJsonArray()) {
                for (JsonElement entry : list.getAsJsonArray()) {
                    if (entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()) out.add(entry.getAsString());
                }
            }
        }
        return out;
    }

    /** True when the mod has commands and every one of them has been approved. A mod without commands has nothing to allow. */
    public boolean commandsAllowed(ModPackage pkg) {
        List<String> texts = ModEvents.commandTexts(pkg.events);
        return !texts.isEmpty() && approvedCommands(pkg.manifest.id).containsAll(texts);
    }

    /** Approves exactly the commands the mod has now. */
    public boolean allowCommands(ModPackage pkg) {
        JsonObject state = state();
        JsonObject all = state.has("commands") && state.get("commands").isJsonObject() ? state.getAsJsonObject("commands") : new JsonObject();
        JsonArray array = new JsonArray();
        for (String text : ModEvents.commandTexts(pkg.events)) array.add(text);
        all.add(pkg.manifest.id, array);
        state.add("commands", all);
        return saveState(state);
    }

    public boolean revokeCommands(String id) {
        JsonObject state = state();
        JsonElement all = state.get("commands");
        if (all == null || !all.isJsonObject() || !all.getAsJsonObject().has(id)) return true;
        all.getAsJsonObject().remove(id);
        return saveState(state);
    }

    // ---- where a mod may be used (multiplayer servers) ----
    //
    // state.json "servers": { "<mod id>": { "mode": "off" | "all" | "listed", "servers": [ "<normalised address>", ... ] } }.
    // A mod with no entry follows the author's multiplayer setting. Unlike registering content, a rule takes effect at
    // once: it is only looked at when connecting to a server and while playing on one.

    private JsonObject serversSection(JsonObject state) {
        JsonElement section = state.get("servers");
        return section != null && section.isJsonObject() ? section.getAsJsonObject() : new JsonObject();
    }

    /** The rule the player set for a mod, or null when there is none (the author's setting applies). A damaged entry counts as none. */
    public ModServers.Rule storedServerRule(String id) {
        JsonElement entry = serversSection(state()).get(id);
        if (entry == null || !entry.isJsonObject()) return null;
        JsonObject object = entry.getAsJsonObject();
        JsonElement mode = object.get("mode");
        if (mode == null || !mode.isJsonPrimitive() || !mode.getAsJsonPrimitive().isString()) return null;
        switch (mode.getAsString()) {
            case "off": return ModServers.Rule.off();
            case "all": return ModServers.Rule.all();
            case "listed": {
                List<String> list = new ArrayList<>();
                JsonElement array = object.get("servers");
                if (array != null && array.isJsonArray()) {
                    for (JsonElement element : array.getAsJsonArray()) {
                        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) continue;
                        String clean = ModServers.normalise(element.getAsString());
                        if (!clean.isEmpty() && !list.contains(clean) && list.size() < ModServers.MAX_SERVERS) list.add(clean);
                    }
                }
                return ModServers.Rule.listed(list);
            }
            default: return null;
        }
    }

    /** The rule that applies to a mod: the player's, or else the author's multiplayer setting. */
    public ModServers.Rule serverRule(ModManifest manifest) {
        ModServers.Rule stored = storedServerRule(manifest.id);
        return stored != null ? stored : ModServers.defaultFor(manifest.multiplayer);
    }

    public boolean setServerRule(String id, ModServers.Rule rule) {
        if (!ModManifest.ID.matcher(id).matches()) return false;
        JsonObject state = state();
        JsonObject section = serversSection(state);
        JsonObject entry = new JsonObject();
        entry.addProperty("mode", rule.mode().name().toLowerCase(java.util.Locale.ROOT));
        if (rule.mode() == ModServers.Mode.LISTED) {
            JsonArray array = new JsonArray();
            for (String address : rule.servers()) array.add(address);
            entry.add("servers", array);
        }
        section.add(id, entry);
        state.add("servers", section);
        return saveState(state);
    }

    /** Goes back to the author's setting. */
    public boolean clearServerRule(String id) {
        JsonObject state = state();
        JsonObject section = serversSection(state);
        if (!section.has(id)) return true;
        section.remove(id);
        state.add("servers", section);
        return saveState(state);
    }

    public boolean setEnabled(String id, boolean enabled) {
        JsonObject state = state();
        Set<String> off = disabled(state);
        if (enabled) off.remove(id);
        else off.add(id);
        writeDisabled(state, off);
        return saveState(state);
    }

    private static void writeDisabled(JsonObject state, Set<String> off) {
        JsonArray array = new JsonArray();
        List<String> sorted = new ArrayList<>(off);
        Collections.sort(sorted);
        for (String id : sorted) array.add(id);
        state.add("disabled", array);
    }

    // ---- applied snapshot ----
    //
    // The client registers mods once, at start-up. The integrated-server worker starts later, possibly after the
    // player imported or changed a mod in the meantime. If the worker simply planned again it could register
    // different items, and the two sides would then disagree about item ids. So the client publishes exactly what it
    // registered: copies of those zips named by content (applied/<id>-<crc>.zip) and a list (applied.json). The
    // worker only ever reads that list, so both sides always see the very same mods.

    public static final String APPLIED_JSON = FOLDER + "/applied.json";
    public static final String APPLIED_FOLDER = FOLDER + "/applied";

    /**
     * The mods a realm registers. {@code problems} is not empty when the snapshot could not be reproduced exactly.
     * {@code commandsAllowed} holds the ids of the mods whose commands the player had allowed when the game started.
     */
    public record Applied(List<ModPackage> mods, List<String> problems, boolean safeMode, Set<String> commandsAllowed) {
        public Applied(List<ModPackage> mods, List<String> problems, boolean safeMode) {
            this(mods, problems, safeMode, Set.of());
        }
    }

    private static String hex(long crc) { return String.format("%08x", crc & 0xFFFFFFFFL); }

    private static String appliedName(String id, long crc) { return id + "-" + hex(crc) + ".zip"; }

    /**
     * Client start-up: publish the plan and return the mods to register. A mod whose copy cannot be saved is left
     * out (so the worker, which reads the copies, stays in step); if the list itself cannot be saved nothing is
     * registered.
     */
    public Applied apply(Plan plan) {
        List<String> problems = new ArrayList<>();
        List<ModPackage> loaded = new ArrayList<>();
        JsonArray list = new JsonArray();
        Set<String> keep = new HashSet<>();
        Set<String> allowed = new HashSet<>();
        for (ModPackage pkg : plan.active()) {
            String name = appliedName(pkg.manifest.id, pkg.crc);
            byte[] existing = files.read(APPLIED_FOLDER + "/" + name);
            if (existing == null || ModPackage.crc32(existing) != pkg.crc) {
                if (!files.write(APPLIED_FOLDER + "/" + name, pkg.source)) {
                    problems.add(pkg.manifest.id + " was left out: its copy could not be saved (browser storage may be full).");
                    continue;
                }
            }
            keep.add(name);
            JsonObject entry = new JsonObject();
            entry.addProperty("id", pkg.manifest.id);
            entry.addProperty("version", pkg.manifest.version);
            entry.addProperty("crc", hex(pkg.crc));
            if (commandsAllowed(pkg)) {
                entry.addProperty("commands", true);
                allowed.add(pkg.manifest.id);
            }
            list.add(entry);
            loaded.add(pkg);
        }
        JsonObject root = new JsonObject();
        root.addProperty("safe", plan.safeMode());
        root.add("mods", list);
        if (!files.write(APPLIED_JSON, root.toString().getBytes(StandardCharsets.UTF_8))) {
            files.delete(APPLIED_JSON);
            problems.add("The list of loaded mods could not be saved, so no mods were loaded this time.");
            return new Applied(new ArrayList<>(), problems, plan.safeMode());
        }
        for (String name : files.list(APPLIED_FOLDER)) {
            if (!keep.contains(name)) files.delete(APPLIED_FOLDER + "/" + name);
        }
        return new Applied(loaded, problems, plan.safeMode(), allowed);
    }

    /** Integrated-server worker start-up: load exactly what the client registered. */
    public Applied readApplied() {
        List<String> problems = new ArrayList<>();
        List<ModPackage> mods = new ArrayList<>();
        byte[] raw = files.read(APPLIED_JSON);
        if (raw == null) return new Applied(mods, problems, false);
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(new String(raw, StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) throw new JsonParseException("not an object");
            root = parsed.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException ex) {
            problems.add("The list of loaded mods is damaged.");
            return new Applied(mods, problems, false);
        }
        boolean safe = root.has("safe") && root.get("safe").isJsonPrimitive() && root.get("safe").getAsJsonPrimitive().isBoolean() && root.get("safe").getAsBoolean();
        JsonElement list = root.get("mods");
        if (list == null || !list.isJsonArray()) return new Applied(mods, problems, safe);
        Set<String> allowed = new HashSet<>();
        for (JsonElement element : list.getAsJsonArray()) {
            if (!element.isJsonObject()) continue;
            JsonObject entry = element.getAsJsonObject();
            String id = entry.has("id") && entry.get("id").isJsonPrimitive() ? entry.get("id").getAsString() : "";
            String crcText = entry.has("crc") && entry.get("crc").isJsonPrimitive() ? entry.get("crc").getAsString() : "";
            if (!ModManifest.ID.matcher(id).matches() || !crcText.matches("[0-9a-f]{8}")) {
                problems.add("An entry in the list of loaded mods is damaged.");
                continue;
            }
            long crc = Long.parseLong(crcText, 16);
            byte[] bytes = files.read(APPLIED_FOLDER + "/" + appliedName(id, crc));
            if (bytes == null || ModPackage.crc32(bytes) != crc) {
                problems.add(id + ": the copy the game loaded at start-up is missing or damaged.");
                continue;
            }
            ModPackage pkg = ModPackage.read(bytes);
            if (pkg.manifest == null || !pkg.manifest.id.equals(id) || !pkg.problems.isEmpty()) {
                problems.add(id + ": the copy the game loaded at start-up can no longer be read.");
                continue;
            }
            mods.add(pkg);
            if (entry.has("commands") && entry.get("commands").isJsonPrimitive() && entry.get("commands").getAsJsonPrimitive().isBoolean()
                && entry.get("commands").getAsBoolean() && !ModEvents.commandTexts(pkg.events).isEmpty()) {
                allowed.add(id);
            }
        }
        return new Applied(mods, problems, safe, allowed);
    }

    /** True when what the plan would load now differs from what the game loaded at start-up (so a restart is needed). */
    public boolean restartNeeded(Plan plan) {
        Set<String> now = new HashSet<>();
        for (ModPackage pkg : plan.active()) now.add(pkg.manifest.id + ":" + hex(pkg.crc) + ":" + (commandsAllowed(pkg) ? "1" : "0"));
        Set<String> then = new HashSet<>();
        byte[] raw = files.read(APPLIED_JSON);
        if (raw != null) {
            try {
                JsonElement parsed = JsonParser.parseString(new String(raw, StandardCharsets.UTF_8));
                if (parsed.isJsonObject() && parsed.getAsJsonObject().has("mods") && parsed.getAsJsonObject().get("mods").isJsonArray()) {
                    for (JsonElement element : parsed.getAsJsonObject().getAsJsonArray("mods")) {
                        if (!element.isJsonObject()) continue;
                        JsonObject entry = element.getAsJsonObject();
                        if (entry.has("id") && entry.has("crc")) {
                            boolean commands = entry.has("commands") && entry.get("commands").isJsonPrimitive()
                                && entry.get("commands").getAsJsonPrimitive().isBoolean() && entry.get("commands").getAsBoolean();
                            then.add(entry.get("id").getAsString() + ":" + entry.get("crc").getAsString() + ":" + (commands ? "1" : "0"));
                        }
                    }
                }
            } catch (JsonParseException | IllegalStateException | UnsupportedOperationException ignored) {
                return true;
            }
        }
        return !now.equals(then);
    }

    // ---- planning ----

    /**
     * Works out which stored mods will load. Mods are ordered by id so every realm registers them identically.
     * A mod is blocked when it is turned off, unreadable, or needs something that is not there; blocking one can
     * block the mods that need it, so this repeats until nothing changes. An enabled Lua mod is not blocked: it goes in
     * {@code unsupported}, because this client keeps Lua mods but does not run their scripts yet. The faked Fabric
     * Loader and Fabric API satisfy everything that asks for them.
     */
    public Plan plan() {
        return plan(null);
    }

    /**
     * As {@link #plan()}, but a non-null {@code sessionSafeReason} starts this session without any mod, whatever the stored
     * settings say, and stores nothing (it is for {@code ?safe} / {@code ?nomods=1}: one session without mods).
     */
    public Plan plan(String sessionSafeReason) {
        if (sessionSafeReason != null) {
            return new Plan(new ArrayList<>(), new LinkedHashMap<>(), new LinkedHashMap<>(), new java.util.LinkedHashSet<>(), true, sessionSafeReason);
        }
        List<Installed> all = installed();
        JsonObject state = state();
        if (safeModeFrom(state)) {
            String reason = state.has("safe_reason") && state.get("safe_reason").isJsonPrimitive() ? state.get("safe_reason").getAsString() : "Safe mode is on.";
            return new Plan(new ArrayList<>(), new LinkedHashMap<>(), new LinkedHashMap<>(), new java.util.LinkedHashSet<>(), true, reason);
        }

        Map<String, List<String>> blocked = new LinkedHashMap<>();
        Set<String> unsupported = new java.util.LinkedHashSet<>();
        Map<String, ModPackage> candidates = new TreeMap<>();
        for (Installed mod : all) {
            if (mod.pkg() == null || !mod.problems().isEmpty()) {
                blocked.put(mod.id(), new ArrayList<>(mod.problems()));
            } else if (!mod.enabled()) {
                blocked.put(mod.id(), new ArrayList<>(List.of("Turned off.")));
            } else if (mod.pkg().type() == ModType.LUA) {
                // Lua mods are imported, kept and listed like any other mod, but this client has no Lua VM to run them.
                unsupported.add(mod.id());
            } else {
                candidates.put(mod.id(), mod.pkg());
            }
        }

        Map<String, FabricFaker.Resolution> resolutions = new HashMap<>();
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Map.Entry<String, ModPackage> entry : new ArrayList<>(candidates.entrySet())) {
                String self = entry.getKey();
                FabricFaker.Resolution resolution = FabricFaker.resolve(entry.getValue().manifest.dependencies, id -> {
                    if (id.equals(self)) return null;
                    ModPackage other = candidates.get(id);
                    return other != null ? other.manifest.version : nativeVersions.apply(id);
                });
                if (!resolution.ok()) {
                    blocked.put(self, new ArrayList<>(resolution.errors()));
                    candidates.remove(self);
                    resolutions.remove(self);
                    changed = true;
                } else {
                    resolutions.put(self, resolution);
                }
            }
        }
        return new Plan(new ArrayList<>(candidates.values()), blocked, resolutions, unsupported, false, "");
    }
}

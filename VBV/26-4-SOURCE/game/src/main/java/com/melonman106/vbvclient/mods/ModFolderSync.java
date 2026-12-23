package com.melonman106.vbvclient.mods;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Brings the store in line with the player's Mods folder, so mods can be added, changed and removed without starting
 * the game. It runs once at start-up, before the list of mods to load is made, so a change made while the game was
 * closed is already in effect at that start.
 *
 * <p>The rules, which keep it from ever surprising the player:</p>
 * <ul>
 *   <li>If the folder could not be read, nothing is changed (a missing permission must never delete mods).</li>
 *   <li>A file whose size and modified time match what was seen last time is not read again.</li>
 *   <li>A mod the player removed or replaced by hand is not brought back by the same, unchanged file.</li>
 *   <li>Two files with the same mod id: the first by name is used and the other is reported.</li>
 *   <li>A file that is gone takes its mod with it, but only a mod that came from that file.</li>
 *   <li>Settings (turned off, allowed commands) stay with the mod when its file is replaced by a newer one.</li>
 * </ul>
 */
public final class ModFolderSync {
    /** What one sync did. {@code problems} are files that could not be used, each already worded for the player. */
    public record Result(List<String> added, List<String> updated, List<String> removed, int unchanged, int skipped,
                         List<String> problems, String note) {
        public boolean changedAnything() {
            return !added.isEmpty() || !updated.isEmpty() || !removed.isEmpty();
        }

        /** The one line shown on the Mods screen, or null when there is nothing to say. */
        public String summary(String folderLabel) {
            if (note != null) return note;
            if (!changedAnything()) return null;
            List<String> parts = new ArrayList<>();
            if (!added.isEmpty()) parts.add("added " + String.join(", ", added));
            if (!updated.isEmpty()) parts.add("updated " + String.join(", ", updated));
            if (!removed.isEmpty()) parts.add("removed " + String.join(", ", removed));
            return "Mods folder (" + folderLabel + "): " + String.join("; ", parts) + ".";
        }
    }

    private ModFolderSync() {}

    private static Result nothing(String note) {
        return new Result(List.of(), List.of(), List.of(), 0, 0, List.of(), note);
    }

    public static Result run(ModStore store, ModFolderSource source) {
        String state = source.state();
        if (ModFolderSource.OFF.equals(state)) return nothing(null);
        Map<String, ModStore.FolderEntry> known = store.folderEntries();
        // A player who never used the Mods folder is not nagged about it: the notes only appear once it has given a mod.
        if (ModFolderSource.NEEDS_PERMISSION.equals(state)) {
            return nothing(known.isEmpty() ? null
                : "The Mods folder was not read: the browser needs you to allow the storage folder again. Open Mods > Imported Mods and press Allow folder.");
        }
        if (!ModFolderSource.READY.equals(state)) {
            String why = source.error().isEmpty() ? "" : " (" + source.error() + ")";
            return nothing(known.isEmpty() ? null : "The Mods folder could not be read" + why + ", so no mod was changed.");
        }

        // by name, ignoring case first so "B.zip" does not come before "a.zip"; the exact name breaks a tie
        Map<String, Integer> byName = new TreeMap<>(Comparator.comparing((String name) -> name.toLowerCase(Locale.ROOT)).thenComparing(Comparator.naturalOrder()));
        for (int i = 0; i < source.count(); i++) {
            String name = source.name(i);
            if (name != null && name.toLowerCase(Locale.ROOT).endsWith(".zip")) byName.put(name, i);
        }

        List<String> added = new ArrayList<>();
        List<String> updated = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        int unchanged = 0;
        int skipped = 0;
        Map<String, String> owner = new HashMap<>();   // mod id to the file that supplies it in this run
        Set<String> seen = new HashSet<>();

        for (Map.Entry<String, Integer> file : byName.entrySet()) {
            String name = file.getKey();
            int i = file.getValue();
            seen.add(name);
            long size = source.size(i);
            long modified = source.modified(i);
            ModStore.FolderEntry prev = known.get(name);

            if (prev != null && prev.size() == size && prev.modified() == modified) {
                if (prev.skip()) {
                    skipped++;
                    continue;
                }
                if (store.hasMod(prev.id())) {
                    String first = owner.putIfAbsent(prev.id(), name);
                    if (first == null) unchanged++;
                    else problems.add(name + ": has the same mod id (" + prev.id() + ") as " + first + ", which is used instead. Remove one of the two files.");
                    continue;
                }
                // the store lost the mod (cleared storage); fall through and read the file again
            }

            if (source.tooBig(i)) {
                problems.add(name + ": the file was not read because it is over the 24 MB limit for a mod (or the folder holds more than 96 MB of mods).");
                continue;
            }
            byte[] bytes = source.bytes(i);
            if (bytes == null) {
                problems.add(name + ": the file could not be read.");
                continue;
            }
            ModPackage pkg = ModPackage.read(bytes);
            if (pkg.manifest == null || !pkg.problems.isEmpty()) {
                problems.add(name + ": " + (pkg.problems.isEmpty() ? "this is not a valid mod." : pkg.problems.get(0)));
                continue;
            }
            String id = pkg.manifest.id;
            String other = owner.get(id);
            if (other != null) {
                problems.add(name + ": has the same mod id (" + id + ") as " + other + ", which is used instead. Remove one of the two files.");
                continue;
            }
            boolean same = store.storedEquals(id, bytes);
            ModStore.InstallResult result = store.installFromFolder(bytes, name, size, modified);
            if (!result.ok()) {
                problems.add(name + ": " + (result.problems().isEmpty() ? "it could not be stored." : result.problems().get(0)));
                continue;
            }
            owner.put(id, name);
            if (prev != null && !prev.id().equals(id) && !owner.containsKey(prev.id()) && !prev.skip() && store.hasMod(prev.id())) {
                // the file now holds a different mod: the one it used to hold is gone from the folder
                store.remove(prev.id());
                removed.add(prev.id());
            }
            if (same) unchanged++;                       // saved again, nothing in it changed
            else if (result.replacedVersion() != null) updated.add(id);
            else added.add(id);
        }

        // Files that are gone take their mods with them (only mods that came from that file).
        for (Map.Entry<String, ModStore.FolderEntry> entry : known.entrySet()) {
            if (seen.contains(entry.getKey())) continue;
            ModStore.FolderEntry gone = entry.getValue();
            if (!gone.skip() && !owner.containsKey(gone.id()) && store.hasMod(gone.id())) {
                store.remove(gone.id());
                removed.add(gone.id());
            }
            store.forgetFolderFile(entry.getKey());
        }
        return new Result(added, updated, removed, unchanged, skipped, problems, null);
    }
}

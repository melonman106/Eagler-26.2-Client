package com.melonman106.vbvclient.mods;

import static com.melonman106.vbvclient.mods.TestKit.any;
import static com.melonman106.vbvclient.mods.TestKit.check;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Checks for the Mods folder sync ({@link ModFolderSync}) with a folder that lives in memory. */
final class FolderTests {
    private FolderTests() {}

    /** A Mods folder in memory. {@code reads} counts how often a file's bytes were asked for. */
    private static final class Folder implements ModFolderSource {
        private record File(String name, byte[] bytes, long modified, boolean tooBig) {}

        String state = READY;
        String error = "";
        final List<File> files = new ArrayList<>();
        int reads;

        void put(String name, byte[] bytes, long modified) {
            files.removeIf(f -> f.name.equals(name));
            files.add(new File(name, bytes, modified, false));
        }

        void putBig(String name, long modified) {
            files.removeIf(f -> f.name.equals(name));
            files.add(new File(name, null, modified, true));
        }

        void remove(String name) {
            files.removeIf(f -> f.name.equals(name));
        }

        @Override public String state() { return state; }
        @Override public String folderName() { return "Storage"; }
        @Override public String error() { return error; }
        @Override public int count() { return files.size(); }
        @Override public String name(int i) { return files.get(i).name; }
        @Override public long size(int i) { return files.get(i).bytes == null ? 99_000_000L : files.get(i).bytes.length; }
        @Override public long modified(int i) { return files.get(i).modified; }
        @Override public boolean tooBig(int i) { return files.get(i).tooBig; }
        @Override public byte[] bytes(int i) {
            reads++;
            return files.get(i).bytes;
        }
    }

    private static byte[] mod(String id, String version) {
        Map<String, byte[]> files = TestKit.goodMod(id);
        files.put("info.json", TestKit.bytes("{\"schema\":1,\"id\":\"" + id + "\",\"name\":\"Mod " + id + "\",\"version\":\"" + version
            + "\",\"description\":\"d\",\"authors\":[\"Example Author\"],\"provides\":[\"item\"],\"survival\":true,\"multiplayer\":false}"));
        return TestKit.zip(files);
    }

    private static ModStore newStore(TestKit.MemoryFiles files) {
        return new ModStore(files, id -> null);
    }

    private static String versionOf(ModStore store, String id) {
        for (ModStore.Installed installed : store.installed()) {
            if (installed.id().equals(id) && installed.pkg() != null && installed.pkg().manifest != null) return installed.pkg().manifest.version;
        }
        return null;
    }

    static void run() {
        notReady();
        addUpdateRemove();
        unchangedIsNotReadAgain();
        resavedWithoutChange();
        settingsSurvive();
        handChangesStick();
        duplicatesAndBadFiles();
        otherMods();
        expectedId();
        lostAndDamaged();
        examples();
    }

    private static void notReady() {
        TestKit.MemoryFiles memory = new TestKit.MemoryFiles();
        ModStore store = newStore(memory);
        Folder folder = new Folder();
        folder.put("a.zip", mod("alpha", "1.0.0"), 100);

        folder.state = ModFolderSource.OFF;
        ModFolderSync.Result off = ModFolderSync.run(store, folder);
        check(!off.changedAnything() && off.summary("x") == null && store.installed().isEmpty(), "a folder that is off changes nothing and says nothing");
        check(folder.reads == 0, "a folder that is off is not read");

        folder.state = ModFolderSource.READY;
        check(ModFolderSync.run(store, folder).added().equals(List.of("alpha")), "the file is picked up once the folder is ready");

        // A folder that cannot be read must never remove what it gave before.
        folder.files.clear();
        for (String state : List.of(ModFolderSource.NEEDS_PERMISSION, ModFolderSource.ERROR, "something-else")) {
            folder.state = state;
            folder.error = "boom";
            ModFolderSync.Result result = ModFolderSync.run(store, folder);
            check(result.removed().isEmpty() && store.hasMod("alpha"), "state " + state + ": nothing is removed");
            check(result.summary("x") != null, "state " + state + ": the player is told");
        }
        folder.state = ModFolderSource.NEEDS_PERMISSION;
        check(ModFolderSync.run(store, folder).summary("x").contains("Allow folder"), "a missing permission says what to press");
        // ...but only to a player who has used the folder: someone who never did is not nagged.
        for (String state : List.of(ModFolderSource.NEEDS_PERMISSION, ModFolderSource.ERROR)) {
            Folder untouched = new Folder();
            untouched.state = state;
            ModFolderSync.Result quiet = ModFolderSync.run(newStore(new TestKit.MemoryFiles()), untouched);
            check(quiet.summary("x") == null && !quiet.changedAnything(), "state " + state + " with no mod from the folder ever: silent");
        }
        folder.state = ModFolderSource.ERROR;
        check(ModFolderSync.run(store, folder).summary("x").contains("boom"), "a read error shows its reason");
    }

    private static void addUpdateRemove() {
        TestKit.MemoryFiles memory = new TestKit.MemoryFiles();
        ModStore store = newStore(memory);
        Folder folder = new Folder();
        folder.put("b.zip", mod("beta", "1.0.0"), 200);
        folder.put("a.zip", mod("alpha", "1.0.0"), 100);
        ModFolderSync.Result first = ModFolderSync.run(store, folder);
        check(first.added().equals(List.of("alpha", "beta")), "files are handled in name order: " + first.added());
        check(first.updated().isEmpty() && first.removed().isEmpty() && first.problems().isEmpty(), "a first run only adds");
        check("1.0.0".equals(versionOf(store, "alpha")) && "1.0.0".equals(versionOf(store, "beta")), "both mods are installed");
        check(first.summary("Storage").equals("Mods folder (Storage): added alpha, beta."), "the summary: " + first.summary("Storage"));
        check(store.folderEntries().size() == 2 && store.folderEntries().get("a.zip").id().equals("alpha"), "the store remembers which file gave which mod");

        // The file is replaced by a newer one.
        folder.put("a.zip", mod("alpha", "1.1.0"), 300);
        ModFolderSync.Result update = ModFolderSync.run(store, folder);
        check(update.updated().equals(List.of("alpha")) && update.added().isEmpty(), "a changed file updates its mod: " + update.updated());
        check("1.1.0".equals(versionOf(store, "alpha")), "the new version is stored");
        check(update.unchanged() == 1, "the other file was left alone");

        // The file is deleted.
        folder.remove("b.zip");
        ModFolderSync.Result gone = ModFolderSync.run(store, folder);
        check(gone.removed().equals(List.of("beta")) && !store.hasMod("beta"), "a deleted file takes its mod with it");
        check(store.folderEntries().size() == 1 && !store.folderEntries().containsKey("b.zip"), "and is forgotten");
        check(gone.summary("Storage").equals("Mods folder (Storage): removed beta."), "the summary says it: " + gone.summary("Storage"));
        check(store.hasMod("alpha"), "the other mod stays");

        // A file that now holds a different mod.
        folder.put("a.zip", mod("gamma", "1.0.0"), 400);
        ModFolderSync.Result swap = ModFolderSync.run(store, folder);
        check(swap.added().equals(List.of("gamma")) && swap.removed().equals(List.of("alpha")), "a file that holds a different mod now: " + swap.added() + swap.removed());
        check(!store.hasMod("alpha") && store.hasMod("gamma"), "the old mod is gone and the new one is there");

        // Everything deleted.
        folder.files.clear();
        check(ModFolderSync.run(store, folder).removed().equals(List.of("gamma")) && store.installed().isEmpty(), "an empty folder removes what it gave");
        check(store.folderEntries().isEmpty(), "nothing is remembered any more");
    }

    private static void unchangedIsNotReadAgain() {
        TestKit.MemoryFiles memory = new TestKit.MemoryFiles();
        ModStore store = newStore(memory);
        Folder folder = new Folder();
        folder.put("a.zip", mod("alpha", "1.0.0"), 100);
        ModFolderSync.run(store, folder);
        int reads = folder.reads;
        ModFolderSync.Result again = ModFolderSync.run(store, folder);
        check(folder.reads == reads, "an unchanged file is not read again");
        check(again.unchanged() == 1 && !again.changedAnything() && again.summary("x") == null, "and nothing is reported");

        // The file keeps its size but gets a newer time: it is read again.
        folder.put("a.zip", mod("alpha", "1.0.0"), 101);
        ModFolderSync.run(store, folder);
        check(folder.reads == reads + 1, "a newer modified time makes it be read again");

        // The store lost the mod (storage cleared) while the file is still there: it comes back.
        memory.map.remove(ModStore.FOLDER + "/alpha.zip");
        check(!store.hasMod("alpha"), "(the mod is lost)");
        ModFolderSync.Result back = ModFolderSync.run(store, folder);
        check(back.added().equals(List.of("alpha")) && store.hasMod("alpha"), "a mod the store lost is put back from its file");
    }

    private static void resavedWithoutChange() {
        TestKit.MemoryFiles memory = new TestKit.MemoryFiles();
        ModStore store = newStore(memory);
        Folder folder = new Folder();
        byte[] zip = mod("alpha", "1.0.0");
        folder.put("a.zip", zip, 100);
        ModFolderSync.run(store, folder);
        folder.put("a.zip", zip.clone(), 555);
        ModFolderSync.Result result = ModFolderSync.run(store, folder);
        check(!result.changedAnything() && result.unchanged() == 1, "the same bytes saved again are not an update");
        check(store.folderEntries().get("a.zip").modified() == 555, "but the new time is remembered");
        folder.reads = 0;
        ModFolderSync.run(store, folder);
        check(folder.reads == 0, "so it is not read on the next run either");
    }

    private static void settingsSurvive() {
        TestKit.MemoryFiles memory = new TestKit.MemoryFiles();
        ModStore store = newStore(memory);
        Folder folder = new Folder();
        folder.put("a.zip", mod("alpha", "1.0.0"), 100);
        ModFolderSync.run(store, folder);
        check(store.setEnabled("alpha", false), "(the player turns the mod off)");
        folder.put("a.zip", mod("alpha", "1.2.0"), 200);
        ModFolderSync.run(store, folder);
        ModStore.Installed installed = store.installed().get(0);
        check("1.2.0".equals(versionOf(store, "alpha")) && !installed.enabled(), "a newer file keeps the mod turned off");
        folder.remove("a.zip");
        ModFolderSync.run(store, folder);
        folder.put("a.zip", mod("alpha", "1.2.0"), 300);
        ModFolderSync.run(store, folder);
        check(store.installed().size() == 1 && store.installed().get(0).enabled(), "a mod that was removed and came back starts fresh (on)");
    }

    private static void handChangesStick() {
        TestKit.MemoryFiles memory = new TestKit.MemoryFiles();
        ModStore store = newStore(memory);
        Folder folder = new Folder();
        folder.put("a.zip", mod("alpha", "1.0.0"), 100);
        ModFolderSync.run(store, folder);

        // The player removes the mod on the Mods screen; the file is still in the folder.
        check(store.remove("alpha"), "(removed by hand)");
        ModFolderSync.Result stays = ModFolderSync.run(store, folder);
        check(!store.hasMod("alpha") && stays.skipped() == 1 && !stays.changedAnything(), "a mod removed by hand is not brought back by the same file");
        check(store.folderEntries().get("a.zip").skip(), "(the file is marked as skipped)");
        ModFolderSync.run(store, folder);
        check(!store.hasMod("alpha"), "still not, on the next start either");

        // Until the file changes.
        folder.put("a.zip", mod("alpha", "2.0.0"), 200);
        ModFolderSync.Result changed = ModFolderSync.run(store, folder);
        check(changed.added().equals(List.of("alpha")) && "2.0.0".equals(versionOf(store, "alpha")), "a changed file brings it back");
        check(!store.folderEntries().get("a.zip").skip(), "and is followed again");

        // The player imports a different build by hand.
        check(store.install(mod("alpha", "9.9.9")).ok(), "(imported by hand)");
        ModFolderSync.Result kept = ModFolderSync.run(store, folder);
        check("9.9.9".equals(versionOf(store, "alpha")) && kept.skipped() == 1, "a hand import is not overwritten by the same file");
        folder.put("a.zip", mod("alpha", "3.0.0"), 300);
        ModFolderSync.run(store, folder);
        check("3.0.0".equals(versionOf(store, "alpha")), "a newer file does replace it");

        // A skipped file that is then deleted does not remove a mod that is no longer its own.
        check(store.install(mod("alpha", "9.9.9")).ok(), "(imported by hand again)");
        folder.remove("a.zip");
        ModFolderSync.Result deleted = ModFolderSync.run(store, folder);
        check(store.hasMod("alpha") && deleted.removed().isEmpty(), "deleting the file leaves a hand-imported mod alone");
        check(store.folderEntries().isEmpty(), "(and forgets the file)");
    }

    private static void duplicatesAndBadFiles() {
        TestKit.MemoryFiles memory = new TestKit.MemoryFiles();
        ModStore store = newStore(memory);
        Folder folder = new Folder();
        folder.put("one.zip", mod("alpha", "1.0.0"), 100);
        folder.put("two.zip", mod("alpha", "2.0.0"), 100);
        folder.put("broken.zip", TestKit.bytes("this is not a zip"), 100);
        folder.put("readme.txt", TestKit.bytes("hello"), 100);
        folder.put("UPPER.ZIP", mod("delta", "1.0.0"), 100);
        folder.putBig("huge.zip", 100);
        ModFolderSync.Result result = ModFolderSync.run(store, folder);
        check(result.added().equals(List.of("alpha", "delta")), "the first by name wins, case aside, and .ZIP counts: " + result.added());
        check("1.0.0".equals(versionOf(store, "alpha")), "alpha is the one.zip build");
        check(any(result.problems(), "two.zip") && any(result.problems(), "same mod id"), "the duplicate is reported: " + result.problems());
        check(any(result.problems(), "broken.zip"), "the broken file is reported: " + result.problems());
        check(any(result.problems(), "huge.zip") && any(result.problems(), "24 MB"), "the huge file is reported: " + result.problems());
        check(!any(result.problems(), "readme.txt"), "files that are not zips are ignored");
        check(result.problems().size() == 3, "nothing else is reported: " + result.problems());
        check(store.installed().size() == 2, "only the two good mods are installed");

        // A good file that turns into a broken one keeps the old version (and the problem is reported each start).
        folder.remove("two.zip");
        folder.put("one.zip", TestKit.bytes("oops"), 200);
        ModFolderSync.Result broken = ModFolderSync.run(store, folder);
        check(any(broken.problems(), "one.zip") && "1.0.0".equals(versionOf(store, "alpha")), "a file that broke keeps its last good mod");
        check(broken.removed().isEmpty(), "and does not remove it");
        folder.put("two.zip", mod("alpha", "2.0.0"), 300);
        ModFolderSync.Result takeover = ModFolderSync.run(store, folder);
        check("2.0.0".equals(versionOf(store, "alpha")) && takeover.updated().equals(List.of("alpha")), "when the first file is broken the next one with that id is used: " + takeover.updated());

        // A new file that sorts before an unchanged one with the same id wins, and the unchanged one is reported.
        TestKit.MemoryFiles order = new TestKit.MemoryFiles();
        ModStore orderStore = newStore(order);
        Folder ordered = new Folder();
        ordered.put("2-old.zip", mod("alpha", "1.0.0"), 1);
        ModFolderSync.run(orderStore, ordered);
        ordered.put("1-new.zip", mod("alpha", "2.0.0"), 2);
        ModFolderSync.Result sorted = ModFolderSync.run(orderStore, ordered);
        check("2.0.0".equals(versionOf(orderStore, "alpha")) && sorted.updated().equals(List.of("alpha")), "the earlier name wins: " + sorted.updated());
        check(any(sorted.problems(), "2-old.zip") && any(sorted.problems(), "same mod id"), "and the unchanged duplicate is reported: " + sorted.problems());

        // A mod that cannot be written is a problem, not a crash.
        TestKit.MemoryFiles fullDisk = new TestKit.MemoryFiles();
        fullDisk.failWrites = true;
        Folder small = new Folder();
        small.put("a.zip", mod("alpha", "1.0.0"), 1);
        ModFolderSync.Result failed = ModFolderSync.run(newStore(fullDisk), small);
        check(failed.added().isEmpty() && failed.problems().size() == 1 && any(failed.problems(), "a.zip"), "a mod that cannot be saved is reported: " + failed.problems());

        // A file whose bytes could not be read.
        Folder unreadable = new Folder();
        unreadable.files.add(new Folder.File("x.zip", null, 1, false));
        check(any(ModFolderSync.run(newStore(new TestKit.MemoryFiles()), unreadable).problems(), "could not be read"), "a file with no bytes is reported");

        // A built-in id is refused by the store and reported here.
        ModStore guarded = new ModStore(new TestKit.MemoryFiles(), id -> id.equals("alpha") ? "1.0.0" : null);
        Folder clash = new Folder();
        clash.put("a.zip", mod("alpha", "1.0.0"), 1);
        ModFolderSync.Result refused = ModFolderSync.run(guarded, clash);
        check(refused.added().isEmpty() && any(refused.problems(), "built-in"), "a built-in id is refused: " + refused.problems());
    }

    private static void otherMods() {
        TestKit.MemoryFiles memory = new TestKit.MemoryFiles();
        ModStore store = newStore(memory);
        check(store.install(mod("handmade", "1.0.0")).ok(), "(a mod imported by hand)");
        Folder folder = new Folder();
        ModFolderSync.Result empty = ModFolderSync.run(store, folder);
        check(store.hasMod("handmade") && !empty.changedAnything(), "an empty folder never removes a mod that did not come from it");
        folder.put("a.zip", mod("alpha", "1.0.0"), 1);
        ModFolderSync.run(store, folder);
        folder.remove("a.zip");
        ModFolderSync.run(store, folder);
        check(store.hasMod("handmade") && !store.hasMod("alpha"), "only the mod the file gave is removed");
    }

    private static void expectedId() {
        TestKit.MemoryFiles memory = new TestKit.MemoryFiles();
        ModStore store = newStore(memory);
        check(!store.install(mod("evil", "1.0.0"), "ruby").ok(),
            "a download that declares another id than the row it fills is refused");
        check(!store.hasMod("evil") && !store.hasMod("ruby"), "the refused zip was not written at all");
        check(store.install(mod("ruby", "1.0.0"), "ruby").ok(), "the matching id installs normally");
    }

    private static void lostAndDamaged() {
        TestKit.MemoryFiles memory = new TestKit.MemoryFiles();
        ModStore store = newStore(memory);
        Folder folder = new Folder();
        folder.put("a.zip", mod("alpha", "1.0.0"), 100);
        ModFolderSync.run(store, folder);

        // A damaged folder section of state.json is forgotten and the file is simply read again.
        byte[] state = memory.map.get(ModStore.FOLDER + "/state.json");
        check(state != null, "(state.json exists)");
        String text = new String(state, StandardCharsets.UTF_8);
        check(text.contains("\"folder\""), "state.json has a folder section: " + text);
        memory.map.put(ModStore.FOLDER + "/state.json", TestKit.bytes(text.replaceAll("\"size\":\\d+", "\"size\":\"x\"")));
        check(store.folderEntries().isEmpty(), "a damaged entry is ignored");
        ModFolderSync.Result result = ModFolderSync.run(store, folder);
        check(store.hasMod("alpha") && result.problems().isEmpty(), "and the file is read again without a problem");
        check(store.folderEntries().size() == 1, "and remembered properly");

        memory.map.put(ModStore.FOLDER + "/state.json", TestKit.bytes("{\"folder\":5}"));
        check(store.folderEntries().isEmpty(), "a folder section of the wrong kind is ignored");
        check(ModFolderSync.run(store, folder).problems().isEmpty() && store.folderEntries().size() == 1, "and replaced by a proper one");
    }

    private static void examples() {
        String dir = System.getProperty("vbv.examples");
        if (dir == null || dir.isEmpty()) return;
        try {
            Folder folder = new Folder();
            for (String name : List.of("ruby_tools", "fabric_style_demo", "ember_demo")) {
                Path zip = Paths.get(dir, name + ".zip");
                folder.put(name + ".zip", Files.readAllBytes(zip), 1);
            }
            ModStore store = new ModStore(new TestKit.MemoryFiles(), id -> id.equals("vbvclient") ? "2.0.0" : null);
            ModFolderSync.Result result = ModFolderSync.run(store, folder);
            check(result.added().size() == 3 && result.problems().isEmpty(), "the three example mods load from a folder: " + result.problems());
            check(store.plan().isActive("ember_demo"), "ember_demo from the folder would load");
        } catch (IOException ex) {
            check(false, "could not read the example mods: " + ex);
        }
    }
}

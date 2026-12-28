package com.melonman106.vbvclient.mods;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What the Mods screen says about an imported mod. It is kept free of game classes so the wording and the status
 * logic are checked by the plain-JVM tests; the screen only decides colours and layout.
 */
public final class ModView {
    /** Where an imported mod stands, comparing what the game loaded at start-up with what would load next time. */
    public enum Status {
        /** Registered in this session and still planned. */
        LOADED("Loaded"),
        /** Not registered in this session, but will be after a restart. */
        WILL_LOAD("Loads after restart"),
        /** Registered in this session, but a newer copy is stored; the new one loads after a restart. */
        WILL_UPDATE("Updated copy loads after restart"),
        /** Registered in this session, but will not be after a restart (turned off, removed dependency, safe mode). */
        WILL_UNLOAD("Turns off after restart"),
        DISABLED("Turned off"),
        /** A Lua mod: imported and kept, but this client version has no Lua VM to run its scripts. */
        UNSUPPORTED("Not run in this version"),
        /** Enabled, but something it needs is missing. */
        BLOCKED("Not loaded"),
        SAFE_MODE("Not loaded (safe mode)"),
        /** The stored file could not be read or failed its checks. */
        INVALID("Invalid");

        public final String label;

        Status(String label) {
            this.label = label;
        }
    }

    public enum Tone { HEADING, NORMAL, GOOD, WARN, ERROR }

    public record Line(String text, Tone tone) {}

    private ModView() {}

    /**
     * @param loaded the mods registered in this session: id to the CRC of the copy that was registered
     */
    public static Status status(ModStore.Installed mod, ModStore.Plan plan, Map<String, Long> loaded) {
        if (mod.pkg() == null || !mod.problems().isEmpty()) return Status.INVALID;
        Long loadedCrc = loaded.get(mod.id());
        boolean planned = plan.isActive(mod.id());
        if (loadedCrc != null) {
            if (!planned) return Status.WILL_UNLOAD;
            return loadedCrc == mod.pkg().crc ? Status.LOADED : Status.WILL_UPDATE;
        }
        if (planned) return Status.WILL_LOAD;
        if (plan.safeMode() && mod.enabled()) return Status.SAFE_MODE;
        if (mod.enabled() && plan.isUnsupported(mod.id())) return Status.UNSUPPORTED;
        return mod.enabled() ? Status.BLOCKED : Status.DISABLED;
    }

    /** True when the screen should offer "Turn off" rather than "Turn on". */
    public static boolean canTurnOff(ModStore.Installed mod) {
        return mod.pkg() != null && mod.enabled();
    }

    /** How a faked Fabric piece is backed, in words a player can act on. */
    public static String backing(FabricFaker.Backing backing) {
        switch (backing) {
            case REAL: return "real";
            case PARTIAL: return "partly real";
            default: return "faked (reported as present, does nothing)";
        }
    }

    /** Whether a mod's commands run: what the game started with compared with what the player has allowed since. */
    public enum CommandState { NONE, ALLOWED, NOT_ALLOWED, ALLOWED_AFTER_RESTART, NOT_ALLOWED_AFTER_RESTART }

    /**
     * @param approved       the player's switch as stored now
     * @param appliedAllowed what the game started with, or null when the mod is not loaded in this session
     */
    public static CommandState commandState(ModPackage pkg, boolean approved, Boolean appliedAllowed) {
        if (pkg == null || ModEvents.commandCount(pkg.events) == 0) return CommandState.NONE;
        if (appliedAllowed == null || appliedAllowed == approved) return approved ? CommandState.ALLOWED : CommandState.NOT_ALLOWED;
        return approved ? CommandState.ALLOWED_AFTER_RESTART : CommandState.NOT_ALLOWED_AFTER_RESTART;
    }

    /** The lines shown when the player asks to allow a mod's commands: exactly what they would be allowing. */
    public static List<Line> allowPrompt(ModPackage pkg) {
        List<Line> out = new ArrayList<>();
        List<String> texts = ModEvents.commandTexts(pkg.events);
        out.add(new Line("Allow " + pkg.manifest.id + " to run commands?", Tone.HEADING));
        out.add(new Line("It has " + texts.size() + (texts.size() == 1 ? " command" : " different commands") + " and runs them at permission level "
            + pkg.manifest.effectiveCommandLevel() + ", as the server does for a data pack. Commands can change or damage your world. Only allow mods you trust.", Tone.WARN));
        for (int i = 0; i < texts.size() && i < 10; i++) out.add(new Line("/" + texts.get(i), Tone.NORMAL));
        if (texts.size() > 10) out.add(new Line("... and " + (texts.size() - 10) + " more.", Tone.NORMAL));
        out.add(new Line("Click Allow cmds again to confirm. The change applies the next time the game starts.", Tone.NORMAL));
        return out;
    }

    /** As {@link #details(ModStore.Installed, ModStore.Plan, Map, boolean, Boolean)}, with the commands not allowed. */
    public static List<Line> details(ModStore.Installed mod, ModStore.Plan plan, Map<String, Long> loaded) {
        return details(mod, plan, loaded, false, null);
    }

    /** The lines of the details pane for one installed mod. */
    public static List<Line> details(ModStore.Installed mod, ModStore.Plan plan, Map<String, Long> loaded,
                                     boolean commandsApproved, Boolean commandsApplied) {
        List<Line> out = new ArrayList<>();
        Status status = status(mod, plan, loaded);
        ModPackage pkg = mod.pkg();

        if (pkg == null || pkg.manifest == null) {
            out.add(new Line("This file could not be read as a mod.", Tone.ERROR));
            for (String problem : mod.problems()) out.add(new Line(problem, Tone.ERROR));
            return out;
        }
        ModManifest m = pkg.manifest;

        out.add(new Line(statusSentence(status), statusTone(status)));
        if (!m.description.isEmpty()) out.add(new Line(m.description, Tone.NORMAL));

        out.add(new Line("Mod", Tone.HEADING));
        out.add(new Line("ID: " + m.id + "   Version: " + m.version, Tone.NORMAL));
        if (!m.authors.isEmpty()) out.add(new Line("By " + String.join(", ", m.authors), Tone.NORMAL));
        boolean lua = pkg.type() == ModType.LUA;
        if (lua) {
            out.add(new Line("Type: " + ModType.LUA.label, Tone.NORMAL));
        } else {
            out.add(new Line("Made as a " + (m.format == ModManifest.Format.FABRIC ? "Fabric mod (fabric.mod.json)" : "VBV mod (info.json)"), Tone.NORMAL));
        }
        out.add(new Line("Survival: " + (m.survival ? "yes" : "no") + "   Multiplayer: " + (m.multiplayer ? "yes" : "no")
            + (lua ? " (defaults; metadata.json may set these)" : " (the author's setting)"), Tone.NORMAL));

        if (lua && pkg.lua != null) {
            addLuaLines(out, pkg.lua, status);
        } else {
            addContentLines(out, pkg);
        }

        ModAudit.Permissions permissions = ModAudit.permissions(pkg);
        out.add(new Line("Permissions", Tone.HEADING));
        out.add(new Line(permissions.line(), permissions.declaresEverything() ? Tone.NORMAL : Tone.WARN));
        if (!permissions.declaresEverything()) {
            out.add(new Line("Undeclared: " + String.join(", ", permissions.undeclared())
                + (lua ? ". Declaring them only makes this visible before it is trusted."
                    : ". The mod still loads; declaring them only makes this visible before it is trusted."), Tone.WARN));
        }

        if (!pkg.events.isEmpty()) {
            out.add(new Line("Events", Tone.HEADING));
            java.util.Set<String> names = new java.util.TreeSet<>();
            for (ModEvents.Binding binding : pkg.events) names.add(binding.event().id);
            out.add(new Line(pkg.events.size() + (pkg.events.size() == 1 ? " rule reacts to: " : " rules react to: ") + String.join(", ", names) + ".", Tone.NORMAL));
            CommandState commands = commandState(pkg, commandsApproved, commandsApplied);
            int count = ModEvents.commandCount(pkg.events);
            if (commands != CommandState.NONE) {
                out.add(new Line("Runs commands: " + count + (count == 1 ? " command action" : " command actions") + " at permission level "
                    + m.effectiveCommandLevel() + ".", Tone.WARN));
                switch (commands) {
                    case ALLOWED: out.add(new Line("Commands are allowed.", Tone.GOOD)); break;
                    case NOT_ALLOWED: out.add(new Line("Commands are not allowed, so its command actions are skipped (its other actions still work). Use Allow cmds to turn them on.", Tone.WARN)); break;
                    case ALLOWED_AFTER_RESTART: out.add(new Line("Commands are allowed from the next time the game starts.", Tone.NORMAL)); break;
                    default: out.add(new Line("Commands stop being allowed from the next time the game starts.", Tone.NORMAL)); break;
                }
            }
        }

        List<FabricFaker.Dependency> deps = m.dependencies;
        if (!deps.isEmpty()) {
            out.add(new Line("Needs", Tone.HEADING));
            for (FabricFaker.Dependency dep : deps) {
                FabricFaker.Provided virtual = FabricFaker.find(dep.id());
                String kind = dep.kind() == FabricFaker.Kind.REQUIRES ? "" : " (" + dep.kind().name().toLowerCase(java.util.Locale.ROOT) + ")";
                String range = dep.range().toString();
                if (virtual != null) {
                    out.add(new Line(virtual.name() + " " + range + kind + ": " + backing(virtual.backing()) + ", reports " + virtual.version()
                        + (virtual.note().isEmpty() ? "" : ". " + virtual.note()), Tone.NORMAL));
                } else {
                    out.add(new Line(dep.id() + " " + range + kind, Tone.NORMAL));
                }
            }
        }

        List<String> problems = new ArrayList<>();
        List<String> why = plan.blocked().get(mod.id());
        if (why != null && status != Status.DISABLED) problems.addAll(why);
        FabricFaker.Resolution resolution = plan.resolutions().get(mod.id());
        List<String> warnings = new ArrayList<>();
        if (resolution != null) warnings.addAll(resolution.warnings());
        warnings.addAll(pkg.warnings);

        if (!problems.isEmpty()) {
            out.add(new Line("Why it is not loaded", Tone.HEADING));
            for (String line : problems) out.add(new Line(line, Tone.ERROR));
        }
        if (!warnings.isEmpty()) {
            out.add(new Line("Notes", Tone.HEADING));
            for (String line : warnings) out.add(new Line(line, Tone.WARN));
        }
        return out;
    }

    /** The "Adds" section of a VBV or Fabric-format mod. */
    private static void addContentLines(List<Line> out, ModPackage pkg) {
        out.add(new Line("Adds", Tone.HEADING));
        if (pkg.items.isEmpty()) {
            out.add(new Line(pkg.content != null && pkg.content.hasContent()
                ? "No ordinary items; the mod adds " + String.join(", ", pkg.content.kinds()) + "."
                : "No items. Its textures and language files are still applied.", Tone.NORMAL));
        } else {
            StringBuilder names = new StringBuilder();
            for (int i = 0; i < pkg.items.size() && i < 12; i++) {
                if (i > 0) names.append(", ");
                names.append(pkg.items.get(i).name());
            }
            if (pkg.items.size() > 12) names.append(", and ").append(pkg.items.size() - 12).append(" more");
            out.add(new Line(pkg.items.size() + (pkg.items.size() == 1 ? " item: " : " items: ") + names, Tone.NORMAL));
        }
        if (pkg.content != null && pkg.content.hasContent()) {
            out.add(new Line("Also adds: " + String.join(", ", pkg.content.kinds()) + ".", Tone.NORMAL));
        }
        if (!pkg.models.isEmpty()) {
            out.add(new Line("Conditional item models: " + pkg.models.size() + ".", Tone.NORMAL));
        }
        if (!pkg.projectiles.isEmpty()) {
            out.add(new Line("Throwable items: " + pkg.projectiles.size() + ".", Tone.NORMAL));
        }
        int tools = 0;
        int armor = 0;
        for (ModItems.ItemDef item : pkg.items) {
            if (item.tool() != null) tools++;
            if (item.armor() != null) armor++;
        }
        if (tools > 0) out.add(new Line("Tools: " + tools + " (they mine and wear out like the game's own).", Tone.NORMAL));
        if (armor > 0) out.add(new Line("Armor pieces: " + armor + " (slot, armor points and toughness).", Tone.NORMAL));
        if (pkg.tags != null && !pkg.tags.isEmpty()) {
            out.add(new Line("Tags: " + pkg.tags.count() + " groups such as #" + pkg.manifest.id + ":gems.", Tone.NORMAL));
        }
        if (pkg.interop != null) {
            if (!pkg.interop.values().isEmpty()) {
                out.add(new Line("Shared values: " + pkg.interop.values().size() + " (other mods can read and change them).", Tone.NORMAL));
            }
            if (!pkg.interop.contributions().isEmpty()) {
                out.add(new Line("Adds " + pkg.interop.contributions().size() + " item(s) to #vbvinterop groups.", Tone.NORMAL));
            }
            if (!pkg.interop.bindings().isEmpty()) {
                out.add(new Line("Cross-mod channels: " + pkg.interop.bindings().size() + " listener/sender rule(s).", Tone.NORMAL));
            }
        }
        if (!pkg.manifest.serverKinds.isEmpty()) {
            out.add(new Line("Accepts server messages: " + String.join(", ", pkg.manifest.serverKinds)
                + " (a server plugin can drive this mod on vbvclient:mod_data).", Tone.NORMAL));
        }
        if (!pkg.entities.isEmpty()) {
            out.add(new Line("Mobs: " + pkg.entities.size() + " (read and checked; the game cannot register a new mob type yet).", Tone.WARN));
        }
        if (pkg.worldgen != null && !pkg.worldgen.isEmpty()) {
            int rules = pkg.worldgen.ores().size() + pkg.worldgen.patches().size();
            out.add(new Line("World generation: " + rules + " rule(s) (read and checked; new chunks are not changed yet).", Tone.WARN));
        }
        if (!pkg.loot.isEmpty()) out.add(new Line("Loot pools: " + pkg.loot.size() + " (read; not added to the game yet).", Tone.WARN));
        if (!pkg.spawns.isEmpty()) out.add(new Line("Spawn rules: " + pkg.spawns.size() + " (read; not applied yet).", Tone.WARN));
        if (pkg.render != null && !pkg.render.isEmpty()) {
            out.add(new Line("Sky, fog and tint colours: read; not applied yet.", Tone.WARN));
        }
        if (pkg.content != null && !pkg.content.buttons.isEmpty()) {
            out.add(new Line("On-screen buttons: " + pkg.content.buttons.size()
                + " (open the overlay with the Mod buttons key).", Tone.NORMAL));
        }
        if (!pkg.ignoredLists.isEmpty()) {
            out.add(new Line("Not supported yet, so left out: " + String.join(", ", pkg.ignoredLists), Tone.WARN));
        }
    }

    /** What a Lua (Zeus) mod keeps: its scripts and optional texture pack, and that they do not run yet. */
    private static void addLuaLines(List<Line> out, ModLua lua, Status status) {
        out.add(new Line("Lua mod", Tone.HEADING));
        out.add(new Line("Zeus mod API: " + lua.api + "   Main script: " + lua.main, Tone.NORMAL));
        out.add(new Line("Scripts: " + lua.scripts.size() + (lua.scripts.size() == 1 ? " Lua file" : " Lua files")
            + " (" + kb(lua.scriptBytes) + ").", Tone.NORMAL));
        if (!lua.minecraft.isEmpty()) out.add(new Line("For Minecraft: " + String.join(", ", lua.minecraft), Tone.NORMAL));
        if (!lua.license.isEmpty()) out.add(new Line("License: " + lua.license, Tone.NORMAL));
        if (!lua.packs.isEmpty()) {
            out.add(new Line("Bundled texture pack: " + String.join(", ", lua.packs) + " (" + kb(lua.packBytes) + ").", Tone.NORMAL));
        }
        if (lua.ignoredFiles > 0) {
            out.add(new Line("Left out: " + lua.ignoredFiles + (lua.ignoredFiles == 1 ? " file" : " files")
                + " that are not part of a Lua mod (docs, pictures).", Tone.NORMAL));
        }
        // The status sentence already says it when the mod is enabled; a turned-off or safe-mode Lua mod needs the line.
        if (status != Status.UNSUPPORTED) out.add(new Line(ModLua.NOT_RUN, Tone.WARN));
    }

    private static String kb(long bytes) {
        if (bytes >= 1024 * 1024) return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
        return Math.max(1, bytes / 1024) + " KB";
    }

    private static String statusSentence(Status status) {
        switch (status) {
            case LOADED: return "Loaded in this session.";
            case WILL_LOAD: return "Will load the next time the game starts.";
            case WILL_UPDATE: return "A newer copy is stored. It loads the next time the game starts; this session keeps the old one.";
            case WILL_UNLOAD: return "Is loaded now, but will not load the next time the game starts.";
            case DISABLED: return "Turned off. It will not load.";
            case UNSUPPORTED: return "This is a Lua mod. It is imported and kept, but its scripts do not run in this client version yet.";
            case SAFE_MODE: return "Safe mode is on, so no imported mod loads.";
            case INVALID: return "This mod is not valid and will not load.";
            default: return "This mod will not load.";
        }
    }

    private static Tone statusTone(Status status) {
        switch (status) {
            case LOADED: return Tone.GOOD;
            case WILL_LOAD:
            case WILL_UPDATE:
            case WILL_UNLOAD:
            case DISABLED:
            case SAFE_MODE: return Tone.NORMAL;
            case UNSUPPORTED: return Tone.WARN;
            default: return Tone.ERROR;
        }
    }

    /**
     * What the details pane says about where a mod may be used.
     *
     * @param custom true when the player set the rule, false when it is the author's multiplayer setting
     */
    public static List<Line> serverLines(ModServers.Rule rule, boolean custom) {
        return serverLines(rule, custom, false);
    }

    /** As {@link #serverLines(ModServers.Rule, boolean)}, with Lua-mod wording for a Lua mod. */
    public static List<Line> serverLines(ModServers.Rule rule, boolean custom, boolean lua) {
        List<Line> lines = new ArrayList<>();
        lines.add(new Line("Servers", Tone.HEADING));
        String source = custom ? " (your setting)" : lua ? " (the mod's default)" : " (the author's setting)";
        lines.add(new Line(ModServers.describe(rule) + source,
            rule.mode() == ModServers.Mode.LISTED && rule.servers().isEmpty() ? Tone.WARN : Tone.NORMAL));
        if (lua) {
            lines.add(new Line("This decides whether this mod is named in the mods list sent to a server, and which of its panels show there. "
                + "In singleplayer it is always used.", Tone.NORMAL));
        } else {
            lines.add(new Line("Items and blocks are added when the game starts, so this cannot switch them per server. It decides whether this mod is named "
                + "in the mods list sent to a server, and whether its HUD panels show there. In singleplayer the mod is always used.", Tone.NORMAL));
        }
        return lines;
    }

    /** The label of the Mods screen's folder button for the folder's state. */
    public static String folderButton(String state) {
        if (ModFolderSource.READY.equals(state) || ModFolderSource.ERROR.equals(state)) return "Sync folder";
        if (ModFolderSource.NEEDS_PERMISSION.equals(state)) return "Allow folder";
        return "Set folder";
    }

    /** What the details pane says about the Mods folder (a heading and the lines under it). */
    public static List<Line> folderLines(String state, String folderName, int files, String error) {
        List<Line> lines = new ArrayList<>();
        lines.add(new Line("Mods folder", Tone.HEADING));
        String where = folderName == null || folderName.isEmpty() ? "the Mods folder" : folderName + " / Mods";
        if (ModFolderSource.READY.equals(state)) {
            lines.add(new Line("Zips in " + where + ": " + files + ". They are copied into the game each time it starts, so a mod can be added, "
                + "changed or removed while the game is closed. Changed it while the game is open? Press Sync folder.", Tone.NORMAL));
            lines.add(new Line("Remove here takes a mod out of the game, not the file: delete the .zip in the folder as well, or it comes back when the file changes.", Tone.NORMAL));
            if (error != null && !error.isEmpty()) lines.add(new Line(error, Tone.WARN));
        } else if (ModFolderSource.NEEDS_PERMISSION.equals(state)) {
            lines.add(new Line("The browser needs you to allow " + where + " again (it asks once per visit). Press Allow folder, then reload the page to apply what it finds.", Tone.WARN));
        } else if (ModFolderSource.ERROR.equals(state)) {
            lines.add(new Line("The folder could not be read" + (error == null || error.isEmpty() ? "." : ": " + error), Tone.ERROR));
        } else {
            lines.add(new Line("Not set up. Press Set folder to choose a storage folder on this computer; zips you put in its Mods folder are loaded every time the game starts, "
                + "with no need to import them one by one. Needs a browser that can open folders (Chrome, Edge).", Tone.NORMAL));
        }
        return lines;
    }

    /** The one-line summary shown under the title of the screen. */
    public static String summary(List<ModStore.Installed> all, ModStore.Plan plan, Map<String, Long> loaded) {
        int on = 0;
        for (ModStore.Installed mod : all) {
            Status s = status(mod, plan, loaded);
            if (s == Status.LOADED || s == Status.WILL_UPDATE) on++;
        }
        return all.size() + (all.size() == 1 ? " mod imported, " : " mods imported, ") + on + " loaded now";
    }
}

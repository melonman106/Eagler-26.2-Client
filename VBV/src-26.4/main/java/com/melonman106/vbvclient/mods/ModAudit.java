package com.melonman106.vbvclient.mods;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Read-only views over an imported mod that the Mods screen and the mod checker both use.
 *
 * <p>{@link #permissions(ModPackage)} compares what a mod <em>declares</em> in its manifest (info.json,
 * fabric.mod.json or metadata.json) with what it actually <em>uses</em> (for a Lua mod: literal {@code gl.*} and
 * {@code commands.*} calls in its kept scripts). Declaring is never enforced: it exists so a player can see "this mod draws a HUD panel and talks in
 * chat" before trusting it, and so a mod that quietly grows a capability shows up as undeclared instead of silently
 * gaining one. Commands stay behind the separate Allow switch whatever a manifest says.</p>
 *
 * <p>{@link #check(byte[])} is the linter behind {@code VBV/tools/check-mod.sh}: it runs the same reader the game
 * uses and adds the cross-file checks a zip can only be judged on as a whole (missing item textures, tag members that
 * name items the mod does not have, an icon that is not square, how close it sits to the import limits).</p>
 */
public final class ModAudit {
    /** A Lua script drawing in the game window ({@code gl.*}) or registering commands ({@code commands.*}). */
    private static final Pattern LUA_GL = Pattern.compile("\\bgl\\s*[.\\[]");
    private static final Pattern LUA_COMMANDS = Pattern.compile("\\bcommands\\s*[.\\[]");

    private ModAudit() {}

    /** What a mod declares, what it uses, and the difference (used but not declared). */
    public record Permissions(List<String> declared, List<String> used, List<String> undeclared) {
        public boolean declaresEverything() {
            return undeclared.isEmpty();
        }

        /** One line for the details pane, such as "Uses HUD and chat; declares hud, chat." */
        public String line() {
            String uses = used.isEmpty() ? "no optional capabilities" : join(used);
            String says = declared.isEmpty() ? "declares none" : "declares " + join(declared);
            return "Uses " + uses + "; " + says + ".";
        }
    }

    public static Permissions permissions(ModPackage pkg) {
        if (pkg.manifest == null) return new Permissions(List.of(), List.of(), List.of());
        List<String> declared = pkg.manifest.permissions;
        Set<String> used = new LinkedHashSet<>();
        if (pkg.type() == ModType.LUA) {
            // The Zeus permissions a Lua script can declare are gl and commands; both are easy to spot in the kept scripts.
            for (Map.Entry<String, byte[]> file : pkg.files.entrySet()) {
                if (!file.getKey().endsWith(".lua")) continue;
                String source = new String(file.getValue(), StandardCharsets.UTF_8);
                if (LUA_GL.matcher(source).find()) used.add("gl");
                if (LUA_COMMANDS.matcher(source).find()) used.add("commands");
            }
        } else {
            if (pkg.content != null && !pkg.content.buttons.isEmpty()) used.add("hud");
            if (pkg.kinds.contains("hud") || pkg.manifest.declaredKinds.contains("hud")
                || pkg.manifest.declaredKinds.contains("button")) used.add("hud");
            if (!pkg.manifest.serverKinds.isEmpty()) used.add("server");
            if (pkg.manifest.serverKinds.contains("map")) used.add("world_map");
            for (ModEvents.Binding binding : pkg.allEvents()) {
                for (ModEvents.Action action : binding.actions()) {
                    if (action.kind() == ModEvents.Kind.MESSAGE || action.kind() == ModEvents.Kind.TITLE) used.add("chat");
                    else if (action.kind() == ModEvents.Kind.COMMAND) used.add("commands");
                }
            }
        }
        List<String> undeclared = new ArrayList<>();
        for (String permission : used) if (!declared.contains(permission)) undeclared.add(permission);
        return new Permissions(List.copyOf(declared), List.copyOf(used), List.copyOf(undeclared));
    }

    /** The result of checking one mod zip. {@code ok} is false when the game would refuse to load it. */
    public record Check(boolean ok, String id, String name, String version,
                        List<String> errors, List<String> warnings, List<String> notes, boolean lua) {
        public String text() {
            StringBuilder out = new StringBuilder();
            out.append(id.isEmpty() ? "(no id)" : id).append(" ").append(version.isEmpty() ? "" : version).append(' ')
                .append(name.isEmpty() ? "" : "- " + name).append('\n');
            String bad = "NOT LOADABLE: " + errors.size() + (errors.size() == 1 ? " problem." : " problems.");
            if (lua) out.append(ok ? "OK: this client accepts and keeps it, but does not run Lua mods yet." : bad).append('\n');
            else out.append(ok ? "OK: this client would load it." : bad).append('\n');
            if (!errors.isEmpty()) {
                out.append("Problems\n");
                for (String error : errors) out.append("  - ").append(error).append('\n');
            }
            if (!warnings.isEmpty()) {
                out.append("Warnings\n");
                for (String warning : warnings) out.append("  - ").append(warning).append('\n');
            }
            if (!notes.isEmpty()) {
                out.append("Notes\n");
                for (String note : notes) out.append("  - ").append(note).append('\n');
            }
            return out.toString();
        }
    }

    /** Checks a mod zip with the same reader the game uses, plus the checks only a whole zip can answer. */
    public static Check check(byte[] zip) {
        ModPackage pkg = ModPackage.read(zip);
        List<String> errors = new ArrayList<>(pkg.problems);
        List<String> warnings = new ArrayList<>(pkg.warnings);
        List<String> notes = new ArrayList<>();
        if (pkg.manifest == null) {
            return new Check(false, "", "", "", errors, warnings, notes, false);
        }
        String id = pkg.manifest.id;

        Set<String> itemIds = new LinkedHashSet<>();
        for (ModItems.ItemDef item : pkg.items) {
            itemIds.add(item.id());
            String texture = item.texture();
            if (texture != null && !texture.isEmpty()) {
                // textures are "item/gem" (the default), "ruby:item/gem" or a full path; a texture from another
                // namespace is somebody else's file and cannot be checked here.
                String path = texture;
                int colon = path.indexOf(':');
                boolean foreign = colon > 0 && !path.substring(0, colon).equals(id);
                if (colon > 0) path = path.substring(colon + 1);
                if (path.indexOf('/') < 0) path = "item/" + path;
                if (!foreign && !path.startsWith("../")) {
                    String asset = "assets/" + id + "/textures/" + path + ".png";
                    if (!pkg.files.containsKey(asset)) {
                        warnings.add("item \"" + item.id() + "\": " + asset + " is missing, so it draws the game's "
                            + "missing-texture image in the inventory and in the world.");
                    }
                }
            }
        }

        if (pkg.tags != null) {
            for (Map.Entry<String, List<String>> tag : pkg.tags.of("items").entrySet()) {
                for (String member : tag.getValue()) {
                    int colon = member.indexOf(':');
                    String namespace = colon > 0 ? member.substring(0, colon) : id;
                    String path = colon > 0 ? member.substring(colon + 1) : member;
                    if (namespace.equals(id) && !itemIds.contains(path)) {
                        warnings.add("tag #" + tag.getKey() + " names \"" + member + "\", but items.json has no such item.");
                    }
                }
            }
        }

        if (!pkg.entities.isEmpty()) {
            notes.add("Mobs: " + pkg.entities.size() + " defined; this version cannot register a new mob type yet.");
        }
        if (pkg.worldgen != null && !pkg.worldgen.isEmpty()) {
            notes.add("World generation: " + (pkg.worldgen.ores().size() + pkg.worldgen.patches().size())
                + " rule(s); this version does not change new chunks yet.");
        }

        boolean luaMod = pkg.type() == ModType.LUA;
        String iconName = luaMod ? "icon.png" : "pack.png";
        if (pkg.icon == null) {
            // ModPackage already warned that the icon file is missing or unusable; do not say it twice.
            boolean said = false;
            for (String warning : warnings) if (warning.contains("icon")) said = true;
            if (!said) warnings.add("No usable " + iconName + "; the Mods screen shows a letter instead.");
        } else {
            int[] size = ModPackage.pngSize(pkg.icon);
            if (size != null && size[0] != size[1]) {
                warnings.add(iconName + " is " + size[0] + "x" + size[1] + "; a square image fits the Mods list best.");
            }
        }
        if (luaMod && pkg.lua != null) {
            ModLua lua = pkg.lua;
            notes.add("Type: Lua mod (Zeus), API " + lua.api + ", main script " + lua.main + ", " + lua.scripts.size()
                + (lua.scripts.size() == 1 ? " Lua file" : " Lua files") + " (" + kb(lua.scriptBytes) + ")"
                + (lua.packs.isEmpty() ? "" : ", " + lua.packs.size() + " bundled pack(s)") + ".");
            if (lua.ignoredFiles > 0) notes.add("Left out " + lua.ignoredFiles + " file(s) that are not part of a Lua mod (docs, pictures).");
            warnings.add(ModLua.NOT_RUN);
        }

        Permissions permissions = permissions(pkg);
        if (!permissions.declaresEverything()) {
            warnings.add("Uses " + join(permissions.undeclared()) + " but does not declare \"permissions\". Adding them "
                + (luaMod ? "lets players see what it does." : "lets players see what it does; the mod still loads either way."));
        }
        notes.add(luaMod ? "Content: Lua scripts (kept, not run yet)."
            : "Content: " + (pkg.kinds.isEmpty() ? "none (assets only)" : join(pkg.kinds)) + ".");
        notes.add("Permissions: " + permissions.line());
        notes.add("Zip: " + kb(pkg.totalBytes) + " of " + kb(ModPackage.MAX_TOTAL_BYTES) + ", " + pkg.files.size()
            + " files of " + ModPackage.MAX_ENTRIES + " allowed.");
        return new Check(errors.isEmpty(), id, pkg.manifest.name, pkg.manifest.version,
            List.copyOf(errors), List.copyOf(warnings), List.copyOf(notes), luaMod);
    }

    private static String join(List<String> values) {
        if (values.isEmpty()) return "none";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) out.append(i == values.size() - 1 ? " and " : ", ");
            out.append(values.get(i));
        }
        return out.toString();
    }

    private static String kb(int bytes) {
        if (bytes >= 1024 * 1024) return (bytes / (1024 * 1024)) + " MB";
        return Math.max(1, bytes / 1024) + " KB";
    }
}

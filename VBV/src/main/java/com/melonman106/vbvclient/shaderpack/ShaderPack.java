package com.melonman106.vbvclient.shaderpack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A shader pack that has been read: its files, option declarations, texts, properties, id lists and programs. This is the
 * one object the rest of the shader code asks. It never changes the pack's files; everything is read and expanded in memory.
 * No game classes.
 */
public final class ShaderPack {
    /**
     * Macros the loader defines for {@code shaders.properties} and the id lists. (Shader sources get more, later.) This
     * client does not claim to be Iris: no {@code IS_IRIS}, no {@code IRIS_FEATURE_*}. {@code MC_VERSION} is 260200 for
     * 26.2, larger than any 1.x number so that "at least 1.16.5" style checks hold.
     * <p>{@code MC_OS_MAC} is defined although this is a browser: it is the macro packs use to say "no image load/store, no
     * compute shaders" (macOS stops at OpenGL 4.1), and WebGL2 has exactly those limits. A pack that has coloured lighting
     * through images (Solas's floodfill) then switches it off by itself instead of reading an image that is never written.
     */
    public static Map<String, String> loaderMacros() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("MC_VERSION", "260200");
        m.put("MC_GL_VERSION", "330");
        m.put("MC_GLSL_VERSION", "330");
        m.put("MC_OS_MAC", "");
        m.put("MC_GL_VENDOR_OTHER", "");
        m.put("MC_GL_RENDERER_OTHER", "");
        return m;
    }

    public final PackSource files;
    public final ShaderLang lang;
    public final ShaderOptions options;
    private final List<String> problems = new ArrayList<>();

    private ShaderPack(PackSource files) {
        this.files = files;
        this.lang = ShaderLang.load(files);
        this.options = ShaderOptions.discover(files);
        problems.addAll(options.problems());
        // Constants and any other option names that profiles, screens and sliders mention become options.
        ShaderProperties fixed = ShaderProperties.parse(files.text("shaders.properties"), loaderMacros(), Collections.emptyMap());
        for (List<String> tokens : fixed.profiles().values()) {
            for (String token : tokens) {
                String body = token.startsWith("!") ? token.substring(1) : token;
                int cut = body.length();
                for (char c : new char[] {':', '='}) {
                    int i = body.indexOf(c);
                    if (i >= 0) cut = Math.min(cut, i);
                }
                options.promoteConst(body.substring(0, cut));
            }
        }
        for (String name : fixed.sliders()) options.promoteConst(name);
        for (ShaderProperties.Screen screen : allScreens(fixed)) {
            for (String item : screen.items) options.promoteConst(item);
        }
    }

    public static ShaderPack load(PackSource shaders) {
        if (shaders == null || shaders.paths().isEmpty()) throw new ShaderPackException("The shaders folder is empty.");
        return new ShaderPack(shaders);
    }

    public static ShaderPack loadZip(byte[] zip) {
        return load(ZipPack.read(zip).shaders);
    }

    private static List<ShaderProperties.Screen> allScreens(ShaderProperties p) {
        List<ShaderProperties.Screen> out = new ArrayList<>();
        if (p.mainScreen() != null) out.add(p.mainScreen());
        out.addAll(p.screens().values());
        return out;
    }

    // ---- properties and id lists (with the options as they are now) ----

    public ShaderProperties properties() {
        return ShaderProperties.parse(files.text("shaders.properties"), loaderMacros(), options.macros());
    }

    public IdMaps blocks() {
        return IdMaps.read(file("block.properties"), "block");
    }

    public IdMaps items() {
        return IdMaps.read(file("item.properties"), "item");
    }

    public IdMaps entities() {
        return IdMaps.read(file("entity.properties"), "entity");
    }

    public ShaderProperties dimensions() {
        return file("dimension.properties");
    }

    private ShaderProperties file(String path) {
        return ShaderProperties.parse(files.text(path), loaderMacros(), options.macros());
    }

    /** The pack's folder for a dimension id (see {@link ProgramLookup#folderFor}), or null when it has none. */
    public String dimensionFolder(String dimensionId) {
        return ProgramLookup.folderFor(dimensions(), dimensionId);
    }

    // ---- programs ----

    /** One program, read: the files it uses, their text with the includes expanded and the player's choices put in. */
    public static final class Program {
        public final String requested;
        public final ProgramLookup.Files files;
        public final ShaderIncludes.Expanded vertex;
        public final ShaderIncludes.Expanded fragment;
        public final ShaderIncludes.Expanded compute;
        /** What the fragment shader says about its outputs and the pack's buffers; null when it has no fragment shader. */
        public final ProgramInfo info;

        Program(String requested, ProgramLookup.Files files, ShaderIncludes.Expanded vertex, ShaderIncludes.Expanded fragment,
                ShaderIncludes.Expanded compute, ProgramInfo info) {
            this.requested = requested;
            this.files = files;
            this.vertex = vertex;
            this.fragment = fragment;
            this.compute = compute;
            this.info = info;
        }

        public List<String> problems() {
            List<String> out = new ArrayList<>();
            if (vertex != null) out.addAll(vertex.problems);
            if (fragment != null) out.addAll(fragment.problems);
            if (compute != null) out.addAll(compute.problems);
            if (info != null) out.addAll(info.problems);
            return out;
        }
    }

    /** Reads a program for a dimension folder ({@code world0}...). Null when the pack has no such program. */
    public Program program(String dimensionFolder, String name) {
        ProgramLookup.Files f = ProgramLookup.find(files, dimensionFolder, name);
        if (f == null || !f.any()) return null;
        ShaderIncludes.Expanded vertex = expand(f.vertex);
        ShaderIncludes.Expanded fragment = expand(f.fragment);
        ShaderIncludes.Expanded compute = expand(f.compute);
        ProgramInfo info = null;
        if (fragment != null) {
            // The choices are already in the text (applyToSource); the source's own #define lines are what counts.
            info = ProgramInfo.parse(fragment.text, loaderMacros());
        }
        return new Program(name, f, vertex, fragment, compute, info);
    }

    private ShaderIncludes.Expanded expand(String path) {
        if (path == null) return null;
        ShaderIncludes.Expanded e = ShaderIncludes.expand(files, path);
        String changed = options.applyToSource(e.text);
        return changed == e.text ? e : new ShaderIncludes.Expanded(changed, e.map, e.problems, e.files);
    }

    // ---- checks ----

    /**
     * Things in the pack's own settings that do not fit together: a screen that names an option or sub-screen that does not
     * exist (a name that only has a text in the language file is a label and is fine), a profile or slider that names an
     * unknown option. The pack still works; this is for the person who made it and for tests.
     */
    public List<String> audit() {
        List<String> out = new ArrayList<>();
        ShaderProperties p = ShaderProperties.parse(files.text("shaders.properties"), loaderMacros(), Collections.emptyMap());
        Map<String, ShaderProperties.Screen> screens = p.screens();
        List<ShaderProperties.Screen> list = allScreens(p);
        for (ShaderProperties.Screen s : list) {
            String where = s.name.isEmpty() ? "screen" : "screen." + s.name;
            for (String item : s.items) {
                if (item.equals("<empty>") || item.equals("<profile>") || item.equals("*")) continue;
                if (item.startsWith("[") && item.endsWith("]")) {
                    if (!screens.containsKey(item.substring(1, item.length() - 1))) out.add(where + ": no sub-screen " + item);
                } else if (!options.has(item) && lang.option(item) == null) {
                    out.add(where + ": " + item + " is not an option");
                }
            }
        }
        for (String slider : p.sliders()) {
            if (!options.has(slider)) out.add("sliders: " + slider + " is not an option");
        }
        for (Map.Entry<String, List<String>> e : p.profiles().entrySet()) {
            ShaderOptions.Effective eff = options.effective(e.getKey(), p.profiles());
            for (String u : eff.unknown) out.add("profile." + e.getKey() + ": unknown " + u);
        }
        return out;
    }

    /**
     * The options the pack itself puts on a screen, a slider or a profile, in that order. Internal macros that no screen
     * names (wrapper switches such as {@code FRAGMENT_SHADER}, or values derived inside an {@code #if}) are left out, so a
     * settings screen cannot turn them off and break the pack's own programs.
     */
    public List<ShaderOptions.Option> screenOptions() {
        ShaderProperties p = properties();
        Set<String> names = new LinkedHashSet<>();
        for (ShaderProperties.Screen s : allScreens(p)) {
            for (String item : s.items) {
                if (item.equals("<empty>") || item.equals("<profile>") || item.equals("*")) continue;
                if (item.startsWith("[") && item.endsWith("]")) continue;
                if (options.has(item)) names.add(item);
            }
        }
        for (String slider : p.sliders()) if (options.has(slider)) names.add(slider);
        for (List<String> tokens : p.profiles().values()) {
            for (String token : tokens) {
                String body = token.startsWith("!") ? token.substring(1) : token;
                if (body.startsWith("profile.")) continue;
                int cut = body.length();
                for (char c : new char[] {':', '='}) {
                    int i = body.indexOf(c);
                    if (i >= 0) cut = Math.min(cut, i);
                }
                String name = body.substring(0, cut);
                if (options.has(name)) names.add(name);
            }
        }
        List<ShaderOptions.Option> out = new ArrayList<>();
        for (String name : names) out.add(options.get(name));
        return out;
    }

    /** The names that appear in screens but are not options: text-only lines (labels). */
    public Set<String> screenLabels() {
        Set<String> out = new LinkedHashSet<>();
        ShaderProperties p = ShaderProperties.parse(files.text("shaders.properties"), loaderMacros(), Collections.emptyMap());
        for (ShaderProperties.Screen s : allScreens(p)) {
            for (String item : s.items) {
                if (item.equals("<empty>") || item.equals("<profile>") || item.equals("*") || item.startsWith("[")) continue;
                if (!options.has(item)) out.add(item);
            }
        }
        return out;
    }
}

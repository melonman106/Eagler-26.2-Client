package com.melonman106.vbvclient.shaderpack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Which files make up a program, for a dimension. A program is named ({@code gbuffers_terrain}, {@code composite3},
 * {@code final}); its stages are {@code .vsh}, {@code .gsh}, {@code .fsh} (and {@code .csh} for compute). Each file is looked
 * for in the dimension's folder ({@code world0/}, {@code world-1/}, {@code world1/}), then in the shaders folder itself. When
 * a program has no file at all, the program it falls back to is used instead (the table is the one in the OptiFine
 * documentation, "Programs"); all stages of a program then come from the same program. No game classes.
 */
public final class ProgramLookup {
    private ProgramLookup() {}

    private static final Map<String, String> FALLBACK = new LinkedHashMap<>();

    static {
        String[][] table = {
            {"shadow_solid", "shadow"}, {"shadow_cutout", "shadow"},
            {"gbuffers_textured", "gbuffers_basic"}, {"gbuffers_textured_lit", "gbuffers_textured"},
            {"gbuffers_skybasic", "gbuffers_basic"}, {"gbuffers_skytextured", "gbuffers_textured"},
            {"gbuffers_terrain", "gbuffers_textured_lit"}, {"gbuffers_terrain_solid", "gbuffers_terrain"},
            {"gbuffers_terrain_cutout", "gbuffers_terrain"}, {"gbuffers_damagedblock", "gbuffers_terrain"},
            {"gbuffers_block", "gbuffers_terrain"}, {"gbuffers_beaconbeam", "gbuffers_textured"},
            {"gbuffers_item", "gbuffers_textured_lit"}, {"gbuffers_entities", "gbuffers_textured_lit"},
            {"gbuffers_entities_glowing", "gbuffers_entities"}, {"gbuffers_armor_glint", "gbuffers_textured"},
            {"gbuffers_spidereyes", "gbuffers_textured"}, {"gbuffers_hand", "gbuffers_textured_lit"},
            {"gbuffers_weather", "gbuffers_textured_lit"}, {"gbuffers_water", "gbuffers_terrain"},
            {"gbuffers_hand_water", "gbuffers_hand"},
        };
        for (String[] row : table) FALLBACK.put(row[0], row[1]);
    }

    /** The program used when this one has no file, or null. */
    public static String fallback(String program) {
        return FALLBACK.get(program);
    }

    /** The program, then its fallback, then that one's, and so on. */
    public static List<String> chain(String program) {
        List<String> out = new ArrayList<>();
        String p = program;
        while (p != null && !out.contains(p)) {
            out.add(p);
            p = FALLBACK.get(p);
        }
        return out;
    }

    /** The files of one program. A stage with no file is null. */
    public static final class Files {
        /** The program the files belong to: the one asked for, or a program it falls back to. */
        public final String program;
        public final String vertex;
        public final String geometry;
        public final String fragment;
        public final String compute;

        Files(String program, String vertex, String geometry, String fragment, String compute) {
            this.program = program;
            this.vertex = vertex;
            this.geometry = geometry;
            this.fragment = fragment;
            this.compute = compute;
        }

        public boolean any() {
            return vertex != null || geometry != null || fragment != null || compute != null;
        }
    }

    /** The files for a program, or null when neither it nor anything it falls back to has a file. */
    public static Files find(PackSource files, String dimensionFolder, String program) {
        for (String name : chain(program)) {
            String v = stage(files, dimensionFolder, name, "vsh");
            String g = stage(files, dimensionFolder, name, "gsh");
            String f = stage(files, dimensionFolder, name, "fsh");
            String c = stage(files, dimensionFolder, name, "csh");
            if (v != null || g != null || f != null || c != null) return new Files(name, v, g, f, c);
        }
        return null;
    }

    private static String stage(PackSource files, String dimensionFolder, String name, String extension) {
        if (dimensionFolder != null && !dimensionFolder.isEmpty()) {
            String inDimension = dimensionFolder + "/" + name + "." + extension;
            if (files.exists(inDimension)) return inDimension;
        }
        String top = name + "." + extension;
        return files.exists(top) ? top : null;
    }

    /** The names of the programs that have a file in the dimension's folder or at the top, sorted. */
    public static Set<String> programs(PackSource files, String dimensionFolder) {
        Set<String> out = new TreeSet<>();
        String prefix = dimensionFolder == null || dimensionFolder.isEmpty() ? "" : dimensionFolder + "/";
        for (String path : files.paths()) {
            String rest;
            if (!prefix.isEmpty() && path.startsWith(prefix)) rest = path.substring(prefix.length());
            else if (path.indexOf('/') < 0) rest = path;
            else continue;
            if (rest.indexOf('/') >= 0) continue;
            int dot = rest.lastIndexOf('.');
            if (dot <= 0) continue;
            String ext = rest.substring(dot + 1);
            if (ext.equals("vsh") || ext.equals("fsh") || ext.equals("gsh") || ext.equals("csh")) out.add(rest.substring(0, dot));
        }
        return out;
    }

    /**
     * The dimension folders present in the pack ({@code world0}, {@code world-1}, {@code world1}, and any named by
     * dimension.properties). A pack whose overworld programs are at the top of the shaders folder (no {@code world0/})
     * still has an overworld: when top-level program files exist, {@code world0} is added so they are found and checked.
     */
    public static Set<String> dimensionFolders(PackSource files, ShaderProperties dimension) {
        Set<String> out = new LinkedHashSet<>();
        boolean rootProgram = false;
        for (String path : files.paths()) {
            int slash = path.indexOf('/');
            if (slash > 0 && path.startsWith("world")) {
                out.add(path.substring(0, slash));
            } else if (slash < 0) {
                int dot = path.lastIndexOf('.');
                if (dot > 0) {
                    String ext = path.substring(dot + 1);
                    if (ext.equals("vsh") || ext.equals("fsh") || ext.equals("gsh") || ext.equals("csh")) rootProgram = true;
                }
            }
        }
        if (rootProgram) out.add("world0");
        if (dimension != null) out.addAll(folderToIds(dimension).keySet());
        return Collections.unmodifiableSet(out);
    }

    /** The folder for a dimension id such as {@code minecraft:the_nether} (or {@code -1}); null when the pack has no folder for it. */
    public static String folderFor(ShaderProperties dimension, String dimensionId) {
        if (dimension != null) {
            for (Map.Entry<String, List<String>> e : folderToIds(dimension).entrySet()) {
                if (e.getValue().contains(dimensionId)) return e.getKey();
            }
        }
        switch (dimensionId) {
            case "minecraft:overworld":
            case "0":
                return "world0";
            case "minecraft:the_nether":
            case "-1":
                return "world-1";
            case "minecraft:the_end":
            case "1":
                return "world1";
            default:
                return null;
        }
    }

    private static Map<String, List<String>> folderToIds(ShaderProperties dimension) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : dimension.withPrefix("dimension.").entrySet()) {
            if (e.getKey().isEmpty() || e.getKey().indexOf('.') >= 0) continue;
            out.put(e.getKey(), ShaderProperties.words(e.getValue()));
        }
        return out;
    }
}

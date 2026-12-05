package com.melonman106.vbvclient.shaderpack;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

/**
 * Reads a shader pack zip, translates every vertex/fragment program of every dimension folder to GLSL ES 3.00 and writes
 * them, one JSON object per line, for {@code shaderpack_gl_check.py}, which compiles them in headless Chromium (WebGL2).
 * Nothing from the pack is kept anywhere else. Not part of the client.
 *
 * <p>Usage: {@code ShaderPackDump pack.zip out.ndjson [--variants default,profiles,sweep,random:SEED:COUNT:REPS] [--dims a,b]
 * [--only a,b] [--all] [--from OPTION] [--screens-only] [--set OPTION=VALUE]...}. {@code --from} starts a sweep at that
 * option (names are swept in alphabetical order, so a cut-off sweep can be resumed). {@code --screens-only} sweeps only the
 * options that are on one of the pack's settings screens; without it every option that a program mentions is swept, including
 * the switches a pack's own wrapper files define (stage, dimension and program markers) that fail when turned off. Variants: {@code default} the options as the pack has them;
 * {@code profiles} each profile of the pack; {@code sweep} each option on its own at each other value (only the programs that
 * mention the option); {@code random} REPS times set COUNT random options to random values. A program whose translated text
 * was already written is not written again.
 */
public final class ShaderPackDump {
    private ShaderPackDump() {}

    private static ShaderPack pack;
    private static BufferedWriter out;
    private static final Set<String> SEEN = new HashSet<>();
    private static Set<String> dims;
    private static Set<String> only;
    private static boolean all;
    private static String sweepFrom = "";
    private static boolean screensOnly;
    private static final List<String> SKIPPED = new ArrayList<>();
    private static int written;
    private static int translated;

    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            System.err.println("usage: ShaderPackDump pack.zip out.ndjson [--variants default,profiles,sweep,random:SEED:COUNT:REPS]"
                + " [--dims a,b] [--only a,b] [--all] [--from OPTION] [--screens-only] [--set OPTION=VALUE]...");
            System.exit(2);
        }
        byte[] zip = Files.readAllBytes(Paths.get(args[0]));
        Path target = Paths.get(args[1]);
        List<String> variants = new ArrayList<>(Arrays.asList("default"));
        List<String> sets = new ArrayList<>();
        for (int i = 2; i < args.length; i++) {
            switch (args[i]) {
                case "--variants": variants = new ArrayList<>(Arrays.asList(args[++i].split(","))); break;
                case "--set": sets.add(args[++i]); break;
                case "--dims": dims = new LinkedHashSet<>(Arrays.asList(args[++i].split(","))); break;
                case "--only": only = new LinkedHashSet<>(Arrays.asList(args[++i].split(","))); break;
                case "--all": all = true; break;
                case "--from": sweepFrom = args[++i]; break;
                case "--screens-only": screensOnly = true; break;
                default: throw new IllegalArgumentException("unknown argument " + args[i]);
            }
        }
        pack = ShaderPack.loadZip(zip);
        for (String s : sets) {
            int eq = s.indexOf('=');
            if (eq < 0 || !pack.options.set(s.substring(0, eq), s.substring(eq + 1))) throw new IllegalArgumentException("cannot set " + s);
        }
        Map<String, String> base = pack.options.overrides();
        try (BufferedWriter w = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {
            out = w;
            Map<String, Set<String>> words = null;
            for (String v : variants) {
                pack.options.reset();
                pack.options.load(base);
                if (v.equals("default")) {
                    emitVariant("", null);
                } else if (v.equals("profiles")) {
                    for (String profile : pack.properties().profiles().keySet()) {
                        pack.options.reset();
                        pack.options.load(base);
                        pack.options.applyProfile(profile, pack.properties().profiles());
                        emitVariant("profile " + profile, null);
                    }
                } else if (v.equals("sweep")) {
                    if (words == null) words = wordsPerProgram();
                    sweep(base, words);
                } else if (v.startsWith("random:")) {
                    String[] a = v.split(":");
                    random(base, Long.parseLong(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]));
                } else {
                    throw new IllegalArgumentException("unknown variant " + v);
                }
            }
            w.write("{\"skipped\":" + strings(SKIPPED) + "}\n");
        }
        System.out.println("wrote " + target + ": " + written + " shaders (" + translated + " translated), skipped " + SKIPPED.size());
    }

    private static boolean wanted(String dim, String name) {
        if (dims != null && !dims.contains(dim)) return false;
        if (only != null && !only.contains(name)) return false;
        if (!all && (name.startsWith("dh_") || name.startsWith("clrwl_") || name.startsWith("voxy_"))) return false;
        return true;
    }

    private static Map<String, Set<String>> wordsPerProgram() {
        Map<String, Set<String>> m = new HashMap<>();
        ShaderProperties props = pack.properties();
        for (String dim : ProgramLookup.dimensionFolders(pack.files, pack.dimensions())) {
            for (String name : ProgramLookup.programs(pack.files, dim)) {
                if (!wanted(dim, name) || !props.programEnabled(dim, name)) continue;
                ShaderPack.Program p = pack.program(dim, name);
                if (p == null || p.vertex == null || p.fragment == null) continue;
                Set<String> words = new HashSet<>();
                collectWords(p.vertex.text, words);
                collectWords(p.fragment.text, words);
                m.put(dim + "/" + name, words);
            }
        }
        return m;
    }

    private static void collectWords(String text, Set<String> into) {
        int n = text.length();
        int i = 0;
        while (i < n) {
            char c = text.charAt(i);
            if (c == '_' || Character.isLetter(c)) {
                int j = i + 1;
                while (j < n && (text.charAt(j) == '_' || Character.isLetterOrDigit(text.charAt(j)))) j++;
                into.add(text.substring(i, j));
                i = j;
            } else {
                i++;
            }
        }
    }

    private static void sweep(Map<String, String> base, Map<String, Set<String>> words) throws IOException {
        Set<String> onScreens = new HashSet<>();
        if (screensOnly) {
            ShaderProperties props = pack.properties();
            if (props.mainScreen() != null) onScreens.addAll(props.mainScreen().items);
            for (ShaderProperties.Screen sc : props.screens().values()) onScreens.addAll(sc.items);
            onScreens.addAll(props.sliders());
        }
        for (Map.Entry<String, ShaderOptions.Option> e : new TreeMap<>(pack.options.all()).entrySet()) {
            ShaderOptions.Option o = e.getValue();
            if (o.locked || o.name.compareTo(sweepFrom) < 0) continue;
            if (screensOnly && !onScreens.contains("*") && !onScreens.contains(o.name)) continue;
            Set<String> programs = new LinkedHashSet<>();
            for (Map.Entry<String, Set<String>> w : words.entrySet()) if (w.getValue().contains(o.name)) programs.add(w.getKey());
            if (programs.isEmpty()) continue;
            List<String> values = new ArrayList<>();
            for (String v : o.values) if (!v.equals(pack.options.value(o.name))) values.add(v);
            if (values.size() > 4) values = Arrays.asList(values.get(0), values.get(values.size() / 2), values.get(values.size() - 1));
            for (String v : values) {
                pack.options.reset();
                pack.options.load(base);
                if (!pack.options.set(o.name, v)) continue;
                emitVariant(o.name + "=" + v, programs);
            }
        }
    }

    private static void random(Map<String, String> base, long seed, int count, int reps) throws IOException {
        Random r = new Random(seed);
        List<ShaderOptions.Option> list = new ArrayList<>();
        for (ShaderOptions.Option o : new TreeMap<>(pack.options.all()).values()) if (!o.locked && o.values.size() > 1) list.add(o);
        for (int rep = 0; rep < reps; rep++) {
            pack.options.reset();
            pack.options.load(base);
            StringBuilder label = new StringBuilder("random " + seed + "." + rep);
            for (int k = 0; k < count; k++) {
                ShaderOptions.Option o = list.get(r.nextInt(list.size()));
                String v = o.values.get(r.nextInt(o.values.size()));
                if (pack.options.set(o.name, v)) label.append(' ').append(o.name).append('=').append(v);
            }
            emitVariant(label.toString(), null);
        }
    }

    /** Translates the programs (all, or just those in {@code only}) with the options as they are now and writes the new ones. */
    private static void emitVariant(String label, Set<String> onlyPrograms) throws IOException {
        ShaderProperties props = pack.properties();
        for (String dim : ProgramLookup.dimensionFolders(pack.files, pack.dimensions())) {
            for (String name : ProgramLookup.programs(pack.files, dim)) {
                String id = dim + "/" + name;
                if (onlyPrograms != null && !onlyPrograms.contains(id)) continue;
                if (!wanted(dim, name)) {
                    if (label.isEmpty()) SKIPPED.add(id + ": distant horizons, voxy or colorwheel program (not supported)");
                    continue;
                }
                if (!props.programEnabled(dim, name)) {
                    if (label.isEmpty()) SKIPPED.add(id + ": switched off by shaders.properties");
                    continue;
                }
                ShaderPack.Program p = pack.program(dim, name);
                if (p == null) continue;
                if (p.compute != null || p.files.geometry != null || p.vertex == null || p.fragment == null) {
                    if (label.isEmpty()) SKIPPED.add(id + ": not a plain vertex + fragment program");
                    continue;
                }
                GlslTranslator.Result v = GlslTranslator.translate(GlslTranslator.Stage.VERTEX, p.vertex);
                GlslTranslator.Result f = GlslTranslator.translate(GlslTranslator.Stage.FRAGMENT, p.fragment);
                translated++;
                String key = sha1(v.text + "\u0000" + f.text);
                if (!SEEN.add(key)) continue;
                String full = label.isEmpty() ? id : id + " [" + label + "]";
                write(full, dim, name, "vertex", v, p.vertex);
                write(full, dim, name, "fragment", f, p.fragment);
                written += 2;
            }
        }
    }

    private static void write(String id, String dim, String name, String stage, GlslTranslator.Result r, ShaderIncludes.Expanded src)
        throws IOException {
        StringBuilder j = new StringBuilder(r.text.length() + 1024);
        j.append("{\"id\":").append(str(id)).append(",\"dim\":").append(str(dim)).append(",\"name\":").append(str(name))
            .append(",\"stage\":").append(str(stage))
            .append(",\"version\":").append(str(r.originalVersion == null ? "" : r.originalVersion))
            .append(",\"conversions\":").append(r.conversions)
            .append(",\"moved\":").append(r.movedInitialisers)
            .append(",\"failed\":").append(r.failed)
            .append(",\"unknown\":").append(strings(r.unknownNames))
            .append(",\"files\":").append(strings(src.files))
            .append(",\"runs\":").append(runs(src))
            .append(",\"problems\":").append(strings(r.problems))
            .append(",\"outputs\":").append(ints(r.outputs))
            .append(",\"defaults\":").append(map(r.uniformDefaults))
            .append(",\"text\":").append(str(r.text)).append("}\n");
        out.write(j.toString());
    }

    private static String sha1(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x));
            return b.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The source map as runs: [expandedLine, fileIndex, fileLine, count]. */
    private static String runs(ShaderIncludes.Expanded e) {
        StringBuilder s = new StringBuilder("[");
        int total = e.map.lines();
        int start = 1;
        boolean first = true;
        while (start <= total) {
            String file = e.map.file(start);
            int line = e.map.line(start);
            int end = start;
            while (end + 1 <= total && java.util.Objects.equals(e.map.file(end + 1), file) && e.map.line(end + 1) == e.map.line(end) + 1) end++;
            if (!first) s.append(',');
            first = false;
            s.append('[').append(start).append(',').append(e.files.indexOf(file)).append(',').append(line).append(',')
                .append(end - start + 1).append(']');
            start = end + 1;
        }
        return s.append(']').toString();
    }

    private static String map(Map<String, String> m) {
        StringBuilder s = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, String> e : new LinkedHashMap<>(m).entrySet()) {
            if (!first) s.append(',');
            first = false;
            s.append(str(e.getKey())).append(':').append(str(e.getValue()));
        }
        return s.append('}').toString();
    }

    private static String ints(Iterable<Integer> values) {
        StringBuilder s = new StringBuilder("[");
        boolean first = true;
        for (int v : values) {
            if (!first) s.append(',');
            first = false;
            s.append(v);
        }
        return s.append(']').toString();
    }

    private static String strings(Iterable<String> values) {
        StringBuilder s = new StringBuilder("[");
        boolean first = true;
        for (String v : values) {
            if (!first) s.append(',');
            first = false;
            s.append(str(v));
        }
        return s.append(']').toString();
    }

    private static String str(String v) {
        StringBuilder s = new StringBuilder(v.length() + 2).append('"');
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '"': s.append("\\\""); break;
                case '\\': s.append("\\\\"); break;
                case '\n': s.append("\\n"); break;
                case '\r': s.append("\\r"); break;
                case '\t': s.append("\\t"); break;
                default:
                    if (c < 0x20) s.append(String.format("\\u%04x", (int) c));
                    else s.append(c);
            }
        }
        return s.append('"').toString();
    }
}

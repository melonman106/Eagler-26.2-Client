package com.melonman106.vbvclient.shaderpack.plan;

import com.melonman106.vbvclient.shaderpack.GlslTranslator;
import com.melonman106.vbvclient.shaderpack.ProgramInfo;
import com.melonman106.vbvclient.shaderpack.ProgramLookup;
import com.melonman106.vbvclient.shaderpack.ShaderPack;
import com.melonman106.vbvclient.shaderpack.ShaderProperties;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Works out a {@link PassPlan} from a loaded {@link ShaderPack}. Reads the pack's programs, its {@code const} settings and
 * the pass-related lines of {@code shaders.properties}; translates the programs (unless told not to) to learn what they
 * declare and which buffers they read. Writes nothing and starts nothing. No game classes.
 *
 * <p>Order of a frame, as in OptiFine: {@code begin*}, {@code prepare*}, {@code shadow}, the {@code gbuffers_*} programs,
 * {@code deferred*}, {@code composite*}, {@code final}. Programs for Distant Horizons ({@code dh_*}), Voxy ({@code voxy_*}),
 * Clear Water ({@code clrwl_*}) and compute programs are not planned.
 */
public final class PassPlanner {
    private PassPlanner() {}

    /** The gbuffers programs that are drawn with (a program of a fallback is used when the pack has no file for the name). */
    private static final String[] GBUFFERS = {
        "gbuffers_basic", "gbuffers_textured", "gbuffers_textured_lit", "gbuffers_skybasic", "gbuffers_skytextured",
        "gbuffers_clouds", "gbuffers_terrain", "gbuffers_damagedblock", "gbuffers_water", "gbuffers_block", "gbuffers_beaconbeam",
        "gbuffers_item", "gbuffers_entities", "gbuffers_entities_glowing", "gbuffers_armor_glint", "gbuffers_spidereyes",
        "gbuffers_hand", "gbuffers_hand_water", "gbuffers_weather",
    };
    /** Programs used only when the pack has a file of exactly that name. */
    private static final String[] GBUFFERS_OWN_FILE = {
        "gbuffers_terrain_solid", "gbuffers_terrain_cutout", "gbuffers_terrain_cutout_mip", "gbuffers_block_translucent",
        "gbuffers_entities_translucent", "gbuffers_lightning", "gbuffers_line",
    };

    /** Whole-pack switches from {@code shaders.properties} that the renderer reads. */
    private static final String[] SETTINGS = {
        "oldHandLight", "oldLighting", "separateAo", "underwaterOverlay", "vignette", "sun", "moon", "clouds", "stars", "fog",
        "rain.depth", "beacon.beam.depth", "particles.ordering", "shadow.culling", "shadowEntities", "shadowBlockEntities",
        "shadowPlayer", "shadowTerrain", "shadowTranslucent", "dynamicHandLight", "frustum.culling", "skyboxOnly", "weather",
        "oldBlockLight", "separateEntityDraws", "backFace.solid", "backFace.cutout", "backFace.cutoutMipped", "backFace.translucent",
        "fog.start", "fog.end",
    };

    private static final Pattern BUFFER_CONST = Pattern.compile("colortex(\\d{1,2})(Format|Clear|ClearColor|MipmapEnabled)");
    private static final Pattern OLD_BUFFER_CONST = Pattern.compile("(gcolor|gdepth|gnormal|composite|gaux[1-4])(Format|Clear|ClearColor|MipmapEnabled)");
    private static final Pattern NUMBER = Pattern.compile("[-+]?[0-9]*\\.?[0-9]+(?:[eE][-+]?[0-9]+)?[fF]?");
    private static final Pattern VEC4 = Pattern.compile("vec4\\s*\\(([^)]*)\\)");

    /** Plans a dimension and translates every program. */
    public static PassPlan plan(ShaderPack pack, String dimensionFolder, Caps caps) {
        return plan(pack, dimensionFolder, caps, true);
    }

    /**
     * @param translate false skips the translation: the plan then has no reads, uniforms or outputs of the programs (and no
     *     {@link PassPlan.Pass#vertex}), which is quick and enough for the buffers and the pass list
     */
    public static PassPlan plan(ShaderPack pack, String dimensionFolder, Caps caps, boolean translate) {
        ShaderProperties props = pack.properties();
        PassPlan plan = new PassPlan(dimensionFolder, caps);
        Set<String> present = ProgramLookup.programs(pack.files, dimensionFolder);

        // ---- which programs, in which order ----
        List<String[]> order = new ArrayList<>(); // {requested, kind}
        for (String base : new String[] {"begin", "prepare"}) addNumbered(order, present, base, PassPlan.Kind.PREPARE);
        order.add(new String[] {"shadow", PassPlan.Kind.SHADOW.name()});
        order.add(new String[] {"shadow_solid", PassPlan.Kind.SHADOW.name()});
        order.add(new String[] {"shadow_cutout", PassPlan.Kind.SHADOW.name()});
        for (String g : GBUFFERS) order.add(new String[] {g, PassPlan.Kind.GBUFFER.name()});
        for (String g : GBUFFERS_OWN_FILE) order.add(new String[] {g, PassPlan.Kind.GBUFFER.name()});
        addNumbered(order, present, "deferred", PassPlan.Kind.DEFERRED);
        addNumbered(order, present, "composite", PassPlan.Kind.COMPOSITE);
        order.add(new String[] {"final", PassPlan.Kind.FINAL.name()});

        List<ShaderPack.Program> programs = new ArrayList<>();
        for (String[] item : order) {
            String name = item[0];
            PassPlan.Kind kind = PassPlan.Kind.valueOf(item[1]);
            if (!props.programEnabled(dimensionFolder, name)) continue;
            ShaderPack.Program p = pack.program(dimensionFolder, name);
            if (p == null || p.fragment == null) continue;
            // a gbuffers program may stand in through its fallback; everything else needs a file of its own name
            boolean ownFile = p.files.program.equals(name);
            if (kind == PassPlan.Kind.GBUFFER ? !ownFile && !isIn(GBUFFERS, name) : !ownFile) continue;
            if (p.vertex == null) {
                plan.problems.add(dimensionFolder + "/" + name + ": has a fragment shader but no vertex shader; not planned");
                continue;
            }
            PassPlan.Pass pass = new PassPlan.Pass(dimensionFolder + "/" + name, kind, name, p.files.program, p.files.vertex, p.files.fragment);
            plan.passes.add(pass);
            programs.add(p);
        }

        // ---- constants of the programs ----
        Map<String, String> constantOwner = new LinkedHashMap<>();
        for (int i = 0; i < programs.size(); i++) {
            ShaderPack.Program p = programs.get(i);
            if (p.info == null) continue;
            for (Map.Entry<String, String> e : p.info.constants.entrySet()) {
                String known = plan.constants.get(e.getKey());
                if (known == null) {
                    plan.constants.put(e.getKey(), e.getValue());
                    constantOwner.put(e.getKey(), plan.passes.get(i).id);
                } else if (!known.equals(e.getValue())) {
                    plan.notes.add(e.getKey() + " is " + known + " in " + constantOwner.get(e.getKey()) + " and " + e.getValue() + " in "
                        + plan.passes.get(i).id + "; the first is used");
                }
            }
        }
        // the old buffer names (gcolor, gdepth, gnormal, composite, gaux1..4) take the same constants as colortex0..7:
        // "const int gaux3Format = R16F;" is the format of colortex6. An explicit colortexN constant wins.
        for (Map.Entry<String, String> e : new ArrayList<>(plan.constants.entrySet())) {
            Matcher m = OLD_BUFFER_CONST.matcher(e.getKey());
            if (!m.matches()) continue;
            int idx = UniformCatalog.colorBuffer(m.group(1));
            if (idx < 0) continue;
            plan.constants.putIfAbsent("colortex" + idx + m.group(2), e.getValue());
        }
        for (String key : SETTINGS) {
            String v = props.get(key);
            if (v != null) plan.settings.put(key, v);
        }

        // ---- textures and custom uniforms ----
        for (Map.Entry<String, String> e : props.withPrefix("texture.").entrySet()) {
            List<String> w = ShaderProperties.words(e.getValue());
            if (w.isEmpty()) continue;
            String key = e.getKey();
            int dot = key.indexOf('.');
            String stage = dot < 0 ? null : key.substring(0, dot);
            String sampler = dot < 0 ? key : key.substring(dot + 1);
            if (sampler.equals("noise")) sampler = "noisetex";
            plan.textures.add(texture(pack, stage, sampler, w));
        }
        for (Map.Entry<String, String> e : props.withPrefix("customTexture.").entrySet()) {
            List<String> w = ShaderProperties.words(e.getValue());
            if (!w.isEmpty() && e.getKey().indexOf('.') < 0) plan.textures.add(texture(pack, null, e.getKey(), w));
        }
        for (String prefix : new String[] {"uniform.", "variable."}) {
            for (Map.Entry<String, String> e : props.withPrefix(prefix).entrySet()) {
                int dot = e.getKey().indexOf('.');
                if (dot <= 0) continue;
                plan.customUniforms.add(new PassPlan.CustomUniform(e.getKey().substring(dot + 1), e.getKey().substring(0, dot),
                    e.getValue().trim(), prefix.equals("variable.")));
            }
        }
        Set<String> customNames = new TreeSet<>();
        for (PassPlan.CustomUniform c : plan.customUniforms) if (!c.variable) customNames.add(c.name);

        // ---- each pass ----
        TreeMap<Integer, PassPlan.Buffer> buffers = new TreeMap<>();
        for (Map.Entry<String, String> e : plan.constants.entrySet()) {
            Matcher m = BUFFER_CONST.matcher(e.getKey());
            if (m.matches()) buffer(buffers, Integer.parseInt(m.group(1)));
        }
        for (int i = 0; i < programs.size(); i++) {
            ShaderPack.Program p = programs.get(i);
            PassPlan.Pass pass = plan.passes.get(i);
            describe(plan, props, pass, p, translate, customNames, buffers);
        }
        for (Map.Entry<String, String> e : props.withPrefix("size.buffer.").entrySet()) {
            int idx = UniformCatalog.colorBuffer(e.getKey());
            if (idx >= 0) buffer(buffers, idx);
        }

        // ---- the buffers ----
        for (PassPlan.Buffer b : buffers.values()) {
            String requested = plan.constants.get(b.name() + "Format");
            b.requestedFormat = requested == null ? BufferFormat.DEFAULT : requested;
            BufferFormat.Choice choice = BufferFormat.choose(b.requestedFormat, caps);
            b.format = choice.format;
            b.chain = choice.chain;
            b.lossy = choice.lossy;
            if (choice.problem != null) plan.problems.add(b.name() + ": " + choice.problem);
            if (!b.format.equals(b.requestedFormat)) {
                plan.notes.add(b.name() + ": " + b.requestedFormat + " is not renderable here, using " + b.format
                    + (b.lossy.isEmpty() ? "" : " (" + b.lossy + ")"));
            }
            String clear = plan.constants.get(b.name() + "Clear");
            b.clear = clear == null || !clear.equals("false");
            String mip = plan.constants.get(b.name() + "MipmapEnabled");
            b.mipmap = mip != null && mip.equals("true");
            String cc = plan.constants.get(b.name() + "ClearColor");
            if (cc != null) {
                b.clearColor = parseVec4(cc);
                if (b.clearColor == null) plan.problems.add(b.name() + "ClearColor: cannot read \"" + cc + "\"");
            }
            size(plan, props, b);
            plan.buffers.add(b);
        }
        // mipmaps, now that the buffers are known
        // outputs that go to a half-float buffer in place of a normalised one are clamped like the original storage would
        for (PassPlan.Pass pass : plan.passes) {
            if (pass.fragment == null) continue;
            Map<Integer, Integer> clamped = new TreeMap<>();
            for (int i = 0; i < pass.drawBuffers.size(); i++) {
                if (!pass.outputs.contains(i)) continue;
                PassPlan.Buffer b = plan.buffer(pass.drawBuffers.get(i));
                BufferFormat.Info want = b == null ? null : BufferFormat.find(b.requestedFormat);
                BufferFormat.Info got = b == null ? null : BufferFormat.find(b.format);
                if (want == null || got == null || got.kind != BufferFormat.Kind.FLOAT) continue;
                if (want.kind == BufferFormat.Kind.SNORM) clamped.put(i, -1);
                else if (want.kind == BufferFormat.Kind.UNORM) clamped.put(i, 0);
            }
            if (clamped.isEmpty()) continue;
            String text = OutputClamp.apply(pass.fragmentText, clamped);
            if (text == null) {
                plan.problems.add(pass.id + ": cannot add the clamp for normalised buffers (no single main in the fragment program)");
                continue;
            }
            pass.clamped = clamped;
            pass.fragmentText = text;
        }
        for (PassPlan.Pass pass : plan.passes) {
            List<Integer> need = new ArrayList<>();
            for (int r : pass.reads) {
                PassPlan.Buffer b = plan.buffer(r);
                if (b != null && b.mipmap) need.add(r);
            }
            pass.mipmapBefore = need;
        }
        for (PassPlan.Pass pass : plan.passes) {
            for (int w : pass.drawBuffers) {
                PassPlan.Buffer b = plan.buffer(w);
                if (b != null) b.used = true;
            }
            for (int r : pass.reads) {
                PassPlan.Buffer b = plan.buffer(r);
                if (b != null) b.used = true;
            }
        }
        if (plan.maxDrawBuffers() > caps.maxDrawBuffers) {
            plan.problems.add("a pass writes " + plan.maxDrawBuffers() + " buffers at once, this context allows " + caps.maxDrawBuffers
                + "; those passes would have to be split in two");
        }
        return plan;
    }

    // ---- pieces ----

    private static void addNumbered(List<String[]> order, Set<String> present, String base, PassPlan.Kind kind) {
        if (present.contains(base)) order.add(new String[] {base, kind.name()});
        for (int i = 1; i <= 99; i++) if (present.contains(base + i)) order.add(new String[] {base + i, kind.name()});
    }

    private static boolean isIn(String[] list, String name) {
        for (String s : list) if (s.equals(name)) return true;
        return false;
    }

    private static PassPlan.Buffer buffer(TreeMap<Integer, PassPlan.Buffer> buffers, int index) {
        PassPlan.Buffer b = buffers.get(index);
        if (b == null) {
            b = new PassPlan.Buffer(index);
            buffers.put(index, b);
        }
        return b;
    }

    private static PassPlan.Texture texture(ShaderPack pack, String stage, String sampler, List<String> words) {
        String path = words.get(0);
        boolean game = path.indexOf(':') > 0;
        return new PassPlan.Texture(stage, sampler, path, new ArrayList<>(words.subList(1, words.size())), game, game || pack.files.exists(path));
    }

    private static void describe(PassPlan plan, ShaderProperties props, PassPlan.Pass pass, ShaderPack.Program p, boolean translate,
                                 Set<String> customNames, TreeMap<Integer, PassPlan.Buffer> buffers) {
        ProgramInfo info = p.info;
        if (pass.kind == PassPlan.Kind.FINAL) {
            pass.drawBuffers = Collections.emptyList();
        } else if (pass.kind == PassPlan.Kind.SHADOW) {
            pass.drawBuffers = Collections.emptyList();
        } else if (info != null && info.drawBuffers != null) {
            pass.drawBuffers = info.drawBuffers;
        } else {
            pass.drawBuffers = Collections.singletonList(0);
            pass.drawBuffersDefaulted = true;
            plan.notes.add(pass.id + ": the pack does not say which buffers it writes, colortex0 is used");
        }
        for (int w : pass.drawBuffers) buffer(buffers, w);

        pass.scale = props.scale(pass.requested);
        pass.blend = props.blend(pass.requested, null);
        pass.alphaTest = props.alphaTest(pass.requested);
        Map<Integer, Boolean> flips = new TreeMap<>();
        for (Map.Entry<String, String> e : props.withPrefix("flip." + pass.requested + ".").entrySet()) {
            int idx = UniformCatalog.colorBuffer(e.getKey());
            Boolean v = props.flip(pass.requested, e.getKey());
            if (idx >= 0 && v != null) flips.put(idx, v);
            else plan.problems.add(pass.id + ": cannot read flip." + pass.requested + "." + e.getKey() + " = " + e.getValue());
        }
        pass.flips = flips;
        Map<Integer, ShaderProperties.Blend> bufferBlends = new TreeMap<>();
        for (Map.Entry<String, String> e : props.withPrefix("blend." + pass.requested + ".").entrySet()) {
            int idx = UniformCatalog.colorBuffer(e.getKey());
            ShaderProperties.Blend b = props.blend(pass.requested, e.getKey());
            if (idx >= 0 && b != null) bufferBlends.put(idx, b);
        }
        pass.bufferBlends = bufferBlends;

        List<PassPlan.Texture> mine = new ArrayList<>();
        for (PassPlan.Texture t : plan.textures) if (appliesTo(t.stage, pass.kind)) mine.add(t);
        pass.textures = mine;

        if (!translate) return;
        GlslTranslator.Result v = GlslTranslator.translate(GlslTranslator.Stage.VERTEX, p.vertex, GlslTranslator.sourceMacros(), plan.caps.maxDrawBuffers);
        GlslTranslator.Result f = GlslTranslator.translate(GlslTranslator.Stage.FRAGMENT, p.fragment, GlslTranslator.sourceMacros(), plan.caps.maxDrawBuffers);
        pass.vertex = v;
        pass.fragment = f;
        pass.fragmentText = f.text;
        // a geometry program that writes its first output gets the alpha test the fixed-function pipeline did
        if (pass.kind == PassPlan.Kind.GBUFFER && f.outputs.contains(0)) {
            String withAlpha = AlphaTestInject.apply(f.text);
            if (withAlpha == null) plan.problems.add(pass.id + ": cannot add the alpha test (no single main in the fragment program)");
            else {
                pass.fragmentText = withAlpha;
                pass.alphaTestInjected = true;
            }
        }
        for (String s : v.problems) plan.problems.add(pass.id + " vertex: " + s);
        for (String s : f.problems) plan.problems.add(pass.id + " fragment: " + s);
        pass.outputs = f.outputs;

        Set<Integer> reads = new LinkedHashSet<>();
        Set<String> other = new LinkedHashSet<>();
        Map<String, String> uniforms = new LinkedHashMap<>();
        Set<String> defaulted = new LinkedHashSet<>();
        defaulted.addAll(v.uniformDefaults.keySet());
        defaulted.addAll(f.uniformDefaults.keySet());
        for (GlslTranslator.Result r : new GlslTranslator.Result[] {v, f}) {
            for (Map.Entry<String, String> u : r.uniforms.entrySet()) {
                if (u.getValue().contains("sampler")) {
                    if (count(r.text, u.getKey()) < 2) continue; // declared and never used
                    int b = UniformCatalog.colorBuffer(u.getKey());
                    if (b >= 0 && !boundBy(pass, u.getKey())) {
                        reads.add(b);
                        buffer(buffers, b);
                    } else {
                        other.add(u.getKey());
                    }
                } else {
                    uniforms.put(u.getKey(), u.getValue());
                }
            }
        }
        pass.reads = new ArrayList<>(reads);
        pass.otherSamplers = new ArrayList<>(other);
        pass.uniforms = uniforms;
        List<String> unsupplied = new ArrayList<>();
        for (String name : uniforms.keySet()) {
            if (UniformCatalog.type(name) == null && !customNames.contains(name) && !defaulted.contains(name)) {
                unsupplied.add(name);
                plan.unsuppliedUniforms.add(name);
            }
        }
        pass.unsupplied = unsupplied;
        for (String name : other) {
            if (UniformCatalog.sampler(name) == null && !boundBy(pass, name)) {
                plan.problems.add(pass.id + ": sampler " + name + " is neither a buffer, a game texture nor bound by the pack");
            }
        }

        if (pass.kind != PassPlan.Kind.FINAL && pass.kind != PassPlan.Kind.SHADOW && !f.outputs.isEmpty()) {
            int top = Collections.max(f.outputs);
            if (top >= pass.drawBuffers.size()) {
                plan.problems.add(pass.id + ": writes output " + top + " but its draw buffers are " + pass.drawBuffers);
            }
        }
    }

    private static boolean boundBy(PassPlan.Pass pass, String sampler) {
        for (PassPlan.Texture t : pass.textures) if (t.sampler.equals(sampler)) return true;
        return false;
    }

    /** Which passes a texture line applies to: its stage, or all when it names none. */
    static boolean appliesTo(String stage, PassPlan.Kind kind) {
        if (stage == null) return true;
        switch (stage) {
            case "gbuffers": return kind == PassPlan.Kind.GBUFFER;
            case "shadow": return kind == PassPlan.Kind.SHADOW;
            case "prepare": case "begin": return kind == PassPlan.Kind.PREPARE;
            case "deferred": return kind == PassPlan.Kind.DEFERRED;
            case "composite": return kind == PassPlan.Kind.COMPOSITE || kind == PassPlan.Kind.FINAL;
            case "final": return kind == PassPlan.Kind.FINAL;
            default: return false;
        }
    }

    /** How often a name occurs as a whole word. */
    static int count(String text, String name) {
        int n = 0;
        int from = 0;
        while (true) {
            int i = text.indexOf(name, from);
            if (i < 0) return n;
            boolean before = i == 0 || !isWord(text.charAt(i - 1));
            int end = i + name.length();
            boolean after = end >= text.length() || !isWord(text.charAt(end));
            if (before && after) n++;
            from = end;
        }
    }

    private static boolean isWord(char c) {
        return c == '_' || (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static float[] parseVec4(String text) {
        Matcher m = VEC4.matcher(text);
        if (!m.find()) return null;
        String[] parts = m.group(1).split(",");
        if (parts.length != 4) return null;
        float[] out = new float[4];
        for (int i = 0; i < 4; i++) {
            String s = parts[i].trim();
            if (!NUMBER.matcher(s).matches()) return null;
            try {
                out[i] = Float.parseFloat(s.endsWith("f") || s.endsWith("F") ? s.substring(0, s.length() - 1) : s);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return out;
    }

    /**
     * {@code size.buffer.colortexN = width height}: two numbers written with a decimal point are fractions of the screen (the
     * convention newer Iris versions use, which Complementary's reflection buffers rely on); whole numbers are pixels.
     */
    private static void size(PassPlan plan, ShaderProperties props, PassPlan.Buffer b) {
        List<String> w = props.bufferSize(b.name());
        if (w == null) return;
        if (w.size() != 2 || !NUMBER.matcher(w.get(0)).matches() || !NUMBER.matcher(w.get(1)).matches()) {
            plan.problems.add("size.buffer." + b.name() + ": expected two numbers, got " + w);
            return;
        }
        try {
            if (w.get(0).contains(".") || w.get(1).contains(".")) {
                b.relativeWidth = Float.parseFloat(w.get(0));
                b.relativeHeight = Float.parseFloat(w.get(1));
            } else {
                b.fixedWidth = Integer.parseInt(w.get(0));
                b.fixedHeight = Integer.parseInt(w.get(1));
            }
        } catch (NumberFormatException e) {
            plan.problems.add("size.buffer." + b.name() + ": cannot read " + w);
        }
    }
}

package com.melonman106.vbvclient.shaderpack;

import com.melonman106.vbvclient.shaderpack.plan.Caps;
import com.melonman106.vbvclient.shaderpack.plan.PassPlan;
import com.melonman106.vbvclient.shaderpack.plan.PassPlanner;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Test tool: writes the pass plan of one dimension of a shader pack, with every translated program and the pack's textures,
 * as one JSON file for the stand-alone runner ({@code shaderpack_runner}). Nothing is kept anywhere else.
 *
 * <pre>java ShaderPackBundle pack.zip bundle.json [--dim world0] [--set OPTION=VALUE]... [--profile NAME] [--caps core]</pre>
 *
 * The plan is made for a browser with the usual extensions; the runner looks at the formats' {@code chain} and picks its own.
 */
public final class ShaderPackBundle {
    private ShaderPackBundle() {}

    /** Block names the runner's scene uses, and the ids the pack gives them. */
    private static final String[] BLOCKS = {"stone", "grass_block", "dirt", "sand", "oak_log", "oak_leaves", "oak_planks", "glowstone", "iron_block",
        "gold_block", "water", "glass", "torch", "lava", "netherrack", "sea_lantern"};

    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            System.err.println("usage: ShaderPackBundle pack.zip bundle.json [--dim world0] [--set OPTION=VALUE]... [--profile NAME] [--caps core]");
            System.exit(2);
        }
        String dim = "world0";
        String profile = null;
        Caps caps = Caps.typicalBrowser();
        List<String> sets = new ArrayList<>();
        for (int i = 2; i < args.length; i++) {
            switch (args[i]) {
                case "--dim": dim = args[++i]; break;
                case "--set": sets.add(args[++i]); break;
                case "--profile": profile = args[++i]; break;
                case "--caps": caps = args[++i].equals("core") ? Caps.core() : Caps.typicalBrowser(); break;
                default: throw new IllegalArgumentException("unknown argument " + args[i]);
            }
        }
        ShaderPack pack = ShaderPack.loadZip(Files.readAllBytes(Paths.get(args[0])));
        if (profile != null) pack.options.applyProfile(profile, pack.properties().profiles());
        for (String s : sets) {
            int eq = s.indexOf('=');
            if (eq < 0 || !pack.options.set(s.substring(0, eq), s.substring(eq + 1))) throw new IllegalArgumentException("cannot set " + s);
        }
        PassPlan plan = PassPlanner.plan(pack, dim, caps);
        Files.write(Paths.get(args[1]), json(pack, plan).getBytes(StandardCharsets.UTF_8));
        System.out.println("bundle: " + plan.passes.size() + " passes, " + plan.buffers.size() + " buffers, " + plan.problems.size() + " problems");
        for (String p : plan.problems) System.out.println("  problem: " + p);
    }

    static String json(ShaderPack pack, PassPlan plan) {
        StringBuilder j = new StringBuilder(1 << 20);
        j.append("{\"format\":1,\"dimension\":").append(ShaderPackDump.str(plan.dimension));
        j.append(",\"buffers\":[");
        boolean first = true;
        for (PassPlan.Buffer b : plan.buffers) {
            if (!first) j.append(',');
            first = false;
            j.append("{\"index\":").append(b.index).append(",\"requested\":").append(ShaderPackDump.str(b.requestedFormat))
                .append(",\"format\":").append(ShaderPackDump.str(b.format)).append(",\"chain\":").append(ShaderPackDump.strings(b.chain))
                .append(",\"lossy\":").append(ShaderPackDump.str(b.lossy)).append(",\"clear\":").append(b.clear)
                .append(",\"clearColor\":").append(b.clearColor == null ? "null" : floats(b.clearColor))
                .append(",\"mipmap\":").append(b.mipmap).append(",\"relW\":").append(b.relativeWidth).append(",\"relH\":").append(b.relativeHeight)
                .append(",\"fixedW\":").append(b.fixedWidth).append(",\"fixedH\":").append(b.fixedHeight).append(",\"used\":").append(b.used).append('}');
        }
        j.append("],\"passes\":[");
        first = true;
        for (PassPlan.Pass p : plan.passes) {
            if (!first) j.append(',');
            first = false;
            ShaderPack.Program prog = pack.program(plan.dimension, p.requested);
            Map<String, String> defaults = new LinkedHashMap<>(p.vertex.uniformDefaults);
            defaults.putAll(p.fragment.uniformDefaults);
            Set<String> builtins = new LinkedHashSet<>(p.vertex.builtins);
            builtins.addAll(p.fragment.builtins);
            j.append("{\"id\":").append(ShaderPackDump.str(p.id)).append(",\"kind\":").append(ShaderPackDump.str(p.kind.name()))
                .append(",\"requested\":").append(ShaderPackDump.str(p.requested)).append(",\"program\":").append(ShaderPackDump.str(p.program))
                .append(",\"drawBuffers\":").append(ShaderPackDump.ints(p.drawBuffers))
                .append(",\"outputs\":").append(ShaderPackDump.ints(p.outputs))
                .append(",\"reads\":").append(ShaderPackDump.ints(p.reads))
                .append(",\"otherSamplers\":").append(ShaderPackDump.strings(p.otherSamplers))
                .append(",\"mipmapBefore\":").append(ShaderPackDump.ints(p.mipmapBefore))
                .append(",\"scale\":").append(p.scale == null ? "null" : "{\"factor\":" + p.scale.factor() + ",\"x\":" + p.scale.offsetX() + ",\"y\":" + p.scale.offsetY() + "}")
                .append(",\"flips\":").append(flips(p.flips))
                .append(",\"blend\":").append(blend(p.blend))
                .append(",\"bufferBlends\":").append(bufferBlends(p.bufferBlends))
                .append(",\"alphaTest\":").append(p.alphaTest == null ? "null" : "{\"off\":" + p.alphaTest.off() + ",\"function\":" + ShaderPackDump.str(p.alphaTest.function()) + ",\"ref\":" + p.alphaTest.reference() + "}")
                .append(",\"textures\":").append(textures(p.textures))
                .append(",\"uniforms\":").append(ShaderPackDump.map(p.uniforms))
                .append(",\"unsupplied\":").append(ShaderPackDump.strings(p.unsupplied))
                .append(",\"defaults\":").append(ShaderPackDump.map(defaults))
                .append(",\"builtins\":").append(ShaderPackDump.strings(builtins))
                .append(",\"vertex\":").append(stage(p.vertex, prog.vertex, p.vertex.text))
                .append(",\"clamped\":").append(flips(p.clamped))
                .append(",\"fragment\":").append(stage(p.fragment, prog.fragment, p.fragmentText)).append('}');
        }
        j.append("],\"textures\":{");
        Set<String> paths = new LinkedHashSet<>();
        for (PassPlan.Texture t : plan.textures) if (!t.game && t.exists) paths.add(t.path);
        first = true;
        for (String path : paths) {
            if (!first) j.append(',');
            first = false;
            j.append(ShaderPackDump.str(path)).append(':').append(ShaderPackDump.str(Base64.getEncoder().encodeToString(pack.files.read(path))));
        }
        j.append("},\"textureBindings\":").append(textures(plan.textures));
        j.append(",\"customUniforms\":[");
        first = true;
        for (PassPlan.CustomUniform c : plan.customUniforms) {
            if (!first) j.append(',');
            first = false;
            j.append("{\"name\":").append(ShaderPackDump.str(c.name)).append(",\"type\":").append(ShaderPackDump.str(c.type))
                .append(",\"expression\":").append(ShaderPackDump.str(c.expression)).append(",\"variable\":").append(c.variable).append('}');
        }
        j.append("],\"settings\":").append(ShaderPackDump.map(plan.settings));
        j.append(",\"constants\":").append(ShaderPackDump.map(plan.constants));
        j.append(",\"blockIds\":{");
        first = true;
        for (String name : BLOCKS) {
            List<Integer> ids = pack.blocks().idsOf("minecraft", name);
            if (ids == null || ids.isEmpty()) continue;
            if (!first) j.append(',');
            first = false;
            j.append(ShaderPackDump.str(name)).append(':').append(ids.get(0));
        }
        j.append("},\"problems\":").append(ShaderPackDump.strings(plan.problems));
        j.append(",\"notes\":").append(ShaderPackDump.strings(plan.notes));
        j.append(",\"unsuppliedUniforms\":").append(ShaderPackDump.strings(plan.unsuppliedUniforms)).append("}\n");
        return j.toString();
    }

    private static String stage(GlslTranslator.Result r, ShaderIncludes.Expanded src, String text) {
        return "{\"text\":" + ShaderPackDump.str(text) + ",\"files\":" + ShaderPackDump.strings(src.files) + ",\"runs\":" + ShaderPackDump.runs(src)
            + ",\"problems\":" + ShaderPackDump.strings(r.problems) + ",\"failed\":" + r.failed + "}";
    }

    private static String floats(float[] v) {
        StringBuilder s = new StringBuilder("[");
        for (int i = 0; i < v.length; i++) s.append(i == 0 ? "" : ",").append(v[i]);
        return s.append(']').toString();
    }

    private static String flips(Map<Integer, ?> flips) {
        StringBuilder s = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<Integer, ?> e : flips.entrySet()) {
            if (!first) s.append(',');
            first = false;
            s.append('"').append(e.getKey()).append("\":").append(e.getValue());
        }
        return s.append('}').toString();
    }

    private static String blend(ShaderProperties.Blend b) {
        if (b == null) return "null";
        return "{\"off\":" + b.off() + ",\"factors\":" + ShaderPackDump.strings(b.factors()) + "}";
    }

    private static String bufferBlends(Map<Integer, ShaderProperties.Blend> m) {
        StringBuilder s = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<Integer, ShaderProperties.Blend> e : m.entrySet()) {
            if (!first) s.append(',');
            first = false;
            s.append('"').append(e.getKey()).append("\":").append(blend(e.getValue()));
        }
        return s.append('}').toString();
    }

    private static String textures(List<PassPlan.Texture> list) {
        StringBuilder s = new StringBuilder("[");
        boolean first = true;
        for (PassPlan.Texture t : list) {
            if (!first) s.append(',');
            first = false;
            s.append("{\"stage\":").append(t.stage == null ? "null" : ShaderPackDump.str(t.stage)).append(",\"sampler\":").append(ShaderPackDump.str(t.sampler))
                .append(",\"path\":").append(ShaderPackDump.str(t.path)).append(",\"game\":").append(t.game).append(",\"exists\":").append(t.exists)
                .append(",\"args\":").append(ShaderPackDump.strings(t.args)).append('}');
        }
        return s.append(']').toString();
    }
}

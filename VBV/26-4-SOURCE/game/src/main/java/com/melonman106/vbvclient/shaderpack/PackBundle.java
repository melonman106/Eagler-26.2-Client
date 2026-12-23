package com.melonman106.vbvclient.shaderpack;

import com.melonman106.vbvclient.shaderpack.plan.PassPlan;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Writes the pass plan of one dimension of a shader pack, with every translated program and the pack's textures, as one JSON
 * document: what the in-page runtime ({@code assets/vbvclient/shaderpack/runtime.js}) is created from, in the game and in the
 * stand-alone test runner alike. Pure Java: no library, nothing from the game.
 *
 * <p>The plan is made for a browser with the usual extensions; the runtime looks at each buffer's {@code chain} of formats and
 * picks the first its context can render to. {@code blockNames} are the block names (without {@code minecraft:}) whose ids in the
 * pack's {@code block.properties} are listed as {@code blockIds}.
 */
public final class PackBundle {
    private PackBundle() {}

    public static String json(ShaderPack pack, PassPlan plan, Collection<String> blockNames) {
        StringBuilder j = new StringBuilder(1 << 20);
        j.append("{\"format\":1,\"dimension\":").append(Json.str(plan.dimension));
        j.append(",\"buffers\":[");
        boolean first = true;
        for (PassPlan.Buffer b : plan.buffers) {
            if (!first) j.append(',');
            first = false;
            j.append("{\"index\":").append(b.index).append(",\"requested\":").append(Json.str(b.requestedFormat))
                .append(",\"format\":").append(Json.str(b.format)).append(",\"chain\":").append(Json.strings(b.chain))
                .append(",\"lossy\":").append(Json.str(b.lossy)).append(",\"clear\":").append(b.clear)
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
            j.append("{\"id\":").append(Json.str(p.id)).append(",\"kind\":").append(Json.str(p.kind.name()))
                .append(",\"requested\":").append(Json.str(p.requested)).append(",\"program\":").append(Json.str(p.program))
                .append(",\"drawBuffers\":").append(Json.ints(p.drawBuffers))
                .append(",\"outputs\":").append(Json.ints(p.outputs))
                .append(",\"reads\":").append(Json.ints(p.reads))
                .append(",\"otherSamplers\":").append(Json.strings(p.otherSamplers))
                .append(",\"mipmapBefore\":").append(Json.ints(p.mipmapBefore))
                .append(",\"scale\":").append(p.scale == null ? "null" : "{\"factor\":" + p.scale.factor() + ",\"x\":" + p.scale.offsetX() + ",\"y\":" + p.scale.offsetY() + "}")
                .append(",\"flips\":").append(flips(p.flips))
                .append(",\"blend\":").append(blend(p.blend))
                .append(",\"bufferBlends\":").append(bufferBlends(p.bufferBlends))
                .append(",\"alphaTest\":").append(p.alphaTest == null ? "null" : "{\"off\":" + p.alphaTest.off() + ",\"function\":" + Json.str(p.alphaTest.function()) + ",\"ref\":" + p.alphaTest.reference() + "}")
                .append(",\"textures\":").append(textures(p.textures))
                .append(",\"uniforms\":").append(Json.map(p.uniforms))
                .append(",\"unsupplied\":").append(Json.strings(p.unsupplied))
                .append(",\"defaults\":").append(Json.map(defaults))
                .append(",\"builtins\":").append(Json.strings(builtins))
                .append(",\"vertex\":").append(stage(p.vertex, prog.vertex, p.vertex.text))
                .append(",\"clamped\":").append(flips(p.clamped))
                .append(",\"alphaTestInjected\":").append(p.alphaTestInjected)
                .append(",\"fragment\":").append(stage(p.fragment, prog.fragment, p.fragmentText)).append('}');
        }
        j.append("],\"textures\":{");
        Set<String> paths = new LinkedHashSet<>();
        for (PassPlan.Texture t : plan.textures) if (!t.game && t.exists) paths.add(t.path);
        first = true;
        for (String path : paths) {
            if (!first) j.append(',');
            first = false;
            j.append(Json.str(path)).append(':').append(Json.str(Base64.getEncoder().encodeToString(pack.files.read(path))));
        }
        j.append("},\"textureBindings\":").append(textures(plan.textures));
        j.append(",\"customUniforms\":[");
        first = true;
        for (PassPlan.CustomUniform c : plan.customUniforms) {
            if (!first) j.append(',');
            first = false;
            j.append("{\"name\":").append(Json.str(c.name)).append(",\"type\":").append(Json.str(c.type))
                .append(",\"expression\":").append(Json.str(c.expression)).append(",\"variable\":").append(c.variable).append('}');
        }
        j.append("],\"settings\":").append(Json.map(plan.settings));
        j.append(",\"constants\":").append(Json.map(plan.constants));
        j.append(",\"blockIds\":{");
        first = true;
        for (String name : blockNames) {
            List<Integer> ids = pack.blocks().idsOf("minecraft", name);
            if (ids == null || ids.isEmpty()) continue;
            if (!first) j.append(',');
            first = false;
            j.append(Json.str(name)).append(':').append(ids.get(0));
        }
        j.append("},\"problems\":").append(Json.strings(plan.problems));
        j.append(",\"notes\":").append(Json.strings(plan.notes));
        j.append(",\"unsuppliedUniforms\":").append(Json.strings(plan.unsuppliedUniforms)).append("}\n");
        return j.toString();
    }

    private static String stage(GlslTranslator.Result r, ShaderIncludes.Expanded src, String text) {
        return "{\"text\":" + Json.str(text) + ",\"files\":" + Json.strings(src.files) + ",\"runs\":" + Json.runs(src)
            + ",\"problems\":" + Json.strings(r.problems) + ",\"failed\":" + r.failed + "}";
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
        return "{\"off\":" + b.off() + ",\"factors\":" + Json.strings(b.factors()) + "}";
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
            s.append("{\"stage\":").append(t.stage == null ? "null" : Json.str(t.stage)).append(",\"sampler\":").append(Json.str(t.sampler))
                .append(",\"path\":").append(Json.str(t.path)).append(",\"game\":").append(t.game).append(",\"exists\":").append(t.exists)
                .append(",\"args\":").append(Json.strings(t.args)).append('}');
        }
        return s.append(']').toString();
    }
}

package com.melonman106.vbvclient.shaderpack;

import com.melonman106.vbvclient.shaderpack.plan.Caps;
import com.melonman106.vbvclient.shaderpack.plan.PassPlan;
import com.melonman106.vbvclient.shaderpack.plan.PassPlanner;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Plain-JVM checks for the JSON the runtime is made from: that it is valid JSON, that strings with quotes, backslashes, line
 * breaks and control characters survive a round trip, and that the document says what the plan says (passes, the alpha test
 * wrapper only in the terrain and water programs, the pack's textures, the block ids asked for).
 */
public final class PackBundleTests {
    private static int checks;
    private static int failures;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }

    public static void main(String[] args) throws Exception {
        strings();
        bundle();
        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    private static void strings() {
        String[] samples = {"", "plain", "quo\"te", "back\\slash", "line\nbreak\r\n", "tab\there", "bell\u0007 and \u001f", "café 中文 😀", "</script>"};
        for (String s : samples) {
            Object back = MiniJson.parse(Json.str(s));
            check(s.equals(back), "string round trip: " + Json.str(s));
        }
        check(Arrays.asList("a", "b\"").equals(MiniJson.parse(Json.strings(Arrays.asList("a", "b\"")))), "string list");
        check(Arrays.asList(1.0, 2.0, 3.0).equals(MiniJson.parse(Json.ints(Arrays.asList(1, 2, 3)))), "int list");
        Map<String, String> m = new LinkedHashMap<>();
        m.put("k\"1", "v\n1");
        m.put("k2", "v2");
        check(m.equals(MiniJson.parse(Json.map(m))), "string map");
    }

    private static final String VSH = "#version 130\nvarying vec2 uv;\nvoid main() { gl_Position = ftransform(); uv = gl_MultiTexCoord0.xy; }\n";

    private static void program(PackSource.Memory m, String name, String fragment) {
        m.put("world0/" + name + ".vsh", VSH);
        m.put("world0/" + name + ".fsh", fragment);
    }

    @SuppressWarnings("unchecked")
    private static void bundle() {
        PackSource.Memory m = new PackSource.Memory();
        m.put("shaders.properties", "texture.noise = tex/n.png\nuniform.float.pulse = sin(frameTimeCounter)\n");
        m.put("block.properties", "block.10 = stone\nblock.11 = water oak_log\n");
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3, (byte) 0xff, 0};
        m.put("tex/n.png", png);
        String hdr = "#version 130\nvarying vec2 uv;\n";
        program(m, "gbuffers_terrain", hdr + "uniform sampler2D tex;\nvoid main() { gl_FragData[0] = texture2D(tex, uv); }\n");
        program(m, "gbuffers_water", hdr + "uniform sampler2D tex;\nvoid main() { gl_FragData[0] = texture2D(tex, uv); }\n");
        program(m, "composite", hdr + "uniform sampler2D colortex0;\nvoid main() { gl_FragData[0] = texture2D(colortex0, uv); }\n");
        program(m, "final", hdr + "uniform sampler2D colortex0;\nuniform sampler2D noisetex;\nvoid main() { gl_FragData[0] = texture2D(colortex0, uv) * texture2D(noisetex, uv); }\n");
        ShaderPack pack = ShaderPack.load(m);
        PassPlan plan = PassPlanner.plan(pack, "world0", Caps.typicalBrowser());
        check(plan.problems.isEmpty(), "the plan has no problems: " + plan.problems);

        String text = PackBundle.json(pack, plan, Arrays.asList("stone", "water", "oak_log", "no_such_block"));
        Object parsed = MiniJson.parse(text);
        check(parsed instanceof Map, "the bundle is a JSON object");
        Map<String, Object> root = (Map<String, Object>) parsed;
        check(Double.valueOf(1).equals(root.get("format")), "format 1");
        check("world0".equals(root.get("dimension")), "dimension");
        for (String key : new String[] {"buffers", "passes", "textures", "customUniforms", "constants", "blockIds", "problems"}) check(root.containsKey(key), "has " + key);

        List<Object> passes = (List<Object>) root.get("passes");
        check(passes.size() == plan.passes.size(), "one entry per pass in the plan");
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Object o : passes) {
            Map<String, Object> p = (Map<String, Object>) o;
            byId.put((String) p.get("id"), p);
        }
        List<String> expectIds = new ArrayList<>();
        for (PassPlan.Pass p : plan.passes) expectIds.add(p.id);
        check(expectIds.equals(new ArrayList<>(byId.keySet())), "pass ids in plan order: " + byId.keySet());
        for (String id : new String[] {"world0/gbuffers_terrain", "world0/gbuffers_water"}) {
            Map<String, Object> p = byId.get(id);
            check(p != null && Boolean.TRUE.equals(p.get("alphaTestInjected")), id + " has the alpha test wrapper");
            String frag = p == null ? "" : (String) ((Map<String, Object>) p.get("fragment")).get("text");
            check(frag.contains("vbv_alpha_main") && frag.contains("uniform float vbv_alphaRef;"), id + " fragment text carries it");
        }
        for (String id : new String[] {"world0/composite", "world0/final"}) {
            Map<String, Object> p = byId.get(id);
            check(p != null && Boolean.FALSE.equals(p.get("alphaTestInjected")), id + " has no alpha test wrapper");
            String frag = p == null ? "" : (String) ((Map<String, Object>) p.get("fragment")).get("text");
            check(!frag.contains("vbv_alphaRef"), id + " fragment text does not mention it");
        }

        Map<String, Object> textures = (Map<String, Object>) root.get("textures");
        check(textures.size() == 1 && textures.containsKey("tex/n.png"), "the pack's texture is carried: " + textures.keySet());
        check(Base64.getEncoder().encodeToString(png).equals(textures.get("tex/n.png")), "its bytes survive as base64");

        Map<String, Object> ids = (Map<String, Object>) root.get("blockIds");
        check(Double.valueOf(10).equals(ids.get("stone")) && Double.valueOf(11).equals(ids.get("water")) && Double.valueOf(11).equals(ids.get("oak_log")), "block ids: " + ids);
        check(!ids.containsKey("no_such_block"), "a block the pack does not list is left out");
        Map<String, Object> noBlocks = (Map<String, Object>) ((Map<String, Object>) MiniJson.parse(PackBundle.json(pack, plan, new ArrayList<String>()))).get("blockIds");
        check(noBlocks.isEmpty(), "no block names asked for, none listed");

        List<Object> custom = (List<Object>) root.get("customUniforms");
        check(custom.size() == 1 && "pulse".equals(((Map<String, Object>) custom.get(0)).get("name")), "custom uniform carried");
    }

    /** A small JSON reader for the checks: objects as maps, arrays as lists, numbers as doubles. Throws on anything malformed. */
    static final class MiniJson {
        private final String s;
        private int i;

        private MiniJson(String s) { this.s = s; }

        static Object parse(String text) {
            MiniJson p = new MiniJson(text);
            p.ws();
            Object v = p.value();
            p.ws();
            if (p.i != text.length()) throw new IllegalArgumentException("trailing text at " + p.i);
            return v;
        }

        private void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }

        private char next() {
            if (i >= s.length()) throw new IllegalArgumentException("unexpected end");
            return s.charAt(i++);
        }

        private void expect(char c) {
            char got = next();
            if (got != c) throw new IllegalArgumentException("expected " + c + " but got " + got + " at " + (i - 1));
        }

        private Object value() {
            ws();
            char c = s.charAt(i);
            if (c == '{') {
                i++;
                Map<String, Object> m = new LinkedHashMap<>();
                ws();
                if (s.charAt(i) == '}') { i++; return m; }
                for (;;) {
                    ws();
                    String k = string();
                    ws();
                    expect(':');
                    m.put(k, value());
                    ws();
                    char d = next();
                    if (d == '}') return m;
                    if (d != ',') throw new IllegalArgumentException("expected , or } at " + (i - 1));
                }
            }
            if (c == '[') {
                i++;
                List<Object> l = new ArrayList<>();
                ws();
                if (s.charAt(i) == ']') { i++; return l; }
                for (;;) {
                    l.add(value());
                    ws();
                    char d = next();
                    if (d == ']') return l;
                    if (d != ',') throw new IllegalArgumentException("expected , or ] at " + (i - 1));
                }
            }
            if (c == '"') return string();
            if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            if (s.startsWith("null", i)) { i += 4; return null; }
            int st = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            if (st == i) throw new IllegalArgumentException("unexpected " + c + " at " + i);
            return Double.valueOf(s.substring(st, i));
        }

        private String string() {
            expect('"');
            StringBuilder b = new StringBuilder();
            for (;;) {
                char c = next();
                if (c == '"') return b.toString();
                if (c < 0x20) throw new IllegalArgumentException("raw control character in a string at " + (i - 1));
                if (c != '\\') { b.append(c); continue; }
                char e = next();
                switch (e) {
                    case '"': b.append('"'); break;
                    case '\\': b.append('\\'); break;
                    case '/': b.append('/'); break;
                    case 'n': b.append('\n'); break;
                    case 'r': b.append('\r'); break;
                    case 't': b.append('\t'); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'u': b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; break;
                    default: throw new IllegalArgumentException("bad escape \\" + e);
                }
            }
        }
    }
}

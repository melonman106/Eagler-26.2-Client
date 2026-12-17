package com.melonman106.vbvclient.shaderpack.glsl;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The built-in functions and variables of GLSL ES 3.00 (and the {@code vbv_*} names the translator adds), with their types. */
public final class Builtins {
    private Builtins() {}

    /** One way to call a function. */
    public static final class Sig {
        public final Ty ret;
        public final Ty[] params;
        public final boolean[] out;

        Sig(Ty ret, Ty[] params, boolean[] out) {
            this.ret = ret;
            this.params = params;
            this.out = out;
        }
    }

    private static final Map<String, List<Sig>> FUNCTIONS = new HashMap<>();
    private static final Map<String, Ty> VARIABLES = new HashMap<>();

    public static List<Sig> sigs(String name) {
        return FUNCTIONS.get(name);
    }

    public static Ty variable(String name) {
        return VARIABLES.get(name);
    }

    /** True for functions whose result is a constant expression when their arguments are (everything but texture reads and derivatives). */
    public static boolean constFunction(String name) {
        return FUNCTIONS.containsKey(name) && !name.startsWith("texture") && !name.startsWith("texel") && !name.startsWith("dF")
            && !name.equals("fwidth") && !name.startsWith("vbv_");
    }

    // ---- expansion of the short forms ----

    private static void def(String names, String... specs) {
        for (String name : names.split(" ")) {
            for (String spec : specs) add(name, spec);
        }
    }

    private static void add(String name, String spec) {
        int open = spec.indexOf('(');
        String ret = spec.substring(0, open);
        String inner = spec.substring(open + 1, spec.length() - 1);
        String[] params = inner.isEmpty() ? new String[0] : inner.split(",");
        boolean vec = uses(ret, params, "V", "IV", "UV", "BV");
        int from = vec ? 2 : 1;
        boolean generic = vec || uses(ret, params, "G", "I", "U", "B");
        for (int k = from; k <= (generic ? 4 : from); k++) {
            Ty r = resolve(ret, k);
            Ty[] ps = new Ty[params.length];
            boolean[] out = new boolean[params.length];
            for (int i = 0; i < ps.length; i++) {
                String p = params[i];
                if (p.endsWith("&")) {
                    out[i] = true;
                    p = p.substring(0, p.length() - 1);
                }
                ps[i] = resolve(p, k);
            }
            List<Sig> list = FUNCTIONS.get(name);
            if (list == null) {
                list = new ArrayList<>();
                FUNCTIONS.put(name, list);
            }
            list.add(new Sig(r, ps, out));
        }
    }

    private static boolean uses(String ret, String[] params, String... symbols) {
        for (String s : symbols) {
            if (ret.equals(s)) return true;
            for (String p : params) if (p.equals(s) || p.equals(s + "&")) return true;
        }
        return false;
    }

    private static Ty resolve(String s, int k) {
        switch (s) {
            case "G": case "V": return Ty.vec('f', k);
            case "I": case "IV": return Ty.vec('i', k);
            case "U": case "UV": return Ty.vec('u', k);
            case "B": case "BV": return Ty.vec('b', k);
            case "f": return Ty.FLOAT;
            case "i": return Ty.INT;
            case "u": return Ty.UINT;
            case "b": return Ty.BOOL;
            default:
                Ty t = Ty.builtin(s);
                if (t == null) throw new IllegalStateException("bad type " + s);
                return t;
        }
    }

    private static void sampler(String s, String ret, String coord, String deriv, String icoord, String size, String offset) {
        String proj3 = coord.equals("vec2") ? "vec3" : "vec4";
        def("texture", ret + "(" + s + "," + coord + ")", ret + "(" + s + "," + coord + ",f)");
        def("textureLod", ret + "(" + s + "," + coord + ",f)");
        def("textureGrad", ret + "(" + s + "," + coord + "," + deriv + "," + deriv + ")");
        def("textureProj", ret + "(" + s + "," + proj3 + ")", ret + "(" + s + ",vec4)");
        def("textureProjLod", ret + "(" + s + "," + proj3 + ",f)", ret + "(" + s + ",vec4,f)");
        def("texelFetch", ret + "(" + s + "," + icoord + ",i)");
        def("textureSize", size + "(" + s + ",i)");
        if (offset != null) {
            def("textureOffset", ret + "(" + s + "," + coord + "," + offset + ")", ret + "(" + s + "," + coord + "," + offset + ",f)");
            def("textureLodOffset", ret + "(" + s + "," + coord + ",f," + offset + ")");
            def("texelFetchOffset", ret + "(" + s + "," + icoord + ",i," + offset + ")");
        }
    }

    static {
        def("radians degrees sin cos tan asin acos atan sinh cosh tanh asinh acosh atanh exp log exp2 log2 sqrt inversesqrt floor"
            + " trunc round roundEven ceil fract dFdx dFdy fwidth normalize", "G(G)");
        def("atan pow reflect", "G(G,G)");
        def("mod", "G(G,G)", "G(G,f)");
        def("min max", "G(G,G)", "G(G,f)", "I(I,I)", "I(I,i)", "U(U,U)", "U(U,u)");
        def("abs sign", "G(G)", "I(I)");
        def("clamp", "G(G,G,G)", "G(G,f,f)", "I(I,I,I)", "I(I,i,i)", "U(U,U,U)", "U(U,u,u)");
        def("mix", "G(G,G,G)", "G(G,G,f)");
        def("step", "G(G,G)", "G(f,G)");
        def("smoothstep", "G(G,G,G)", "G(f,f,G)");
        def("length", "f(G)");
        def("distance dot", "f(G,G)");
        def("cross", "vec3(vec3,vec3)");
        def("faceforward", "G(G,G,G)");
        def("refract", "G(G,G,f)");
        def("isnan isinf", "B(G)");
        def("floatBitsToInt", "I(G)");
        def("floatBitsToUint", "U(G)");
        def("intBitsToFloat", "G(I)");
        def("uintBitsToFloat", "G(U)");
        def("lessThan lessThanEqual greaterThan greaterThanEqual", "B(V,V)", "B(IV,IV)", "B(UV,UV)");
        def("equal notEqual", "B(V,V)", "B(IV,IV)", "B(UV,UV)", "B(BV,BV)");
        def("any all", "bool(BV)");
        def("not", "BV(BV)");
        for (String m : new String[] {"mat2", "mat3", "mat4"}) {
            def("matrixCompMult", m + "(" + m + "," + m + ")");
            def("transpose inverse", m + "(" + m + ")");
            def("determinant", "f(" + m + ")");
        }
        def("outerProduct", "mat2(vec2,vec2)", "mat3(vec3,vec3)", "mat4(vec4,vec4)");
        def("packHalf2x16 packUnorm2x16 packSnorm2x16", "uint(vec2)");
        def("unpackHalf2x16 unpackUnorm2x16 unpackSnorm2x16", "vec2(uint)");
        def("vbv_packUnorm4x8 vbv_packSnorm4x8", "uint(vec4)");
        def("vbv_unpackUnorm4x8 vbv_unpackSnorm4x8", "vec4(uint)");
        def("vbv_shadow2D", "vec4(sampler2DShadow,vec3)");
        def("vbv_modf", "G(G,G&)");
        def("vbv_ftransform", "vec4()");

        sampler("sampler2D", "vec4", "vec2", "vec2", "ivec2", "ivec2", "ivec2");
        sampler("isampler2D", "ivec4", "vec2", "vec2", "ivec2", "ivec2", "ivec2");
        sampler("usampler2D", "uvec4", "vec2", "vec2", "ivec2", "ivec2", "ivec2");
        sampler("sampler3D", "vec4", "vec3", "vec3", "ivec3", "ivec3", "ivec3");
        sampler("isampler3D", "ivec4", "vec3", "vec3", "ivec3", "ivec3", "ivec3");
        sampler("usampler3D", "uvec4", "vec3", "vec3", "ivec3", "ivec3", "ivec3");
        sampler("samplerCube", "vec4", "vec3", "vec3", "ivec3", "ivec2", null);
        sampler("sampler2DArray", "vec4", "vec3", "vec2", "ivec3", "ivec3", "ivec2");
        sampler("sampler2DShadow", "float", "vec3", "vec2", "ivec2", "ivec2", "ivec2");

        VARIABLES.put("gl_FragCoord", Ty.of("vec4"));
        VARIABLES.put("gl_Position", Ty.of("vec4"));
        VARIABLES.put("gl_PointSize", Ty.FLOAT);
        VARIABLES.put("gl_PointCoord", Ty.of("vec2"));
        VARIABLES.put("gl_FragDepth", Ty.FLOAT);
        VARIABLES.put("gl_FrontFacing", Ty.BOOL);
        VARIABLES.put("gl_VertexID", Ty.INT);
        VARIABLES.put("gl_InstanceID", Ty.INT);
        VARIABLES.put("vbv_Vertex", Ty.of("vec4"));
        VARIABLES.put("vbv_Color", Ty.of("vec4"));
        VARIABLES.put("vbv_Normal", Ty.of("vec3"));
        VARIABLES.put("vbv_MultiTexCoord0", Ty.of("vec4"));
        VARIABLES.put("vbv_MultiTexCoord1", Ty.of("vec4"));
        for (String m : new String[] {"vbv_ModelViewMatrix", "vbv_ProjectionMatrix", "vbv_ModelViewMatrixInverse", "vbv_ProjectionMatrixInverse"}) {
            VARIABLES.put(m, Ty.of("mat4"));
        }
        VARIABLES.put("vbv_NormalMatrix", Ty.of("mat3"));
        VARIABLES.put("vbv_TextureMatrix", Ty.array(Ty.of("mat4"), 8));
        VARIABLES.put("vbv_Fog", Ty.of("vbv_FogParameters"));
        VARIABLES.put("vbv_FogFragCoord", Ty.FLOAT);
        for (int i = 0; i < 8; i++) VARIABLES.put("vbv_FragData" + i, Ty.of("vec4"));
    }
}

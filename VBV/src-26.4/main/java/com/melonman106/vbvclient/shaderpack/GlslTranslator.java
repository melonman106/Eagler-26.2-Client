package com.melonman106.vbvclient.shaderpack;

import com.melonman106.vbvclient.shaderpack.glsl.Fixer;
import com.melonman106.vbvclient.shaderpack.glsl.Preproc;
import com.melonman106.vbvclient.shaderpack.glsl.Problem;
import com.melonman106.vbvclient.shaderpack.glsl.Tok;
import com.melonman106.vbvclient.shaderpack.glsl.Ty;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Turns the text of one OptiFine-style shader (GLSL 1.30 with the old "compatibility" names such as {@code gl_Vertex},
 * {@code texture2D} and {@code gl_FragData}) into GLSL ES 3.00, which is what WebGL2 compiles.
 *
 * <p>Steps: (1) the C preprocessor runs here, not in the driver, with the loader's macros defined ({@link Preproc}); so
 * every {@code #if} is settled and what is left is plain code. (2) Old names are renamed: {@code texture2D} becomes
 * {@code texture}, {@code gl_Vertex} becomes the {@code vbv_Vertex} attribute, {@code gl_FragData[n]} a declared output,
 * {@code noperspective} goes, names ES keeps for itself ({@code input}, {@code sample}...) get a prefix, and small helper
 * functions stand in for what ES 3.00 lacks ({@code modf}, {@code packUnorm4x8}, {@code shadow2D}). (3) {@link Fixer} reads the
 * code, works out the types and writes the conversions ES wants ({@code int} to {@code float}), moves global initialisers
 * that are not constants into a function {@code main} calls first, and takes initial values off uniforms. (4) A header with
 * {@code #version 300 es}, precisions and the declarations the shader needs goes in front.
 *
 * <p>The output has {@code #line} directives: in a driver message {@code ERROR: 1:LINE} is the line of the text the shader was
 * expanded to (use {@link Result#describe}), and {@code 0:LINE} is a line of the header. No game classes.
 */
public final class GlslTranslator {
    public enum Stage { VERTEX, FRAGMENT }

    /** Render stage numbers, in the order the stages run. A pack only compares them, so the values only have to differ. */
    private static final String[] RENDER_STAGES = {
        "NONE", "SKY", "SUNSET", "CUSTOM_SKY", "SUN", "MOON", "STARS", "VOID", "TERRAIN_SOLID", "TERRAIN_CUTOUT_MIPPED",
        "TERRAIN_CUTOUT", "ENTITIES", "BLOCK_ENTITIES", "DESTROY", "OUTLINE", "DEBUG", "HAND_SOLID", "TERRAIN_TRANSLUCENT",
        "TRIPWIRE", "PARTICLES", "CLOUDS", "RAIN_SNOW", "WORLD_BORDER", "HAND_TRANSLUCENT"
    };

    /** The macros a shader source sees: the loader's ({@link ShaderPack#loaderMacros()}), the render stages and the quality factors. */
    public static Map<String, String> sourceMacros() {
        Map<String, String> m = new LinkedHashMap<>(ShaderPack.loaderMacros());
        for (int i = 0; i < RENDER_STAGES.length; i++) m.put("MC_RENDER_STAGE_" + RENDER_STAGES[i], Integer.toString(i));
        // the "render quality" and "shadow quality" of OptiFine's settings as float macros (1.0 = normal); only shader sources use
        // them, as numbers (Solas's sharpen filter), so they are not among the loader macros that #if lines in shaders.properties see
        m.put("MC_RENDER_QUALITY", "1.0");
        m.put("MC_SHADOW_QUALITY", "1.0");
        return m;
    }

    /** One translated shader. */
    public static final class Result {
        public final Stage stage;
        /** The GLSL ES 3.00 text. */
        public final String text;
        public final ShaderIncludes.SourceMap map;
        /** What the pack's {@code #version} line said (for example {@code 130} or {@code 400 compatibility}), or null. */
        public final String originalVersion;
        /** The compatibility names the shader uses, without the {@code gl_} (for example {@code Vertex}, {@code ModelViewMatrix}). */
        public final Set<String> builtins;
        /** Fragment shaders: the outputs written through {@code gl_FragData[n]} or {@code gl_FragColor}. */
        public final Set<Integer> outputs;
        /** Initial values the pack gave its uniforms (name to expression text); ES has none, the game sets them. */
        public final Map<String, String> uniformDefaults;
        /**
         * The uniforms the pack's own code declares (name to type, arrays as {@code float[4]}): the samplers to bind and the
         * values to set. Not the {@code vbv_*} ones the header adds for the old built-ins; those are {@link #builtins}.
         */
        public final Map<String, String> uniforms;
        /** Things the translator could not do (for example a built-in it has no replacement for). Empty when all went well. */
        public final List<String> problems;
        /** Names the type reader found no declaration for (diagnostics). */
        public final Set<String> unknownNames;
        /** True when the code could not be read; the text is then not a usable shader. */
        public final boolean failed;
        public final int conversions;
        public final int movedInitialisers;

        Result(Stage stage, String text, ShaderIncludes.SourceMap map, String originalVersion, Set<String> builtins,
               Set<Integer> outputs, Map<String, String> uniformDefaults, Map<String, String> uniforms, List<String> problems,
               Set<String> unknownNames, boolean failed, int conversions, int movedInitialisers) {
            this.stage = stage;
            this.text = text;
            this.map = map;
            this.originalVersion = originalVersion;
            this.builtins = Collections.unmodifiableSet(builtins);
            this.outputs = Collections.unmodifiableSet(outputs);
            this.uniformDefaults = Collections.unmodifiableMap(uniformDefaults);
            this.uniforms = Collections.unmodifiableMap(uniforms);
            this.problems = Collections.unmodifiableList(problems);
            this.unknownNames = Collections.unmodifiableSet(unknownNames);
            this.failed = failed;
            this.conversions = conversions;
            this.movedInitialisers = movedInitialisers;
        }

        /**
         * Where a line of a driver message came from. The driver says {@code ERROR: string:line}; string 0 is the header (made
         * here), string 1 is the pack's text, where the line is a line of the expanded text (see {@link ShaderIncludes}).
         */
        public String describe(int sourceString, int line) {
            if (sourceString == 0) return "header line " + line;
            return map.describe(line);
        }
    }

    private GlslTranslator() {}

    public static Result translate(Stage stage, ShaderIncludes.Expanded source) {
        return translate(stage, source, sourceMacros(), 8);
    }

    /**
     * @param macros the macros defined from the start ({@link #sourceMacros()}); a value of "" defines the name with no value
     * @param maxDrawBuffers outputs at or above this number are reported (WebGL2 only promises 4; browsers give 8)
     */
    public static Result translate(Stage stage, ShaderIncludes.Expanded source, Map<String, String> macros, int maxDrawBuffers) {
        List<String> problems = new ArrayList<>();
        Map<String, String> defined = new LinkedHashMap<>(macros);
        defined.put("__VERSION__", "130");
        Preproc.Out pre = Preproc.run(source.text, defined);
        for (Problem p : pre.problems) problems.add(where(source.map, p) + ": " + p.message);
        if (pre.tokens.isEmpty() && !pre.problems.isEmpty() && source.text.trim().length() > 0 && pre.problems.get(pre.problems.size() - 1).message.contains("too big")) {
            return new Result(stage, "", source.map, pre.version, new LinkedHashSet<String>(), new TreeSet<Integer>(),
                new LinkedHashMap<String, String>(), new LinkedHashMap<String, String>(), problems, new LinkedHashSet<String>(), true, 0, 0);
        }

        Rename r = new Rename(stage, maxDrawBuffers, source.map);
        List<Tok> renamed = r.run(pre.tokens);
        problems.addAll(r.problems);

        Fixer.Out fixed = Fixer.fix(renamed);
        for (Problem p : fixed.problems) problems.add(where(source.map, p) + ": " + p.message);

        StringBuilder header = new StringBuilder(r.header());
        // A pack can declare a variable only in the other branch of an #if (Breezy 1.0.1 uses finalLight this way).
        // If the active branch still mentions that name, give it a zero value of the declared type instead of leaving
        // an undeclared identifier that no GLSL compiler accepts. Only a single declaration inside a conditional block
        // counts; a name declared nowhere, twice with different types, or only in unconditional code stays unknown.
        Set<String> unknown = new LinkedHashSet<>(fixed.unknownNames);
        repairBranchVariables(header, source.text, unknown);
        String text = header + "#line 1 1\n" + fixed.body + "\n";
        return new Result(stage, text, source.map, pre.version, r.builtins, r.outputs, fixed.uniformDefaults, fixed.uniforms, problems,
            unknown, fixed.failed, fixed.conversions, fixed.movedInitialisers);
    }

    private static String where(ShaderIncludes.SourceMap map, Problem p) {
        return p.line > 0 ? map.describe(p.line) : "shader";
    }

    /** A variable declaration (not a function) in the expanded source, for names used only through a conditional branch. */
    private static final java.util.regex.Pattern BRANCH_DECL = java.util.regex.Pattern.compile(
        "(?m)^[ \\t]*(?:const[ \\t]+)?(?:(?:highp|mediump|lowp)[ \\t]+)?"
        + "(float|int|uint|bool|vec[234]|ivec[234]|uvec[234]|mat[234](?:x[234])?)[ \\t]+([A-Za-z_][A-Za-z0-9_]*)[ \\t]*(?=[=;,\\[])");

    /** Adds a zero-valued header declaration for an unknown name that has one declaration inside a preprocessor branch. */
    private static void repairBranchVariables(StringBuilder header, String sourceText, Set<String> unknown) {
        if (unknown.isEmpty()) return;
        java.util.Map<String, Integer> counts = new java.util.HashMap<>();
        java.util.Map<String, String> branchType = new java.util.HashMap<>();
        int depth = 0;
        for (String line : sourceText.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.startsWith("#if")) depth++;
            else if (trimmed.startsWith("#endif")) depth = Math.max(0, depth - 1);
            java.util.regex.Matcher m = BRANCH_DECL.matcher(line);
            while (m.find()) {
                String name = m.group(2);
                if (!unknown.contains(name)) continue;
                counts.put(name, counts.getOrDefault(name, 0) + 1);
                if (depth > 0) branchType.putIfAbsent(name, m.group(1));
            }
        }
        for (String name : new java.util.ArrayList<>(unknown)) {
            if (counts.getOrDefault(name, 0) != 1) continue;
            String type = branchType.get(name);
            if (type == null) continue;
            unknown.remove(name);
            header.append(type).append(' ').append(name).append(" = ").append(zeroValue(type)).append(";\n");
        }
    }

    private static String zeroValue(String type) {
        if (type.equals("float")) return "0.0";
        if (type.equals("int")) return "0";
        if (type.equals("uint")) return "0u";
        if (type.equals("bool")) return "false";
        if (type.startsWith("uvec")) return type + "(0u)";
        if (type.startsWith("ivec")) return type + "(0)";
        if (type.startsWith("vec") || type.startsWith("mat")) return type + "(0.0)";
        return type + "(0)";
    }

    // ---- renaming ----

    private static final Map<String, String> RENAME = new LinkedHashMap<>();
    /** Names that become {@code vbv_<name>} helper functions; value = the helper's source (added to the header when used). */
    private static final Map<String, String> HELPERS = new LinkedHashMap<>();
    private static final Map<String, String> ATTRIBUTES = new LinkedHashMap<>();
    private static final Map<String, String> UNIFORMS = new LinkedHashMap<>();
    private static final Set<String> ES_BUILTINS = new LinkedHashSet<>();
    private static final Set<String> RESERVED = new LinkedHashSet<>();
    private static final Set<String> SHADOWED_FUNCTIONS = new LinkedHashSet<>();
    private static final Set<String> NEWER_NAMES = new LinkedHashSet<>(
        java.util.Arrays.asList("modelViewMatrix", "projectionMatrix", "vaPosition", "vaNormal"));

    static {
        RENAME.put("texture2D", "texture");
        RENAME.put("texture2DLod", "textureLod");
        RENAME.put("texture2DGrad", "textureGrad");
        RENAME.put("texture2DProj", "textureProj");
        RENAME.put("texture2DProjLod", "textureProjLod");
        RENAME.put("texture3D", "texture");
        RENAME.put("texture3DLod", "textureLod");
        RENAME.put("textureCube", "texture");
        RENAME.put("textureCubeLod", "textureLod");

        HELPERS.put("shadow2D",
            "vec4 vbv_shadow2D(sampler2DShadow s, vec3 p) { return vec4(texture(s, p)); }\n");
        HELPERS.put("modf",
            "float vbv_modf(float x, out float i) { i = trunc(x); return x - i; }\n"
            + "vec2 vbv_modf(vec2 x, out vec2 i) { i = trunc(x); return x - i; }\n"
            + "vec3 vbv_modf(vec3 x, out vec3 i) { i = trunc(x); return x - i; }\n"
            + "vec4 vbv_modf(vec4 x, out vec4 i) { i = trunc(x); return x - i; }\n");
        HELPERS.put("packUnorm4x8",
            "uint vbv_packUnorm4x8(vec4 v) {\n"
            + "  uvec4 b = uvec4(round(clamp(v, 0.0, 1.0) * 255.0));\n"
            + "  return b.x | (b.y << 8) | (b.z << 16) | (b.w << 24);\n}\n");
        HELPERS.put("unpackUnorm4x8",
            "vec4 vbv_unpackUnorm4x8(uint p) {\n"
            + "  return vec4(float(p & 255u), float((p >> 8) & 255u), float((p >> 16) & 255u), float(p >> 24)) / 255.0;\n}\n");
        HELPERS.put("packSnorm4x8",
            "uint vbv_packSnorm4x8(vec4 v) {\n"
            + "  uvec4 b = uvec4(ivec4(round(clamp(v, -1.0, 1.0) * 127.0)) & 255);\n"
            + "  return b.x | (b.y << 8) | (b.z << 16) | (b.w << 24);\n}\n");
        HELPERS.put("unpackSnorm4x8",
            "vec4 vbv_unpackSnorm4x8(uint p) {\n"
            + "  ivec4 b = ivec4(int(p & 255u), int((p >> 8) & 255u), int((p >> 16) & 255u), int(p >> 24));\n"
            + "  b = (b ^ 128) - 128;\n"
            + "  return clamp(vec4(b) / 127.0, -1.0, 1.0);\n}\n");

        ATTRIBUTES.put("Vertex", "in vec4 vbv_Vertex;");
        ATTRIBUTES.put("Color", "in vec4 vbv_Color;");
        ATTRIBUTES.put("Normal", "in vec3 vbv_Normal;");
        ATTRIBUTES.put("MultiTexCoord0", "in vec4 vbv_MultiTexCoord0;");
        ATTRIBUTES.put("MultiTexCoord1", "in vec4 vbv_MultiTexCoord1;");

        UNIFORMS.put("ModelViewMatrix", "uniform mat4 vbv_ModelViewMatrix;");
        UNIFORMS.put("ProjectionMatrix", "uniform mat4 vbv_ProjectionMatrix;");
        UNIFORMS.put("ModelViewMatrixInverse", "uniform mat4 vbv_ModelViewMatrixInverse;");
        UNIFORMS.put("ProjectionMatrixInverse", "uniform mat4 vbv_ProjectionMatrixInverse;");
        UNIFORMS.put("NormalMatrix", "uniform mat3 vbv_NormalMatrix;");
        // gl_TextureMatrix and gl_Fog are declared by the header code, they need more than one line

        for (String n : new String[] {
            "gl_Position", "gl_PointSize", "gl_VertexID", "gl_InstanceID", "gl_FragCoord", "gl_FrontFacing", "gl_PointCoord",
            "gl_FragDepth", "gl_DepthRange", "gl_MaxVertexAttribs", "gl_MaxVertexUniformVectors", "gl_MaxVaryingVectors",
            "gl_MaxVertexTextureImageUnits", "gl_MaxCombinedTextureImageUnits", "gl_MaxTextureImageUnits",
            "gl_MaxFragmentUniformVectors", "gl_MaxDrawBuffers", "gl_MinProgramTexelOffset", "gl_MaxProgramTexelOffset"
        }) ES_BUILTINS.add(n);

        // functions ES 3.00 has and GLSL 1.20 does not: an old pack may use these words as the names of variables (the block texture sampler
        // is named "texture" in a lot of packs), which would hide the function that texture2D becomes
        for (String w : new String[] {
            "texture", "round", "roundEven", "trunc", "sinh", "cosh", "tanh", "asinh", "acosh", "atanh", "isnan", "isinf", "transpose",
            "inverse", "determinant", "outerProduct"
        }) SHADOWED_FUNCTIONS.add(w);

        // words GLSL 1.30 lets a shader use as names that ES 3.00 keeps for itself
        for (String w : new String[] {
            "coherent", "resource", "atomic_uint", "patch", "sample", "subroutine", "common", "partition", "active", "asm", "class",
            "union", "enum", "typedef", "template", "this", "goto", "inline", "noinline", "public", "static", "extern", "external",
            "interface", "long", "short", "half", "fixed", "unsigned", "superp", "input", "output", "hvec2", "hvec3", "hvec4", "fvec2",
            "fvec3", "fvec4", "sampler3DRect", "filter", "sizeof", "cast", "namespace", "using", "double", "dvec2", "dvec3", "dvec4",
            "restrict", "readonly", "writeonly", "volatile", "sampler1D", "sampler1DShadow", "sampler2DRect", "sampler2DRectShadow"
        }) RESERVED.add(w);
    }

    /** Renames old names in the token list and keeps track of what the shader needs declared. */
    private static final class Rename {
        final Stage stage;
        final int maxDrawBuffers;
        final ShaderIncludes.SourceMap map;
        final Set<String> builtins = new LinkedHashSet<>();
        final Set<Integer> outputs = new TreeSet<>();
        final Set<String> helpers = new LinkedHashSet<>();
        final List<String> problems = new ArrayList<>();
        boolean usesFog;
        boolean usesFogFragCoord;
        int textureMatrices;

        Rename(Stage stage, int maxDrawBuffers, ShaderIncludes.SourceMap map) {
            this.stage = stage;
            this.maxDrawBuffers = maxDrawBuffers;
            this.map = map;
        }

        void problem(Tok at, String message) {
            problems.add((at.line > 0 ? map.describe(at.line) : "shader") + ": " + message);
        }

        List<Tok> run(List<Tok> in) {
            List<Tok> out = new ArrayList<>(in.size() + 16);
            int n = in.size();
            // names newer loaders give every shader: used here only when the pack does not declare them itself
            Set<String> declared = new LinkedHashSet<>();
            for (int i = 1; i < n; i++) {
                Tok t = in.get(i);
                if (t.kind == Tok.IDENT && NEWER_NAMES.contains(t.text) && in.get(i - 1).kind == Tok.IDENT
                    && Ty.builtin(in.get(i - 1).text) != null) {
                    declared.add(t.text);
                }
            }
            for (int i = 0; i < n; i++) {
                Tok t = in.get(i);
                if (t.kind != Tok.IDENT) {
                    out.add(t);
                    continue;
                }
                String id = t.text;
                if (NEWER_NAMES.contains(id) && !declared.contains(id)) {
                    newerName(t, out);
                    continue;
                }
                if (id.equals("gl_FragData")) {
                    Integer index = fragDataIndex(in, i);
                    if (index == null) {
                        problem(t, "gl_FragData needs a plain number in brackets");
                        out.add(t);
                    } else {
                        if (stage != Stage.FRAGMENT) problem(t, "gl_FragData in a vertex shader");
                        if (index >= maxDrawBuffers) problem(t, "gl_FragData[" + index + "] is more than " + maxDrawBuffers + " outputs");
                        outputs.add(index);
                        out.add(t.withText("vbv_FragData" + index));
                        i += 3;
                    }
                    continue;
                }
                if (id.equals("noperspective")) continue;
                if (id.equals("gl_ModelViewProjectionMatrix")) {
                    builtins.add("ModelViewMatrix");
                    builtins.add("ProjectionMatrix");
                    out.add(new Tok(Tok.PUNCT, "(", t.line));
                    out.add(new Tok(Tok.IDENT, "vbv_ProjectionMatrix", t.line));
                    out.add(new Tok(Tok.PUNCT, "*", t.line));
                    out.add(new Tok(Tok.IDENT, "vbv_ModelViewMatrix", t.line));
                    out.add(new Tok(Tok.PUNCT, ")", t.line));
                    continue;
                }
                if (id.equals("gl_ModelViewProjectionMatrixInverse")) {
                    builtins.add("ModelViewMatrixInverse");
                    builtins.add("ProjectionMatrixInverse");
                    out.add(new Tok(Tok.PUNCT, "(", t.line));
                    out.add(new Tok(Tok.IDENT, "vbv_ModelViewMatrixInverse", t.line));
                    out.add(new Tok(Tok.PUNCT, "*", t.line));
                    out.add(new Tok(Tok.IDENT, "vbv_ProjectionMatrixInverse", t.line));
                    out.add(new Tok(Tok.PUNCT, ")", t.line));
                    continue;
                }
                if (SHADOWED_FUNCTIONS.contains(id) && !(i + 1 < n && in.get(i + 1).is("("))) {
                    // not a call: a variable (or field) that has the name of a function ES 3.00 has and the pack's GLSL does not
                    out.add(t.withText("vbv_v_" + id));
                    continue;
                }
                out.add(t.withText(replace(t, id)));
            }
            return out;
        }

        void newerName(Tok t, List<Tok> out) {
            switch (t.text) {
                case "modelViewMatrix":
                    builtins.add("ModelViewMatrix");
                    out.add(t.withText("vbv_ModelViewMatrix"));
                    break;
                case "projectionMatrix":
                    builtins.add("ProjectionMatrix");
                    out.add(t.withText("vbv_ProjectionMatrix"));
                    break;
                case "vaNormal":
                    builtins.add("Normal");
                    out.add(t.withText("vbv_Normal"));
                    break;
                default: // vaPosition
                    builtins.add("Vertex");
                    out.add(new Tok(Tok.PUNCT, "(", t.line));
                    out.add(new Tok(Tok.IDENT, "vbv_Vertex", t.line));
                    out.add(new Tok(Tok.PUNCT, ".", t.line));
                    out.add(new Tok(Tok.IDENT, "xyz", t.line));
                    out.add(new Tok(Tok.PUNCT, ")", t.line));
                    break;
            }
        }

        static Integer fragDataIndex(List<Tok> in, int i) {
            if (i + 3 >= in.size()) return null;
            Tok a = in.get(i + 1);
            Tok b = in.get(i + 2);
            Tok c = in.get(i + 3);
            if (!a.is("[") || b.kind != Tok.NUM || !c.is("]")) return null;
            try {
                return Integer.parseInt(b.text);
            } catch (NumberFormatException e) {
                return null;
            }
        }

        String replace(Tok at, String id) {
            String r = RENAME.get(id);
            if (r != null) return r;
            if (HELPERS.containsKey(id)) {
                helpers.add(id);
                return "vbv_" + id;
            }
            if (RESERVED.contains(id)) return "vbv_r_" + id;
            switch (id) {
                case "attribute":
                    if (stage != Stage.VERTEX) problem(at, "attribute in a fragment shader");
                    return "in";
                case "varying":
                    return stage == Stage.VERTEX ? "out" : "in";
                case "ftransform":
                    if (stage != Stage.VERTEX) problem(at, "ftransform in a fragment shader");
                    builtins.add("Vertex");
                    builtins.add("ModelViewMatrix");
                    builtins.add("ProjectionMatrix");
                    helpers.add("ftransform");
                    return "vbv_ftransform";
                case "gl_FragColor":
                    if (stage != Stage.FRAGMENT) problem(at, "gl_FragColor in a vertex shader");
                    outputs.add(0);
                    return "vbv_FragData0";
                case "gl_TextureMatrix":
                    textureMatrices = 8;
                    builtins.add("TextureMatrix");
                    return "vbv_TextureMatrix";
                case "gl_FogFragCoord":
                    // the one old built-in varying packs still use (the distance the vertex shader works out for the fog)
                    usesFogFragCoord = true;
                    return "vbv_FogFragCoord";
                case "gl_Fog":
                    usesFog = true;
                    builtins.add("Fog");
                    return "vbv_Fog";
                default:
                    break;
            }
            if (id.startsWith("gl_")) {
                String name = id.substring(3);
                if (ATTRIBUTES.containsKey(name)) {
                    if (stage != Stage.VERTEX) problem(at, id + " in a fragment shader");
                    builtins.add(name);
                    return "vbv_" + name;
                }
                if (UNIFORMS.containsKey(name)) {
                    builtins.add(name);
                    return "vbv_" + name;
                }
                if (!ES_BUILTINS.contains(id)) problem(at, "no replacement for " + id);
            }
            return id;
        }

        String header() {
            StringBuilder h = new StringBuilder();
            h.append("#version 300 es\n");
            h.append("precision highp float;\n");
            h.append("precision highp int;\n");
            h.append("precision highp sampler2D;\n");
            h.append("precision highp sampler3D;\n");
            h.append("precision highp sampler2DShadow;\n");
            h.append("precision highp usampler2D;\n");
            h.append("precision highp isampler2D;\n");
            h.append("precision highp usampler3D;\n");
            h.append("precision highp isampler3D;\n");
            h.append("precision highp sampler2DArray;\n");
            for (String name : builtins) {
                String decl = ATTRIBUTES.get(name);
                if (decl == null) decl = UNIFORMS.get(name);
                if (decl != null) h.append(decl).append('\n');
            }
            if (textureMatrices > 0) h.append("uniform mat4 vbv_TextureMatrix[").append(textureMatrices).append("];\n");
            if (usesFogFragCoord) h.append(stage == Stage.VERTEX ? "out" : "in").append(" float vbv_FogFragCoord;\n");
            if (usesFog) {
                h.append("struct vbv_FogParameters { vec4 color; float density; float start; float end; float scale; };\n");
                h.append("uniform vbv_FogParameters vbv_Fog;\n");
            }
            if (stage == Stage.FRAGMENT) {
                for (int o : outputs) h.append("layout(location = ").append(o).append(") out vec4 vbv_FragData").append(o).append(";\n");
            }
            for (String name : helpers) {
                if (name.equals("ftransform")) {
                    h.append("vec4 vbv_ftransform() { return vbv_ProjectionMatrix * vbv_ModelViewMatrix * vbv_Vertex; }\n");
                } else {
                    h.append(HELPERS.get(name));
                }
            }
            return h.toString();
        }
    }
}

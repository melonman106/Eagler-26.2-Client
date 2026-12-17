package com.melonman106.vbvclient.shaderpack;

import com.melonman106.vbvclient.shaderpack.glsl.Fixer;
import com.melonman106.vbvclient.shaderpack.glsl.Preproc;
import com.melonman106.vbvclient.shaderpack.glsl.Tok;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Plain-JVM checks for the shader translator (GLSL 1.30 to GLSL ES 3.00): the preprocessor, the type reader that writes the
 * conversions, and the renaming and header. The shaders here are made up for the test. With {@code -Dvbv.shaderpack=<zip>}
 * every program of a real pack is also translated (it has to translate without problems; compiling the result is done by
 * {@code shaderpack_gl_check.py} in a browser).
 */
public final class GlslTranslatorTests {
    private static int checks;
    private static int failures;
    /** Old builtins by themselves: a pack's own name such as texture2DShadow is not the removed builtin. */
    private static final Pattern LEGACY_BUILTIN = Pattern.compile("\\b(?:texture2D|gl_FragData)\\b");

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }

    public static void main(String[] args) throws Exception {
        preprocessor();
        fixerConversions();
        fixerGlobals();
        fixerLines();
        translatorRenames();
        translatorMacros();
        translatorProblems();
        translatorBranchDeclarations();
        demoPack();
        realPack();
        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    // ---- helpers ----

    private static Map<String, String> macros(String... pairs) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
        return m;
    }

    /** The tokens' text with single blanks between them. */
    private static String text(List<Tok> toks) {
        StringBuilder b = new StringBuilder();
        for (Tok t : toks) b.append(t.text).append(' ');
        return b.toString().trim();
    }

    private static String pre(String code, Map<String, String> defined) {
        return text(Preproc.run(code, defined).tokens);
    }

    /** What the type reader makes of code: no #line lines, all blanks squeezed out. */
    private static String fix(String code) {
        Fixer.Out out = Fixer.fix(Preproc.run(code, Collections.<String, String>emptyMap()).tokens);
        check(!out.failed, "reads: " + code + " " + out.problems);
        return squeeze(out.body);
    }

    private static String squeeze(String body) {
        StringBuilder b = new StringBuilder();
        for (String l : body.split("\n")) if (!l.startsWith("#line ")) b.append(l);
        return b.toString().replaceAll("\\s+", "");
    }

    private static boolean has(String haystack, String needle) {
        return squeeze(haystack).contains(needle.replaceAll("\\s+", ""));
    }

    private static boolean hasText(List<String> list, String part) {
        for (String s : list) if (s.contains(part)) return true;
        return false;
    }

    /** The source line (as the driver would count it, following #line) of the first output line containing the text. */
    private static int sourceLineOf(String body, String needle) {
        int line = 1;
        for (String l : body.split("\n", -1)) {
            if (l.startsWith("#line ")) {
                line = Integer.parseInt(l.split(" ")[1]);
                continue;
            }
            if (l.contains(needle)) return line;
            line++;
        }
        return -1;
    }

    private static ShaderIncludes.Expanded src(String text) {
        return ShaderIncludes.expand(new PackSource.Memory().put("a.glsl", text), "a.glsl");
    }

    // ---- preprocessor ----

    private static void preprocessor() {
        Map<String, String> none = Collections.emptyMap();
        check(pre("#define A 1\nint x = A + A;", none).equals("int x = 1 + 1 ;"), "object macro");
        check(pre("#define SQ(x) ((x)*(x))\nfloat y = SQ(a + 1);", none).equals("float y = ( ( a + 1 ) * ( a + 1 ) ) ;"), "function macro");
        check(pre("#define N 3\n#define M (N + 1)\nint x = M;", none).equals("int x = ( 3 + 1 ) ;"), "macro in macro");
        check(pre("#define F(a, b) a + b\nint x = F(1,\n 2);", none).equals("int x = 1 + 2 ;"), "macro call over two lines");
        check(pre("#define F(a) a\n#define G F(2)\nint x = G;", none).equals("int x = 2 ;"), "function macro inside object macro");
        check(pre("#define LOOP LOOP + 1\nint x = LOOP;", none).equals("int x = LOOP + 1 ;"), "a macro does not expand itself");
        check(pre("#define F(a) a\nint x = F;", none).equals("int x = F ;"), "function macro name without ( stays");
        check(pre("#ifdef A\nint a;\n#else\nint b;\n#endif", none).equals("int b ;"), "ifdef else");
        check(pre("#ifdef A\nint a;\n#else\nint b;\n#endif", macros("A", "")).equals("int a ;"), "ifdef with predefined empty macro");
        check(pre("#if defined A && !defined(B)\nint a;\n#endif", macros("A", "1")).equals("int a ;"), "defined in #if");
        check(pre("#if X == 2\nint a;\n#elif X == 3\nint b;\n#else\nint c;\n#endif", macros("X", "3")).equals("int b ;"), "elif");
        check(pre("#if UNDEFINED_NAME\nint a;\n#else\nint c;\n#endif", none).equals("int c ;"), "an unknown name is 0 in #if");
        check(pre("#if MC_VERSION >= 11300\nint a;\n#endif", macros("MC_VERSION", "260200")).equals("int a ;"), "#if with a macro value");
        check(pre("#if 0\n#define A 1\n#endif\nint x = A;", none).equals("int x = A ;"), "define in a skipped block is skipped");
        check(pre("#if 0\n#if 1\nint a;\n#endif\n#else\nint b;\n#endif", none).equals("int b ;"), "nested #if in a skipped block");
        check(pre("int a; // note\nint /* inner */ b;\n/* two\nlines */ int c;", none).equals("int a ; int b ; int c ;"), "comments are removed");
        check(pre("#define LONG(a) \\\n  (a + \\\n   1)\nint x = LONG(2);", none).equals("int x = ( 2 + 1 ) ;"), "line continuation in #define");
        check(pre("#undef A\nint x = A;", macros("A", "5")).equals("int x = A ;"), "undef");
        Preproc.Out v = Preproc.run("#version 400 compatibility\n#extension GL_ARB_gpu_shader5 : enable\nint a;", none);
        check("400 compatibility".equals(v.version), "version is noted: " + v.version);
        check(v.extensions.size() == 1 && v.extensions.get(0).startsWith("GL_ARB_gpu_shader5"), "extension is noted");
        check(text(v.tokens).equals("int a ;"), "version and extension lines are not in the tokens");
        List<Tok> lines = Preproc.run("#define A 1\n\nint x =\n  A;", none).tokens;
        check(lines.get(0).line == 3 && lines.get(3).line == 4, "tokens know their lines: " + lines.get(3).line);
        Preproc.Out bad = Preproc.run("#endif\n#if 1", none);
        check(bad.problems.size() == 2, "#endif without #if and #if without #endif are reported: " + bad.problems);
        check(!Preproc.run("#define F(a, b) a\nint x = F(1);", none).problems.isEmpty(), "wrong argument count is reported");
        check(!Preproc.run("#if 1.5\nint a;\n#endif", none).problems.isEmpty(), "a bad #if expression is reported");
    }

    // ---- type reader: conversions ----

    private static void fixerConversions() {
        check(fix("float x = 1;").equals("floatx=1.0;"), "int literal to float initialiser");
        check(fix("uniform int n; void main() { float a = n * 0.5; }").contains("float(n)*0.5"), "int variable times float");
        check(fix("uniform int n; void main() { float a = 0.5 * n; }").contains("0.5*float(n)"), "float times int variable");
        check(fix("void main() { vec3 v = vec3(1.0); v *= 2; }").contains("v*=2.0"), "compound assignment with an int literal");
        check(fix("void main() { float a = 1.0; a = 2; }").contains("a=2.0"), "assignment of an int literal");
        check(fix("uniform sampler2D tex; void main() { vec4 c = textureLod(tex, vec2(0.5), 0); }").contains("textureLod(tex,vec2(0.5),0.0)"),
            "lod argument of textureLod");
        check(fix("float f(float a) { return a; } void main() { float x = f(2); }").contains("f(2.0)"), "argument of a user function");
        check(fix("float g() { return 1; } void main() { }").contains("return1.0;"), "return value");
        check(fix("int g() { return 1; } void main() { }").contains("return1;"), "an int return stays an int");
        check(fix("void main() { bool b = true; float x = b ? 1 : 0.5; }").contains("b?1.0:0.5"), "both sides of ?: agree");
        check(fix("void main() { int i = 3; bool b = i < 4.0; }").contains("float(i)<4.0"), "int compared with float");
        check(fix("void main() { vec2 a = ivec2(1, 2) * 0.5; }").contains("vec2(ivec2(1,2))*0.5"), "ivec2 times float gives vec2");
        check(fix("void main() { int i = 5 / 2; }").contains("inti=5/2;"), "int division stays int");
        check(fix("void main() { float f = 5 / 2; }").contains("floatf=float(5/2);"), "int division result converted as a whole");
        check(fix("uniform int worldDay; void main() { float m = mod(worldDay, 100) + 5.0; }").contains("mod(float(worldDay),100.0)"),
            "mod with ints");
        check(fix("void main() { int a = max(3, 1); int b = abs(-2); }").contains("max(3,1)") && fix("void main() { int a = abs(-2); }").contains("abs(-2)"),
            "max and abs keep their int forms");
        check(fix("void main() { float a = pow(2.0, 3); }").contains("pow(2.0,3.0)"), "pow with an int exponent");
        check(fix("void main() { vec3 a = vec3(1.0); vec3 b = mix(a, a, 0); }").contains("mix(a,a,0.0)"), "mix with an int weight");
        check(fix("void main() { mat3 m = mat3(1.0); mat3 n = m * 2; }").contains("m*2.0"), "matrix times int");
        check(fix("void main() { mat3 m = mat3(1.0); vec3 v = vec3(1.0); vec3 w = m * v; }").contains("w=m*v;"), "matrix times vector unchanged");
        check(fix("void main() { vec4 c = vec4(1.0); float s = c.x + 1; }").contains("c.x+1.0"), "swizzle then int");
        check(fix("void main() { vec4 c = vec4(1.0); vec2 s = c.xy * 2; }").contains("c.xy*2.0"), "vec2 swizzle times int");
        check(fix("void main() { float a = unknownName + 1; }").contains("unknownName+1;"), "an unknown name is left alone");
        check(fix("void main() { float a[3] = float[3](0, 1, 2); }").contains("float[3](0.0,1.0,2.0)"), "array constructor elements");
        check(fix("struct S { float a; vec2 b; }; void main() { S s = S(1, vec2(2.0)); }").contains("S(1.0,vec2(2.0))"), "struct constructor fields");
        check(fix("void main() { for (int i = 0; i < 4; i++) { float x = i; } }").contains("floatx=float(i);"), "loop variable to float");
        check(fix("void main() { uint u = 1u; float f = u; }").contains("floatf=float(u);"), "uint to float");
        check(fix("void main() { int i = 2; uint u = 3u; uint w = u + i; }").contains("u+uint(i)"), "int to uint");
        check(fix("void main() { float x = 1e3 + 2; }").contains("1e3+2.0"), "float literal with exponent is a float");
        check(fix("void main() { float x = 0x10; }").contains("float(0x10)"), "hex int literal is wrapped, not rewritten");
        check(fix("void main() { float x = (1); }").contains("float((1))"), "int in parentheses is wrapped");
        check(fix("void main() { float x = -1; }").contains("float(-1)"), "negative int is wrapped");
        check(fix("void f(out float a) { a = 1; } void main() { float x; f(x); }").contains("a=1.0;"), "out parameters are not converted");
        check(fix("void main() { float a = 1.0; float b = a++ + 1; }").contains("a+++1.0") || fix("void main() { float a = 1.0; float b = a++ + 1; }").contains("a++ +1.0"),
            "postfix then int");
        check(fix("uniform vec3 v; void main() { float a = v.length(); int n = v.length() + 1; }").contains("v.length()"), "length() is an int");
        check(fix("void main() { int a = 2; int b = a << 1; int c = a & 3; }").contains("a<<1") && fix("void main() { int a = 2; int c = a & 3; }").contains("a&3"),
            "shifts and masks of ints are untouched");
        check(fix("void main() { float x = 1.0; x = x > 0.5 ? x : 0; }").contains("x:0.0"), "ternary branch");
        check(fix("uniform sampler2D t; void main() { vec4 c = texelFetch(t, ivec2(1, 2), 0); }").contains("texelFetch(t,ivec2(1,2),0)"),
            "texelFetch keeps int arguments");
        check(fix("uniform sampler2D t; void main() { ivec2 s = textureSize(t, 0); vec2 f = vec2(s) + 1; }").contains("vec2(s)+1.0"),
            "textureSize is ivec2");
    }

    // ---- type reader: globals ----

    private static void fixerGlobals() {
        Fixer.Out o = Fixer.fix(Preproc.run("uniform float t;\nfloat a = t * 2.0;\nconst float k = 2.0;\nfloat b = k * 3.0;\n"
            + "void main() { gl_Position = vec4(a + b); }", Collections.<String, String>emptyMap()).tokens);
        String s = squeeze(o.body);
        check(!o.failed && o.movedInitialisers == 1, "one initialiser is moved: " + o.movedInitialisers + " " + o.problems);
        check(s.contains("floata;"), "the moved variable is declared without a value: " + s);
        check(s.contains("voidvbv_initGlobals(){a=t*2.0;}"), "the moved initialiser is in the function: " + s);
        check(s.contains("voidmain(){vbv_initGlobals();"), "main calls it first: " + s);
        check(s.contains("floatb=k*3.0;"), "a constant initialiser stays where it is: " + s);
        check(s.indexOf("voidvbv_initGlobals") < s.indexOf("voidmain"), "the function is before main");

        Fixer.Out u = Fixer.fix(Preproc.run("uniform float cloudHeight = 192.0;\nuniform bool fog = false;\nuniform int n;\nvoid main() { }",
            Collections.<String, String>emptyMap()).tokens);
        String us = squeeze(u.body);
        check(us.contains("uniformfloatcloudHeight;") && us.contains("uniformboolfog;"), "uniform initialisers are taken off: " + us);
        check("192.0".equals(u.uniformDefaults.get("cloudHeight")) && "false".equals(u.uniformDefaults.get("fog")) && u.uniformDefaults.size() == 2,
            "and kept as defaults: " + u.uniformDefaults);

        Fixer.Out order = Fixer.fix(Preproc.run("uniform float t;\nfloat a = t;\nfloat b = a * 2.0;\nvoid main() { }",
            Collections.<String, String>emptyMap()).tokens);
        check(squeeze(order.body).contains("a=t;b=a*2.0;"), "moved initialisers keep their order: " + squeeze(order.body));

        Fixer.Out noMain = Fixer.fix(Preproc.run("uniform float t;\nfloat a = t;\n", Collections.<String, String>emptyMap()).tokens);
        check(!noMain.failed && squeeze(noMain.body).contains("floata=t;"), "without a main nothing is moved");

        Fixer.Out intInit = Fixer.fix(Preproc.run("uniform int worldTime;\nfloat angle = worldTime / 24000.0;\nvoid main() { }",
            Collections.<String, String>emptyMap()).tokens);
        check(squeeze(intInit.body).contains("angle=float(worldTime)/24000.0;"), "a moved initialiser gets its conversions: " + squeeze(intInit.body));

        Fixer.Out bad = Fixer.fix(Preproc.run("float a = ;", Collections.<String, String>emptyMap()).tokens);
        check(bad.failed && !bad.problems.isEmpty(), "code that cannot be read is reported");
        check(squeeze(bad.body).equals("floata=;"), "and given back as it was: " + squeeze(bad.body));
    }

    // ---- type reader: line numbers ----

    private static void fixerLines() {
        String code = "uniform int n;\n\n\nfloat a = n;\nvoid helper()\n{\n}\n\nvoid main()\n{\n  float x = n * 0.5;\n\n  float y = 2;\n}\n";
        Fixer.Out o = Fixer.fix(Preproc.run(code, Collections.<String, String>emptyMap()).tokens);
        check(sourceLineOf(o.body, "float x=float(n)*0.5;") == 11, "an edited line keeps its number: " + sourceLineOf(o.body, "float(n)*0.5") + "\n" + o.body);
        check(sourceLineOf(o.body, "float y=2.0;") == 13, "a later line keeps its number: " + sourceLineOf(o.body, "float y=2.0;"));
        check(sourceLineOf(o.body, "void vbv_initGlobals(){a=float(n);}") == 4, "the moved initialiser points to its own line");
        check(sourceLineOf(o.body, "void main()") == 9, "main keeps its line after the inserted function");
        check(o.body.contains("#line 4 1\n"), "#line is used when lines jump back");
    }

    // ---- translator ----

    private static GlslTranslator.Result vertex(String code) {
        return GlslTranslator.translate(GlslTranslator.Stage.VERTEX, src(code));
    }

    private static GlslTranslator.Result fragment(String code) {
        return GlslTranslator.translate(GlslTranslator.Stage.FRAGMENT, src(code));
    }

    private static void translatorRenames() {
        GlslTranslator.Result r = vertex("#version 130\n#extension GL_ARB_shader_texture_lod : enable\nuniform sampler2D tex;\nattribute vec4 mc_Entity;\n"
            + "varying vec2 uv;\nnoperspective out vec3 d;\nvoid main() {\n  uv = gl_MultiTexCoord0.xy;\n  vec4 c = texture2D(tex, uv) * gl_Color;\n"
            + "  gl_Position = gl_ModelViewProjectionMatrix * gl_Vertex + ftransform();\n  d = gl_NormalMatrix * gl_Normal;\n}\n");
        String t = r.text;
        check(t.startsWith("#version 300 es\nprecision highp float;"), "header starts with the ES version and precision");
        check("130".equals(r.originalVersion), "the pack's version is kept: " + r.originalVersion);
        check(!t.contains("#extension") && !t.contains("#version 130"), "the pack's version and extension lines are gone");
        check(has(t, "invec4mc_Entity;"), "attribute becomes in");
        check(has(t, "outvec2uv;"), "varying in a vertex shader becomes out");
        check(has(t, "outvec3d;") && !has(t, "noperspective"), "noperspective is removed");
        check(has(t, "texture(tex,uv)") && !has(t, "texture2D"), "texture2D becomes texture");
        check(has(t, "invec4vbv_Vertex;") && has(t, "invec4vbv_Color;") && has(t, "invec3vbv_Normal;") && has(t, "invec4vbv_MultiTexCoord0;"),
            "used compatibility attributes are declared");
        check(has(t, "uniformmat4vbv_ProjectionMatrix;") && has(t, "uniformmat4vbv_ModelViewMatrix;") && has(t, "uniformmat3vbv_NormalMatrix;"),
            "used matrices are declared");
        check(!has(t, "invec4vbv_MultiTexCoord1;"), "unused ones are not");
        check(has(t, "vec4vbv_ftransform(){returnvbv_ProjectionMatrix*vbv_ModelViewMatrix*vbv_Vertex;}"), "ftransform has a helper");
        check(has(t, "(vbv_ProjectionMatrix*vbv_ModelViewMatrix)*vbv_Vertex"), "gl_ModelViewProjectionMatrix is the product");
        check(r.builtins.contains("Vertex") && r.builtins.contains("Color") && r.builtins.contains("NormalMatrix") && r.builtins.contains("MultiTexCoord0"),
            "builtins lists what the game must supply: " + r.builtins);
        check(r.problems.isEmpty() && !r.failed, "no problems: " + r.problems);

        GlslTranslator.Result f = fragment("#version 130\nuniform sampler2D a;\nin vec2 uv;\nvoid main() {\n  gl_FragData[0] = texture2D(a, uv);\n"
            + "  gl_FragData[2] = vec4(1);\n}\n");
        check(has(f.text, "layout(location=0)outvec4vbv_FragData0;") && has(f.text, "layout(location=2)outvec4vbv_FragData2;"),
            "gl_FragData outputs are declared");
        check(has(f.text, "vbv_FragData0=texture(a,uv);") && has(f.text, "vbv_FragData2=vec4(1);"), "gl_FragData[n] is replaced");
        check(f.outputs.size() == 2 && f.outputs.contains(0) && f.outputs.contains(2), "outputs lists them: " + f.outputs);
        check(has(fragment("void main() { gl_FragColor = vec4(1.0); }").text, "layout(location=0)outvec4vbv_FragData0;"), "gl_FragColor is output 0");
        check(has(fragment("in vec2 uv;\nvarying float x;\nvoid main() { }").text, "infloatx;"), "varying in a fragment shader becomes in");

        GlslTranslator.Result h = fragment("uniform sampler2DShadow s;\nvoid main() {\n  vec4 a = shadow2D(s, vec3(0.5));\n  vec3 ip;\n"
            + "  vec3 fr = modf(vec3(1.5), ip);\n  uint p = packUnorm4x8(vec4(1.0));\n  vec4 u = unpackUnorm4x8(p);\n}\n");
        check(has(h.text, "vec4vbv_shadow2D(sampler2DShadows,vec3p)"), "shadow2D helper");
        check(has(h.text, "vec3vbv_modf(vec3x,outvec3i)"), "modf helper");
        check(has(h.text, "uintvbv_packUnorm4x8(vec4v)") && has(h.text, "vec4vbv_unpackUnorm4x8(uintp)"), "pack helpers");
        check(has(h.text, "vbv_shadow2D(s,vec3(0.5))") && has(h.text, "vbv_modf(vec3(1.5),ip)"), "calls are renamed");
        check(h.problems.isEmpty() && !h.failed, "helpers: no problems: " + h.problems);

        GlslTranslator.Result k = fragment("void main() { float input = 1.0; float sample = input * 2.0; }");
        check(has(k.text, "floatvbv_r_input=1.0;") && has(k.text, "floatvbv_r_sample=vbv_r_input*2.0;"), "names ES keeps for itself are prefixed");

        // a variable named like a function ES 3.00 has (the block texture sampler is called "texture" in many packs) is renamed, a call is not
        GlslTranslator.Result tx = fragment("uniform sampler2D texture;\nin vec2 uv;\nvoid main() {\n  vec4 c = texture2D(texture, uv);\n  float round = 2.0;\n"
            + "  c.a = round + float(isnan(c.r));\n  gl_FragData[0] = c;\n}\n");
        check(has(tx.text, "uniformsampler2Dvbv_v_texture;") && has(tx.text, "c=texture(vbv_v_texture,uv);"), "a sampler named texture does not hide the texture function: " + tx.text);
        check(has(tx.text, "floatvbv_v_round=2.0;") && has(tx.text, "c.a=vbv_v_round+float(isnan(c.r));"), "a variable named round is renamed, the isnan call is not");
        check(tx.uniforms.containsKey("vbv_v_texture"), "the renamed sampler is listed as a uniform: " + tx.uniforms.keySet());
        GlslTranslator.Result calls = fragment("#version 130\nuniform sampler2D a;\nin vec2 uv;\nvoid main() { gl_FragData[0] = texture(a, uv) + vec4(round(uv.x)); }\n");
        check(has(calls.text, "texture(a,uv)+vec4(round(uv.x))") && !has(calls.text, "vbv_v_"), "calls of those functions are left alone: " + calls.text);

        // gl_FogFragCoord is a varying the vertex shader writes and the fragment shader reads
        GlslTranslator.Result fv = vertex("void main() {\n  gl_Position = ftransform();\n  gl_FogFragCoord = length(gl_Position.xyz);\n}\n");
        GlslTranslator.Result ff = fragment("void main() {\n  gl_FragData[0] = vec4(gl_FogFragCoord * 0.01);\n}\n");
        check(has(fv.text, "outfloatvbv_FogFragCoord;") && has(fv.text, "vbv_FogFragCoord=length(gl_Position.xyz);") && fv.problems.isEmpty(), "gl_FogFragCoord in a vertex shader: " + fv.text + fv.problems);
        check(has(ff.text, "infloatvbv_FogFragCoord;") && has(ff.text, "vec4(vbv_FogFragCoord*0.01)") && ff.problems.isEmpty(), "gl_FogFragCoord in a fragment shader: " + ff.text + ff.problems);

        GlslTranslator.Result n = vertex("uniform float viewWidth;\nvoid main() {\n  vec4 p = projectionMatrix * modelViewMatrix * vec4(vaPosition, 1.0);\n"
            + "  gl_Position = p; }\n");
        check(has(n.text, "vbv_ProjectionMatrix*vbv_ModelViewMatrix*vec4((vbv_Vertex.xyz),1.0)"), "newer names map to the compatibility ones: " + n.text);
        GlslTranslator.Result own = vertex("uniform mat4 projectionMatrix;\nvoid main() { gl_Position = projectionMatrix * vec4(1.0); }\n");
        check(has(own.text, "projectionMatrix*vec4(1.0)") && !has(own.text, "vbv_ProjectionMatrix"), "a pack's own projectionMatrix is left alone");

        GlslTranslator.Result fog = vertex("void main() { float d = gl_Fog.density; vec4 t = gl_TextureMatrix[0] * gl_Vertex; gl_Position = t * d; }\n");
        check(has(fog.text, "uniformvbv_FogParametersvbv_Fog;") && has(fog.text, "uniformmat4vbv_TextureMatrix[8];"), "fog and texture matrices are declared");
        check(has(fog.text, "d=vbv_Fog.density;") && has(fog.text, "vbv_TextureMatrix[0]*vbv_Vertex"), "and used");
        check(fog.problems.isEmpty(), "fog: no problems: " + fog.problems);
    }

    private static void translatorMacros() {
        GlslTranslator.Result r = fragment("#if MC_VERSION >= 11300\nint a;\n#endif\n#ifdef IS_IRIS\nint iris;\n#endif\n#ifdef MC_OS_MAC\nint mac;\n#endif\n"
            + "uniform int renderStage;\nvoid main() {\n  bool sun = renderStage == MC_RENDER_STAGE_SUN;\n  bool moon = renderStage == MC_RENDER_STAGE_MOON;\n}\n");
        check(has(r.text, "inta;") && !has(r.text, "intiris;") && has(r.text, "intmac;"), "loader macros decide the #if lines (MC_OS_MAC is on: WebGL2 has no images or compute, like macOS)");
        GlslTranslator.Result q = fragment("out vec4 o;\nvoid main() { o = vec4(MC_RENDER_QUALITY * 0.25 + MC_SHADOW_QUALITY); }\n");
        check(q.problems.isEmpty() && has(q.text, "o=vec4(1.0*0.25+1.0);"), "MC_RENDER_QUALITY and MC_SHADOW_QUALITY are 1.0: " + q.problems + " " + q.text);
        Map<String, String> m = GlslTranslator.sourceMacros();
        check(!m.get("MC_RENDER_STAGE_SUN").equals(m.get("MC_RENDER_STAGE_MOON")), "render stages differ");
        java.util.Set<String> values = new java.util.HashSet<>();
        int stages = 0;
        for (Map.Entry<String, String> e : m.entrySet()) {
            if (e.getKey().startsWith("MC_RENDER_STAGE_")) {
                stages++;
                values.add(e.getValue());
            }
        }
        check(stages == 24 && values.size() == 24, "24 render stages with 24 different numbers");
        check(has(r.text, "renderStage==" + m.get("MC_RENDER_STAGE_SUN") + ";") && has(r.text, "renderStage==" + m.get("MC_RENDER_STAGE_MOON") + ";"),
            "render stage numbers are put in");
        GlslTranslator.Result own = GlslTranslator.translate(GlslTranslator.Stage.FRAGMENT, src("#ifdef MINE\nint a;\n#endif\nvoid main() { }"),
            macros("MINE", ""), 8);
        check(has(own.text, "inta;"), "macros can be given");
        check(!r.text.contains("#if") && !r.text.contains("#define") && !r.text.contains("#ifdef"), "no preprocessor lines are left in the output");
    }

    private static void translatorProblems() {
        GlslTranslator.Result r = vertex("void main() {\n  gl_Position = vec4(1.0);\n  float f = gl_FogCoord;\n}\n");
        check(hasText(r.problems, "no replacement for gl_FogCoord"), "an unsupported built-in is reported: " + r.problems);
        check(hasText(r.problems, "a.glsl:3"), "with its file and line: " + r.problems);
        check(vertex("void main() {\n#ifdef FRAGMENT_SHADER\n  gl_FragData[0] = vec4(1.0);\n#endif\n  gl_Position = vec4(1.0);\n}\n").problems.isEmpty(),
            "code in a skipped #ifdef is not looked at");
        check(hasText(vertex("void main() { gl_FragData[0] = vec4(1.0); }").problems, "gl_FragData in a vertex shader"), "gl_FragData in a vertex shader");
        check(hasText(fragment("void main() { gl_FragData[9] = vec4(1.0); }").problems, "more than 8"), "an output number that is too large");
        check(hasText(fragment("void main() { int i = 1; gl_FragData[i] = vec4(1.0); }").problems, "plain number"), "gl_FragData with a variable index");
        check(hasText(fragment("void main() { vec4 c = gl_Color; }").problems, "gl_Color in a fragment shader"), "gl_Color in a fragment shader");
        check(hasText(fragment("#if 1.5\n#endif\nvoid main() { }").problems, "a.glsl:1"), "preprocessor problems carry file and line");
        GlslTranslator.Result d = vertex("void main() {\n  gl_Position = vec4(1.0);\n}\n");
        check(d.describe(0, 3).equals("header line 3") && d.describe(1, 2).equals("a.glsl:2"), "describe maps driver lines: " + d.describe(1, 2));
        check(d.text.contains("#line 1 1\n"), "the pack's text starts after '#line 1 1'");
        // a macro that doubles itself 30 times must not eat all memory
        StringBuilder bomb = new StringBuilder("#define A0 x\n");
        for (int i = 1; i <= 30; i++) bomb.append("#define A").append(i).append(" A").append(i - 1).append(" A").append(i - 1).append("\n");
        bomb.append("int y = A30;\n");
        GlslTranslator.Result big = vertex(bomb.toString());
        check(big.failed && hasText(big.problems, "too big"), "a macro bomb is stopped: " + big.problems);
        // very deep nesting is reported, not a crash
        StringBuilder deep = new StringBuilder("void main() { float x = ");
        for (int i = 0; i < 20000; i++) deep.append('(');
        deep.append("1.0");
        for (int i = 0; i < 20000; i++) deep.append(')');
        deep.append("; }");
        GlslTranslator.Result nested = vertex(deep.toString());
        check(nested.failed && hasText(nested.problems, "nested too deeply"), "deep nesting is reported: " + nested.problems);
        GlslTranslator.Result failed = vertex("void main() { float = ; }");
        check(failed.failed && !failed.problems.isEmpty(), "unreadable code is reported as failed");
    }

    private static void translatorBranchDeclarations() {
        GlslTranslator.Result breezy = GlslTranslator.translate(GlslTranslator.Stage.FRAGMENT,
            src("void main() {\n#if defined GLOW\n  gl_FragData[0] = vec4(1.0);\n#else\n  vec3 finalLight = vec3(0.5);\n  gl_FragData[0] = vec4(finalLight, 1.0);\n#endif\n#if defined ENTITY\n  gl_FragData[0] = vec4(finalLight.x + 1.0);\n#endif\n}\n"),
            macros("GLOW", "", "ENTITY", ""), 8);
        check(breezy.problems.isEmpty() && !breezy.failed && breezy.unknownNames.isEmpty(),
            "a variable declared only in another #if branch gets a zero declaration: " + breezy.problems + " " + breezy.unknownNames);
        check(has(breezy.text, "vec3 finalLight = vec3(0.0);"), "the zero declaration has the declared type: " + breezy.text);
        GlslTranslator.Result unrelated = GlslTranslator.translate(GlslTranslator.Stage.FRAGMENT,
            src("void helper() { vec3 notInBranch = vec3(0.0); gl_FragData[0] = vec4(notInBranch, 1.0); }\nvoid main() { gl_FragData[0] = vec4(notInBranch, 1.0); }\n"),
            Collections.<String, String>emptyMap(), 8);
        String unrelatedHeader = unrelated.text.substring(0, Math.max(0, unrelated.text.indexOf("#line 1 1")));
        check(unrelated.unknownNames.contains("notInBranch") && !unrelatedHeader.contains("notInBranch"),
            "a local of another function is not hoisted into the header: " + unrelated.unknownNames);
        GlslTranslator.Result conflict = GlslTranslator.translate(GlslTranslator.Stage.FRAGMENT,
            src("void main() {\n#if defined NEVER1\n  vec3 dupName = vec3(0.0);\n#elif defined NEVER2\n  float dupName = 1.0;\n#endif\n#if defined USE\n  gl_FragData[0] = vec4(dupName);\n#endif\n}\n"),
            macros("USE", ""), 8);
        check(conflict.unknownNames.contains("dupName"), "two declarations with different types are not given a guessed type: " + conflict.unknownNames);
    }

    // ---- the demo pack that ships with the repository ----

    private static PackSource folder(java.nio.file.Path root) throws java.io.IOException {
        final PackSource.Memory memory = new PackSource.Memory();
        final java.nio.file.Path base = root.resolve("shaders");
        try (java.util.stream.Stream<java.nio.file.Path> walk = Files.walk(base)) {
            for (java.nio.file.Path f : (Iterable<java.nio.file.Path>) walk::iterator) {
                if (Files.isRegularFile(f)) memory.put(base.relativize(f).toString().replace('\\', '/'), Files.readAllBytes(f));
            }
        }
        return memory;
    }

    private static String stage(ShaderPack pack, String name, GlslTranslator.Stage stage) {
        ShaderPack.Program p = pack.program("world0", name);
        return GlslTranslator.translate(stage, stage == GlslTranslator.Stage.VERTEX ? p.vertex : p.fragment).text;
    }

    private static void demoPack() throws Exception {
        String dir = System.getProperty("vbv.demopack");
        if (dir == null || dir.isEmpty()) {
            System.out.println("(no demo pack folder given: -Dvbv.demopack=<folder> checks the translator on it)");
            return;
        }
        ShaderPack pack = ShaderPack.load(folder(Paths.get(dir)));
        check(pack.audit().isEmpty(), "demo pack: settings fit together: " + pack.audit());
        for (String o : new String[] {"BRIGHTNESS", "FOG_START", "SHADE_MODE", "VIGNETTE", "SEPIA"}) check(pack.options.has(o), "demo pack: option " + o);
        int shaders = 0;
        for (String name : new String[] {"gbuffers_terrain", "composite", "final"}) {
            for (GlslTranslator.Stage st : GlslTranslator.Stage.values()) {
                ShaderPack.Program p = pack.program("world0", name);
                check(p != null && p.problems().isEmpty(), "demo pack: " + name + " reads: " + (p == null ? "missing" : p.problems()));
                GlslTranslator.Result r = GlslTranslator.translate(st, st == GlslTranslator.Stage.VERTEX ? p.vertex : p.fragment);
                shaders++;
                check(r.problems.isEmpty() && !r.failed, "demo pack: " + name + " " + st + " translates: " + r.problems);
                check(r.unknownNames.isEmpty(), "demo pack: " + name + " " + st + " has no names the type reader misses: " + r.unknownNames);
                check(r.movedInitialisers == 2, "demo pack: " + name + " " + st + " moves its two global initialisers: " + r.movedInitialisers);
                check("1.0".equals(r.uniformDefaults.get("fogStrength")), "demo pack: " + name + " " + st + " keeps the uniform default: " + r.uniformDefaults);
            }
        }
        check(shaders == 6, "demo pack: six shaders");
        GlslTranslator.Result terrain = GlslTranslator.translate(GlslTranslator.Stage.FRAGMENT, pack.program("world0", "gbuffers_terrain").fragment);
        check(terrain.outputs.size() == 3 && terrain.outputs.contains(2), "demo pack: terrain writes three outputs: " + terrain.outputs);
        check(pack.program("world0", "gbuffers_terrain").info.drawBuffers.equals(java.util.Arrays.asList(0, 1, 2)),
            "demo pack: the reader sees the same outputs: " + pack.program("world0", "gbuffers_terrain").info.drawBuffers);
        check(has(stage(pack, "gbuffers_terrain", GlslTranslator.Stage.VERTEX), "mc_Entity.x==10031.0"), "demo pack: int literal against float");
        check(has(stage(pack, "gbuffers_terrain", GlslTranslator.Stage.VERTEX), "*=1.0+0.05*sin(float(frameCounter)*0.1)"),
            "demo pack: int uniform in a float expression");
        check(has(stage(pack, "composite", GlslTranslator.Stage.FRAGMENT), "floatlight=0.3+0.7*max(dot(n,sunDir),0.0)*dayLight;"), "demo pack: default shading");
        check(has(stage(pack, "final", GlslTranslator.Stage.FRAGMENT), "dot(d,d)") && !has(stage(pack, "final", GlslTranslator.Stage.FRAGMENT), "l*1.1"),
            "demo pack: vignette on, sepia off by default");
        // the player's choices change what comes out
        check(pack.options.set("SHADE_MODE", "0") && pack.options.set("VIGNETTE", "false") && pack.options.set("SEPIA", "true"), "demo pack: options set");
        check(has(stage(pack, "composite", GlslTranslator.Stage.FRAGMENT), "floatlight=1.0;"), "demo pack: flat shading turns the int 1 into 1.0");
        check(!has(stage(pack, "final", GlslTranslator.Stage.FRAGMENT), "dot(d,d)") && has(stage(pack, "final", GlslTranslator.Stage.FRAGMENT), "l*1.1"),
            "demo pack: vignette off, sepia on");
        System.out.println("demo pack: " + shaders + " shaders translated");
    }

    // ---- a real pack ----

    private static void realPack() throws Exception {
        String path = System.getProperty("vbv.shaderpack");
        if (path == null || path.isEmpty()) {
            System.out.println("(no real pack given: -Dvbv.shaderpack=<zip> checks the translator on it)");
            return;
        }
        ShaderPack pack = ShaderPack.loadZip(Files.readAllBytes(Paths.get(path)));
        ShaderProperties props = pack.properties();
        int programs = 0;
        int conversions = 0;
        List<String> unknown = new ArrayList<>();
        for (String dim : ProgramLookup.dimensionFolders(pack.files, pack.dimensions())) {
            for (String name : ProgramLookup.programs(pack.files, dim)) {
                if (name.startsWith("dh_") || name.startsWith("clrwl_") || name.startsWith("voxy_") || !props.programEnabled(dim, name)) continue;
                ShaderPack.Program p = pack.program(dim, name);
                if (p == null || p.compute != null || p.files.geometry != null || p.vertex == null || p.fragment == null) continue;
                for (GlslTranslator.Stage st : GlslTranslator.Stage.values()) {
                    GlslTranslator.Result r = GlslTranslator.translate(st, st == GlslTranslator.Stage.VERTEX ? p.vertex : p.fragment);
                    programs++;
                    conversions += r.conversions;
                    check(r.problems.isEmpty() && !r.failed, "real pack: " + dim + "/" + name + " " + st + " translates: " + r.problems);
                    check(r.unknownNames.isEmpty(), "real pack: " + dim + "/" + name + " " + st + " has names the type reader does not know: " + r.unknownNames);
                    check(!r.text.contains("#if") && !r.text.contains("#define") && !LEGACY_BUILTIN.matcher(r.text).find(),
                        "real pack: " + dim + "/" + name + " " + st + " has no old names or preprocessor lines left");
                    unknown.addAll(r.unknownNames);
                }
            }
        }
        check(programs > 0, "real pack: shaders translated: " + programs);
        System.out.println("real pack: " + programs + " shaders translated, " + conversions + " conversions written");
    }
}

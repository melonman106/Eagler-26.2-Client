package com.melonman106.vbvclient.shaderpack;

import com.melonman106.vbvclient.shaderpack.plan.AlphaTestInject;
import com.melonman106.vbvclient.shaderpack.plan.BufferFormat;
import com.melonman106.vbvclient.shaderpack.plan.Caps;
import com.melonman106.vbvclient.shaderpack.plan.OutputClamp;
import com.melonman106.vbvclient.shaderpack.plan.PassPlan;
import com.melonman106.vbvclient.shaderpack.plan.PassPlanner;
import com.melonman106.vbvclient.shaderpack.plan.UniformCatalog;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Plain-JVM checks for the pass plan: buffer formats and their substitutes, the sampler and uniform catalogue, and the plan
 * made from small made-up packs (order of the passes, what each one writes and reads, scales, flips, blends, textures,
 * custom uniforms, problems). With {@code -Dvbv.shaderpack=<zip>} the plan of a real pack is checked too.
 */
public final class PassPlanTests {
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
        formats();
        catalogue();
        outputClamp();
        alphaTest();
        syntheticPack();
        fiveBuffers();
        badSettings();
        demoPack();
        realPack();
        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    // ---- formats and the catalogue ----

    private static void formats() {
        Caps full = Caps.typicalBrowser();
        Caps core = Caps.core();
        check(BufferFormat.choose("RGBA16F", full).format.equals("RGBA16F"), "float buffer where the context has the extension");
        check(BufferFormat.choose("RGBA16F", core).format.equals("RGBA8") && BufferFormat.choose("RGBA16F", core).lossy.contains("lost"), "float buffer without it: RGBA8, and what is lost is said");
        check(BufferFormat.choose("R11F_G11F_B10F", full).format.equals("R11F_G11F_B10F"), "packed float is renderable with the extension");
        check(BufferFormat.choose("RGB8_SNORM", full).format.equals("RGBA16F") && BufferFormat.choose("RGB8_SNORM", full).lossy.isEmpty(), "signed buffer becomes half float, which holds the same values");
        check(BufferFormat.choose("RGB8_SNORM", core).format.equals("RGBA8") && BufferFormat.choose("RGB8_SNORM", core).lossy.contains("below 0"), "signed buffer without float: values below 0 are lost");
        check(BufferFormat.choose("RGB16", full).format.equals("RGBA16F") && BufferFormat.choose("RGB16", full).lossy.contains("11 bits"), "16-bit normalised becomes half float with a note on precision");
        check(BufferFormat.choose("RGB16F", Caps.webgl2(false, true, 8)).format.equals("RGB16F"), "RGB16F with only the half-float extension");
        check(BufferFormat.choose("RGB16F", Caps.webgl2(true, false, 8)).format.equals("RGBA16F"), "RGB16F is not renderable with only the float extension: RGBA16F");
        check(BufferFormat.choose(null, core).format.equals("RGBA8") && BufferFormat.choose("", core).problem == null, "no format asked for: RGBA8");
        BufferFormat.Choice unknown = BufferFormat.choose("FOO", full);
        check(unknown.format.equals("RGBA8") && unknown.problem != null && unknown.problem.contains("FOO"), "unknown format is reported");
        BufferFormat.Choice integer = BufferFormat.choose("RGBA32UI", full);
        check(integer.format.equals("RGBA8") && integer.problem != null, "integer format is reported as not supported");
        check(BufferFormat.find("RGBA16F").channels == 4 && BufferFormat.find("R8").kind == BufferFormat.Kind.UNORM, "format table");
        check(BufferFormat.find("RGB8_SNORM").chain.equals(Arrays.asList("RGB8_SNORM", "RGBA16F")), "the chain starts with the format itself");
        for (String name : new String[] {"RGBA8", "RGBA16F", "R11F_G11F_B10F", "RGB8_SNORM", "R8", "RGB16"}) {
            check(BufferFormat.choose(name, new Caps(java.util.Collections.singleton("RGBA8"), 4, 1024)).format.equals("RGBA8"), name + " with only RGBA8 renderable");
        }
        check(core.maxDrawBuffers == 4 && full.maxDrawBuffers == 8 && !core.canRender("RGBA16F") && full.canRender("R11F_G11F_B10F"), "caps");
    }

    private static void catalogue() {
        check("mat4".equals(UniformCatalog.type("gbufferModelView")) && "int".equals(UniformCatalog.type("frameCounter")), "uniform types");
        check("ivec2".equals(UniformCatalog.type("eyeBrightness")) && UniformCatalog.type("noSuchUniform") == null, "unknown uniform");
        check(UniformCatalog.colorBuffer("colortex5") == 5 && UniformCatalog.colorBuffer("colortex19") == 19, "colortexN");
        check(UniformCatalog.colorBuffer("gcolor") == 0 && UniformCatalog.colorBuffer("gdepth") == 1 && UniformCatalog.colorBuffer("gnormal") == 2
            && UniformCatalog.colorBuffer("composite") == 3, "the old names of the first buffers");
        check(UniformCatalog.colorBuffer("gaux1") == 4 && UniformCatalog.colorBuffer("gaux4") == 7, "gaux1 to gaux4 are colortex4 to colortex7");
        check(UniformCatalog.colorBuffer("colortex32") == -1 && UniformCatalog.colorBuffer("depthtex0") == -1 && UniformCatalog.colorBuffer("tex") == -1, "not a colour buffer");
        check(UniformCatalog.sampler("depthtex1").kind == UniformCatalog.SamplerKind.DEPTH && UniformCatalog.sampler("depthtex1").index == 1, "depthtex1");
        check(UniformCatalog.sampler("gdepthtex").kind == UniformCatalog.SamplerKind.DEPTH, "gdepthtex is depthtex0");
        check(UniformCatalog.sampler("shadowtex1").kind == UniformCatalog.SamplerKind.SHADOW_DEPTH && UniformCatalog.sampler("shadowcolor0").kind == UniformCatalog.SamplerKind.SHADOW_COLOR, "shadow samplers");
        check(UniformCatalog.sampler("shadowcolor").index == 0 && UniformCatalog.sampler("shadow").kind == UniformCatalog.SamplerKind.SHADOW_DEPTH, "shadowcolor and shadow");
        check(UniformCatalog.sampler("noisetex").kind == UniformCatalog.SamplerKind.NOISE && UniformCatalog.sampler("gtexture").kind == UniformCatalog.SamplerKind.ATLAS
            && UniformCatalog.sampler("vbv_v_texture").kind == UniformCatalog.SamplerKind.ATLAS, "noise and atlas (a sampler named texture is renamed by the translator)");
        check(UniformCatalog.sampler("lightmap").kind == UniformCatalog.SamplerKind.LIGHTMAP && UniformCatalog.sampler("normals").kind == UniformCatalog.SamplerKind.NORMALS
            && UniformCatalog.sampler("specular").kind == UniformCatalog.SamplerKind.SPECULAR, "lightmap, normals, specular");
        check(UniformCatalog.sampler("myOwnTexture") == null && UniformCatalog.sampler("depthtex3") == null, "names the game does not own");
        check(UniformCatalog.names().size() > 80, "the catalogue has the usual uniforms: " + UniformCatalog.names().size());
    }

    // ---- a made-up pack ----

    private static final String VSH = "#version 130\nvarying vec2 uv;\nvoid main() { gl_Position = ftransform(); uv = gl_MultiTexCoord0.xy; }\n";

    private static PackSource.Memory files() {
        return new PackSource.Memory();
    }

    private static void program(PackSource.Memory m, String name, String fragment) {
        m.put("world0/" + name + ".vsh", VSH);
        m.put("world0/" + name + ".fsh", fragment);
    }

    private static String frag(String... lines) {
        return "#version 130\nvarying vec2 uv;\n" + String.join("\n", lines) + "\n";
    }

    private static List<String> ids(List<PassPlan.Pass> passes) {
        List<String> out = new ArrayList<>();
        for (PassPlan.Pass p : passes) out.add(p.id);
        return out;
    }

    private static void syntheticPack() {
        PackSource.Memory m = files();
        m.put("shaders.properties", String.join("\n",
            "scale.composite1 = 0.5 0.1 0.2",
            "flip.composite1.colortex2 = true",
            "flip.composite1.colortex9 = false",
            "blend.gbuffers_water = SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ONE_MINUS_SRC_ALPHA",
            "blend.gbuffers_water.colortex1 = off",
            "alphaTest.gbuffers_terrain = GREATER 0.1",
            "size.buffer.colortex4 = 0.5 0.25",
            "size.buffer.colortex5 = 256 128",
            "program.composite3.enabled = false",
            "texture.noise = tex/n.png",
            "texture.deferred.colortex3 = tex/x.png RGBA8 2",
            "texture.composite.gaux1 = tex/n.png",
            "customTexture.myTex = minecraft:textures/atlas/blocks.png",
            "customTexture.missing = tex/not-there.png",
            "uniform.float.pulse = sin(frameTimeCounter)",
            "variable.float.half = 0.5",
            "oldLighting = true",
            "vignette = false",
            ""));
        m.put("tex/n.png", new byte[] {(byte) 0x89, 'P', 'N', 'G'});
        m.put("tex/x.png", new byte[] {(byte) 0x89, 'P', 'N', 'G'});
        program(m, "prepare", frag("/* RENDERTARGETS: 5 */", "void main() { gl_FragData[0] = vec4(uv, 0.0, 1.0); }"));
        program(m, "shadow", frag("void main() { gl_FragData[0] = vec4(1.0); }"));
        program(m, "gbuffers_terrain", frag("/* RENDERTARGETS: 0,1 */", "void main() { gl_FragData[0] = vec4(uv, 0.0, 1.0); gl_FragData[1] = vec4(0.5); }"));
        program(m, "deferred", frag(
            "const int colortex6Format = RGB8;", "const int colortex2Format = RGB16;",
            "uniform sampler2D colortex3;", "uniform sampler2D colortex4;",
            "/* RENDERTARGETS: 3,1 */",
            "void main() {",
            "  vec4 c = texture2D(colortex3, uv) + texture2D(colortex4, uv);",
            "  /* RENDERTARGETS: 3,1,2 */",
            "  gl_FragData[0] = c; gl_FragData[1] = c; gl_FragData[2] = c;",
            "}"));
        program(m, "composite", frag(
            "const int colortex0Format = RGBA16F;", "const int colortex3Format = RGBA8_SNORM;",
            "const bool colortex0Clear = false;", "const vec4 colortex3ClearColor = vec4(0.1, 0.2, 0.3, 1.0);",
            "const bool colortex0MipmapEnabled = true;",
            // the old buffer names take the same constants (gaux1 is colortex4); an explicit colortexN constant wins over them
            "const int gaux1Format = R16F;", "const bool gaux1Clear = false;", "const int gcolorFormat = RGBA8;",
            "uniform sampler2D colortex0;", "uniform sampler2D colortex1;", "uniform sampler2D noisetex;", "uniform sampler2D colortex3;",
            "uniform float frameTimeCounter;", "uniform float mystery;", "uniform float pulse;", "uniform float withDefault = 2.0;",
            "/* RENDERTARGETS: 0 */",
            "void main() {",
            "  gl_FragData[0] = texture2D(colortex0, uv) + texture2D(noisetex, uv) * pulse * mystery * withDefault + frameTimeCounter;",
            "}"));
        program(m, "composite1", frag(
            "uniform sampler2D colortex0;", "uniform sampler2D colortex2;", "uniform sampler2D depthtex1;",
            "/* RENDERTARGETS: 0 */",
            "void main() { gl_FragData[0] = texture2D(colortex0, uv) + texture2D(colortex2, uv) + texture2D(depthtex1, uv); gl_FragData[1] = vec4(1.0); }"));
        program(m, "composite3", frag("/* RENDERTARGETS: 0 */", "void main() { gl_FragData[0] = vec4(1.0); }"));
        // a fragment shader with no vertex shader, an excluded program, and a variant program with no file of its own
        m.put("world0/composite2.fsh", frag("void main() { gl_FragData[0] = vec4(1.0); }"));
        program(m, "dh_terrain", frag("void main() { gl_FragData[0] = vec4(1.0); }"));
        program(m, "final", frag("uniform sampler2D colortex0;", "void main() { gl_FragData[0] = texture2D(colortex0, uv); }"));

        ShaderPack pack = ShaderPack.load(m);
        PassPlan plan = PassPlanner.plan(pack, "world0", Caps.typicalBrowser());

        check(ids(plan.passes).equals(Arrays.asList("world0/prepare", "world0/shadow", "world0/gbuffers_terrain", "world0/gbuffers_damagedblock",
            "world0/gbuffers_water", "world0/gbuffers_block", "world0/deferred", "world0/composite", "world0/composite1", "world0/final")),
            "pass order, with the gbuffers programs that stand in through the fallback, without the disabled, the half-made and the excluded ones: " + ids(plan.passes));
        check(plan.pass("world0/gbuffers_water").program.equals("gbuffers_terrain") && plan.pass("world0/gbuffers_water").requested.equals("gbuffers_water"), "a program without a file uses its fallback and says so");
        check(plan.passes(PassPlan.Kind.COMPOSITE).size() == 2 && plan.passes(PassPlan.Kind.FINAL).size() == 1, "passes of a kind");
        check(plan.problems.stream().anyMatch(s -> s.contains("composite2") && s.contains("no vertex shader")), "a fragment shader with no vertex shader is reported: " + plan.problems);

        PassPlan.Pass deferred = plan.pass("world0/deferred");
        check(deferred.drawBuffers.equals(Arrays.asList(3, 1, 2)) && !deferred.drawBuffersDefaulted, "a later directive replaces an earlier one: " + deferred.drawBuffers);
        check(deferred.reads.equals(Arrays.asList(4)) && deferred.otherSamplers.contains("colortex3"), "a sampler the pack binds a texture to is not a buffer read: " + deferred.reads + " " + deferred.otherSamplers);
        check(deferred.textures.size() == 4 && deferred.textures.stream().anyMatch(t -> t.sampler.equals("colortex3") && t.args.equals(Arrays.asList("RGBA8", "2"))), "the texture bindings that apply to the stage (and the ones for every stage), with their extra words: " + deferred.textures.size());
        // a half-float buffer standing in for a normalised one: what is written to it is clamped
        check(deferred.clamped.size() == 2 && deferred.clamped.get(0) == -1 && deferred.clamped.get(2) == 0, "outputs to substituted normalised buffers are clamped (signed to -1, unsigned to 0): " + deferred.clamped);
        check(deferred.fragmentText.contains("void vbv_main()") && deferred.fragmentText.contains("vbv_FragData0 = vec4(vbv_store(vbv_FragData0.x, -1.0)")
            && deferred.fragmentText.contains("vbv_FragData2 = vec4(vbv_store(vbv_FragData2.x, 0.0)") && !deferred.fragmentText.contains("vbv_FragData1 = vec4(vbv_store"), "the clamp is in the program text, only for those outputs");
        check(plan.pass("world0/composite").clamped.isEmpty() && plan.pass("world0/composite").fragmentText.equals(plan.pass("world0/composite").fragment.text), "a pass with no such outputs keeps its text");
        // the alpha test goes into geometry programs that write output 0, and into nothing else
        PassPlan.Pass terrain = plan.pass("world0/gbuffers_terrain");
        check(terrain.alphaTestInjected && terrain.fragmentText.contains("vbv_alphaRef") && terrain.fragmentText.contains("vbv_alpha_main"), "a geometry program gets the alpha test");
        check(plan.pass("world0/gbuffers_water").alphaTestInjected, "the fallback program (water uses terrain's files) gets it too");
        check(!plan.pass("world0/composite").alphaTestInjected && !plan.pass("world0/composite").fragmentText.contains("vbv_alphaRef")
            && !deferred.alphaTestInjected && !plan.pass("world0/final").alphaTestInjected, "composite, deferred and final do not");
        check(deferred.fragmentText.contains("void vbv_main()") && !deferred.fragmentText.contains("vbv_alpha_main"), "a pass with only the clamp has no alpha test text");

        PassPlan.Pass comp = plan.pass("world0/composite");
        check(comp.reads.equals(Arrays.asList(0)), "declared and not used is not read: " + comp.reads);
        check(comp.otherSamplers.equals(Arrays.asList("noisetex")), "noise: " + comp.otherSamplers);
        check(comp.mipmapBefore.equals(Arrays.asList(0)), "mipmaps before the pass that reads a mipmapped buffer");
        check(comp.unsupplied.equals(Arrays.asList("mystery")), "a uniform nobody supplies (not catalogue, not custom, no initial value): " + comp.unsupplied);
        check(comp.uniforms.containsKey("pulse") && comp.uniforms.get("withDefault").equals("float") && !comp.uniforms.containsKey("noisetex"), "declared uniforms without the samplers: " + comp.uniforms);
        check(plan.unsuppliedUniforms.contains("mystery") && plan.unsuppliedUniforms.size() == 1, "unsupplied over the plan");
        check(comp.textures.stream().anyMatch(t -> t.sampler.equals("gaux1")) && comp.textures.stream().anyMatch(t -> t.sampler.equals("noisetex")), "composite textures and the all-stage ones");
        check(comp.fragment != null && comp.vertex != null && comp.fragment.outputs.contains(0), "the translated programs are kept");

        PassPlan.Pass c1 = plan.pass("world0/composite1");
        check(c1.scale != null && c1.scale.factor() == 0.5f && c1.scale.offsetX() == 0.1f && c1.scale.offsetY() == 0.2f, "scale with offsets");
        check(c1.flips.size() == 2 && c1.flips.get(2) == Boolean.TRUE && c1.flips.get(9) == Boolean.FALSE, "flips of buffers: " + c1.flips);
        check(c1.reads.equals(Arrays.asList(0, 2)) && c1.otherSamplers.equals(Arrays.asList("depthtex1")), "reads and depth: " + c1.reads + " " + c1.otherSamplers);
        check(plan.problems.stream().anyMatch(s -> s.contains("composite1") && s.contains("writes output 1") && s.contains("[0]")), "an output beyond the draw buffers is a problem: " + plan.problems);

        PassPlan.Pass water = plan.pass("world0/gbuffers_water");
        check(water.blend != null && !water.blend.off() && water.blend.factors().size() == 4, "blend factors");
        check(water.bufferBlends.size() == 1 && water.bufferBlends.get(1).off(), "per-buffer blend");
        check(plan.pass("world0/gbuffers_terrain").alphaTest != null && plan.pass("world0/gbuffers_terrain").alphaTest.function().equals("GREATER"), "alpha test");
        check(plan.pass("world0/prepare").drawBuffers.equals(Arrays.asList(5)) && plan.pass("world0/shadow").drawBuffers.isEmpty(), "prepare writes its buffer; the shadow pass has no colour buffers");
        check(plan.pass("world0/final").drawBuffers.isEmpty() && plan.pass("world0/final").kind == PassPlan.Kind.FINAL, "final writes the screen");

        // buffers
        PassPlan.Buffer b0 = plan.buffer(0);
        check(b0.requestedFormat.equals("RGBA16F") && b0.format.equals("RGBA16F") && !b0.clear && b0.mipmap && b0.used, "colortex0: " + b0.format + " clear " + b0.clear);
        PassPlan.Buffer b3 = plan.buffer(3);
        check(b3.requestedFormat.equals("RGBA8_SNORM") && b3.format.equals("RGBA16F") && b3.clear, "colortex3: signed format replaced");
        check(b3.clearColor != null && b3.clearColor[0] == 0.1f && b3.clearColor[2] == 0.3f && b3.clearColor[3] == 1f, "clear colour");
        check(plan.buffer(6).requestedFormat.equals("RGB8") && !plan.buffer(6).used, "colortex6 only has a format, nothing writes or reads it");
        check(plan.buffer(1) != null && plan.buffer(1).format.equals("RGBA8") && plan.buffer(1).clear, "colortex1: defaults");
        check(plan.buffer(4).relativeWidth == 0.5f && plan.buffer(4).relativeHeight == 0.25f && plan.buffer(4).fixedWidth == 0, "size with decimals is relative");
        check(plan.buffer(5).fixedWidth == 256 && plan.buffer(5).fixedHeight == 128, "size with whole numbers is pixels");
        check(plan.buffer(7) == null && plan.buffer(9) == null, "buffers nobody writes, reads or sets up are not made");
        check(plan.notes.stream().anyMatch(s -> s.startsWith("colortex3") && s.contains("RGBA16F")), "the substitution is noted: " + plan.notes);

        // textures, custom uniforms, settings, constants
        check(plan.textures.size() == 5, "all texture lines: " + plan.textures.size());
        PassPlan.Texture game = plan.textures.stream().filter(t -> t.sampler.equals("myTex")).findFirst().get();
        check(game.game && game.exists && game.stage == null, "a game texture is not looked for in the pack");
        PassPlan.Texture missing = plan.textures.stream().filter(t -> t.sampler.equals("missing")).findFirst().get();
        check(!missing.exists && !missing.game, "a texture file that is not in the pack");
        check(plan.textures.stream().anyMatch(t -> t.sampler.equals("noisetex") && t.exists), "texture.noise is the noisetex sampler");
        check(plan.customUniforms.size() == 2 && plan.customUniforms.stream().anyMatch(c -> c.name.equals("pulse") && c.type.equals("float") && !c.variable && c.expression.equals("sin(frameTimeCounter)")), "custom uniform");
        check(plan.customUniforms.stream().anyMatch(c -> c.name.equals("half") && c.variable), "variable");
        check("true".equals(plan.settings.get("oldLighting")) && "false".equals(plan.settings.get("vignette")) && !plan.settings.containsKey("sun"), "settings: " + plan.settings);
        check("RGBA16F".equals(plan.constants.get("colortex0Format")) && plan.constants.containsKey("colortex3ClearColor"), "constants of the programs");
        check("R16F".equals(plan.constants.get("colortex4Format")) && plan.buffer(4).requestedFormat.equals("R16F") && !plan.buffer(4).clear,
            "gaux1Format and gaux1Clear are the constants of colortex4: " + plan.buffer(4).requestedFormat + " clear " + plan.buffer(4).clear);
        check(plan.buffer(0).requestedFormat.equals("RGBA16F"), "gcolorFormat does not override an explicit colortex0Format: " + plan.buffer(0).requestedFormat);

        // without translating
        PassPlan quick = PassPlanner.plan(pack, "world0", Caps.typicalBrowser(), false);
        check(quick.passes.size() == plan.passes.size() && quick.pass("world0/composite").fragment == null && quick.pass("world0/composite").reads.isEmpty(), "translate=false makes no reads");
        check(quick.buffer(0).format.equals("RGBA16F") && quick.pass("world0/deferred").drawBuffers.equals(Arrays.asList(3, 1, 2)), "...but has the buffers and draw buffers");

        // a context without float buffers
        PassPlan core = PassPlanner.plan(pack, "world0", Caps.core());
        check(core.pass("world0/deferred").clamped.isEmpty(), "with RGBA8 buffers the storage clamps by itself: no wrapper");
        check(core.buffer(0).format.equals("RGBA8") && core.buffer(0).lossy.length() > 0 && core.buffer(3).lossy.contains("below 0"), "core caps: formats fall back to RGBA8 and say what is lost");

        // a program that exists in no dimension folder
        check(PassPlanner.plan(pack, "world-1", Caps.core()).passes.stream().noneMatch(p -> p.id.startsWith("world0/")), "another dimension folder has the pack's own programs only");
    }

    private static void fiveBuffers() {
        PackSource.Memory m = files();
        m.put("shaders.properties", "");
        program(m, "composite", frag("/* RENDERTARGETS: 0,1,2,3,4 */",
            "void main() { gl_FragData[0] = vec4(1.0); gl_FragData[1] = vec4(1.0); gl_FragData[2] = vec4(1.0); gl_FragData[3] = vec4(1.0); gl_FragData[4] = vec4(1.0); }"));
        program(m, "final", frag("void main() { gl_FragData[0] = vec4(1.0); }"));
        ShaderPack pack = ShaderPack.load(m);
        PassPlan wide = PassPlanner.plan(pack, "world0", Caps.typicalBrowser());
        check(wide.maxDrawBuffers() == 5 && wide.problems.isEmpty(), "five buffers where the context has eight: " + wide.problems);
        PassPlan narrow = PassPlanner.plan(pack, "world0", Caps.core());
        check(narrow.problems.stream().anyMatch(s -> s.contains("5 buffers") && s.contains("allows 4")), "five buffers where the context has four: " + narrow.problems);
        check(narrow.problems.stream().anyMatch(s -> s.contains("gl_FragData[4]")), "the translator says so too: " + narrow.problems);
        PassPlan.Pass defaulted = narrow.pass("world0/final");
        check(defaulted.drawBuffers.isEmpty() && !defaulted.drawBuffersDefaulted, "final needs no directive");
    }

    private static void badSettings() {
        PackSource.Memory m = files();
        m.put("shaders.properties", String.join("\n", "size.buffer.colortex0 = wide tall", "flip.composite.nothing = true", ""));
        program(m, "composite", frag(
            "const int colortex0Format = FOO;", "const int colortex1Format = RGBA32UI;", "const vec4 colortex2ClearColor = vec4(vec3(0.0), 1.0);",
            "uniform sampler2D mystery;", "uniform sampler2D colortex0;",
            "/* RENDERTARGETS: 0 */", "void main() { gl_FragData[0] = texture2D(colortex0, uv) + texture2D(mystery, uv); }"));
        program(m, "composite1", frag("const int colortex0Format = RGBA16F;", "/* RENDERTARGETS: 0 */", "void main() { gl_FragData[0] = vec4(1.0); }"));
        program(m, "final", frag("void main() { gl_FragData[0] = vec4(1.0); }"));
        PassPlan plan = PassPlanner.plan(ShaderPack.load(m), "world0", Caps.typicalBrowser());
        check(plan.problems.stream().anyMatch(s -> s.startsWith("colortex0") && s.contains("FOO")), "unknown format: " + plan.problems);
        check(plan.problems.stream().anyMatch(s -> s.startsWith("colortex1") && s.contains("integer")), "integer format");
        check(plan.problems.stream().anyMatch(s -> s.contains("colortex2ClearColor")), "unreadable clear colour");
        check(plan.problems.stream().anyMatch(s -> s.contains("size.buffer.colortex0")), "unreadable size");
        check(plan.problems.stream().anyMatch(s -> s.contains("sampler mystery")), "a sampler nothing provides: " + plan.problems);
        check(plan.problems.stream().anyMatch(s -> s.contains("flip.composite.nothing")), "a flip that names no buffer");
        check(plan.notes.stream().anyMatch(s -> s.contains("colortex0Format is FOO in world0/composite and RGBA16F in world0/composite1")), "two programs disagree: " + plan.notes);
        check(plan.buffer(0).requestedFormat.equals("FOO") && plan.buffer(0).format.equals("RGBA8"), "the first declaration is used and the unknown format falls back");
    }


    // ---- the clamp wrapper ----

    private static void outputClamp() {
        Map<Integer, Integer> lo = new TreeMap<>();
        lo.put(0, -1);
        lo.put(2, 0);
        String src = "#version 300 es\nlayout(location = 0) out vec4 vbv_FragData0;\nvoid remain() {}\nvoid main() { vbv_FragData0 = vec4(2.0); }\n";
        String out = OutputClamp.apply(src, lo);
        check(out != null && out.contains("void vbv_main() { vbv_FragData0 = vec4(2.0); }") && out.contains("void remain() {}"), "main is renamed, other functions are left alone");
        check(out != null && out.split("void main", -1).length == 2 && out.contains("vbv_main();") && out.contains("isnan(x)"), "one new main that calls the old one and removes NaN");
        check(out != null && out.contains("vbv_FragData0 = vec4(vbv_store(vbv_FragData0.x, -1.0)") && out.contains("vbv_FragData2 = vec4(vbv_store(vbv_FragData2.x, 0.0)") && out.contains("vbv_store(vbv_FragData2.w, 0.0)"), "bounds per output");
        check(OutputClamp.apply(src, new TreeMap<>()) == src, "nothing to clamp: the same text");
        check(OutputClamp.apply("void main( void ) {}", lo) != null && OutputClamp.apply("void  main ()\n{}", lo) != null, "spacing variants of main");
        check(OutputClamp.apply("void foo() {}", lo) == null, "no main: null");
        check(OutputClamp.apply("void main();\nvoid main() {}", lo) == null, "a prototype and a definition are not guessed at: null");
    }

    private static void alphaTest() {
        String src = "#version 300 es\nlayout(location = 0) out vec4 vbv_FragData0;\nvoid remain() {}\nvoid main() { vbv_FragData0 = vec4(0.5); }\n";
        String out = AlphaTestInject.apply(src);
        check(out != null && out.contains("void vbv_alpha_main() { vbv_FragData0 = vec4(0.5); }") && out.contains("void remain() {}"), "alpha test: main is renamed, other functions are left alone");
        check(out != null && out.split("void main", -1).length == 2 && out.contains("vbv_alpha_main();") && out.contains("uniform float vbv_alphaRef;"), "alpha test: one new main that calls the old one, the uniform is declared");
        check(out != null && out.contains("if (vbv_alphaRef > 0.0 && vbv_FragData0.a < vbv_alphaRef) discard;"), "alpha test: no discard while the reference is zero");
        check(AlphaTestInject.apply("void main( void ) {}") != null && AlphaTestInject.apply("void  main ()\n{}") != null, "alpha test: spacing variants of main");
        check(AlphaTestInject.apply("void foo() {}") == null && AlphaTestInject.apply("void main();\nvoid main() {}") == null, "alpha test: no main, or a prototype and a definition: null");
        // the two wrappers compose: the clamp wraps the alpha test's main
        Map<Integer, Integer> lo = new TreeMap<>();
        lo.put(0, -1);
        String both = OutputClamp.apply(out, lo);
        check(both != null && both.contains("void vbv_main()") && both.contains("void vbv_alpha_main()") && both.split("void main", -1).length == 2, "alpha test then clamp: three functions, one main");
    }

    // ---- packs from disk ----

    private static PackSource.Memory folder(Path root) throws Exception {
        PackSource.Memory m = new PackSource.Memory();
        Path shaders = root.resolve("shaders");
        try (Stream<Path> walk = Files.walk(shaders)) {
            for (Path p : (Iterable<Path>) walk.filter(Files::isRegularFile)::iterator) {
                m.put(shaders.relativize(p).toString().replace('\\', '/'), Files.readAllBytes(p));
            }
        }
        return m;
    }

    private static void demoPack() throws Exception {
        String dir = System.getProperty("vbv.demopack");
        if (dir == null || dir.isEmpty()) {
            System.out.println("(no demo pack folder given: -Dvbv.demopack=<folder> checks the plan of it)");
            return;
        }
        ShaderPack pack = ShaderPack.load(folder(Paths.get(dir)));
        PassPlan plan = PassPlanner.plan(pack, "world0", Caps.typicalBrowser());
        check(plan.problems.isEmpty(), "demo pack: no problems: " + plan.problems);
        check(ids(plan.passes).equals(Arrays.asList("world0/gbuffers_terrain", "world0/gbuffers_damagedblock", "world0/gbuffers_water",
            "world0/gbuffers_block", "world0/composite", "world0/final")), "demo pack: passes " + ids(plan.passes));
        PassPlan.Pass terrain = plan.pass("world0/gbuffers_terrain");
        check(terrain.drawBuffers.equals(Arrays.asList(0, 1, 2)), "demo pack: terrain writes 0,1,2");
        PassPlan.Pass composite = plan.pass("world0/composite");
        check(composite.reads.equals(Arrays.asList(0, 1, 2)) && composite.otherSamplers.contains("depthtex0"), "demo pack: composite reads " + composite.reads + " " + composite.otherSamplers);
        check(plan.unsuppliedUniforms.isEmpty(), "demo pack: every uniform has a source: " + plan.unsuppliedUniforms);
        check(plan.buffers.size() == 3 && plan.buffers.stream().allMatch(b -> b.format.equals("RGBA8") && b.used), "demo pack: three RGBA8 buffers");
    }

    private static void realPack() throws Exception {
        String path = System.getProperty("vbv.shaderpack");
        if (path == null || path.isEmpty()) {
            System.out.println("(no real pack given: -Dvbv.shaderpack=<zip> checks the plan of it)");
            return;
        }
        ShaderPack pack = ShaderPack.loadZip(Files.readAllBytes(Paths.get(path)));
        int planned = 0;
        for (String dim : new String[] {"world0", "world-1", "world1"}) {
            PassPlan plan = PassPlanner.plan(pack, dim, Caps.typicalBrowser());
            planned++;
            check(plan.problems.isEmpty(), "real pack " + dim + ": no problems: " + plan.problems);
            check(plan.passes.size() > 5 && plan.passes(PassPlan.Kind.FINAL).size() == 1, "real pack " + dim + ": has passes and a final: " + plan.passes.size());
            // the order of a frame
            int last = -1;
            boolean inOrder = true;
            for (PassPlan.Pass p : plan.passes) {
                if (p.kind.ordinal() < last) inOrder = false;
                last = p.kind.ordinal();
            }
            check(inOrder, "real pack " + dim + ": passes are in frame order");
            for (PassPlan.Pass p : plan.passes) {
                check(p.vertex != null && !p.vertex.failed && !p.fragment.failed, "real pack " + p.id + " translates");
                if (p.kind != PassPlan.Kind.FINAL && p.kind != PassPlan.Kind.SHADOW) check(p.drawBuffers.size() <= 5, p.id + " writes at most five buffers");
                for (int r : p.reads) check(plan.buffer(r) != null, p.id + " reads colortex" + r + " which the plan has");
                for (int w : p.drawBuffers) check(plan.buffer(w) != null, p.id + " writes colortex" + w + " which the plan has");
            }
            check(plan.unsuppliedUniforms.size() <= 2, "real pack " + dim + ": few uniforms with no source: " + plan.unsuppliedUniforms);
            check(plan.customUniforms.size() == pack.properties().customUniformCount(), "real pack " + dim + ": custom uniforms counted");
            for (PassPlan.Texture t : plan.textures) check(t.exists, "real pack " + dim + ": texture " + t.path + " is there");
        }
        check(planned == 3, "three dimensions planned");
        PassPlan plan = PassPlanner.plan(pack, "world0", Caps.typicalBrowser());
        // what Complementary Reimagined r5.10 is known to ask for (these follow the pack; another version may differ)
        if (plan.pass("world0/composite4") != null && plan.pass("world0/composite1") != null) {
            check(plan.pass("world0/composite4").scale != null && plan.pass("world0/composite4").scale.factor() == 0.4f, "real pack: composite4 is drawn at 0.4");
            check(plan.pass("world0/composite").drawBuffers.equals(Arrays.asList(7, 1)), "real pack: composite writes 7 and then 1: " + plan.pass("world0/composite").drawBuffers);
            check(plan.passes(PassPlan.Kind.DEFERRED).size() == 1 && plan.passes(PassPlan.Kind.DEFERRED).get(0).program.equals("deferred1"), "real pack: one deferred pass");
            check(plan.buffer(0).format.equals("R11F_G11F_B10F") && plan.buffer(0).mipmap && plan.buffer(1).requestedFormat.equals("RGB8_SNORM") && plan.buffer(1).format.equals("RGBA16F"), "real pack: buffer formats");
            check(plan.maxDrawBuffers() == 5, "real pack: some pass writes five buffers: " + plan.maxDrawBuffers());
            check(plan.unsuppliedUniforms.equals(new java.util.LinkedHashSet<>(Arrays.asList("velocity"))), "real pack: only velocity has no source: " + plan.unsuppliedUniforms);
            check(plan.textures.stream().anyMatch(t -> t.sampler.equals("noisetex") && t.path.endsWith("noise.png")), "real pack: the noise texture");
            check(plan.pass("world0/gbuffers_terrain").clamped.size() == 1 && plan.pass("world0/gbuffers_terrain").clamped.get(2) == -1 && plan.pass("world0/composite").clamped.get(1) == -1,
                "real pack: terrain's colortex4 output and composite's colortex1 output are clamped like SNORM: " + plan.pass("world0/gbuffers_terrain").clamped);
            check(plan.pass("world0/deferred1").otherSamplers.contains("colortex3") && !plan.pass("world0/deferred1").reads.contains(3), "real pack: deferred1 gets its own texture in colortex3");
        }
        System.out.println("real pack: " + plan.passes.size() + " passes, " + plan.buffers.size() + " buffers in world0");
    }
}

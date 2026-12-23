package com.melonman106.vbvclient.shaderpack.plan;

import com.melonman106.vbvclient.shaderpack.GlslTranslator;
import com.melonman106.vbvclient.shaderpack.ShaderProperties;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a shader pack asks the renderer to do for one dimension, worked out from the pack's files and nothing else: the
 * colour buffers (format, clearing, size, mipmaps), the programs in the order they run (with what each one draws into,
 * reads, and how it is scaled, blended and flipped), the textures the pack binds, and the custom uniforms it defines. The
 * game's renderer and the stand-alone test runner both follow this; neither has to read {@code shaders.properties} or the
 * shader text again. Plain data: public fields, no game classes.
 */
public final class PassPlan {
    /** The kinds of pass, in the order they happen in a frame. */
    public enum Kind { PREPARE, SHADOW, GBUFFER, DEFERRED, COMPOSITE, FINAL }

    /** One colour buffer: {@code colortexN}. */
    public static final class Buffer {
        public final int index;
        /** The format the pack asked for (OptiFine name; RGBA8 when it said nothing). */
        public String requestedFormat = BufferFormat.DEFAULT;
        /** The format to create it with on this context. */
        public String format = BufferFormat.DEFAULT;
        /** The formats tried, in order, ending in RGBA8: a runner with another context picks its own first usable one. */
        public List<String> chain = Collections.emptyList();
        /** Empty, or what a substitute format loses. */
        public String lossy = "";
        /** Cleared at the start of every frame. */
        public boolean clear = true;
        /** The clear colour, 4 floats; null when the pack does not say (colortex0 then clears to the fog colour, colortex1 to 1, the rest to 0 as in OptiFine). */
        public float[] clearColor;
        /** The pack asks for mipmaps of this buffer ({@code colortexNMipmapEnabled}). */
        public boolean mipmap;
        /** Size relative to the screen (1 = the screen), when the pack gives none or gives fractions. */
        public float relativeWidth = 1f;
        public float relativeHeight = 1f;
        /** Fixed size in pixels from {@code size.buffer.colortexN}; 0 when the buffer follows the screen. */
        public int fixedWidth;
        public int fixedHeight;
        /** The pack writes it in some program, or reads it, or declares it; false only for a buffer that is named but unused. */
        public boolean used;

        Buffer(int index) {
            this.index = index;
        }

        public String name() {
            return "colortex" + index;
        }
    }

    /** A texture the pack binds to a sampler name. */
    public static final class Texture {
        /** The pack stage it applies to ({@code gbuffers}, {@code composite}, {@code deferred}, ...), or null for all of them. */
        public final String stage;
        public final String sampler;
        /** A path inside the pack's shaders folder, or a game resource such as {@code minecraft:textures/atlas/blocks.png}. */
        public final String path;
        /** The words after the path (type, format, size), as written. */
        public final List<String> args;
        /** The path is a game resource (it has a namespace), not a file of the pack. */
        public final boolean game;
        /** The pack file exists (always true for a game resource). */
        public final boolean exists;

        Texture(String stage, String sampler, String path, List<String> args, boolean game, boolean exists) {
            this.stage = stage;
            this.sampler = sampler;
            this.path = path;
            this.args = Collections.unmodifiableList(args);
            this.game = game;
            this.exists = exists;
        }
    }

    /** A {@code uniform.float.NAME = expression} line (or {@code variable.}): the game has to evaluate the expression every frame. */
    public static final class CustomUniform {
        public final String name;
        public final String type;
        public final String expression;
        /** A {@code variable.}: a named part of other expressions, not a uniform of the programs. */
        public final boolean variable;

        CustomUniform(String name, String type, String expression, boolean variable) {
            this.name = name;
            this.type = type;
            this.expression = expression;
            this.variable = variable;
        }
    }

    /** One program run. */
    public static final class Pass {
        /** {@code dimension/requested}, for example {@code world0/composite1}. */
        public final String id;
        public final Kind kind;
        /** The name the pipeline asks for ({@code gbuffers_water}). */
        public final String requested;
        /** The program whose files are used (the requested one, or what it falls back to). */
        public final String program;
        public final String vertexPath;
        public final String fragmentPath;
        /** The colour buffers it writes, in output order; empty for {@code final}, which writes the screen. */
        public List<Integer> drawBuffers = Collections.emptyList();
        /** True when the pack did not say and the default (colortex0) was used. */
        public boolean drawBuffersDefaulted;
        /** The outputs the fragment shader writes ({@code gl_FragData[n]}). */
        public Set<Integer> outputs = Collections.emptySet();
        /** The colour buffers it reads, by number (a sampler used in the code; one the pack binds a texture to, by {@code texture.STAGE.NAME}, is in {@link #otherSamplers}). */
        public List<Integer> reads = Collections.emptyList();
        /** The other samplers it uses (depth, shadow, noise, atlas, ...), by name. */
        public List<String> otherSamplers = Collections.emptyList();
        /** Buffers whose mipmaps have to be made before the pass (asked for by the pack and read by this program). */
        public List<Integer> mipmapBefore = Collections.emptyList();
        /** Drawn at a fraction of the screen ({@code scale.PROGRAM}); null for full size. */
        public ShaderProperties.Scale scale;
        /** {@code flip.PROGRAM.BUFFER}: buffer number to value; empty when the pack does not say. */
        public Map<Integer, Boolean> flips = Collections.emptyMap();
        /** {@code blend.PROGRAM}; null when not set. */
        public ShaderProperties.Blend blend;
        /** {@code blend.PROGRAM.BUFFER}, by buffer number. */
        public Map<Integer, ShaderProperties.Blend> bufferBlends = Collections.emptyMap();
        public ShaderProperties.AlphaTest alphaTest;
        /** The textures the pack binds for this pass (noise and the like). */
        public List<Texture> textures = Collections.emptyList();
        /** Uniforms the pack's code declares, name to type, samplers left out. */
        public Map<String, String> uniforms = Collections.emptyMap();
        /** The declared uniforms nobody supplies: not in the catalogue, not a custom uniform, no initial value in the code. */
        public List<String> unsupplied = Collections.emptyList();
        /** The translated programs (null when the plan was made without translating). */
        public GlslTranslator.Result vertex;
        public GlslTranslator.Result fragment;
        /**
         * Outputs that go to a half-float buffer standing in for a normalised one (output index to the lowest value the original
         * could hold, -1 or 0): what is written to them has to be clamped, see {@link OutputClamp}. Empty when none.
         */
        public Map<Integer, Integer> clamped = Collections.emptyMap();
        /** The fragment program to compile: {@code fragment.text} with the alpha test (geometry programs) and the clamps of {@link #clamped} added. Null without translating. */
        public String fragmentText;
        /** True when {@link #fragmentText} has the {@code vbv_alphaRef} test of {@link AlphaTestInject}; the runtime then sets that uniform. */
        public boolean alphaTestInjected;

        Pass(String id, Kind kind, String requested, String program, String vertexPath, String fragmentPath) {
            this.id = id;
            this.kind = kind;
            this.requested = requested;
            this.program = program;
            this.vertexPath = vertexPath;
            this.fragmentPath = fragmentPath;
        }
    }

    public final String dimension;
    public final Caps caps;
    public final List<Buffer> buffers = new ArrayList<>();
    public final List<Pass> passes = new ArrayList<>();
    public final List<Texture> textures = new ArrayList<>();
    public final List<CustomUniform> customUniforms = new ArrayList<>();
    /** Every {@code const} setting found in the programs of the dimension, by name (first one wins; differing values are reported). */
    public final Map<String, String> constants = new LinkedHashMap<>();
    /** Whole-pack switches from {@code shaders.properties} that the renderer reads (oldLighting, vignette, sun, moon, ...). */
    public final Map<String, String> settings = new LinkedHashMap<>();
    /** The names of every uniform that no pass gets a value for. */
    public final Set<String> unsuppliedUniforms = new LinkedHashSet<>();
    /** Things the plan could not do or that do not fit together. */
    public final List<String> problems = new ArrayList<>();
    /** Things worth knowing that are not wrong (a substituted buffer format, a defaulted draw buffer list). */
    public final List<String> notes = new ArrayList<>();

    PassPlan(String dimension, Caps caps) {
        this.dimension = dimension;
        this.caps = caps;
    }

    /** The buffer with this number, or null. */
    public Buffer buffer(int index) {
        for (Buffer b : buffers) if (b.index == index) return b;
        return null;
    }

    /** The pass with this id, or null. */
    public Pass pass(String id) {
        for (Pass p : passes) if (p.id.equals(id)) return p;
        return null;
    }

    /** The passes of one kind, in order. */
    public List<Pass> passes(Kind kind) {
        List<Pass> out = new ArrayList<>();
        for (Pass p : passes) if (p.kind == kind) out.add(p);
        return out;
    }

    /** The most draw buffers any pass writes at once. */
    public int maxDrawBuffers() {
        int n = 0;
        for (Pass p : passes) n = Math.max(n, p.drawBuffers.size());
        return n;
    }
}

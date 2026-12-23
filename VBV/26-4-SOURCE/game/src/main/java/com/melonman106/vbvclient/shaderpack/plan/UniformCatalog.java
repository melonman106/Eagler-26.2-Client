package com.melonman106.vbvclient.shaderpack.plan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The uniforms and samplers a program may use that the game (not the pack) has to supply, by name, with their GLSL type:
 * the list from the OptiFine documentation that matters for a modern pack, plus the few Iris additions packs rely on. A
 * name that a pack declares and that is neither here, nor a custom uniform ({@code uniform.float.NAME = ...} in
 * {@code shaders.properties}), nor a sampler below, nor given a value by the pack itself, gets no value from the game. No
 * game classes.
 */
public final class UniformCatalog {
    private UniformCatalog() {}

    private static final Map<String, String> UNIFORMS = new LinkedHashMap<>();

    private static void add(String type, String... names) {
        for (String n : names) UNIFORMS.put(n, type);
    }

    static {
        // matrices
        add("mat4", "gbufferModelView", "gbufferModelViewInverse", "gbufferPreviousModelView", "gbufferProjection",
            "gbufferProjectionInverse", "gbufferPreviousProjection", "shadowModelView", "shadowModelViewInverse", "shadowProjection",
            "shadowProjectionInverse", "gbufferPreviousProjectionInverse", "gbufferPreviousModelViewInverse");
        // camera and view
        add("vec3", "cameraPosition", "previousCameraPosition", "cameraPositionFract", "previousCameraPositionFract", "eyePosition",
            "relativeEyePosition", "playerLookVector", "velocity", "sunPosition", "moonPosition", "shadowLightPosition", "upPosition");
        add("ivec3", "cameraPositionInt", "previousCameraPositionInt");
        add("float", "near", "far", "viewWidth", "viewHeight", "aspectRatio", "centerDepthSmooth", "eyeAltitude", "screenBrightness");
        add("ivec2", "eyeBrightness", "eyeBrightnessSmooth", "atlasSize", "terrainTextureSize");
        add("int", "terrainIconSize", "hideGUI");
        // time and weather
        add("int", "worldTime", "worldDay", "moonPhase", "frameCounter");
        add("float", "frameTime", "frameTimeCounter", "sunAngle", "shadowAngle", "rainStrength", "wetness", "thunderStrength");
        // sky and fog
        add("vec3", "skyColor", "fogColor");
        add("int", "fogMode", "fogShape");
        add("float", "fogDensity", "fogStart", "fogEnd", "cloudHeight");
        add("bool", "heavyFog");
        // Distant Horizons / Voxy (0: not installed) and the End's flash (the runtime sends no flash)
        add("int", "dhRenderDistance", "vxRenderDistance");
        add("vec3", "endFlashPosition");
        add("float", "endFlashIntensity");
        // the player
        add("int", "isEyeInWater", "heldItemId", "heldItemId2", "heldBlockLightValue", "heldBlockLightValue2");
        add("float", "nightVision", "blindness", "darknessFactor", "darknessLightFactor", "playerMood");
        add("bool", "isElytraFlying", "isRightHanded");
        // what is being drawn
        add("int", "entityId", "blockEntityId", "currentRenderedItemId", "renderStage", "instanceId");
        add("vec4", "entityColor", "lightningBoltPosition");
        // the dimension (the Overworld's values are handed over: hasSkylight true, hasCeiling false, ambientLight 0)
        add("bool", "hasSkylight", "hasCeiling");
        add("float", "ambientLight");
        // biome (Iris and newer OptiFine)
        add("int", "biome", "biome_category", "biome_precipitation");
        add("float", "temperature", "rainfall");
    }

    /** The type of a uniform the game supplies; null when the name is not in the catalogue. */
    public static String type(String name) {
        return UNIFORMS.get(name);
    }

    public static Map<String, String> all() {
        return Collections.unmodifiableMap(UNIFORMS);
    }

    // ---- samplers ----

    /** What a sampler name stands for. */
    public enum SamplerKind { COLOR_BUFFER, DEPTH, SHADOW_DEPTH, SHADOW_COLOR, NOISE, ATLAS, LIGHTMAP, NORMALS, SPECULAR, CUSTOM }

    /** A sampler name's meaning: the kind and, for a colour buffer or shadow texture, the index. */
    public static final class Sampler {
        public final String name;
        public final SamplerKind kind;
        public final int index;

        Sampler(String name, SamplerKind kind, int index) {
            this.name = name;
            this.kind = kind;
            this.index = index;
        }
    }

    private static final Pattern COLORTEX = Pattern.compile("colortex(\\d{1,2})");
    private static final Pattern GAUX = Pattern.compile("gaux([1-4])");
    private static final Pattern DEPTHTEX = Pattern.compile("depthtex([0-2])");
    private static final Pattern SHADOWTEX = Pattern.compile("shadowtex([0-1])");
    private static final Pattern SHADOWCOLOR = Pattern.compile("shadowcolor([0-1])?");

    /** The highest colour buffer number a pack may use (OptiFine has 16; Iris-style packs, and Complementary, go higher). */
    public static final int MAX_COLOR_BUFFERS = 32;

    /**
     * What a sampler name stands for, or null when it is not one the game owns ({@link SamplerKind#CUSTOM} is for names the
     * pack binds itself with {@code texture.*}; this method cannot tell, so it returns null for them).
     */
    public static Sampler sampler(String name) {
        Matcher m = COLORTEX.matcher(name);
        if (m.matches()) {
            int i = Integer.parseInt(m.group(1));
            return i < MAX_COLOR_BUFFERS ? new Sampler(name, SamplerKind.COLOR_BUFFER, i) : null;
        }
        switch (name) {
            case "gcolor": return new Sampler(name, SamplerKind.COLOR_BUFFER, 0);
            case "gdepth": return new Sampler(name, SamplerKind.COLOR_BUFFER, 1);
            case "gnormal": return new Sampler(name, SamplerKind.COLOR_BUFFER, 2);
            case "composite": return new Sampler(name, SamplerKind.COLOR_BUFFER, 3);
            case "gdepthtex": return new Sampler(name, SamplerKind.DEPTH, 0);
            case "shadow": return new Sampler(name, SamplerKind.SHADOW_DEPTH, 0);
            case "watershadow": return new Sampler(name, SamplerKind.SHADOW_DEPTH, 1);
            case "noisetex": return new Sampler(name, SamplerKind.NOISE, 0);
            case "tex": case "texture": case "vbv_v_texture": case "gtexture": return new Sampler(name, SamplerKind.ATLAS, 0);
            case "lightmap": return new Sampler(name, SamplerKind.LIGHTMAP, 0);
            case "normals": return new Sampler(name, SamplerKind.NORMALS, 0);
            case "specular": return new Sampler(name, SamplerKind.SPECULAR, 0);
            default: break;
        }
        m = GAUX.matcher(name);
        if (m.matches()) return new Sampler(name, SamplerKind.COLOR_BUFFER, 3 + Integer.parseInt(m.group(1)));
        m = DEPTHTEX.matcher(name);
        if (m.matches()) return new Sampler(name, SamplerKind.DEPTH, Integer.parseInt(m.group(1)));
        m = SHADOWTEX.matcher(name);
        if (m.matches()) return new Sampler(name, SamplerKind.SHADOW_DEPTH, Integer.parseInt(m.group(1)));
        m = SHADOWCOLOR.matcher(name);
        if (m.matches()) return new Sampler(name, SamplerKind.SHADOW_COLOR, m.group(1) == null ? 0 : Integer.parseInt(m.group(1)));
        return null;
    }

    /** The colour buffer a sampler name reads (colortexN, gcolor, gaux1...), or -1. */
    public static int colorBuffer(String name) {
        Sampler s = sampler(name);
        return s != null && s.kind == SamplerKind.COLOR_BUFFER ? s.index : -1;
    }

    /** All uniform type names of the catalogue in a list, for tests. */
    public static List<String> names() {
        return new ArrayList<>(UNIFORMS.keySet());
    }
}

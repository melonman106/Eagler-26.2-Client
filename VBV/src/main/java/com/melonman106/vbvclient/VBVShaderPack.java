package com.melonman106.vbvclient;

import com.melonman106.vbvclient.mods.ModFiles;
import com.melonman106.vbvclient.mods.ModPlatform;
import com.melonman106.vbvclient.shaderpack.FrameBlob;
import com.melonman106.vbvclient.shaderpack.PackBundle;
import com.melonman106.vbvclient.shaderpack.ShaderPack;
import com.melonman106.vbvclient.shaderpack.plan.Caps;
import com.melonman106.vbvclient.shaderpack.plan.PassPlan;
import com.melonman106.vbvclient.shaderpack.plan.PassPlanner;
import com.mojang.blaze3d.IndexType;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import org.joml.Matrix4f;
import org.teavm.jso.JSObject;
import org.teavm.jso.typedarrays.Int8Array;

/**
 * OptiFine-format shader packs: the part of the game. A pack the player chose (see {@link VBVShaderPackScreen}) is read from the browser
 * storage, translated and planned by the plain-Java code in {@code shaderpack/}, and handed to the page's runtime (assets/vbvclient/shaderpack,
 * see docs/shader-packs.md). Every frame this class gives the runtime the terrain the game has just prepared
 * ({@link VBVShaderPackFeed}) and the state of the frame, and the pack's picture of the terrain ends up in the game's main target, in place
 * of the game's own drawing of the terrain.
 *
 * <p>Whenever anything is not right (no world, another dimension, the camera under water, programs still compiling, any failure) the game
 * draws the terrain itself, exactly as it does with no pack. A failure switches the pack off until the player chooses it again, and a start
 * that never finished (the page or the game stopped in the middle of it) is noticed on the next start and the pack is left off.</p>
 *
 * <p>What this does not do yet is in docs/shader-packs.md: entities, the hand, particles, weather and clouds are the game's, the sky is the
 * pack's own (its sky program, no sun, moon or stars quads yet), and block ids are not fed.</p>
 */
public final class VBVShaderPack {
    private VBVShaderPack() {}

    public enum State { OFF, LOADING, COMPILING, RUNNING, FAILED }

    /** What the debug view can show instead of the pack's final picture ("" is the final picture). */
    public static final String[] DEBUG_VIEWS = {"", "colortex0", "colortex1", "colortex2", "colortex3", "depth", "shadowcolor0", "shadowdepth"};

    private static final String PACK_FOLDER = "shaderpacks";
    private static final String KEY_NAME = "shaderpack.name";
    private static final String KEY_DEBUG = "shaderpack.debug";
    /** "0" when the player switched the shadow maps off (anything else, or nothing stored, is on). */
    private static final String KEY_SHADOWS = "shaderpack.shadows";
    /** "0" when the player switched the pack's own sky off (anything else, or nothing stored, is on). */
    private static final String KEY_SKY = "shaderpack.sky";
    /** Set while a start is in progress and until the first picture has been drawn. */
    private static final String KEY_GUARD = "shaderpack.guard";
    /** Saved option overrides of one pack, one {@code NAME=value} per line. */
    private static final String KEY_OPTIONS_PREFIX = "shaderpack.options.";
    private static final String[] RUNTIME_FILES = {"math.js", "expr.js", "runtime.js", "game.js", "hook.js"};
    private static final float NEAR = 0.05F;
    /** Reused between frames: the page copies what it needs while run() is on the stack, so no per-frame arrays or matrices are made. */
    private static final double[] HEADER = new double[FrameBlob.HEADER];
    private static final float[] MATRIX_SCRATCH = new float[16];
    /** One block buffer reused every frame instead of allocating the header and draw table again. */
    private static byte[] frameBlock = new byte[0];
    private static final Matrix4f VIEW_MATRIX = new Matrix4f();
    private static final Matrix4f VIEW_PRE = new Matrix4f();

    private static boolean configRead;
    private static String selected = "";
    private static String debugView = "";
    private static boolean shadowsOn = true;
    private static boolean skyOn = true;
    /** How far the pack's shadow maps reach in blocks, from the page (0 when it has no shadow program); read once the pack is built. */
    private static int pageShadowRange;
    private static State state = State.OFF;
    private static String failure = "";
    private static String lastSkip = "";
    private static boolean drewThisFrame;
    private static long frameCounter;
    private static long lastFrameNanos;
    private static float wetness;
    private static boolean guardCleared = true;
    private static String lastSummary = "";
    /** 1 for the page, -1 for another realm, 0 not asked yet. */
    private static int pageRealm;

    // ------------------------------------------------------------------------------------------------ choice

    private static void readConfig() {
        if (configRead) return;
        configRead = true;
        selected = VBVConfigStore.readString(KEY_NAME, "");
        debugView = VBVConfigStore.readString(KEY_DEBUG, "");
        shadowsOn = !"0".equals(VBVConfigStore.readString(KEY_SHADOWS, "1"));
        skyOn = !"0".equals(VBVConfigStore.readString(KEY_SKY, "1"));
        if (!selected.isEmpty() && "1".equals(VBVConfigStore.readString(KEY_GUARD, "0"))) {
            // the last start of this pack did not get as far as drawing: the game or the page stopped in the middle of it
            failure = "'" + selected + "' was switched off: the game stopped while it was starting the last time. Choose it again to retry.";
            state = State.FAILED;
            VBVConfigStore.writeString(KEY_GUARD, "0");
        }
    }

    /** The name of the chosen pack file ("" when none). */
    public static String selectedName() {
        readConfig();
        return selected;
    }

    /** Chooses a pack by file name ("" for none). Starts over: the pack is read again, and a failure is forgotten. */
    public static void select(String name) {
        readConfig();
        selected = name == null ? "" : name;
        VBVConfigStore.writeString(KEY_NAME, selected);
        VBVConfigStore.writeString(KEY_GUARD, "0");
        reset();
    }

    public static String debugView() {
        readConfig();
        return debugView;
    }

    public static void cycleDebugView() {
        readConfig();
        int i = 0;
        for (int k = 0; k < DEBUG_VIEWS.length; k++) if (DEBUG_VIEWS[k].equals(debugView)) i = k;
        debugView = DEBUG_VIEWS[(i + 1) % DEBUG_VIEWS.length];
        VBVConfigStore.writeString(KEY_DEBUG, debugView);
    }

    /** Whether the shadow maps are drawn (the pack's own shadow program, when it has one). On unless the player switched them off. */
    public static boolean shadowsEnabled() {
        readConfig();
        return shadowsOn;
    }

    /** Switches the shadow maps on or off. Off saves the (large) cost of drawing the terrain a second time; the pack then sees no shadows. */
    public static void toggleShadows() {
        readConfig();
        shadowsOn = !shadowsOn;
        VBVConfigStore.writeString(KEY_SHADOWS, shadowsOn ? "1" : "0");
        applyShadowRange();
    }

    /** Whether the pack draws its own sky (through its sky program, or a plain one when it has none). On unless the player switched it off. */
    public static boolean skyEnabled() {
        readConfig();
        return skyOn;
    }

    /** Switches the pack's own sky on or off. Off leaves the sky to the game, as before the sky was drawn through the pack. */
    public static void toggleSky() {
        readConfig();
        skyOn = !skyOn;
        VBVConfigStore.writeString(KEY_SKY, skyOn ? "1" : "0");
    }

    /** Tells the game-side capture how far to look for shadow casters: the pack's reach when shadows are on, else nothing. */
    private static void applyShadowRange() {
        VBVShaderPackFeed.setShadowRange(shadowsOn && state != State.OFF && state != State.FAILED && state != State.LOADING ? pageShadowRange : 0);
    }

    private static void reset() {
        if (state != State.OFF) {
            try {
                VBVShaderPackJs.dispose();
            } catch (Throwable ignored) {
                // the page side may not be loaded
            }
            VBVGlBridge bridge = VBVGlBridge.get();
            if (bridge != null) bridge.engineStateChanged();
        }
        state = State.OFF;
        failure = "";
        lastSkip = "";
        lastSummary = "";
        drewThisFrame = false;
        guardCleared = true;
        pageShadowRange = 0;
        applyShadowRange();
    }

    // ------------------------------------------------------------------------------------------------ storage

    /** The packs in the browser storage, by file name. */
    public static List<String> installed() {
        ModFiles files = files();
        if (files == null) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        for (String name : files.list(PACK_FOLDER)) {
            if (name.toLowerCase(Locale.ROOT).endsWith(".zip")) out.add(name);
        }
        Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    /**
     * Keeps a pack the player chose. Returns the file name it was stored under, or null with {@code problem[0]} set. The pack is read
     * once here so that a file that is no shader pack is refused now and not when the game starts it.
     */
    public static String importPack(String fileName, byte[] zip, String[] problem) {
        ModFiles files = files();
        if (files == null) {
            problem[0] = "The browser storage is not available.";
            return null;
        }
        if (zip == null || zip.length == 0) {
            problem[0] = "The file is empty.";
            return null;
        }
        try {
            ShaderPack.loadZip(zip);
        } catch (Throwable t) {
            problem[0] = "This is not a shader pack that can be read: " + t.getMessage();
            return null;
        }
        String name = safeName(fileName);
        if (!files.write(PACK_FOLDER + "/" + name, zip)) {
            problem[0] = "The pack could not be stored.";
            return null;
        }
        return name;
    }

    public static void remove(String name) {
        ModFiles files = files();
        if (files != null && name != null) files.delete(PACK_FOLDER + "/" + name);
        if (name != null && name.equals(selectedName())) select("");
    }

    /** Reads a pack from the browser storage with the player's saved options applied, or null when it cannot be read. */
    public static ShaderPack readPack(String name) {
        ModFiles files = files();
        if (files == null || name == null || name.isEmpty()) return null;
        try {
            byte[] zip = files.read(PACK_FOLDER + "/" + name);
            return zip == null ? null : loadPack(name, zip);
        } catch (Throwable t) {
            return null;
        }
    }

    private static ShaderPack loadPack(String name, byte[] zip) {
        ShaderPack pack = ShaderPack.loadZip(zip);
        pack.options.load(savedOptions(name));
        return pack;
    }

    /** The saved option overrides of a pack, by option name. */
    public static Map<String, String> savedOptions(String packName) {
        Map<String, String> out = new LinkedHashMap<>();
        if (packName == null || packName.isEmpty()) return out;
        String raw = VBVConfigStore.readString(KEY_OPTIONS_PREFIX + packName, "");
        for (String line : raw.split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0) out.put(line.substring(0, eq), line.substring(eq + 1));
        }
        return out;
    }

    /** Saves the option overrides of a pack; an empty map clears them. */
    public static void saveOptions(String packName, Map<String, String> overrides) {
        if (packName == null || packName.isEmpty()) return;
        StringBuilder raw = new StringBuilder();
        if (overrides != null) {
            for (Map.Entry<String, String> e : overrides.entrySet()) {
                if (e.getKey() == null || e.getValue() == null) continue;
                String value = e.getValue().replace("\r", " ").replace("\n", " ");
                raw.append(e.getKey()).append('=').append(value).append('\n');
            }
        }
        VBVConfigStore.writeString(KEY_OPTIONS_PREFIX + packName, raw.toString());
    }

    static String safeName(String fileName) {
        String n = fileName == null ? "" : fileName;
        int slash = Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\'));
        if (slash >= 0) n = n.substring(slash + 1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            sb.append(Character.isLetterOrDigit(c) || c == '.' || c == '_' || c == '-' || c == '+' || c == ' ' ? c : '_');
        }
        String out = sb.toString().trim();
        if (out.isEmpty() || out.startsWith(".")) out = "shaderpack" + out;
        if (!out.toLowerCase(Locale.ROOT).endsWith(".zip")) out += ".zip";
        return out;
    }

    private static ModFiles files() {
        return isPage() ? ModPlatform.files() : null;
    }

    // ------------------------------------------------------------------------------------------------ status, for the screen

    public static State state() {
        readConfig();
        return state;
    }

    /** One line saying what the pack is doing. */
    public static String statusLine() {
        readConfig();
        if (selected.isEmpty()) return "No shader pack chosen.";
        switch (state) {
            case FAILED:
                return "Off: " + failure;
            case LOADING:
                return "Loading '" + selected + "'...";
            case COMPILING:
                return "Compiling the programs of '" + selected + "'" + (lastSkip.isEmpty() ? "" : " (" + lastSkip + ")");
            case RUNNING:
                return "Running '" + selected + "': " + lastSummary;
            default:
                return "'" + selected + "' starts when you are in a world.";
        }
    }

    /** What the runtime has to say about the pack (programs that did not compile and the like), or "". */
    public static String problems() {
        if (state == State.OFF || state == State.LOADING) return "";
        try {
            return VBVShaderPackJs.problems();
        } catch (Throwable t) {
            return "";
        }
    }

    // ------------------------------------------------------------------------------------------------ the frame

    /**
     * Called at the start of the game's preparation of a frame's chunk draws (through {@link VBVShaderPackFeed#beginDraws()}).
     * True when the frame's draws are worth keeping for the pack.
     */
    static boolean wantsDraws() {
        drewThisFrame = false;
        readConfig();
        if (selected.isEmpty() || state == State.FAILED) return false;
        return VBVGlBridge.get() != null && isPage();
    }

    /** Whether this is the page (and not the integrated server's worker); asked once, it cannot change. */
    private static boolean isPage() {
        if (pageRealm == 0) pageRealm = ModPlatform.realm() == ModPlatform.Realm.PAGE ? 1 : -1;
        return pageRealm > 0;
    }

    /** True when the pack drew this frame's terrain, translucent parts included: the game must not draw them again. */
    public static boolean drewTerrain() {
        return drewThisFrame;
    }

    /**
     * Called in place of the game's drawing of the opaque terrain (patched in). Returns true when the pack drew the terrain, all of it,
     * into the main target; false when the game has to draw it as it always does.
     */
    public static boolean renderTerrain(LevelRenderState levelState, ChunkSectionsToRender sections) {
        drewThisFrame = false;
        if (!wantsDraws()) return false;
        drewThisFrame = false;
        try {
            return drive(levelState, sections);
        } catch (Throwable t) {
            fail("an error stopped it: " + t);
            return false;
        }
    }

    /** A frame the pack may draw: a world is showing (not the panorama), it is the Overworld, and the camera is in air or water (not lava or snow). */
    private static boolean isPackFrame(ClientLevel level, CameraRenderState cam) {
        if (level == null || !cam.initialized || cam.isPanoramicMode) return false;
        // the pack is the overworld's; the other dimensions, and the camera in lava or powder snow, are the game's for now.
        // Under water the pack draws the terrain and the water layer, and reads isEyeInWater = 1.
        if (level.dimension() != Level.OVERWORLD) return false;
        return cam.fogType == net.minecraft.world.level.material.FogType.NONE
            || cam.fogType == net.minecraft.world.level.material.FogType.WATER;
    }

    /**
     * How far from the camera (blocks) the game should report shadow casters this frame; 0 unless the pack is running with a shadow
     * program, Shadows is on, and this is a frame the pack would draw (so the other dimensions and the water do not pay for the scan).
     * Called by the patched level renderer.
     */
    public static int shadowRange(LevelRenderState levelState) {
        int range = VBVShaderPackFeed.shadowRange();
        if (range <= 0) return 0;
        return isPackFrame(Minecraft.getInstance().level, levelState.cameraRenderState) ? range : 0;
    }

    private static boolean drive(LevelRenderState levelState, ChunkSectionsToRender sections) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        CameraRenderState cam = levelState.cameraRenderState;
        if (!isPackFrame(level, cam)) return false;
        if (!advance()) return false;
        if (VBVShaderPackFeed.unsupportedFormat()) {
            fail("the game's terrain vertices are not the kind the pack runtime reads");
            return false;
        }
        if (!VBVShaderPackFeed.usable()) return false;
        VBVGlBridge bridge = VBVGlBridge.get();

        RenderTarget main = mc.gameRenderer.mainRenderTarget();
        GpuTexture colorTexture = main.getColorTexture();
        GpuTexture depthTexture = main.getDepthTexture();
        GpuTextureView atlasView = sections.textureView();
        GpuTextureView lightView = mc.gameRenderer.lightmap();
        JSObject color = colorTexture == null ? null : bridge.texture(colorTexture);
        JSObject depth = depthTexture == null ? null : bridge.texture(depthTexture);
        JSObject atlas = bridge.texture(atlasView.texture());
        JSObject lightmap = lightView == null ? null : bridge.texture(lightView.texture());
        if (color == null || depth == null || atlas == null || lightmap == null) {
            fail("the game's textures are not WebGL textures this can read");
            return false;
        }

        GpuBuffer defaultIndexBuffer = null;
        IndexType defaultIndexType = null;
        // the shadow draws can reach sections the picture does not, so the shared quad indices must be long enough for those too
        int indicesNeeded = Math.max(sections.maxIndicesRequired(), VBVShaderPackFeed.maxDefaultIndices());
        if (indicesNeeded > 0) {
            RenderSystem.AutoStorageIndexBuffer quads = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
            defaultIndexBuffer = quads.getBuffer(indicesNeeded);
            defaultIndexType = quads.type();
        }
        int n = VBVShaderPackFeed.build(bridge, defaultIndexBuffer, defaultIndexType, cam.pos.x, cam.pos.y, cam.pos.z);
        if (n < 0) {
            fail("the game's buffers are not WebGL buffers this can read");
            return false;
        }

        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        long now = System.nanoTime();
        float dt = lastFrameNanos == 0 ? 1.0F / 60.0F : Math.max(0.001F, Math.min(0.25F, (now - lastFrameNanos) / 1.0e9F));
        lastFrameNanos = now;

        double[] header = HEADER;
        Matrix4f proj = cam.projectionMatrix;
        VIEW_MATRIX.set(cam.viewRotationMatrix);
        Matrix4f drawn = VBVShaderPackFeed.levelProjection();
        if (drawn != null) {
            // the game draws with the projection after its camera bobbing and nausea (projection * M): M belongs to the view, where the
            // pack applies it, and the projection stays the plain one the pack and the depth conversion expect
            VIEW_PRE.set(proj).invert().mul(drawn);
            VIEW_MATRIX.set(VIEW_PRE.mul(VIEW_MATRIX));
        }
        float[] tmp = MATRIX_SCRATCH;
        VIEW_MATRIX.get(tmp);
        for (int i = 0; i < 16; i++) header[FrameBlob.VIEW + i] = tmp[i];
        proj.get(tmp);
        for (int i = 0; i < 16; i++) header[FrameBlob.GAME_PROJ + i] = tmp[i];
        header[FrameBlob.CAM_X] = cam.pos.x;
        header[FrameBlob.CAM_Y] = cam.pos.y;
        header[FrameBlob.CAM_Z] = cam.pos.z;
        header[FrameBlob.FOV] = Math.toDegrees(2.0 * Math.atan(1.0 / proj.m11()));
        header[FrameBlob.NEAR] = NEAR;
        header[FrameBlob.FAR] = cam.depthFar;
        header[FrameBlob.DAY_TIME] = Math.floorMod(level.getOverworldClockTime(), 24000L) + partial;
        header[FrameBlob.WORLD_DAY] = Math.floorDiv(level.getOverworldClockTime(), 24000L);
        float rain = level.getRainLevel(partial);
        wetness += (rain - wetness) * Math.min(1.0F, dt * (rain > wetness ? 0.5F : 0.1F));
        header[FrameBlob.RAIN] = rain;
        header[FrameBlob.THUNDER] = level.getThunderLevel(partial);
        header[FrameBlob.WETNESS] = wetness;
        int sky = levelState.skyRenderState.skyColor;
        header[FrameBlob.SKY_R] = ((sky >> 16) & 255) / 255.0;
        header[FrameBlob.SKY_G] = ((sky >> 8) & 255) / 255.0;
        header[FrameBlob.SKY_B] = (sky & 255) / 255.0;
        header[FrameBlob.FOG_R] = cam.fogData.color.x();
        header[FrameBlob.FOG_G] = cam.fogData.color.y();
        header[FrameBlob.FOG_B] = cam.fogData.color.z();
        header[FrameBlob.EYE_BLOCK] = level.getBrightness(LightLayer.BLOCK, cam.blockPos) * 16;
        header[FrameBlob.EYE_SKY] = level.getBrightness(LightLayer.SKY, cam.blockPos) * 16;
        header[FrameBlob.WIDTH] = main.width;
        header[FrameBlob.HEIGHT] = main.height;
        header[FrameBlob.FRAME] = frameCounter++;
        header[FrameBlob.DT] = dt;
        header[FrameBlob.ATLAS_W] = atlasView.texture().getWidth(0);
        header[FrameBlob.ATLAS_H] = atlasView.texture().getHeight(0);
        header[FrameBlob.TILE] = 16;
        header[FrameBlob.ATLAS_MIP] = atlasView.texture().getMipLevels() > 1 ? 1 : 0;
        header[FrameBlob.SHADOW_FROM] = VBVShaderPackFeed.shadowFrom();
        header[FrameBlob.SKY] = skyOn ? 1 : 0;
        net.minecraft.world.level.material.FogType fluid = cam.fogType;
        header[FrameBlob.IN_WATER] = fluid == net.minecraft.world.level.material.FogType.WATER ? 1
            : fluid == net.minecraft.world.level.material.FogType.LAVA ? 2
            : fluid == net.minecraft.world.level.material.FogType.POWDER_SNOW ? 3 : 0;

        int blockSize = FrameBlob.size(n);
        if (frameBlock.length < blockSize) frameBlock = new byte[blockSize];
        FrameBlob.encodeInto(header, n, VBVShaderPackFeed.outInts(), VBVShaderPackFeed.outFloats(), frameBlock);
        byte[] block = frameBlock;
        String result;
        try {
            result = VBVShaderPackJs.run(Int8Array.fromJavaArray(block), atlas, lightmap, color, depth, debugView);
        } finally {
            // whatever the pack did, the engine must not trust what it thought was set
            bridge.engineStateChanged();
        }
        if (result.equals("ok")) {
            if (state != State.RUNNING) state = State.RUNNING;
            if (!guardCleared) {
                guardCleared = true;
                VBVConfigStore.writeString(KEY_GUARD, "0");
            }
            lastSummary = VBVShaderPackJs.summary();
            if (VBVShaderPackFeed.shadowsTruncated()) lastSummary += " (the farthest shadow casters were left out: too many)";
            lastSkip = "";
            drewThisFrame = true;
            return true;
        }
        if (result.startsWith("skip")) {
            lastSkip = result.length() > 6 ? result.substring(6) : result;
            if (state == State.RUNNING) state = State.COMPILING;
            lastSummary = VBVShaderPackJs.summary();
            return false;
        }
        fail(result.startsWith("error: ") ? result.substring(7) : result);
        return false;
    }

    /** Gets the pack as far as it can be driven. True when frames can be run through it. */
    private static boolean advance() {
        switch (state) {
            case OFF:
                start();
                return false;
            case LOADING: {
                String status = VBVShaderPackJs.status();
                if (status.equals("failed")) {
                    fail(VBVShaderPackJs.message());
                } else if (status.equals("decoded")) {
                    VBVGlBridge bridge = VBVGlBridge.get();
                    String error = VBVShaderPackJs.build();
                    // making the runtime changes a good deal of the context's state
                    bridge.engineStateChanged();
                    if (!error.isEmpty()) {
                        fail(error);
                    } else {
                        state = State.COMPILING;
                        pageShadowRange = VBVShaderPackJs.shadowRange();
                        applyShadowRange();
                    }
                }
                return false;
            }
            case COMPILING:
            case RUNNING:
                return true;
            default:
                return false;
        }
    }

    /** Reads the chosen pack, translates and plans it and hands it to the page. Takes a while for a large pack (once). */
    private static void start() {
        ModFiles files = files();
        VBVGlBridge bridge = VBVGlBridge.get();
        if (files == null || bridge == null) {
            fail("this build has no WebGL 2 backend or no browser storage to use");
            return;
        }
        // a stop in the middle of this is noticed the next time the game starts
        VBVConfigStore.writeString(KEY_GUARD, "1");
        guardCleared = false;
        state = State.LOADING;
        try {
            byte[] zip = files.read(PACK_FOLDER + "/" + selected);
            if (zip == null) {
                fail("the file '" + selected + "' is not in the storage any more");
                return;
            }
            String scripts = loadRuntimeScripts();
            if (!scripts.isEmpty()) {
                fail("the runtime could not be loaded: " + scripts);
                return;
            }
            String[] caps = VBVShaderPackJs.caps(bridge.gl()).split(",");
            Caps planCaps = Caps.webgl2(caps[0].equals("1"), caps[1].equals("1"), Integer.parseInt(caps[2]));
            ShaderPack pack = loadPack(selected, zip);
            PassPlan plan = PassPlanner.plan(pack, "world0", planCaps);
            String bundle = PackBundle.json(pack, plan, Collections.<String>emptyList());
            // The game checks GL errors once at the end of the frame (game.js), not after every pass and copy.
            // Shadow maps are capped at 1024 (512 in Low-End Mode): the packs ask for 1680-3072, which costs many
            // millions of shadow pixels a frame for little visible gain on a school laptop.
            int shadowRes = VBVPerf.isLowEndMode() ? 512 : 1024;
            String error = VBVShaderPackJs.start(bridge.gl(), bundle, "{\"runtime\":{\"checkErrors\":false,\"shadowRes\":" + shadowRes + "}}");
            if (!error.isEmpty()) fail(error);
        } catch (Throwable t) {
            fail("it could not be prepared: " + t);
        }
    }

    private static String loadRuntimeScripts() {
        if (VBVShaderPackJs.loaded()) return "";
        for (String file : RUNTIME_FILES) {
            Identifier id = Identifier.parse("vbvclient:shaderpack/" + file);
            Optional<Resource> resource = Minecraft.getInstance().getResourceManager().getResource(id);
            if (resource.isEmpty()) return file + " is missing from the client's files";
            String text;
            try (InputStream in = resource.get().open()) {
                text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (Throwable t) {
                return file + " could not be read: " + t;
            }
            String error = VBVShaderPackJs.evaluate(text);
            if (!error.isEmpty()) return file + ": " + error;
        }
        return VBVShaderPackJs.loaded() ? "" : "the runtime did not register itself";
    }

    private static void fail(String why) {
        System.err.println("[VBV shader pack] off: " + why);
        failure = why == null || why.isEmpty() ? "unknown error" : why;
        state = State.FAILED;
        drewThisFrame = false;
        guardCleared = true;
        pageShadowRange = 0;
        applyShadowRange();
        VBVConfigStore.writeString(KEY_GUARD, "0");
        try {
            VBVShaderPackJs.dispose();
        } catch (Throwable ignored) {
            // not loaded
        }
        VBVGlBridge bridge = VBVGlBridge.get();
        if (bridge != null) bridge.engineStateChanged();
    }
}

package com.melonman106.vbvclient;

import com.melonman106.vbvclient.shaderpack.FrameBlob;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import java.util.IdentityHashMap;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import org.joml.Matrix4f;

/**
 * What the shader pack gets to draw: the terrain sections the game has just decided are visible, as the same draws the game
 * itself would make (vertex buffer, index buffer, where in them, where the section is). The game's own preparation of its chunk draws
 * ({@code LevelRenderer.prepareChunkRenders}) reports each draw here through a patched-in call, which does nothing unless a shader
 * pack is switched on (and then costs a few array writes per section).
 *
 * <p>The same preparation then reports, through {@link #noteShadow}, every section the game has built within the pack's shadow
 * distance, in view or not: they are only for the shadow maps (a mountain behind the player still shades what is in front of them).
 * Those draws come after the others in the table, from {@link #shadowFrom()} on.</p>
 *
 * <p>Also keeps the projection the game used for the level this frame, bobbing included, which is not stored anywhere else.</p>
 */
public final class VBVShaderPackFeed {
    private VBVShaderPackFeed() {}

    /** Bytes per terrain vertex the runtime reads (position, colour, texture coordinates, light). */
    private static final int VERTEX_SIZE = 28;

    /** Most draws kept for the shadow maps in a frame (a very large render distance and shadow distance would otherwise be unbounded). */
    static final int MAX_SHADOW_DRAWS = 12000;

    private static boolean capturing;
    private static boolean unsupported;
    private static int count;
    /** Draws before this index are the picture's (visible sections); from it on they are only for shadows. */
    private static int mainCount;
    private static int shadowCount;
    private static boolean shadowTruncated;
    /** How far the shadow maps reach in blocks, as the page says; 0 when there are none or they are switched off. */
    private static int shadowRange;
    /** Largest number of indices any draw on the game's shared quad indices needs (the shared buffer has to be at least that long). */
    private static int maxDefaultIndices;
    private static int shadowFrom;
    private static int[] ints = new int[FrameBlob.DRAW_INTS * 512];
    private static float[] floats = new float[FrameBlob.DRAW_FLOATS * 512];
    /** The buffers of the captured draws; the table refers to them by position here. */
    private static GpuBuffer[] vbos = new GpuBuffer[64];
    private static GpuBuffer[] ibos = new GpuBuffer[64];
    private static int vboCount;
    private static int iboCount;
    private static final IdentityHashMap<GpuBuffer, Integer> VBO_INDEX = new IdentityHashMap<>();
    private static final IdentityHashMap<GpuBuffer, Integer> IBO_INDEX = new IdentityHashMap<>();
    /** The buffers of the previous draw: solid and cutout sections share one vertex and index buffer, so this
     *  one-entry cache answers most lookups without hashing. */
    private static GpuBuffer lastVbo;
    private static int lastVboSlot = -1;
    private static GpuBuffer lastIbo;
    private static int lastIboSlot = -1;

    /** Output of {@link #build}: the table in the order the pack draws it, as hook.js reads it. */
    private static int[] outInts = new int[FrameBlob.DRAW_INTS * 512];
    private static float[] outFloats = new float[FrameBlob.DRAW_FLOATS * 512];

    private static final Matrix4f LEVEL_PROJECTION = new Matrix4f();
    private static boolean levelProjectionSet;

    /** Called by the game right before it hands the level projection to the renderer (patched in). */
    public static void levelProjection(Matrix4f matrix) {
        LEVEL_PROJECTION.set(matrix);
        levelProjectionSet = true;
    }

    /** The projection the game drew the level with this frame, or null if it has not set one yet. */
    static Matrix4f levelProjection() {
        return levelProjectionSet ? LEVEL_PROJECTION : null;
    }

    /** Called by the game when it starts preparing the chunk draws of a frame (patched in). */
    public static void beginDraws() {
        capturing = VBVShaderPack.wantsDraws();
        unsupported = false;
        count = 0;
        mainCount = 0;
        shadowCount = 0;
        shadowTruncated = false;
        maxDefaultIndices = 0;
        shadowFrom = 0;
        vboCount = 0;
        iboCount = 0;
        lastVbo = null;
        lastVboSlot = -1;
        lastIbo = null;
        lastIboSlot = -1;
        if (!VBO_INDEX.isEmpty()) VBO_INDEX.clear();
        if (!IBO_INDEX.isEmpty()) IBO_INDEX.clear();
        // do not keep the previous frame's buffers alive through the arrays
        for (int i = 0; i < vbos.length; i++) vbos[i] = null;
        for (int i = 0; i < ibos.length; i++) ibos[i] = null;
    }

    /**
     * Called by the game for every chunk draw it adds (patched in). {@code indexBuffer} is null for the sequential quad indices all
     * sections without their own share; the section's position is the block position of its corner.
     */
    public static void note(ChunkSectionLayer layer, GpuBuffer vertexBuffer, GpuBuffer indexBuffer, IndexType indexType, int firstIndex,
                            int indexCount, int baseVertex, int vertexSize, int originX, int originY, int originZ) {
        if (!capturing) return;
        add(layer, vertexBuffer, indexBuffer, indexType, firstIndex, indexCount, baseVertex, vertexSize, originX, originY, originZ);
        mainCount = count;
    }

    /**
     * How far from the camera (blocks) the game should report sections for the shadow maps this frame: 0 when no pack is running, the
     * pack has no shadow program, shadows are switched off, or the frame cannot be drawn by the pack anyway.
     */
    public static int shadowRange() {
        return capturing && !unsupported && shadowRange > 0 ? shadowRange : 0;
    }

    /**
     * Called by the game, after all {@link #note} calls of the frame, for every section within {@link #shadowRange()} of the camera that
     * has something to draw in a layer (patched in); same arguments as {@link #note}. Returns false once the limit is reached, so the
     * caller can stop looking.
     */
    public static boolean noteShadow(ChunkSectionLayer layer, GpuBuffer vertexBuffer, GpuBuffer indexBuffer, IndexType indexType, int firstIndex,
                                     int indexCount, int baseVertex, int vertexSize, int originX, int originY, int originZ) {
        if (!capturing || unsupported) return false;
        if (shadowCount >= MAX_SHADOW_DRAWS) {
            shadowTruncated = true;
            return false;
        }
        add(layer, vertexBuffer, indexBuffer, indexType, firstIndex, indexCount, baseVertex, vertexSize, originX, originY, originZ);
        shadowCount++;
        return true;
    }

    private static void add(ChunkSectionLayer layer, GpuBuffer vertexBuffer, GpuBuffer indexBuffer, IndexType indexType, int firstIndex,
                            int indexCount, int baseVertex, int vertexSize, int originX, int originY, int originZ) {
        if (vertexSize != VERTEX_SIZE) {
            unsupported = true;
            return;
        }
        if (indexBuffer == null) maxDefaultIndices = Math.max(maxDefaultIndices, firstIndex + indexCount);
        if (count * FrameBlob.DRAW_INTS >= ints.length) {
            ints = java.util.Arrays.copyOf(ints, ints.length * 2);
            floats = java.util.Arrays.copyOf(floats, floats.length * 2);
        }
        int o = count * FrameBlob.DRAW_INTS;
        ints[o + FrameBlob.I_VBO] = vboIndex(vertexBuffer);
        ints[o + FrameBlob.I_IBO] = indexBuffer == null ? -1 : iboIndex(indexBuffer);
        ints[o + FrameBlob.I_INDEX_COUNT] = indexCount;
        ints[o + FrameBlob.I_BASE_VERTEX] = baseVertex;
        // the type of a draw without an index buffer of its own is the default's, filled in by build()
        ints[o + FrameBlob.I_INDEX_TYPE] = indexType == null ? -1 : indexType.bytes == 2 ? 0 : 1;
        ints[o + FrameBlob.I_INDEX_BYTE_OFFSET] = indexType == null ? firstIndex : firstIndex * indexType.bytes;
        ints[o + FrameBlob.I_LAYER] = layer == ChunkSectionLayer.TRANSLUCENT ? FrameBlob.LAYER_TRANSLUCENT : layer == ChunkSectionLayer.CUTOUT ? FrameBlob.LAYER_CUTOUT : FrameBlob.LAYER_SOLID;
        ints[o + 7] = 0;
        int f = count * FrameBlob.DRAW_FLOATS;
        floats[f] = originX;
        floats[f + 1] = originY;
        floats[f + 2] = originZ;
        floats[f + 3] = 0;
        count++;
    }

    private static int vboIndex(GpuBuffer buffer) {
        if (buffer == lastVbo && lastVboSlot >= 0) return lastVboSlot;
        Integer known = VBO_INDEX.get(buffer);
        if (known != null) {
            lastVbo = buffer;
            lastVboSlot = known;
            return known;
        }
        if (vboCount == vbos.length) vbos = java.util.Arrays.copyOf(vbos, vboCount * 2);
        vbos[vboCount] = buffer;
        VBO_INDEX.put(buffer, vboCount);
        lastVbo = buffer;
        lastVboSlot = vboCount;
        return vboCount++;
    }

    private static int iboIndex(GpuBuffer buffer) {
        if (buffer == lastIbo && lastIboSlot >= 0) return lastIboSlot;
        Integer known = IBO_INDEX.get(buffer);
        if (known != null) {
            lastIbo = buffer;
            lastIboSlot = known;
            return known;
        }
        if (iboCount == ibos.length) ibos = java.util.Arrays.copyOf(ibos, iboCount * 2);
        ibos[iboCount] = buffer;
        IBO_INDEX.put(buffer, iboCount);
        lastIbo = buffer;
        lastIboSlot = iboCount;
        return iboCount++;
    }

    /** True when this frame's draws can be drawn by the pack: there are visible ones, and the game's vertices are the kind the runtime reads. */
    static boolean usable() {
        return capturing && !unsupported && mainCount > 0;
    }

    static boolean unsupportedFormat() {
        return unsupported;
    }

    /** Draws kept for the picture this frame (the shadow ones are counted by {@link #capturedForShadows()}). */
    static int captured() {
        return mainCount;
    }

    /** Draws kept for the shadow maps this frame (see {@link #noteShadow}). */
    static int capturedForShadows() {
        return shadowCount;
    }

    /** True when the shadow draws hit {@link #MAX_SHADOW_DRAWS}: the farthest sections are missing from the shadow maps. */
    static boolean shadowsTruncated() {
        return shadowTruncated;
    }

    /** What the pack's shadow program reaches in blocks, from the page, and whether the player has shadows on; 0 stops the shadow capture. */
    static void setShadowRange(int blocks) {
        shadowRange = Math.max(0, blocks);
    }

    /** Indices the game's shared quad index buffer needs to hold for the draws of this frame (visible sections and shadow ones). */
    static int maxDefaultIndices() {
        return maxDefaultIndices;
    }

    /** The first draw of {@link #outInts()} that is only for the shadow maps; valid after {@link #build}. */
    static int shadowFrom() {
        return shadowFrom;
    }

    /** The table in the order hook.js reads it (see {@link #outInts()}); valid after {@link #build}. */
    static int[] outInts() {
        return outInts;
    }

    static float[] outFloats() {
        return outFloats;
    }

    /**
     * Registers the frame's buffers with the page and writes the draw table: the solid and cutout draws as the game made them, the
     * translucent ones last, from far to near (the game draws them in reverse of its own order). The positions become offsets from the
     * camera. The draws for the shadow maps follow, in the order they were reported. Returns the number of draws (see
     * {@link #shadowFrom()} for where the shadow ones start), or -1 when a buffer has no WebGL object behind it (a backend this does not
     * know).
     */
    static int build(VBVGlBridge bridge, GpuBuffer defaultIndexBuffer, IndexType defaultIndexType, double camX, double camY, double camZ) {
        VBVShaderPackJs.beginFrame();
        for (int i = 0; i < vboCount; i++) {
            var handle = bridge.buffer(vbos[i]);
            if (handle == null) return -1;
            VBVShaderPackJs.addVbo(handle);
        }
        for (int i = 0; i < iboCount; i++) {
            var handle = bridge.buffer(ibos[i]);
            if (handle == null) return -1;
            VBVShaderPackJs.addIbo(handle);
        }
        int defaultIbo = -1;
        int defaultType = defaultIndexType == null ? 0 : defaultIndexType.bytes == 2 ? 0 : 1;
        if (defaultIndexBuffer != null) {
            var handle = bridge.buffer(defaultIndexBuffer);
            if (handle == null) return -1;
            defaultIbo = VBVShaderPackJs.addIbo(handle);
        }
        if (outInts.length < ints.length) {
            outInts = new int[ints.length];
            outFloats = new float[floats.length];
        }
        int out = 0;
        for (int pass = 0; pass < 2; pass++) {
            boolean translucentPass = pass == 1;
            int from = translucentPass ? mainCount - 1 : 0;
            int to = translucentPass ? -1 : mainCount;
            int step = translucentPass ? -1 : 1;
            for (int i = from; i != to; i += step) {
                if ((ints[i * FrameBlob.DRAW_INTS + FrameBlob.I_LAYER] == FrameBlob.LAYER_TRANSLUCENT) != translucentPass) continue;
                if (!copyDraw(i, out, defaultIbo, defaultType, camX, camY, camZ)) return -1;
                out++;
            }
        }
        shadowFrom = out;
        for (int i = mainCount; i < count; i++) {
            if (!copyDraw(i, out, defaultIbo, defaultType, camX, camY, camZ)) return -1;
            out++;
        }
        return out;
    }

    /** Draw {@code i} of the captured list as entry {@code out} of the table; false when it needs the default indices and there are none. */
    private static boolean copyDraw(int i, int out, int defaultIbo, int defaultType, double camX, double camY, double camZ) {
        int o = i * FrameBlob.DRAW_INTS;
        int p = out * FrameBlob.DRAW_INTS;
        System.arraycopy(ints, o, outInts, p, FrameBlob.DRAW_INTS);
        if (outInts[p + FrameBlob.I_IBO] < 0) {
            if (defaultIbo < 0) return false;
            outInts[p + FrameBlob.I_IBO] = defaultIbo;
        }
        if (outInts[p + FrameBlob.I_INDEX_TYPE] < 0) {
            // no type of its own: the default's, and the first index (kept as a count by add()) becomes a byte offset in its units
            outInts[p + FrameBlob.I_INDEX_TYPE] = defaultType;
            outInts[p + FrameBlob.I_INDEX_BYTE_OFFSET] = ints[o + FrameBlob.I_INDEX_BYTE_OFFSET] * (defaultType == 0 ? 2 : 4);
        }
        int f = i * FrameBlob.DRAW_FLOATS;
        int q = out * FrameBlob.DRAW_FLOATS;
        outFloats[q] = (float) (floats[f] - camX);
        outFloats[q + 1] = (float) (floats[f + 1] - camY);
        outFloats[q + 2] = (float) (floats[f + 2] - camZ);
        outFloats[q + 3] = 0;
        return true;
    }
}

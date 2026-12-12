package com.melonman106.vbvclient;

import com.melonman106.vbvclient.shaderpack.FrameBlob;
import com.mojang.blaze3d.IndexType;
import com.mojang.blaze3d.buffers.GpuBuffer;
import java.util.IdentityHashMap;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import org.joml.Matrix4f;

/**
 * What the shader pack gets to draw: the terrain sections the game has just decided are visible, as the same draws the game
 * itself would make (vertex buffer, index buffer, where in them, where the section is). The game's own preparation of its chunk draws
 * ({@code LevelRenderer.prepareChunkRenders}) reports each draw here through a patched-in call, which does nothing unless a shader
 * pack is switched on (and then costs a few array writes per section).
 *
 * <p>Also keeps the projection the game used for the level this frame, bobbing included, which is not stored anywhere else.</p>
 */
public final class VBVShaderPackFeed {
    private VBVShaderPackFeed() {}

    /** Bytes per terrain vertex the runtime reads (position, colour, texture coordinates, light). */
    private static final int VERTEX_SIZE = 28;

    private static boolean capturing;
    private static boolean unsupported;
    private static int count;
    private static int[] ints = new int[FrameBlob.DRAW_INTS * 512];
    private static float[] floats = new float[FrameBlob.DRAW_FLOATS * 512];
    /** The buffers of the captured draws; the table refers to them by position here. */
    private static GpuBuffer[] vbos = new GpuBuffer[64];
    private static GpuBuffer[] ibos = new GpuBuffer[64];
    private static int vboCount;
    private static int iboCount;
    private static final IdentityHashMap<GpuBuffer, Integer> VBO_INDEX = new IdentityHashMap<>();
    private static final IdentityHashMap<GpuBuffer, Integer> IBO_INDEX = new IdentityHashMap<>();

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
        vboCount = 0;
        iboCount = 0;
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
        if (vertexSize != VERTEX_SIZE) {
            unsupported = true;
            return;
        }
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
        Integer known = VBO_INDEX.get(buffer);
        if (known != null) return known;
        if (vboCount == vbos.length) vbos = java.util.Arrays.copyOf(vbos, vboCount * 2);
        vbos[vboCount] = buffer;
        VBO_INDEX.put(buffer, vboCount);
        return vboCount++;
    }

    private static int iboIndex(GpuBuffer buffer) {
        Integer known = IBO_INDEX.get(buffer);
        if (known != null) return known;
        if (iboCount == ibos.length) ibos = java.util.Arrays.copyOf(ibos, iboCount * 2);
        ibos[iboCount] = buffer;
        IBO_INDEX.put(buffer, iboCount);
        return iboCount++;
    }

    /** True when this frame's draws can be drawn by the pack: there are some, and the game's vertices are the kind the runtime reads. */
    static boolean usable() {
        return capturing && !unsupported && count > 0;
    }

    static boolean unsupportedFormat() {
        return unsupported;
    }

    static int captured() {
        return count;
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
     * camera. Returns the number of draws, or -1 when a buffer has no WebGL object behind it (a backend this does not know).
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
            int from = translucentPass ? count - 1 : 0;
            int to = translucentPass ? -1 : count;
            int step = translucentPass ? -1 : 1;
            for (int i = from; i != to; i += step) {
                int o = i * FrameBlob.DRAW_INTS;
                if ((ints[o + FrameBlob.I_LAYER] == FrameBlob.LAYER_TRANSLUCENT) != translucentPass) continue;
                int p = out * FrameBlob.DRAW_INTS;
                System.arraycopy(ints, o, outInts, p, FrameBlob.DRAW_INTS);
                if (outInts[p + FrameBlob.I_IBO] < 0) {
                    if (defaultIbo < 0) return -1;
                    outInts[p + FrameBlob.I_IBO] = defaultIbo;
                }
                if (outInts[p + FrameBlob.I_INDEX_TYPE] < 0) {
                    // no type of its own: the default's, and the first index (kept as a count by note()) becomes a byte offset in its units
                    outInts[p + FrameBlob.I_INDEX_TYPE] = defaultType;
                    outInts[p + FrameBlob.I_INDEX_BYTE_OFFSET] = ints[o + FrameBlob.I_INDEX_BYTE_OFFSET] * (defaultType == 0 ? 2 : 4);
                }
                int f = i * FrameBlob.DRAW_FLOATS;
                int q = out * FrameBlob.DRAW_FLOATS;
                outFloats[q] = (float) (floats[f] - camX);
                outFloats[q + 1] = (float) (floats[f + 1] - camY);
                outFloats[q + 2] = (float) (floats[f + 2] - camZ);
                outFloats[q + 3] = 0;
                out++;
            }
        }
        return out;
    }
}

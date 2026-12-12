package com.melonman106.vbvclient;

import com.mojang.blaze3d.IndexType;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.textures.GpuTexture;
import com.melonman106.vbvclient.shaderpack.FrameBlob;
import java.util.IdentityHashMap;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import org.teavm.jso.JSObject;

/**
 * Plain-JVM checks for {@link VBVShaderPackFeed}: what the game reports for each chunk draw becomes the table the page reads, in the order
 * the pack draws it, with the numbers the page expects (see game.js for the layout). Run by run-shaderpack-core-tests.sh with the stand-ins in
 * test/feed_stubs for the game's and the browser's types; the feed itself is the real source file.
 */
public final class VBVShaderPackFeedTests {
    private static int checks;
    private static int failures;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }

    private static final class Buf extends GpuBuffer {
        final String name;

        Buf(String name) {
            this.name = name;
        }
    }

    private static final class Handle implements JSObject {
        final Buf of;

        Handle(Buf of) {
            this.of = of;
        }
    }

    /** A bridge that knows every buffer except the ones in {@code unknown}. */
    private static final class Bridge implements VBVGlBridge {
        final IdentityHashMap<GpuBuffer, Handle> handles = new IdentityHashMap<>();
        final IdentityHashMap<GpuBuffer, Boolean> unknown = new IdentityHashMap<>();

        @Override
        public JSObject gl() {
            return null;
        }

        @Override
        public JSObject buffer(GpuBuffer buffer) {
            if (unknown.containsKey(buffer)) return null;
            return handles.computeIfAbsent(buffer, b -> new Handle((Buf) b));
        }

        @Override
        public JSObject texture(GpuTexture texture) {
            return null;
        }

        @Override
        public void engineStateChanged() {}
    }

    private static int at(int draw, int field) {
        return VBVShaderPackFeed.outInts()[draw * FrameBlob.DRAW_INTS + field];
    }

    private static float fl(int draw, int k) {
        return VBVShaderPackFeed.outFloats()[draw * FrameBlob.DRAW_FLOATS + k];
    }

    private static String vboName(int index) {
        return ((Handle) VBVShaderPackJs.vbos.get(index)).of.name;
    }

    private static String iboName(int index) {
        return ((Handle) VBVShaderPackJs.ibos.get(index)).of.name;
    }

    public static void main(String[] args) {
        // the layout the page reads, fixed here so a change in FrameBlob cannot silently move the fields
        check(FrameBlob.DRAW_INTS == 8 && FrameBlob.DRAW_FLOATS == 4, "eight ints and four floats per draw");
        check(FrameBlob.I_VBO == 0 && FrameBlob.I_IBO == 1 && FrameBlob.I_INDEX_COUNT == 2 && FrameBlob.I_BASE_VERTEX == 3, "ints 0..3");
        check(FrameBlob.I_INDEX_BYTE_OFFSET == 4 && FrameBlob.I_INDEX_TYPE == 5 && FrameBlob.I_LAYER == 6, "ints 4..6");
        check(FrameBlob.LAYER_SOLID == 0 && FrameBlob.LAYER_CUTOUT == 1 && FrameBlob.LAYER_TRANSLUCENT == 2, "layers");

        mixedFrame();
        defaultIsInt();
        notWanted();
        wrongVertexSize();
        unknownBuffer();
        growth();
        nextFrameStartsClean();
        projectionIsKept();

        System.out.println(checks + " checks, " + failures + " failed");
        if (failures != 0) System.exit(1);
    }

    /** Solid, cutout and translucent draws, shared and separate buffers, default and own indices. */
    private static void mixedFrame() {
        VBVShaderPack.wanted = true;
        Buf big = new Buf("shared vertex buffer");
        Buf other = new Buf("other vertex buffer");
        Buf own = new Buf("own index buffer");
        Buf quads = new Buf("default quad indices");
        VBVShaderPackFeed.beginDraws();
        // 0: solid, default indices, first index 0, base vertex 0, origin (32, 64, -16)
        VBVShaderPackFeed.note(ChunkSectionLayer.SOLID, big, null, null, 0, 600, 0, 28, 32, 64, -16);
        // 1: translucent (first of two), default indices, first index 6
        VBVShaderPackFeed.note(ChunkSectionLayer.TRANSLUCENT, big, null, null, 6, 12, 400, 28, 48, 64, -16);
        // 2: cutout, own index buffer, 32-bit indices starting at the 10th
        VBVShaderPackFeed.note(ChunkSectionLayer.CUTOUT, other, own, IndexType.INT, 10, 90, 7, 28, 0, 80, 0);
        // 3: translucent (second), default indices
        VBVShaderPackFeed.note(ChunkSectionLayer.TRANSLUCENT, other, null, null, 0, 24, 9, 28, -16, 64, 16);
        // 4: solid in the shared vertex buffer again, further in
        VBVShaderPackFeed.note(ChunkSectionLayer.SOLID, big, null, null, 0, 300, 1200, 28, 64, 64, -16);
        check(VBVShaderPackFeed.usable(), "a frame with draws is usable");
        check(VBVShaderPackFeed.captured() == 5, "five draws captured");

        Bridge bridge = new Bridge();
        int n = VBVShaderPackFeed.build(bridge, quads, IndexType.SHORT, 30.5, 70.25, -10.5);
        check(n == 5, "build returns the number of draws");
        // solid and cutout in the order the game made them (0, 2, 4), then the translucent ones from the last to the first (3, 1)
        check(at(0, FrameBlob.I_INDEX_COUNT) == 600 && at(1, FrameBlob.I_INDEX_COUNT) == 90 && at(2, FrameBlob.I_INDEX_COUNT) == 300, "solid and cutout keep the game's order");
        check(at(3, FrameBlob.I_INDEX_COUNT) == 24 && at(4, FrameBlob.I_INDEX_COUNT) == 12, "translucent draws come last, farthest first (the game draws them reversed)");
        check(at(0, FrameBlob.I_LAYER) == 0 && at(1, FrameBlob.I_LAYER) == 1 && at(2, FrameBlob.I_LAYER) == 0, "layers of the first three");
        check(at(3, FrameBlob.I_LAYER) == 2 && at(4, FrameBlob.I_LAYER) == 2, "layers of the translucent two");
        // vertex buffers: shared ones are registered once
        check(VBVShaderPackJs.vbos.size() == 2, "two distinct vertex buffers registered, not five");
        check(at(0, FrameBlob.I_VBO) == at(2, FrameBlob.I_VBO) && at(0, FrameBlob.I_VBO) == at(4, FrameBlob.I_VBO), "draws in one buffer share its index");
        check(vboName(at(0, FrameBlob.I_VBO)).equals("shared vertex buffer"), "the first draw points at the shared buffer");
        check(vboName(at(1, FrameBlob.I_VBO)).equals("other vertex buffer"), "the cutout draw points at its own buffer");
        // index buffers: the own one, then the default
        check(VBVShaderPackJs.ibos.size() == 2, "the own index buffer and the default one are registered");
        check(iboName(at(1, FrameBlob.I_IBO)).equals("own index buffer"), "the cutout draw uses its own index buffer");
        check(iboName(at(0, FrameBlob.I_IBO)).equals("default quad indices"), "a draw without one uses the default quad indices");
        check(at(0, FrameBlob.I_IBO) == at(3, FrameBlob.I_IBO) && at(3, FrameBlob.I_IBO) == at(4, FrameBlob.I_IBO), "every draw on the default shares it");
        // types and byte offsets
        check(at(1, FrameBlob.I_INDEX_TYPE) == 1 && at(1, FrameBlob.I_INDEX_BYTE_OFFSET) == 40, "own 32-bit indices: type 1, tenth index at byte 40");
        check(at(0, FrameBlob.I_INDEX_TYPE) == 0 && at(0, FrameBlob.I_INDEX_BYTE_OFFSET) == 0, "default 16-bit indices: type 0, offset 0");
        check(at(4, FrameBlob.I_INDEX_TYPE) == 0 && at(4, FrameBlob.I_INDEX_BYTE_OFFSET) == 12, "default 16-bit indices: sixth index at byte 12");
        // base vertex is passed on as it is (the page turns it into attribute offsets)
        check(at(0, FrameBlob.I_BASE_VERTEX) == 0 && at(1, FrameBlob.I_BASE_VERTEX) == 7 && at(2, FrameBlob.I_BASE_VERTEX) == 1200, "base vertices");
        check(at(3, FrameBlob.I_BASE_VERTEX) == 9 && at(4, FrameBlob.I_BASE_VERTEX) == 400, "base vertices of the translucent draws");
        // origin relative to the camera
        check(fl(0, 0) == 1.5F && fl(0, 1) == -6.25F && fl(0, 2) == -5.5F, "first origin minus the camera");
        check(fl(1, 0) == -30.5F && fl(1, 1) == 9.75F && fl(1, 2) == 10.5F, "cutout origin minus the camera");
        check(fl(4, 0) == 17.5F && fl(4, 1) == -6.25F && fl(4, 2) == -5.5F, "last (translucent, first reported) origin minus the camera");
    }

    private static void defaultIsInt() {
        VBVShaderPack.wanted = true;
        Buf vbo = new Buf("v");
        Buf quads = new Buf("quads");
        VBVShaderPackFeed.beginDraws();
        VBVShaderPackFeed.note(ChunkSectionLayer.SOLID, vbo, null, null, 5, 60, 0, 28, 0, 0, 0);
        int n = VBVShaderPackFeed.build(new Bridge(), quads, IndexType.INT, 0, 0, 0);
        check(n == 1, "one draw");
        check(at(0, FrameBlob.I_INDEX_TYPE) == 1 && at(0, FrameBlob.I_INDEX_BYTE_OFFSET) == 20, "the default's type is used for the offset: 32-bit, fifth index at byte 20");
    }

    private static void notWanted() {
        VBVShaderPack.wanted = false;
        VBVShaderPackFeed.beginDraws();
        VBVShaderPackFeed.note(ChunkSectionLayer.SOLID, new Buf("v"), null, null, 0, 6, 0, 28, 0, 0, 0);
        check(VBVShaderPackFeed.captured() == 0 && !VBVShaderPackFeed.usable(), "nothing is kept when no pack wants the draws");
        VBVShaderPack.wanted = true;
    }

    private static void wrongVertexSize() {
        VBVShaderPack.wanted = true;
        VBVShaderPackFeed.beginDraws();
        VBVShaderPackFeed.note(ChunkSectionLayer.SOLID, new Buf("v"), null, null, 0, 6, 0, 32, 0, 0, 0);
        check(VBVShaderPackFeed.unsupportedFormat() && !VBVShaderPackFeed.usable(), "a vertex that is not 28 bytes makes the frame unusable");
    }

    private static void unknownBuffer() {
        VBVShaderPack.wanted = true;
        Buf vbo = new Buf("v");
        Buf quads = new Buf("quads");
        VBVShaderPackFeed.beginDraws();
        VBVShaderPackFeed.note(ChunkSectionLayer.SOLID, vbo, null, null, 0, 6, 0, 28, 0, 0, 0);
        Bridge bridge = new Bridge();
        bridge.unknown.put(vbo, Boolean.TRUE);
        check(VBVShaderPackFeed.build(bridge, quads, IndexType.SHORT, 0, 0, 0) == -1, "a vertex buffer the backend does not know: -1");
        Bridge other = new Bridge();
        other.unknown.put(quads, Boolean.TRUE);
        VBVShaderPackFeed.beginDraws();
        VBVShaderPackFeed.note(ChunkSectionLayer.SOLID, vbo, null, null, 0, 6, 0, 28, 0, 0, 0);
        check(VBVShaderPackFeed.build(other, quads, IndexType.SHORT, 0, 0, 0) == -1, "a default index buffer the backend does not know: -1");
        VBVShaderPackFeed.beginDraws();
        VBVShaderPackFeed.note(ChunkSectionLayer.SOLID, vbo, null, null, 0, 6, 0, 28, 0, 0, 0);
        check(VBVShaderPackFeed.build(new Bridge(), null, null, 0, 0, 0) == -1, "draws on the default indices but no default buffer: -1");
    }

    /** More draws than the arrays start with: they grow, and nothing is lost. */
    private static void growth() {
        VBVShaderPack.wanted = true;
        VBVShaderPackFeed.beginDraws();
        Buf quads = new Buf("quads");
        int total = 3000;
        for (int i = 0; i < total; i++) {
            // each draw in its own vertex buffer: the buffer arrays grow too
            ChunkSectionLayer layer = i % 7 == 0 ? ChunkSectionLayer.TRANSLUCENT : i % 3 == 0 ? ChunkSectionLayer.CUTOUT : ChunkSectionLayer.SOLID;
            VBVShaderPackFeed.note(layer, new Buf("v" + i), null, null, i, 6 + i, i * 4, 28, i * 16, 64, -i * 16);
        }
        int n = VBVShaderPackFeed.build(new Bridge(), quads, IndexType.SHORT, 0, 0, 0);
        check(n == total, "all draws survive the arrays growing");
        check(VBVShaderPackJs.vbos.size() == total, "all buffers registered");
        int firstTranslucent = -1;
        for (int d = 0; d < n; d++) {
            if (at(d, FrameBlob.I_LAYER) == FrameBlob.LAYER_TRANSLUCENT) {
                firstTranslucent = d;
                break;
            }
        }
        int solids = 0;
        for (int i = 0; i < total; i++) if (i % 7 != 0) solids++;
        check(firstTranslucent == solids, "the translucent draws start right after the others");
        // the last translucent draw reported is the first to be drawn among them: the highest i with i % 7 == 0
        int highest = ((total - 1) / 7) * 7;
        check(at(firstTranslucent, FrameBlob.I_INDEX_COUNT) == 6 + highest, "translucent draws run from the last reported to the first");
        check(vboName(at(firstTranslucent, FrameBlob.I_VBO)).equals("v" + highest), "and keep their own buffers");
        check(fl(firstTranslucent, 0) == highest * 16F && fl(firstTranslucent, 2) == -highest * 16F, "and their own origins");
    }

    private static void nextFrameStartsClean() {
        VBVShaderPack.wanted = true;
        VBVShaderPackFeed.beginDraws();
        check(VBVShaderPackFeed.captured() == 0, "a new frame starts with no draws");
        Buf quads = new Buf("quads");
        VBVShaderPackFeed.note(ChunkSectionLayer.SOLID, new Buf("only"), null, null, 0, 6, 0, 28, 0, 0, 0);
        check(VBVShaderPackFeed.build(new Bridge(), quads, IndexType.SHORT, 0, 0, 0) == 1, "one draw in the new frame");
        check(VBVShaderPackJs.vbos.size() == 1 && VBVShaderPackJs.ibos.size() == 1, "the page's buffer lists were restarted");
    }

    private static void projectionIsKept() {
        check(VBVShaderPackFeed.levelProjection() == null, "no projection before the game reports one");
        org.joml.Matrix4f m = new org.joml.Matrix4f();
        m.v[0] = 1.5F;
        m.v[15] = 7F;
        VBVShaderPackFeed.levelProjection(m);
        org.joml.Matrix4f kept = VBVShaderPackFeed.levelProjection();
        check(kept != null && kept.v[0] == 1.5F && kept.v[15] == 7F, "the reported projection is kept");
        m.v[0] = 9F;
        check(VBVShaderPackFeed.levelProjection().v[0] == 1.5F, "as a copy, not the game's own matrix");
    }
}

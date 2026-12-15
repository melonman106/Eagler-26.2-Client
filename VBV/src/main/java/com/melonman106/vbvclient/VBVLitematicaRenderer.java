package com.melonman106.vbvclient;

import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Draws the ghost of {@link VBVLitematica} over the world.
 *
 * <p>Called at the end of the level renderer's main pass, after the translucent terrain, with the
 * {@code DEBUG_QUADS} pipeline: translucent, no depth write and no culling, so the ghost shows
 * through itself and the water in front of it stays visible. The mesh is rebuilt only when the
 * schematic, its origin, the rotation or the layer changes, because the vertices are in world
 * space and the camera offset is a uniform.</p>
 *
 * <p>Every exception switches the ghost off for the session and prints once, so a bad palette
 * entry can never break the frame.</p>
 */
public final class VBVLitematicaRenderer {
    private static final int FILL = 0x2E8CD7F0;
    private static final int OUTLINE = 0xD9C8F6FF;
    private static final int SLICE = 0x99F2C15A;
    private static final float EDGE = 0.02F;
    /** Palette tints for the layer view; a few colours are enough to tell blocks apart. */
    private static final int[] TINTS = {
        0xAEE6FF, 0xFFD59A, 0xB7F0B0, 0xFFB3C7, 0xD8C2FF, 0xFFF0A0, 0x9FE0D8, 0xF0B8FF,
    };

    private static GpuBuffer vertexBuffer;
    private static long vertexBufferSize;
    private static long vertexBytes;
    private static int quadCount;
    private static int builtVersion = -1;
    private static String failure = "";

    private VBVLitematicaRenderer() {}

    /** Why the ghost stopped drawing, or "" when it is fine. */
    public static String failure() {
        return failure;
    }

    public static void render(Vec3 camera, RenderTarget target) {
        if (!VBVLitematica.isActive() || camera == null || target == null || !failure.isEmpty()) {
            return;
        }
        if (Minecraft.getInstance().level == null) {
            return;
        }
        try {
            draw(camera, target);
        } catch (Throwable error) {
            failure = String.valueOf(error);
            releaseBuffer();
            System.err.println("[VBV Schematic] the ghost was switched off after an error: " + failure);
        }
    }

    private static void draw(Vec3 camera, RenderTarget target) {
        if (builtVersion != VBVLitematica.version() || vertexBuffer == null) {
            rebuild();
        }
        if (quadCount <= 0 || vertexBuffer == null) {
            return;
        }
        BlockPos origin = VBVLitematica.origin();
        GpuBufferSlice transforms = RenderSystem.getDynamicUniforms()
            .writeTransform(
                RenderSystem.getModelViewMatrixCopy(),
                new Vector4f(1.0F, 1.0F, 1.0F, 1.0F),
                new Vector3f((float) ((double) origin.getX() - camera.x), (float) -camera.y,
                    (float) ((double) origin.getZ() - camera.z)),
                new Matrix4f()
            );
        RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer indexBuffer = indices.getBuffer(6 * quadCount);
        try (RenderPass pass = RenderSystem.getDevice()
                .createCommandEncoder()
                .createRenderPass(() -> "VBV schematic", target.getColorTextureView(), Optional.empty(),
                    target.getDepthTextureView(), OptionalDouble.empty())) {
            pass.setPipeline(RenderPipelines.DEBUG_QUADS);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transforms);
            pass.setVertexBuffer(0, vertexBuffer.slice(0L, vertexBytes));
            pass.setIndexBuffer(indexBuffer, indices.type());
            pass.drawIndexed(6 * quadCount, 1, 0, 0, 0);
        }
    }

    private static void rebuild() {
        builtVersion = VBVLitematica.version();
        releaseQuads();
        BlockPos origin = VBVLitematica.origin();
        // X and Z are relative to the ghost's corner, which is the offset the draw call adds; Y is
        // the world height. That keeps the float vertices small even far from spawn.
        float ox = 0.0F;
        float oz = 0.0F;
        float oy = origin.getY();
        float x1 = VBVLitematica.width();
        float y1 = oy + VBVLitematica.height();
        float z1 = VBVLitematica.depth();

        try (ByteBufferBuilder bytes = new ByteBufferBuilder(1 << 20)) {
            BufferBuilder out = new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_COLOR);
            int quads = 0;

            // The whole volume, so the player can see where the build would go.
            box(out, ox, oy, oz, x1, y1, z1, FILL);
            quads += 6;
            // A brighter frame on the twelve edges of that box.
            edge(out, ox, oy, oz, x1, oy, oz);
            edge(out, x1, oy, oz, x1, oy, z1);
            edge(out, x1, oy, z1, ox, oy, z1);
            edge(out, ox, oy, z1, ox, oy, oz);
            edge(out, ox, y1, oz, x1, y1, oz);
            edge(out, x1, y1, oz, x1, y1, z1);
            edge(out, x1, y1, z1, ox, y1, z1);
            edge(out, ox, y1, z1, ox, y1, oz);
            edge(out, ox, oy, oz, ox, y1, oz);
            edge(out, x1, oy, oz, x1, y1, oz);
            edge(out, x1, oy, z1, x1, y1, z1);
            edge(out, ox, oy, z1, ox, y1, z1);
            quads += 12 * 6;

            // The selected layer, one cube per non-air block.
            int layer = VBVLitematica.layer();
            if (layer >= 0) {
                List<VBVLitematica.SliceBlock> slice = VBVLitematica.slice();
                for (int index = 0; index < slice.size(); index++) {
                    VBVLitematica.SliceBlock block = slice.get(index);
                    int rotatedX = VBVLitematica.rotatedX(block.x(), block.z());
                    int rotatedZ = VBVLitematica.rotatedZ(block.x(), block.z());
                    int tint = TINTS[Math.floorMod(block.palette(), TINTS.length)];
                    int colour = (SLICE & 0xFF000000) | (tint & 0x00FFFFFF);
                    float bx = ox + rotatedX;
                    float by = oy + block.y();
                    float bz = oz + rotatedZ;
                    box(out, bx, by, bz, bx + 1.0F, by + 1.0F, bz + 1.0F, colour);
                    quads += 6;
                }
            }

            MeshData mesh = out.build();
            if (mesh == null) {
                quadCount = 0;
                vertexBytes = 0L;
                return;
            }
            try (MeshData ignored = mesh) {
                ByteBuffer data = mesh.vertexBuffer();
                vertexBytes = data.remaining();
                ensureCapacity(vertexBytes);
                RenderSystem.getDevice().createCommandEncoder().writeToBuffer(vertexBuffer.slice(0L, vertexBytes), data);
            }
            quadCount = quads;
        }
    }

    private static void box(BufferBuilder out, float x0, float y0, float z0, float x1, float y1, float z1, int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        int a = (argb >>> 24) & 0xFF;
        // Down, up, north, south, west, east. No culling, so the order only has to stay consistent.
        face(out, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, a);
        face(out, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, r, g, b, a);
        face(out, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, r, g, b, a);
        face(out, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, a);
        face(out, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, a);
        face(out, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, r, g, b, a);
    }

    private static void edge(BufferBuilder out, float x0, float y0, float z0, float x1, float y1, float z1) {
        float minX = Math.min(x0, x1) - EDGE;
        float minY = Math.min(y0, y1) - EDGE;
        float minZ = Math.min(z0, z1) - EDGE;
        float maxX = Math.max(x0, x1) + EDGE;
        float maxY = Math.max(y0, y1) + EDGE;
        float maxZ = Math.max(z0, z1) + EDGE;
        box(out, minX, minY, minZ, maxX, maxY, maxZ, OUTLINE);
    }

    private static void face(BufferBuilder out, float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz,
                             int r, int g, int b, int a) {
        out.addVertex(ax, ay, az).setColor(r, g, b, a);
        out.addVertex(bx, by, bz).setColor(r, g, b, a);
        out.addVertex(cx, cy, cz).setColor(r, g, b, a);
        out.addVertex(dx, dy, dz).setColor(r, g, b, a);
    }

    private static void ensureCapacity(long bytes) {
        if (vertexBuffer != null && vertexBufferSize >= bytes) {
            return;
        }
        releaseBuffer();
        long size = Math.max(1L << 16, Long.highestOneBit(Math.max(1L, bytes - 1L)) << 1);
        vertexBuffer = RenderSystem.getDevice()
            .createBuffer(() -> "VBV schematic vertex buffer", GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST, size);
        vertexBufferSize = size;
    }

    private static void releaseBuffer() {
        if (vertexBuffer != null) {
            vertexBuffer.close();
            vertexBuffer = null;
        }
        vertexBufferSize = 0L;
        vertexBytes = 0L;
        quadCount = 0;
    }

    private static void releaseQuads() {
        quadCount = 0;
        vertexBytes = 0L;
    }
}

package com.melonman106.vbvclient;

import com.mojang.blaze3d.IndexType;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.TreeMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Quaternionf;
import org.joml.Vector4f;

/**
 * Draws OptiFine / MCPatcher custom sky layers ({@code optifine/sky/world<N>/sky<M>.properties}).
 *
 * <p>{@link VBVSky} parses the layer files; this class owns the game-facing parts: it scans the
 * selected resource packs on reload, decodes each layer's skybox image into its own texture, and
 * draws the six-face cube in the sky pass. The cube is drawn over the vanilla sky disc and sunrise
 * tint and before the sun, moon and stars, so a pack's sky still has the vanilla celestial bodies on
 * top unless it paints over them. The End's custom sky is drawn over the vanilla End sky.</p>
 *
 * <p>The skybox image is one PNG: three columns by two rows of cube faces. The top row is bottom,
 * top, south; the bottom row is west, north, east (the layout of OptiFine's skybox template).</p>
 *
 * <p>All nine blend modes use engine pipelines with OptiFine's fixed-function factors (the ones
 * MCPatcher's Better Skies uses for the modes the two formats share; {@code alpha} and
 * {@code overlay} follow the OptiFine documentation). Biomes, heights, transition smoothing and
 * custom sun/moon textures are not implemented.</p>
 *
 * <p>Hooks: {@code EntityRenderDispatcher.onResourceManagerReload} reloads the layers,
 * {@code SkyRenderer.renderSunriseAndSunset} and {@code SkyRenderer.renderEndSky} draw them, and the
 * {@code VBV_SKY_*} pipelines are registered in {@code RenderPipelines}; all four are installed by
 * {@code patch_custom_sky_hooks.py}.</p>
 */
public final class VBVCustomSky {
    private static final String LOG = "[VBV Custom Sky] ";
    private static final float RADIUS = 512.0F;
    private static final int CUBE_INDICES = 36;
    private static final int MAX_TEXTURE_SIZE = 8192;
    /** CPU + GPU budget for all loaded layers; sky PNGs are large and the browser is not. */
    private static final long MAX_TEXTURE_PIXELS = 32L * 1024 * 1024;

    private static ResourceManager manager;
    private static final List<LayerTexture>[] WORLDS = new List[]{List.of(), List.of()};
    private static boolean texturesLoaded;
    private static long texturePixels;
    private static GpuBuffer cube;

    private VBVCustomSky() {}

    /** Called by the patched {@code EntityRenderDispatcher.onResourceManagerReload}. */
    public static void reload(ResourceManager resourceManager) {
        manager = resourceManager;
        releaseTextures();
        texturesLoaded = false;
        texturePixels = 0L;
        WORLDS[0] = resourceManager == null ? List.of() : scanWorld(0);
        WORLDS[1] = resourceManager == null ? List.of() : scanWorld(1);
        if (!WORLDS[0].isEmpty() || !WORLDS[1].isEmpty()) {
            System.out.println(LOG + "loaded " + WORLDS[0].size() + " overworld and " + WORLDS[1].size() + " End layer(s)");
        }
    }

    /** Called at the end of the patched {@code SkyRenderer.renderSunriseAndSunset} (world 0) and {@code renderEndSky} (world 1). */
    public static void render(RenderTarget target, int world) {
        render(target, world, Float.NaN);
    }

    /** {@code sunAngle} is in radians, 0 at noon; NaN derives it from the world clock. */
    public static void render(RenderTarget target, int world, float sunAngle) {
        if (target == null || manager == null || world < 0 || world > 1) {
            return;
        }
        List<LayerTexture> layers = WORLDS[world];
        if (layers.isEmpty()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft == null ? null : minecraft.level;
        if (level == null) {
            return;
        }

        ensureTextures();
        ensureCube();
        if (cube == null || cube.isClosed()) {
            return;
        }

        long dayTime = level.getOverworldClockTime();
        boolean raining = level.isRaining();
        boolean thundering = level.isThundering();
        RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer indexBuffer = indices.getBuffer(CUBE_INDICES);
        IndexType indexType = indices.type();
        float sunTurns = Float.isNaN(sunAngle) ? Float.NaN : sunAngle / (float) (Math.PI * 2.0);

        for (LayerTexture entry : layers) {
            VBVSky.Layer layer = entry.layer;
            if (entry.texture == null || !layer.shows(dayTime, raining, thundering)) {
                continue;
            }
            float brightness = layer.brightness(dayTime);
            if (brightness <= 0.0F) {
                continue;
            }

            Matrix4fStack stack = RenderSystem.getModelViewStack();
            stack.pushMatrix();
            if (layer.rotate) {
                float angle = (Float.isNaN(sunTurns) ? layer.turns(dayTime) : layer.turns(dayTime, sunTurns))
                    * (float) (Math.PI * 2.0);
                stack.rotate(new Quaternionf().rotationAxis(angle, layer.axisX, layer.axisY, layer.axisZ));
            }
            GpuBufferSlice transforms = RenderSystem.getDynamicUniforms()
                .writeTransform(new Matrix4f(stack), color(layer.blend, brightness));
            stack.popMatrix();

            try (RenderPass pass = RenderSystem.getDevice()
                .createCommandEncoder()
                .createRenderPass(
                    () -> "VBV custom sky",
                    target.getColorTextureView(),
                    Optional.empty(),
                    target.getDepthTextureView(),
                    OptionalDouble.empty()
                )) {
                pass.setPipeline(pipeline(layer.blend));
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("DynamicTransforms", transforms);
                pass.bindTexture("Sampler0", entry.texture.getTextureView(), entry.texture.getSampler());
                pass.setVertexBuffer(0, cube.slice());
                pass.setIndexBuffer(indexBuffer, indexType);
                pass.drawIndexed(CUBE_INDICES, 1, 0, 0, 0);
            } catch (RuntimeException e) {
                System.out.println(LOG + "could not draw " + layer.source + ": " + e.getMessage());
                return;
            }
        }
    }

    /** The pipeline with the OptiFine / MCPatcher blend factors for {@code blend}. */
    private static RenderPipeline pipeline(VBVSky.Blend blend) {
        return switch (blend) {
            case ADD -> RenderPipelines.VBV_SKY_ADD;
            case ALPHA -> RenderPipelines.VBV_SKY_ALPHA;
            case SUBTRACT -> RenderPipelines.VBV_SKY_SUBTRACT;
            case MULTIPLY -> RenderPipelines.VBV_SKY_MULTIPLY;
            case DODGE -> RenderPipelines.VBV_SKY_DODGE;
            case BURN -> RenderPipelines.VBV_SKY_BURN;
            case SCREEN -> RenderPipelines.VBV_SKY_SCREEN;
            case OVERLAY -> RenderPipelines.VBV_SKY_OVERLAY;
            case REPLACE -> RenderPipelines.VBV_SKY_REPLACE;
        };
    }

    /**
     * The color modulator each blend expects: add/alpha/replace fade through alpha, multiply also
     * fades its RGB, and the remaining modes fade their RGB with the alpha left at 1.
     */
    private static Vector4f color(VBVSky.Blend blend, float brightness) {
        return switch (blend) {
            case ADD, ALPHA, REPLACE -> new Vector4f(1.0F, 1.0F, 1.0F, brightness);
            case MULTIPLY -> new Vector4f(brightness, brightness, brightness, brightness);
            default -> new Vector4f(brightness, brightness, brightness, 1.0F);
        };
    }

    private static List<LayerTexture> scanWorld(int world) {
        for (String base : new String[]{"optifine/sky/world" + world, "mcpatcher/sky/world" + world}) {
            Map<Identifier, Resource> found = manager.listResources(base, id -> {
                if (!"minecraft".equals(id.getNamespace())) {
                    return false;
                }
                String path = id.getPath();
                if (!path.startsWith(base + "/sky") || !path.endsWith(".properties")) {
                    return false;
                }
                if (path.indexOf('/', base.length() + 1) >= 0) {
                    return false;
                }
                String digits = path.substring(base.length() + 4, path.length() - ".properties".length());
                if (digits.isEmpty()) {
                    return false;
                }
                for (int i = 0; i < digits.length(); i++) {
                    if (!Character.isDigit(digits.charAt(i))) {
                        return false;
                    }
                }
                return true;
            });
            if (found.isEmpty()) {
                continue;
            }

            TreeMap<Integer, Resource> byNumber = new TreeMap<>();
            for (Map.Entry<Identifier, Resource> entry : found.entrySet()) {
                String path = entry.getKey().getPath();
                String digits = path.substring(base.length() + 4, path.length() - ".properties".length());
                try {
                    byNumber.put(Integer.parseInt(digits), entry.getValue());
                } catch (NumberFormatException ignored) {
                    // the filter already checked it; a huge number is simply ignored
                }
            }
            if (byNumber.isEmpty()) {
                continue;
            }

            List<LayerTexture> out = new ArrayList<>();
            for (Map.Entry<Integer, Resource> entry : byNumber.entrySet()) {
                if (out.size() >= VBVSky.MAX_LAYERS) {
                    System.out.println(LOG + base + " has more than " + VBVSky.MAX_LAYERS + " layers; the rest are ignored");
                    break;
                }
                String text = readText(entry.getValue());
                if (text == null) {
                    continue;
                }
                VBVSky.Layer layer = VBVSky.layer(base, "sky" + entry.getKey(), VBVSky.properties(text), VBVCustomSky::exists);
                if (layer == null) {
                    System.out.println(LOG + base + "/sky" + entry.getKey() + ".properties: unknown blend or missing source, skipped");
                    continue;
                }
                Identifier textureId = Identifier.fromNamespaceAndPath(
                    "vbvclient", "custom_sky/w" + world + "/l" + out.size()
                );
                out.add(new LayerTexture(layer, textureId));
            }
            if (!out.isEmpty()) {
                return out;
            }
        }
        return List.of();
    }

    private static boolean exists(String id) {
        try {
            return manager.getResource(Identifier.parse(id)).isPresent();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String readText(Resource resource) {
        try (BufferedReader reader = resource.openAsReader()) {
            StringBuilder text = new StringBuilder();
            char[] buffer = new char[4096];
            int read;
            while ((read = reader.read(buffer)) >= 0) {
                text.append(buffer, 0, read);
            }
            return text.toString();
        } catch (IOException e) {
            System.out.println(LOG + "could not read a sky properties file: " + e.getMessage());
            return null;
        }
    }

    private static void releaseTextures() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null) {
            for (List<LayerTexture> layers : WORLDS) {
                for (LayerTexture entry : layers) {
                    minecraft.getTextureManager().release(entry.textureId);
                    entry.texture = null;
                }
            }
        }
        for (int i = 0; i < WORLDS.length; i++) {
            WORLDS[i] = List.of();
        }
    }

    private static void ensureTextures() {
        if (texturesLoaded || manager == null) {
            return;
        }
        texturesLoaded = true;
        for (List<LayerTexture> layers : WORLDS) {
            for (LayerTexture entry : layers) {
                if (entry.texture != null || entry.failed) {
                    continue;
                }
                Identifier location = Identifier.parse(entry.layer.source);
                Optional<Resource> resource = manager.getResource(location);
                if (resource.isEmpty()) {
                    entry.failed = true;
                    System.out.println(LOG + "missing texture " + entry.layer.source + ", layer skipped");
                    continue;
                }
                try (InputStream stream = resource.get().open()) {
                    NativeImage image = NativeImage.read(stream);
                    if (image.getWidth() <= 0 || image.getHeight() <= 0
                        || image.getWidth() > MAX_TEXTURE_SIZE || image.getHeight() > MAX_TEXTURE_SIZE) {
                        image.close();
                        entry.failed = true;
                        System.out.println(LOG + entry.layer.source + " is larger than " + MAX_TEXTURE_SIZE + " px, layer skipped");
                        continue;
                    }
                    long pixels = (long) image.getWidth() * image.getHeight();
                    if (texturePixels + pixels > MAX_TEXTURE_PIXELS) {
                        image.close();
                        entry.failed = true;
                        System.out.println(LOG + entry.layer.source + " would exceed the custom sky texture budget, layer skipped");
                        continue;
                    }
                    // Nearest sampling: the six faces share one image, and linear filtering would
                    // bleed the neighbouring face into each cell's edge.
                    DynamicTexture texture = new DynamicTexture(() -> "VBV custom sky " + entry.layer.source, image);
                    Minecraft.getInstance().getTextureManager().register(entry.textureId, texture);
                    entry.texture = texture;
                    texturePixels += pixels;
                } catch (IOException | RuntimeException e) {
                    entry.failed = true;
                    System.out.println(LOG + "could not load " + entry.layer.source + ": " + e.getMessage());
                }
            }
        }
    }

    private static void ensureCube() {
        if (cube != null && !cube.isClosed()) {
            return;
        }
        int vertexSize = DefaultVertexFormat.POSITION_TEX.getVertexSize();
        try (ByteBufferBuilder bytes = ByteBufferBuilder.exactlySized(CubeFace.values().length * 4 * vertexSize)) {
            BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_TEX);
            for (CubeFace face : CubeFace.values()) {
                float u0 = face.column / 3.0F;
                float v0 = face.row / 2.0F;
                float u1 = u0 + 1.0F / 3.0F;
                float v1 = v0 + 0.5F;
                float[] uv = {u0, v0, u1, v0, u1, v1, u0, v1};
                for (int i = 0; i < 4; i++) {
                    float[] corner = face.corners[i];
                    builder.addVertex(corner[0] * RADIUS, corner[1] * RADIUS, corner[2] * RADIUS)
                        .setUv(uv[i * 2], uv[i * 2 + 1]);
                }
            }
            try (MeshData mesh = builder.buildOrThrow()) {
                cube = RenderSystem.getDevice().createBuffer(() -> "VBV custom sky cube", 40, mesh.vertexBuffer());
            }
        } catch (RuntimeException e) {
            System.out.println(LOG + "could not build the skybox cube: " + e.getMessage());
        }
    }

    private static final class LayerTexture {
        final VBVSky.Layer layer;
        final Identifier textureId;
        AbstractTexture texture;
        boolean failed;

        LayerTexture(VBVSky.Layer layer, Identifier textureId) {
            this.layer = layer;
            this.textureId = textureId;
        }
    }

    /**
     * The six faces as OptiFine's skybox template lays them out: the texture is 3 columns by 2
     * rows; the top row is bottom, top, south and the bottom row is west, north, east. Corners are
     * in texture order (u0,v0), (u1,v0), (u1,v1), (u0,v1), on a cube around the camera with x east,
     * y up and z south.
     */
    private enum CubeFace {
        BOTTOM(0, 0, new float[][]{{-1, -1, -1}, {1, -1, -1}, {1, -1, 1}, {-1, -1, 1}}),
        TOP(1, 0, new float[][]{{-1, 1, 1}, {1, 1, 1}, {1, 1, -1}, {-1, 1, -1}}),
        SOUTH(2, 0, new float[][]{{1, 1, 1}, {-1, 1, 1}, {-1, -1, 1}, {1, -1, 1}}),
        WEST(0, 1, new float[][]{{-1, 1, 1}, {-1, 1, -1}, {-1, -1, -1}, {-1, -1, 1}}),
        NORTH(1, 1, new float[][]{{-1, 1, -1}, {1, 1, -1}, {1, -1, -1}, {-1, -1, -1}}),
        EAST(2, 1, new float[][]{{1, 1, -1}, {1, 1, 1}, {1, -1, 1}, {1, -1, -1}});

        final int column;
        final int row;
        final float[][] corners;

        CubeFace(int column, int row, float[][] corners) {
            this.column = column;
            this.row = row;
            this.corners = corners;
        }
    }
}

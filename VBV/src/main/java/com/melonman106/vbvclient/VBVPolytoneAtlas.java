package com.melonman106.vbvclient;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.RandomSource;

/**
 * Builds one small texture page per group of custom particles, so many custom particle textures
 * can be drawn by the ordinary quad-particle renderer.
 *
 * <p>A custom particle texture is not in {@code minecraft:particle}, the only atlas the vanilla
 * particle engine stitches. This class decodes the pack's particle PNGs, packs their frames into a
 * generated {@link DynamicTexture}, registers it with the {@link TextureManager} and creates
 * UV-only {@link TextureAtlasSprite}s with {@code createForMeshWorker}. The sprite's atlas location
 * is the generated page, which is exactly what {@code QuadParticleFeatureRenderer} binds.</p>
 *
 * <p>Textures are read lazily on the render thread the first time a particle type is used, and
 * released on a resource reload. If a texture is missing or the pages are full, a soft white
 * fallback disc is used instead so the effect still appears.</p>
 */
final class VBVPolytoneAtlas {
    private static final int PAGE_SIZE = 1024;
    private static final int MAX_PAGES = 8;
    private static final int PAD = 1;
    /** Particles are small on screen; 256px keeps the selected pack inside the page budget. */
    private static final int MAX_FRAME_SIDE = 256;

    private static final List<Page> PAGES = new ArrayList<>();
    /** Pages kept alive for particles that outlive a resource reload. */
    private static final List<Page> RETIRED = new ArrayList<>();
    /** Monotonic so a new page never reuses a retired texture id. */
    private static int pageSequence;
    private static final Map<String, SpriteSet> SETS = new HashMap<>();
    /** Definitions that share a texture list share one page and its sprites. */
    private static final Map<String, SpriteSet> SHARED = new HashMap<>();
    private static final Map<String, SpriteSet> FALLBACKS = new HashMap<>();
    private static TextureAtlasSprite fallback;
    private static Page fallbackPage;
    /** The page new definitions fill; a full page moves the packer to another page. */
    private static Page packingPage;

    private VBVPolytoneAtlas() {}

    /** One generated texture page. */
    private static final class Page {
        final Identifier id;
        final NativeImage image;
        final DynamicTexture texture;
        int x;
        int y;
        int rowHeight;
        boolean dirty;

        Page(int index) {
            int serial = pageSequence++;
            this.id = Identifier.fromNamespaceAndPath("vbvpolytone", "particles/page_" + serial);
            this.image = new NativeImage(PAGE_SIZE, PAGE_SIZE, true);
            this.texture = new DynamicTexture(() -> "VBV Polytone particles " + index, image);
            Minecraft.getInstance().getTextureManager().register(id, texture);
        }

        boolean add(Frame frame) {
            if (frame.width + PAD * 2 > PAGE_SIZE || frame.height + PAD * 2 > PAGE_SIZE) return false;
            if (x + frame.width + PAD * 2 > PAGE_SIZE) {
                x = 0;
                y += rowHeight;
                rowHeight = 0;
            }
            if (y + frame.height + PAD * 2 > PAGE_SIZE) return false;
            int px = x + PAD;
            int py = y + PAD;
            for (int row = 0; row < frame.height; row++) {
                for (int col = 0; col < frame.width; col++) {
                    image.setPixel(px + col, py + row, frame.pixels[row * frame.width + col]);
                }
            }
            dirty = true;
            frame.x = px;
            frame.y = py;
            frame.page = this;
            x += frame.width + PAD * 2;
            rowHeight = Math.max(rowHeight, frame.height + PAD * 2);
            return true;
        }

        void uploadIfDirty() {
            if (!dirty) return;
            texture.upload();
            dirty = false;
        }
    }

    private static final class Frame {
        final int[] pixels;
        final int width;
        final int height;
        int x;
        int y;
        Page page;

        Frame(int[] pixels, int width, int height) {
            this.pixels = pixels;
            this.width = width;
            this.height = height;
        }
    }

    /** The generated sprites of one definition. */
    static final class SpriteSet {
        final Identifier atlas;
        final List<TextureAtlasSprite> frames;
        final List<Page> pages;

        SpriteSet(Identifier atlas, List<TextureAtlasSprite> frames, List<Page> pages) {
            this.atlas = atlas;
            this.frames = frames;
            this.pages = pages;
        }

        void uploadIfDirty() {
            for (Page page : pages) page.uploadIfDirty();
        }
    }

    static TextureAtlasSprite sprite(VBVPolytoneParticles.Definition definition, int frame) {
        SpriteSet set = set(definition);
        if (set == null || set.frames.isEmpty()) return fallback();
        set.uploadIfDirty();
        return set.frames.get(Math.max(0, Math.min(set.frames.size() - 1, frame)));
    }

    static Identifier atlas(VBVPolytoneParticles.Definition definition) {
        SpriteSet set = set(definition);
        return set == null ? null : set.atlas;
    }

    static SpriteSet set(VBVPolytoneParticles.Definition definition) {
        SpriteSet cached = SETS.get(definition.id);
        if (cached != null) return cached;
        String signature = signature(definition);
        SpriteSet shared = SHARED.get(signature);
        if (shared != null) {
            SETS.put(definition.id, shared);
            return shared;
        }
        try {
            SpriteSet built = build(definition);
            SETS.put(definition.id, built);
            SHARED.putIfAbsent(signature, built);
            return built;
        } catch (Throwable t) {
            System.err.println("[VBV Polytone] particle textures for " + definition.id + " could not be read: " + t);
            SpriteSet fallbackSet = fallbackSet(definition.id);
            SETS.put(definition.id, fallbackSet);
            return fallbackSet;
        }
    }

    private static String signature(VBVPolytoneParticles.Definition definition) {
        return Math.max(1, definition.frames) + "\u0000" + String.join("\u0000", definition.textures);
    }

    private static SpriteSet build(VBVPolytoneParticles.Definition definition) throws Exception {
        List<Frame> frames = frames(definition);
        if (frames.isEmpty()) return fallbackSet(definition.id);
        Page page = packingPage;
        for (Frame frame : frames) {
            Page target = page;
            if (target == null || !target.add(frame)) {
                target = nextPage();
                if (target == null) return fallbackSet(definition.id);
                if (!target.add(frame)) return fallbackSet(definition.id);
                page = target;
            }
        }
        packingPage = page;
        Page atlasPage = page;
        if (atlasPage == null) return fallbackSet(definition.id);
        List<TextureAtlasSprite> sprites = new ArrayList<>();
        List<Page> framePages = new ArrayList<>();
        for (Frame frame : frames) {
            // The frame coordinates are page-absolute; all frames of one definition may span pages,
            // so each sprite carries the atlas of the page it landed on. Frames on a second page
            // are uncommon; use the page they were packed into (recorded by add()).
            Page framePage = pageOf(frame);
            if (framePage == null) continue;
            if (!framePages.contains(framePage)) framePages.add(framePage);
            float u0 = (float) (frame.x) / PAGE_SIZE;
            float u1 = (float) (frame.x + frame.width) / PAGE_SIZE;
            float v0 = (float) (frame.y) / PAGE_SIZE;
            float v1 = (float) (frame.y + frame.height) / PAGE_SIZE;
            sprites.add(TextureAtlasSprite.createForMeshWorker(framePage.id, u0, u1, v0, v1));
        }
        return sprites.isEmpty() ? fallbackSet(definition.id)
            : new SpriteSet(sprites.get(0).atlasLocation(), sprites, framePages);
    }

    private static Page pageOf(Frame frame) {
        return frame.page;
    }

    private static Page nextPage() {
        if (PAGES.size() >= MAX_PAGES) return null;
        Page page = new Page(PAGES.size());
        PAGES.add(page);
        return page;
    }

    private static List<Frame> frames(VBVPolytoneParticles.Definition definition) throws Exception {
        List<Frame> out = new ArrayList<>();
        Minecraft minecraft = Minecraft.getInstance();
        ResourceManager manager = minecraft.getResourceManager();
        for (String entry : definition.textures) {
            Identifier id = textureId(entry);
            if (id == null) continue;
            Resource resource = manager.getResource(id).orElse(null);
            if (resource == null) continue;
            NativeImage image;
            try (InputStream stream = resource.open()) {
                image = NativeImage.read(stream);
            }
            try {
                int width = image.getWidth();
                int height = image.getHeight();
                if (width <= 0 || height <= 0) continue;
                // Large soft sprites (the pack's fog and light-ray textures are up to 2000 px) are
                // reduced to the page's frame budget instead of being dropped to a white disc.
                if (width > MAX_FRAME_SIDE || height > MAX_FRAME_SIDE) {
                    double scale = Math.min((double) MAX_FRAME_SIDE / width, (double) MAX_FRAME_SIDE / height);
                    int scaledWidth = Math.max(1, (int) Math.floor(width * scale));
                    int scaledHeight = Math.max(1, (int) Math.floor(height * scale));
                    NativeImage scaled = new NativeImage(scaledWidth, scaledHeight, true);
                    for (int y = 0; y < scaledHeight; y++) {
                        int sourceY = Math.min(height - 1, (int) ((long) y * height / scaledHeight));
                        for (int x = 0; x < scaledWidth; x++) {
                            int sourceX = Math.min(width - 1, (int) ((long) x * width / scaledWidth));
                            scaled.setPixel(x, y, image.getPixel(sourceX, sourceY));
                        }
                    }
                    image.close();
                    image = scaled;
                    width = scaledWidth;
                    height = scaledHeight;
                }
                int slices = Math.max(1, definition.frames);
                if (slices > 1 && height % slices != 0) slices = 1;
                int frameHeight = height / slices;
                if (frameHeight <= 0) continue;
                for (int slice = 0; slice < slices; slice++) {
                    int[] pixels = new int[width * frameHeight];
                    for (int y = 0; y < frameHeight; y++) {
                        for (int x = 0; x < width; x++) {
                            pixels[y * width + x] = image.getPixel(x, slice * frameHeight + y);
                        }
                    }
                    out.add(new Frame(pixels, width, frameHeight));
                }
            } finally {
                image.close();
            }
        }
        return out;
    }

    private static Identifier textureId(String entry) {
        if (entry == null || entry.isEmpty()) return null;
        String text = entry.trim();
        int colon = text.indexOf(':');
        String namespace = colon < 0 ? "minecraft" : text.substring(0, colon);
        String path = colon < 0 ? text : text.substring(colon + 1);
        if (path.startsWith("textures/")) {
            if (!path.endsWith(".png")) path += ".png";
        } else {
            path = "textures/particle/" + path + ".png";
        }
        return Identifier.tryParse(namespace + ":" + path);
    }

    private static SpriteSet fallbackSet(String key) {
        return FALLBACKS.computeIfAbsent(key, ignored -> {
            TextureAtlasSprite sprite = fallback();
            return new SpriteSet(sprite.atlasLocation(), List.of(sprite),
                fallbackPage == null ? List.of() : List.of(fallbackPage));
        });
    }

    static TextureAtlasSprite fallback() {
        if (fallback != null) return fallback;
        try {
            Frame frame = new Frame(radial(16), 16, 16);
            Page page = nextPage();
            if (page == null || !page.add(frame)) {
                page = new Page(PAGES.size());
                PAGES.add(page);
                page.add(frame);
            }
            page.uploadIfDirty();
            fallbackPage = page;
            fallback = TextureAtlasSprite.createForMeshWorker(page.id,
                (float) frame.x / PAGE_SIZE, (float) (frame.x + frame.width) / PAGE_SIZE,
                (float) frame.y / PAGE_SIZE, (float) (frame.y + frame.height) / PAGE_SIZE);
        } catch (Throwable t) {
            // Last resort: the vanilla particle atlas' missing sprite.
            fallback = Minecraft.getInstance().getAtlasManager()
                .getAtlasOrThrow(Identifier.withDefaultNamespace("particles"))
                .missingSprite();
        }
        return fallback;
    }

    private static int[] radial(int size) {
        int[] pixels = new int[size * size];
        double center = (size - 1) / 2.0D;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double dx = (x - center) / center;
                double dy = (y - center) / center;
                double distance = Math.sqrt(dx * dx + dy * dy);
                double alpha = Math.max(0.0D, 1.0D - distance);
                alpha = alpha * alpha;
                pixels[y * size + x] = ((int) (alpha * 255.0D) << 24) | 0xFFFFFF;
            }
        }
        return pixels;
    }

    /** Releases every generated texture; called on a resource reload. */
    static void clear() {
        // A live particle can still hold a sprite from this generation. Closing the DynamicTexture
        // here would make it draw the missing texture until it expires, so retire the pages instead.
        // A bounded number is kept; the oldest pages are released only after several reloads.
        RETIRED.addAll(PAGES);
        PAGES.clear();
        while (RETIRED.size() > 32) {
            Page page = RETIRED.remove(0);
            try {
                Minecraft.getInstance().getTextureManager().release(page.id);
                page.texture.close();
            } catch (Throwable ignored) {
            }
        }
        SETS.clear();
        SHARED.clear();
        FALLBACKS.clear();
        fallback = null;
        fallbackPage = null;
        packingPage = null;
    }

    /** A stable frame index for a particle: random once, or animated over its lifetime. */
    static int frame(boolean randomSprite, RandomSource random, int chosen, int age, int lifetime, int frames) {
        if (frames <= 1) return 0;
        if (randomSprite) return chosen % frames;
        if (lifetime <= 0) return 0;
        int frame = (int) ((long) Math.max(0, age) * frames / Math.max(1, lifetime));
        return Math.max(0, Math.min(frames - 1, frame));
    }
}

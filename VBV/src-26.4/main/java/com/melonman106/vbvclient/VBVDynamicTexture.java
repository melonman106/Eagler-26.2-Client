package com.melonman106.vbvclient;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

/**
 * 26.4.1 replacement for the removed {@code DynamicTexture}.
 *
 * <p>It owns one {@link NativeImage}, one GPU texture ({@link TextureResources}) and registers
 * itself with the texture manager through an {@link ExternalTextureProvider}. Call
 * {@link #upload()} after changing the pixels so the GPU copy is updated.
 */
public final class VBVDynamicTexture implements TextureHandle {
    private static final Map<Identifier, VBVDynamicTexture> REGISTERED = new ConcurrentHashMap<>();

    private final NativeImage pixels;
    private final TextureResources resources;
    private Identifier registeredId;
    private boolean closed;

    public VBVDynamicTexture(Supplier<String> label, NativeImage image) {
        this.pixels = image;
        this.resources = TextureResources.from2dImage(label, image);
    }

    public VBVDynamicTexture(Supplier<String> label, int width, int height, boolean clear) {
        this(label, new NativeImage(width, height, clear));
    }

    /** Returns the texture registered under the id by {@link #register}, or null. */
    public static VBVDynamicTexture find(Identifier id) {
        return REGISTERED.get(id);
    }

    public NativeImage getPixels() {
        return this.pixels;
    }

    /** Copies the current pixels into the GPU texture. */
    public void upload() {
        if (this.closed) {
            return;
        }
        this.pixels.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), this.resources.texture());
    }

    /** Registers this texture with the texture manager, replacing any previous texture for the id. */
    public void register(TextureManager manager, Identifier id) {
        VBVDynamicTexture old = REGISTERED.put(id, this);
        if (old != null && old != this) {
            old.close();
        }
        this.registeredId = id;
        manager.registerProvider(id, new ExternalTextureProvider(this, this::dump));
    }

    private void dump(Identifier id, java.nio.file.Path directory) {
        if (!this.closed) {
            this.resources.dumpContents(id, directory);
        }
    }

    @Override
    public GpuTextureView textureView() {
        return this.resources.textureView();
    }

    @Override
    public GpuSampler sampler() {
        return this.resources.sampler();
    }

    public GpuTexture texture() {
        return this.resources.texture();
    }

    public boolean isClosed() {
        return this.closed;
    }

    /** Releases the GPU texture; the CPU image is not touched (callers may keep using it). */
    public void close() {
        if (this.closed) {
            return;
        }
        this.closed = true;
        if (this.registeredId != null) {
            REGISTERED.remove(this.registeredId, this);
        }
        this.resources.close();
    }
}

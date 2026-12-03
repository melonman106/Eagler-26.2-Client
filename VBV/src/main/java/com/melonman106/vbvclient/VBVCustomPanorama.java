package com.melonman106.vbvclient;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.ByteArrayInputStream;
import net.lax1dude.eaglercraft.v1_8.EagRuntime;
import net.lax1dude.eaglercraft.v1_8.internal.FileChooserResult;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * A single still image uploaded from the Extras &gt; Panoramas tab. It is kept in
 * browser storage and registered as a dynamic texture, so a player can use their
 * own PNG without rebuilding the client. Animated panoramas are still the
 * build-time MP4/GIF entries; this accepts a PNG because that is what the native
 * image decoder can read without a video pipeline.
 */
public final class VBVCustomPanorama {
    private static final String STORAGE_KEY = "vbv.custom_panorama";
    private static final Identifier TEXTURE = Identifier.fromNamespaceAndPath("vbvclient", "panorama/custom");
    private static final int MAX_BYTES = 8 * 1024 * 1024;

    private static boolean loaded;
    private static boolean available;
    private static boolean waiting;
    private static boolean changed;
    private static String status = "No custom panorama uploaded";

    private VBVCustomPanorama() {}

    /** True once a stored or just-uploaded image has been registered. */
    public static boolean available() {
        ensureLoaded();
        return available;
    }

    public static Identifier texture() {
        ensureLoaded();
        return TEXTURE;
    }

    public static String status() {
        return status;
    }

    /** The launcher calls this when it is rebuilt after an upload. */
    public static boolean consumeChanged() {
        boolean value = changed;
        changed = false;
        return value;
    }

    /** Opens the browser file picker; the result is polled from {@link #tick()}. */
    public static void startUpload() {
        if (waiting) return;
        waiting = true;
        status = "Choose a PNG image...";
        try {
            EagRuntime.displayFileChooser(null, "png");
        } catch (Throwable t) {
            waiting = false;
            status = "The file picker could not be opened: " + t.getMessage();
        }
    }

    public static void tick() {
        if (!waiting) return;
        try {
            if (!EagRuntime.fileChooserHasResult()) return;
            waiting = false;
            FileChooserResult result = EagRuntime.getFileChooserResult();
            EagRuntime.clearFileChooserResult();
            if (result == null || result.fileData == null || result.fileData.length == 0) {
                status = "Upload cancelled";
                return;
            }
            install(result.fileData);
        } catch (Throwable t) {
            waiting = false;
            status = "The image could not be read: " + t.getMessage();
        }
    }

    private static void install(byte[] bytes) {
        if (bytes.length > MAX_BYTES) {
            status = "That PNG is larger than 8 MB";
            return;
        }
        try {
            NativeImage image = NativeImage.read(new ByteArrayInputStream(bytes));
            if (image.getWidth() <= 0 || image.getHeight() <= 0) {
                image.close();
                status = "That PNG has no pixels";
                return;
            }
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null) {
                image.close();
                status = "The game is not ready yet";
                return;
            }
            // Replacing a registered texture: release the old one first so repeated uploads do
            // not leave a texture behind in the manager.
            if (available) {
                try {
                    minecraft.getTextureManager().release(TEXTURE);
                } catch (RuntimeException ignored) {
                    // It may already be gone.
                }
            }
            // DynamicTexture keeps the image for later uploads and closes it with the texture.
            // Do not close it here, or a texture reload would read a freed image.
            DynamicTexture texture = new DynamicTexture(() -> "VBV custom panorama", image);
            minecraft.getTextureManager().register(TEXTURE, texture);
            EagRuntime.setStorage(STORAGE_KEY, bytes);
            loaded = true;
            available = true;
            changed = true;
            status = "Custom panorama uploaded";
        } catch (Throwable t) {
            status = "That file is not a readable PNG: " + t.getMessage();
        }
    }

    private static void ensureLoaded() {
        if (loaded) return;
        try {
            byte[] bytes = EagRuntime.getStorage(STORAGE_KEY);
            if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) {
                loaded = true;
                return;
            }
            Minecraft minecraft = Minecraft.getInstance();
            // The config store loads before the texture manager exists on some launches; retry
            // the decode when the menu is actually drawn instead of giving up permanently.
            if (minecraft == null) return;
            NativeImage image = NativeImage.read(new ByteArrayInputStream(bytes));
            DynamicTexture texture = new DynamicTexture(() -> "VBV custom panorama", image);
            minecraft.getTextureManager().register(TEXTURE, texture);
            loaded = true;
            available = true;
            status = "Custom panorama loaded";
        } catch (Throwable t) {
            loaded = true;
            available = false;
            status = "The saved custom panorama could not be loaded: " + t.getMessage();
        }
    }

    /** True when bytes for a custom panorama have been saved, even before they are decoded. */
    public static boolean hasStored() {
        try {
            byte[] bytes = EagRuntime.getStorage(STORAGE_KEY);
            return bytes != null && bytes.length > 0 && bytes.length <= MAX_BYTES;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Draws the uploaded still, scaled to the menu. */
    public static void render(GuiGraphicsExtractor graphics, int width, int height) {
        ensureLoaded();
        if (!available) return;
        graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, 0, 0, 0, 0,
            width, height, width, height, width, height);
    }
}

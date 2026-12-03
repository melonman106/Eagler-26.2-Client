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
    /** A failed texture upload is retried at most this many times, three seconds apart. */
    private static final int MAX_LOAD_ATTEMPTS = 3;
    private static final long RETRY_DELAY_MILLIS = 3000L;

    private static boolean stored;
    private static byte[] storedBytes;
    /** True once the image is registered with the texture manager. */
    private static boolean loaded;
    private static boolean available;
    private static boolean waiting;
    private static boolean changed;
    private static int loadAttempts;
    private static long retryAfterMillis;
    /** When an empty storage read may be checked again, so a slow start cannot hide an upload. */
    private static long nextStorageCheckMillis;
    /** Empty while nothing has been uploaded; otherwise the last result, shown in the tab header. */
    private static String status = "";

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
        NativeImage image = decode(bytes, "That file is not a readable PNG");
        if (image == null) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            image.close();
            status = "The game is not ready yet";
            return;
        }
        // Save first: if browser storage refuses the image, the menu must not show a backdrop
        // that silently disappears on the next launch.
        try {
            EagRuntime.setStorage(STORAGE_KEY, bytes);
        } catch (Throwable t) {
            image.close();
            status = "The PNG could not be saved (browser storage may be full); try a smaller image.";
            return;
        }
        stored = true;
        storedBytes = bytes;
        loadAttempts = 0;
        // Rebuild the card list now, even if the texture itself cannot be shown: the header then
        // reports why instead of the saved upload being invisible until the screen is reopened.
        changed = true;
        if (!registerTexture(minecraft, image, "The PNG was saved but could not be shown: ")) {
            available = false;
            // Leave loaded false so the saved bytes get another chance instead of the upload
            // working for one frame and then vanishing.
            loaded = false;
            return;
        }
        loaded = true;
        available = true;
        // The image is owned by the registered texture now; the saved bytes are in storage.
        storedBytes = null;
        status = "Custom panorama uploaded";
    }

    /**
     * Decodes the saved image the first time a menu actually draws it. The tab lists the card from
     * the stored bytes alone, so a slow start cannot burn the retries before the GPU is ready.
     */
    private static void ensureLoaded() {
        if (loaded) return;
        if (!hasStored()) return;
        if (loadAttempts >= MAX_LOAD_ATTEMPTS) return;
        long now = System.currentTimeMillis();
        if (now < retryAfterMillis) return;
        loadAttempts++;
        retryAfterMillis = now + RETRY_DELAY_MILLIS;
        NativeImage image = decode(storedBytes, "The saved custom panorama could not be decoded");
        if (image == null) {
            // Corrupt or unsupported bytes will not decode on a later frame either.
            stored = false;
            storedBytes = null;
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            image.close();
            // Not an attempt: the texture manager does not exist yet. Retry on the next draw.
            loadAttempts = Math.max(0, loadAttempts - 1);
            retryAfterMillis = 0L;
            return;
        }
        if (!registerTexture(minecraft, image, "The saved custom panorama could not be shown: ")) {
            available = false;
            return;
        }
        loaded = true;
        available = true;
        storedBytes = null;
        status = "Custom panorama loaded";
    }

    /** Decodes one PNG and rejects an empty one; sets the status and returns null on failure. */
    private static NativeImage decode(byte[] bytes, String failure) {
        NativeImage image;
        try {
            image = NativeImage.read(new ByteArrayInputStream(bytes));
        } catch (Throwable t) {
            status = failure + ": " + t;
            return null;
        }
        if (image.getWidth() > 0 && image.getHeight() > 0) return image;
        image.close();
        status = failure + ": the image has no pixels";
        return null;
    }

    /** Registers the decoded image, closing it on failure. The texture manager closes the old one. */
    private static boolean registerTexture(Minecraft minecraft, NativeImage image, String failure) {
        DynamicTexture texture = null;
        try {
            texture = new DynamicTexture(() -> "VBV custom panorama", image);
            minecraft.getTextureManager().register(TEXTURE, texture);
            return true;
        } catch (Throwable t) {
            if (texture != null) texture.close(); else image.close();
            status = failure + t.getMessage();
            return false;
        }
    }

    /** True when bytes for a custom panorama have been saved, even before they are decoded. */
    public static boolean hasStored() {
        if (stored) return true;
        long now = System.currentTimeMillis();
        if (now < nextStorageCheckMillis) return false;
        // Throttle before touching storage, so a blocked API is not called on every frame.
        nextStorageCheckMillis = now + 5000L;
        try {
            byte[] bytes = EagRuntime.getStorage(STORAGE_KEY);
            if (bytes != null && bytes.length > 0 && bytes.length <= MAX_BYTES) {
                stored = true;
                storedBytes = bytes;
                nextStorageCheckMillis = 0L;
                return true;
            }
        } catch (Throwable ignored) {
            // Blocked or not ready; the deadline above waits before asking again.
        }
        return false;
    }

    /** Draws the uploaded still, scaled to the menu. */
    public static void render(GuiGraphicsExtractor graphics, int width, int height) {
        ensureLoaded();
        if (!available) return;
        graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, 0, 0, 0, 0,
            width, height, width, height, width, height);
    }
}

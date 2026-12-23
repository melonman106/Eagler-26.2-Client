package com.melonman106.vbvclient;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.textures.GpuTexture;
import org.teavm.jso.JSObject;

/**
 * What the shader pack hook needs from the WebGL 2 backend, which the game's own code cannot see (the backend lives in the
 * platform module, which depends on the game and not the other way round). The backend patch installs an implementation when it
 * makes the device ({@code VbvGlBridgeImpl} in the backend's package); anywhere else (a server, another backend) nothing is
 * installed and the shader pack stays off.
 */
public interface VBVGlBridge {
    /** The page's WebGL 2 context the game draws with. */
    JSObject gl();

    /** The WebGL buffer behind a game buffer, or null when it is not one of the backend's. */
    JSObject buffer(GpuBuffer buffer);

    /** The WebGL texture behind a game texture, or null when it is not one of the backend's. */
    JSObject texture(GpuTexture texture);

    /**
     * The shader pack changed the GL state behind the engine's back (programs, framebuffers, bound textures, blending ...): make it
     * forget what it believes is set, so that its next draw sets everything again.
     */
    void engineStateChanged();

    final class Holder {
        private static VBVGlBridge installed;

        private Holder() {}
    }

    static void install(VBVGlBridge bridge) {
        Holder.installed = bridge;
    }

    /** The installed bridge, or null. */
    static VBVGlBridge get() {
        return Holder.installed;
    }
}

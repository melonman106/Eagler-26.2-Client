package com.melonman106.vbvclient.shaderpack;

/** A shader pack that cannot be used at all (not a zip, no shaders folder, over a limit). Smaller trouble is reported as problems. */
public final class ShaderPackException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public ShaderPackException(String message) {
        super(message);
    }
}

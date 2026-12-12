package org.joml;

/** Test stand-in: the feed only copies a matrix. */
public class Matrix4f {
    public final float[] v = new float[16];

    public Matrix4f set(Matrix4f other) {
        System.arraycopy(other.v, 0, v, 0, 16);
        return this;
    }
}

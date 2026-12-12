package com.mojang.blaze3d;

/** Test stand-in with the same constants and field as the game's enum. */
public enum IndexType {
    SHORT(2),
    INT(4);

    public final int bytes;

    IndexType(int bytes) {
        this.bytes = bytes;
    }
}

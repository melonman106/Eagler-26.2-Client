package com.melonman106.vbvclient;

/** Test stand-in for the controller: the feed only asks whether a pack wants this frame's draws. */
public final class VBVShaderPack {
    public static boolean wanted = true;

    static boolean wantsDraws() {
        return wanted;
    }
}

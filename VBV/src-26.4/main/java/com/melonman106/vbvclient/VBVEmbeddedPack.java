package com.melonman106.vbvclient;

/** Descriptor for one resource pack bundled from {@code ModsPack/*.zip}. */
public record VBVEmbeddedPack(String id, String name, String description) {}

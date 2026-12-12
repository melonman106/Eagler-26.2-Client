package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;
import org.teavm.jso.JSObject;

/** Test stand-in for the page calls: records what the feed registers, numbering buffers the way the page does. */
final class VBVShaderPackJs {
    static final List<JSObject> vbos = new ArrayList<>();
    static final List<JSObject> ibos = new ArrayList<>();
    static int frames;

    static void beginFrame() {
        vbos.clear();
        ibos.clear();
        frames++;
    }

    static int addVbo(JSObject buffer) {
        vbos.add(buffer);
        return vbos.size() - 1;
    }

    static int addIbo(JSObject buffer) {
        ibos.add(buffer);
        return ibos.size() - 1;
    }
}

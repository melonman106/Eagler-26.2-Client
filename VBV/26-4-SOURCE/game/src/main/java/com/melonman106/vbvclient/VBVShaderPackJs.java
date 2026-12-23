package com.melonman106.vbvclient;

import org.teavm.jso.JSBody;
import org.teavm.jso.JSObject;
import org.teavm.jso.typedarrays.Int8Array;

/**
 * The calls into the page: the shader pack runtime files and hook.js (assets/vbvclient/shaderpack). Nothing here keeps state;
 * hook.js does, and its header says what each call means. Every call is made from the page's thread, the render thread.
 */
final class VBVShaderPackJs {
    private VBVShaderPackJs() {}

    /** Runs a script in the page's global scope. Returns "" or the error. */
    @JSBody(params = {"source"}, script = "try { (0, eval)(source); return ''; } catch (e) { return String(e && e.stack ? e.stack : e); }")
    static native String evaluate(String source);

    @JSBody(script = "return !!(globalThis.VbvPack && globalThis.VbvPack.hook && globalThis.VbvPack.createRuntimeSync);")
    static native boolean loaded();

    /** "colorBufferFloat,colorBufferHalfFloat,maxDrawBuffers" of the context. */
    @JSBody(params = {"gl"}, script = "return globalThis.VbvPack.hook.caps(gl);")
    static native String caps(JSObject gl);

    /** Starts decoding the bundle (asynchronous). Returns "" or the error. */
    @JSBody(params = {"gl", "bundle", "options"},
        script = "try { globalThis.VbvPack.hook.start(gl, bundle, JSON.parse(options)); return ''; } catch (e) { return String(e); }")
    static native String start(JSObject gl, String bundle, String options);

    @JSBody(script = "return globalThis.VbvPack.hook.status();")
    static native String status();

    @JSBody(script = "return globalThis.VbvPack.hook.message();")
    static native String message();

    /** Makes the runtime. Returns "" or the error. */
    @JSBody(script = "return globalThis.VbvPack.hook.build();")
    static native String build();

    @JSBody(script = "globalThis.VbvPack.hook.beginFrame();")
    static native void beginFrame();

    @JSBody(params = {"handle"}, script = "return globalThis.VbvPack.hook.addVbo(handle);")
    static native int addVbo(JSObject handle);

    @JSBody(params = {"handle"}, script = "return globalThis.VbvPack.hook.addIbo(handle);")
    static native int addIbo(JSObject handle);

    /** One frame: "ok", "skip: ..." or "error: ...". */
    @JSBody(params = {"block", "atlas", "lightmap", "color", "depth", "debug"},
        script = "return globalThis.VbvPack.hook.run(block, atlas, lightmap, color, depth, debug);")
    static native String run(Int8Array block, JSObject atlas, JSObject lightmap, JSObject color, JSObject depth, String debug);

    @JSBody(script = "return globalThis.VbvPack.hook.problems();")
    static native String problems();

    @JSBody(script = "return globalThis.VbvPack.hook.summary();")
    static native String summary();

    /** How far the pack's shadow maps reach in blocks (its shadowDistance), 0 when it has no shadow program. Valid once built. */
    @JSBody(script = "return globalThis.VbvPack.hook.shadowRange() | 0;")
    static native int shadowRange();

    @JSBody(script = "if (globalThis.VbvPack && globalThis.VbvPack.hook) globalThis.VbvPack.hook.dispose();")
    static native void dispose();
}

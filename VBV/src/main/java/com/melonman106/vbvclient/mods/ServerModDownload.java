package com.melonman106.vbvclient.mods;

import org.teavm.jso.JSBody;
import org.teavm.jso.typedarrays.ArrayBuffer;
import org.teavm.jso.typedarrays.Int8Array;

/**
 * Downloads one mod zip that a server asked for, over HTTPS, and checks it before the caller installs it.
 *
 * <p>The browser does the transfer. Only {@code https://} addresses are accepted, redirects must stay on HTTPS, the
 * file must be at most 24 MiB, its length must match what the server said, it must start like a ZIP, and its
 * SHA-256 must equal the hash in the server's message. If {@code crypto.subtle} is not available the download is
 * refused rather than installed unchecked. The bytes are handed over once and then dropped.</p>
 *
 * <p>The screen starts a download and polls {@link #state()} from its tick; no Java callback is needed.</p>
 */
public final class ServerModDownload {
    public enum State { IDLE, DOWNLOADING, DONE, ERROR }

    private static boolean initialized;

    private ServerModDownload() {}

    /** Starts a download, replacing any earlier one. {@code sha256} is the 64-character hex hash; {@code size} the expected bytes. */
    public static void start(String url, String sha256, long size) {
        initialize();
        startJS(url, sha256, (double) size);
    }

    public static State state() {
        String phase = textJS("phase");
        if ("downloading".equals(phase)) return State.DOWNLOADING;
        if ("done".equals(phase)) return State.DONE;
        if ("error".equals(phase)) return State.ERROR;
        return State.IDLE;
    }

    /** 0 to 100 while downloading, 100 when done. */
    public static int progress() {
        try {
            return numberJS("progress");
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Why the last download failed, or "". */
    public static String error() {
        try {
            String text = textJS("error");
            return text == null ? "" : text;
        } catch (Throwable t) {
            return "";
        }
    }

    /** The verified bytes, once, or null when there are none. Clears the download either way. */
    public static byte[] take() {
        ArrayBuffer buffer = bufferJS();
        clearJS();
        return buffer == null ? null : new Int8Array(buffer).copyToJavaArray();
    }

    /** Throws away any download that is in progress. */
    public static void reset() {
        clearJS();
    }

    private static void initialize() {
        if (initialized) return;
        initialized = true;
        initializeJS();
    }

    @JSBody(script = """
        window.VBVServerMods = (function () {
          var state = { phase: "idle", progress: 0, error: "", buffer: null };
          var MAX = 24 * 1024 * 1024;
          async function start(url, sha256, size) {
            state.phase = "downloading"; state.progress = 0; state.error = ""; state.buffer = null;
            try {
              if (String(url).toLowerCase().indexOf("https://") !== 0) throw new Error("the mod is not downloaded over HTTPS");
              var response = await fetch(url, { credentials: "omit", cache: "no-store", redirect: "follow" });
              if (!response.ok) throw new Error("download failed (HTTP " + response.status + ")");
              if (String(response.url || "").toLowerCase().indexOf("https://") !== 0) throw new Error("the download was redirected away from HTTPS");
              var declared = Number(response.headers.get("content-length")) || 0;
              if (declared > MAX) throw new Error("the mod is larger than 24 MiB");
              var total = declared || Number(size) || 0;
              var buffer;
              if (response.body && response.body.getReader) {
                var reader = response.body.getReader(), chunks = [], got = 0;
                for (;;) {
                  var part = await reader.read();
                  if (part.done) break;
                  chunks.push(part.value); got += part.value.length;
                  if (got > MAX) throw new Error("the mod is larger than 24 MiB");
                  if (total) state.progress = Math.min(99, Math.floor(got * 100 / total));
                }
                var merged = new Uint8Array(got), pos = 0;
                for (var i = 0; i < chunks.length; i++) { merged.set(chunks[i], pos); pos += chunks[i].length; }
                buffer = merged.buffer;
              } else {
                buffer = await response.arrayBuffer();
              }
              if (buffer.byteLength > MAX) throw new Error("the mod is larger than 24 MiB");
              if (size && buffer.byteLength !== Number(size)) throw new Error("the download size does not match what the server said");
              var head = new Uint8Array(buffer, 0, Math.min(4, buffer.byteLength));
              if (head.length < 4 || head[0] !== 0x50 || head[1] !== 0x4B) throw new Error("the download is not a ZIP file");
              if (!(window.crypto && window.crypto.subtle && window.crypto.subtle.digest)) throw new Error("this browser cannot verify the download");
              var digest = new Uint8Array(await window.crypto.subtle.digest("SHA-256", buffer));
              var actual = "";
              for (var j = 0; j < digest.length; j++) actual += (digest[j] < 16 ? "0" : "") + digest[j].toString(16);
              if (actual !== String(sha256).toLowerCase()) throw new Error("checksum mismatch, download discarded");
              state.buffer = buffer; state.phase = "done"; state.progress = 100;
            } catch (e) {
              state.phase = "error"; state.error = String((e && e.message) || e);
            }
          }
          return { state: state, start: start };
        })();
        """)
    private static native void initializeJS();

    @JSBody(params = {"url", "sha256", "size"}, script = "try { if (window.VBVServerMods) window.VBVServerMods.start(url, sha256, size); } catch (e) { console.error(e); }")
    private static native void startJS(String url, String sha256, double size);

    @JSBody(params = {"key"}, script = "try { return window.VBVServerMods ? String(window.VBVServerMods.state[key] || \"\") : \"\"; } catch (e) { return \"\"; }")
    private static native String textJS(String key);

    @JSBody(params = {"key"}, script = "try { return window.VBVServerMods ? (Number(window.VBVServerMods.state[key]) | 0) : 0; } catch (e) { return 0; }")
    private static native int numberJS(String key);

    @JSBody(script = "try { return window.VBVServerMods ? window.VBVServerMods.state.buffer : null; } catch (e) { return null; }")
    private static native ArrayBuffer bufferJS();

    @JSBody(script = "try { if (window.VBVServerMods) { window.VBVServerMods.state.buffer = null; window.VBVServerMods.state.phase = \"idle\"; window.VBVServerMods.state.progress = 0; window.VBVServerMods.state.error = \"\"; } } catch (e) { }")
    private static native void clearJS();
}

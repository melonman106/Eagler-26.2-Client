package com.melonman106.vbvclient;

import java.nio.charset.StandardCharsets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.teavm.jso.JSBody;

/**
 * Voice chat for servers that run the Eaglercraft Ranked Voice (ERV) plugin. ERV carries Simple Voice Chat
 * audio over the plugin channel {@code erv:voice}: JSON text messages and Opus audio frames (48 kHz, mono,
 * 20 ms) packed into custom payloads. This class is the transport and state face; a browser-side bridge
 * ({@code window.VBVErvVoiceBridge}) owns the protocol, the microphone, Opus encoding/decoding and 3D playback.
 *
 * <p>The bridge talks to the server through a queue: the Java tick drains outgoing JSON and audio packets and
 * calls the bridge with incoming payloads. Voice activates from microphone level, so no push-to-talk key is
 * needed; the existing Voice key (B) toggles mute while an ERV call is active. If the microphone is blocked the
 * player still joins as a listener and gets a notice.</p>
 */
public final class VBVErvVoice {
    private static final int MAX_FRAME = 2048;
    private static final int MAX_OUTGOING_PER_TICK = 64;

    private static boolean initialized;
    private static Connection connection;
    private static boolean sessionStarted;
    private static boolean channelRegistered;
    private static final byte[] REGISTER_CHANNEL = "erv:voice".getBytes(StandardCharsets.US_ASCII);
    private static long lastErrorAt;

    // Read once per client tick, not per frame, so drawing costs no interop calls.
    private static boolean available;
    private static boolean live;
    private static boolean muted;
    private static boolean tx;
    private static boolean autoJoin = true;
    private static boolean groupsOn;
    private static boolean showing;
    private static boolean active;
    private static int range = 48;
    private static int localLevel;
    private static int version;
    private static String phase = "idle";
    private static String notice = "";
    private static String selfName = "";
    private static String mic = "off";
    private static String micMessage = "";
    private static String groupMessage = "";
    private static String groupTone = "0";
    private static String inGroup = "";
    private static String[] peerRows = new String[0];
    private static String[] groupRows = new String[0];

    private VBVErvVoice() {}

    /** One ERV plugin message on {@code erv:voice}: the raw bytes after the channel identifier. */
    public record ErvPayload(byte[] data) implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<ErvPayload> TYPE =
            new CustomPacketPayload.Type<>(Identifier.parse("erv:voice"));
        public static final StreamCodec<FriendlyByteBuf, ErvPayload> STREAM_CODEC =
            CustomPacketPayload.codec(ErvPayload::write, ErvPayload::new);

        private ErvPayload(final FriendlyByteBuf input) {
            this(readAll(input));
        }

        private static byte[] readAll(final FriendlyByteBuf input) {
            int length = Math.min(input.readableBytes(), 4096);
            byte[] data = new byte[length];
            input.readBytes(data);
            return data;
        }

        private void write(final FriendlyByteBuf output) {
            output.writeBytes(this.data);
        }

        @Override
        public CustomPacketPayload.Type<ErvPayload> type() {
            return TYPE;
        }
    }

    /** Legacy channel registration on {@code minecraft:register}: Paper only sends a plugin message back when the
     *  client has registered that channel. The bytes are the channel name, US-ASCII. */
    public record RegisterPayload(byte[] data) implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<RegisterPayload> TYPE =
            new CustomPacketPayload.Type<>(Identifier.parse("minecraft:register"));
        public static final StreamCodec<FriendlyByteBuf, RegisterPayload> STREAM_CODEC =
            CustomPacketPayload.codec(RegisterPayload::write, RegisterPayload::new);

        private RegisterPayload(final FriendlyByteBuf input) {
            this(readAll(input));
        }

        private static byte[] readAll(final FriendlyByteBuf input) {
            int length = Math.min(input.readableBytes(), 4096);
            byte[] data = new byte[length];
            input.readBytes(data);
            return data;
        }

        private void write(final FriendlyByteBuf output) {
            output.writeBytes(this.data);
        }

        @Override
        public CustomPacketPayload.Type<RegisterPayload> type() {
            return TYPE;
        }
    }

    // ------------------------------------------------------------------------ lifecycle

    /** Safe to call often; the browser bridge is created once. */
    public static void initialize() {
        if (initialized) return;
        initialized = true;
        try {
            initializeJS();
        } catch (Throwable t) {
            initialized = false;
            logError("could not start the ERV voice bridge", t);
        }
    }

    /** Called when the play phase starts on a server connection. */
    public static void onJoin(Connection newConnection) {
        initialize();
        if (!initialized) return;
        connection = newConnection;
        sessionStarted = newConnection != null;
        channelRegistered = false;
        try {
            clearCached();
            if (newConnection != null) worldJoinedJS();
        } catch (Throwable t) {
            logError("could not start the ERV voice session", t);
        }
    }

    /** Called every client tick. Feeds the listener pose, drains outgoing packets and reads the HUD state. */
    public static void tick() {
        if (!initialized) return;
        Minecraft mc = Minecraft.getInstance();
        boolean inWorld = mc != null && mc.player != null && mc.level != null && connection != null;
        if (inWorld) {
            try {
                inWorld = connection.isConnected();
            } catch (Throwable ignored) {
                inWorld = false;
            }
        }
        if (!inWorld) {
            if (sessionStarted || connection != null) {
                connection = null;
                sessionStarted = false;
                channelRegistered = false;
                try {
                    worldLeftJS();
                } catch (Throwable ignored) {}
                clearCached();
            }
            return;
        }
        try {
            // Paper drops plugin messages to clients that did not register the channel, so tell the server once
            // per connection that this client listens on erv:voice. It goes out before the first who request.
            if (!channelRegistered) {
                connection.send(new ServerboundCustomPayloadPacket(new RegisterPayload(REGISTER_CHANNEL)));
                channelRegistered = true;
            }
            if (mc.player != null) {
                listenerJS(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                    mc.player.getYRot(), mc.player.getXRot());
            }
            int count = 0;
            while (count < MAX_OUTGOING_PER_TICK) {
                String item = pollJS();
                if (item == null || item.isEmpty()) break;
                byte[] payload = encodeOutgoing(item);
                if (payload != null && connection != null && connection.isConnected()) {
                    connection.send(new ServerboundCustomPayloadPacket(new ErvPayload(payload)));
                }
                count++;
            }
            parseSnapshot(snapshotJS());
            // Only one voice backend transmits at a time: ERV takes over from an active Friends call.
            if ((live || "connecting".equals(phase)) && VBVVoice.inCall()) VBVVoice.leave();
        } catch (Throwable t) {
            logError("ERV voice tick failed", t);
        }
    }

    /** Called from the custom payload handler for the channel {@code erv:voice}. */
    public static void receive(byte[] data) {
        if (!initialized || data == null || data.length < 2 || data.length > MAX_FRAME) return;
        try {
            if (data[0] == 0) {
                receiveTextJS(new String(data, 1, data.length - 1, StandardCharsets.UTF_8));
            } else if (data[0] == 1) {
                char[] chars = new char[data.length - 1];
                for (int i = 1; i < data.length; i++) chars[i - 1] = (char) (data[i] & 0xFF);
                receiveBinaryJS(new String(chars));
            }
        } catch (Throwable t) {
            logError("ERV voice receive failed", t);
        }
    }

    private static byte[] encodeOutgoing(String item) {
        if (item == null || item.length() < 2) return null;
        char kind = item.charAt(0);
        if (kind == 't') {
            byte[] json = item.substring(1).getBytes(StandardCharsets.UTF_8);
            if (json.length == 0 || json.length + 1 > MAX_FRAME) return null;
            byte[] out = new byte[json.length + 1];
            out[0] = 0;
            System.arraycopy(json, 0, out, 1, json.length);
            return out;
        }
        if (kind == 'b') {
            int n = item.length() - 1;
            if (n < 3 || n + 1 > MAX_FRAME) return null;
            byte[] out = new byte[n + 1];
            out[0] = 1;
            for (int i = 0; i < n; i++) out[i + 1] = (byte) item.charAt(i + 1);
            return out;
        }
        return null;
    }

    // ------------------------------------------------------------------------ actions

    /** The configured Voice key: mute ERV when an ERV call is active, otherwise mute Friends voice. */
    public static void onVoiceKey() {
        if (initialized && active) callActionJS("toggleMute", "", "", "");
        else VBVVoice.toggleMute();
    }

    public static void toggleMute() {
        initialize();
        if (initialized) callActionJS("toggleMute", "", "", "");
    }

    public static void toggleAutoJoin() {
        initialize();
        if (initialized) callActionJS("toggleAutoJoin", "", "", "");
    }

    public static void join() {
        initialize();
        if (initialized) callActionJS("join", "", "", "");
    }

    public static void leave() {
        initialize();
        if (initialized) callActionJS("leave", "", "", "");
    }

    public static void retryMic() {
        initialize();
        if (initialized) callActionJS("retryMic", "", "", "");
    }

    public static void groupNew(String name, String password, String type) {
        initialize();
        if (!initialized) return;
        callActionJS("groupNew", name == null ? "" : name, password == null ? "" : password,
            type == null ? "normal" : type);
    }

    public static void groupJoin(String id, String password) {
        initialize();
        if (!initialized) return;
        callActionJS("groupJoin", id == null ? "" : id, password == null ? "" : password, "");
    }

    public static void groupLeave() {
        initialize();
        if (initialized) callActionJS("groupLeave", "", "", "");
    }

    // ------------------------------------------------------------------------ HUD / screen state

    public static boolean showing() { return initialized && showing; }
    public static boolean available() { return initialized && available; }
    public static boolean isLive() { return initialized && live; }
    public static boolean isMuted() { return initialized && muted; }
    public static boolean autoJoin() { return !initialized || autoJoin; }
    public static boolean groupsOn() { return initialized && groupsOn; }
    public static String phase() { return initialized ? phase : "idle"; }
    public static String notice() { return initialized ? notice : ""; }
    public static String selfName() { return initialized ? selfName : ""; }
    public static int range() { return range; }
    public static int localLevel() { return initialized ? localLevel : 0; }
    public static String mic() { return initialized ? mic : "off"; }
    public static String micMessage() { return initialized ? micMessage : ""; }
    public static String groupMessage() { return initialized ? groupMessage : ""; }
    public static int groupTone() { return parseInt(groupTone, 0); }
    public static String inGroup() { return initialized ? inGroup : ""; }
    public static String[] peerRows() { return peerRows; }
    public static String[] groupRows() { return groupRows; }
    public static int version() { return initialized ? version : 0; }

    /** Draws the ERV voice HUD icon when ERV is in a call or has a notice to show. */
    public static void render(GuiGraphicsExtractor graphics) {
        if (!initialized || !showing) return;
        VBVVoice.drawHudIcon(graphics, live, muted || !tx, notice);
    }

    // ------------------------------------------------------------------------ cache

    private static void parseSnapshot(String raw) {
        if (raw == null || raw.isEmpty()) return;
        String[] lines = raw.split("\n", -1);
        StringBuilder peersOut = new StringBuilder();
        StringBuilder groupsOut = new StringBuilder();
        int peerCount = 0;
        int groupCount = 0;
        for (String line : lines) {
            if (line.length() < 2 || line.charAt(1) != '\t') continue;
            char tag = line.charAt(0);
            String value = line.substring(2);
            switch (tag) {
                case 'V' -> version = parseInt(value, version);
                case 'A' -> available = "1".equals(value);
                case 'L' -> live = "1".equals(value);
                case 'P' -> phase = value;
                case 'M' -> muted = "1".equals(value);
                case 'T' -> tx = "1".equals(value);
                case 'C' -> mic = value;
                case 'J' -> autoJoin = "1".equals(value);
                case 'O' -> groupsOn = "1".equals(value);
                case 'R' -> range = parseInt(value, range);
                case 'U' -> selfName = value;
                case 'E' -> groupMessage = value;
                case 'H' -> groupTone = value;
                case 'W' -> micMessage = value;
                case 'N' -> notice = value;
                case 'I' -> inGroup = value;
                case 'G' -> localLevel = Math.max(0, Math.min(100, parseInt(value, 0)));
                case 'X' -> {
                    if (groupCount++ > 0) groupsOut.append('\n');
                    groupsOut.append(value);
                }
                case 'Q' -> {
                    if (peerCount++ > 0) peersOut.append('\n');
                    peersOut.append(value);
                }
                default -> {}
            }
        }
        groupRows = groupCount == 0 ? new String[0] : groupsOut.toString().split("\n", -1);
        peerRows = peerCount == 0 ? new String[0] : peersOut.toString().split("\n", -1);
        active = live || "connecting".equals(phase);
        showing = live || active || !notice.isEmpty();
    }

    private static void clearCached() {
        available = false;
        live = false;
        muted = false;
        tx = false;
        autoJoin = true;
        groupsOn = false;
        showing = false;
        active = false;
        range = 48;
        localLevel = 0;
        version = 0;
        phase = "idle";
        notice = "";
        selfName = "";
        mic = "off";
        micMessage = "";
        groupMessage = "";
        groupTone = "0";
        inGroup = "";
        peerRows = new String[0];
        groupRows = new String[0];
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static void logError(String message, Throwable t) {
        long now = System.currentTimeMillis();
        if (now - lastErrorAt < 5000L) return;
        lastErrorAt = now;
        System.err.println("[VBV ERV voice] " + message + ": " + t);
    }

    // ------------------------------------------------------------------------ browser bridge

    // Keep the leading assignment: TeaVM's wasm-gc AST printer removes the parentheses
    // around a bare leading "(function () { ... })();" statement, and new Function() then
    // fails with "Function statements require a function name". Assigning the IIFE prints
    // as a valid function expression.
    @JSBody(script = """
        var vbvErvVoiceInit = (function () {
          if (window.VBVErvVoiceBridge && window.VBVErvVoiceBridge.initialized) return;
          var TAB = String.fromCharCode(9);
          var NL = String.fromCharCode(10);
          var RATE = 48000;
          var FRAME = 960;
          var MAX_OPUS_OUT = 1024;
          var MAX_OPUS_IN = 1024;
          var MAX_MESSAGE = 2048;
          var HB_EVERY = 5000;
          var HB_DEAD = 12000;
          var NOTICE_MS = 8000;
          var VAD_THRESHOLD = 0.1;
          var TAIL_MS = 300;
          var FLOOR_DB = -50;
          var REF_DISTANCE = 4;
          var JITTER_BASE = 0.06;
          var JITTER_MAX = 0.3;
          var AUTO_JOIN_KEY = "vbv.erv.autoJoin";
          var GESTURES = ["pointerdown", "mousedown", "keydown", "touchend"];

          function nowMs() {
            try { return performance.now(); } catch (e) { return Date.now(); }
          }
          function clamp(v, a, b) { return v < a ? a : (v > b ? b : v); }
          function cleanText(s) {
            var text = String(s == null ? "" : s);
            var out = "";
            for (var i = 0; i < text.length; i++) {
              var code = text.charCodeAt(i);
              out += (code < 32 || code === 127) ? " " : text.charAt(i);
            }
            return out;
          }
          function errName(e) { return e && e.name ? String(e.name) : String(e); }
          function stopStream(stream) {
            try { stream.getTracks().forEach(function (t) { t.stop(); }); } catch (e) {}
          }
          function loadBool(key, fallback) {
            try {
              var v = window.localStorage ? window.localStorage.getItem(key) : null;
              if (v === "0") return false;
              if (v === "1") return true;
            } catch (e) {}
            return fallback;
          }
          function saveBool(key, value) {
            try { if (window.localStorage) window.localStorage.setItem(key, value ? "1" : "0"); } catch (e) {}
          }

          var state = {
            version: 0,
            worldActive: false,
            available: false,
            phase: "idle",
            wantVoice: false,
            serverId: "",
            self: "",
            range: 48,
            hb: false,
            awaiting: "",
            lastWhoAt: 0,
            lastJoinAt: 0,
            joinTries: 0,
            discoverTries: 0,
            retrying: false,
            reconnectTries: 0,
            pingAt: 0,
            recvAt: 0,
            muted: false,
            mic: "off",
            micMessage: "",
            notice: "",
            noticeTimer: 0,
            autoJoin: loadBool(AUTO_JOIN_KEY, true),
            groupsOn: false,
            groups: [],
            inGroup: "",
            groupMessage: "",
            groupTone: 0,
            pendingGroup: "",
            localLevel: 0,
            support: null,
            supportPromise: null,
            encConfig: null
          };
          var outQueue = [];
          var ctx = null, master = null, gesturesHooked = false, listenerState = null;
          var capture = null;
          var tapSource = [
            "class VbvErvTap extends AudioWorkletProcessor {",
            "  constructor() {",
            "    super();",
            "    this.size = Math.max(128, Math.round(sampleRate / 50));",
            "    this.buf = new Float32Array(this.size);",
            "    this.pos = 0;",
            "  }",
            "  process(inputs) {",
            "    var input = inputs[0] && inputs[0][0];",
            "    if (input) {",
            "      for (var i = 0; i < input.length; i++) {",
            "        this.buf[this.pos++] = input[i];",
            "        if (this.pos === this.size) {",
            "          this.port.postMessage({ buf: this.buf, time: currentTime }, [this.buf.buffer]);",
            "          this.buf = new Float32Array(this.size);",
            "          this.pos = 0;",
            "        }",
            "      }",
            "    }",
            "    return true;",
            "  }",
            "}",
            "registerProcessor('vbv-erv-tap', VbvErvTap);"
          ].join(NL);

          function bump() { state.version++; }

          function clearNotice() {
            state.notice = "";
            if (state.noticeTimer) {
              try { window.clearTimeout(state.noticeTimer); } catch (e) {}
              state.noticeTimer = 0;
            }
          }
          function setNotice(text, ms) {
            clearNotice();
            state.notice = text ? String(text) : "";
            if (state.notice) {
              state.noticeTimer = window.setTimeout(function () {
                state.notice = "";
                state.noticeTimer = 0;
                bump();
              }, ms || NOTICE_MS);
            }
            bump();
          }

          function queueText(obj) {
            if (outQueue.length > 300) return;
            outQueue.push("t" + JSON.stringify(obj));
          }
          function queueAudio(seq, opus) {
            if (outQueue.length > 300) return;
            var head = String.fromCharCode(seq >> 8 & 255, seq & 255);
            outQueue.push("b" + head + String.fromCharCode.apply(null, opus));
          }

          // --------------------------------------------------------------- audio context

          function hookGestures() {
            if (gesturesHooked) return;
            gesturesHooked = true;
            var handler = function () { resumeAudio(); };
            for (var i = 0; i < GESTURES.length; i++) {
              try { window.addEventListener(GESTURES[i], handler, true); } catch (e) {}
            }
          }
          function ensureAudio() {
            if (ctx) return ctx;
            var AC = window.AudioContext || window.webkitAudioContext;
            if (!AC) return null;
            try { ctx = new AC({ sampleRate: RATE, latencyHint: "interactive" }); }
            catch (e) {
              try { ctx = new AC(); } catch (e2) { ctx = null; return null; }
            }
            master = ctx.createGain();
            master.gain.value = 1;
            master.connect(ctx.destination);
            hookGestures();
            applyListener(true);
            resumeAudio();
            return ctx;
          }
          function resumeAudio() {
            try {
              if (ctx && ctx.state === "suspended" && ctx.resume) ctx.resume().catch(function () {});
            } catch (e) {}
            try {
              if (capture && capture.ctx && capture.ctx !== ctx && capture.ctx.state === "suspended" && capture.ctx.resume) {
                capture.ctx.resume().catch(function () {});
              }
            } catch (e) {}
          }

          function checkSupport() {
            if (state.supportPromise) return state.supportPromise;
            state.support = "?";
            state.supportPromise = new Promise(function (resolve) {
              function finish(text) { state.support = text; resolve(text); }
              try {
                var AC = window.AudioContext || window.webkitAudioContext;
                if (!AC) { finish("Your browser can't play voice chat."); return; }
                var md = window.navigator && window.navigator.mediaDevices;
                if (!md || typeof md.getUserMedia !== "function") {
                  finish(window.isSecureContext === false ? "Voice chat needs a secure (https) page." : "Your browser can't use a microphone.");
                  return;
                }
                if (typeof window.AudioEncoder !== "function" || typeof window.AudioDecoder !== "function" ||
                    typeof window.AudioData !== "function" || typeof window.EncodedAudioChunk !== "function" ||
                    typeof window.AudioEncoder.isConfigSupported !== "function" ||
                    typeof window.AudioDecoder.isConfigSupported !== "function") {
                  finish("Your browser can't do voice chat. Update it, or use Chrome or Edge.");
                  return;
                }
                var full = { codec: "opus", sampleRate: RATE, numberOfChannels: 1, bitrate: 24000, opus: { frameDuration: 20000 } };
                var plain = { codec: "opus", sampleRate: RATE, numberOfChannels: 1, bitrate: 24000 };
                window.AudioEncoder.isConfigSupported(full).then(function (r1) {
                  if (r1 && r1.supported) return full;
                  return window.AudioEncoder.isConfigSupported(plain).then(function (r2) {
                    return r2 && r2.supported ? plain : null;
                  });
                }).then(function (cfg) {
                  if (!cfg) { finish("Your browser can't send voice (no Opus encoder)."); return; }
                  state.encConfig = cfg;
                  return window.AudioDecoder.isConfigSupported({ codec: "opus", sampleRate: RATE, numberOfChannels: 1 }).then(function (r3) {
                    finish(r3 && r3.supported ? "" : "Your browser can't play voice (no Opus decoder).");
                  });
                }).catch(function (e) { finish("Voice chat check failed (" + errName(e) + ")."); });
              } catch (e) { finish("Voice chat check failed (" + errName(e) + ")."); }
            });
            return state.supportPromise;
          }

          // --------------------------------------------------------------- listener / peers

          function setParam(param, value, t) {
            try { param.setTargetAtTime(value, t, 0.04); }
            catch (e) { try { param.value = value; } catch (e2) {} }
          }
          function setPosition(node, x, y, z, jump) {
            if (!node) return;
            if (node.positionX && node.positionY && node.positionZ) {
              if (jump) {
                try { node.positionX.value = x; node.positionY.value = y; node.positionZ.value = z; } catch (e) {}
              } else if (ctx) {
                var t = ctx.currentTime;
                setParam(node.positionX, x, t);
                setParam(node.positionY, y, t);
                setParam(node.positionZ, z, t);
              }
            } else if (node.setPosition) {
              try { node.setPosition(x, y, z); } catch (e) {}
            }
          }
          function applyListener(jump) {
            if (!ctx || !listenerState) return;
            var L = ctx.listener;
            if (!L) return;
            var yaw = listenerState[3] * Math.PI / 180;
            var pitch = listenerState[4] * Math.PI / 180;
            var fx = -Math.sin(yaw) * Math.cos(pitch);
            var fy = -Math.sin(pitch);
            var fz = Math.cos(yaw) * Math.cos(pitch);
            var ux = -Math.sin(yaw) * Math.sin(pitch);
            var uy = Math.cos(pitch);
            var uz = Math.cos(yaw) * Math.sin(pitch);
            if (L.forwardX && L.upX) {
              if (L.positionX) {
                if (jump) {
                  try { L.positionX.value = listenerState[0]; L.positionY.value = listenerState[1]; L.positionZ.value = listenerState[2]; } catch (e) {}
                } else {
                  var t = ctx.currentTime;
                  setParam(L.positionX, listenerState[0], t);
                  setParam(L.positionY, listenerState[1], t);
                  setParam(L.positionZ, listenerState[2], t);
                }
              }
              var t2 = ctx.currentTime;
              setParam(L.forwardX, fx, t2);
              setParam(L.forwardY, fy, t2);
              setParam(L.forwardZ, fz, t2);
              setParam(L.upX, ux, t2);
              setParam(L.upY, uy, t2);
              setParam(L.upZ, uz, t2);
            } else if (L.setPosition && L.setOrientation) {
              try {
                L.setPosition(listenerState[0], listenerState[1], listenerState[2]);
                L.setOrientation(fx, fy, fz, ux, uy, uz);
              } catch (e) {}
            }
          }

          function makeJitter() {
            return {
              base: JITTER_BASE, target: JITTER_BASE, max: JITTER_MAX,
              anchor: 0, index: 0, end: 0, lastSeq: -1, lastAt: -1, calmSince: 0
            };
          }
          function jitterPlace(jb, now, seq, dur) {
            var delta = jb.lastSeq < 0 ? 0 : (seq - jb.lastSeq + 32768 & 65535) - 32768;
            var burst = jb.lastSeq < 0 || delta > 10 || delta < -50 || (delta <= 0 && now - jb.lastAt > 0.25);
            if (!burst && delta <= 0) return -1;
            jb.lastSeq = seq;
            jb.lastAt = now;
            var at;
            if (burst) {
              if (now - jb.calmSince > 5 && jb.target > jb.base) {
                jb.target = Math.max(jb.base, jb.target - 0.02);
                jb.calmSince = now;
              }
              jb.index = 0;
              jb.anchor = Math.max(now + jb.target, jb.end);
              at = jb.anchor;
            } else {
              jb.index += delta;
              at = jb.anchor + jb.index * dur;
              if (at < now + 0.005) {
                jb.target = Math.min(jb.max, jb.target + 0.02);
                jb.calmSince = now;
                jb.index = 0;
                jb.anchor = Math.max(now + jb.target, jb.end);
                at = jb.anchor;
              } else if (at > now + jb.target + 0.15) {
                jb.index -= delta;
                return -1;
              }
            }
            jb.end = at + dur;
            return at;
          }

          var peers = new Map();

          function newPeer(i, name) {
            return {
              i: i, name: name, centered: false, x: 0, y: 0, z: 0, hasPos: false, d: 0,
              decoder: null, decoderErrorAt: 0, pendingSeqs: [], timestamp: 0,
              jitter: makeJitter(), level: 0, levelAt: -1, gain: null, panner: null, gone: false
            };
          }
          function makePanner() {
            var c = ensureAudio();
            if (!c) return null;
            var pan = c.createPanner();
            pan.panningModel = "HRTF";
            pan.distanceModel = "linear";
            pan.refDistance = REF_DISTANCE;
            pan.maxDistance = Math.max(REF_DISTANCE + 1, state.range || 48);
            pan.rolloffFactor = 1;
            return pan;
          }
          function peerMaxDistance(peer) { return Math.max(REF_DISTANCE + 1, peer.d || state.range || 48); }
          function positionPeer(peer, jump) {
            if (!peer.panner || !peer.hasPos) return;
            setPosition(peer.panner, peer.x, peer.y, peer.z, jump);
          }
          function rewirePeer(peer) {
            if (!peer.gain) return;
            try { peer.gain.disconnect(); } catch (e) {}
            if (peer.panner) { try { peer.panner.disconnect(); } catch (e) {} }
            if (peer.centered) {
              try { peer.gain.connect(master); } catch (e) {}
            } else {
              if (!peer.panner) peer.panner = makePanner();
              if (peer.panner) {
                peer.panner.maxDistance = peerMaxDistance(peer);
                try { peer.gain.connect(peer.panner); peer.panner.connect(master); } catch (e) {}
                positionPeer(peer, true);
              } else {
                try { peer.gain.connect(master); } catch (e) {}
              }
            }
          }
          function ensurePeerNodes(peer) {
            var c = ensureAudio();
            if (!c || !master || peer.gain || peer.gone) return;
            peer.gain = c.createGain();
            peer.gain.gain.value = 1;
            rewirePeer(peer);
          }
          function dropPeer(peer) {
            if (!peer) return;
            peer.gone = true;
            peers.delete(peer.i);
            try { if (peer.decoder && peer.decoder.state !== "closed") peer.decoder.close(); } catch (e) {}
            peer.decoder = null;
            peer.pendingSeqs = [];
            try { if (peer.gain) peer.gain.disconnect(); } catch (e) {}
            try { if (peer.panner) peer.panner.disconnect(); } catch (e) {}
            peer.gain = null;
            peer.panner = null;
            bump();
          }
          function clearPeers() {
            var list = [];
            peers.forEach(function (p) { list.push(p); });
            for (var i = 0; i < list.length; i++) dropPeer(list[i]);
            peers.clear();
          }
          function addPeer(i, n) {
            i = Number(i);
            if (!isFinite(i) || i < 0 || i > 65535 || typeof n !== "string" || !n) return null;
            var old = peers.get(i);
            if (old) dropPeer(old);
            var peer = newPeer(i, n);
            peers.set(i, peer);
            bump();
            return peer;
          }

          // --------------------------------------------------------------- decoding / playback

          function copyAudioData(ad, buf) {
            try { ad.copyTo(buf, { planeIndex: 0, format: "f32-planar" }); return; } catch (e) {}
            try { ad.copyTo(buf, { planeIndex: 0 }); } catch (e) {}
          }
          function decoded(peer, ad) {
            var seq = peer.pendingSeqs.shift();
            try {
              if (peer.gone || !ctx || seq === undefined) return;
              var frames = ad.numberOfFrames | 0;
              var sampleRate = ad.sampleRate | 0;
              if (frames <= 0 || sampleRate <= 0) return;
              var buf = new Float32Array(frames);
              copyAudioData(ad, buf);
              var level = levelOf(buf, 0, frames);
              var t = nowMs();
              peer.level = Math.max(level * 100, peer.level * 0.7);
              peer.levelAt = t;
              if (ctx.state !== "running") { resumeAudio(); return; }
              var when = jitterPlace(peer.jitter, ctx.currentTime, seq, frames / sampleRate);
              if (when < 0) return;
              if (!peer.gain) ensurePeerNodes(peer);
              if (!peer.gain) return;
              var audioBuf = ctx.createBuffer(1, frames, sampleRate);
              if (audioBuf.copyToChannel) audioBuf.copyToChannel(buf, 0);
              else audioBuf.getChannelData(0).set(buf);
              var src = ctx.createBufferSource();
              src.buffer = audioBuf;
              src.connect(peer.gain);
              src.start(when);
            } catch (e) {
            } finally {
              try { ad.close(); } catch (e) {}
            }
          }
          function peerFrame(peer, seq, opus) {
            if (!peer || peer.gone) return;
            if (!opus || opus.length < 1 || opus.length > MAX_OPUS_IN) return;
            if (!ensureAudio()) return;
            ensurePeerNodes(peer);
            if (!peer.decoder || peer.decoder.state === "closed") {
              if (nowMs() - peer.decoderErrorAt < 1000) return;
              var failed = false;
              try {
                peer.pendingSeqs = [];
                peer.jitter = makeJitter();
                peer.decoder = new window.AudioDecoder({
                  output: function (ad) { decoded(peer, ad); },
                  error: function () {
                    peer.decoder = null;
                    peer.decoderErrorAt = nowMs();
                    peer.pendingSeqs = [];
                  }
                });
                peer.decoder.configure({ codec: "opus", sampleRate: RATE, numberOfChannels: 1 });
              } catch (e) {
                failed = true;
              }
              if (failed || !peer.decoder) {
                peer.decoder = null;
                peer.decoderErrorAt = nowMs();
                return;
              }
            }
            if (peer.decoder.decodeQueueSize > 10) return;
            peer.timestamp += 20000;
            peer.pendingSeqs.push(seq);
            if (peer.pendingSeqs.length > 60) peer.pendingSeqs.shift();
            try {
              peer.decoder.decode(new window.EncodedAudioChunk({
                type: "key", timestamp: peer.timestamp, data: opus
              }));
            } catch (e) {
              peer.pendingSeqs.pop();
            }
          }

          // --------------------------------------------------------------- capture / encoding

          function levelOf(samples, offset, length) {
            var sum = 0;
            for (var i = 0; i < length; i++) {
              var v = samples[offset + i];
              sum += v * v;
            }
            var rms = Math.sqrt(sum / Math.max(1, length));
            if (!(rms > 0)) return 0;
            return clamp((20 * Math.log(rms) / Math.LN10 - FLOOR_DB) / -FLOOR_DB, 0, 1);
          }

          function Framer(inRate, onFrame) {
            this.step = inRate / RATE;
            this.pos = 0;
            this.prev = 0;
            this.out = new Float32Array(FRAME);
            this.count = 0;
            this.onFrame = onFrame;
          }
          Framer.prototype.emit = function (v) {
            this.out[this.count++] = v;
            if (this.count === FRAME) {
              var frame = this.out;
              this.out = new Float32Array(FRAME);
              this.count = 0;
              this.onFrame(frame);
            }
          };
          Framer.prototype.push = function (chunk) {
            var len = chunk.length;
            if (!len) return;
            if (this.step === 1) {
              for (var i = 0; i < len; i++) this.emit(chunk[i]);
              return;
            }
            var p = this.pos;
            while (p <= len - 1) {
              var k = Math.floor(p);
              var f = p - k;
              var a = k < 0 ? this.prev : chunk[k];
              var b = k + 1 < len ? chunk[k + 1] : a;
              this.emit(a + (b - a) * f);
              p += this.step;
            }
            this.prev = chunk[len - 1];
            this.pos = p - len;
          };

          function stopCapture() {
            var cap = capture;
            capture = null;
            state.localLevel = 0;
            if (cap) {
              cap.done = true;
              try { if (cap.tap) { cap.tap.disconnect(); if (cap.tap.port) cap.tap.port.onmessage = null; } } catch (e) {}
              try { if (cap.source) cap.source.disconnect(); } catch (e) {}
              try { if (cap.sink) cap.sink.disconnect(); } catch (e) {}
              try { if (cap.encoder && cap.encoder.state !== "closed") cap.encoder.close(); } catch (e) {}
              if (cap.stream) stopStream(cap.stream);
              try { if (cap.ownCtx && cap.ctx) cap.ctx.close(); } catch (e) {}
            }
            if (state.mic !== "off") { state.mic = "off"; bump(); }
          }
          function micFail(cap, text) {
            if (cap && capture !== cap) return;
            capture = null;
            if (cap) {
              cap.done = true;
              try { if (cap.tap) cap.tap.disconnect(); } catch (e) {}
              try { if (cap.source) cap.source.disconnect(); } catch (e) {}
              try { if (cap.sink) cap.sink.disconnect(); } catch (e) {}
              try { if (cap.encoder && cap.encoder.state !== "closed") cap.encoder.close(); } catch (e) {}
              if (cap.stream) stopStream(cap.stream);
              try { if (cap.ownCtx && cap.ctx) cap.ctx.close(); } catch (e) {}
            }
            state.localLevel = 0;
            state.mic = "error";
            state.micMessage = text;
            setNotice(text, 10000);
            bump();
          }
          function describeMicError(e) {
            var name = errName(e);
            if (name === "NotAllowedError" || name === "SecurityError") {
              return "The microphone is blocked. Allow it for this page in the browser's site settings.";
            }
            if (name === "NotFoundError" || name === "OverconstrainedError") return "No microphone was found.";
            if (name === "NotReadableError") return "The microphone is in use by another app.";
            return "Microphone failed (" + name + ").";
          }

          function startCapture() {
            if (state.phase !== "live" || capture) return;
            ensureAudio();
            var cap = {
              done: false, stream: null, ctx: null, ownCtx: false, source: null, sink: null, tap: null,
              framer: null, encoder: null, encoderErrorAt: 0, meta: [], seq: 0, timestamp: 0, voiceUntil: 0
            };
            capture = cap;
            state.mic = "starting";
            state.micMessage = "";
            bump();
            Promise.resolve(checkSupport()).then(function () {
              if (capture !== cap || state.phase !== "live") return;
              if (state.support !== "") { micFail(cap, state.support); return; }
              requestMic(cap);
            });
          }
          function requestMic(cap) {
            var md = window.navigator && window.navigator.mediaDevices;
            if (!md || typeof md.getUserMedia !== "function") {
              micFail(cap, "Your browser can't use a microphone.");
              return;
            }
            var request;
            try {
              request = md.getUserMedia({
                audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true, channelCount: 1 },
                video: false
              });
            } catch (e) {
              micFail(cap, describeMicError(e));
              return;
            }
            Promise.resolve(request).then(function (stream) {
              if (capture !== cap || state.phase !== "live" || cap.done) { stopStream(stream); return; }
              cap.stream = stream;
              var track = stream.getAudioTracks()[0];
              if (track) {
                track.addEventListener("ended", function () {
                  if (capture === cap) micFail(cap, "The microphone stopped working.");
                });
              }
              buildCapture(cap, stream);
            }, function (e) {
              if (capture !== cap) return;
              micFail(cap, describeMicError(e));
            });
          }
          function buildCapture(cap, stream) {
            var c = ensureAudio();
            var source = null;
            try {
              if (!c) throw new Error("no audio context");
              source = c.createMediaStreamSource(stream);
            } catch (e) {
              try {
                var AC = window.AudioContext || window.webkitAudioContext;
                c = new AC();
                cap.ownCtx = true;
                cap.ctx = c;
                source = c.createMediaStreamSource(stream);
              } catch (e2) {
                micFail(cap, "Your browser can't use the microphone.");
                return;
              }
            }
            cap.ctx = c;
            cap.source = source;
            cap.sink = c.createGain();
            cap.sink.gain.value = 0;
            cap.sink.connect(c.destination);
            cap.framer = new Framer(c.sampleRate || RATE, function (frame) { processFrame(cap, frame); });
            openEncoder(cap);
            startTap(cap, c);
          }
          function startTap(cap, c) {
            if (cap !== capture || cap.done || cap.ctx !== c) return;
            if (!c.audioWorklet || typeof window.AudioWorkletNode !== "function") {
              startScriptTap(cap, c);
              return;
            }
            try {
              if (!c.vbvTapLoaded) {
                var url = window.URL.createObjectURL(new window.Blob([tapSource], { type: "application/javascript" }));
                c.vbvTapLoaded = c.audioWorklet.addModule(url);
                try { window.URL.revokeObjectURL(url); } catch (e) {}
              }
              c.vbvTapLoaded.then(function () {
                if (cap !== capture || cap.done || cap.ctx !== c) return;
                try {
                  var node = new window.AudioWorkletNode(c, "vbv-erv-tap", {
                    numberOfInputs: 1, numberOfOutputs: 1, outputChannelCount: [1],
                    channelCount: 1, channelCountMode: "explicit", channelInterpretation: "speakers"
                  });
                  node.port.onmessage = function (ev) {
                    if (cap !== capture || cap.done) return;
                    var data = ev.data;
                    if (data && data.buf && cap.framer) cap.framer.push(data.buf);
                  };
                  cap.source.connect(node);
                  node.connect(cap.sink);
                  cap.tap = node;
                  tapReady(cap);
                } catch (e) {
                  startScriptTap(cap, c);
                }
              }, function () {
                c.vbvTapLoaded = null;
                startScriptTap(cap, c);
              });
            } catch (e) {
              startScriptTap(cap, c);
            }
          }
          function startScriptTap(cap, c) {
            if (cap !== capture || cap.done || cap.ctx !== c) return;
            try {
              var node = c.createScriptProcessor(2048, 1, 1);
              node.onaudioprocess = function (ev) {
                if (cap !== capture || cap.done) return;
                if (cap.framer) cap.framer.push(new Float32Array(ev.inputBuffer.getChannelData(0)));
              };
              cap.source.connect(node);
              node.connect(cap.sink);
              cap.tap = node;
              tapReady(cap);
            } catch (e) {
              micFail(cap, "Your browser can't use the microphone.");
            }
          }
          function tapReady(cap) {
            if (cap !== capture || cap.done) return;
            state.mic = "on";
            state.micMessage = "";
            resumeAudio();
            bump();
          }
          function openEncoder(cap) {
            if (!state.encConfig || !window.AudioEncoder) return;
            try {
              var enc = new window.AudioEncoder({
                output: function (chunk) { encoded(cap, chunk); },
                error: function () {
                  try { if (cap.encoder && cap.encoder.state !== "closed") cap.encoder.close(); } catch (e) {}
                  cap.encoder = null;
                  cap.encoderErrorAt = nowMs();
                  cap.meta = [];
                }
              });
              enc.configure(state.encConfig);
              cap.encoder = enc;
            } catch (e) {
              cap.encoder = null;
              cap.encoderErrorAt = nowMs();
            }
          }
          function processFrame(cap, frame) {
            if (cap !== capture || cap.done || state.phase !== "live") return;
            var t = nowMs();
            var level = levelOf(frame, 0, frame.length);
            state.localLevel = state.muted ? 0 : Math.max(level * 100, state.localLevel * 0.75);
            cap.seq = (cap.seq + 1) & 65535;
            var stamp = cap.timestamp;
            cap.timestamp += 20000;
            if (state.muted) {
              cap.voiceUntil = 0;
              return;
            }
            if (level >= VAD_THRESHOLD) cap.voiceUntil = t + TAIL_MS;
            if (t >= cap.voiceUntil) return;
            if (!cap.encoder || cap.encoder.state !== "configured") {
              if (t - cap.encoderErrorAt < 1000) return;
              openEncoder(cap);
              if (!cap.encoder || cap.encoder.state !== "configured") return;
            }
            if (cap.encoder.encodeQueueSize > 8 || cap.meta.length > 24) return;
            try {
              var ad = new window.AudioData({
                format: "f32-planar", sampleRate: RATE, numberOfFrames: FRAME,
                numberOfChannels: 1, timestamp: stamp, data: frame
              });
              cap.meta.push(cap.seq);
              cap.encoder.encode(ad);
              ad.close();
            } catch (e) {}
          }
          function encoded(cap, chunk) {
            if (cap !== capture || cap.done) return;
            var seq = cap.meta.shift();
            if (seq === undefined) return;
            try {
              var opus = new Uint8Array(chunk.byteLength);
              chunk.copyTo(opus);
              if (opus.length < 1 || opus.length > MAX_OPUS_OUT) return;
              if (state.phase !== "live" || state.muted) return;
              if (2 + opus.length + 1 > MAX_MESSAGE) return;
              queueAudio(seq, opus);
            } catch (e) {}
          }

          // --------------------------------------------------------------- protocol

          function clearGroups() {
            state.groupsOn = false;
            state.groups = [];
            state.inGroup = "";
            state.groupMessage = "";
            state.groupTone = 0;
            state.pendingGroup = "";
          }
          function onErv(m) {
            state.available = true;
            state.serverId = cleanText(m.id || "");
            state.retrying = false;
            state.reconnectTries = 0;
            state.discoverTries = 0;
            state.hb = false;
            state.pingAt = 0;
            clearGroups();
            clearPeers();
            stopCapture();
            if (state.wantVoice || state.autoJoin) {
              state.wantVoice = true;
              state.phase = "connecting";
              state.awaiting = "hello";
              state.lastJoinAt = nowMs();
              state.joinTries = 0;
              queueText({ t: "join" });
            } else {
              state.phase = "idle";
              state.awaiting = "";
            }
            bump();
          }
          function onOff() {
            state.available = false;
            state.wantVoice = false;
            state.phase = "idle";
            state.awaiting = "";
            state.retrying = false;
            state.hb = false;
            state.pingAt = 0;
            state.serverId = "";
            state.groupsOn = false;
            state.groups = [];
            state.inGroup = "";
            state.groupMessage = "";
            state.groupTone = 0;
            state.pendingGroup = "";
            clearPeers();
            stopCapture();
            setNotice("Voice chat is off on this server.");
          }
          function onHello(m) {
            if (!state.wantVoice) {
              queueText({ t: "leave" });
              return;
            }
            clearNotice();
            state.phase = "live";
            state.awaiting = "";
            state.joinTries = 0;
            state.retrying = false;
            state.self = cleanText(m.you || "");
            if (typeof m.range === "number" && m.range > 0) state.range = m.range;
            state.hb = m.hb === 1;
            state.pingAt = nowMs();
            state.recvAt = nowMs();
            clearPeers();
            ensureAudio();
            var list = m.peers || [];
            for (var i = 0; i < list.length && i < 400; i++) {
              if (list[i]) addPeer(list[i].i, list[i].n);
            }
            state.micMessage = "";
            startCapture();
            bump();
          }
          function onGroups(m) {
            state.groupsOn = !!m.on;
            var list = [];
            var raw = m.list || [];
            for (var i = 0; i < raw.length; i++) {
              var g = raw[i];
              if (!g) continue;
              var members = [];
              if (g.m && typeof g.m.length === "number") {
                for (var k = 0; k < g.m.length; k++) members.push(cleanText(g.m[k]));
              }
              list.push({
                id: String(g.id == null ? "" : g.id),
                n: cleanText(g.n || ""),
                y: g.y === "open" ? "open" : (g.y === "isolated" ? "isolated" : "normal"),
                p: !!g.p,
                in: !!g.in,
                m: members,
                c: typeof g.c === "number" ? g.c : members.length
              });
            }
            state.groups = list;
            state.inGroup = "";
            for (var j = 0; j < list.length; j++) if (list[j].in) state.inGroup = list[j].id;
            bump();
          }
          function groupErrorText(code) {
            if (code === "wrong") return "Wrong group password.";
            if (code === "wait") return "Too many wrong passwords. Wait a minute and try again.";
            if (code === "gone") return "That group no longer exists.";
            if (code === "name") return "Group name must be 1-24 characters and cannot start with a space.";
            if (code === "password") return "Group password must be 1-24 characters and cannot start with a space.";
            if (code === "denied") return "You are not allowed to use groups right now.";
            return "Could not change the group.";
          }
          function onGroupResponse(m) {
            var err = m.e ? String(m.e) : "";
            if (err) {
              state.groupTone = 2;
              state.groupMessage = groupErrorText(err);
            } else {
              state.groupTone = 1;
              state.groupMessage = state.pendingGroup === "create" ? "Group created." :
                (state.pendingGroup === "join" ? "Joined group." :
                (state.pendingGroup === "leave" ? "Left group." : "Group updated."));
            }
            state.pendingGroup = "";
            bump();
          }
          function onAt(m) {
            var peer = peers.get(Number(m.i));
            if (!peer) return;
            var centered = m.c === 1;
            if (!centered) {
              if (typeof m.x !== "number" || typeof m.y !== "number" || typeof m.z !== "number") return;
              var jump = !peer.hasPos ||
                Math.abs(peer.x - m.x) + Math.abs(peer.y - m.y) + Math.abs(peer.z - m.z) > 16;
              peer.x = m.x;
              peer.y = m.y;
              peer.z = m.z;
              peer.hasPos = true;
              peer.d = typeof m.d === "number" && m.d > 0 ? m.d : 0;
              if (peer.panner) peer.panner.maxDistance = peerMaxDistance(peer);
              if (peer.panner) positionPeer(peer, jump);
            }
            if (centered !== peer.centered) {
              peer.centered = centered;
              if (peer.gain) rewirePeer(peer);
            }
          }
          function onText(text) {
            var m;
            try { m = JSON.parse(text); } catch (e) { return; }
            if (!m || typeof m.t !== "string") return;
            state.recvAt = nowMs();
            if (m.t === "erv") onErv(m);
            else if (m.t === "off") onOff();
            else if (m.t === "hello") onHello(m);
            else if (m.t === "join") { addPeer(m.i, m.n); }
            else if (m.t === "leave") {
              var peer = peers.get(Number(m.i));
              if (peer) dropPeer(peer);
            }
            else if (m.t === "at") onAt(m);
            else if (m.t === "groups") onGroups(m);
            else if (m.t === "group") onGroupResponse(m);
          }
          function onBinary(raw) {
            if (state.phase !== "live") return;
            if (typeof raw !== "string" || raw.length < 5) return;
            state.recvAt = nowMs();
            var voice = (raw.charCodeAt(0) << 8) | raw.charCodeAt(1);
            var seq = (raw.charCodeAt(2) << 8) | raw.charCodeAt(3);
            var peer = peers.get(voice);
            if (!peer) return;
            var opus = new Uint8Array(raw.length - 4);
            for (var i = 4; i < raw.length; i++) opus[i - 4] = raw.charCodeAt(i) & 255;
            if (opus.length > MAX_OPUS_IN) return;
            peerFrame(peer, seq, opus);
          }
          function connectionLost() {
            if (!state.worldActive) return;
            clearGroups();
            clearPeers();
            stopCapture();
            state.hb = false;
            state.pingAt = 0;
            state.phase = "connecting";
            state.awaiting = "erv";
            state.retrying = true;
            state.reconnectTries = 0;
            state.lastWhoAt = nowMs();
            state.recvAt = nowMs();
            queueText({ t: "who" });
            setNotice("Voice chat stopped answering. Reconnecting...", 5000);
          }
          function tickTimers(t) {
            if (!state.worldActive) return;
            if (state.phase === "live" && state.hb) {
              if (state.pingAt > 0 && state.recvAt < state.pingAt) {
                if (t - state.pingAt > HB_DEAD) { connectionLost(); return; }
              }
              if (t - state.pingAt >= HB_EVERY) {
                state.pingAt = t;
                queueText({ t: "ping" });
              }
            }
            if (state.awaiting === "erv" && !state.retrying && !state.available && t - state.lastWhoAt > 4000) {
              if (state.discoverTries < 5) {
                state.discoverTries++;
                state.lastWhoAt = t;
                queueText({ t: "who" });
              }
            }
            if (state.awaiting === "hello" && t - state.lastJoinAt > 4000) {
              if (state.joinTries < 3) {
                state.joinTries++;
                state.lastJoinAt = t;
                queueText({ t: "join" });
              } else {
                state.awaiting = "";
                state.phase = "idle";
                state.wantVoice = false;
                setNotice("Voice chat could not join. Try again from the Voice screen.");
              }
            } else if (state.awaiting === "erv" && state.retrying && t - state.lastWhoAt > 4000) {
              if (state.reconnectTries < 3) {
                state.reconnectTries++;
                state.lastWhoAt = t;
                queueText({ t: "who" });
              } else {
                state.awaiting = "";
                state.retrying = false;
                state.phase = "idle";
                state.wantVoice = false;
                setNotice("Voice chat connection was lost.");
              }
            }
          }

          function voiceReadyForGroup() {
            if (!state.available) {
              state.groupMessage = "Voice chat is not available on this server.";
              state.groupTone = 2;
              bump();
              return false;
            }
            if (state.phase !== "live") {
              state.groupMessage = "Join voice chat first.";
              state.groupTone = 2;
              bump();
              return false;
            }
            return true;
          }
          function normalizeType(v) {
            v = String(v || "");
            return v === "open" || v === "isolated" ? v : "normal";
          }

          function worldJoined() {
            outQueue = [];
            clearNotice();
            clearPeers();
            stopCapture();
            state.worldActive = true;
            state.available = false;
            state.phase = "idle";
            state.wantVoice = false;
            state.serverId = "";
            state.self = "";
            state.range = 48;
            state.hb = false;
            state.pingAt = 0;
            state.recvAt = nowMs();
            state.awaiting = "erv";
            state.retrying = false;
            state.reconnectTries = 0;
            state.discoverTries = 0;
            state.lastWhoAt = nowMs();
            state.joinTries = 0;
            state.groupsOn = false;
            state.groups = [];
            state.inGroup = "";
            state.groupMessage = "";
            state.groupTone = 0;
            state.pendingGroup = "";
            state.mic = "off";
            state.micMessage = "";
            state.localLevel = 0;
            queueText({ t: "who" });
            bump();
          }
          function worldLeft() {
            outQueue = [];
            clearNotice();
            clearPeers();
            stopCapture();
            state.worldActive = false;
            state.available = false;
            state.phase = "idle";
            state.wantVoice = false;
            state.serverId = "";
            state.self = "";
            state.range = 48;
            state.hb = false;
            state.pingAt = 0;
            state.awaiting = "";
            state.retrying = false;
            state.groupsOn = false;
            state.groups = [];
            state.inGroup = "";
            state.groupMessage = "";
            state.groupTone = 0;
            state.pendingGroup = "";
            state.mic = "off";
            state.micMessage = "";
            state.localLevel = 0;
            bump();
          }

          function action(name, a, b, c) {
            try {
              if (name === "toggleMute") {
                state.muted = !state.muted;
                bump();
              } else if (name === "toggleAutoJoin") {
                state.autoJoin = !state.autoJoin;
                saveBool(AUTO_JOIN_KEY, state.autoJoin);
                if (state.autoJoin && state.available && state.phase === "idle") {
                  state.wantVoice = true;
                  state.phase = "connecting";
                  state.awaiting = "hello";
                  state.lastJoinAt = nowMs();
                  state.joinTries = 0;
                  queueText({ t: "join" });
                }
                bump();
              } else if (name === "join") {
                if (state.available && state.phase === "idle") {
                  state.wantVoice = true;
                  state.phase = "connecting";
                  state.awaiting = "hello";
                  state.lastJoinAt = nowMs();
                  state.joinTries = 0;
                  queueText({ t: "join" });
                  bump();
                }
              } else if (name === "leave") {
                state.wantVoice = false;
                state.awaiting = "";
                state.retrying = false;
                state.joinTries = 0;
                clearNotice();
                if (state.phase !== "idle" || state.available) queueText({ t: "leave" });
                clearGroups();
                clearPeers();
                stopCapture();
                state.phase = "idle";
                state.hb = false;
                state.pingAt = 0;
                bump();
              } else if (name === "retryMic") {
                if (state.phase === "live" && !capture && state.mic !== "starting") {
                  state.micMessage = "";
                  startCapture();
                }
              } else if (name === "groupNew") {
                if (!voiceReadyForGroup()) return;
                state.pendingGroup = "create";
                state.groupMessage = "Creating group...";
                state.groupTone = 0;
                queueText({ t: "group-new", n: String(a || ""), p: String(b || ""), y: normalizeType(c) });
                bump();
              } else if (name === "groupJoin") {
                if (!voiceReadyForGroup()) return;
                var id = String(a || "");
                if (!id) {
                  state.groupMessage = "Pick a group first.";
                  state.groupTone = 0;
                  bump();
                  return;
                }
                state.pendingGroup = "join";
                state.groupMessage = "Joining group...";
                state.groupTone = 0;
                queueText({ t: "group-join", id: id, p: String(b || "") });
                bump();
              } else if (name === "groupLeave") {
                if (!voiceReadyForGroup()) return;
                state.pendingGroup = "leave";
                state.groupMessage = "Leaving group...";
                state.groupTone = 0;
                queueText({ t: "group-leave" });
                bump();
              }
            } catch (e) {}
          }

          function stateValue(key) {
            switch (key) {
              case "available": return state.available ? "1" : "0";
              case "phase": return state.phase;
              case "live": return state.phase === "live" ? "1" : "0";
              case "muted": return state.muted ? "1" : "0";
              case "tx": return (state.phase === "live" && state.mic === "on" && !state.muted) ? "1" : "0";
              case "mic": return state.mic;
              case "notice": return state.notice;
              case "self": return state.self;
              case "range": return String(Math.round(state.range));
              case "autoJoin": return state.autoJoin ? "1" : "0";
              case "groupsOn": return state.groupsOn ? "1" : "0";
              case "inGroup": return state.inGroup;
              case "groupMessage": return state.groupMessage;
              case "groupTone": return String(state.groupTone);
              case "micMessage": return state.micMessage;
              case "localLevel": return String(Math.round(state.muted ? 0 : state.localLevel));
              case "version": return String(state.version);
              default: return "";
            }
          }
          function peerRows() {
            var t = nowMs();
            var list = [];
            peers.forEach(function (p) {
              if (!p.name || p.name.charAt(0) === "#") return;
              var level = Math.round(p.level);
              var speaking = (t - p.levelAt < 350 && level >= 4) ? 1 : 0;
              list.push({ name: p.name, level: speaking ? Math.max(level, 1) : 0, speaking: speaking });
            });
            list.sort(function (x, y) {
              if (x.speaking !== y.speaking) return y.speaking - x.speaking;
              var a = x.name.toLowerCase();
              var b = y.name.toLowerCase();
              return a < b ? -1 : (a > b ? 1 : 0);
            });
            var lines = [];
            for (var i = 0; i < list.length; i++) {
              lines.push(cleanText(list[i].name) + TAB + list[i].level + TAB + list[i].speaking);
            }
            return lines.join(NL);
          }
          function groupRows() {
            var lines = [];
            for (var i = 0; i < state.groups.length; i++) {
              var g = state.groups[i];
              var members = g.m && g.m.length ? g.m.join(", ") : "";
              lines.push(cleanText(g.id) + TAB + cleanText(g.n) + TAB + g.y + TAB + (g.p ? "1" : "0") +
                TAB + (g.in ? "1" : "0") + TAB + String(g.c) + TAB + cleanText(members));
            }
            return lines.join(NL);
          }
          function snapshot() {
            var lines = [
              "V" + TAB + state.version,
              "A" + TAB + (state.available ? "1" : "0"),
              "L" + TAB + (state.phase === "live" ? "1" : "0"),
              "P" + TAB + state.phase,
              "M" + TAB + (state.muted ? "1" : "0"),
              "T" + TAB + ((state.phase === "live" && state.mic === "on" && !state.muted) ? "1" : "0"),
              "C" + TAB + state.mic,
              "J" + TAB + (state.autoJoin ? "1" : "0"),
              "O" + TAB + (state.groupsOn ? "1" : "0"),
              "R" + TAB + Math.round(state.range),
              "U" + TAB + cleanText(state.self),
              "E" + TAB + cleanText(state.groupMessage),
              "H" + TAB + state.groupTone,
              "W" + TAB + cleanText(state.micMessage),
              "N" + TAB + cleanText(state.notice),
              "I" + TAB + cleanText(state.inGroup),
              "G" + TAB + Math.round(state.muted ? 0 : state.localLevel)
            ];
            var gs = groupRows();
            if (gs) {
              var gl = gs.split(NL);
              for (var i = 0; i < gl.length; i++) lines.push("X" + TAB + gl[i]);
            }
            var ps = peerRows();
            if (ps) {
              var pl = ps.split(NL);
              for (var j = 0; j < pl.length; j++) lines.push("Q" + TAB + pl[j]);
            }
            return lines.join(NL);
          }

          function poll() {
            tickTimers(nowMs());
            if (!outQueue.length) return "";
            return outQueue.shift();
          }
          function receiveText(text) {
            try { onText(String(text == null ? "" : text)); } catch (e) {}
          }
          function receiveBinary(raw) {
            try { onBinary(String(raw == null ? "" : raw)); } catch (e) {}
          }
          function listener(x, y, z, yaw, pitch) {
            try {
              var nx = Number(x), ny = Number(y), nz = Number(z), nyaw = Number(yaw), npitch = Number(pitch);
              var jump = !listenerState ||
                Math.abs(listenerState[0] - nx) + Math.abs(listenerState[1] - ny) + Math.abs(listenerState[2] - nz) > 16;
              if (listenerState && listenerState[0] === nx && listenerState[1] === ny && listenerState[2] === nz &&
                  listenerState[3] === nyaw && listenerState[4] === npitch) return;
              listenerState = [nx, ny, nz, nyaw, npitch];
              applyListener(jump);
            } catch (e) {}
          }

          window.VBVErvVoiceBridge = {
            initialized: true,
            worldJoined: worldJoined,
            worldLeft: worldLeft,
            receiveText: receiveText,
            receiveBinary: receiveBinary,
            poll: poll,
            listener: listener,
            action: action,
            snapshot: snapshot,
            state: stateValue,
            version: function () { return state.version | 0; },
            peers: peerRows,
            groups: groupRows
          };
          hookGestures();
          checkSupport();
        })();
        """)
    private static native void initializeJS();

    @JSBody(script = "try { window.VBVErvVoiceBridge && window.VBVErvVoiceBridge.worldJoined(); } catch(e) {}")
    private static native void worldJoinedJS();

    @JSBody(script = "try { window.VBVErvVoiceBridge && window.VBVErvVoiceBridge.worldLeft(); } catch(e) {}")
    private static native void worldLeftJS();

    @JSBody(params = {"text"}, script =
        "try { window.VBVErvVoiceBridge && window.VBVErvVoiceBridge.receiveText(String(text || '')); } catch(e) {}")
    private static native void receiveTextJS(String text);

    @JSBody(params = {"raw"}, script =
        "try { window.VBVErvVoiceBridge && window.VBVErvVoiceBridge.receiveBinary(String(raw || '')); } catch(e) {}")
    private static native void receiveBinaryJS(String raw);

    @JSBody(script =
        "try { return window.VBVErvVoiceBridge ? String(window.VBVErvVoiceBridge.poll() || '') : ''; } catch(e) { return ''; }")
    private static native String pollJS();

    @JSBody(params = {"x", "y", "z", "yaw", "pitch"}, script =
        "try { window.VBVErvVoiceBridge && window.VBVErvVoiceBridge.listener(x, y, z, yaw, pitch); } catch(e) {}")
    private static native void listenerJS(double x, double y, double z, float yaw, float pitch);

    @JSBody(params = {"name", "a", "b", "c"}, script =
        "try { window.VBVErvVoiceBridge && window.VBVErvVoiceBridge.action(String(name || ''), String(a || ''), String(b || ''), String(c || '')); } catch(e) {}")
    private static native void callActionJS(String name, String a, String b, String c);

    @JSBody(script =
        "try { return window.VBVErvVoiceBridge ? String(window.VBVErvVoiceBridge.snapshot() || '') : ''; } catch(e) { return ''; }")
    private static native String snapshotJS();
}

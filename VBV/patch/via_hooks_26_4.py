#!/usr/bin/env python3
"""ViaVersion hooks for the Eaglercraft 26.4.1 VBV port.

Installs what the per-server protocol translation (com.melonman106.vbvclient.via, ported from
Incari's client Via integration) needs into a generated 26.4.1 project:

  * the ViaVersion dependency (com.viaversion:viaversion-common:5.13.2) and its maven repository
  * the browser replacements of Via's PipelineUtil and LongArrayType, plus the few JDK classes
    TeaVM 0.13's classlib lacks for Via, in teavm-compat
  * Via's mapping data (assets/viaversion) in EaglerResourceSupplier, so the wasm embeds it
  * the game hooks: ServerData.vbvProtocol (NBT "vbvVia"), the edit-server Via button and version
    select screen, the server list compatibility check, ConnectScreen target resolution, pipeline
    installation in Connection.configurePacketHandler, and the Auto retry on version refusals

Idempotent: every edit checks for its marker first. Does nothing on a non-26.4.1 project.

Usage: apply(<generated 26.4.1 project directory>)
"""
from pathlib import Path
import shutil

MARKER = "VBV ViaVersion"
VIA_DIR = Path(__file__).resolve().parent.parent / "via-26.4"
VIA_VERSION = "5.13.2"


def is_26_4(root: Path) -> bool:
    """True for a generated Eaglercraft 26.4.1 project."""
    return (root / "game" / "src" / "main" / "java" / "com" / "mojang" / "renderpearl").is_dir()


def _replace_once(text: str, old: str, new: str, label: str) -> str:
    count = text.count(old)
    if count == 1:
        return text.replace(old, new, 1)
    # Generated sources carry stray tabs inside indentation (a tab followed by the same
    # spaces); retry ignoring tabs and splice at the original position so the rest of the
    # file keeps its tabs.
    norm_text = text.replace("\t", "")
    norm_old = old.replace("\t", "")
    count = norm_text.count(norm_old)
    if count != 1:
        raise SystemExit(
            f"::error::26.4.1 Via hook anchor for {label} matched {count} time(s); expected exactly 1"
        )
    start_in_norm = norm_text.index(norm_old)
    positions = [index for index, char in enumerate(text) if char != "\t"]
    start = positions[start_in_norm]
    end = positions[start_in_norm + len(norm_old) - 1] + 1
    return text[:start] + new + text[end:]


def _edit(path: Path, marker: str, edits, label: str) -> None:
    if not path.is_file():
        raise SystemExit(f"::error::26.4.1 Via hook target is missing: {path}")
    text = path.read_text(encoding="utf-8")
    if marker in text:
        print(f"[VBV via] {label} already has Via hooks")
        return
    for edit_label, old, new in edits:
        text = _replace_once(text, old, new, f"{label}: {edit_label}")
    path.write_text(text, encoding="utf-8")
    print(f"[VBV via] patched {label}")


# ---------------------------------------------------------------------------
# 1. Build files: ViaVersion dependency and browser replacements
# ---------------------------------------------------------------------------

def _apply_build(root: Path) -> None:
    build = root / "build.gradle.kts"
    text = build.read_text(encoding="utf-8")
    if "repo.viaversion.com" not in text:
        text = _replace_once(
            text,
            '\trepositories {\n\t\tmaven("https://libraries.minecraft.net")\n\t\tmavenCentral()\n\t}',
            '\trepositories {\n\t\tmaven("https://libraries.minecraft.net")\n\t\tmaven("https://repo.viaversion.com")\n\t\tmavenCentral()\n\t}',
            "root build.gradle.kts repositories",
        )
        build.write_text(text, encoding="utf-8")
        print("[VBV via] added the ViaVersion maven repository to build.gradle.kts")

    game_build = root / "game" / "build.gradle.kts"
    text = game_build.read_text(encoding="utf-8")
    if "viaversion-common" not in text:
        text = _replace_once(
            text,
            '\timplementation("org.slf4j:slf4j-api:2.0.20")\n',
            '\timplementation("org.slf4j:slf4j-api:2.0.20")\n'
            '\t// VBV ViaVersion: per-server protocol translation (client-side; see com.melonman106.vbvclient.via).\n'
            f'\timplementation("com.viaversion:viaversion-common:{VIA_VERSION}")\n',
            "game/build.gradle.kts ViaVersion dependency",
        )
        game_build.write_text(text, encoding="utf-8")
        print("[VBV via] added viaversion-common to game/build.gradle.kts")

    compat_build = root / "teavm-compat" / "build.gradle.kts"
    text = compat_build.read_text(encoding="utf-8")
    if "viaversion-common" not in text:
        text = _replace_once(
            text,
            '\tcompileOnly("org.teavm:teavm-core:0.13.1")\n',
            '\tcompileOnly("org.teavm:teavm-core:0.13.1")\n'
            '\t// VBV ViaVersion: the browser replacements of Via\'s PipelineUtil and LongArrayType (same-FQN\n'
            '\t// classes in this module shadow the viaversion-common jar on the TeaVM program classpath).\n'
            f'\tcompileOnly("com.viaversion:viaversion-common:{VIA_VERSION}")\n'
            '\tcompileOnly("io.netty:netty-buffer:4.2.19.Final")\n'
            '\tcompileOnly("io.netty:netty-codec-base:4.2.19.Final")\n'
            '\tcompileOnly("io.netty:netty-transport:4.2.19.Final")\n',
            "teavm-compat/build.gradle.kts ViaVersion compileOnly dependencies",
        )
        compat_build.write_text(text, encoding="utf-8")
        print("[VBV via] added ViaVersion compileOnly dependencies to teavm-compat/build.gradle.kts")


# ---------------------------------------------------------------------------
# 2. teavm-compat: Via replacements, JDK stubs, embedded mapping data
# ---------------------------------------------------------------------------

def _apply_teavm_compat(root: Path) -> None:
    overlay = VIA_DIR / "teavm-compat"
    copied = 0
    for src in sorted(overlay.rglob("*.java")):
        relative = src.relative_to(overlay)
        dst = root / "teavm-compat" / relative
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(src, dst)
        copied += 1
    print(f"[VBV via] installed {copied} teavm-compat files for ViaVersion")

    compat = root / "teavm-compat" / "src" / "main" / "java" / "net" / "lax1dude" / "eaglercraft" / "v1_8" / "teavmcompat"
    forkjoin = compat / "java" / "util" / "concurrent" / "TForkJoinPool.java"
    _edit(forkjoin, "defaultForkJoinWorkerThreadFactory", [
        ("default factory",
         "\tprivate static TForkJoinPool commonPool;\n\n\tprivate boolean shutdown;",
         "\tprivate static TForkJoinPool commonPool;\n\n"
         "\t/** ViaVersion's mapping loader pool names its workers from this factory. */\n"
         "\tpublic static final ForkJoinWorkerThreadFactory defaultForkJoinWorkerThreadFactory = pool -> new TForkJoinWorkerThread(pool);\n\n"
         "\tprivate boolean shutdown;"),
        ("invoke",
         "\t@Override\n\tpublic void execute(Runnable command) {\n\t\tcommand.run();\n\t}",
         "\t@Override\n\tpublic void execute(Runnable command) {\n\t\tcommand.run();\n\t}\n\n"
         "\t/** Runs the task inline and returns its result. */\n"
         "\tpublic <T> T invoke(TForkJoinTask<T> task) {\n\t\treturn task.invoke();\n\t}"),
    ], "TForkJoinPool.java")

    injector = compat / "plugin" / "JdkMethodInjector.java"
    _edit(injector, "ByteArrayOutputStreamInject", [
        ("writeBytes donor",
         '\t\t{ "ByteBufferInject", "java.nio.ByteBuffer", false },\n\t\t{ "ReaderInject", "java.io.Reader", false },\n\t};',
         '\t\t{ "ByteBufferInject", "java.nio.ByteBuffer", false },\n\t\t{ "ReaderInject", "java.io.Reader", false },\n'
         '\t\t// VBV ViaVersion: JDK 11+ writeBytes, used by Via\'s codecs and key handling.\n'
         '\t\t{ "ByteArrayOutputStreamInject", "java.io.ByteArrayOutputStream", false },\n\t};'),
    ], "JdkMethodInjector.java")

    supplier = compat / "plugin" / "EaglerResourceSupplier.java"
    text = supplier.read_text(encoding="utf-8")
    original = text
    if "ViaVersion read at runtime" not in text:
        text = _replace_once(
            text,
            " * Embeds the classpath resources vanilla reads during Bootstrap into the\n"
            " * generated JS (TeaVM bundles no resources by default). en_us.json is what\n"
            " * the vanilla client jar itself ships; Language.&lt;clinit&gt; hard-requires\n"
            " * it (gson-parses the stream with no null check). Runs inside the TeaVM\n"
            " * build daemon, never ships.\n",
            " * Embeds the classpath resources vanilla and ViaVersion read at runtime into the\n"
            " * generated wasm (TeaVM bundles no resources by default): en_us.json is what\n"
            " * the vanilla client jar itself ships, and Via's mapping data (assets/viaversion)\n"
            " * is what ViaVersion's mapping loader reads with ClassLoader.getResourceAsStream.\n"
            " * Runs inside the TeaVM build daemon, never ships.\n",
            "EaglerResourceSupplier.java javadoc",
        )
    if "assets/viaversion/" not in text:
        assets = [line.strip() for line in (VIA_DIR / "teavm-compat-assets.txt").read_text(encoding="utf-8").splitlines() if line.strip()]
        anchor = '\t\t\t"assets/minecraft/lang/en_us.json",\n\t\t};'
        inserted = '\t\t\t"assets/minecraft/lang/en_us.json",\n' + "".join(f'\t\t\t"{name}",\n' for name in assets) + "\t\t};"
        text = _replace_once(text, anchor, inserted, "EaglerResourceSupplier.java resources")
        print(f"[VBV via] embedded {len(assets)} ViaVersion mapping resources in EaglerResourceSupplier.java")
    if text != original:
        supplier.write_text(text, encoding="utf-8")


# ---------------------------------------------------------------------------
# 3. Game hooks
# ---------------------------------------------------------------------------

def _apply_server_data(java: Path) -> None:
    _edit(java / "net/minecraft/client/multiplayer/ServerData.java", "vbvProtocol", [
        ("fields",
         "   /** Automatic protocol fallbacks tried since the last successful join; not saved. */\n   public int eaglerProtocolFallbacks = 0;",
         "   /** Automatic protocol fallbacks tried since the last successful join; not saved. */\n"
         "   public int eaglerProtocolFallbacks = 0;\n"
         "   /** ViaVersion: protocol to join this server as; -3 off (default), -1 auto, or a protocol number. */\n"
         "   public int vbvProtocol = -3;\n"
         "   /** ViaVersion: transient next protocol to try after a version refusal (Auto only). */\n"
         "   public int vbvRetryProtocol = 0;\n"
         "   /** ViaVersion: transient count of automatic retries for the current join. */\n"
         "   public int vbvRetries = 0;\n"
         "   /** ViaVersion: transient protocol (not the game's own) the active connection translates, or 0. */\n"
         "   public int vbvActiveProtocol = 0;"),
        ("NBT write",
         "      if (this.eaglerGameProtocol != SharedConstants.getCurrentVersion().protocolVersion()) {\n"
         "         tag.putInt(\"eaglerGameProtocol\", this.eaglerGameProtocol);\n"
         "      }\n",
         "      if (this.eaglerGameProtocol != SharedConstants.getCurrentVersion().protocolVersion()) {\n"
         "         tag.putInt(\"eaglerGameProtocol\", this.eaglerGameProtocol);\n"
         "      }\n"
         "      if (this.vbvProtocol != -3) {\n"
         "         tag.putInt(\"vbvVia\", this.vbvProtocol);\n"
         "      }\n"),
        ("NBT read",
         "      server.eaglerGameProtocol = tag.getIntOr(\"eaglerGameProtocol\", SharedConstants.getCurrentVersion().protocolVersion());\n      return server;",
         "      server.eaglerGameProtocol = tag.getIntOr(\"eaglerGameProtocol\", SharedConstants.getCurrentVersion().protocolVersion());\n"
         "      server.vbvProtocol = tag.getIntOr(\"vbvVia\", -3);\n"
         "      return server;"),
        ("copyNameIconFrom",
         "      this.iconBytes = other.iconBytes;\n      this.connectionMode = other.connectionMode;\n   }",
         "      this.iconBytes = other.iconBytes;\n      this.connectionMode = other.connectionMode;\n      this.vbvProtocol = other.vbvProtocol;\n   }"),
    ], "ServerData.java")


def _apply_connection(java: Path) -> None:
    _edit(java / "net/minecraft/network/Connection.java", "vbvViaProtocol", [
        ("field",
         "   private int eaglerGameProtocol = SharedConstants.getCurrentVersion().protocolVersion();\n   private boolean relayedLANConnection;",
         "   private int eaglerGameProtocol = SharedConstants.getCurrentVersion().protocolVersion();\n"
         "   /** VBV ViaVersion: server protocol to translate to for this connection, or 0 for none. */\n"
         "   private int vbvViaProtocol;\n"
         "   private boolean relayedLANConnection;"),
        ("accessors",
         "   public int getEaglerGameProtocol() {\n      return this.eaglerGameProtocol;\n   }",
         "   public int getEaglerGameProtocol() {\n      return this.eaglerGameProtocol;\n   }\n\n"
         "   /** VBV ViaVersion: the server protocol this connection translates to, or 0 when Via is not used. */\n"
         "   public void setVbvViaProtocol(final int protocol) {\n      this.vbvViaProtocol = protocol;\n   }\n\n"
         "   public int getVbvViaProtocol() {\n      return this.vbvViaProtocol;\n   }"),
        ("pipeline install",
         "   public void configurePacketHandler(final ChannelPipeline pipeline) {\n      pipeline.addLast(\"hackfix\", new ChannelOutboundHandlerAdapter() {",
         "   public void configurePacketHandler(final ChannelPipeline pipeline) {\n"
         "      if (this.vbvViaProtocol > 0 && this.vbvViaProtocol != SharedConstants.getCurrentVersion().protocolVersion()\n"
         "            && pipeline.get(\"splitter\") != null && pipeline.get(\"prepender\") != null) {\n"
         "         // VBV ViaVersion: translate between the game's protocol and the server's version.\n"
         "         com.melonman106.vbvclient.via.VBVViaPipeline.install(pipeline.channel(), this.vbvViaProtocol, \"splitter\", \"prepender\");\n"
         "      }\n"
         "      pipeline.addLast(\"hackfix\", new ChannelOutboundHandlerAdapter() {"),
    ], "Connection.java")


def _apply_bridge(java: Path) -> None:
    _edit(java / "net/lax1dude/eaglercraft/v1_8/socket/WebSocketPacketBridge.java", "viaProtocol", [
        ("connect(uri, timeout)",
         "\tpublic static WebSocketPacketBridge connect(String uri, int timeoutMillis) {\n"
         "\t\treturn connect(uri, timeoutMillis, null, EaglerXHandshake.nativeGameProtocol());\n\t}",
         "\tpublic static WebSocketPacketBridge connect(String uri, int timeoutMillis) {\n"
         "\t\treturn connect(uri, timeoutMillis, null, EaglerXHandshake.nativeGameProtocol(), 0);\n\t}"),
        ("connect(uri, timeout, gameProtocol)",
         "\tpublic static WebSocketPacketBridge connect(String uri, int timeoutMillis, int gameProtocol) {\n"
         "\t\treturn connect(uri, timeoutMillis, null, gameProtocol);\n\t}\n",
         "\tpublic static WebSocketPacketBridge connect(String uri, int timeoutMillis, int gameProtocol) {\n"
         "\t\treturn connect(uri, timeoutMillis, null, gameProtocol, 0);\n\t}\n\n"
         "\t/** VBV ViaVersion: connect with the game's protocol and, when {@code viaProtocol} is not the game's own, translate to it. */\n"
         "\tpublic static WebSocketPacketBridge connect(String uri, int timeoutMillis, int gameProtocol, int viaProtocol) {\n"
         "\t\treturn connect(uri, timeoutMillis, null, gameProtocol, viaProtocol);\n\t}\n"),
        ("connectEaglerX call",
         "\t\t\t\treturn connect(candidate, attemptTimeout, username, gameProtocol);",
         "\t\t\t\treturn connect(candidate, attemptTimeout, username, gameProtocol, 0);"),
        ("connectDirectTCP",
         "\tpublic static WebSocketPacketBridge connectDirectTCP(String host, int port, int timeoutMillis, int gameProtocol) {\n"
         "\t\treturn connectSocket(PlatformNetworking.openDirectTCP(host, port), timeoutMillis, null, true, gameProtocol);\n\t}\n\n"
         "\tprivate static WebSocketPacketBridge connect(String uri, int timeoutMillis, String eaglerUsername, int gameProtocol) {\n",
         "\tpublic static WebSocketPacketBridge connectDirectTCP(String host, int port, int timeoutMillis, int gameProtocol) {\n"
         "\t\treturn connectDirectTCP(host, port, timeoutMillis, gameProtocol, 0);\n\t}\n\n"
         "\t/** VBV ViaVersion: direct TCP connect with a server protocol for Via to translate to. */\n"
         "\tpublic static WebSocketPacketBridge connectDirectTCP(String host, int port, int timeoutMillis, int gameProtocol, int viaProtocol) {\n"
         "\t\treturn connectSocket(PlatformNetworking.openDirectTCP(host, port), timeoutMillis, null, true, gameProtocol, viaProtocol);\n\t}\n\n"
         "\tprivate static WebSocketPacketBridge connect(String uri, int timeoutMillis, String eaglerUsername, int gameProtocol, int viaProtocol) {\n"),
        ("wisp call",
         "\t\t\t\treturn connectSocket(new WispSocketClient(uri, relay, target.getHost(), target.getPort()),\n"
         "\t\t\t\t\ttimeoutMillis, null, false, gameProtocol);",
         "\t\t\t\treturn connectSocket(new WispSocketClient(uri, relay, target.getHost(), target.getPort()),\n"
         "\t\t\t\t\ttimeoutMillis, null, false, gameProtocol, viaProtocol);"),
        ("eaglerX / relay call",
         "\t\t\treturn connectSocket(PlatformNetworking.openWebSocket(uri), timeoutMillis, eaglerUsername, false, gameProtocol);\n"
         "\t\t}\n"
         "\t\treturn connectRelayWithPreLoginRetry(uri, timeoutMillis, gameProtocol);\n\t}",
         "\t\t\treturn connectSocket(PlatformNetworking.openWebSocket(uri), timeoutMillis, eaglerUsername, false, gameProtocol, 0);\n"
         "\t\t}\n"
         "\t\treturn connectRelayWithPreLoginRetry(uri, timeoutMillis, gameProtocol, viaProtocol);\n\t}"),
        ("relay retry wrapper",
         "\tprivate static WebSocketPacketBridge connectRelayWithPreLoginRetry(String uri, int timeoutMillis, int gameProtocol) {\n"
         "\t\tlong deadline = SYSTEM_RETRY_CLOCK.now() + Math.max(1L, timeoutMillis);\n"
         "\t\tRelaySocketFactory opener = () -> PlatformNetworking.openWebSocket(uri);\n"
         "\t\treturn connectRelayWithPreLoginRetry(opener, SYSTEM_RETRY_CLOCK, deadline, gameProtocol);\n\t}\n\n"
         "\tprivate static WebSocketPacketBridge connectRelayWithPreLoginRetry(RelaySocketFactory opener,\n"
         "\t\t\tRetryClock clock, long deadline, int gameProtocol) {",
         "\tprivate static WebSocketPacketBridge connectRelayWithPreLoginRetry(String uri, int timeoutMillis, int gameProtocol, int viaProtocol) {\n"
         "\t\tlong deadline = SYSTEM_RETRY_CLOCK.now() + Math.max(1L, timeoutMillis);\n"
         "\t\tRelaySocketFactory opener = () -> PlatformNetworking.openWebSocket(uri);\n"
         "\t\treturn connectRelayWithPreLoginRetry(opener, SYSTEM_RETRY_CLOCK, deadline, gameProtocol, viaProtocol);\n\t}\n\n"
         "\tprivate static WebSocketPacketBridge connectRelayWithPreLoginRetry(RelaySocketFactory opener,\n"
         "\t\t\tRetryClock clock, long deadline, int gameProtocol, int viaProtocol) {"),
        ("relay retry connectSocket",
         "\t\t\t\treturn connectSocket(candidate, timeoutForRemaining(remaining), null, false,\n"
         "\t\t\t\t\topener, deadline, clock, attempt + 1, gameProtocol);",
         "\t\t\t\treturn connectSocket(candidate, timeoutForRemaining(remaining), null, false,\n"
         "\t\t\t\t\topener, deadline, clock, attempt + 1, gameProtocol, viaProtocol);"),
        ("relay retry test",
         "\t\treturn connectRelayWithPreLoginRetry(opener, clock, deadline, EaglerXHandshake.nativeGameProtocol());\n\t}",
         "\t\treturn connectRelayWithPreLoginRetry(opener, clock, deadline, EaglerXHandshake.nativeGameProtocol(), 0);\n\t}"),
        ("connectSocket overloads",
         "\tstatic WebSocketPacketBridge connectSocket(IWebSocketClient socket, int timeoutMillis,\n"
         "\t\t\tString eaglerUsername, boolean directTCP, int gameProtocol) {\n"
         "\t\treturn connectSocket(socket, timeoutMillis, eaglerUsername, directTCP, null, 0L, null, 0, gameProtocol);\n\t}\n\n"
         "\tprivate static WebSocketPacketBridge connectSocket(IWebSocketClient socket, int timeoutMillis,\n"
         "\t\t\tString eaglerUsername, boolean directTCP, RelaySocketFactory preLoginRelaySocketFactory,\n"
         "\t\t\tlong preLoginRetryDeadlineMillis, RetryClock preLoginRetryClock, int preLoginRelayOpens, int gameProtocol) {\n",
         "\tstatic WebSocketPacketBridge connectSocket(IWebSocketClient socket, int timeoutMillis,\n"
         "\t\t\tString eaglerUsername, boolean directTCP, int gameProtocol) {\n"
         "\t\treturn connectSocket(socket, timeoutMillis, eaglerUsername, directTCP, null, 0L, null, 0, gameProtocol, 0);\n\t}\n\n"
         "\tstatic WebSocketPacketBridge connectSocket(IWebSocketClient socket, int timeoutMillis,\n"
         "\t\t\tString eaglerUsername, boolean directTCP, int gameProtocol, int viaProtocol) {\n"
         "\t\treturn connectSocket(socket, timeoutMillis, eaglerUsername, directTCP, null, 0L, null, 0, gameProtocol, viaProtocol);\n\t}\n\n"
         "\tprivate static WebSocketPacketBridge connectSocket(IWebSocketClient socket, int timeoutMillis,\n"
         "\t\t\tString eaglerUsername, boolean directTCP, RelaySocketFactory preLoginRelaySocketFactory,\n"
         "\t\t\tlong preLoginRetryDeadlineMillis, RetryClock preLoginRetryClock, int preLoginRelayOpens, int gameProtocol, int viaProtocol) {\n"),
        ("connectSocket body",
         "\t\ttry {\n"
         "\t\t\tboolean eaglerFrames = eaglerUsername != null;\n"
         "\t\t\tEaglerXHandshake.Result eaglerProfile = eaglerFrames\n"
         "\t\t\t\t? EaglerXHandshake.perform(socket, timeoutMillis, eaglerUsername, gameProtocol)\n"
         "\t\t\t\t: null;\n\n"
         "\t\t\tfinal Connection connection = new Connection(PacketFlow.CLIENTBOUND);\n"
         "\t\t\tEmbeddedChannel channel = new EmbeddedChannel(new ChannelInitializer<Channel>() {\n"
         "\t\t\t\t@Override\n"
         "\t\t\t\tprotected void initChannel(Channel channel) {\n"
         "\t\t\t\t\tChannelPipeline pipeline = channel.pipeline();\n"
         "\t\t\t\t\tConnection.configureSerialization(pipeline, PacketFlow.CLIENTBOUND, false, null);\n"
         "\t\t\t\t\tconnection.configurePacketHandler(pipeline);\n"
         "\t\t\t\t}\n"
         "\t\t\t});\n"
         "\t\t\tif (eaglerProfile != null) {\n"
         "\t\t\t\tconnection.setEaglerProfileUUID(eaglerProfile.uuid());\n"
         "\t\t\t}\n"
         "\t\t\tconnection.setEaglerGameProtocol(eaglerProfile != null ? eaglerProfile.gameProtocol() : gameProtocol);\n",
         "\t\ttry {\n"
         "\t\t\tboolean eaglerFrames = eaglerUsername != null;\n"
         "\t\t\t// VBV ViaVersion: a plain Minecraft server (relay, WISP, direct TCP) speaking another version. The\n"
         "\t\t\t// game always talks its own protocol to Via; the EaglerX handshake path keeps its own protocols.\n"
         "\t\t\tfinal int via = eaglerFrames || viaProtocol <= 0 || viaProtocol == EaglerXHandshake.nativeGameProtocol()\n"
         "\t\t\t\t\t? 0 : viaProtocol;\n"
         "\t\t\tfinal int clientProtocol = via > 0 ? EaglerXHandshake.nativeGameProtocol() : gameProtocol;\n"
         "\t\t\tEaglerXHandshake.Result eaglerProfile = eaglerFrames\n"
         "\t\t\t\t? EaglerXHandshake.perform(socket, timeoutMillis, eaglerUsername, clientProtocol)\n"
         "\t\t\t\t: null;\n\n"
         "\t\t\tfinal Connection connection = new Connection(PacketFlow.CLIENTBOUND);\n"
         "\t\t\tif (via > 0) {\n"
         "\t\t\t\tconnection.setVbvViaProtocol(via);\n"
         "\t\t\t}\n"
         "\t\t\tEmbeddedChannel channel = new EmbeddedChannel(new ChannelInitializer<Channel>() {\n"
         "\t\t\t\t@Override\n"
         "\t\t\t\tprotected void initChannel(Channel channel) {\n"
         "\t\t\t\t\tChannelPipeline pipeline = channel.pipeline();\n"
         "\t\t\t\t\tConnection.configureSerialization(pipeline, PacketFlow.CLIENTBOUND, false, null);\n"
         "\t\t\t\t\tconnection.configurePacketHandler(pipeline);\n"
         "\t\t\t\t}\n"
         "\t\t\t});\n"
         "\t\t\tif (eaglerProfile != null) {\n"
         "\t\t\t\tconnection.setEaglerProfileUUID(eaglerProfile.uuid());\n"
         "\t\t\t}\n"
         "\t\t\tconnection.setEaglerGameProtocol(via > 0 ? EaglerXHandshake.nativeGameProtocol()\n"
         "\t\t\t\t\t: eaglerProfile != null ? eaglerProfile.gameProtocol() : gameProtocol);\n"),
    ], "WebSocketPacketBridge.java")


def _apply_connect_screen(java: Path) -> None:
    _edit(java / "net/minecraft/client/gui/screens/ConnectScreen.java", "VBV ViaVersion", [
        ("imports",
         "import com.mojang.logging.LogUtils;\nimport com.mojang.authlib.GameProfile;",
         "import com.mojang.logging.LogUtils;\nimport com.mojang.authlib.GameProfile;\n"
         "import com.melonman106.vbvclient.via.VBVProtocols;\nimport com.melonman106.vbvclient.via.VBVVia;"),
        ("field",
         "   private int eaglerGameProtocol = -1;\n   private boolean protocolFallbackTried;",
         "   private int eaglerGameProtocol = -1;\n   private boolean protocolFallbackTried;\n   private boolean vbvViaRetryTried;"),
        ("connect start",
         "      final int attemptProtocol = this.eaglerGameProtocol;\n"
         "      LOGGER.info(\"Connecting to {}, {}\", hostAndPort.getHost(), hostAndPort.getPort());\n"
         "      Thread thread = new Thread(\"Server Connector #\" + UNIQUE_THREAD_ID.incrementAndGet()) {",
         "      final int attemptProtocol = this.eaglerGameProtocol;\n"
         "      // VBV ViaVersion: which server version to translate to, if not the game's own. Direct EaglerX and LAN\n"
         "      // worlds use the Eagler protocol, which Via does not translate.\n"
         "      final int viaChoice = VBVProtocols.resolveTarget(server);\n"
         "      final int viaTarget = viaChoice > 0 && viaChoice != EaglerXHandshake.nativeGameProtocol()\n"
         "            && VBVProtocols.canUseVia(server)\n"
         "            ? viaChoice : 0;\n"
         "      if (viaChoice > 0 && viaChoice != EaglerXHandshake.nativeGameProtocol() && viaTarget == 0) {\n"
         "         LOGGER.warn(\"ViaVersion is not used for EaglerX or LAN worlds; joining as Minecraft {}\", EaglerXHandshake.gameProtocolName(attemptProtocol));\n"
         "      }\n"
         "      LOGGER.info(\"Connecting to {}, {}\", hostAndPort.getHost(), hostAndPort.getPort());\n"
         "      Thread thread = new Thread(\"Server Connector #\" + UNIQUE_THREAD_ID.incrementAndGet()) {"),
        ("load Via",
         "               boolean wispMode = server.connectionMode() == ServerData.ConnectionMode.WISP;\n"
         "               boolean lanJoin = AddressResolver.isLANJoinURI(server.ip);\n"
         "               if (wispMode",
         "               boolean wispMode = server.connectionMode() == ServerData.ConnectionMode.WISP;\n"
         "               boolean lanJoin = AddressResolver.isLANJoinURI(server.ip);\n"
         "               if (viaTarget > 0) {\n"
         "                  ConnectScreen.this.updateStatus(Component.literal(\"Loading ViaVersion for Minecraft \" + VBVProtocols.name(viaTarget) + \"...\"));\n"
         "                  VBVVia.load(viaTarget);\n"
         "               }\n"
         "               if (wispMode"),
        ("direct TCP",
         "                  } else if (directTCP) {\n"
         "                     bridge = WebSocketPacketBridge.connectDirectTCP(\n"
         "                        targetAddress.getHost(), targetAddress.getPort(), 15000, attemptProtocol\n"
         "                     );\n"
         "                  } else if (directEagler) {",
         "                  } else if (directTCP) {\n"
         "                     bridge = WebSocketPacketBridge.connectDirectTCP(\n"
         "                        targetAddress.getHost(), targetAddress.getPort(), 15000, attemptProtocol, viaTarget\n"
         "                     );\n"
         "                  } else if (directEagler) {"),
        ("relay/WISP",
         "                           ConnectScreen.LOGGER.info(\"Connecting through {} {}/{}: {}\", wispMode ? \"WISP\" : \"relay\", i + 1, candidates.size(), AddressResolver.extractRelay(candidate));\n"
         "                           bridge = WebSocketPacketBridge.connect(candidate, attemptTimeout, attemptProtocol);\n"
         "                           break;",
         "                           ConnectScreen.LOGGER.info(\"Connecting through {} {}/{}: {}\", wispMode ? \"WISP\" : \"relay\", i + 1, candidates.size(), AddressResolver.extractRelay(candidate));\n"
         "                           bridge = WebSocketPacketBridge.connect(candidate, attemptTimeout, attemptProtocol, viaTarget);\n"
         "                           break;"),
        ("desktop connection",
         "                  address = resolvedAddress.get();\n"
         "                  pendingConnection = new Connection(PacketFlow.CLIENTBOUND);\n"
         "                  pendingConnection.setEaglerGameProtocol(attemptProtocol);",
         "                  address = resolvedAddress.get();\n"
         "                  pendingConnection = new Connection(PacketFlow.CLIENTBOUND);\n"
         "                  if (viaTarget > 0) {\n"
         "                     pendingConnection.setVbvViaProtocol(viaTarget);\n"
         "                  }\n"
         "                  pendingConnection.setEaglerGameProtocol(viaTarget > 0 ? EaglerXHandshake.nativeGameProtocol() : attemptProtocol);"),
        ("connection registered",
         "                  ConnectScreen.this.connection = pendingConnection;\n"
         "                  server.eaglerGameProtocol = eaglerProfile != null ? eaglerProfile.gameProtocol() : attemptProtocol;\n"
         "                  minecraft.getDownloadedPackSource().configureForServerControl(pendingConnection, convertPackStatus(server.getResourcePackStatus()));",
         "                  ConnectScreen.this.connection = pendingConnection;\n"
         "                  server.eaglerGameProtocol = viaTarget > 0 ? EaglerXHandshake.nativeGameProtocol()\n"
         "                     : eaglerProfile != null ? eaglerProfile.gameProtocol() : attemptProtocol;\n"
         "                  server.vbvActiveProtocol = viaTarget;\n"
         "                  pendingConnection.setVbvViaProtocol(viaTarget);\n"
         "                  minecraft.getDownloadedPackSource().configureForServerControl(pendingConnection, convertPackStatus(server.getResourcePackStatus()));"),
        ("exception retry",
         "               int requiredProtocol = EaglerXHandshake.requiredProtocolFromKick(message);\n"
         "               if (requiredProtocol < 0 && attemptProtocol == EaglerXHandshake.nativeGameProtocol()\n"
         "                     && EaglerXHandshake.isLoginClosedWithoutMessage(message)) {\n"
         "                  requiredProtocol = EaglerXHandshake.PROTOCOL_26_4;\n"
         "               }",
         "               if (viaTarget > 0 || VBVProtocols.canUseVia(server)) {\n"
         "                  int viaNext = VBVProtocols.nextAutoRetry(server, viaTarget > 0 ? viaTarget : attemptProtocol, message);\n"
         "                  if (viaNext > 0 && !ConnectScreen.this.vbvViaRetryTried) {\n"
         "                     VBVProtocols.acceptAutoRetry(server, viaNext);\n"
         "                     ConnectScreen.this.retryWithViaProtocol(minecraft, hostAndPort, server, transferState, viaNext);\n"
         "                     return;\n"
         "                  }\n"
         "               }\n"
         "               int requiredProtocol = EaglerXHandshake.requiredProtocolFromKick(message);\n"
         "               if (requiredProtocol < 0 && attemptProtocol == EaglerXHandshake.nativeGameProtocol()\n"
         "                     && EaglerXHandshake.isLoginClosedWithoutMessage(message) && viaTarget == 0) {\n"
         "                  requiredProtocol = EaglerXHandshake.PROTOCOL_26_4;\n"
         "               }"),
        ("retry method",
         "      retryThread.setUncaughtExceptionHandler(new DefaultUncaughtExceptionHandler(LOGGER));\n"
         "      retryThread.start();\n   }\n\n   private boolean retryHybridAuthentication(",
         "      retryThread.setUncaughtExceptionHandler(new DefaultUncaughtExceptionHandler(LOGGER));\n"
         "      retryThread.start();\n   }\n\n"
         "   /** VBV ViaVersion: retry an Auto join as the version the server's refusal named. */\n"
         "   private void retryWithViaProtocol(final Minecraft minecraft, final ServerAddress hostAndPort, final ServerData server,\n"
         "      final @Nullable TransferState transferState, final int nextProtocol) {\n"
         "      synchronized (this) {\n"
         "         if (this.aborted) {\n"
         "            return;\n"
         "         }\n"
         "         this.vbvViaRetryTried = true;\n"
         "         if (this.connection != null) {\n"
         "            this.connection.disconnect(ABORT_CONNECTION);\n"
         "            this.connection = null;\n"
         "         }\n"
         "      }\n"
         "      LOGGER.warn(\"Server refused the Via join protocol; retrying as Minecraft {}\", VBVProtocols.name(nextProtocol));\n"
         "      this.updateStatus(Component.literal(\"Retrying as Minecraft \" + VBVProtocols.name(nextProtocol) + \"...\"));\n"
         "      Thread retryThread = new Thread(\"Via Protocol Retry\") {\n"
         "         @Override\n"
         "         public void run() {\n"
         "            EagUtils.sleep(500);\n"
         "            if (!ConnectScreen.this.aborted) {\n"
         "               ConnectScreen.this.vbvViaRetryTried = false;\n"
         "               ConnectScreen.this.connect(minecraft, hostAndPort, server, transferState);\n"
         "            }\n"
         "         }\n"
         "      };\n"
         "      retryThread.setUncaughtExceptionHandler(new DefaultUncaughtExceptionHandler(LOGGER));\n"
         "      retryThread.start();\n   }\n\n   private boolean retryHybridAuthentication("),
    ], "ConnectScreen.java")


def _apply_manage_server(java: Path) -> None:
    _edit(java / "net/minecraft/client/gui/screens/ManageServerScreen.java", "VBVViaSelectScreen", [
        ("imports",
         "import it.unimi.dsi.fastutil.booleans.BooleanConsumer;\nimport net.minecraft.client.gui.GuiGraphicsExtractor;",
         "import com.melonman106.vbvclient.via.VBVProtocols;\n"
         "import com.melonman106.vbvclient.via.VBVViaSelectScreen;\n"
         "import it.unimi.dsi.fastutil.booleans.BooleanConsumer;\nimport java.util.List;\n"
         "import net.minecraft.client.gui.GuiGraphicsExtractor;"),
        ("fields",
         "   private EditBox ipEdit;\n   private EditBox nameEdit;\n\t   private ServerData.ConnectionMode connectionMode;",
         "   private EditBox ipEdit;\n   private EditBox nameEdit;\n   private Button viaButton;\n   private String viaTypedName;\n"
         "   private String viaTypedIp;\n   private boolean viaRestoreTyped;\n\t   private ServerData.ConnectionMode connectionMode;"),
        ("Via button and buttons moved down",
         "      this.addButton = this.addRenderableWidget(\n"
         "         Button.builder(CommonComponents.GUI_DONE, button -> this.onAdd()).bounds(this.width / 2 - 100, 176, 200, 20).build()\n"
         "      );\n"
         "      this.addRenderableWidget(\n"
         "         Button.builder(CommonComponents.GUI_CANCEL, button -> this.callback.accept(false))\n"
         "            .bounds(this.width / 2 - 100, 200, 200, 20)\n"
         "            .build()\n"
         "      );",
         "      // VBV ViaVersion: protocol selector for this server (Off, Auto or a release Via translates to).\n"
         "      this.viaButton = this.addRenderableWidget(\n"
         "         Button.builder(VBVProtocols.buttonLabel(this.serverData.vbvProtocol), button -> this.openViaSelect())\n"
         "            .bounds(this.width / 2 - 100, 172, 200, 20).build()\n"
         "      );\n"
         "      this.viaButton.setTooltip(Tooltip.create(Component.literal(\n"
         "         \"ViaVersion: join as an older Minecraft version. Auto uses the version the server reports.\")));\n"
         "      if (this.viaRestoreTyped) {\n"
         "         this.viaRestoreTyped = false;\n"
         "         this.nameEdit.setValue(this.viaTypedName == null ? \"\" : this.viaTypedName);\n"
         "         this.ipEdit.setValue(this.viaTypedIp == null ? \"\" : this.viaTypedIp);\n"
         "      }\n"
         "      this.addButton = this.addRenderableWidget(\n"
         "         Button.builder(CommonComponents.GUI_DONE, button -> this.onAdd()).bounds(this.width / 2 - 100, 196, 200, 20).build()\n"
         "      );\n"
         "      this.addRenderableWidget(\n"
         "         Button.builder(CommonComponents.GUI_CANCEL, button -> this.callback.accept(false))\n"
         "            .bounds(this.width / 2 - 100, 220, 200, 20)\n"
         "            .build()\n"
         "      );"),
        ("openViaSelect",
         "\t   private String addressPrefix() {",
         "\t   /** VBV ViaVersion: opens the scrollable protocol list; what was typed in the name and address boxes is kept. */\n"
         "\t   private void openViaSelect() {\n"
         "\t      List<VBVViaSelectScreen.Choice> choices = VBVProtocols.choices();\n"
         "\t      boolean found = false;\n"
         "\t      for (VBVViaSelectScreen.Choice choice : choices) {\n"
         "\t         if (choice.protocol() == this.serverData.vbvProtocol) {\n"
         "\t            found = true;\n"
         "\t            break;\n"
         "\t         }\n"
         "\t      }\n"
         "\t      if (!found) {\n"
         "\t         this.serverData.vbvProtocol = VBVProtocols.OFF;\n"
         "\t      }\n"
         "\t      this.viaTypedName = this.nameEdit.getValue();\n"
         "\t      this.viaTypedIp = this.ipEdit.getValue();\n"
         "\t      this.viaRestoreTyped = true;\n"
         "\t      final Button button = this.viaButton;\n"
         "\t      this.minecraft.gui.setScreen(new VBVViaSelectScreen(this, choices, this.serverData.vbvProtocol, protocol -> {\n"
         "\t         this.serverData.vbvProtocol = protocol;\n"
         "\t         this.serverData.vbvRetryProtocol = 0;\n"
         "\t         this.serverData.vbvRetries = 0;\n"
         "\t         if (button != null) {\n"
         "\t            button.setMessage(VBVProtocols.buttonLabel(protocol));\n"
         "\t         }\n"
         "\t      }));\n"
         "\t   }\n\n"
         "\t   private String addressPrefix() {"),
    ], "ManageServerScreen.java")


def _apply_join_screen(java: Path) -> None:
    _edit(java / "net/minecraft/client/gui/screens/multiplayer/JoinMultiplayerScreen.java", "vbvProtocol", [
        ("edit callback",
         "         current.setState(ServerData.State.INITIAL);\n         current.setResourcePackStatus(this.editingServer.getResourcePackStatus());",
         "         current.setState(ServerData.State.INITIAL);\n         current.setResourcePackStatus(this.editingServer.getResourcePackStatus());\n"
         "         current.vbvProtocol = this.editingServer.vbvProtocol;\n         current.vbvRetryProtocol = 0;\n         current.vbvRetries = 0;"),
    ], "JoinMultiplayerScreen.java")


def _apply_server_list(java: Path) -> None:
    _edit(java / "net/minecraft/client/gui/screens/multiplayer/ServerSelectionList.java", "VBVProtocols.isJoinable", [
        ("compatibility check",
         "                                          .setState(\n"
         "                                             EaglerXHandshake.isSupportedGameProtocol(this.serverData.protocol)\n"
         "                                                ? ServerData.State.SUCCESSFUL\n"
         "                                                : ServerData.State.INCOMPATIBLE\n"
         "                                          );",
         "                                          .setState(\n"
         "                                             com.melonman106.vbvclient.via.VBVProtocols.isJoinable(this.serverData)\n"
         "                                                ? ServerData.State.SUCCESSFUL\n"
         "                                                : ServerData.State.INCOMPATIBLE\n"
         "                                          );"),
    ], "ServerSelectionList.java")


VIA_FALLBACK = (
    "      int viaTried = this.connection.getVbvViaProtocol();\n"
    "      if (viaTried > 0 || com.melonman106.vbvclient.via.VBVProtocols.canUseVia(this.serverData)) {\n"
    "         // VBV ViaVersion: an Auto join retries the version the refusal names; a chosen version shows the refusal.\n"
    "         int viaNext = com.melonman106.vbvclient.via.VBVProtocols.nextAutoRetry(\n"
    "            this.serverData, viaTried > 0 ? viaTried : this.connection.getEaglerGameProtocol(), @REASON@);\n"
    "         if (viaNext < 0) {\n"
    "            if (viaTried > 0) {\n"
    "               return false;\n"
    "            }\n"
    "         } else {\n"
    "            com.melonman106.vbvclient.via.VBVProtocols.acceptAutoRetry(this.serverData, viaNext);\n"
    "            LOGGER.info(\"Server requires Minecraft {} (protocol {}); reconnecting via Via\",\n"
    "               com.melonman106.vbvclient.via.VBVProtocols.name(viaNext), viaNext);\n"
    "            Screen back = @BACK@;\n"
    "            if (this.minecraft.gui.screen() instanceof ConnectScreen) {\n"
    "               this.minecraft.gui.setScreen(back);\n"
    "            }\n"
    "            ConnectScreen.startConnecting(back, this.minecraft, ServerAddress.parseString(this.serverData.ip), this.serverData, false, null);\n"
    "            return true;\n"
    "         }\n"
    "      }\n"
)


def _apply_packet_listeners(java: Path) -> None:
    _edit(java / "net/minecraft/client/multiplayer/ClientHandshakePacketListenerImpl.java", "getVbvViaProtocol", [
        ("tryProtocolFallback",
         "   private boolean tryProtocolFallback(final @Nullable Component reason) {\n"
         "      if (this.serverData == null || reason == null) {\n"
         "         return false;\n"
         "      }\n"
         "      int currentProtocol = this.connection.getEaglerGameProtocol();",
         "   private boolean tryProtocolFallback(final @Nullable Component reason) {\n"
         "      if (this.serverData == null || reason == null) {\n"
         "         return false;\n"
         "      }\n"
         + VIA_FALLBACK.replace("@REASON@", "reason.getString()")
                      .replace("@BACK@", "this.parent != null ? this.parent : new JoinMultiplayerScreen(new TitleScreen())")
         + "      int currentProtocol = this.connection.getEaglerGameProtocol();"),
    ], "ClientHandshakePacketListenerImpl.java")

    _edit(java / "net/minecraft/client/multiplayer/ClientCommonPacketListenerImpl.java", "getVbvViaProtocol", [
        ("tryProtocolFallback",
         "   private boolean tryProtocolFallback(final DisconnectionDetails details) {\n"
         "      if (this.serverData == null || details.reason() == null) {\n"
         "         return false;\n"
         "      }\n"
         "      int currentProtocol = this.connection.getEaglerGameProtocol();",
         "   private boolean tryProtocolFallback(final DisconnectionDetails details) {\n"
         "      if (this.serverData == null || details.reason() == null) {\n"
         "         return false;\n"
         "      }\n"
         + VIA_FALLBACK.replace("@REASON@", "details.reason().getString()")
                      .replace("@BACK@", "Objects.requireNonNullElseGet(\n            this.postDisconnectScreen, () -> new JoinMultiplayerScreen(new TitleScreen())\n         )")
         + "      int currentProtocol = this.connection.getEaglerGameProtocol();"),
    ], "ClientCommonPacketListenerImpl.java")

    _edit(java / "net/minecraft/client/multiplayer/ClientPacketListener.java", "VBVProtocols.onJoined", [
        ("joined",
         "      if (this.serverData != null) {\n         this.serverData.eaglerProtocolFallbacks = 0;\n      }\n      this.localGameProfile = cookie.localGameProfile();",
         "      if (this.serverData != null) {\n         this.serverData.eaglerProtocolFallbacks = 0;\n"
         "         com.melonman106.vbvclient.via.VBVProtocols.onJoined(this.serverData);\n      }\n      this.localGameProfile = cookie.localGameProfile();"),
    ], "ClientPacketListener.java")

    _edit(java / "net/minecraft/client/multiplayer/ClientPacketListener.java", "VBVViaSync.onJoined", [
        ("version sync joined",
         "         com.melonman106.vbvclient.via.VBVProtocols.onJoined(this.serverData);\n      }\n      this.localGameProfile = cookie.localGameProfile();",
         "         com.melonman106.vbvclient.via.VBVProtocols.onJoined(this.serverData);\n      }\n"
         "      com.melonman106.vbvclient.via.VBVViaSync.onJoined(this.serverData == null ? 0 : this.serverData.vbvActiveProtocol);\n"
         "      this.localGameProfile = cookie.localGameProfile();"),
    ], "ClientPacketListener.java")


def _apply_version_sync(java: Path) -> None:
    """Keep client-side suggestions and the attack cooldown in line with the Via server version."""
    _edit(java / "net/minecraft/world/entity/player/Player.java", "VBVViaSync", [
        ("attack strength scale",
         "   public float getAttackStrengthScale(final float a) {\n"
         "      return Math.clamp((this.attackStrengthTicker + a) / this.getCurrentItemAttackStrengthDelay(), 0.0F, 1.0F);\n"
         "   }",
         "   public float getAttackStrengthScale(final float a) {\n"
         "      // VBV ViaVersion: servers before 1.9 have no attack cooldown; every hit is at full strength.\n"
         "      if (!com.melonman106.vbvclient.via.VBVViaSync.attackCooldown()) {\n"
         "         return 1.0F;\n"
         "      }\n"
         "      return Math.clamp((this.attackStrengthTicker + a) / this.getCurrentItemAttackStrengthDelay(), 0.0F, 1.0F);\n"
         "   }"),
        ("sweep attack",
         "   private boolean isSweepAttack(final boolean fullStrengthAttack, final boolean criticalAttack, final boolean knockbackAttack) {\n"
         "      if (fullStrengthAttack && !criticalAttack && !knockbackAttack && this.onGround()) {",
         "   private boolean isSweepAttack(final boolean fullStrengthAttack, final boolean criticalAttack, final boolean knockbackAttack) {\n"
         "      // VBV ViaVersion: sword sweep attacks came with the attack cooldown in 1.9.\n"
         "      if (!com.melonman106.vbvclient.via.VBVViaSync.attackCooldown()) {\n"
         "         return false;\n"
         "      }\n"
         "      if (fullStrengthAttack && !criticalAttack && !knockbackAttack && this.onGround()) {"),
    ], "Player.java")

    _edit(java / "net/minecraft/client/gui/Hud.java", "VBVViaSync", [
        ("crosshair attack indicator",
         "               if (this.minecraft.options.attackIndicator().get() == AttackIndicatorStatus.CROSSHAIR) {\n"
         "                  float attackStrengthScale = this.minecraft.player.getAttackStrengthScale(0.0F);",
         "               if (this.minecraft.options.attackIndicator().get() == AttackIndicatorStatus.CROSSHAIR\n"
         "                     && com.melonman106.vbvclient.via.VBVViaSync.attackCooldown()) {\n"
         "                  float attackStrengthScale = this.minecraft.player.getAttackStrengthScale(0.0F);"),
        ("hotbar attack indicator",
         "         if (this.minecraft.options.attackIndicator().get() == AttackIndicatorStatus.HOTBAR) {\n"
         "            float attackStrengthScale = this.minecraft.player.getAttackStrengthScale(0.0F);",
         "         if (this.minecraft.options.attackIndicator().get() == AttackIndicatorStatus.HOTBAR\n"
         "               && com.melonman106.vbvclient.via.VBVViaSync.attackCooldown()) {\n"
         "            float attackStrengthScale = this.minecraft.player.getAttackStrengthScale(0.0F);"),
    ], "Hud.java")

    _edit(java / "net/minecraft/client/multiplayer/ClientSuggestionContext.java", "VBVViaSync", [
        ("registry suggestions",
         "      return this.holderLookups().lookup(key).map(registry -> {\n"
         "         this.suggestRegistryElements(registry, elements, builder, filter);\n"
         "         return builder.buildFuture();\n"
         "      }).orElseGet(() -> this.customSuggestion(context));",
         "      return this.holderLookups().lookup(key).map(registry -> {\n"
         "         // VBV ViaVersion: on an older server, suggest the names that version has.\n"
         "         if (com.melonman106.vbvclient.via.VBVViaSync.active() && elements.shouldSuggestElements()) {\n"
         "            SuggestionsBuilder vbvAll = new SuggestionsBuilder(\"\", 0);\n"
         "            this.suggestRegistryElements(registry, elements, vbvAll, filter);\n"
         "            String vbvTyped = builder.getRemaining().toLowerCase(java.util.Locale.ROOT);\n"
         "            for (com.mojang.brigadier.suggestion.Suggestion suggestion : vbvAll.build().getList()) {\n"
         "               String vbvText = suggestion.getText();\n"
         "               if (vbvText.startsWith(\"#\")) {\n"
         "                  // Registry tags come from the server, so they are kept as they are.\n"
         "                  Identifier vbvTag = Identifier.tryParse(vbvText.substring(1));\n"
         "                  if (vbvTag != null) {\n"
         "                     net.minecraft.commands.suggestions.SuggestionContext.filterResources(\n"
         "                        java.util.List.of(vbvTag), vbvTyped, \"#\", vbvId -> vbvId,\n"
         "                        vbvId -> builder.suggest(\"#\" + vbvId, suggestion.getTooltip()));\n"
         "                  }\n"
         "               } else {\n"
         "                  Identifier vbvNative = Identifier.tryParse(vbvText);\n"
         "                  Identifier vbvMapped = vbvNative == null ? null\n"
         "                     : com.melonman106.vbvclient.via.VBVViaSync.remap(key, vbvNative);\n"
         "                  if (vbvMapped != null) {\n"
         "                     net.minecraft.commands.suggestions.SuggestionContext.filterResources(\n"
         "                        java.util.List.of(vbvMapped), vbvTyped, vbvId -> vbvId,\n"
         "                        vbvId -> builder.suggest(vbvId.toString(), suggestion.getTooltip()));\n"
         "                  }\n"
         "               }\n"
         "            }\n"
         "            return builder.buildFuture();\n"
         "         }\n"
         "         this.suggestRegistryElements(registry, elements, builder, filter);\n"
         "         return builder.buildFuture();\n"
         "      }).orElseGet(() -> this.customSuggestion(context));"),
        ("available sounds",
         "   public Stream<Identifier> availableSounds() {\n"
         "      return this.minecraft.getSoundManager().getAvailableSounds().stream();\n"
         "   }",
         "   public Stream<Identifier> availableSounds() {\n"
         "      // VBV ViaVersion: use the sounds the server's version has, under the names it knows.\n"
         "      return this.minecraft.getSoundManager().getAvailableSounds().stream()\n"
         "         .map(identifier -> com.melonman106.vbvclient.via.VBVViaSync.remap(\n"
         "            net.minecraft.core.registries.Registries.SOUND_EVENT, identifier))\n"
         "         .filter(java.util.Objects::nonNull);\n"
         "   }"),
    ], "ClientSuggestionContext.java")

    _edit(java / "net/minecraft/commands/suggestions/SuggestSummonableEntities.java", "VBVViaSync", [
        ("summonable entities",
         "            .filter(entityType -> entityType.isEnabled(((SuggestionContext)context.getSource()).enabledFeatures()) && entityType.canSummon()),\n"
         "         builder,\n"
         "         EntityType::getKey,\n"
         "         EntityType::getDescription",
         "            .filter(entityType -> entityType.isEnabled(((SuggestionContext)context.getSource()).enabledFeatures()) && entityType.canSummon())\n"
         "            .filter(entityType -> {\n"
         "               net.minecraft.resources.Identifier vbvKey = EntityType.getKey(entityType);\n"
         "               return vbvKey != null\n"
         "                  && com.melonman106.vbvclient.via.VBVViaSync.remap(net.minecraft.core.registries.Registries.ENTITY_TYPE, vbvKey) != null;\n"
         "            }),\n"
         "         builder,\n"
         "         entityType -> com.melonman106.vbvclient.via.VBVViaSync.remap(\n"
         "            net.minecraft.core.registries.Registries.ENTITY_TYPE, EntityType.getKey(entityType)),\n"
         "         EntityType::getDescription"),
    ], "SuggestSummonableEntities.java")

    _edit(java / "net/minecraft/commands/arguments/item/ItemParser.java", "VBVViaSync", [
        ("item components",
         "         SuggestionContext.filterResources(BuiltInRegistries.DATA_COMPONENT_TYPE.entrySet(), contents, entry -> entry.getKey().identifier(), entry -> {\n"
         "            DataComponentType<?> type = entry.getValue();\n"
         "            if (type.codec() != null) {\n"
         "               Identifier id = entry.getKey().identifier();\n"
         "               builder.suggest(id + suffix);\n"
         "            }\n"
         "         });",
         "         // VBV ViaVersion: use the components the server's version has, under the names it knows.\n"
         "         SuggestionContext.filterResources(BuiltInRegistries.DATA_COMPONENT_TYPE.entrySet().stream()\n"
         "            .filter(entry -> com.melonman106.vbvclient.via.VBVViaSync.exists(\n"
         "               net.minecraft.core.registries.Registries.DATA_COMPONENT_TYPE, entry.getKey().identifier()))\n"
         "            .toList(), contents,\n"
         "            entry -> com.melonman106.vbvclient.via.VBVViaSync.remap(\n"
         "               net.minecraft.core.registries.Registries.DATA_COMPONENT_TYPE, entry.getKey().identifier()),\n"
         "            entry -> {\n"
         "            DataComponentType<?> type = entry.getValue();\n"
         "            if (type.codec() != null) {\n"
         "               Identifier id = com.melonman106.vbvclient.via.VBVViaSync.remap(\n"
         "                  net.minecraft.core.registries.Registries.DATA_COMPONENT_TYPE, entry.getKey().identifier());\n"
         "               if (id != null) {\n"
         "                  builder.suggest(id + suffix);\n"
         "               }\n"
         "            }\n"
         "         });"),
    ], "ItemParser.java")

    _edit(java / "net/minecraft/commands/arguments/selector/options/EntitySelectorOptions.java", "VBVViaSync", [
        ("entity type selector",
         "                  if (state.canParseNegativeElement()) {\n"
         "                     SuggestionContext.suggestResource(BuiltInRegistries.ENTITY_TYPE.keySet(), b, String.valueOf('!'));\n"
         "                  }\n\n"
         "                  if (state.canParsePositiveElement()) {\n"
         "                     SuggestionContext.suggestResource(BuiltInRegistries.ENTITY_TYPE.keySet(), b);\n"
         "                  }",
         "                  // VBV ViaVersion: only entity types the server's version has.\n"
         "                  java.util.Collection<Identifier> vbvTypes = com.melonman106.vbvclient.via.VBVViaSync.filter(\n"
         "                     net.minecraft.core.registries.Registries.ENTITY_TYPE, BuiltInRegistries.ENTITY_TYPE.keySet());\n"
         "                  if (state.canParseNegativeElement()) {\n"
         "                     SuggestionContext.suggestResource(vbvTypes, b, String.valueOf('!'));\n"
         "                  }\n\n"
         "                  if (state.canParsePositiveElement()) {\n"
         "                     SuggestionContext.suggestResource(vbvTypes, b);\n"
         "                  }"),
    ], "EntitySelectorOptions.java")


def apply(root: Path) -> None:
    """Install the 26.4.1 ViaVersion hooks in the generated project at root. Idempotent."""
    root = Path(root).resolve()
    if not root.is_dir():
        raise SystemExit(f"::error::Generated project directory is missing: {root}")
    if not is_26_4(root):
        print("[VBV via] not a 26.4.1 project; no 26.4 Via hooks installed")
        return
    java = root / "game" / "src" / "main" / "java"
    _apply_build(root)
    _apply_teavm_compat(root)
    _apply_server_data(java)
    _apply_connection(java)
    _apply_bridge(java)
    _apply_connect_screen(java)
    _apply_manage_server(java)
    _apply_join_screen(java)
    _apply_server_list(java)
    _apply_packet_listeners(java)
    _apply_version_sync(java)
    print("[VBV via] 26.4.1 ViaVersion hooks ready")


if __name__ == "__main__":
    import sys

    if len(sys.argv) < 2:
        raise SystemExit("::error::Generated Eaglercraft 26.4.1 project path was not supplied")
    apply(Path(sys.argv[1]))

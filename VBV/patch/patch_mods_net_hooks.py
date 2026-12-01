#!/usr/bin/env python3
"""Wire the importable mods' networking into the generated Eagler 26.2 sources.

Six small additions:

* ServerboundCustomPayloadPacket: the client may send the custom payload "vbvclient:mods" (ModsListPayload). Without
  this entry the packet could not be written at all.
* ClientHandshakePacketListenerImpl, both places that send the client brand while joining (the normal login and the
  EaglerX login): one call to ModsListSender.send right after the brand. This copy is sent in the configuration
  phase, early enough for a server that reads configuration payloads; it skips LAN worlds, Realms and ?safe sessions.
* ClientboundCustomPayloadPacket (gameplay): the client may receive "vbvclient:required_mods" (RequiredModsPayload).
  Unknown payload ids are already discarded, so this only adds the type the client understands.
* ClientCommonPacketListenerImpl: one branch that hands a RequiredModsPayload to RequiredModsHandler instead of
  treating it as an unknown payload.
* ClientPacketListener.handleLogin: one call to ModsListSender.send when the play phase starts. This is the copy a
  normal play-phase server / plugin can read; the configuration copy above is not seen by one.

The client brand and everything else in the handshake stay exactly as they were. Each edit has its own exact marker,
so a re-run never applies one twice. Fail closed: every anchor must match exactly once, and nothing is written unless
all of them do.
"""
from pathlib import Path
import sys

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

JAVA = Path(sys.argv[1]).resolve() / "game" / "src" / "main" / "java"
MODS = "com.melonman106.vbvclient.mods"

EDITS = [
    (
        "net/minecraft/network/protocol/common/ServerboundCustomPayloadPacket.java",
        "payload",
        "// VBV_MODS_NET_HOOK: payload",
        "               new CustomPacketPayload.TypeAndCodec<>(LANPlayerSkinPayload26.TYPE, LANPlayerSkinPayload26.STREAM_CODEC)\n",
        "               new CustomPacketPayload.TypeAndCodec<>(LANPlayerSkinPayload26.TYPE, LANPlayerSkinPayload26.STREAM_CODEC),\n"
        "               // VBV_MODS_NET_HOOK: payload\n"
        f"               new CustomPacketPayload.TypeAndCodec<>({MODS}.ModsListPayload.TYPE, {MODS}.ModsListPayload.STREAM_CODEC)\n",
    ),
    (
        "net/minecraft/client/multiplayer/ClientHandshakePacketListenerImpl.java",
        "login",
        "// VBV_MODS_NET_HOOK: login",
        "      this.connection.send(new ServerboundCustomPayloadPacket(new BrandPayload(ClientBrandRetriever.getClientModName())));\n",
        "      this.connection.send(new ServerboundCustomPayloadPacket(new BrandPayload(ClientBrandRetriever.getClientModName())));\n"
        "      // VBV_MODS_NET_HOOK: login\n"
        f"      {MODS}.ModsListSender.send(this.connection, this.serverData);\n",
    ),
    (
        "net/minecraft/client/multiplayer/ClientHandshakePacketListenerImpl.java",
        "eaglerx-login",
        "// VBV_MODS_NET_HOOK: eaglerx-login",
        "      connection.send(new ServerboundCustomPayloadPacket(new BrandPayload(ClientBrandRetriever.getClientModName())));\n",
        "      connection.send(new ServerboundCustomPayloadPacket(new BrandPayload(ClientBrandRetriever.getClientModName())));\n"
        "      // VBV_MODS_NET_HOOK: eaglerx-login\n"
        f"      {MODS}.ModsListSender.send(connection, serverData);\n",
    ),
    (
        "net/minecraft/network/protocol/common/ClientboundCustomPayloadPacket.java",
        "required-mods-codec",
        "// VBV_MODS_NET_HOOK: required-mods-codec",
        "               new CustomPacketPayload.TypeAndCodec<>(LANPlayerSkinPayload26.TYPE, LANPlayerSkinPayload26.STREAM_CODEC)\n",
        "               new CustomPacketPayload.TypeAndCodec<>(LANPlayerSkinPayload26.TYPE, LANPlayerSkinPayload26.STREAM_CODEC),\n"
        "               // VBV_MODS_NET_HOOK: required-mods-codec\n"
        f"               new CustomPacketPayload.TypeAndCodec<>({MODS}.RequiredModsPayload.TYPE, {MODS}.RequiredModsPayload.STREAM_CODEC)\n",
    ),
    (
        "net/minecraft/client/multiplayer/ClientCommonPacketListenerImpl.java",
        "required-mods-handler",
        "// VBV_MODS_NET_HOOK: required-mods-handler",
        "         if (payload instanceof BrandPayload brand) {\n"
        "            this.serverBrand = brand.brand();\n"
        "         } else {\n"
        "            this.handleCustomPayload(payload);\n"
        "         }\n",
        "         if (payload instanceof BrandPayload brand) {\n"
        "            this.serverBrand = brand.brand();\n"
        f"         }} else if (payload instanceof {MODS}.RequiredModsPayload requiredMods) {{\n"
        "            // VBV_MODS_NET_HOOK: required-mods-handler\n"
        f"            {MODS}.RequiredModsHandler.receive(requiredMods);\n"
        "         } else {\n"
        "            this.handleCustomPayload(payload);\n"
        "         }\n",
    ),
    (
        "net/minecraft/client/multiplayer/ClientPacketListener.java",
        "play-login",
        "// VBV_MODS_NET_HOOK: play-login",
        "   public void handleLogin(final ClientboundLoginPacket packet) {\n"
        "      PacketUtils.ensureRunningOnSameThread(packet, this, this.minecraft.packetProcessor());\n",
        "   public void handleLogin(final ClientboundLoginPacket packet) {\n"
        "      PacketUtils.ensureRunningOnSameThread(packet, this, this.minecraft.packetProcessor());\n"
        "      // VBV_MODS_NET_HOOK: play-login\n"
        f"      {MODS}.ModsListSender.send(this.connection, this.serverData);\n",
    ),
]

# Validate and stage every edit before writing any file.
staged = {}
for rel, label, marker, anchor, replacement in EDITS:
    path = JAVA / rel
    if not path.is_file():
        raise SystemExit(f"::error::{rel} is missing")

    text = staged.get(path)
    if text is None:
        text = path.read_text(encoding="utf-8")

    if (marker + "\n") in text:  # the newline keeps 'login' from matching 'eaglerx-login'
        staged[path] = text
        continue

    count = text.count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::VBV mods net hook '{label}' anchor matched {count} time(s) "
            f"in {rel}; expected exactly 1"
        )

    staged[path] = text.replace(anchor, replacement, 1)

changed = []
for path, text in staged.items():
    if text != path.read_text(encoding="utf-8"):
        changed.append(path)

for path in changed:
    path.write_text(staged[path], encoding="utf-8")

print(
    f"[VBV mods net] verified {len(EDITS)} distinct hooks "
    f"({len(changed)} file(s) updated)"
)

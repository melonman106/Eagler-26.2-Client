#!/usr/bin/env python3
"""Wire the importable mods' "mods list" into the generated Eagler 26.2 networking sources.

Three small edits, all of them additions:

* ServerboundCustomPayloadPacket: the client may send the custom payload "vbvclient:mods" (ModsListPayload). Without
  this entry the packet could not be written at all.
* ClientHandshakePacketListenerImpl, both places that send the client brand while joining (the normal login and the
  EaglerX login): one call to ModsListSender.send right after the brand. The call skips LAN worlds, Realms and
  ?safe sessions, and catches every problem itself, so it cannot break joining a server.

The client brand and everything else in the handshake stay exactly as they were. Each edit has its own exact marker, so
a re-run never applies one twice. Fail closed: every anchor must match exactly once, and nothing is written unless all
of them do.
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

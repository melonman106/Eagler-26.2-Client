# ServerSideMod

The server half of the client's "this server needs mods" feature: a **Fabric 26.2 server mod** that reads the mods
list a VBV client sends on joining and asks the client to install anything the server requires.

It is what makes the client's required-mods screen work end to end:

1. A VBV client sends its mods list on `vbvclient:mods` while it is still configuring the connection, before it can
   join the world (and again at play login).
2. This mod checks the list against `config/vbv-required-mods.json`, by exact mod id and version range.
3. If something is missing it sends `vbvclient:required_mods`, which opens the client's **This server needs mods**
   screen with the download links.
4. The client downloads and installs the packs, reloads the page and joins again; this time the list satisfies the
   config.
5. With `"enforce": true` the client is held in the configuration phase until its list arrives, and a player whose
   list is missing a mod is disconnected right there - before joining the world, with no grace period.

A client that is not VBV never sends the list and never shows the screen; with `enforce` on, it is disconnected before
it joins, once `modsListTimeoutSeconds` passes without a list (give it a message that says the client is required).
Nothing is ever downloaded or installed by the server.

## Driving an imported client mod (`vbvclient:mod_data`)

The same jar can send the server-to-mod messages documented in `docs/importable-mods.md`: a HUD panel, a chat or
action-bar line, an interop channel, a map palette, map chunks, or a clear. The client applies one only when that mod is
loaded, allowed on this server by the player's rule, and opted in with `info.json` `"server"`; nothing can run a
command, place a block or hand out an item.

```java
import com.melonman106.vbv.serverside.VBVModData;

VBVModData.hud(player, "quest_board", "QUEST", List.of("Bring 3 rubies", "Talk to the smith"));
VBVModData.channel(player, "quest_board", "boss_phase", "2");
VBVModData.clear(player, "quest_board");
```

`VBVModData` has `hud`, `message`, `channel`, `palette`, `chunks` and `clear`; each returns false when the input is invalid
or the packet cannot be sent. A client that does not know the channel discards it on arrival. `VBVModData.send(player,
json)` sends a message a plugin built ahead of time, `ModDataMessage` has the same checked JSON builders without
networking, and `ModDataPayload` is the packet for a plugin that owns its own sending. The builders are checked by
`test/run-protocol-tests.sh`.

## Requirements

- A **Fabric 26.2 server** (Minecraft 26.2 is non-obfuscated, so there are no Yarn mappings to pick).
- **Fabric Loader 0.20.1+** and **Fabric API 0.161.0+26.2** in the server's `mods/` folder (the mod uses Fabric API's
  networking, join event and command APIs).
- Java 25 to build; the built jar runs on the server's Java 25.

## Build

```bash
cd ServerSideMod
./gradlew build          # jar in build/libs/vbv-required-mods-1.0.0.jar
```

The `.github/workflows/08-compile-serverside-mod.yml` workflow does the same on every change under `ServerSideMod/`
and uploads the jar as a build artifact. The game-free protocol code is checked first with
`bash test/run-protocol-tests.sh`, which needs only a JDK.

## Install

1. Put `vbv-required-mods-1.0.0.jar` and Fabric API into the server's `mods/` folder.
2. Start the server once: it writes `config/vbv-required-mods.json` with nothing required.
3. Fill in the mods, then run `/vbvmods reload` (or restart).

## Config

```json
{
  "message": "This server uses the Arena weapon pack.",
  "enforce": false,
  "allowClientsWithoutRegistrySync": true,
  "modsListTimeoutSeconds": 5,
  "mods": [
    {
      "id": "critical_strike",
      "name": "Critical Strike",
      "version": ">=1.0.0",
      "url": "https://packs.example.com/critical_strike-1.0.6.zip",
      "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
      "size": 48213
    }
  ]
}
```

| Field | Meaning |
| --- | --- |
| `message` | Text at the top of the client's screen (240 characters at most). |
| `enforce` | `true` disconnects a player whose list does not satisfy the config while they are still joining, before they reach the world; `false` only shows the screen. |
| `allowClientsWithoutRegistrySync` | `true` marks the registries Fabric would sync optional at server start, so Fabric API does not disconnect a VBV client during registry sync before this mod can check it; `false` keeps Fabric's protection. |
| `modsListTimeoutSeconds` | How long the configuration phase waits for a client's mods list; 1-300, default 5. A VBV client sends it immediately; after this an enforcing server refuses a client that sent nothing. |
| `mods[].id` | **Exact** mod id: `[a-z][a-z0-9_-]{1,63}`. No `vbv:` or `vbvclient:` prefix. |
| `mods[].name` | Shown on the client's screen; defaults to the id. |
| `mods[].version` | A range: `*`, `1.2.3`, `>=1.2`, `1.2.x`, `~1.2`, `^1.2`, `>=1.0 <2.0`, `1.0 || 2.0`. Defaults to `*`. |
| `mods[].url` | `https://` address of the pack zip, on a host with a dot in it. |
| `mods[].sha256` | 64 hex characters, checked by the client after the download. |
| `mods[].size` | The zip's exact size in bytes (1 to 24 MiB). |

The client's own limits are enforced here too: at most 16 mods, 24 MiB per file and 96 MiB in total. A broken entry is
reported in the log and on `/vbvmods reload`, and is left out instead of failing the whole config.

## The Fabric API registry-sync disconnect

A Fabric server with modded registry entries (items, blocks, ...) disconnects any client that cannot handle
`fabric:registry/sync` during the configuration phase, with "This server requires Fabric Loader and Fabric API installed
on your client!" and the namespaces of the modded entries. That happens before this mod's own check, so the client
never reaches the required-mods screen while it is on.

With `allowClientsWithoutRegistrySync` on (the default), the mod marks those registries optional at server start. Fabric
API then lets the client through and this mod's check decides. Fabric clients are still synced normally. The trade-off:
a client that does not know the server's extra registry entries may show wrong blocks or items, so turn the switch off
if the server adds content that joining clients must have. The log lists the registries and entry namespaces that were
marked, so it is clear when the switch did something.

`size` and `sha256` must be of the exact file the URL serves: the client discards a download that does not match. Build
the zip with the client's importer (for example `artifacts/build_critical_strike_mod.py`), then read its size and
`sha256sum` for the config.

The version is the version in the pack's own manifest (`fabric.mod.json`/`info.json`), not the file name.

## Protocol

| Channel | Direction | Body |
| --- | --- | --- |
| `vbvclient:mods` | client to server | one JSON string (format 1): `client`, `clientVersion`, `minecraft`, `mods[{id, version, kind, emulated?, backing?}]`, `truncated?` |
| `vbvclient:required_mods` | server to client | one JSON string (format 1): `message`, `mods[{id, name, version, url, sha256, size}]` |

Both payloads write their text with `writeUtf` (a VarInt length, then UTF-8), which is what the client uses. The client
sends its list twice - during the configuration phase, before it can join, and again at play login. Both copies are
registered here; the configuration copy decides, and with `enforce` on it is judged before the player enters the world.
Nothing else about the connection is changed.

The list is **self-reported by the client**: this mod stops honest players from forgetting to install a pack, and it is
not an anti-cheat. Entries the client marks `emulated` (its faked Fabric Loader and Fabric API) are matched like any
other entry, exactly as the client's own check does.

## Commands

| Command | What it does |
| --- | --- |
| `/vbvmods reload` | Re-reads the config and re-checks everyone online. Reports config problems. |
| `/vbvmods status` | Shows what is required and, for each player online, whether their list satisfies it. |

Both need command permission level 3 (ops have it). Players with that level also skip the requirement themselves,
which keeps the server usable while the config is being set up.

## What this cannot do

- It cannot make a client install anything: the player presses **Download and install** on the client's screen.
- It cannot verify the pack's contents; the client checks the size, the ZIP header and the SHA-256 the server gave.
- A server without this mod never asks anything, and the client then has nothing to reply to. A client without this
  mod (or any non-VBV client) never sends a list, so with `enforce` on it is kicked with the same message.

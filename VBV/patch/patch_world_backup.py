#!/usr/bin/env python3
"""World backups in the storage folder, and the per-server packs applied on join.

The classes themselves ship in ``VBV/src`` and are copied into the game tree by
``post_vbv_fixes.py``, so this script only connects them to three places the project does not own:

* ``Minecraft.tick()`` runs the backup job every client tick. A world is zipped after its integrated
  server has released the folder lock, so the backup can reuse the engine's own backup code.
* ``VBVStorage.updateServer`` already applies a server profile's render distance on join; it now also
  applies the profile's saved resource packs.
* ``VBVStorageScreen`` gets the button that opens the Worlds screen.

Run this after ``post_vbv_fixes.py``: that step copies the VBV sources into the game tree, and a run
before it would edit the files that are about to be overwritten.
"""
from pathlib import Path
import sys

MARKER = "VBV_WORLD_BACKUP"
if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

ROOT = Path(sys.argv[1]).resolve()
GAME = ROOT / "game/src/main/java"
MINECRAFT = GAME / "net/minecraft/client/Minecraft.java"
STORAGE = GAME / "com/melonman106/vbvclient/VBVStorage.java"
STORAGE_SCREEN = GAME / "com/melonman106/vbvclient/VBVStorageScreen.java"

for path in (MINECRAFT, STORAGE, STORAGE_SCREEN):
    if not path.is_file():
        raise SystemExit(f"::error::VBV world backup: {path} is missing")


def patch_minecraft():
    text = MINECRAFT.read_text(encoding="utf-8")
    if MARKER in text:
        print("[VBV worlds] Minecraft.tick already runs the backup job")
        return
    anchor = "\n   public void tick() {\n"
    count = text.count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::VBV world backup: Minecraft.tick() matched {count} time(s); expected 1"
        )
    text = text.replace(
        anchor,
        anchor
        + "      com.melonman106.vbvclient.VBVWorldBackup.tick(); // " + MARKER + ": back up a world once it has closed\n",
        1,
    )
    if text.count(MARKER) != 1:
        raise SystemExit("::error::VBV world backup: the Minecraft.tick hook was not installed once")
    MINECRAFT.write_text(text, encoding="utf-8")
    print("[VBV worlds] Minecraft.tick runs the backup job")


def patch_storage():
    text = STORAGE.read_text(encoding="utf-8")
    if MARKER in text:
        print("[VBV worlds] the server profile already applies its packs")
        return
    anchor = "            if (!normalized.isEmpty()) applyProfile(address);\n"
    count = text.count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::VBV world backup: the updateServer profile line matched {count} time(s); expected 1"
        )
    text = text.replace(
        anchor,
        anchor
        + "            if (!normalized.isEmpty()) VBVServerPacks.applyFor(address); // " + MARKER + "\n",
        1,
    )
    STORAGE.write_text(text, encoding="utf-8")
    print("[VBV worlds] a server join applies the profile's packs")


def patch_storage_screen():
    text = STORAGE_SCREEN.read_text(encoding="utf-8")
    if MARKER in text:
        print("[VBV worlds] the storage screen already links the Worlds page")
        return
    anchor = (
        'addButton("World Storage Info",x,137,b->show("Worlds","Imported worlds are copied into Worlds/. '
        'Minecraft saves remain managed by the native game save system."));}'
    )
    count = text.count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::VBV world backup: the Worlds tab line matched {count} time(s); expected 1"
        )
    text = text.replace(
        anchor,
        'addButton("World Storage Info",x,137,b->show("Worlds","Imported worlds are copied into Worlds/. '
        'Minecraft saves remain managed by the native game save system."));'
        'addButton("World Backups & Restore",x,162,b->VBVNav.open(new VBVWorldsScreen(this)));} // '
        + MARKER,
        1,
    )
    STORAGE_SCREEN.write_text(text, encoding="utf-8")
    print("[VBV worlds] the storage screen links the Worlds page")


patch_minecraft()
patch_storage()
patch_storage_screen()

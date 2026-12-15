#!/usr/bin/env python3
"""Litematica-style ghost schematics.

Two small hooks and one check, all installed or none:

  1. Minecraft.tick()      - lets VBVLitematica see the Schematics key and the ghost toggle key
                             (both configurable in VBVKeybinds).
  2. LevelRenderer         - draws the ghost at the end of the main pass, after the translucent
                             terrain, so water and glass stay in front of it.

The ghost itself is read-only: the reader is VBVLitematicFile and the drawing is
VBVLitematicaRenderer. Nothing is written into the world. Every anchor must match exactly once or
the script aborts before writing anything, and a second run is a no-op.
"""
from pathlib import Path
import sys

MARKER = "VBV_SCHEMATIC"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

JAVA = Path(sys.argv[1]).resolve() / "game" / "src" / "main" / "java"
CLIENT = "net/minecraft/client"

# 1. Client tick: the key and the screen.
TICK = f"{CLIENT}/Minecraft.java"
TICK_ANCHOR = "      this.clientTickCount++;\n"
TICK_HOOK = TICK_ANCHOR + (
    "      // " + MARKER + ": the Schematics key opens the screen; the level renderer draws the ghost.\n"
    "      com.melonman106.vbvclient.VBVLitematica.tick(this);\n"
)

# 2. Level renderer: after the translucent terrain, before the frame graph closes.
LEVEL = f"{CLIENT}/renderer/LevelRenderer.java"
LEVEL_ANCHOR = "            featureFrame.executeTranslucentAfterTerrain();\n"
LEVEL_HOOK = LEVEL_ANCHOR + (
    "            // " + MARKER + ": the ghost sits over the terrain and under the HUD\n"
    "            com.melonman106.vbvclient.VBVLitematicaRenderer.render(\n"
    "               this.levelRenderState.cameraRenderState.pos,\n"
    "               mainTarget.get()\n"
    "            );\n"
)

EDITS = [
    (TICK, TICK_ANCHOR, TICK_HOOK, "client tick"),
    (LEVEL, LEVEL_ANCHOR, LEVEL_HOOK, "translucent pass"),
]

files = {}
for rel, _anchor, _hook, label in EDITS:
    path = JAVA / rel
    if not path.is_file():
        raise SystemExit(f"::error::{rel} is missing ({label})")
    if rel not in files:
        files[rel] = path.read_text(encoding="utf-8")

already = [rel for rel, text in files.items() if MARKER in text]
if already and len(already) == len(files):
    print("[VBV Schematic] hooks already present")
    raise SystemExit(0)
if already:
    raise SystemExit(
        "::error::VBV Schematic hooks are partly applied (" + ", ".join(sorted(already)) + "); refusing to continue"
    )

for rel, anchor, _hook, label in EDITS:
    count = files[rel].count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::VBV Schematic hook '{label}' anchor matched {count} time(s) in {rel}; expected exactly 1"
        )

# The draw hook reuses the debug-quads pipeline (translucent, no depth write, no culling).
pipelines = JAVA / f"{CLIENT}/renderer/RenderPipelines.java"
if not pipelines.is_file():
    raise SystemExit(f"::error::{CLIENT}/renderer/RenderPipelines.java is missing")
if "public static final RenderPipeline DEBUG_QUADS" not in pipelines.read_text(encoding="utf-8"):
    raise SystemExit("::error::RenderPipelines no longer has DEBUG_QUADS; the schematic ghost needs it")

pending = {}
for rel, anchor, hook, _label in EDITS:
    pending[rel] = files[rel].replace(anchor, hook, 1)
for rel, text in pending.items():
    (JAVA / rel).write_text(text, encoding="utf-8")
print(f"[VBV Schematic] installed {len(EDITS)} hooks in {len(pending)} files")

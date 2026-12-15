#!/usr/bin/env python3
"""Place the ores an imported mod declares in worldgen.json into new chunks.

The reader and the position maths already live in ``ModWorldgen`` (game-free, covered by plain-JVM tests). What was
missing is the call from the chunk generator. This patch adds one line to
``ChunkGenerator.applyBiomeDecoration`` just after the game's own features have run and before the decoration step
returns, so a mod's ore replaces the stone the chunk already has instead of being painted over later.

The call is guarded inside ``VBVModWorldgen``: an unknown block is skipped, a bad rule skips only its own placements,
and any unexpected error stops the hook for the session instead of failing chunk generation.
"""
from pathlib import Path
import sys

MARKER = "VBV_MOD_WORLDGEN"
REL = "game/src/main/java/net/minecraft/world/level/chunk/ChunkGenerator.java"
ANCHOR = (
    "            level.setCurrentlyGenerating(null);\n"
    "            if (SharedConstants.DEBUG_FEATURE_COUNT) {"
)
CALL = (
    "            level.setCurrentlyGenerating(null);\n"
    "            // " + MARKER + ": the imported mods' ores are placed after the game's own features.\n"
    "            com.melonman106.vbvclient.VBVModWorldgen.decorate(level, chunk);\n"
    "            if (SharedConstants.DEBUG_FEATURE_COUNT) {"
)

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

ROOT = Path(sys.argv[1]).resolve()
path = ROOT / REL
if not path.is_file():
    raise SystemExit(f"::error::{REL} is missing")

text = path.read_text(encoding="utf-8")
if MARKER in text:
    print(f"[VBV worldgen] mod ores already connected in {REL}")
else:
    count = text.count(ANCHOR)
    if count != 1:
        raise SystemExit(
            f"::error::VBV worldgen: the applyBiomeDecoration tail in {REL} matched {count} time(s); expected 1"
        )
    text = text.replace(ANCHOR, CALL, 1)
    if text.count(MARKER) != 1 or text.count("VBVModWorldgen.decorate(level, chunk);") != 1:
        raise SystemExit(f"::error::VBV worldgen: the hook was not written exactly once in {REL}")
    path.write_text(text, encoding="utf-8")
    print(f"[VBV worldgen] mod ores are placed in new chunks ({REL})")

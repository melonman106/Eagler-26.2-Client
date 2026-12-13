#!/usr/bin/env python3
"""Add the Social button to the in-game pause menu.

One edit with an exact anchor: under Advancements and Stats, the pause menu gets a
full-width Social button that opens the native Friends screen, the same screen as
Extras > Friends. A second run is a no-op, and a changed anchor stops the build
before anything is written.
"""
from pathlib import Path
import sys

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

PAUSE = (Path(sys.argv[1]).resolve() / "game" / "src" / "main" / "java"
         / "net" / "minecraft" / "client" / "gui" / "screens" / "PauseScreen.java")
if not PAUSE.is_file():
    raise SystemExit(f"::error::patch_social_hook: {PAUSE} is missing")

pause = PAUSE.read_text(encoding="utf-8")
if "VBV_SOCIAL" in pause:
    print("[VBV social] pause menu button already present")
    raise SystemExit(0)

anchor = (
    "      helper.addChild(this.openScreenButton(STATS, "
    "() -> new StatsScreen(this, this.minecraft.player.getStats())));\n"
)
if pause.count(anchor) != 1:
    raise SystemExit(
        "::error::patch_social_hook: expected exactly one Stats button anchor, "
        f"found {pause.count(anchor)}"
    )

addition = anchor + (
    "      // VBV_SOCIAL: Social opens the native Friends screen.\n"
    "      helper.addChild(\n"
    "         Button.builder(Component.literal(\"Social\"), button -> this.minecraft.gui.setScreen(\n"
    "            new com.melonman106.vbvclient.VBVFriendsScreen(this)))\n"
    "            .width(204)\n"
    "            .build(),\n"
    "         2\n"
    "      );\n"
)
pause = pause.replace(anchor, addition, 1)

if pause.count("VBV_SOCIAL") != 1 or "VBVFriendsScreen" not in pause:
    raise SystemExit("::error::patch_social_hook: the Social button was not installed exactly once")

PAUSE.write_text(pause, encoding="utf-8")
print("[VBV social] the pause menu opens the Friends screen from a Social button")

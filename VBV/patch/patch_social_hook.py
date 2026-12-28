#!/usr/bin/env python3
"""Add the Social and Voice buttons to the in-game pause menu.

Two edits with exact anchors: under Advancements and Stats, the pause menu gets a
full-width Social button that opens the native Friends screen (the same screen as
Extras > Friends) and a full-width Voice button that opens the ERV voice screen.
Each button is idempotent, and a changed anchor stops the build before anything is
written.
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
changed = False

if "VBV_SOCIAL" not in pause:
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
    changed = True

if "VBV_ERV_VOICE" not in pause:
    social = (
        "      // VBV_SOCIAL: Social opens the native Friends screen.\n"
        "      helper.addChild(\n"
        "         Button.builder(Component.literal(\"Social\"), button -> this.minecraft.gui.setScreen(\n"
        "            new com.melonman106.vbvclient.VBVFriendsScreen(this)))\n"
        "            .width(204)\n"
        "            .build(),\n"
        "         2\n"
        "      );\n"
    )
    if pause.count(social) != 1:
        raise SystemExit(
            "::error::patch_social_hook: expected exactly one Social button block, "
            f"found {pause.count(social)}"
        )
    addition = social + (
        "      // VBV_ERV_VOICE: Voice opens the ERV voice and groups screen.\n"
        "      helper.addChild(\n"
        "         Button.builder(Component.literal(\"Voice\"), button -> this.minecraft.gui.setScreen(\n"
        "            new com.melonman106.vbvclient.VBVErvVoiceScreen(this)))\n"
        "            .width(204)\n"
        "            .build(),\n"
        "         2\n"
        "      );\n"
    )
    pause = pause.replace(social, addition, 1)
    changed = True

if pause.count("VBV_SOCIAL") != 1 or "VBVFriendsScreen" not in pause:
    raise SystemExit("::error::patch_social_hook: the Social button was not installed exactly once")
if pause.count("VBV_ERV_VOICE") != 1 or "VBVErvVoiceScreen" not in pause:
    raise SystemExit("::error::patch_social_hook: the Voice button was not installed exactly once")

if changed:
    PAUSE.write_text(pause, encoding="utf-8")
    print("[VBV social] the pause menu opens the Friends screen from a Social button and voice chat from a Voice button")
else:
    print("[VBV social] pause menu Social and Voice buttons already present")

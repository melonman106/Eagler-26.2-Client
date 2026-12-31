#!/usr/bin/env python3
"""Add the Friends entry to the in-game pause menu and handle the Voice button.

Two PauseScreen layouts are handled, chosen from the source itself:

* Minecraft 26.4.1 has the official 20x20 Friends icon button. On the web client that button is
  greyed out and disabled because the Mojang friends service is not available, so this stage
  makes it stay enabled and open the native VBV Friends screen instead. Voice chat has no
  pause-menu button on 26.4.1: voice opens from its keybind (key.vbv.voice_menu, default J). A text
  Social button and a Voice button written by an older version of this stage are removed, so the
  menu has one Friends entry and no Voice entry.
* The older 26.2 workspace has no official Friends button and no voice-menu keybind: it keeps the
  full-width Social button that opens the Friends screen, plus the Voice button.

Each edit is idempotent, and a changed anchor stops the build before anything is written.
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

STATS_ANCHOR = (
    "      helper.addChild(this.openScreenButton(STATS, "
    "() -> new StatsScreen(this, this.minecraft.player.getStats())));\n"
)
SOCIAL_BLOCK = (
    "      // VBV_SOCIAL: Social opens the native Friends screen.\n"
    "      helper.addChild(\n"
    "         Button.builder(Component.literal(\"Social\"), button -> this.minecraft.gui.setScreen(\n"
    "            new com.melonman106.vbvclient.VBVFriendsScreen(this)))\n"
    "            .width(204)\n"
    "            .build(),\n"
    "         2\n"
    "      );\n"
)
# 26.2 has no voice-menu keybind, so it keeps the Voice button. On 26.4.1 this block is only
# removed (it was written by an older version of this stage).
VOICE_BLOCK = (
    "      // VBV_ERV_VOICE: Voice opens the ERV voice and groups screen.\n"
    "      helper.addChild(\n"
    "         Button.builder(Component.literal(\"Voice\"), button -> this.minecraft.gui.setScreen(\n"
    "            new com.melonman106.vbvclient.VBVErvVoiceScreen(this)))\n"
    "            .width(204)\n"
    "            .build(),\n"
    "         2\n"
    "      );\n"
)
# The original 26.4.1 button: its press asks to enable the Mojang friend list and then opens
# FriendsOverlayScreen, and it is disabled on the web client (isOfflineDeveloperMode).
FRIENDS_BUTTON_ORIGINAL = (
    "      this.friends = CommonButtons.friends(\n"
    "         20,\n"
    "         var1x -> OnlineOptionsScreen.confirmFriendsListEnabled(\n"
    "            this.minecraft, () -> this.minecraft.gui.setScreen(new FriendsOverlayScreen(this.minecraft, this, this.friendsListActions)), this\n"
    "         ),\n"
    "         !this.minecraft.isDemo() && !this.minecraft.isOfflineDeveloperMode()\n"
    "      );"
)
FRIENDS_BUTTON_VBV = (
    "      // VBV_FRIENDS_BUTTON: the official Friends icon opens the native VBV Friends screen\n"
    "      // and stays enabled where the Mojang friends service is unavailable (web client).\n"
    "      this.friends = CommonButtons.friends(\n"
    "         20,\n"
    "         var1x -> this.minecraft.gui.setScreen(new com.melonman106.vbvclient.VBVFriendsScreen(this)),\n"
    "         true\n"
    "      );"
)

has_official_friends_button = "CommonButtons.friends(" in pause

if has_official_friends_button:
    # 26.4.1: make the official Friends icon button the working Friends entry.
    if "VBV_FRIENDS_BUTTON" not in pause:
        if pause.count(FRIENDS_BUTTON_ORIGINAL) != 1:
            raise SystemExit(
                "::error::patch_social_hook: expected exactly one official Friends button block, "
                f"found {pause.count(FRIENDS_BUTTON_ORIGINAL)}"
            )
        pause = pause.replace(FRIENDS_BUTTON_ORIGINAL, FRIENDS_BUTTON_VBV, 1)
        changed = True
    if "VBV_SOCIAL" in pause:
        if pause.count(SOCIAL_BLOCK) != 1:
            raise SystemExit(
                "::error::patch_social_hook: an old Social button block was found but not exactly once"
            )
        pause = pause.replace(SOCIAL_BLOCK, "", 1)
        changed = True
    # Voice opens from its keybind on 26.4.1; drop a Voice button written by an older stage.
    if "VBV_ERV_VOICE" in pause:
        if pause.count(VOICE_BLOCK) != 1:
            raise SystemExit(
                "::error::patch_social_hook: an old Voice button block was found but not exactly once"
            )
        pause = pause.replace(VOICE_BLOCK, "", 1)
        changed = True
    # These two imports were only used by the replaced button press; drop them so the generated
    # PauseScreen has no unused imports.
    for unused_import in (
        "import net.minecraft.client.gui.screens.friends.FriendsOverlayScreen;\n",
        "import net.minecraft.client.gui.screens.options.OnlineOptionsScreen;\n",
    ):
        if unused_import in pause:
            if pause.count(unused_import) != 1:
                raise SystemExit(
                    f"::error::patch_social_hook: import matched more than once: {unused_import.strip()}"
                )
            pause = pause.replace(unused_import, "", 1)
            changed = True
else:
    # Older 26.2 workspace: no official Friends button and no voice-menu keybind, so add the
    # Social and Voice text buttons.
    if "VBV_SOCIAL" not in pause:
        if pause.count(STATS_ANCHOR) != 1:
            raise SystemExit(
                "::error::patch_social_hook: expected exactly one Stats button anchor, "
                f"found {pause.count(STATS_ANCHOR)}"
            )
        pause = pause.replace(STATS_ANCHOR, STATS_ANCHOR + SOCIAL_BLOCK, 1)
        changed = True
    if "VBV_ERV_VOICE" not in pause:
        if pause.count(STATS_ANCHOR) != 1:
            raise SystemExit(
                "::error::patch_social_hook: expected exactly one Stats button anchor, "
                f"found {pause.count(STATS_ANCHOR)}"
            )
        pause = pause.replace(STATS_ANCHOR, STATS_ANCHOR + VOICE_BLOCK, 1)
        changed = True

if has_official_friends_button:
    if pause.count("VBV_FRIENDS_BUTTON") != 1 or pause.count("VBVFriendsScreen") != 1:
        raise SystemExit(
            "::error::patch_social_hook: the Friends button was not installed exactly once"
        )
    if "FriendsOverlayScreen(this.minecraft" in pause:
        raise SystemExit(
            "::error::patch_social_hook: the official Friends button still opens the dead friends overlay"
        )
    if "VBV_SOCIAL" in pause:
        raise SystemExit("::error::patch_social_hook: the old Social text button was not removed")
    if "VBV_ERV_VOICE" in pause or "VBVErvVoiceScreen" in pause:
        raise SystemExit(
            "::error::patch_social_hook: the pause menu still has a Voice button; voice chat opens from its keybind"
        )
else:
    if pause.count("VBV_SOCIAL") != 1 or pause.count("VBVFriendsScreen") != 1:
        raise SystemExit(
            "::error::patch_social_hook: the Social button was not installed exactly once"
        )
    if pause.count("VBV_ERV_VOICE") != 1 or pause.count("VBVErvVoiceScreen") != 1:
        raise SystemExit(
            "::error::patch_social_hook: the Voice button was not installed exactly once"
        )

if changed:
    PAUSE.write_text(pause, encoding="utf-8")
    if has_official_friends_button:
        print("[VBV social] the pause menu Friends icon opens the Friends screen; voice chat opens from its keybind")
    else:
        print("[VBV social] the pause menu opens the Friends screen from a Social button and voice chat from a Voice button")
else:
    if has_official_friends_button:
        print("[VBV social] pause menu Friends entry already present and no Voice button")
    else:
        print("[VBV social] pause menu Friends and Voice buttons already present")

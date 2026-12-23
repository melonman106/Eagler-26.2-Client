#!/usr/bin/env python3
"""Put the world-loading screens on the monochrome Mojang look and shorten worldgen stalls.

Two screens appear between the main menu and the world:

* ``EaglerIntegratedServerBusyScreen`` - what the browser build shows while the integrated server
  starts ("Starting up integrated server", "Preparing spawn area", ...). It drew the classic tiled
  dirt menu background behind a status line and a button.
* ``LevelLoadingScreen`` - the single-thread path, with vanilla's "Downloading terrain" text, a
  chunk map and a thin green bar.

Both now draw the monochrome Mojang Studios loading screen from ``VBVLoadingTheme``: pure black
backdrop, white wordmark, percentage text above the bar and a white outlined bar near the bottom.
``EaglerWorldgenExecutor``'s first generation bursts are also shortened so the page repaints more
often while the spawn area is generated.
"""
from pathlib import Path
import sys

MARKER = "VBV_LOADING_THEME"
WORLDGEN_MARKER = "VBV_WORLDGEN_BURST"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

ROOT = Path(sys.argv[1]).resolve()
JAVA = ROOT / "game" / "src" / "main" / "java"

BUSY_REL = "net/lax1dude/eaglercraft/v1_8/sp/gui/EaglerIntegratedServerBusyScreen.java"
LEVEL_REL = "net/minecraft/client/gui/screens/LevelLoadingScreen.java"
WORLDGEN_REL = "net/lax1dude/eaglercraft/v1_8/sp/server/EaglerWorldgenExecutor.java"


def read(rel):
    path = JAVA / rel
    if not path.is_file():
        raise SystemExit(f"::error::{rel} is missing")
    return path, path.read_text(encoding="utf-8")


def replace_once(text, anchor, replacement, label):
    count = text.count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::{label} anchor matched {count} time(s); expected exactly 1"
        )
    return text.replace(anchor, replacement, 1)


# ----- 1. the integrated-server busy screen: monochrome backdrop, wordmark, bar and % -----
busy_path, busy = read(BUSY_REL)
if MARKER not in busy:
    # Widgets move around the centred wordmark: status and elapsed above the percentage line and
    # the bar, Cancel below the bar.
    busy = replace_once(
        busy,
        "\t\tthis.statusWidget = this.addRenderableWidget(new StringWidget(this.width / 2, this.height / 2 - 30,\n",
        "\t\tthis.statusWidget = this.addRenderableWidget(new StringWidget(this.width / 2,\n"
        f"\t\t\t\tcom.melonman106.vbvclient.VBVLoadingTheme.statusY(this.height), // {MARKER}\n",
        "busy status widget",
    )
    busy = replace_once(
        busy,
        "\t\tthis.elapsedWidget = this.addRenderableWidget(new StringWidget(this.width / 2, this.height / 2 - 16,\n",
        "\t\tthis.elapsedWidget = this.addRenderableWidget(new StringWidget(this.width / 2,\n"
        "\t\t\t\tcom.melonman106.vbvclient.VBVLoadingTheme.elapsedY(this.width, this.height),\n",
        "busy elapsed widget",
    )
    busy = replace_once(
        busy,
        "\t\t}).bounds(this.width / 2 - 100, this.height / 2 + 8, 200, 20).build());\n",
        "\t\t}).bounds(this.width / 2 - 100, com.melonman106.vbvclient.VBVLoadingTheme.buttonY(this.height),\n"
        "\t\t\t\t200, 20).build());\n",
        "busy cancel button",
    )
    # The status line no longer carries the percentage: VBVLoadingTheme draws it above the bar and
    # eases it through every value in between.
    busy = replace_once(
        busy,
        "\t\tString message = SingleplayerServerController26.worldStatusString();\n"
        "\t\tfloat progress = SingleplayerServerController26.worldStatusProgress();\n",
        "\t\tString message = SingleplayerServerController26.worldStatusString();\n",
        "busy progress local",
    )
    busy = replace_once(
        busy,
        "\t\tComponent text = progress > 0.0f\n"
        "\t\t\t\t? Component.translatableWithFallback(\"singleplayer.busy.progress\", \"%s%s %s%%\", line,\n"
        "\t\t\t\t\t\t\".\".repeat(dots / 10 + 1), Mth.floor(progress * 100.0f))\n"
        "\t\t\t\t: Component.translatableWithFallback(\"singleplayer.busy.progressNoPercent\", \"%s%s\", line,\n"
        "\t\t\t\t\t\t\".\".repeat(dots / 10 + 1));\n",
        f"\t\t// {MARKER}: the percentage is drawn above the bar by VBVLoadingTheme.\n"
        "\t\tComponent text = Component.translatableWithFallback(\"singleplayer.busy.progressNoPercent\", \"%s%s\", line,\n"
        "\t\t\t\t\".\".repeat(dots / 10 + 1));\n",
        "busy status text",
    )
    busy = replace_once(
        busy,
        "\t\t\tstatusWidget.setPosition(this.width / 2 - w / 2, this.height / 2 - 30);\n",
        "\t\t\tstatusWidget.setPosition(this.width / 2 - w / 2, com.melonman106.vbvclient.VBVLoadingTheme.statusY(this.height));\n",
        "busy status position",
    )
    busy = replace_once(
        busy,
        "\t\t\telapsedWidget.setPosition(this.width / 2 - w / 2, this.height / 2 - 16);\n",
        "\t\t\telapsedWidget.setPosition(this.width / 2 - w / 2, com.melonman106.vbvclient.VBVLoadingTheme.elapsedY(this.width, this.height));\n",
        "busy elapsed position",
    )
    # 26.2 passes mouse coordinates to extractBackground; 26.4.1 passes only the graphics.
    old_anchor = (
        "\t@Override\n"
        "\tpublic void extractBackground(final net.minecraft.client.gui.GuiGraphicsExtractor graphics,\n"
        "\t\t\tfinal int mouseX, final int mouseY, final float a) {\n"
        "\t\t// upstream busy screen uses the classic tiled menu background\n"
        "\t\tthis.extractMenuBackground(graphics);\n"
        "\t}\n"
    )
    new_anchor = (
        "\t@Override\n"
        "\tpublic void extractBackground(final net.minecraft.client.gui.GuiGraphicsExtractor graphics) {\n"
        "\t\t// upstream busy screen uses the classic tiled menu background\n"
        "\t\tthis.extractMenuBackground(graphics);\n"
        "\t}\n"
    )
    if busy.count(old_anchor) == 1:
        anchor = old_anchor
        signature = (
            "\t@Override\n"
            "\tpublic void extractBackground(final net.minecraft.client.gui.GuiGraphicsExtractor graphics,\n"
            "\t\t\tfinal int mouseX, final int mouseY, final float a) {\n"
        )
    else:
        anchor = new_anchor
        signature = (
            "\t@Override\n"
            "\tpublic void extractBackground(final net.minecraft.client.gui.GuiGraphicsExtractor graphics) {\n"
        )
    replacement = (
        signature
        + f"\t\t// {MARKER}: the monochrome Mojang loading screen instead of the tiled dirt background.\n"
        + "\t\tcom.melonman106.vbvclient.VBVLoadingTheme.shell(graphics, this.width, this.height,\n"
        + "\t\t\t\tSingleplayerServerController26.worldStatusProgress());\n"
        + "\t}\n"
    )
    busy = replace_once(busy, anchor, replacement, "busy screen background")
    busy_path.write_text(busy, encoding="utf-8")
    print("[VBV loading] integrated-server busy screen themed")
else:
    print("[VBV loading] integrated-server busy screen already themed")

# ----- 2. LevelLoadingScreen: the same monochrome screen instead of the chunk map and green bar -----
level_path, level = read(LEVEL_REL)
if MARKER not in level:
    level_block = (
        "      int xCenter = this.width / 2;\n"
        "      int yCenter = this.height / 2;\n"
        "      ChunkLoadStatusView statusView = this.loadTracker.statusView();\n"
        "      int textTop;\n"
        "      if (statusView != null) {\n"
        "         int size = 2;\n"
        "         extractChunksForRendering(graphics, xCenter, yCenter, 2, 0, statusView);\n"
        "         textTop = yCenter - statusView.radius() * 2 - 9 * 3;\n"
        "      } else {\n"
        "         textTop = yCenter - 50;\n"
        "      }\n"
        "\n"
        "      graphics.centeredText(this.font, DOWNLOADING_TERRAIN_TEXT, xCenter, textTop, -1);\n"
        "      if (this.loadTracker.hasProgress()) {\n"
        "         this.drawProgressBar(graphics, xCenter - 100, textTop + 9 + 3, 200, 2, this.smoothedProgress);\n"
        "      }\n"
    )
    level_replacement = (
        f"      // {MARKER}: the monochrome Mojang loading screen instead of the chunk map,\n"
        "      // \"Downloading terrain\" line and thin green bar. The percentage sits above the bar.\n"
        "      com.melonman106.vbvclient.VBVLoadingTheme.shell(graphics, this.width, this.height,\n"
        "         this.loadTracker.hasProgress() ? this.smoothedProgress : -1.0F);\n"
    )
    if level.count(level_block) == 1:
        level = replace_once(level, level_block, level_replacement, "level loading screen progress")
    else:
        # 26.4.1 passes an extra "draw chunk grid" flag to extractChunksForRendering.
        level_block_26_4 = level_block.replace(
            "extractChunksForRendering(graphics, xCenter, yCenter, 2, 0, statusView);",
            "extractChunksForRendering(graphics, xCenter, yCenter, 2, 0, statusView, false);",
        )
        level = replace_once(level, level_block_26_4, level_replacement, "level loading screen progress")
    level_path.write_text(level, encoding="utf-8")
    print("[VBV loading] level loading screen themed")
else:
    print("[VBV loading] level loading screen already themed")

# ----- 3. shorter worldgen bursts while the spawn area is generated -----
worldgen_path, worldgen = read(WORLDGEN_REL)
if WORLDGEN_MARKER not in worldgen:
    worldgen = replace_once(
        worldgen,
        "\tprivate static final long INITIAL_SLICE_MILLIS = 128L;\n",
        f"\t// {WORLDGEN_MARKER}: 128 ms let the loading screen sit still for over a tenth of a\n"
        "\t// second per burst; 48 ms keeps the spawn generation responsive at a small throughput cost.\n"
        "\tprivate static final long INITIAL_SLICE_MILLIS = 48L;\n",
        "worldgen slice",
    )
    worldgen_path.write_text(worldgen, encoding="utf-8")
    print("[VBV loading] worldgen bursts shortened to 48 ms")
else:
    print("[VBV loading] worldgen bursts already shortened")

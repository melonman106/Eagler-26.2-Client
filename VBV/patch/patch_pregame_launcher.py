#!/usr/bin/env python3
"""Show the VBV launcher before the game boots.

The generated page normally starts a five-second countdown and then calls the game's
``main`` entry point. That means the browser must unpack assets, build the Wasm module
and draw the loading page before the player can choose an instance or switch a mod.

This patch replaces the countdown page with the pre-game launcher. Nothing calls
``main`` until the launcher's Play button runs ``beginLoad``. The loading screen and
the game boot then run exactly as before, so the page still shows the boot progress
after Play.
"""
from pathlib import Path
import re
import sys

MARKER = "VBV_PREGAME_LAUNCHER"
TEMPLATE = Path(__file__).resolve().parent / "pregame_launcher.html"
REL = "target_teavm/src/web/index.html"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")
if not TEMPLATE.is_file():
    raise SystemExit(f"::error::VBV pre-game launcher template is missing: {TEMPLATE}")

ROOT = Path(sys.argv[1]).resolve()
path = ROOT / REL
if not path.is_file():
    raise SystemExit(f"::error::{REL} is missing")

html = path.read_text(encoding="utf-8")
if MARKER in html:
    print("[VBV pre-game] launcher already installed")
    raise SystemExit(0)

# This patch runs after patch_boot_splash.py. Requiring its marker keeps the anchor
# checks below tied to the markup that script produces.
if "VBV_BOOT_SPLASH" not in html:
    raise SystemExit("::error::VBV pre-game launcher needs patch_boot_splash.py to run first")

launcher = TEMPLATE.read_text(encoding="utf-8").strip()

# Keep the loading screen out of the first paint. It is the white/dark boot page with the
# boot status and progress bar; the launcher must be the first thing the player sees. The
# gate is removed by beginLoad only when the game is actually starting.
gate = '<style id="vbv_pregame_gate">#loading_screen{display:none !important;}</style>'
head_end = html.find("</head>")
if head_end < 0:
    raise SystemExit("::error::VBV pre-game launcher: closing </head> was not found")
html = html[:head_end] + "\t\t" + gate + "\n\t" + html[head_end:]

countdown_at = html.find('<div id="launch_countdown_screen"')
game_frame_at = html.find('<div id="game_frame"')
if countdown_at < 0 or game_frame_at < 0 or countdown_at > game_frame_at:
    raise SystemExit("::error::VBV pre-game launcher could not find the countdown and game_frame blocks")
html = html[:countdown_at] + launcher + "\n\t\t" + html[game_frame_at:]

# Make beginLoad reachable from the launcher script. It is defined in the same
# closure as the rest of the boot code, so a normal element handler cannot see it.
begin_open = "\t\t\t\tfunction beginLoad() {\n"
if html.count(begin_open) != 1:
    raise SystemExit("::error::VBV pre-game launcher: beginLoad() opening matched %d time(s); expected 1"
                     % html.count(begin_open))
html = html.replace(
    begin_open,
    begin_open
    + "\t\t\t\t\tvar gate = document.getElementById(\"vbv_pregame_gate\");\n"
    + "\t\t\t\t\tif(gate && gate.parentNode) { gate.parentNode.removeChild(gate); }\n"
    + "\t\t\t\t\tvar reveal = document.getElementById(\"loading_screen\");\n"
    + "\t\t\t\t\tif(reveal) { reveal.style.display = \"flex\"; }\n",
    1,
)

begin_anchor = (
    "\t\t\t\t\tsetTimeout(startGame, 100);\n"
    "\t\t\t\t}\n"
)
if html.count(begin_anchor) != 1:
    raise SystemExit("::error::VBV pre-game launcher: beginLoad() anchor matched %d time(s); expected 1"
                     % html.count(begin_anchor))
html = html.replace(
    begin_anchor,
    begin_anchor
    + "\t\t\t\twindow.__vbvBeginLoad = beginLoad; // " + MARKER + ": Play calls this\n",
    1,
)

# Remove the old countdown timer and its skip button handler. If this block stays,
# the game starts by itself and the launcher is removed before the player can use it.
legacy = re.compile(
    r"\n[ \t]*// Legacy launch countdown\.\n"
    r".*?"
    r"document\.getElementById\(\"skipCountdown\"\)\.addEventListener\(\"click\", function\(\) \{\n"
    r"[ \t]*launchSkipCountdown = true;\n"
    r"[ \t]*\}\);\n",
    re.S,
)
if len(legacy.findall(html)) != 1:
    raise SystemExit("::error::VBV pre-game launcher: legacy countdown block matched %d time(s); expected 1"
                     % len(legacy.findall(html)))
html = legacy.sub(
    "\n\t\t\t\t\t// " + MARKER + ": the game waits for Play. No countdown starts the boot.\n",
    html,
    count=1,
)

# Verification: exactly one boot entry, one Play button, no old timer, and the
# launcher markup still covers the loading screen.
required = [
    ('id="launch_countdown_screen"', 1),
    ('id="vbv-play"', 1),
    ('window.__vbvBeginLoad = beginLoad', 1),
    ('id="vbv_pregame_gate"', 1),
    ('main([]);', 1),
]
for token, expected in required:
    count = html.count(token)
    if count != expected:
        raise SystemExit(f"::error::VBV pre-game launcher verification: {token!r} found {count} time(s); expected {expected}")
for forbidden in ("launchInterval", "launchCounter", "launchSkipCountdown", "skipCountdown", "setInterval(launchTick"):
    if forbidden in html:
        raise SystemExit(f"::error::VBV pre-game launcher verification: old countdown token remains: {forbidden}")
if 'window.location.search.indexOf("autostart") >= 0' not in html:
    raise SystemExit("::error::VBV pre-game launcher removed the headless autostart path")

path.write_text(html, encoding="utf-8")
print("[VBV pre-game] launcher installed; the game waits for Play")

#!/usr/bin/env python3
"""Show the VBV launcher before the game boots, on both web pages.

The generated workspace has two pages:

* ``target_teavm/src/web/index.html`` is the JavaScript client page. It starts a
  five-second countdown and then calls the game's ``main`` entry point.
* ``target_teavm_wasm_gc/src/web/index.html`` is the shipped Wasm-GC shell.
  ``deploy_wasm_web.sh`` copies it to ``build/web`` and the single-file
  packager reads that copy, so this page is the one the player downloads.

Both pages get the pre-game launcher. Nothing calls ``main`` until the
launcher's Play button runs ``beginLoad``. The loading screen and the game boot
then run exactly as before, so the page still shows the boot progress after
Play.
"""
from pathlib import Path
import base64
import json
import re
import shutil
import sys
import zipfile

import build_stamp

MARKER = "VBV_PREGAME_LAUNCHER"
TEMPLATE = Path(__file__).resolve().parent / "pregame_launcher.html"
REL_JS = "target_teavm/src/web/index.html"
REL_WASM_GC = "target_teavm_wasm_gc/src/web/index.html"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")
if not TEMPLATE.is_file():
    raise SystemExit(f"::error::VBV pre-game launcher template is missing: {TEMPLATE}")

ROOT = Path(sys.argv[1]).resolve()
for rel in (REL_JS, REL_WASM_GC):
    if not (ROOT / rel).is_file():
        raise SystemExit(f"::error::{rel} is missing")

# The Wispcraft page is a separate tool. Copy it next to both split web builds so
# the launcher can offer it. The single-file build has no folder for it, and the
# launcher hides the Settings row after its HEAD probe fails.
wisp_src = Path(__file__).resolve().parent.parent / "vendor" / "wispcraft-injector" / "index.html"
if wisp_src.is_file():
    wisp_html = wisp_src.read_text(encoding="utf-8")
    # The injector page loads an unused Rollup bundle from unpkg. Keep the upstream
    # source intact, but ship a local copy without that third-party request.
    wisp_html = re.sub(
        r'\s*<script src="https://unpkg\.com/@rollup/browser/dist/rollup\.browser\.js"></script>\r?\n?',
        "\n",
        wisp_html,
        count=1,
    )
    for rel in (REL_JS, REL_WASM_GC):
        wisp_dest = (ROOT / rel).parent / "vbv-tools/wispcraft"
        wisp_dest.mkdir(parents=True, exist_ok=True)
        (wisp_dest / "index.html").write_text(wisp_html, encoding="utf-8")
        for extra in ("LICENSE", "README.md"):
            extra_src = wisp_src.parent / extra
            if extra_src.is_file():
                shutil.copy2(extra_src, wisp_dest / extra)
    print("[VBV pre-game] Wispcraft injector copied to the web builds")
else:
    print("[VBV pre-game] Wispcraft injector is not vendored; the Settings row stays hidden")

launcher = TEMPLATE.read_text(encoding="utf-8").strip()


def _safe_mod_id(stem):
    value = re.sub(r"[^a-zA-Z0-9._-]+", "-", stem.strip().lower())
    value = re.sub(r"-+", "-", value).strip("-._")
    return value or "resource-pack-mod"


def _display_name(stem):
    value = re.sub(r"[_-]+", " ", re.sub(r"\u00a7.", "", stem)).strip()
    return value or "Resource Pack"


def _text_from_component(value):
    if isinstance(value, str):
        return value
    if isinstance(value, list):
        return "".join(_text_from_component(part) for part in value)
    if isinstance(value, dict):
        if "text" in value:
            return str(value["text"])
        if "translate" in value:
            return str(value["translate"])
        if "extra" in value:
            return _text_from_component(value["extra"])
    return str(value)


def _read_pack_description(zippath):
    try:
        with zipfile.ZipFile(zippath) as zf:
            names = [n.replace("\\", "/").lstrip("/") for n in zf.namelist()]
            root = ""
            if "pack.mcmeta" not in names:
                for prefix in sorted({n.split("/", 1)[0] for n in names if "/" in n}):
                    if f"{prefix}/pack.mcmeta" in names:
                        root = prefix + "/"
                        break
            meta = json.loads(zf.read(root + "pack.mcmeta").decode("utf-8"))
            pack = meta.get("pack", {}) if isinstance(meta, dict) else {}
            if isinstance(pack, dict) and "description" in pack:
                return _text_from_component(pack["description"])
    except (OSError, KeyError, UnicodeDecodeError, ValueError, zipfile.BadZipFile):
        pass
    return ""


def _bundled_pack_entries():
    mods_pack = Path(__file__).resolve().parent.parent.parent / "ModsPack"
    if not mods_pack.is_dir():
        return []
    rows = []
    for zippath in sorted(p for p in mods_pack.rglob("*.zip") if p.is_file() and "__MACOSX" not in p.parts):
        mod_id = _safe_mod_id(zippath.stem)
        name = _display_name(zippath.stem)
        description = re.sub(r"\u00a7.", "", _read_pack_description(zippath))
        description = re.sub(r"\s+", " ", description).strip()
        if not description:
            description = "Bundled resource pack."
        if len(description) > 96:
            description = description[:93].rstrip() + "..."
        rows.append(
            "{ id: %s, name: %s, desc: %s, pack: true }"
            % (
                json.dumps(mod_id, ensure_ascii=True),
                json.dumps(name, ensure_ascii=True),
                json.dumps(description, ensure_ascii=True),
            )
        )
    return rows


_pack_marker = "/* __VBV_BUNDLED_PACK_ENTRIES__ */"
if _pack_marker not in launcher:
    raise SystemExit("::error::VBV pre-game launcher: bundled-pack marker is missing from the template")
_pack_rows = _bundled_pack_entries()
launcher = launcher.replace(
    _pack_marker,
    (",\n    " + ",\n    ".join(_pack_rows)) if _pack_rows else "",
    1,
)
print(f"[VBV pre-game] {len(_pack_rows)} bundled resource-pack switches in the launcher")

# Build identity: the footer and the Settings page show the same stamp that the host serves in
# vbv-build.txt, so a page that came from an old cache can be seen at a glance.
for placeholder in ("__VBV_BUILD__", "__VBV_BUILD_DATE__"):
    if placeholder not in launcher:
        raise SystemExit(f"::error::VBV pre-game launcher: {placeholder} is missing from the template")
launcher = launcher.replace("__VBV_BUILD__", build_stamp.stamp())
launcher = launcher.replace("__VBV_BUILD_DATE__", build_stamp.built())
print(f"[VBV pre-game] build stamp {build_stamp.stamp()} (built {build_stamp.built()})")

# The Modrinth mark is a repo asset used by the in-game browser. The launcher is a
# standalone page and the single-file build has no folder for it, so inline it once.
logo = Path(__file__).resolve().parent.parent / "PackIcons" / "modrinth.png"
if not logo.is_file():
    raise SystemExit(f"::error::VBV pre-game launcher needs the Modrinth icon: {logo}")
if "__VBV_MODRINTH_LOGO__" not in launcher:
    raise SystemExit("::error::VBV pre-game launcher: Modrinth logo placeholder is missing")
logo_uri = "data:image/png;base64," + base64.b64encode(logo.read_bytes()).decode("ascii")
launcher = launcher.replace("__VBV_MODRINTH_LOGO__", logo_uri)

# Keep the loading screen out of the first paint. It is the white/dark boot page with the
# boot status and progress bar; the launcher must be the first thing the player sees. The
# gate is removed by beginLoad only when the game is actually starting.
GATE = '<style id="vbv_pregame_gate">#loading_screen{display:none !important;}</style>'

# The Wasm-GC shell has no beginLoad. Its boot runs in a module script, so the page
# waits on a promise that only Play resolves. `?autostart` keeps the headless probes
# working: they remove the launcher and boot straight away.
WASM_GC_HOOK = f"""<!-- {MARKER}: the game waits for Play before it downloads an asset or compiles the Wasm. -->
<script>
  (function () {{
    var resolveBoot = null;
    window.__vbvPregameWait = new Promise(function (resolve) {{ resolveBoot = resolve; }});
    window.__vbvPregameStarted = false;
    window.__vbvShowBootPage = function () {{
      var gate = document.getElementById("vbv_pregame_gate");
      if (gate && gate.parentNode) {{ gate.parentNode.removeChild(gate); }}
      var splash = document.getElementById("loading_screen");
      if (splash) {{ splash.style.display = "flex"; }}
      // The boot page gets a way back to the launcher; it removes itself once the game loads.
      if (typeof window.__vbvBootEscape === "function") {{ window.__vbvBootEscape(true); }}
    }};
    window.__vbvBeginLoad = function () {{
      if (window.__vbvPregameStarted) {{ return; }}
      window.__vbvPregameStarted = true;
      window.__vbvShowBootPage();
      var launcher = document.getElementById("launch_countdown_screen");
      if (launcher && launcher.parentNode) {{ launcher.parentNode.removeChild(launcher); }}
      if (typeof window.__vbvShowRecovered === "function") {{ window.__vbvShowRecovered(); }}
      resolveBoot();
    }};
  }})();
</script>
"""


def _add_gate(html, rel):
    if html.count("</head>") != 1:
        raise SystemExit(f"::error::VBV pre-game launcher: closing </head> was not found once in {rel}")
    head_end = html.find("</head>")
    return html[:head_end] + "\t\t" + GATE + "\n\t" + html[head_end:]


def _verify_common(html, rel):
    required = [
        ('id="launch_countdown_screen"', 1),
        ('id="vbv-play"', 1),
        ('id="vbv_pregame_gate"', 1),
        ('main([]);', 1),
        # The logo must be the inlined image. The Wasm-GC shell has its own Mojang
        # data URI, so count the launcher's own img tag rather than any data URI.
        ('<img class="vbv-modrinth-logo" src="data:image/png;base64,', 1),
    ]
    for token, expected in required:
        count = html.count(token)
        if count != expected:
            raise SystemExit(
                f"::error::VBV pre-game launcher verification in {rel}: {token!r} found {count} time(s); expected {expected}"
            )
    for placeholder in ("__VBV_MODRINTH_LOGO__", "__VBV_BUILD__", "__VBV_BUILD_DATE__", "__VBV_BUNDLED_PACK_ENTRIES__"):
        if placeholder in html:
            raise SystemExit(f"::error::VBV pre-game launcher: the {placeholder} placeholder remains in {rel}")
    if build_stamp.stamp() not in html:
        raise SystemExit(f"::error::VBV pre-game launcher: the build stamp is missing from {rel}")
    # Defined once by the launcher script and called from the page's own boot code.
    if html.count("window.__vbvBootEscape") < 2:
        raise SystemExit(f"::error::VBV pre-game launcher: the boot page has no way back in {rel}")


def patch_js_page(html):
    if "VBV_BOOT_SPLASH" not in html:
        raise SystemExit("::error::VBV pre-game launcher needs patch_boot_splash.py to run first")
    html = _add_gate(html, REL_JS)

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
        + "\t\t\t\t\twindow.__vbvPregameStarted = true;\n"
        + "\t\t\t\t\tvar gate = document.getElementById(\"vbv_pregame_gate\");\n"
        + "\t\t\t\t\tif(gate && gate.parentNode) { gate.parentNode.removeChild(gate); }\n"
        + "\t\t\t\t\tvar reveal = document.getElementById(\"loading_screen\");\n"
        + "\t\t\t\t\tif(reveal) { reveal.style.display = \"flex\"; }\n"
        + "\t\t\t\t\tif (window.__vbvBootEscape) { window.__vbvBootEscape(true); }\n",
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

    _verify_common(html, REL_JS)
    if html.count("window.__vbvBeginLoad = beginLoad") != 1:
        raise SystemExit("::error::VBV pre-game launcher verification: beginLoad export is missing")
    if "window.__vbvPregameStarted = true;" not in html:
        raise SystemExit("::error::VBV pre-game launcher verification: the Play flag is missing")
    for forbidden in ("launchInterval", "launchCounter", "launchSkipCountdown", "skipCountdown", "setInterval(launchTick"):
        if forbidden in html:
            raise SystemExit(f"::error::VBV pre-game launcher verification: old countdown token remains: {forbidden}")
    if 'window.location.search.indexOf("autostart") >= 0' not in html:
        raise SystemExit("::error::VBV pre-game launcher removed the headless autostart path")
    return html


def patch_wasm_gc_page(html):
    if "VBV_BOOT_SPLASH" not in html:
        raise SystemExit("::error::VBV pre-game launcher needs patch_boot_splash.py to run first")
    html = _add_gate(html, REL_WASM_GC)

    # Put the launcher and its boot hook before the loading screen, so the launcher is
    # the first paint and the splash stays behind the gate until Play.
    splash_at = html.find('<div id="loading_screen"')
    if splash_at < 0:
        raise SystemExit("::error::VBV pre-game launcher could not find the loading screen")
    html = html[:splash_at] + WASM_GC_HOOK + launcher + "\n\t\t" + html[splash_at:]

    # The boot is an async module script. Wait for Play just after its opening try,
    # before it compiles or downloads anything. ?autostart keeps the headless boot
    # working. Keep `(async () => {\n\t\t\ttry {` byte-identical: the standalone
    # packager inserts window.__eagPrepareInlineAssets() at exactly that anchor.
    boot_open = "\t\t(async () => {\n\t\t\ttry {\n"
    if html.count(boot_open) != 1:
        raise SystemExit("::error::VBV pre-game launcher: Wasm-GC boot opening matched %d time(s); expected 1"
                         % html.count(boot_open))
    # The shell's previous-session crash bar is fixed over the bottom of the page and
    # has the same z-index as the launcher. Wait for Play before it is shown, otherwise
    # a crash from the last build covers the launcher the player is trying to use.
    recovered_open = (
        "\t\t\t\tif (document.readyState === \"loading\") {\n"
        "\t\t\t\t\tdocument.addEventListener(\"DOMContentLoaded\", showRecovered, { once: true });\n"
        "\t\t\t\t} else {\n"
        "\t\t\t\t\tshowRecovered();\n"
        "\t\t\t\t}\n"
    )
    if html.count(recovered_open) != 1:
        raise SystemExit("::error::VBV pre-game launcher: crash-report block matched %d time(s); expected 1"
                         % html.count(recovered_open))
    html = html.replace(
        recovered_open,
        "\t\t\t\twindow.__vbvShowRecovered = showRecovered;\n"
        "\t\t\t\tfunction vbvRecoveredWhenReady() {\n"
        "\t\t\t\t\tif (window.__vbvPregameStarted !== true && document.getElementById(\"launch_countdown_screen\")) { return; }\n"
        "\t\t\t\t\tshowRecovered();\n"
        "\t\t\t\t}\n"
        "\t\t\t\tif (document.readyState === \"loading\") {\n"
        "\t\t\t\t\tdocument.addEventListener(\"DOMContentLoaded\", vbvRecoveredWhenReady, { once: true });\n"
        "\t\t\t\t} else {\n"
        "\t\t\t\t\tvbvRecoveredWhenReady();\n"
        "\t\t\t\t}\n",
        1,
    )

    html = html.replace(
        boot_open,
        boot_open
        + "\t\t\t\t// " + MARKER + ": no asset download or Wasm compile until Play.\n"
        + "\t\t\t\tif (window.location.search.indexOf(\"autostart\") < 0 && window.__vbvPregameStarted !== true) {\n"
        + "\t\t\t\t\tawait window.__vbvPregameWait;\n"
        + "\t\t\t\t} else if (window.__vbvPregameStarted !== true) {\n"
        + "\t\t\t\t\t// Headless autostart: no launcher script ran, so reveal the boot page here.\n"
        + "\t\t\t\t\twindow.__vbvPregameStarted = true;\n"
        + "\t\t\t\t\twindow.__vbvShowBootPage();\n"
        + "\t\t\t\t}\n",
        1,
    )

    _verify_common(html, REL_WASM_GC)
    for token in ("window.__vbvBeginLoad", "await window.__vbvPregameWait;", "window.__vbvPregameStarted = false;",
                  "window.__vbvShowBootPage();", "window.__vbvShowRecovered = showRecovered;"):
        if token not in html:
            raise SystemExit(f"::error::VBV pre-game launcher verification in {REL_WASM_GC}: missing {token!r}")
    for forbidden in ("launchInterval", "launchCounter", "launchSkipCountdown", "skipCountdown"):
        if forbidden in html:
            raise SystemExit(
                f"::error::VBV pre-game launcher verification: old countdown token remains in {REL_WASM_GC}: {forbidden}"
            )
    if 'window.location.search.indexOf("autostart") < 0' not in html:
        raise SystemExit("::error::VBV pre-game launcher removed the headless autostart path")
    return html


for rel, patch_page in ((REL_JS, patch_js_page), (REL_WASM_GC, patch_wasm_gc_page)):
    path = ROOT / rel
    html = path.read_text(encoding="utf-8")
    if MARKER in html:
        print(f"[VBV pre-game] {rel} already has the launcher")
        continue
    path.write_text(patch_page(html), encoding="utf-8")
    print(f"[VBV pre-game] launcher installed in {rel}; the game waits for Play")

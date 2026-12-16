#!/usr/bin/env python3
"""Give the pre-game pages the monochrome Mojang Studios boot screen look.

Two web pages exist in the U2 workspace and only one of them ships:

* ``target_teavm/src/web/index.html`` is the JavaScript client page. It has a
  launch countdown and a five-second wait before the game starts.
* ``target_teavm_wasm_gc/src/web/index.html`` is the Wasm-GC shell. The build
  ships this one: ``wasm-toolchain/deploy_wasm_web.sh`` copies it to
  ``target_teavm_wasm_gc/build/web`` and ``build-single-html.js`` reads that
  copy for both the single file and the split website.

The Wasm-GC shell used to start at once on a plain white page, so the launcher
never appeared and the boot text was the first thing the player saw. Both pages
get the same black boot page as the in-game loader: a pure black backdrop, the
white Mojang Studios wordmark in the centre, a white percentage readout above
the bar and a white outlined progress bar near the bottom. The launcher patch
installs the pre-game launcher on both pages. Nothing about the loading order
changes here; only the markup and the style of the pre-game pages. The bar and
the percentage count through the values in between the reported boot stages,
so the readout shows 1, 12, 54, ... instead of only large steps.

The wordmark is the composed logo artwork from
``resources/assets/vbvclient/textures/gui/mojang_studios.png`` (the same white
logo the in-game boot screen draws from the vanilla logo atlas), inlined as a
data URI so the single-file page needs no extra request.
"""
from pathlib import Path
import base64
import re
import sys

MARKER = "VBV_BOOT_SPLASH"
REL_JS = "target_teavm/src/web/index.html"
REL_WASM_GC = "target_teavm_wasm_gc/src/web/index.html"
BOOT_FN_COMMENT_JS = "// Java updates the early boot status and progress bar."
BOOT_FN_COMMENT_WASM_GC = "// Java updates the early boot UI and harness log."
LOGO_PLACEHOLDER = "__VBV_BOOT_LOGO__"
LOGO_PATH = (
    Path(__file__).resolve().parent
    / "resources"
    / "assets"
    / "vbvclient"
    / "textures"
    / "gui"
    / "mojang_studios.png"
)

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

ROOT = Path(sys.argv[1]).resolve()
for rel in (REL_JS, REL_WASM_GC):
    if not (ROOT / rel).is_file():
        raise SystemExit(f"::error::{rel} is missing")
if not LOGO_PATH.is_file():
    raise SystemExit(f"::error::VBV boot splash needs the Mojang Studios logo asset: {LOGO_PATH}")

LOGO_URI = "data:image/png;base64," + base64.b64encode(LOGO_PATH.read_bytes()).decode("ascii")

LOADING = """\t\t<!-- VBV_BOOT_SPLASH: the pre-game pages show the monochrome Mojang Studios boot screen, like the in-game loader. -->
\t\t<style>
\t\t\t#loading_screen.minecraft-stage { background: #000000 !important; }
\t\t\t#loading_screen .vbv_boot_logo { display: block; width: 100%; height: auto; pointer-events: none; }
\t\t\t#vbv_pct { position: absolute; left: 50%; top: 83%; transform: translate(-50%, calc(-100% - clamp(20px, 3.4vh, 34px))); color: #ffffff; font-size: clamp(12px, 2.1vh, 20px); line-height: 1; letter-spacing: 0.06em; white-space: nowrap; pointer-events: none; }
\t\t</style>
\t\t<div id="loading_screen" style="margin:0;position:fixed;inset:0;z-index:2147483646;background:#000000;display:flex;align-items:center;justify-content:center;overflow:hidden;user-select:none;-webkit-user-select:none;font-family:'Trebuchet MS','Segoe UI',sans-serif;">
\t\t\t<div id="vbv_boot_head" style="position:absolute;left:50%;top:50%;transform:translate(-50%,-50%);width:min(55vw,98vh);pointer-events:none;">
\t\t\t\t<img class="vbv_boot_logo" alt="Mojang Studios" src="__VBV_BOOT_LOGO__">
\t\t\t</div>
\t\t\t<div id="boot_progress" style="position:absolute;left:50%;top:83%;transform:translate(-50%,-50%);width:min(55vw,98vh);height:clamp(12px,2.2vh,20px);box-sizing:border-box;border:2px solid #ffffff;padding:2px;background:#000000;pointer-events:none;">
\t\t\t\t<div id="boot_progress_bar" style="width:0%;height:100%;background:#ffffff;transition:width 120ms linear;"></div>
\t\t\t</div>
\t\t\t<div id="boot_status" style="position:absolute;left:0;top:0;width:1px;height:1px;margin:-1px;padding:0;border:0;overflow:hidden;clip:rect(0 0 0 0);white-space:nowrap;">Starting up&#8230;</div>
\t\t\t<div id="vbv_pct">0%</div>
\t\t</div>
"""

COUNTDOWN = """\t\t<!-- VBV_BOOT_SPLASH: the launch countdown matches the black-and-white boot screen instead of a white page. -->
\t\t<div id="launch_countdown_screen" style="margin:0;position:fixed;inset:0;z-index:2147483647;background:#000000;width:100%;height:100%;overflow:hidden;display:flex;align-items:center;justify-content:center;user-select:none;-webkit-user-select:none;font-family:'Trebuchet MS','Segoe UI',sans-serif;">
\t\t\t<img alt="Mojang Studios" src="__VBV_BOOT_LOGO__" style="position:absolute;left:50%;top:50%;transform:translate(-50%,-50%);width:min(55vw,98vh);height:auto;pointer-events:none;">
\t\t\t<div style="position:absolute;left:50%;top:83%;transform:translate(-50%,-50%);width:min(55vw,98vh);">
\t\t\t\t<div style="box-sizing:border-box;height:clamp(12px,2.2vh,20px);border:2px solid #ffffff;padding:2px;background:#000000;">
\t\t\t\t\t<div id="launchCountdownProgress" style="width:0%;height:100%;background:#ffffff;"></div>
\t\t\t\t</div>
\t\t\t\t<div style="margin-top:18px;text-align:center;">
\t\t\t\t\t<button id="skipCountdown" autofocus style="font:inherit;font-size:clamp(11px,1.6vmin,14px);letter-spacing:0.12em;padding:6px 20px;cursor:pointer;color:#ffffff;background:#000000;border:2px solid #ffffff;">SKIP</button>
\t\t\t\t</div>
\t\t\t\t<span id="launchCountdownNumber" style="display:none;">2</span>
\t\t\t</div>
\t\t</div>
"""

LOADING = LOADING.replace(LOGO_PLACEHOLDER, LOGO_URI)
COUNTDOWN = COUNTDOWN.replace(LOGO_PLACEHOLDER, LOGO_URI)

NEW_FN = (
    "\t\t\t\t// VBV_BOOT_SPLASH: Java updates the hidden boot status, the white bar and the percentage above it.\n"
    "\t\t\t\twindow.__eaglerBoot = function(pct, text) {\n"
    "\t\t\t\t\ttry {\n"
    "\t\t\t\t\t\tvar st = document.getElementById(\"boot_status\");\n"
    "\t\t\t\t\t\tif(st && text) { st.textContent = text; }\n"
    "\t\t\t\t\t\tvar shown = typeof pct === \"number\" ? Math.max(0, Math.min(100, pct)) : null;\n"
    "\t\t\t\t\t\tvar load = document.getElementById(\"loading_screen\");\n"
    "\t\t\t\t\t\tif(load && typeof pct === \"number\" && pct >= 80) { load.classList.add(\"minecraft-stage\"); }\n"
    "\t\t\t\t\t\tif(shown === null) { return; }\n"
    "\t\t\t\t\t\tvar anim = window.__vbvBootAnim;\n"
    "\t\t\t\t\t\tif(!anim) { anim = window.__vbvBootAnim = { shown: 0, target: 0, raf: 0, last: 0 }; }\n"
    "\t\t\t\t\t\t// Count through the numbers between the reported stages, so the readout shows\n"
    "\t\t\t\t\t\t// 1, 12, 54 ... instead of only jumping from one coarse stage to the next.\n"
    "\t\t\t\t\t\tanim.target = Math.max(anim.target, anim.shown, shown);\n"
    "\t\t\t\t\t\tif(anim.raf || anim.shown >= anim.target) { return; }\n"
    "\t\t\t\t\t\tvar request = window.requestAnimationFrame ? function(fn) { return window.requestAnimationFrame(fn); } : function(fn) { return setTimeout(function() { fn(Date.now()); }, 16); };\n"
    "\t\t\t\t\t\tvar tick = function(ts) {\n"
    "\t\t\t\t\t\t\ttry {\n"
    "\t\t\t\t\t\t\t\tvar dt = anim.last ? Math.min(100, Math.max(1, ts - anim.last)) : 16;\n"
    "\t\t\t\t\t\t\t\tanim.last = ts;\n"
    "\t\t\t\t\t\t\t\t// About 60% per second, so each integer shows up as the bar moves.\n"
    "\t\t\t\t\t\t\t\tanim.shown = Math.min(anim.target, anim.shown + Math.max(0.3, dt * 0.06));\n"
    "\t\t\t\t\t\t\t\tvar bar = document.getElementById(\"boot_progress_bar\");\n"
    "\t\t\t\t\t\t\t\tif(bar) { bar.style.width = anim.shown + \"%\"; }\n"
    "\t\t\t\t\t\t\t\tvar pe = document.getElementById(\"vbv_pct\");\n"
    "\t\t\t\t\t\t\t\tif(pe) { pe.textContent = Math.round(anim.shown) + \"%\"; }\n"
    "\t\t\t\t\t\t\t\tanim.raf = anim.shown < anim.target ? request(tick) : 0;\n"
    "\t\t\t\t\t\t\t\tif(!anim.raf) { anim.last = 0; }\n"
    "\t\t\t\t\t\t\t} catch(e) { anim.raf = 0; anim.last = 0; }\n"
    "\t\t\t\t\t\t};\n"
    "\t\t\t\t\t\tanim.raf = request(tick);\n"
    "\t\t\t\t\t} catch(e) {}\n"
    "\t\t\t\t};\n"
)

# The Wasm-GC shell logs every stage into the crash journal, and the boot smoke test and
# the runtime console read that journal. Keep the logging when the function is replaced.
NEW_FN_WASM_GC = NEW_FN.replace(
    "\t\t\t\twindow.__eaglerBoot = function(pct, text) {\n",
    "\t\t\t\twindow.__eaglerBoot = function(pct, text) {\n"
    "\t\t\t\t\ttry { window.__log.push(\"BOOTSTAGE:\" + pct + \":\" + text); } catch(e) {}\n"
    "\t\t\t\t\ttry { window.__eaglerCrashJournal.stage(\"boot-\" + pct + \"-\" + (text || \"\")); } catch(e) {}\n",
    1,
)


def _replace_pre_game_blocks(text, rel, countdown):
    start = text.find('<div id="loading_screen"')
    game_frame_at = text.find('<div id="game_frame"')
    if start < 0 or game_frame_at < 0 or start > game_frame_at:
        raise SystemExit(
            f"::error::VBV boot splash: could not find the loading / game_frame blocks in {rel}"
        )
    if countdown:
        countdown_at = text.find('<div id="launch_countdown_screen"')
        if countdown_at < 0 or countdown_at > game_frame_at:
            raise SystemExit(
                f"::error::VBV boot splash: could not find the countdown block in {rel}"
            )
    return text[:start] + LOADING + (COUNTDOWN if countdown else "") + text[game_frame_at:]


def _replace_boot_function(text, rel, comment, replacement):
    boot_fn = re.compile(
        r"[ \t]*" + re.escape(comment) + r"\r?\n"
        r"[ \t]*window\.__eaglerBoot = function\s*\(pct, text\) \{.*?\n[ \t]*\};\r?\n",
        re.S,
    )
    matches = boot_fn.findall(text)
    if len(matches) != 1:
        raise SystemExit(
            f"::error::VBV boot splash: __eaglerBoot block in {rel} matched {len(matches)} time(s); expected 1"
        )
    return boot_fn.sub(lambda _m: replacement, text, count=1)


def _patch_sound_gate(text, rel):
    gate = re.compile(
        r"([ \t]*var img = document\.getElementById\(\"boot_image\"\);\r?\n"
        r"[ \t]*if\(img\) \{ img\.style\.display = \"none\"; \}\r?\n)",
        re.S,
    )
    if len(gate.findall(text)) != 1:
        raise SystemExit(
            f"::error::VBV boot splash: sound-gate block in {rel} matched {len(gate.findall(text))} time(s); expected 1"
        )
    return gate.sub(
        lambda m: m.group(1)
        + "\t\t\t\t\t\t\tvar head = document.getElementById(\"vbv_boot_head\");\n"
        + "\t\t\t\t\t\t\tif(head) { head.style.display = \"none\"; }\n"
        + "\t\t\t\t\t\t\tvar pctEl = document.getElementById(\"vbv_pct\");\n"
        + "\t\t\t\t\t\t\tif(pctEl) { pctEl.style.display = \"none\"; }\n",
        text,
        count=1,
    )


def _patch_countdown_timer(text, rel):
    countdown_edits = [
        (
            'if(++launchCounter > 100 || launchSkipCountdown) {',
            'if(++launchCounter > 20 || launchSkipCountdown) { // VBV_BOOT_SPLASH: 1 s, not 5 s',
            "countdown tick limit",
        ),
        (
            'numEl.innerText = "" + Math.floor(6.0 - launchCounter * 0.06);',
            'numEl.innerText = "" + Math.max(1, 2 - Math.floor(launchCounter / 10)); // VBV_BOOT_SPLASH',
            "countdown number",
        ),
        (
            'barEl.style.width = "" + launchCounter + "%";',
            'barEl.style.width = "" + Math.min(100, launchCounter * 5) + "%"; // VBV_BOOT_SPLASH',
            "countdown bar",
        ),
    ]
    for old, new, label in countdown_edits:
        count = text.count(old)
        if count != 1:
            raise SystemExit(
                f"::error::VBV boot splash: {label} anchor in {rel} matched {count} time(s); expected 1"
            )
        text = text.replace(old, new, 1)
    return text


def patch_js_page(text):
    """The JavaScript target still has its own countdown page."""
    text = _replace_pre_game_blocks(text, REL_JS, countdown=True)
    text = _replace_boot_function(text, REL_JS, BOOT_FN_COMMENT_JS, NEW_FN)
    text = _patch_sound_gate(text, REL_JS)
    text = _patch_countdown_timer(text, REL_JS)
    for token in (MARKER, "vbv_boot_head", "vbv_pct", "boot_progress_bar", "boot_status",
                  "id=\"loading_screen\"", "launchCountdownProgress", "launchCounter > 20",
                  "anim.target = Math.max(anim.target, anim.shown, shown)"):
        if token not in text:
            raise SystemExit(f"::error::VBV boot splash verification failed in {REL_JS}, missing: {token}")
    if LOGO_PLACEHOLDER in text:
        raise SystemExit(f"::error::VBV boot splash: logo placeholder remains in {REL_JS}")
    return text


def patch_wasm_gc_page(text):
    """The shipped Wasm-GC shell has no countdown; the launcher patch adds it."""
    text = _replace_pre_game_blocks(text, REL_WASM_GC, countdown=False)
    text = _replace_boot_function(text, REL_WASM_GC, BOOT_FN_COMMENT_WASM_GC, NEW_FN_WASM_GC)
    for token in (MARKER, "vbv_boot_head", "vbv_pct", "boot_progress_bar", "boot_status",
                  "id=\"loading_screen\"", "BOOTSTAGE:",
                  "anim.target = Math.max(anim.target, anim.shown, shown)"):
        if token not in text:
            raise SystemExit(f"::error::VBV boot splash verification failed in {REL_WASM_GC}, missing: {token}")
    if 'id="launch_countdown_screen"' in text:
        raise SystemExit(f"::error::VBV boot splash: {REL_WASM_GC} unexpectedly has a countdown block")
    if LOGO_PLACEHOLDER in text:
        raise SystemExit(f"::error::VBV boot splash: logo placeholder remains in {REL_WASM_GC}")
    return text


for rel, patch_page in ((REL_JS, patch_js_page), (REL_WASM_GC, patch_wasm_gc_page)):
    path = ROOT / rel
    text = path.read_text(encoding="utf-8")
    if MARKER in text:
        print(f"[VBV boot] {rel} already has the monochrome boot pages")
        continue
    path.write_text(patch_page(text), encoding="utf-8")
    print(f"[VBV boot] monochrome Mojang boot page installed in {rel}")

#!/usr/bin/env python3
"""Give the pre-game pages the VBV boot screen look.

Two web pages exist in the U2 workspace and only one of them ships:

* ``target_teavm/src/web/index.html`` is the JavaScript client page. It has a
  launch countdown and a five-second wait before the game starts.
* ``target_teavm_wasm_gc/src/web/index.html`` is the Wasm-GC shell. The build
  ships this one: ``wasm-toolchain/deploy_wasm_web.sh`` copies it to
  ``target_teavm_wasm_gc/build/web`` and ``build-single-html.js`` reads that
  copy for both the single file and the split website.

The Wasm-GC shell used to start at once on a plain white page, so the launcher
never appeared and the boot text was the first thing the player saw. Both pages
now get the same dark VBV boot screen, and the launcher patch installs the
pre-game launcher on both. Nothing about the loading order changes here; only
the markup and the style of the pre-game pages.
"""
from pathlib import Path
import os
import re
import sys

MARKER = "VBV_BOOT_SPLASH"
REL_JS = "target_teavm/src/web/index.html"
REL_WASM_GC = "target_teavm_wasm_gc/src/web/index.html"
BOOT_FN_COMMENT_JS = "// Java updates the early boot status and progress bar."
BOOT_FN_COMMENT_WASM_GC = "// Java updates the early boot UI and harness log."

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

ROOT = Path(sys.argv[1]).resolve()
for rel in (REL_JS, REL_WASM_GC):
    if not (ROOT / rel).is_file():
        raise SystemExit(f"::error::{rel} is missing")

ACCENT = "#E8B44A"
ACCENT_DARK = "#B98A2E"
ACCENT_LIGHT = "#FFD98A"
BG = "#08070D"
DIM = "#8b8b96"
EDITION = "EAGLER 26.2 EDITION"
_build_version = os.environ.get("VBV_CLIENT_VERSION", "").strip()
if re.fullmatch(r"[0-9A-Za-z][0-9A-Za-z._+-]{0,31}", _build_version):
    EDITION += f" · v{_build_version}"

LOADING = f"""\t\t<!-- {MARKER}: the pre-game pages use the same dark VBV screen as the in-game loader. -->
\t\t<style>
\t\t\t@keyframes vbvSweep {{ from {{ left: -14%; }} to {{ left: 100%; }} }}
\t\t\t@media (prefers-reduced-motion: reduce) {{ .vbv_sweep {{ animation: none !important; }} }}
\t\t</style>
\t\t<div id="loading_screen" style="margin:0;position:fixed;inset:0;z-index:2147483646;background:{BG};display:flex;align-items:center;justify-content:center;overflow:hidden;user-select:none;-webkit-user-select:none;font-family:'Trebuchet MS','Segoe UI',sans-serif;">
\t\t\t<div style="position:absolute;left:0;right:0;bottom:0;height:55%;background:radial-gradient(ellipse at 50% 125%, rgba(232,180,74,0.20), rgba(232,180,74,0) 70%);pointer-events:none;"></div>
\t\t\t<div style="position:absolute;left:0;right:0;top:0;height:26%;background:linear-gradient(to bottom, rgba(0,0,0,0.55), rgba(0,0,0,0));pointer-events:none;"></div>
\t\t\t<div style="position:relative;width:min(78vmin,760px);text-align:center;padding:0 4vw;box-sizing:border-box;">
\t\t\t\t<div id="vbv_boot_head">
\t\t\t\t\t<div style="font-weight:800;letter-spacing:0.34em;font-size:clamp(42px,9vmin,92px);line-height:1;color:#ffffff;text-shadow:0 0 22px rgba(232,180,74,0.35);">VBV</div>
\t\t\t\t\t<div style="margin:12px auto 0;width:34%;height:1px;background:{ACCENT};opacity:0.9;"></div>
\t\t\t\t\t<div style="margin-top:9px;letter-spacing:0.42em;font-size:clamp(9px,1.5vmin,12px);color:{DIM};">{EDITION}</div>
\t\t\t\t</div>
\t\t\t\t<div style="margin-top:clamp(26px,7vmin,62px);display:flex;align-items:flex-end;justify-content:space-between;gap:14px;">
\t\t\t\t\t<div style="text-align:left;min-width:0;">
\t\t\t\t\t\t<div style="letter-spacing:0.18em;font-size:clamp(9px,1.5vmin,11px);color:{ACCENT};">NOW LOADING</div>
\t\t\t\t\t\t<div id="boot_status" style="margin-top:5px;font-size:clamp(11px,1.8vmin,14px);line-height:1.35;color:#e8e8ee;min-height:1.2em;word-break:break-word;">Starting up&#8230;</div>
\t\t\t\t\t</div>
\t\t\t\t\t<div id="vbv_pct" style="font-weight:700;font-size:clamp(24px,5vmin,42px);line-height:1;color:#ffffff;flex:none;">0%</div>
\t\t\t\t</div>
\t\t\t\t<div id="boot_progress" style="visibility:hidden;margin-top:14px;width:100%;height:10px;background:rgba(255,255,255,0.10);position:relative;overflow:hidden;">
\t\t\t\t\t<div id="boot_progress_bar" style="width:0%;height:100%;background:linear-gradient(90deg,{ACCENT_DARK},{ACCENT} 55%,{ACCENT_LIGHT});transition:width 120ms linear;"></div>
\t\t\t\t\t<div style="position:absolute;inset:0;background-image:repeating-linear-gradient(90deg, {BG} 0 6px, rgba(8,7,13,0) 6px 8px);pointer-events:none;"></div>
\t\t\t\t\t<div class="vbv_sweep" style="position:absolute;top:0;bottom:0;width:14%;background:linear-gradient(90deg,rgba(255,255,255,0),rgba(255,255,255,0.30),rgba(255,255,255,0));animation:vbvSweep 1.8s linear infinite;"></div>
\t\t\t\t</div>
\t\t\t\t<div style="margin-top:11px;display:flex;justify-content:space-between;font-size:clamp(9px,1.4vmin,11px);color:#6c6c78;letter-spacing:0.08em;">
\t\t\t\t\t<span>VBV CLIENT</span><span>EAGLERCRAFT 26.2</span>
\t\t\t\t</div>
\t\t\t</div>
\t\t</div>
"""

COUNTDOWN = f"""\t\t<!-- {MARKER}: the launch countdown matches the boot screen instead of a white page. -->
\t\t<div id="launch_countdown_screen" style="margin:0;position:fixed;inset:0;z-index:2147483647;background:{BG};width:100%;height:100%;overflow:hidden;display:flex;align-items:center;justify-content:center;user-select:none;-webkit-user-select:none;font-family:'Trebuchet MS','Segoe UI',sans-serif;">
\t\t\t<div style="position:absolute;left:0;right:0;bottom:0;height:55%;background:radial-gradient(ellipse at 50% 125%, rgba(232,180,74,0.18), rgba(232,180,74,0) 70%);pointer-events:none;"></div>
\t\t\t<div style="position:relative;width:min(78vmin,760px);padding:0 4vw;text-align:center;box-sizing:border-box;">
\t\t\t\t<div style="font-weight:800;letter-spacing:0.34em;font-size:clamp(40px,8vmin,84px);line-height:1;color:#ffffff;text-shadow:0 0 22px rgba(232,180,74,0.35);">VBV</div>
\t\t\t\t<div style="margin:12px auto 0;width:34%;height:1px;background:{ACCENT};opacity:0.9;"></div>
\t\t\t\t<div style="margin-top:10px;letter-spacing:0.42em;font-size:clamp(9px,1.5vmin,12px);color:{DIM};">EAGLERCRAFT 26.2</div>
\t\t\t\t<div style="margin-top:clamp(26px,7vmin,58px);letter-spacing:0.14em;font-size:clamp(10px,1.7vmin,13px);color:{ACCENT};">LAUNCHING IN <span id="launchCountdownNumber">2</span></div>
\t\t\t\t<div style="margin-top:12px;width:100%;height:10px;background:rgba(255,255,255,0.10);position:relative;overflow:hidden;">
\t\t\t\t\t<div id="launchCountdownProgress" style="background:linear-gradient(90deg,{ACCENT_DARK},{ACCENT} 55%,{ACCENT_LIGHT});width:0%;height:100%;"></div>
\t\t\t\t\t<div style="position:absolute;inset:0;background-image:repeating-linear-gradient(90deg, {BG} 0 6px, rgba(8,7,13,0) 6px 8px);pointer-events:none;"></div>
\t\t\t\t</div>
\t\t\t\t<div style="margin-top:22px;">
\t\t\t\t\t<button id="skipCountdown" autofocus style="font:inherit;font-size:clamp(12px,1.9vmin,15px);letter-spacing:0.12em;padding:10px 26px;cursor:pointer;color:#f4e7c8;background:rgba(232,180,74,0.10);border:1px solid rgba(232,180,74,0.55);border-radius:2px;">SKIP</button>
\t\t\t\t</div>
\t\t\t</div>
\t\t</div>
"""

NEW_FN = (
    "\t\t\t\t// VBV_BOOT_SPLASH: Java updates the boot status, the bar and the percent readout.\n"
    "\t\t\t\twindow.__eaglerBoot = function(pct, text) {\n"
    "\t\t\t\t\ttry {\n"
    "\t\t\t\t\t\tvar shown = typeof pct === \"number\" ? Math.max(0, Math.min(100, pct)) : null;\n"
    "\t\t\t\t\t\tvar st = document.getElementById(\"boot_status\");\n"
    "\t\t\t\t\t\tif(st && text) { st.textContent = text; }\n"
    "\t\t\t\t\t\tvar bar = document.getElementById(\"boot_progress_bar\");\n"
    "\t\t\t\t\t\tif(bar && shown !== null) { bar.style.width = shown + \"%\"; }\n"
    "\t\t\t\t\t\tvar wrap = document.getElementById(\"boot_progress\");\n"
    "\t\t\t\t\t\tif(wrap) { wrap.style.visibility = \"visible\"; }\n"
    "\t\t\t\t\t\tvar pctEl = document.getElementById(\"vbv_pct\");\n"
    "\t\t\t\t\t\tif(pctEl && shown !== null) { pctEl.textContent = Math.round(shown) + \"%\"; }\n"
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
        + "\t\t\t\t\t\t\t\t\tvar head = document.getElementById(\"vbv_boot_head\");\n"
        + "\t\t\t\t\t\t\t\t\tif(head) { head.style.display = \"none\"; }\n"
        + "\t\t\t\t\t\t\t\t\tvar pctEl = document.getElementById(\"vbv_pct\");\n"
        + "\t\t\t\t\t\t\t\t\tif(pctEl) { pctEl.style.display = \"none\"; }\n",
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
    for token in (MARKER, "vbv_boot_head", "vbv_pct", "launchCountdownProgress", "launchCounter > 20"):
        if token not in text:
            raise SystemExit(f"::error::VBV boot splash verification failed in {REL_JS}, missing: {token}")
    return text


def patch_wasm_gc_page(text):
    """The shipped Wasm-GC shell has no countdown; the launcher patch adds it."""
    text = _replace_pre_game_blocks(text, REL_WASM_GC, countdown=False)
    text = _replace_boot_function(text, REL_WASM_GC, BOOT_FN_COMMENT_WASM_GC, NEW_FN_WASM_GC)
    for token in (MARKER, "vbv_boot_head", "vbv_pct", "boot_progress_bar", "BOOTSTAGE:"):
        if token not in text:
            raise SystemExit(f"::error::VBV boot splash verification failed in {REL_WASM_GC}, missing: {token}")
    if 'id="launch_countdown_screen"' in text:
        raise SystemExit(f"::error::VBV boot splash: {REL_WASM_GC} unexpectedly has a countdown block")
    return text


for rel, patch_page in ((REL_JS, patch_js_page), (REL_WASM_GC, patch_wasm_gc_page)):
    path = ROOT / rel
    text = path.read_text(encoding="utf-8")
    if MARKER in text:
        print(f"[VBV boot] {rel} already has the VBV boot pages")
        continue
    path.write_text(patch_page(text), encoding="utf-8")
    print(f"[VBV boot] dark boot page installed in {rel}")

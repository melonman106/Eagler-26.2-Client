#!/usr/bin/env python3
"""Play the bundled intro animation over the boot and loading screens.

The intro is a normal H.264 MP4 in VBV/intro. It is embedded as a data URI in the
finished HTML so the single-file client keeps working offline. The overlay is a
native modal <dialog>: it is in the browser's top layer, so it covers the launch
countdown, the loading screen and the runtime console without a z-index contract,
and the page behind it is inert (the console cannot take focus). It starts muted
because browsers only autoplay muted video; SOUND ON turns the audio on. Its skip
button, Escape, the end of the clip, a decode/autoplay failure or reduced motion
all remove it. If it cannot start, it removes itself instead of leaving a black
screen over the loader.

The shipped file was rebuilt from the 3840x2160 60 fps source with:
  ffmpeg -i IntroAnimation.mp4 -vf "fps=30,scale=1280:720:flags=lanczos" \
    -c:v libx264 -preset fast -crf 26 -pix_fmt yuv420p \
    -c:a aac -b:a 96k -movflags +faststart VBV/intro/IntroAnimation.mp4
The 720p copy keeps the credits text readable and the added download near 11 MB
instead of 87 MB for the 4K original.
"""
from pathlib import Path
import base64
import sys

MARKER = "VBV_INTRO_OVERLAY"
SOURCE = Path(__file__).resolve().parent.parent / "intro" / "IntroAnimation.mp4"
MAX_BYTES = 20 * 1024 * 1024

if len(sys.argv) != 2:
    raise SystemExit("usage: inject_intro_overlay.py <index.html>")

path = Path(sys.argv[1]).resolve()
if not path.is_file():
    raise SystemExit(f"::error::intro overlay: {path} is missing")

data = SOURCE.read_bytes()
if not data:
    raise SystemExit(f"::error::intro overlay: {SOURCE} is empty")
if len(data) > MAX_BYTES:
    raise SystemExit(
        f"::error::intro overlay: {SOURCE.name} is {len(data):,} bytes; keep it under {MAX_BYTES:,}"
    )

text = path.read_text(encoding="utf-8")
if MARKER in text:
    print("[VBV intro] overlay already installed")
    raise SystemExit(0)

overlay = """\t\t<!-- __MARKER__: plays IntroAnimation.mp4 over the boot page and the loading screen. -->
\t\t<style id="vbv-intro-style">
\t\t#vbv-intro{position:fixed;inset:0;width:100vw;height:100vh;max-width:none;max-height:none;margin:0;padding:0;border:0;background:#000;color:#fff;overflow:hidden;display:block}
\t\t#vbv-intro:not([open]){display:none}
\t\t#vbv-intro::backdrop{background:#000}
\t\t#vbv-intro[data-closing="1"]{opacity:0;transition:opacity .45s ease}
\t\t#vbv-intro[data-closing="1"]::backdrop{opacity:0;transition:opacity .45s ease}
\t\t#vbv-intro video{width:100%;height:100%;object-fit:contain;background:#000;display:block}
\t\t.vbv-intro-btn{position:absolute;right:18px;z-index:2;font:600 12px/1 'Trebuchet MS','Segoe UI',sans-serif;letter-spacing:.14em;padding:10px 16px;color:#f4e7c8;background:rgba(8,7,13,.62);border:1px solid rgba(232,180,74,.55);border-radius:2px;cursor:pointer;backdrop-filter:blur(2px)}
\t\t.vbv-intro-btn:hover{background:rgba(232,180,74,.18)}
\t\t.vbv-intro-btn:focus-visible{background:rgba(232,180,74,.18);outline:2px solid #ffd98a;outline-offset:2px}
\t\t#vbv-intro-skip{bottom:18px}
\t\t#vbv-intro-sound{bottom:62px}
\t\t@media(max-width:520px){.vbv-intro-btn{right:10px;padding:9px 12px;font-size:11px}#vbv-intro-skip{bottom:10px}#vbv-intro-sound{bottom:54px}}
\t\t</style>
\t\t<dialog id="vbv-intro" aria-label="VBV intro animation">
\t\t\t<video id="vbv-intro-video" muted playsinline preload="auto" disablepictureinpicture>
\t\t\t\t<source src="data:video/mp4;base64,__SOURCE__" type="video/mp4">
\t\t\t</video>
\t\t\t<button id="vbv-intro-sound" class="vbv-intro-btn" type="button" aria-pressed="false">SOUND ON</button>
\t\t\t<button id="vbv-intro-skip" class="vbv-intro-btn" type="button">SKIP INTRO</button>
\t\t</dialog>
\t\t<script id="vbv-intro-script">
\t\t(function () {
\t\t\t"use strict";
\t\t\tvar root = document.getElementById("vbv-intro");
\t\t\tvar video = document.getElementById("vbv-intro-video");
\t\t\tif (!root || !video) return;
\t\t\tif (window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
\t\t\t\tif (root.parentNode) root.parentNode.removeChild(root);
\t\t\t\treturn;
\t\t\t}
\t\t\tvar sound = document.getElementById("vbv-intro-sound");
\t\t\tvar skip = document.getElementById("vbv-intro-skip");
\t\t\tvar closed = false;
\t\t\tvar watchdog = window.setTimeout(function () {
\t\t\t\tif (!closed && (video.paused || video.readyState < 2)) close(true);
\t\t\t}, 12000);
\t\t\tfunction close(immediate) {
\t\t\t\tif (closed) return;
\t\t\t\tclosed = true;
\t\t\t\twindow.clearTimeout(watchdog);
\t\t\t\ttry { video.pause(); } catch (e) {}
\t\t\t\tif (immediate) {
\t\t\t\t\ttry { if (root.open) root.close(); } catch (e) {}
\t\t\t\t\tif (root.parentNode) root.parentNode.removeChild(root);
\t\t\t\t\treturn;
\t\t\t\t}
\t\t\t\troot.setAttribute("data-closing", "1");
\t\t\t\twindow.setTimeout(function () {
\t\t\t\t\ttry { if (root.open) root.close(); } catch (e) {}
\t\t\t\t\tif (root.parentNode) root.parentNode.removeChild(root);
\t\t\t\t}, 500);
\t\t\t}
\t\t\tfunction updateSound() {
\t\t\t\tif (!sound) return;
\t\t\t\tsound.textContent = video.muted ? "SOUND ON" : "SOUND OFF";
\t\t\t\tsound.setAttribute("aria-pressed", video.muted ? "false" : "true");
\t\t\t}
\t\t\tfunction start() {
\t\t\t\tvar result;
\t\t\t\ttry { result = video.play(); } catch (e) { close(true); return; }
\t\t\t\tif (result && result.catch) result.catch(function () { close(true); });
\t\t\t}
\t\t\tif (skip) skip.addEventListener("click", function (event) {
\t\t\t\tevent.preventDefault();
\t\t\t\tevent.stopPropagation();
\t\t\t\tclose(false);
\t\t\t});
\t\t\tif (sound) sound.addEventListener("click", function (event) {
\t\t\t\tevent.preventDefault();
\t\t\t\tevent.stopPropagation();
\t\t\t\tvideo.muted = !video.muted;
\t\t\t\tif (!video.muted) {
\t\t\t\t\tvideo.volume = 0.8;
\t\t\t\t\tvar result;
\t\t\t\t\ttry { result = video.play(); } catch (e) { video.muted = true; }
\t\t\t\t\tif (result && result.catch) result.catch(function () { video.muted = true; updateSound(); });
\t\t\t\t}
\t\t\t\tupdateSound();
\t\t\t});
\t\t\troot.addEventListener("click", function (event) {
\t\t\t\tif (event.target === root || event.target === video) {
\t\t\t\t\tevent.preventDefault();
\t\t\t\t\tevent.stopPropagation();
\t\t\t\t\tclose(false);
\t\t\t\t}
\t\t\t});
\t\t\troot.addEventListener("cancel", function (event) {
\t\t\t\tevent.preventDefault();
\t\t\t\tclose(false);
\t\t\t});
\t\t\troot.addEventListener("keydown", function (event) {
\t\t\t\tif (event.key === "Escape") {
\t\t\t\t\tevent.preventDefault();
\t\t\t\t\tclose(false);
\t\t\t\t}
\t\t\t});
\t\t\tvar source = video.querySelector("source");
\t\t\tif (source) source.addEventListener("error", function () { close(true); });
\t\t\tvideo.addEventListener("ended", function () { close(false); });
\t\t\tvideo.addEventListener("error", function () { close(true); });
\t\t\tvideo.addEventListener("playing", function () {
\t\t\t\twindow.clearTimeout(watchdog);
\t\t\t\twatchdog = null;
\t\t\t});
\t\t\tif (typeof root.showModal === "function") {
\t\t\t\ttry { root.showModal(); } catch (e) { root.setAttribute("open", ""); }
\t\t\t} else {
\t\t\t\troot.setAttribute("open", "");
\t\t\t}
\t\t\tstart();
\t\t})();
\t\t</script>
"""

overlay = overlay.replace("__MARKER__", MARKER).replace(
    "__SOURCE__", base64.b64encode(data).decode("ascii")
)

# The dialog is fixed and sits in the top layer. Put it after the countdown and
# before the canvas so the browser parses it with the early boot page instead of
# after the large game scripts at the end of the document. The game_frame anchor
# is required: a silent fallback to </body> would move the intro after the scripts.
at = text.find('<div id="game_frame"')
if at < 0:
    raise SystemExit("::error::intro overlay: the game_frame anchor is missing")
text = text[:at] + overlay + text[at:]

if text.count('id="vbv-intro"') != 1:
    raise SystemExit("::error::intro overlay: the overlay was not installed exactly once")
if "data:video/mp4;base64," not in text:
    raise SystemExit("::error::intro overlay: the video data URI is missing")
if text.find('id="vbv-intro"') > text.find('<div id="game_frame"'):
    raise SystemExit("::error::intro overlay: the overlay was not placed before game_frame")

path.write_text(text, encoding="utf-8")
print(
    "[VBV intro] overlay installed: %.1f MB video, %.1f MB HTML"
    % (len(data) / 1048576.0, path.stat().st_size / 1048576.0)
)

#!/usr/bin/env python3
"""Runs a shader pack bundle (ShaderPackBundle's JSON) through the stand-alone runner in headless Chromium (WebGL2): a small
synthetic world is drawn through the pack's own programs in the order the pass plan gives, and the final picture and every
colour buffer are saved as PNG files, with statistics and everything that went wrong.

    python3 shaderpack_scene.py bundle.json out_dir [--width 480] [--height 270] [--frames 2] [--time 6000] [--strips 1]
                                [--only world0/composite1,...] [--snap world0/composite1:0,...] [--no-float] [--no-entity] [--game]

Exit status: 0 when every program compiled, linked and drew without a GL error and the picture is not empty or broken;
1 when something is wrong (the list is printed); 2 when the browser could not be started.
This is a check that the chain RUNS and what it draws; whether the result looks like the pack in the game is for a person to judge.
"""
import argparse
import base64
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
# math.js, expr.js, runtime.js, game.js and hook.js are the game's own files (the patch's resources); scene.js and runner.js are the harness around them
RUNTIME_DIR = HERE.parent / "patch" / "resources" / "assets" / "vbvclient" / "shaderpack"
RUNNER_FILES = [RUNTIME_DIR / "math.js", RUNTIME_DIR / "expr.js", RUNTIME_DIR / "runtime.js", RUNTIME_DIR / "game.js", RUNTIME_DIR / "hook.js",
                HERE / "shaderpack_runner" / "scene.js", HERE / "shaderpack_runner" / "runner.js"]
CHROMIUM_ARGS = ["--use-gl=angle", "--use-angle=swiftshader", "--enable-unsafe-swiftshader", "--ignore-gpu-blocklist",
                 "--enable-webgl", "--disable-gpu-watchdog"]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("bundle")
    ap.add_argument("out")
    ap.add_argument("--width", type=int, default=480)
    ap.add_argument("--height", type=int, default=270)
    ap.add_argument("--frames", type=int, default=2)
    ap.add_argument("--time", type=int, default=6000, help="world time in ticks (6000 noon, 13000 dusk, 18000 midnight)")
    ap.add_argument("--strips", type=int, default=1, help="draw full-screen passes in this many scissored strips (for slow software GL)")
    ap.add_argument("--only", default="", help="comma list of pass id fragments to compile and run; others are skipped")
    ap.add_argument("--snap", default="", help="comma list of passid:buffer to save after that pass")
    ap.add_argument("--no-float", action="store_true", help="do not enable the float colour buffer extensions (tests the format fallbacks)")
    ap.add_argument("--no-entity", action="store_true")
    ap.add_argument("--no-shadow", action="store_true")
    ap.add_argument("--rain", type=float, default=0.0)
    ap.add_argument("--alpha-ref", type=float, default=0.5, help="alpha test reference for the terrain (cutout) layer when the pack has no alphaTest line")
    ap.add_argument("--water-alpha-ref", type=float, default=0.1, help="the same for the translucent layer and entities")
    ap.add_argument("--camera", default="", help="camera position x,y,z in the test world (the world is 40 x 32 x 40 blocks from 0,40,0)")
    ap.add_argument("--target", default="", help="the point the camera looks at, x,y,z")
    ap.add_argument("--probe", default="", help="x,y;x,y pixels (from the top left) whose values in every colour buffer are printed")
    ap.add_argument("--game", action="store_true",
                    help="hand the world over the way the game does (sections of chunk vertices, game.js, a stand-in main target with reversed "
                         "depth) and check the colour and depth that come out")
    ap.add_argument("--probe-distance", type=float, default=12.0, help="with --game: the distance (blocks) of the plane the depth check draws")
    ap.add_argument("--debug-view", default="", help="with --game: show colortexN or depth in the main target instead of the final picture")
    ap.add_argument("--expect-temporal", action="store_true",
                    help="with --game: the pack blends frames with the previous one (its programs read the previous-frame camera), so the check of what it is told about the previous frame must find that it matters")
    ap.add_argument("--quiet", action="store_true")
    args = ap.parse_args()

    bundle = json.loads(Path(args.bundle).read_text(encoding="utf-8"))
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    opts = {"width": args.width, "height": args.height, "frames": args.frames, "worldTime": args.time, "strips": args.strips,
            "noFloat": args.no_float, "noEntity": args.no_entity, "skipShadow": args.no_shadow, "rain": args.rain,
            "alphaRef": args.alpha_ref, "waterAlphaRef": args.water_alpha_ref,
            "game": args.game, "probeDistance": args.probe_distance, "debugView": args.debug_view, "expectTemporal": args.expect_temporal,
            "only": [x for x in args.only.split(",") if x] or None, "snap": [x for x in args.snap.split(",") if x]}

    if args.probe:
        opts["probes"] = [[int(v) for v in pt.split(",")] for pt in args.probe.split(";") if pt]
    if args.camera:
        opts["cameraPos"] = [float(x) for x in args.camera.split(",")]
    if args.target:
        opts["cameraTarget"] = [float(x) for x in args.target.split(",")]
    try:
        from playwright.sync_api import sync_playwright
    except ImportError:
        print("Playwright for Python is not installed (pip install playwright; playwright install chromium)", file=sys.stderr)
        return 2
    with sync_playwright() as p:
        try:
            browser = p.chromium.launch(args=CHROMIUM_ARGS)
        except Exception as e:  # noqa: BLE001
            print("cannot start Chromium: %s" % e, file=sys.stderr)
            return 2
        page = browser.new_page(viewport={"width": 64, "height": 64})
        page.set_default_timeout(0)
        logs = []
        page.on("console", lambda m: logs.append(m.text))
        page.on("pageerror", lambda e: logs.append("page error: %s" % e))
        page.goto("about:blank")
        for path in RUNNER_FILES:
            page.add_script_tag(content=path.read_text(encoding="utf-8"))
        try:
            report = page.evaluate("([b, o]) => vbvRun(b, o)", [bundle, opts])
        except Exception as e:  # noqa: BLE001
            print("the runner failed: %s" % e, file=sys.stderr)
            for l in logs[-20:]:
                print("  console: %s" % l, file=sys.stderr)
            browser.close()
            return 1
        browser.close()

    images = report.pop("images")
    for name, url in images.items():
        (out / (name.replace("/", "_").replace(" ", "_") + ".png")).write_bytes(base64.b64decode(url.split(",", 1)[1]))
    (out / "report.json").write_text(json.dumps(report, indent=1), encoding="utf-8")
    return summarize(report, bundle, out, args.quiet, logs)


def summarize(report, bundle, out, quiet, logs):
    bad = []
    caps = report["caps"]
    print("context: %s; draw buffers %d, texture units %d, float %s, half float %s, indexed blend %s" % (
        caps["renderer"], caps["maxDrawBuffers"], caps["maxTextureUnits"], caps["colorBufferFloat"], caps["colorBufferHalfFloat"], caps["indexedBlend"]))
    print("world: %s; frames (ms): %s; compile %d ms; total %d ms" % (report["world"], report["time"]["frames"], report["time"]["compile"], report["time"]["total"]))
    if not quiet:
        print("\nbuffers:")
        for b in report["buffers"]:
            sub = "" if b["used"] == b["planned"] else "  (plan said %s)" % b["planned"]
            print("  colortex%-2d asked %-15s got %-15s %dx%d%s" % (b["index"], b["requested"], b["used"], b["width"], b["height"], sub))
        print("\npasses:")
    for p in report["passes"]:
        flags = []
        if p.get("skipped"):
            flags.append("skipped: %s" % p["skipped"])
        if p.get("fbo") and p["fbo"] != "complete":
            flags.append("FBO " + p["fbo"])
            bad.append("%s: framebuffer %s" % (p["id"], p["fbo"]))
        if p.get("glErrors"):
            flags.append("GL " + ",".join(p["glErrors"]))
            bad.append("%s: GL errors %s" % (p["id"], ",".join(p["glErrors"])))
        if p.get("unknownUniforms"):
            flags.append("no value: " + ",".join(p["unknownUniforms"][:6]) + ("..." if len(p["unknownUniforms"]) > 6 else ""))
        if p.get("blanked"):
            flags.append("blank: " + "; ".join(p["blanked"][:4]))
        draw = "%d draws" % p["draws"] if p.get("draws") else "not drawn"
        if p.get("geometry") and not p.get("draws") and not p.get("skipped"):
            bad.append("%s is in the plan and has geometry (%s) but was never drawn" % (p["id"], p["geometry"]))
        if not quiet:
            print("  %-34s %-9s %-22s %-10s %s" % (p["id"], p["kind"], p.get("geometry") or "(no geometry in the scene)", draw, " | ".join(flags)))
    if report["glErrors"]:
        print("\nGL errors:")
        for e in report["glErrors"]:
            print("  " + e)
        bad.extend("GL error " + e for e in report["glErrors"])
    if report["notes"]:
        print("\nnotes:")
        for n in report["notes"]:
            print("  " + n)
    ids = report["time"].get("unknownIdentifiers") or []
    if ids:
        print("\nnames in custom uniform expressions the runner could not resolve (taken as 0): %s" % ", ".join(ids))
    print("\npictures (value ranges of RGB; alpha left out):")
    for name, s in report["stats"].items():
        mean = s["mean"][:3]
        flag = ""
        if s["nan"] or s["inf"]:
            flag = "  NaN %d, Inf %d" % (s["nan"], s["inf"])
            bad.append("%s has %d NaN and %d infinite values" % (name, s["nan"], s["inf"]))
        if not quiet or name == "final":
            print("  %-10s %-15s min %s max %s mean %s nonzero %.2f%s" % (name, s["format"], s["min"][:3], s["max"][:3], mean, s["nonZeroFraction"], flag))
    fin = report["stats"]["final"]
    if fin["nonZeroFraction"] < 0.05:
        bad.append("the final picture is (nearly) black")
    if fin["max"][0] - fin["min"][0] < 0.02 and fin["max"][1] - fin["min"][1] < 0.02:
        bad.append("the final picture is one flat colour")
    for p in report["problems"]:
        bad.append(p)
    for pr in report.get("probes", []):
        print("\nprobe at x=%d y=%d:" % (pr["x"], pr["y"]))
        for k, v in pr["values"].items():
            print("  %-10s %s" % (k, [round(x, 4) for x in v]))
    game = report.get("game")
    if game:
        print("\ngame-like feed: %d sections; programs compiled over %d calls in %d ms (parallel compile %s)" % (
            game["sections"], game["compileCalls"], game["compileMs"], game["parallelCompile"]))
        for k, v in game.get("checks", {}).items():
            print("  %s check: %s" % (k, ", ".join("%s %s" % (a, b) for a, b in v.items())))
    print("\nfiles in %s" % out)
    if bad:
        print("\nPROBLEMS (%d):" % len(bad))
        for b in bad:
            print("  - " + b)
        if logs:
            print("\nbrowser console:")
            for l in logs[-10:]:
                print("  " + l)
        return 1
    print("\nOK: every program ran, no GL errors, the picture is not empty")
    return 0


if __name__ == "__main__":
    sys.exit(main())

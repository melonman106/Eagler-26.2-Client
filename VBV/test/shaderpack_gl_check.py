#!/usr/bin/env python3
"""Compiles and links translated shader programs in headless Chromium (WebGL2) and reports every error with the pack file
and line it came from.

Input is the file (one JSON object per line) that ShaderPackDump writes (see run-shaderpack-gl-check.sh). Needs Python 3 and Playwright with Chromium.
No pack text is kept: the JSON stays where the caller put it. Exit status: 0 when every program compiled and linked,
1 when some did not, 2 when the browser could not be started.

    python3 shaderpack_gl_check.py programs.json [--show 10] [--allow id,id] [--report report.json]
"""
import argparse
import collections
import json
import re
import sys

PAGE = """() => {
  const canvas = document.createElement('canvas');
  const gl = canvas.getContext('webgl2');
  window.__gl = gl;
  return gl ? {drawBuffers: gl.getParameter(gl.MAX_DRAW_BUFFERS), renderer: gl.getParameter(gl.RENDERER)} : null;
}"""

COMPILE = """(job) => {
  const gl = window.__gl;
  const out = {vertex: null, fragment: null, link: null};
  const shaders = [];
  for (const stage of ['vertex', 'fragment']) {
    const sh = gl.createShader(stage === 'vertex' ? gl.VERTEX_SHADER : gl.FRAGMENT_SHADER);
    gl.shaderSource(sh, job[stage]);
    gl.compileShader(sh);
    const ok = gl.getShaderParameter(sh, gl.COMPILE_STATUS);
    out[stage] = {ok: !!ok, log: ok ? '' : (gl.getShaderInfoLog(sh) || '')};
    shaders.push(sh);
  }
  if (out.vertex.ok && out.fragment.ok) {
    const prog = gl.createProgram();
    gl.attachShader(prog, shaders[0]);
    gl.attachShader(prog, shaders[1]);
    // the names the game gives its vertex inputs
    const attrs = ['vbv_Vertex', 'vbv_Color', 'vbv_Normal', 'vbv_MultiTexCoord0', 'vbv_MultiTexCoord1',
                   'mc_Entity', 'mc_midTexCoord', 'at_tangent', 'at_midBlock'];
    attrs.forEach((a, i) => gl.bindAttribLocation(prog, i, a));
    gl.linkProgram(prog);
    const ok = gl.getProgramParameter(prog, gl.LINK_STATUS);
    out.link = {ok: !!ok, log: ok ? '' : (gl.getProgramInfoLog(prog) || '')};
    if (ok) {
      const samplerTypes = new Set([gl.SAMPLER_2D, gl.SAMPLER_3D, gl.SAMPLER_CUBE, gl.SAMPLER_2D_SHADOW, gl.SAMPLER_2D_ARRAY,
        gl.SAMPLER_2D_ARRAY_SHADOW, gl.SAMPLER_CUBE_SHADOW, gl.INT_SAMPLER_2D, gl.INT_SAMPLER_3D, gl.INT_SAMPLER_CUBE,
        gl.INT_SAMPLER_2D_ARRAY, gl.UNSIGNED_INT_SAMPLER_2D, gl.UNSIGNED_INT_SAMPLER_3D, gl.UNSIGNED_INT_SAMPLER_CUBE,
        gl.UNSIGNED_INT_SAMPLER_2D_ARRAY]);
      let samplers = 0, uniformSlots = 0;
      const n = gl.getProgramParameter(prog, gl.ACTIVE_UNIFORMS);
      for (let i = 0; i < n; i++) {
        const u = gl.getActiveUniform(prog, i);
        if (samplerTypes.has(u.type)) samplers += u.size;
      }
      out.samplers = samplers;
    }
    gl.deleteProgram(prog);
  }
  shaders.forEach(s => gl.deleteShader(s));
  return out;
}"""

LINE = re.compile(r"ERROR:\s*(\d+):(\d+):\s*(.*)")  # string:line


def where(entry, source_string, translated_line):
    """Pack file:line for a line of a driver message. String 0 is the header the translator wrote, string 1 the pack's text."""
    if source_string == 0:
        return "header (line %d)" % translated_line
    n = translated_line
    for start, file_index, file_line, count in entry["runs"]:
        if start <= n < start + count:
            files = entry["files"]
            name = files[file_index] if 0 <= file_index < len(files) else "?"
            return "%s:%d" % (name, file_line + (n - start))
    return "line %d" % translated_line


def errors_of(entry, log):
    out = []
    for raw in log.splitlines():
        m = LINE.match(raw.strip())
        if m:
            out.append((where(entry, int(m.group(1)), int(m.group(2))), m.group(3).strip(), (int(m.group(1)), int(m.group(2)))))
        elif raw.strip() and not raw.startswith("WARNING"):
            out.append(("?", raw.strip(), None))
    return out


VARYING = re.compile(r"^\s*(?:flat\s+|smooth\s+|centroid\s+)*in\s+(\w+)\s+(\w+)\s*(?:\[(\d+)\])?\s*;", re.M)
SLOTS = {"mat2": 2, "mat3": 3, "mat4": 4, "mat2x3": 2, "mat3x2": 3, "mat2x4": 2, "mat4x2": 4, "mat3x4": 3, "mat4x3": 4}


def varying_slots(fragment_text):
    """A rough count of the vec4 slots the fragment shader's inputs take, one slot for each scalar or vector (no packing)."""
    total = 0
    for m in VARYING.finditer(fragment_text):
        total += SLOTS.get(m.group(1), 1) * (int(m.group(3)) if m.group(3) else 1)
    return total


def shape(message):
    """The message with names and numbers taken out, so that equal problems are counted together."""
    s = re.sub(r"'[^']*'", "'_'", message)
    s = re.sub(r"\b\d+(\.\d+)?\b", "N", s)
    return s


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("json")
    ap.add_argument("--show", type=int, default=8, help="how many example errors to print for each kind")
    ap.add_argument("--allow", default="", help="program ids (like world0/shadow) that may fail")
    ap.add_argument("--report", help="write every error to this JSON file")
    ap.add_argument("--source", help="print the translated text around the first error of this program id and stage (id:stage)")
    args = ap.parse_args()
    allowed = set(x for x in args.allow.split(",") if x)

    entries = []
    skipped = []
    with open(args.json, encoding="utf-8") as f:
        for raw in f:
            raw = raw.strip()
            if not raw:
                continue
            obj = json.loads(raw)
            if "skipped" in obj:
                skipped = obj["skipped"]
            else:
                entries.append(obj)

    try:
        from playwright.sync_api import sync_playwright
    except ImportError:
        print("Playwright for Python is not installed", file=sys.stderr)
        return 2

    pairs = collections.OrderedDict()
    for e in entries:
        pairs.setdefault(e["id"], {})[e["stage"]] = e
    base_id = lambda pid: pid.split(" [")[0]

    limits = []  # (id, samplers, varying slots)
    failures = []  # (id, stage, [(where, message, line)])
    problems = []  # translator problems
    with sync_playwright() as p:
        try:
            browser = p.chromium.launch(args=["--use-gl=angle", "--use-angle=swiftshader", "--enable-unsafe-swiftshader",
                                              "--ignore-gpu-blocklist"])
        except Exception as ex:  # noqa: BLE001
            print("cannot start Chromium: %s" % ex, file=sys.stderr)
            return 2
        page = browser.new_page()
        page.set_content("<body></body>")
        info = page.evaluate(PAGE)
        if not info:
            print("WebGL2 is not available in this Chromium", file=sys.stderr)
            return 2
        print("WebGL2: %s, %d draw buffers" % (info["renderer"], info["drawBuffers"]))
        done = 0
        for pid, stages in pairs.items():
            v, f = stages.get("vertex"), stages.get("fragment")
            if not v or not f:
                continue
            for e in (v, f):
                for pr in e["problems"]:
                    problems.append((pid, e["stage"], pr))
            result = page.evaluate(COMPILE, {"vertex": v["text"], "fragment": f["text"]})
            for stage, e in (("vertex", v), ("fragment", f)):
                if not result[stage]["ok"]:
                    failures.append((pid, stage, errors_of(e, result[stage]["log"])))
            if result.get("samplers") is not None:
                limits.append((pid, result["samplers"], varying_slots(f["text"])))
            if result["link"] is not None and not result["link"]["ok"]:
                failures.append((pid, "link", [("link", l.strip(), None) for l in result["link"]["log"].splitlines() if l.strip()]))
            done += 1
        browser.close()

    if limits:
        most = max(limits, key=lambda x: x[1])
        widest = max(limits, key=lambda x: x[2])
        over = [x for x in limits if x[1] > 16]
        print("most texture units in one program: %d (%s); WebGL2 promises 16 in the fragment shader" % (most[1], most[0]))
        print("most inputs to a fragment shader: about %d vec4 slots (%s); WebGL2 promises 15" % (widest[2], widest[0]))
        if over:
            print("programs with more than 16 samplers: %d" % len(over))
    frag = [e for e in entries if e["stage"] == "fragment" and e["outputs"]]
    if frag:
        widest = max(frag, key=lambda e: len(e["outputs"]))
        print("most outputs written by one fragment shader: %d, up to number %d (%s); WebGL2 promises 4, browsers give %d" % (
            len(widest["outputs"]), max(max(e["outputs"]) for e in frag) + 1, widest["id"], info["drawBuffers"]))
    bad = [x for x in failures if base_id(x[0]) not in allowed]
    print("programs checked: %d, with errors: %d (allowed to fail: %d)" % (done, len({x[0] for x in failures}),
                                                                        len({x[0] for x in failures if base_id(x[0]) in allowed})))
    print("skipped by the dump: %d" % len(skipped))
    if problems:
        print("translator problems: %d" % len(problems))
        for pid, stage, pr in problems[:args.show]:
            print("  %s %s: %s" % (pid, stage, pr))

    kinds = collections.Counter()
    examples = collections.defaultdict(list)
    for pid, stage, errs in failures:
        for w, msg, _ in errs:
            k = shape(msg)
            kinds[k] += 1
            if len(examples[k]) < args.show:
                examples[k].append("%s %s %s: %s" % (pid, stage, w, msg))
    for k, n in kinds.most_common():
        print("\n%5d x %s" % (n, k))
        for ex in examples[k]:
            print("        " + ex)

    if args.report:
        with open(args.report, "w", encoding="utf-8") as f:
            json.dump({"failures": [{"id": a, "stage": b, "errors": [{"at": w, "message": m} for w, m, _ in c]}
                                    for a, b, c in failures], "problems": problems}, f, indent=1)

    if args.source:
        pid, _, stage = args.source.partition(":")
        for e in entries:
            if e["id"] == pid and e["stage"] == (stage or "fragment"):
                for a, b, c in failures:
                    if a == pid and (b == e["stage"]) and c and c[0][2]:
                        sstr, n = c[0][2]
                        lines = e["text"].split("\n")
                        # find the text line: count lines, honouring #line directives
                        num = 1; idx_of = {}
                        cur = 0
                        for k, text in enumerate(lines):
                            m = re.match(r"#line (\d+) (\d+)", text)
                            if m:
                                num, cur = int(m.group(1)), int(m.group(2)); continue
                            idx_of[(cur, num)] = k
                            num += 1
                        k = idx_of.get((sstr, n))
                        if k is not None:
                            for i in range(max(0, k - 6), min(len(lines), k + 4)):
                                print("%s %s" % (">>" if i == k else "  ", lines[i]))
                break

    return 1 if bad or problems else 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""Checks for tools/build_263.py that need no Minecraft inputs.

Run with: python3 "26-3 Patcher/tools/test_build_263.py"

The packager check runs against the tracked copy of the upstream
``build-single-html.js`` (byte-identical to the 26.2 workspace's), so the lean
build's music handling is tested without downloading the workspace or building
anything.
"""

from __future__ import annotations

import importlib.util
import json
import pathlib
import shutil
import subprocess
import sys
import tempfile

TOOLS = pathlib.Path(__file__).resolve().parent
PACKAGER_FIXTURE = TOOLS.parent / "wasm-toolchain" / "build-single-html.js"

FAILURES: list[str] = []


def check(name: str, condition: bool, detail: str = "") -> None:
    if condition:
        print(f"PASS {name}")
        return
    FAILURES.append(name)
    print(f"FAIL {name}{f': {detail}' if detail else ''}")


def load_driver():
    spec = importlib.util.spec_from_file_location("build_263", TOOLS / "build_263.py")
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(module)
    return module


def test_packager_patch(build) -> None:
    work = pathlib.Path(tempfile.mkdtemp(prefix="packager-"))
    try:
        (work / "wasm-toolchain").mkdir()
        target = work / "wasm-toolchain" / "build-single-html.js"
        shutil.copy2(PACKAGER_FIXTURE, target)
        build.patch_single_html_packager(work)
        text = target.read_text(encoding="utf-8")

        for needle in (
            "if (withMusic && !fs.existsSync(musicSource))",
            "if (withoutMusic && !liteBuild && fs.existsSync(musicSource))",
            "} else if (withoutMusic && !liteBuild) {",
            "No music.epk present; optional music pack export skipped",
            "Standalone size target exceeded",
        ):
            check(f"packager patch applies: {needle}", needle in text)

        # The two shapes that made a lean build fail must be gone: the export
        # may not run without a music file, and the plain guard must allow it.
        check(
            "packager patch guards the music export",
            "if (withoutMusic && !liteBuild) {\n  const musicPack" not in text,
        )
        check(
            "packager patch allows a missing music file",
            "if (!fs.existsSync(musicSource)) {" not in text,
        )

        # Applying it again must be a no-op, not an error.
        before = target.read_text(encoding="utf-8")
        build.patch_single_html_packager(work)
        check("packager patch is idempotent", target.read_text(encoding="utf-8") == before)

        node = shutil.which("node")
        if node:
            completed = subprocess.run([node, "--check", str(target)], capture_output=True)
            check(
                "patched packager parses",
                completed.returncode == 0,
                completed.stderr.decode("utf-8", "replace")[:300],
            )
        else:
            print("SKIP patched packager parses: node is not on PATH")
    finally:
        shutil.rmtree(work)


def test_report_statuses(build) -> None:
    work = pathlib.Path(tempfile.mkdtemp(prefix="report-"))
    try:
        compile_result = {
            "status": "failed",
            "unique_errors": 41,
            "raw_errors": 42,
            "errors_by_message": {"';' expected": 7},
            "errors_by_file": {"net/minecraft/client/MouseHandler.java": 7},
            "syntax_errors_first": True,
        }
        port = {
            "resolve": "ours",
            "counts": {
                "output_files": 7392,
                "merged_clean": 6808,
                "resolved": 93,
                "target_missing": 151,
            },
        }
        compiled = {
            **compile_result,
            "status": "compiled",
            "unique_errors": 0,
            "raw_errors": 0,
            "errors_by_message": {},
            "errors_by_file": {},
            "syntax_errors_first": False,
        }
        cases = (
            ("port-not-compiling", {"compile": compile_result, "port": port}, "compile-26.3"),
            ("compiled", {"compile": compiled, "port": port}, "compile-26.3"),
            ("html-built", {"html": {"path": "/tmp/x.html", "bytes": 1234}, "port": port}, "build-single-html"),
            ("pipeline-failed", {"error": "the client JAR does not exist: /nope", "port": port}, "decompile-26.3"),
        )
        for status, extra, stage in cases:
            build.stage(stage)
            build.write_report(work, {"status": status, **extra})
            text = (work / "build-report.md").read_text(encoding="utf-8")
            report = json.loads((work / "build-report.json").read_text(encoding="utf-8"))
            claims_failure = "does not compile yet" in text
            check(
                f"report tells the truth for {status}",
                claims_failure == (status == "port-not-compiling"),
                text,
            )
            check(f"report records the stage for {status}", report.get("stage") == stage, report.get("stage"))
            if status == "compiled":
                check("compiled report says packaging was skipped", "packaging" in text and "skipped" in text)
            if status == "pipeline-failed":
                check("failed report names the error", "/nope" in text)
            if status == "port-not-compiling":
                check("failed compile report keeps both counts", "41 distinct of 42" in text)
    finally:
        shutil.rmtree(work)


def test_compile_digest(build) -> None:
    result = {
        "unique_errors": 41,
        "raw_errors": 42,
        "errors_by_file": {
            "net/minecraft/client/MouseHandler.java": 24,
            "net/minecraft/client/Minecraft.java": 5,
        },
        "sample_errors": [
            "net/minecraft/client/MouseHandler.java:468: illegal start of type",
            "net/minecraft/client/Minecraft.java:2414: 'else' without 'if'",
        ],
        "syntax_errors_first": True,
        "log": "/tmp/logs/gradle-compile.log",
    }
    lines = build.format_compile_digest(result)
    text = "\n".join(lines)
    check("digest states both counts", "41 distinct of 42 reported errors" in text)
    check("digest names the worst file", "net/minecraft/client/MouseHandler.java: 24" in text)
    check("digest shows the first errors", "MouseHandler.java:468: illegal start of type" in text)
    check("digest says the count is a floor", "count is a floor" in text)
    check("digest points at the log", "/tmp/logs/gradle-compile.log" in text)
    check(
        "digest limit truncates the list",
        len(build.format_compile_digest(result, limit=1)) < len(lines),
    )
    check(
        "digest survives an empty result",
        build.format_compile_digest({})[0].startswith("the re-targeted 26.3 source does not compile"),
    )
    cascade = {
        "unique_errors": 2,
        "raw_errors": 2,
        "errors_by_file": {"net/minecraft/client/Minecraft.java": 2},
        "sample_errors": [
            "net/minecraft/client/Minecraft.java:1: compact source file should not have package declaration",
            "net/minecraft/client/Minecraft.java:2414: 'else' without 'if'",
        ],
    }
    cascade_text = "\n".join(build.format_compile_digest(cascade))
    check(
        "digest drops the package-declaration cascade",
        "compact source file" not in cascade_text and "'else' without 'if'" in cascade_text,
        cascade_text,
    )


def test_compile_failure_classes(build) -> None:
    javac_failure = {"status": "failed", "unique_errors": 41, "raw_errors": 42}
    tool_failure = {"status": "failed", "unique_errors": 0, "raw_errors": 0}
    compiled = {"status": "compiled", "unique_errors": 0, "raw_errors": 0}
    check(
        "javac errors are the unfinished-port state",
        not build.compile_failed_without_diagnostics(javac_failure),
    )
    check(
        "a compile with no diagnostics is a tool failure",
        build.compile_failed_without_diagnostics(tool_failure),
    )
    check(
        "a successful compile is not a failure",
        not build.compile_failed_without_diagnostics(compiled),
    )


def test_error_count(build) -> None:
    duplicated = (
        "/x/A.java:1: error: ';' expected\n"
        "/x/A.java:1: error: ';' expected\n"
        "  42 errors\n"
        "  /x/A.java:1: error: ';' expected\n"
        "  42 errors\n"
    )
    check("error count comes from javac's footer", build.reported_error_count(duplicated, 3) == 42)
    check("error count falls back without a footer", build.reported_error_count("no footer", 7) == 7)


def main() -> int:
    build = load_driver()
    test_packager_patch(build)
    test_report_statuses(build)
    test_compile_digest(build)
    test_compile_failure_classes(build)
    test_error_count(build)
    if FAILURES:
        print(f"\n{len(FAILURES)} check(s) failed")
        return 1
    print("\nall checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())

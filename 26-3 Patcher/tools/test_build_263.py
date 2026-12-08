#!/usr/bin/env python3
"""Checks for tools/build_263.py that need no Minecraft inputs.

Run with: python3 "26-3 Patcher/tools/test_build_263.py"

The packager check runs against the tracked copy of the upstream
``build-single-html.js`` (byte-identical to the 26.2 workspace's), so the lean
build's music handling is tested without downloading the workspace or building
anything.
"""

from __future__ import annotations

import contextlib
import importlib.util
import io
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


def load_tool(name: str):
    spec = importlib.util.spec_from_file_location(name, TOOLS / f"{name}.py")
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(module)
    return module


def load_driver():
    return load_tool("build_263")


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


def test_error_sampling(build) -> None:
    errors = [
        ("net/minecraft/client/Minecraft.java", 2414, "'else' without 'if'"),
        ("net/minecraft/client/Minecraft.java", 2542, "'try' without 'catch'"),
        ("net/minecraft/client/MouseHandler.java", 468, "illegal start of type"),
        ("net/minecraft/client/renderer/LevelRenderer.java", 1040, "'finally' without 'try'"),
    ]
    samples = build.sample_errors_one_per_file(errors)
    check(
        "sampling shows one error per file first",
        samples[:3]
        == [
            "net/minecraft/client/Minecraft.java:2414: 'else' without 'if'",
            "net/minecraft/client/MouseHandler.java:468: illegal start of type",
            "net/minecraft/client/renderer/LevelRenderer.java:1040: 'finally' without 'try'",
        ],
        samples,
    )
    check("sampling then adds the remaining errors", samples[3].endswith("2542: 'try' without 'catch'"), samples)
    check("sampling respects the limit", len(build.sample_errors_one_per_file(errors, limit=2)) == 2)
    cascade_first = [
        ("A.java", 1, "compact source file should not have package declaration"),
        ("A.java", 40, "illegal start of type"),
        ("B.java", 1, "compact source file should not have package declaration"),
        ("B.java", 90, "';' expected"),
    ]
    picked = build.sample_errors_one_per_file(cascade_first)
    check(
        "sampling skips a file's package-declaration cascade",
        picked[:2] == ["A.java:40: illegal start of type", "B.java:90: ';' expected"],
        picked,
    )


def test_report_annotation() -> None:
    report = load_tool("report_263")
    port = report.annotation(
        {
            "status": "port-not-compiling",
            "compile": {
                "unique_errors": 41,
                "raw_errors": 42,
                "errors_by_file": {
                    "net/minecraft/client/MouseHandler.java": 24,
                    "net/minecraft/client/Minecraft.java": 5,
                    "net/minecraft/client/resources/model/ModelManager.java": 5,
                    "net/minecraft/client/renderer/LevelRenderer.java": 3,
                },
            },
        }
    )
    check("annotation names the port state as expected", "title=26.3 port does not compile (expected while unfinished)" in port, port)
    check("annotation keeps both counts", "41 distinct of 42" in port, port)
    check(
        "annotation names the three worst files",
        "MouseHandler.java (24)" in port and "ModelManager.java (5)" in port and "Minecraft.java (5)" in port,
        port,
    )
    check("annotation keeps the fourth file out", "LevelRenderer.java" not in port, port)
    check("annotation is a single annotation", port.startswith("::error ") and port.count("::") == 2, port)

    with_repairs = report.annotation(
        {
            "status": "port-not-compiling",
            "compile": {
                "unique_errors": 314,
                "raw_errors": 340,
                "errors_by_file": {"net/minecraft/network/Connection.java": 41},
                "syntax_files": [],
            },
            "merge_repairs": [{"file": "net/minecraft/client/Minecraft.java", "mode": "member-merge"}],
        }
    )
    check(
        "annotation says the merge damage was repaired",
        "1 file(s) the line merge damaged were repaired (1 by member merge)" in with_repairs,
        with_repairs,
    )
    check(
        "annotation does not claim a repair that did not happen",
        "re-merged" not in report.annotation(
            {"status": "port-not-compiling", "compile": {"unique_errors": 2, "raw_errors": 2}}
        ),
    )
    check(
        "annotation reports files that still do not parse",
        "1 still do not parse"
        in report.annotation(
            {
                "status": "port-not-compiling",
                "compile": {"unique_errors": 2, "raw_errors": 2, "syntax_files": ["x/A.java"]},
                "merge_repairs": [{"file": "x/A.java", "mode": "26.3-source"}],
            }
        ),
    )

    pipeline = report.annotation({"status": "pipeline-failed", "stage": "decompile-26.3", "error": "the JAR is missing"})
    check("pipeline annotation names the stage", "pipeline failed at decompile-26.3" in pipeline, pipeline)
    check("pipeline annotation quotes the error", "the JAR is missing" in pipeline, pipeline)
    check("missing report is a pipeline failure", "did not write a report" in report.annotation(None))

    work = pathlib.Path(tempfile.mkdtemp(prefix="badreport-"))
    try:
        broken = work / "build-report.json"
        broken.write_text("{oops", encoding="utf-8")
        buffer = io.StringIO()
        with contextlib.redirect_stdout(buffer):
            code = report.main(["report_263.py", str(broken)])
        text = buffer.getvalue()
        check(
            "a corrupt report still produces an annotation",
            text.startswith("::error ") and "could not be read" in text,
            text,
        )
        check("a corrupt report does not fail the reporter", code == 0)
    finally:
        shutil.rmtree(work)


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


def test_syntax_damage_detection(build) -> None:
    errors = [
        ("net/minecraft/client/MouseHandler.java", 468, "';' expected"),
        ("net/minecraft/client/Minecraft.java", 2414, "'else' without 'if'"),
        ("net/minecraft/client/Options.java", 1860, "cannot find symbol"),
        ("net/minecraft/client/Options.java", 1900, "incompatible types: int cannot be converted to long"),
    ]
    damaged = build.syntax_damaged_files(errors)
    check(
        "parse failures name their files",
        damaged == ["net/minecraft/client/Minecraft.java", "net/minecraft/client/MouseHandler.java"],
        str(damaged),
    )
    check(
        "type errors are not counted as parse damage",
        "net/minecraft/client/Options.java" not in damaged,
        str(damaged),
    )


def test_merge_repair(build) -> None:
    work = pathlib.Path(tempfile.mkdtemp(prefix="repair-"))
    try:
        workspace = work / "workspace"
        target_dir = work / "263-source" / "source" / "p"
        base_dir = work / "vanilla-262-java" / "p"
        patched_dir = work / "patched-262-java" / "p"
        merged_dir = work / "merged-java" / "p"
        staged_dir = workspace / "game" / "src" / "main" / "java" / "p"
        for directory in (target_dir, base_dir, patched_dir, merged_dir, staged_dir):
            directory.mkdir(parents=True, exist_ok=True)
        target = "package p;\n\nclass A {\n   void tick() {\n      count++;\n   }\n}\n"
        base = (
            "package p;\n\nclass A {\n   void tick() {\n      count++;\n   }\n\n"
            "   void gone() {\n   }\n}\n"
        )
        patched = (
            "package p;\n\nclass A {\n   void tick() {\n      count++;\n   }\n\n"
            "   void gone() {\n   }\n\n   void plus() {\n      eagler();\n   }\n}\n"
        )
        (target_dir / "A.java").write_text(target, encoding="utf-8")
        (base_dir / "A.java").write_text(base, encoding="utf-8")
        (patched_dir / "A.java").write_text(patched, encoding="utf-8")
        # A file Eaglercraft never touched: a diagnostic in it is not merge damage.
        (base_dir / "C.java").write_text("package p;\n\nclass C {\n}\n", encoding="utf-8")
        (patched_dir / "C.java").write_text("package p;\n\nclass C {\n}\n", encoding="utf-8")
        (target_dir / "C.java").write_text("package p;\n\nclass C {\n}\n", encoding="utf-8")
        (work / "port-report.json").write_text(
            json.dumps({"counts": {"patched_files": 2}}), encoding="utf-8"
        )
        broken = "package p;\n\nclass A {\n   void tick() {\n      count++;\n   }\n}\n   }\n"
        (merged_dir / "A.java").write_text(broken, encoding="utf-8")
        (staged_dir / "A.java").write_text(broken, encoding="utf-8")
        (staged_dir / "C.java").write_text("package p;\n\nclass C {\n}\n", encoding="utf-8")
        # A file with no 26.2 counterpart cannot be repaired by merging.
        (target_dir / "B.java").write_text("package p;\n\nclass B {\n}\n", encoding="utf-8")

        outcome = build.repair_merge_damage(
            ["p/A.java", "p/B.java", "p/C.java"], work, workspace
        )
        by_file = {item["file"]: item for item in outcome}
        check("a parse failure is re-merged by member", by_file["p/A.java"]["mode"] == "member-merge", str(by_file))
        a_text = (staged_dir / "A.java").read_text(encoding="utf-8")
        check("the repaired file parses", build.java_merge.check_balance(a_text)[0], a_text)
        check("the Eaglercraft addition survives the repair", "void plus()" in a_text, a_text)
        check("the member 26.3 removed stays removed", "void gone()" not in a_text, a_text)
        check("the repair is recorded in the report", by_file["p/A.java"]["dropped_total"] == 1, str(by_file))
        check(
            "the merged tree gets the same repair as the staged tree",
            (merged_dir / "A.java").read_text(encoding="utf-8") == a_text,
        )
        check("a file without a 26.2 counterpart is left alone", "p/B.java" not in by_file, str(by_file))
        check(
            "a file Eaglercraft never touched is left alone",
            "p/C.java" not in by_file,
            str(by_file),
        )
        check(
            "an untouched file is not rewritten",
            (staged_dir / "C.java").read_text(encoding="utf-8") == "package p;\n\nclass C {\n}\n",
        )

        report = {
            "status": "port-not-compiling",
            "merge_repairs": outcome,
            "compile": {
                "status": "failed",
                "unique_errors": 3,
                "raw_errors": 3,
                "errors_by_message": {"cannot find symbol": 3},
                "errors_by_file": {"p/A.java": 3},
                "syntax_errors_first": False,
                "sample_errors": ["p/A.java:1: cannot find symbol"],
            },
        }
        build.write_report(work, report)
        markdown = (work / "build-report.md").read_text(encoding="utf-8")
        check("the report names the repair", "### Merge repair" in markdown, markdown)
        check("the report names the repaired file", "`p/A.java`: member-merge" in markdown, markdown)
        saved = json.loads((work / "build-report.json").read_text(encoding="utf-8"))
        check("the report JSON keeps the repair list", saved.get("merge_repairs") == outcome)
    finally:
        shutil.rmtree(work)


def test_patched_tree_verification(build) -> None:
    work = pathlib.Path(tempfile.mkdtemp(prefix="tree-"))
    try:
        (work / "port-report.json").write_text(
            json.dumps({"counts": {"patched_files": 2}}), encoding="utf-8"
        )
        snapshot = work / "patched-262-java" / "p"
        snapshot.mkdir(parents=True)
        (snapshot / "A.java").write_text("class A {}\n", encoding="utf-8")
        check("a missing tree is not trusted", build.verified_patched_tree(work) is None)
        (snapshot / "B.java").write_text("class B {}\n", encoding="utf-8")
        check(
            "a tree that matches the patch set is trusted",
            build.verified_patched_tree(work) == work / "patched-262-java",
        )
        (snapshot / "C.java").write_text("class C {}\n", encoding="utf-8")
        check("a tree with the wrong size is rejected", build.verified_patched_tree(work) is None)
    finally:
        shutil.rmtree(work)


def test_repair_loop(build) -> None:
    work = pathlib.Path(tempfile.mkdtemp(prefix="loop-"))
    workspace = work / "ws"
    first = {"status": "failed", "syntax_files": ["p/A.java"],
             "merge_damaged_files": ["p/A.java"]}
    second = {"status": "failed", "syntax_files": [], "merge_damaged_files": []}
    repairs = [{"file": "p/A.java", "mode": "member-merge"}]
    original = build.repair_merge_damage
    seen: list[tuple[list[str], set[str]]] = []

    def fake_repair(files, path, ws, force_source=None):
        seen.append((list(files), set(force_source or ())))
        return repairs

    build.repair_merge_damage = fake_repair
    try:
        calls = []

        def compile_again():
            calls.append(1)
            return second

        result, recorded = build.repair_until_stable(True, first, work, workspace, compile_again)
        check("a repair triggers a second compile", calls == [1], str(calls))
        check("the loop returns the second compile result", result is second)
        check("the loop records the repair", recorded == repairs, str(recorded))
        check("the first repair is a member merge", seen == [(["p/A.java"], set())], str(seen))

        calls.clear()
        seen.clear()
        result, recorded = build.repair_until_stable(False, first, work, workspace, compile_again)
        check("--no-merge-repair skips the repair", recorded == [] and result is first and calls == [])

        seen.clear()
        result, recorded = build.repair_until_stable(True, first, work, workspace, lambda: first)
        check("a file still reported is retried once", len(seen) == 2, str(seen))
        check(
            "the retry falls back to the 26.3 source",
            seen[-1] == (["p/A.java"], {"p/A.java"}),
            str(seen),
        )
        check("the second attempt is recorded too", len(recorded) == 2, str(recorded))

        # A file with only semantic errors is attempted once and then left alone:
        # replacing it with the 26.3 source would delete the port, not repair it.
        semantic = {"status": "failed", "syntax_files": [],
                    "merge_damaged_files": ["p/A.java"]}
        seen.clear()
        calls.clear()
        result, recorded = build.repair_until_stable(
            True, semantic, work, workspace, lambda: semantic
        )
        check("a semantic failure is attempted once", len(seen) == 1, str(seen))
        check(
            "a semantic failure is never replaced by the 26.3 source",
            seen == [(["p/A.java"], set())],
            str(seen),
        )
    finally:
        build.repair_merge_damage = original
        shutil.rmtree(work)


def test_repair_fallback(build) -> None:
    work = pathlib.Path(tempfile.mkdtemp(prefix="fallback-"))
    try:
        workspace = work / "ws"
        for directory in (
            work / "263-source" / "source" / "p",
            work / "vanilla-262-java" / "p",
            work / "patched-262-java" / "p",
            work / "merged-java" / "p",
            workspace / "game" / "src" / "main" / "java" / "p",
        ):
            directory.mkdir(parents=True, exist_ok=True)
        (work / "port-report.json").write_text(
            json.dumps({"counts": {"patched_files": 1}}), encoding="utf-8"
        )
        target = "package p;\n\nclass A {\n}\n"
        patched = "package p;\n\nclass A {\n   void eagler() {\n   }\n}\n"
        for root in ("263-source/source", "vanilla-262-java", "merged-java"):
            (work / root / "p" / "A.java").write_text(target, encoding="utf-8")
        (work / "patched-262-java" / "p" / "A.java").write_text(patched, encoding="utf-8")
        (workspace / "game" / "src" / "main" / "java" / "p" / "A.java").write_text(target, encoding="utf-8")
        original = build.java_merge.reconcile_checked
        build.java_merge.reconcile_checked = lambda t, b, p: (
            None, build.java_merge.MergeInfo(), "unbalanced result"
        )
        try:
            outcome = build.repair_merge_damage(["p/A.java"], work, workspace)
        finally:
            build.java_merge.reconcile_checked = original
        check("a failed member merge falls back to the 26.3 source", outcome[0]["mode"] == "26.3-source", str(outcome))
        check("the fallback says why", outcome[0].get("reason") == "unbalanced result", str(outcome))
    finally:
        shutil.rmtree(work)


def test_port_bundle_application(build) -> None:
    root = pathlib.Path(tempfile.mkdtemp(prefix="port-bundle-"))
    try:
        work = root / "work"
        workspace = root / "workspace"
        tree = workspace / "game" / "src" / "main" / "java"
        base = root / "base"
        final = root / "final"
        for directory, text in (
            (base / "net" / "Example.java", "class Example {}\n"),
            (final / "net" / "Example.java", "class Example { int ported; }\n"),
            (final / "net" / "Ported.java", "class Ported {}\n"),
        ):
            directory.parent.mkdir(parents=True, exist_ok=True)
            directory.write_text(text, encoding="utf-8")
        tree.mkdir(parents=True)
        (tree / "net").mkdir()
        (tree / "net" / "Example.java").write_text("class Example {}\n", encoding="utf-8")
        archive = root / "port-26.3.zip"
        created = build.port_bundle_263.create_bundle(base, final, archive)
        applied = build.apply_port_bundle(archive, created["sha256"], workspace, work)
        check("driver applies the port bundle", applied["written"] == 2, str(applied))
        check(
            "driver leaves the ported file in the tree",
            (tree / "net" / "Ported.java").read_text(encoding="utf-8") == "class Ported {}\n",
        )
        before = (tree / "net" / "Example.java").read_text(encoding="utf-8")
        try:
            build.apply_port_bundle(archive, "0" * 64, workspace, root / "other-work")
            check("driver refuses a wrong port-bundle digest", False)
        except build.BuildError as error:
            check("driver refuses a wrong port-bundle digest", "not the pinned" in str(error))
        (tree / "net" / "Example.java").write_text("class Example { long edited; }\n", encoding="utf-8")
        try:
            build.apply_port_bundle(archive, created["sha256"], workspace, work)
            check("driver refuses a tree edited after the bundle", False)
        except build.BuildError as error:
            check("driver refuses a tree edited after the bundle", "changed after" in str(error))
        (tree / "net" / "Example.java").write_text("class Example { int ported; }\n", encoding="utf-8")
        other_final = root / "other-final"
        (other_final / "net").mkdir(parents=True)
        (other_final / "net" / "Example.java").write_text("class Example { long other; }\n", encoding="utf-8")
        other = root / "other-bundle.zip"
        other_created = build.port_bundle_263.create_bundle(base, other_final, other)
        try:
            build.apply_port_bundle(other, other_created["sha256"], workspace, work)
            check("driver refuses a second bundle in one --work", False)
        except build.BuildError as error:
            check("driver refuses a second bundle in one --work", "fresh --work" in str(error))
        check(
            "a refused bundle leaves the staged tree alone",
            (tree / "net" / "Example.java").read_text(encoding="utf-8") == before,
        )
    finally:
        shutil.rmtree(root, ignore_errors=True)


def test_port_state_guard(build) -> None:
    root = pathlib.Path(tempfile.mkdtemp(prefix="port-state-"))
    try:
        (root / ".port-bundle.json").write_text('{"sha256": "' + "a" * 64 + '"}\n', encoding="utf-8")
        try:
            build.check_port_state(root, None)
            check("driver refuses a ported --work without the bundle", False)
        except build.BuildError as error:
            check("driver refuses a ported --work without the bundle", "ported tree" in str(error))
        build.check_port_state(root, root / "bundle.zip")
        check("driver accepts a ported --work with the bundle", True)
        empty = root / "empty"
        empty.mkdir()
        build.check_port_state(empty, None)
        check("driver accepts a replay --work", True)
    finally:
        shutil.rmtree(root, ignore_errors=True)


def main() -> int:
    build = load_driver()
    test_packager_patch(build)
    test_report_statuses(build)
    test_compile_digest(build)
    test_error_sampling(build)
    test_report_annotation()
    test_compile_failure_classes(build)
    test_error_count(build)
    test_syntax_damage_detection(build)
    test_merge_repair(build)
    test_patched_tree_verification(build)
    test_repair_loop(build)
    test_repair_fallback(build)
    test_port_bundle_application(build)
    test_port_state_guard(build)
    if FAILURES:
        print(f"\n{len(FAILURES)} check(s) failed")
        return 1
    print("\nall checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())

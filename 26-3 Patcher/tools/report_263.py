#!/usr/bin/env python3
"""Turn the 26.3 build report into the single Actions annotation of a red run.

    python3 "26-3 Patcher/tools/report_263.py" /path/to/build-report.json

The workflow calls this instead of carrying the message in YAML, so the wording
is covered by ``test_build_263.py`` and only one step owns the annotation.
"""

from __future__ import annotations

import json
import sys
from pathlib import Path


def annotation(report: dict | None) -> str:
    if not report:
        return "::error title=26.3 pipeline failed::the build did not write a report"
    status = report.get("status")
    if status == "port-not-compiling":
        compile_result = report.get("compile") or {}
        worst = list((compile_result.get("errors_by_file") or {}).items())[:3]
        worst_text = ", ".join(f"{Path(path).name} ({count})" for path, count in worst)
        detail = f"; worst: {worst_text}" if worst_text else ""
        repairs = report.get("merge_repairs") or []
        repaired = ""
        if repairs:
            member = sum(1 for item in repairs if item.get("mode") == "member-merge")
            remaining = len(compile_result.get("syntax_files") or [])
            repaired = (
                f" {len(repairs)} file(s) the line merge damaged were repaired"
                f" ({member} by member merge"
                + (
                    f", {len(repairs) - member} replaced with the 26.3 source, dropping "
                    "their Eaglercraft changes"
                    if len(repairs) > member
                    else ""
                )
                + ")"
                + (f"; {remaining} still do not parse." if remaining else ".")
            )
        return (
            "::error title=26.3 port does not compile (expected while unfinished)::"
            f"{compile_result.get('unique_errors', 0)} distinct of "
            f"{compile_result.get('raw_errors', 0)} reported compile errors{detail}.{repaired} "
            "The 26.2 -> 26.3 port is unfinished, so no HTML was produced; the step "
            "log lists one error per file and the build report artifact has the full list."
        )
    if status == "pipeline-failed":
        stage = report.get("stage", "unknown")
        error = report.get("error", "no error recorded")
        return (
            f"::error title=26.3 pipeline failed at {stage}::{error} "
            "The build report artifact has the stage and the elapsed time."
        )
    return f"::error title=26.3 build failed::status={status}"


def main(argv: list[str]) -> int:
    path = Path(argv[1]) if len(argv) > 1 else None
    report = None
    if path is not None and path.is_file() and path.stat().st_size:
        try:
            report = json.loads(path.read_text(encoding="utf-8"))
        except (json.JSONDecodeError, OSError) as error:
            # A truncated report still has to produce a usable annotation.
            print(f"::error title=26.3 pipeline failed::the build report could not be read ({error})")
            return 0
    print(annotation(report))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))

#!/usr/bin/env python3
"""Retarget the accepted 26.2 Eaglercraft source patch set onto a 26.3 tree.

The 26.2 patcher stores its changes as a base manifest plus per-file byte-span
deltas. That bundle cannot be applied to a different source tree directly, but
the same changes can be replayed as a three-way merge:

    base     = decompiled vanilla 26.2 source (source/ in the public workspace)
    theirs   = patched 26.2 source (game/src/main/java in the public workspace)
    ours     = decompiled vanilla 26.3 source
    result   = ours + the 26.2 Eaglercraft changes

`git merge-file` performs that merge per file. Files added by the 26.2 patch set
are copied in full; files deleted by it are removed. Conflicts are written with
standard markers, or resolved to one side on request, and always listed in the
JSON report so they can be reviewed.

No Minecraft source or patch bundle is stored by this tool; point it at trees
you obtained and are authorized to use.
"""

from __future__ import annotations

import argparse
import json
import shutil
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import java_merge

MARKERS = ("<<<<<<<", "|||||||", "=======", ">>>>>>>")
CONCEDED_SAMPLE_LIMIT = 400


def java_files(root: Path) -> dict[str, Path]:
    if not root.is_dir():
        raise SystemExit(f"not a directory: {root}")
    files: dict[str, Path] = {}
    for path in root.rglob("*.java"):
        if path.is_file() and not path.is_symlink():
            files[path.relative_to(root).as_posix()] = path
    return files


def resolve_markers(text: str, side: str) -> str:
    """Resolve git conflict markers by keeping one side of every conflict."""
    lines = text.splitlines(keepends=True)
    output: list[str] = []
    index = 0
    while index < len(lines):
        line = lines[index]
        if not line.startswith(MARKERS[0]):
            output.append(line)
            index += 1
            continue
        index += 1
        ours: list[str] = []
        theirs: list[str] = []
        while index < len(lines) and not lines[index].startswith(MARKERS[1]):
            ours.append(lines[index])
            index += 1
        if index < len(lines):
            index += 1  # |||||||
        while index < len(lines) and not lines[index].startswith(MARKERS[2]):
            index += 1
        if index < len(lines):
            index += 1  # =======
        while index < len(lines) and not lines[index].startswith(MARKERS[3]):
            theirs.append(lines[index])
            index += 1
        if index < len(lines):
            index += 1  # >>>>>>>
        output.extend(ours if side == "ours" else theirs)
    return "".join(output)


def merge_file(target: Path, base: Path, patched: Path, destination: Path,
               labels: tuple[str, str, str]) -> int:
    command = [
        "git", "merge-file", "-p", "--diff3",
        "-L", labels[0], "-L", labels[1], "-L", labels[2],
        str(target), str(base), str(patched),
    ]
    completed = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if completed.returncode < 0 or completed.returncode > 127:
        raise SystemExit(
            f"git merge-file failed for {destination}: {completed.stderr.decode('utf-8', 'replace')}"
        )
    text = completed.stdout.decode("utf-8", "surrogateescape")
    destination.write_text(text, encoding="utf-8", errors="surrogateescape", newline="")
    return completed.returncode


def read_text(path: Path) -> str:
    return path.read_text(encoding="utf-8", errors="surrogateescape")


def reconcile_members(target: Path, base: Path, patched: Path, destination: Path,
                      prefer: str = "target", removed: str = "drop") -> dict:
    """Merge one file at Java member granularity and write the result.

    The line merge stays the reference: it is used for every file the patched
    side did not touch, and whenever this merge cannot produce a structurally
    sound file, so a splitter miss can never make the port worse.
    """
    target_text = read_text(target)
    base_text = read_text(base)
    patched_text = read_text(patched)
    if patched_text == base_text:
        return {"status": "unchanged"}
    try:
        merged, info = java_merge.reconcile(target_text, base_text, patched_text,
                                           prefer=prefer, removed=removed)
    except Exception as error:  # a splitter miss must never break the replay
        return {"status": "failed", "reason": f"{type(error).__name__}: {error}"}
    ok, reason = java_merge.check_balance(merged)
    if not ok:
        return {"status": "failed", "reason": f"unbalanced result: {reason}"}
    if not merged.lstrip().startswith(("package ", "import ", "/**", "/*", "//")):
        return {"status": "failed", "reason": "result does not start like a Java source file"}
    destination.write_text(merged, encoding="utf-8", errors="surrogateescape", newline="")
    return {
        "status": "merged",
        "conceded": info.conceded,
        "dropped": info.dropped,
        "kept": info.kept_removed,
        "added": len(info.added),
        "patched_members": info.patched_members,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--base-262", required=True, type=Path, help="decompiled vanilla 26.2 Java tree")
    parser.add_argument("--patched-262", required=True, type=Path, help="patched 26.2 Java tree")
    parser.add_argument("--target-263", required=True, type=Path, help="decompiled vanilla 26.3 Java tree")
    parser.add_argument("--output", required=True, type=Path, help="new output Java tree (must not exist)")
    parser.add_argument("--report", required=True, type=Path, help="JSON report path")
    parser.add_argument("--resolve", choices=("markers", "ours", "theirs"), default="markers",
                        help="keep conflict markers (default), or resolve every conflict to the 26.3 "
                             "side (ours) or the patched 26.2 side (theirs)")
    parser.add_argument("--reconcile-prefer", choices=("target", "patched"), default="target",
                        help="member text kept when both sides changed it: 'target' is the 26.3 "
                             "decompiled body, 'patched' is the hand-written 26.2 Eaglercraft body")
    parser.add_argument("--reconcile-removed", choices=("drop", "keep"), default="drop",
                        help="members Eaglercraft kept but 26.3 removed: 'drop' follows 26.3, "
                             "'keep' preserves calls that still use them")
    parser.add_argument("--reconcile", choices=("members", "none"), default="none",
                        help="merge each modified file at Java member granularity instead of "
                             "line by line; 'none' (default) keeps the plain line merge, which "
                             "build_263.py repairs only where javac cannot parse the result")
    parser.add_argument("--map-by-basename", action="store_true",
                        help="when a patched 26.2 file has no exact 26.3 path, merge it into the unique "
                             "26.3 class with the same file name and rewrite the old qualified names "
                             "(26.3 moved com.mojang.blaze3d.opengl/vulkan into com.mojang.renderpearl)")
    parser.add_argument("--force", action="store_true", help="replace an existing output directory")
    args = parser.parse_args()

    base = java_files(args.base_262)
    patched = java_files(args.patched_262)
    target = java_files(args.target_263)
    if not base or not patched or not target:
        raise SystemExit("one of the input trees contains no Java files")
    if args.output.exists():
        if not args.force:
            raise SystemExit(f"output already exists (use --force): {args.output}")
        shutil.rmtree(args.output)
    args.output.mkdir(parents=True)
    args.report.parent.mkdir(parents=True, exist_ok=True)

    for relative, source in target.items():
        destination = args.output / relative
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, destination)

    labels = ("eagler-26.3", "vanilla-26.2", "eagler-26.2")
    conflicts: list[str] = []
    missing_target: list[str] = []
    added: list[str] = []
    clean: list[str] = []
    resolved: list[str] = []
    deleted: list[str] = []
    renamed: list[dict[str, str]] = []
    ambiguous: list[dict[str, object]] = []
    reconciled: list[str] = []
    reconcile_failed: list[dict[str, str]] = []
    conceded: list[str] = []
    dropped_members: list[str] = []
    kept_members: list[str] = []
    added_members = 0
    replayed_members = 0

    target_by_name: dict[str, list[str]] = {}
    if args.map_by_basename:
        for relative in target:
            target_by_name.setdefault(Path(relative).name, []).append(relative)

    for relative in sorted(set(base) - set(patched)):
        destination = args.output / relative
        if destination.exists():
            destination.unlink()
            deleted.append(relative)

    for relative, patched_file in sorted(patched.items()):
        destination = args.output / relative
        destination.parent.mkdir(parents=True, exist_ok=True)
        if relative not in base:
            shutil.copy2(patched_file, destination)
            added.append(relative)
            continue
        target_relative = relative
        merge_base = relative
        if relative not in target:
            candidates = [] if Path(relative).name == "package-info.java" \
                else target_by_name.get(Path(relative).name, [])
            if args.map_by_basename and len(candidates) == 1:
                target_relative = candidates[0]
                destination = args.output / target_relative
                destination.parent.mkdir(parents=True, exist_ok=True)
                renamed.append({"from": relative, "to": target_relative})
            elif args.map_by_basename and len(candidates) > 1:
                ambiguous.append({"from": relative, "candidates": candidates})
                missing_target.append(relative)
                continue
            else:
                missing_target.append(relative)
                continue
        code = merge_file(target[target_relative], base[merge_base], patched_file, destination, labels)
        if args.reconcile == "members":
            outcome = reconcile_members(
                target[target_relative], base[merge_base], patched_file, destination,
                prefer=args.reconcile_prefer, removed=args.reconcile_removed,
            )
            if outcome["status"] == "merged":
                reconciled.append(relative)
                conceded.extend(outcome["conceded"])
                dropped_members.extend(outcome["dropped"])
                kept_members.extend(outcome["kept"])
                added_members += outcome["added"]
                replayed_members += outcome["patched_members"]
            elif outcome["status"] == "failed":
                reconcile_failed.append({"file": relative, "reason": outcome["reason"]})
                code = merge_file(target[target_relative], base[merge_base], patched_file,
                                  destination, labels)
        if code == 0:
            clean.append(relative)
        elif args.resolve == "markers":
            conflicts.append(relative)
        else:
            text = destination.read_text(encoding="utf-8", errors="surrogateescape")
            destination.write_text(resolve_markers(text, args.resolve), encoding="utf-8",
                                   errors="surrogateescape", newline="")
            resolved.append(relative)

    if renamed:
        replacements = {}
        for entry in renamed:
            old_fqn = entry["from"][:-len(".java")].replace("/", ".")
            new_fqn = entry["to"][:-len(".java")].replace("/", ".")
            if old_fqn != new_fqn:
                replacements[old_fqn] = new_fqn
        if replacements:
            for path in args.output.rglob("*.java"):
                text = path.read_text(encoding="utf-8", errors="surrogateescape")
                updated = text
                for old_fqn, new_fqn in replacements.items():
                    updated = updated.replace(old_fqn, new_fqn)
                if updated != text:
                    path.write_text(updated, encoding="utf-8", errors="surrogateescape", newline="")

    report = {
        "format": "eaglercraft-26.3-port-report-v1",
        "base_262": str(args.base_262),
        "patched_262": str(args.patched_262),
        "target_263": str(args.target_263),
        "output": str(args.output),
        "resolve": args.resolve,
        "reconcile": {
            "mode": args.reconcile,
            "prefer": args.reconcile_prefer,
            "removed": args.reconcile_removed,
            "files_reconciled": len(reconciled),
            "failed": reconcile_failed,
            "members_from_patched": replayed_members,
            "members_added_by_patched": added_members,
            "members_conceded_to_263": len(conceded),
            "members_dropped_with_263": len(dropped_members),
            "members_kept_after_263_removal": len(kept_members),
            "conceded": conceded[:CONCEDED_SAMPLE_LIMIT],
            "conceded_truncated": max(0, len(conceded) - CONCEDED_SAMPLE_LIMIT),
            "dropped": dropped_members[:CONCEDED_SAMPLE_LIMIT],
            "kept": kept_members[:CONCEDED_SAMPLE_LIMIT],
        },
        "counts": {
            "base_files": len(base),
            "patched_files": len(patched),
            "target_files": len(target),
            "added": len(added),
            "deleted": len(deleted),
            "merged_clean": len(clean),
            "conflicted": len(conflicts),
            "resolved": len(resolved),
            "target_missing": len(missing_target),
            "renamed": len(renamed),
            "ambiguous": len(ambiguous),
            "output_files": sum(1 for _ in args.output.rglob("*.java")),
        },
        "conflicts": conflicts,
        "resolved": resolved,
        "added": added,
        "deleted": deleted,
        "target_missing": missing_target,
        "renamed": renamed,
        "ambiguous": ambiguous,
        "clean": clean,
    }
    args.report.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"counts": report["counts"], "reconcile": {
        key: value for key, value in report["reconcile"].items()
        if key not in ("conceded", "dropped", "kept", "failed")
    }}, indent=2))
    print(f"report: {args.report}")
    if report["reconcile"]["failed"]:
        print(f"\\n{len(report['reconcile']['failed'])} file(s) could not be merged at member "
              "granularity; the plain line merge was kept for those", file=sys.stderr)
    if conflicts:
        print(f"unresolved conflicts: {len(conflicts)} (first: {conflicts[0]})", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())

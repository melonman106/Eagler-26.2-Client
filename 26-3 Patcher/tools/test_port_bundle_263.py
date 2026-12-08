#!/usr/bin/env python3
"""Checks for tools/port_bundle_263.py that need no Minecraft inputs.

Run with: python3 "26-3 Patcher/tools/test_port_bundle_263.py"
"""

from __future__ import annotations

import importlib.util
import json
import pathlib
import sys
import tempfile
import zipfile

TOOLS = pathlib.Path(__file__).resolve().parent
FAILURES: list[str] = []


def check(name: str, condition: bool, detail: str = "") -> None:
    if condition:
        print(f"PASS {name}")
        return
    FAILURES.append(name)
    print(f"FAIL {name}{f': {detail}' if detail else ''}")


def load_tool():
    spec = importlib.util.spec_from_file_location("port_bundle_263", TOOLS / "port_bundle_263.py")
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(module)
    return module


def write(path: pathlib.Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")


def read_tree(root: pathlib.Path) -> dict[str, str]:
    return {
        path.relative_to(root).as_posix(): path.read_text(encoding="utf-8")
        for path in sorted(root.rglob("*.java"))
    }


def main() -> int:
    bundle = load_tool()
    with tempfile.TemporaryDirectory() as temporary:
        root = pathlib.Path(temporary)
        base = root / "base"
        final = root / "final"
        write(base / "net" / "Example.java", "class Example { int a; }\n")
        write(base / "net" / "Gone.java", "class Gone {}\n")
        write(base / "net" / "Same.java", "class Same {}\n")
        write(final / "net" / "Example.java", "class Example { int a; int b; }\n")
        write(final / "net" / "Same.java", "class Same {}\n")
        write(final / "net" / "Added.java", "class Added {}\n")

        archive = root / "bundle.zip"
        created = bundle.create_bundle(base, final, archive)
        check("create: archive exists", archive.is_file())
        check("create: two changed files", created["entries"] == 2, json.dumps(created))
        check("create: one deletion", created["deleted"] == 1, json.dumps(created))
        with zipfile.ZipFile(archive) as zipped:
            manifest = json.loads(zipped.read("manifest.json"))
            check("create: format recorded", manifest["format"] == bundle.FORMAT)
            check("create: deleted path listed", manifest["deleted"] == ["net/Gone.java"])
            check(
                "create: entries are sorted",
                [entry["path"] for entry in manifest["entries"]]
                == ["net/Added.java", "net/Example.java"],
            )

        second = root / "bundle2.zip"
        bundle.create_bundle(base, final, second)
        check(
            "create: deterministic",
            bundle.sha256_file(archive) == bundle.sha256_file(second),
        )

        target = root / "target"
        for path in base.rglob("*.java"):
            write(target / path.relative_to(base), path.read_text(encoding="utf-8"))
        applied = bundle.apply_bundle(archive, target)
        check("apply: reports two writes", applied["written"] == 2, json.dumps(applied))
        check("apply: reports one removal", applied["removed"] == 1, json.dumps(applied))
        check("apply: target equals final", read_tree(target) == read_tree(final))

        try:
            bundle.apply_bundle(archive, target, "0" * 64)
            check("apply: rejects a wrong pinned digest", False)
        except bundle.BundleError as error:
            check("apply: rejects a wrong pinned digest", "not the pinned" in str(error))

        corrupt = root / "corrupt.zip"
        with zipfile.ZipFile(archive) as source, zipfile.ZipFile(
            corrupt, "w", compression=zipfile.ZIP_DEFLATED
        ) as destination:
            for name in source.namelist():
                destination.writestr(name, source.read(name))
        with zipfile.ZipFile(corrupt) as zipped:
            manifest = json.loads(zipped.read("manifest.json"))
        manifest["entries"][0]["sha256"] = "1" * 64
        with zipfile.ZipFile(corrupt, "w", compression=zipfile.ZIP_DEFLATED) as zipped:
            zipped.writestr("manifest.json", json.dumps(manifest) + "\n")
            with zipfile.ZipFile(archive) as source:
                for name in source.namelist():
                    if name != "manifest.json":
                        zipped.writestr(name, source.read(name))
        untouched = root / "untouched"
        for path in base.rglob("*.java"):
            write(untouched / path.relative_to(base), path.read_text(encoding="utf-8"))
        before = read_tree(untouched)
        try:
            bundle.apply_bundle(corrupt, untouched)
            check("apply: rejects a digest mismatch", False)
        except bundle.BundleError as error:
            check("apply: rejects a digest mismatch", "size/SHA-256" in str(error))
        check("apply: a rejected bundle writes nothing", read_tree(untouched) == before)

        traversal = root / "traversal.zip"
        with zipfile.ZipFile(traversal, "w", compression=zipfile.ZIP_DEFLATED) as zipped:
            zipped.writestr(
                "manifest.json",
                json.dumps(
                    {
                        "format": bundle.FORMAT,
                        "base": {"files": 1},
                        "final": {"files": 1},
                        "entries": [{"path": "../Escape.java", "size": 1, "sha256": "0" * 64}],
                        "deleted": [],
                    }
                ),
            )
        try:
            bundle.apply_bundle(traversal, untouched)
            check("apply: rejects path traversal", False)
        except bundle.BundleError as error:
            check("apply: rejects path traversal", "unsafe" in str(error))

    if FAILURES:
        print(f"\n{len(FAILURES)} check(s) failed: {', '.join(FAILURES)}")
        return 1
    print("\nall port-bundle checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())

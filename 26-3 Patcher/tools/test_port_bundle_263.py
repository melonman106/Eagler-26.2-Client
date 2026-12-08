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


def copy_tree(source: pathlib.Path, destination: pathlib.Path) -> None:
    for path in source.rglob("*.java"):
        write(destination / path.relative_to(source), path.read_text(encoding="utf-8"))


def rewrite_zip(archive: pathlib.Path, manifest: dict) -> None:
    """Replace just the manifest, keeping the payload entries untouched."""
    with zipfile.ZipFile(archive) as source:
        payloads = {
            name: source.read(name)
            for name in source.namelist()
            if name != "manifest.json"
        }
    with zipfile.ZipFile(archive, "w", compression=zipfile.ZIP_DEFLATED) as bundle:
        bundle.writestr("manifest.json", json.dumps(manifest) + "\n")
        for name, data in payloads.items():
            bundle.writestr(name, data)


def manifest_of(archive: pathlib.Path) -> dict:
    with zipfile.ZipFile(archive) as bundle:
        return json.loads(bundle.read("manifest.json"))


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
        manifest = manifest_of(archive)
        check("create: v2 format recorded", manifest["format"] == bundle.FORMAT)
        check(
            "create: deleted path lists its base hash",
            manifest["deleted"][0]["path"] == "net/Gone.java"
            and len(manifest["deleted"][0]["base_sha256"] or "") == 64,
        )
        check(
            "create: entries are sorted",
            [entry["path"] for entry in manifest["entries"]]
            == ["net/Added.java", "net/Example.java"],
        )
        changed = {entry["path"]: entry for entry in manifest["entries"]}
        check("create: modified file records its base hash", changed["net/Example.java"]["base_sha256"] is not None)
        check("create: added file has no base hash", changed["net/Added.java"]["base_sha256"] is None)

        second = root / "bundle2.zip"
        bundle.create_bundle(base, final, second)
        check(
            "create: deterministic",
            bundle.sha256_file(archive) == bundle.sha256_file(second),
        )

        target = root / "target"
        copy_tree(base, target)
        applied = bundle.apply_bundle(archive, target)
        check("apply: reports two writes", applied["written"] == 2, json.dumps(applied))
        check("apply: reports one removal", applied["removed"] == 1, json.dumps(applied))
        check("apply: target equals final", read_tree(target) == read_tree(final))

        try:
            bundle.apply_bundle(archive, target, "0" * 64)
            check("apply: rejects a wrong pinned digest", False)
        except bundle.BundleError as error:
            check("apply: rejects a wrong pinned digest", "not the pinned" in str(error))

        manifest = manifest_of(archive)
        manifest["entries"][0]["sha256"] = "1" * 64
        rewrite_zip(archive, manifest)
        untouched = root / "untouched"
        copy_tree(base, untouched)
        before = read_tree(untouched)
        try:
            bundle.apply_bundle(archive, untouched)
            check("apply: rejects a payload digest mismatch", False)
        except bundle.BundleError as error:
            check("apply: rejects a payload digest mismatch", "does not match" in str(error))
        check("apply: a rejected bundle writes nothing", read_tree(untouched) == before)

        # Re-create a good bundle for the base-drift and symlink checks.
        bundle.create_bundle(base, final, archive)
        drifted = root / "drifted"
        copy_tree(base, drifted)
        write(drifted / "net" / "Example.java", "class Example { int drifted; }\n")
        before = read_tree(drifted)
        try:
            bundle.apply_bundle(archive, drifted)
            check("apply: refuses a drifted base tree", False)
        except bundle.BundleError as error:
            check("apply: refuses a drifted base tree", "not the replay" in str(error))
        check("apply: a drifted base is left alone", read_tree(drifted) == before)

        missing = root / "missing"
        copy_tree(base, missing)
        (missing / "net" / "Gone.java").unlink()
        try:
            bundle.apply_bundle(archive, missing)
            check("apply: refuses a missing base file", False)
        except bundle.BundleError as error:
            check("apply: refuses a missing base file", "is missing" in str(error))

        linked = root / "linked"
        copy_tree(base, linked)
        link = linked / "net" / "Example.java"
        link.unlink()
        link.symlink_to(root / "elsewhere.java")
        try:
            bundle.apply_bundle(archive, linked)
            check("apply: refuses a symlinked destination", False)
        except bundle.BundleError as error:
            check("apply: refuses a symlinked destination", "symlink" in str(error))

        local = root / "local"
        copy_tree(base, local)
        write(local / "net" / "Added.java", "class Local {}\n")
        try:
            bundle.apply_bundle(archive, local)
            check("apply: refuses to replace a file absent from the base", False)
        except bundle.BundleError as error:
            check("apply: refuses to replace a file absent from the base", "already exists" in str(error))

        outside = root / "outside"
        write(outside / "Gone.java", "class Gone {}\n")
        write(outside / "Same.java", "class Same {}\n")
        linked_parent = root / "linked-parent"
        linked_parent.mkdir()
        (linked_parent / "net").symlink_to(outside, target_is_directory=True)
        try:
            bundle.apply_bundle(archive, linked_parent)
            check("apply: refuses a deletion through a symlinked directory", False)
        except bundle.BundleError as error:
            check("apply: refuses a deletion through a symlinked directory", "symlink" in str(error))
        check("apply: the outside file survives", (outside / "Gone.java").is_file())

        for label, manifest in (
            ("entry", {"format": bundle.FORMAT, "entries": ["not-an-object"], "deleted": []}),
            ("deleted entry", {"format": bundle.FORMAT, "entries": [], "deleted": [1]}),
        ):
            broken = root / "broken.zip"
            with zipfile.ZipFile(broken, "w", compression=zipfile.ZIP_DEFLATED) as zipped:
                zipped.writestr("manifest.json", json.dumps(manifest))
            try:
                bundle.apply_bundle(broken, untouched)
                check(f"apply: rejects a non-object {label}", False)
            except bundle.BundleError as error:
                check(f"apply: rejects a non-object {label}", "non-object" in str(error))
            except AttributeError:
                check(f"apply: rejects a non-object {label}", False, "raised AttributeError")

        traversal = root / "traversal.zip"
        with zipfile.ZipFile(traversal, "w", compression=zipfile.ZIP_DEFLATED) as zipped:
            zipped.writestr(
                "manifest.json",
                json.dumps(
                    {
                        "format": bundle.FORMAT,
                        "base": {"files": 1},
                        "final": {"files": 1},
                        "entries": [
                            {
                                "path": "../Escape.java",
                                "size": 1,
                                "sha256": "0" * 64,
                                "base_size": None,
                                "base_sha256": None,
                            }
                        ],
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

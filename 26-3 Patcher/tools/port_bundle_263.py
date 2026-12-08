#!/usr/bin/env python3
"""Create or apply an external 26.3 port bundle.

The 26.2 → 26.3 replay cannot be released as a source patch set inside this
repository (see ``PORT-26.3-STATUS.md``), for the same reason the accepted 26.2
bundle is a release input: it carries Minecraft source text. A 26.3 port is
therefore kept as an external, hash-pinned bundle, exactly like the 26.2 one.
This tool is the only part that lives here; it never generates source, it only
packages or unpacks a tree it is pointed at.

Bundle layout (a zip):

    manifest.json
    files/<relative path>        one entry per added or modified Java file

``manifest.json`` records the format, the base/final Java file counts and, for
every entry, the relative path, byte size, SHA-256, and the base file's size and
SHA-256 (or nulls when the file is new). Deleted files are listed with the base
size and SHA-256 of the file they remove. Creation is deterministic: sorted
entries, fixed timestamps, fixed compression settings.

``apply`` verifies the archive identity, every payload digest **and the base
tree** before it writes anything: a bundle made from replay A refuses replay B,
so a drifted merge cannot be silently half-overwritten. Writes are per-file
atomic (temporary file + rename), and symlinked destinations are refused.

Usage::

    python3 port_bundle_263.py create \
        --base /tmp/work/merged-java \
        --final /tmp/work/fixed-java \
        --archive /tmp/port-26.3-bundle.zip

    python3 port_bundle_263.py apply \
        --archive /tmp/port-26.3-bundle.zip \
        --tree /tmp/work/game/src/main/java \
        --expect-sha256 <hex>

Exit codes: 0 on success, 2 on a bad input, a drifted base, or a bundle that
does not verify.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
import zipfile
from pathlib import Path

FORMAT = "eaglercraft-26.3-port-bundle-v2"
MANIFEST = "manifest.json"
PREFIX = "files/"


class BundleError(Exception):
    """The bundle or one of its inputs cannot be used."""


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def java_files(root: Path) -> dict[str, bytes]:
    """Read every Java file under `root`, keyed by its relative path."""
    if not root.is_dir():
        raise BundleError(f"{root} is not a directory")
    files: dict[str, bytes] = {}
    for path in sorted(root.rglob("*.java")):
        if not path.is_file():
            continue
        relative = path.relative_to(root).as_posix()
        files[relative] = path.read_bytes()
    return files


def safe_relative(name: str) -> str:
    """Reject absolute paths, parent traversal, and non-Java entries."""
    candidate = Path(name)
    if candidate.is_absolute() or ".." in candidate.parts or not name.endswith(".java"):
        raise BundleError(f"refusing unsafe bundle path: {name!r}")
    if candidate.as_posix() != name:
        raise BundleError(f"refusing non-canonical bundle path: {name!r}")
    return candidate.as_posix()


def base_record(data: bytes | None) -> dict:
    if data is None:
        return {"base_size": None, "base_sha256": None}
    return {"base_size": len(data), "base_sha256": sha256_bytes(data)}


def create_bundle(base: Path, final: Path, archive: Path) -> dict:
    base_files = java_files(base)
    final_files = java_files(final)
    if not final_files:
        raise BundleError(f"{final} has no Java files")
    entries: list[dict] = []
    for relative, data in final_files.items():
        old = base_files.get(relative)
        if old == data:
            continue
        entry = {"path": relative, "size": len(data), "sha256": sha256_bytes(data)}
        entry.update(base_record(old))
        entries.append(entry)
    deleted = []
    for relative in sorted(set(base_files) - set(final_files)):
        record = {"path": relative}
        record.update(base_record(base_files[relative]))
        deleted.append(record)
    manifest = {
        "format": FORMAT,
        "base": {"files": len(base_files)},
        "final": {"files": len(final_files)},
        "entries": entries,
        "deleted": deleted,
    }
    archive.parent.mkdir(parents=True, exist_ok=True)
    temporary = archive.with_name(archive.name + ".tmp")
    with zipfile.ZipFile(temporary, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as bundle:
        info = zipfile.ZipInfo(MANIFEST, date_time=(1980, 1, 1, 0, 0, 0))
        info.compress_type = zipfile.ZIP_DEFLATED
        info.external_attr = 0o644 << 16
        bundle.writestr(info, json.dumps(manifest, indent=2, sort_keys=True) + "\n")
        for entry in entries:
            item = zipfile.ZipInfo(PREFIX + entry["path"], date_time=(1980, 1, 1, 0, 0, 0))
            item.compress_type = zipfile.ZIP_DEFLATED
            item.external_attr = 0o644 << 16
            bundle.writestr(item, final_files[entry["path"]])
    temporary.replace(archive)
    return {
        "archive": str(archive),
        "sha256": sha256_file(archive),
        "entries": len(entries),
        "deleted": len(deleted),
        "base_files": len(base_files),
        "final_files": len(final_files),
    }


def read_manifest(bundle: zipfile.ZipFile) -> dict:
    try:
        manifest = json.loads(bundle.read(MANIFEST).decode("utf-8"))
    except KeyError as error:
        raise BundleError(f"the bundle has no {MANIFEST}") from error
    except (UnicodeDecodeError, json.JSONDecodeError) as error:
        raise BundleError(f"the bundle manifest is not valid JSON: {error}") from error
    if manifest.get("format") != FORMAT:
        raise BundleError(
            f"unsupported bundle format {manifest.get('format')!r}; expected {FORMAT!r}"
        )
    return manifest


def check_base(tree: Path, entry: dict, label: str) -> None:
    """Refuse to apply to a tree that is not the replay the bundle was made from."""
    expected = entry.get("base_sha256")
    current = tree / safe_relative(label)
    if expected is None:
        # An addition: the replay did not have this file. Refuse to silently
        # replace a different local file that already sits at the path.
        if current.exists():
            raise BundleError(
                f"the base tree is not the replay this bundle expects: {label} already exists"
            )
        return
    if not current.is_file():
        raise BundleError(
            f"the base tree is not the replay this bundle expects: {label} is missing"
        )
    if current.stat().st_size != entry.get("base_size") or sha256_file(current) != expected:
        raise BundleError(
            f"the base tree is not the replay this bundle expects: {label} has different content"
        )


def resolved_inside(tree: Path, relative: str) -> Path:
    """Return the destination, refusing symlinks that leave the tree."""
    destination = tree / relative
    root = tree.resolve()
    for parent in [destination, *destination.parents]:
        if parent == tree:
            break
        if parent.is_symlink():
            raise BundleError(f"refusing to write through a symlink: {parent}")
    if destination.is_symlink():
        raise BundleError(f"refusing to replace a symlink: {destination}")
    try:
        destination.resolve().relative_to(root)
    except ValueError as error:
        raise BundleError(f"refusing to write outside the tree: {destination}") from error
    return destination


def tree_digest(tree: Path) -> str:
    """SHA-256 over every Java path and its content, sorted by path."""
    digest = hashlib.sha256()
    for path in sorted(tree.rglob("*.java")):
        if not path.is_file():
            continue
        digest.update(path.relative_to(tree).as_posix().encode("utf-8"))
        digest.update(b"\0")
        digest.update(sha256_file(path).encode("ascii"))
        digest.update(b"\n")
    return digest.hexdigest()


def write_atomic(destination: Path, data: bytes) -> None:
    destination.parent.mkdir(parents=True, exist_ok=True)
    temporary = destination.with_name(destination.name + ".port-bundle-tmp")
    try:
        temporary.write_bytes(data)
        os.replace(temporary, destination)
    finally:
        if temporary.exists():
            temporary.unlink()


def apply_bundle(archive: Path, tree: Path, expect_sha256: str | None = None) -> dict:
    if not archive.is_file():
        raise BundleError(f"the port bundle does not exist: {archive}")
    if not tree.is_dir():
        raise BundleError(f"the tree to patch does not exist: {tree}")
    digest = sha256_file(archive)
    if expect_sha256 is not None and digest != expect_sha256.lower():
        raise BundleError(
            f"{archive} has SHA-256 {digest}, not the pinned {expect_sha256.lower()}"
        )
    with zipfile.ZipFile(archive) as bundle:
        manifest = read_manifest(bundle)
        entries = manifest.get("entries")
        deleted = manifest.get("deleted", [])
        if not isinstance(entries, list) or not isinstance(deleted, list):
            raise BundleError("the bundle manifest has no valid entry list")
        for entry in entries:
            if not isinstance(entry, dict):
                raise BundleError("the bundle manifest has a non-object entry")
        for entry in deleted:
            if not isinstance(entry, dict):
                raise BundleError("the bundle manifest has a non-object deleted entry")
        # Verify every payload and the whole base tree before touching anything,
        # so a corrupt bundle or a drifted replay cannot leave a mixed tree.
        payloads: list[tuple[str, bytes]] = []
        for entry in entries:
            relative = safe_relative(str(entry.get("path", "")))
            resolved_inside(tree, relative)
            check_base(tree, entry, relative)
            try:
                data = bundle.read(PREFIX + relative)
            except KeyError as error:
                raise BundleError(f"the bundle is missing {relative}") from error
            if len(data) != entry.get("size") or sha256_bytes(data) != entry.get("sha256"):
                raise BundleError(f"{relative} does not match its manifest size/SHA-256")
            payloads.append((relative, data))
        removals: list[str] = []
        for entry in deleted:
            relative = safe_relative(str(entry.get("path", "")))
            resolved_inside(tree, relative)
            check_base(tree, entry, relative)
            removals.append(relative)
        for relative, data in payloads:
            write_atomic(tree / relative, data)
        removed = 0
        for relative in removals:
            target = tree / relative
            if target.is_file():
                target.unlink()
                removed += 1
    return {
        "archive": str(archive),
        "sha256": digest,
        "written": len(payloads),
        "removed": removed,
        "entries": len(entries),
        "deleted": len(deleted),
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    subparsers = parser.add_subparsers(dest="command", required=True)

    create = subparsers.add_parser("create", help="package the difference between two Java trees")
    create.add_argument("--base", required=True, type=Path, help="tree the bundle is a change from")
    create.add_argument("--final", required=True, type=Path, help="tree the bundle produces")
    create.add_argument("--archive", required=True, type=Path, help="zip to write")

    apply = subparsers.add_parser("apply", help="apply a bundle to a Java tree")
    apply.add_argument("--archive", required=True, type=Path)
    apply.add_argument("--tree", required=True, type=Path)
    apply.add_argument("--expect-sha256", help="refuse the archive unless it has this SHA-256")

    args = parser.parse_args()
    try:
        if args.command == "create":
            result = create_bundle(args.base, args.final, args.archive)
        else:
            result = apply_bundle(args.archive, args.tree, args.expect_sha256)
    except BundleError as error:
        print(f"ERROR: {error}", file=sys.stderr)
        return 2
    print(json.dumps(result, indent=2, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main())

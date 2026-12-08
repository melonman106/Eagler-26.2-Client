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
every entry, the relative path, byte size and SHA-256. Deleted files are listed
by path (their content is not needed). Creation is deterministic: sorted
entries, fixed timestamps, fixed compression settings.

Usage::

    python3 port_bundle_263.py create \
        --base /tmp/work/merged-java \
        --final /tmp/work/fixed-java \
        --archive /tmp/port-26.3-bundle.zip

    python3 port_bundle_263.py apply \
        --archive /tmp/port-26.3-bundle.zip \
        --tree /tmp/work/game/src/main/java \
        --expect-sha256 <hex>

Exit codes: 0 on success, 2 on a bad input or a bundle that does not verify.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
import zipfile
from pathlib import Path

FORMAT = "eaglercraft-26.3-port-bundle-v1"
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
    return candidate.as_posix()


def create_bundle(base: Path, final: Path, archive: Path) -> dict:
    base_files = java_files(base)
    final_files = java_files(final)
    entries: list[dict] = []
    for relative, data in final_files.items():
        if base_files.get(relative) == data:
            continue
        entries.append({"path": relative, "size": len(data), "sha256": sha256_bytes(data)})
    deleted = sorted(set(base_files) - set(final_files))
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
    written = 0
    with zipfile.ZipFile(archive) as bundle:
        manifest = read_manifest(bundle)
        entries = manifest.get("entries")
        deleted = manifest.get("deleted", [])
        if not isinstance(entries, list) or not isinstance(deleted, list):
            raise BundleError("the bundle manifest has no valid entry list")
        # Verify every entry before touching the tree, so a corrupt bundle
        # cannot leave a half-patched source tree behind.
        payloads: list[tuple[str, bytes]] = []
        for entry in entries:
            relative = safe_relative(str(entry.get("path", "")))
            try:
                data = bundle.read(PREFIX + relative)
            except KeyError as error:
                raise BundleError(f"the bundle is missing {relative}") from error
            if len(data) != entry.get("size") or sha256_bytes(data) != entry.get("sha256"):
                raise BundleError(f"{relative} does not match its manifest size/SHA-256")
            payloads.append((relative, data))
        for relative in deleted:
            safe_relative(str(relative))
        for relative, data in payloads:
            destination = tree / relative
            destination.parent.mkdir(parents=True, exist_ok=True)
            destination.write_bytes(data)
            written += 1
        removed = 0
        for relative in deleted:
            target = tree / relative
            if target.is_file():
                target.unlink()
                removed += 1
    return {
        "archive": str(archive),
        "sha256": digest,
        "written": written,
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

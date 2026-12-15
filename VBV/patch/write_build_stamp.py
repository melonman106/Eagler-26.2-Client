#!/usr/bin/env python3
"""Write vbv-build.txt into a built web folder.

The launcher reads this file with ``cache: "no-store"`` and shows a Reload bar when it does not match
the stamp built into the page. The single-file client has no folder beside it, so this file matters
for the split website only.
"""
from pathlib import Path
import sys

import build_stamp

if len(sys.argv) < 2:
    raise SystemExit("usage: write_build_stamp.py <web folder>")

folder = Path(sys.argv[1]).resolve()
if not folder.is_dir():
    raise SystemExit(f"::error::build stamp: {folder} is not a folder")

(folder / "vbv-build.txt").write_text(build_stamp.stamp() + "\n", encoding="utf-8")
print(f"Build stamp: {build_stamp.stamp()} (built {build_stamp.built()})")

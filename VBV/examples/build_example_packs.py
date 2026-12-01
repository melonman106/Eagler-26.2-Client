#!/usr/bin/env python3
"""Builds the example resource packs in VBV/examples/packs into .zip files.

    python3 VBV/examples/build_example_packs.py [output-folder]

The text files come from the folders next to this script; the pictures (textures and pack icons) are drawn here, so no
binary files live in the repository. Import the zips from "Options -> Resource Packs -> Import Pack...".
"""
import struct
import sys
import zipfile
import zlib
from pathlib import Path

HERE = Path(__file__).resolve().parent
SIZE = 16


def png(pixels):
    height = len(pixels)
    width = len(pixels[0])
    raw = bytearray()
    for row in pixels:
        raw.append(0)
        for pixel in row:
            raw.extend(pixel if pixel else (0, 0, 0, 0))

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    header = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(bytes(raw), 9)) + chunk(b"IEND", b"")


def shade(colour, factor):
    return tuple(max(0, min(255, int(round(channel * factor)))) for channel in colour[:3]) + (255,)


def gem(base, scale=1):
    """A 16x16 rhombus: dark outline, a lighter upper-left facet, a darker lower half."""
    outline, light, lower = shade(base, 0.35), shade(base, 1.45), shade(base, 0.8)
    pixels = []
    for y in range(SIZE):
        row = []
        for x in range(SIZE):
            distance = abs(x - 7.5) + abs(y - 7.5)
            if distance > 7.0:
                row.append(None)
            elif distance > 6.0:
                row.append(outline)
            elif x < 8 and y < 8 and distance < 4.5:
                row.append(light)
            elif y >= 8:
                row.append(lower)
            else:
                row.append(base)
        pixels.append(row)
    if scale > 1:
        pixels = [[pixel for pixel in row for _ in range(scale)] for row in pixels for _ in range(scale)]
    return png(pixels)


RED = (214, 40, 62, 255)
BLUE = (60, 110, 230, 255)
PURPLE = (150, 90, 220, 255)

EXTRA_FILES = {
    "respackopts_demo": {
        "pack.png": gem(PURPLE, 4),
        "assets/minecraft/textures/item/diamond.png": gem(RED),
        "assets/minecraft/textures/item/emerald.png": gem(BLUE),
        "assets/minecraft/textures/item/emerald_red.png": gem(RED),
        "assets/minecraft/textures/item/gold_ingot.png": gem(PURPLE),
    },
}


def build(pack_id, out_dir):
    source = HERE / "packs" / pack_id
    target = out_dir / f"{pack_id}.zip"
    with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as archive:
        for path in sorted(source.rglob("*")):
            if path.is_file():
                archive.write(path, path.relative_to(source).as_posix())
        for name, data in sorted(EXTRA_FILES[pack_id].items()):
            archive.writestr(name, data)
    return target


def main():
    out_dir = Path(sys.argv[1]) if len(sys.argv) > 1 else HERE / "dist"
    out_dir.mkdir(parents=True, exist_ok=True)
    for pack_id in sorted(EXTRA_FILES):
        print("built", build(pack_id, out_dir))


if __name__ == "__main__":
    main()

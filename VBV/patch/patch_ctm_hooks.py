#!/usr/bin/env python3
"""OptiFine / MCPatcher connected textures (standard 47-tile CTM) in resource packs.

Three hooks, all installed or none:

  1. SpriteLoader.loadAndStitch - appends the pack's CTM tile PNGs to the block atlas.
  2. TextureAtlas.upload       - resolves those tile sprites once the atlas is stitched.
  3. ModelBlockRenderer.putQuadWithTint - picks the tile for a full block face from its eight
     neighbours and remaps the quad's atlas UVs into that tile's sprite.

The rules and the 47-tile table live in VBVCtm / VBVCtmCore. With no CTM files in any pack the
only cost is one listResources call per block-atlas reload; with Connected Textures switched off
in Modded Settings the hooks do nothing. Every anchor must match exactly once, or the script
aborts before writing anything; a second run is a no-op.
"""
from pathlib import Path
import sys

MARKER = "VBV_CTM"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

JAVA = Path(sys.argv[1]).resolve() / "game" / "src" / "main" / "java"

SPRITE_LOADER_ANCHOR = (
    "            .thenCompose(sprites -> runSpriteSuppliers(spriteResourceLoader, "
    "(List<SpriteSource.Loader>)sprites, taskExecutor))\n"
)
SPRITE_LOADER_HOOK = (
    "            // VBV_CTM: add the pack's connected-texture tiles to the block atlas\n"
    "            .thenApply(sprites -> com.melonman106.vbvclient.VBVCtm.addTiles(this.location, manager, sprites))\n"
    "            .thenCompose(sprites -> runSpriteSuppliers(spriteResourceLoader, "
    "(List<SpriteSource.Loader>)sprites, taskExecutor))\n"
)

ATLAS_ANCHOR = "      this.texturesByName = Map.copyOf(preparations.regions());\n"
ATLAS_HOOK = (
    "      this.texturesByName = Map.copyOf(preparations.regions());\n"
    "      // VBV_CTM: resolve connected-texture tiles now that the block atlas has been stitched\n"
    "      com.melonman106.vbvclient.VBVCtm.acceptAtlas(this.location, this.texturesByName);\n"
)

RENDERER_ANCHOR = "      int tintIndex = quad.materialInfo().tintIndex();\n"
RENDERER_HOOK = (
    "      // VBV_CTM: a connected-texture rule may replace this full block face's sprite.\n"
    "      // The quad parameter is final, so the replacement goes into a local that the upload below uses.\n"
    "      BakedQuad vbvQuad = com.melonman106.vbvclient.VBVCtm.quad(quad, state, level, pos);\n"
    "      int tintIndex = vbvQuad.materialInfo().tintIndex();\n"
)
RENDERER_OUTPUT_ANCHOR = "      output.put(x, y, z, quad, this.quadInstance);\n"
RENDERER_OUTPUT_HOOK = "      output.put(x, y, z, vbvQuad, this.quadInstance);\n"

EDITS = [
    (
        "net/minecraft/client/renderer/texture/SpriteLoader.java",
        SPRITE_LOADER_ANCHOR,
        SPRITE_LOADER_HOOK,
        "block atlas tile sprites",
    ),
    (
        "net/minecraft/client/renderer/texture/TextureAtlas.java",
        ATLAS_ANCHOR,
        ATLAS_HOOK,
        "atlas upload",
    ),
    (
        "net/minecraft/client/renderer/block/ModelBlockRenderer.java",
        RENDERER_ANCHOR,
        RENDERER_HOOK,
        "face renderer",
    ),
    (
        "net/minecraft/client/renderer/block/ModelBlockRenderer.java",
        RENDERER_OUTPUT_ANCHOR,
        RENDERER_OUTPUT_HOOK,
        "face renderer output",
    ),
]

files = {}
for rel, anchor, replacement, label in EDITS:
    path = JAVA / rel
    if not path.is_file():
        raise SystemExit(f"::error::{rel} is missing")
    if rel not in files:
        files[rel] = path.read_text(encoding="utf-8")

already = [rel for rel, text in files.items() if MARKER in text]
if already and len(already) == len(files):
    print("[VBV CTM] hooks already present")
    raise SystemExit(0)
if already:
    raise SystemExit(
        "::error::VBV CTM hooks are partly applied (" + ", ".join(sorted(already)) + "); refusing to continue"
    )

for rel, anchor, replacement, label in EDITS:
    count = files[rel].count(anchor)
    if count != 1:
        raise SystemExit(f"::error::VBV CTM hook '{label}' anchor matched {count} time(s) in {rel}; expected exactly 1")

pending = {}
for rel, anchor, replacement, label in EDITS:
    text = pending.get(rel, files[rel])
    pending[rel] = text.replace(anchor, replacement, 1)

for rel, text in pending.items():
    (JAVA / rel).write_text(text, encoding="utf-8")
print(f"[VBV CTM] installed {len(EDITS)} hooks in {len(pending)} files")

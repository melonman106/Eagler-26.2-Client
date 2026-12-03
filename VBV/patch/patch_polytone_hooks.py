#!/usr/bin/env python3
"""Polytone resource-pack colours: block colormaps, biome colours and map colours.

Nine edits in four files, all installed or none:

  1. ModelBlockRenderer.computeTintColor (twice) - a block modifier's colormap replaces the tint
     for a tinted quad, including blocks with no vanilla tint source.
  2. BiomeColors.getAverageGrassColor / Foliage / DryFoliage / Water - colors.json biome_colors
     can replace the four global biome colour functions.
  3. Biome.vbvDownfall - a tiny accessor for the climate downfall, which colormap samplers need
     and Biome keeps private.
  4. Biome.getWaterColor - the water's own biome colour, which is asked for by biome without a
     position.
  5. EntityRenderDispatcher.onResourceManagerReload - rescans the selected packs.

The parsers, samplers and the scan live in VBVPolytoneCore / VBVPolytone. With no Polytone files
in any pack every hook returns the vanilla colour; with the Mods switch off they do nothing at
all. Every anchor must match exactly once, or the script aborts before writing anything; a second
run is a no-op. The anchors were checked against the pinned U2 workspace commit in
02-compile-eagler-vbv.yml.
"""
from pathlib import Path
import sys

MARKER = "VBV_POLYTONE"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

JAVA = Path(sys.argv[1]).resolve() / "game" / "src" / "main" / "java"
CLIENT = "net/minecraft/client"
VBV = "com.melonman106.vbvclient.VBVPolytone"

RENDERER = f"{CLIENT}/renderer/block/ModelBlockRenderer.java"
RENDERER_MISSING_ANCHOR = (
    "      if (tintIndex >= this.tintSources.size()) {\n"
    "         return -1;\n"
    "      } else {\n"
)
RENDERER_MISSING_HOOK = (
    "      if (tintIndex >= this.tintSources.size()) {\n"
    "         // VBV_POLYTONE: a block modifier may give this tint index a colormap even when the\n"
    "         // block has no vanilla tint source for it. Keep the real index: compound colormaps\n"
    "         // use it to choose the texture, and passing -1 would only use the whole-face entry.\n"
    f"         return {VBV}.tint(level, state, pos, tintIndex, -1);\n"
    "      } else {\n"
)

RENDERER_TINT_ANCHOR = (
    "            int computedTintValue = tintSource.colorInWorld(state, level, pos);\n"
    "            this.computedTintValues.set(tintIndex, computedTintValue);\n"
    "            return computedTintValue;\n"
)
RENDERER_TINT_HOOK = (
    "            int computedTintValue = tintSource.colorInWorld(state, level, pos);\n"
    "            // VBV_POLYTONE: a pack colormap replaces this face's tint when the block matches.\n"
    f"            computedTintValue = {VBV}.tint(level, state, pos, tintIndex, computedTintValue);\n"
    "            this.computedTintValues.set(tintIndex, computedTintValue);\n"
    "            return computedTintValue;\n"
)

BIOME_COLORS = f"{CLIENT}/renderer/BiomeColors.java"
BIOME_EDITS = [
    (
        "      return getAverageColor(level, pos, GRASS_COLOR_RESOLVER);\n",
        "      // VBV_POLYTONE: colors.json biome_colors may replace the grass function.\n"
        f"      return {VBV}.grassColor(level, pos, getAverageColor(level, pos, GRASS_COLOR_RESOLVER));\n",
        "grass colour",
    ),
    (
        "      return getAverageColor(level, pos, FOLIAGE_COLOR_RESOLVER);\n",
        "      // VBV_POLYTONE: colors.json biome_colors may replace the foliage function.\n"
        f"      return {VBV}.foliageColor(level, pos, getAverageColor(level, pos, FOLIAGE_COLOR_RESOLVER));\n",
        "foliage colour",
    ),
    (
        "      return getAverageColor(level, pos, DRY_FOLIAGE_COLOR_RESOLVER);\n",
        "      // VBV_POLYTONE: colors.json biome_colors may replace the dry foliage function.\n"
        f"      return {VBV}.dryFoliageColor(level, pos, getAverageColor(level, pos, DRY_FOLIAGE_COLOR_RESOLVER));\n",
        "dry foliage colour",
    ),
    (
        "      return getAverageColor(level, pos, WATER_COLOR_RESOLVER);\n",
        "      // VBV_POLYTONE: colors.json biome_colors may replace the water function.\n"
        f"      return {VBV}.waterColor(level, pos, getAverageColor(level, pos, WATER_COLOR_RESOLVER));\n",
        "water colour",
    ),
]

BIOME = "net/minecraft/world/level/biome/Biome.java"
BIOME_DOWNFALL_ANCHOR = (
    "   public float getBaseTemperature() {\n"
    "      return this.climateSettings.temperature;\n"
    "   }\n"
)
BIOME_DOWNFALL_HOOK = (
    "   // VBV_POLYTONE: colormap samplers read the biome's downfall, which vanilla keeps private.\n"
    "   public float vbvDownfall() {\n"
    "      return this.climateSettings.downfall;\n"
    "   }\n"
    "\n"
    "   public float getBaseTemperature() {\n"
    "      return this.climateSettings.temperature;\n"
    "   }\n"
)

BIOME_WATER_ANCHOR = (
    "   public int getWaterColor() {\n"
    "      return this.specialEffects.waterColor();\n"
    "   }\n"
)
BIOME_WATER_HOOK = (
    "   public int getWaterColor() {\n"
    "      // VBV_POLYTONE: a temp/downfall water colormap may replace the biome's water colour.\n"
    f"      return {VBV}.waterBiomeColor(this, this.specialEffects.waterColor());\n"
    "   }\n"
)

RELOAD = (
    f"{CLIENT}/renderer/entity/EntityRenderDispatcher.java",
    "   public void onResourceManagerReload(final ResourceManager resourceManager) {\n",
    "   public void onResourceManagerReload(final ResourceManager resourceManager) {\n"
    "      // VBV_POLYTONE: rescan the selected packs for block and biome colormaps\n"
    f"      {VBV}.reload(resourceManager);\n",
    "resource reload",
)

EDITS = [
    (RENDERER, RENDERER_MISSING_ANCHOR, RENDERER_MISSING_HOOK, "missing tint source"),
    (RENDERER, RENDERER_TINT_ANCHOR, RENDERER_TINT_HOOK, "block tint"),
]
for anchor, replacement, label in BIOME_EDITS:
    EDITS.append((BIOME_COLORS, anchor, replacement, label))
EDITS.append((BIOME, BIOME_DOWNFALL_ANCHOR, BIOME_DOWNFALL_HOOK, "biome downfall"))
EDITS.append((BIOME, BIOME_WATER_ANCHOR, BIOME_WATER_HOOK, "biome water colour"))
EDITS.append(RELOAD)

files = {}
for rel, anchor, replacement, label in EDITS:
    path = JAVA / rel
    if not path.is_file():
        raise SystemExit(f"::error::{rel} is missing")
    if rel not in files:
        files[rel] = path.read_text(encoding="utf-8")

already = [rel for rel, text in files.items() if MARKER in text]
if already and len(already) == len(files):
    print("[VBV Polytone] hooks already present")
    raise SystemExit(0)
if already:
    raise SystemExit(
        "::error::VBV Polytone hooks are partly applied (" + ", ".join(sorted(already)) + "); refusing to continue"
    )

for rel, anchor, replacement, label in EDITS:
    count = files[rel].count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::VBV Polytone hook '{label}' anchor matched {count} time(s) in {rel}; expected exactly 1"
        )

pending = {}
for rel, anchor, replacement, label in EDITS:
    text = pending.get(rel, files[rel])
    pending[rel] = text.replace(anchor, replacement, 1)

for rel, text in pending.items():
    (JAVA / rel).write_text(text, encoding="utf-8")
print(f"[VBV Polytone] installed {len(EDITS)} hooks in {len(pending)} files")

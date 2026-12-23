#!/usr/bin/env python3
"""Litematica-style ghost schematics.

Two small hooks and one check, all installed or none:

  1. Minecraft.tick()      - lets VBVLitematica see the Schematics key and the ghost toggle key
                             (both configurable in VBVKeybinds).
  2. LevelRenderer         - draws the ghost at the end of the main pass, after the translucent
                             terrain, so water and glass stay in front of it.

The ghost itself is read-only: the reader is VBVLitematicFile and the drawing is
VBVLitematicaRenderer. Nothing is written into the world. Every anchor must match exactly once or
the script aborts before writing anything, and a second run is a no-op.
"""
from pathlib import Path
import sys

MARKER = "VBV_SCHEMATIC"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

JAVA = Path(sys.argv[1]).resolve() / "game" / "src" / "main" / "java"
CLIENT = "net/minecraft/client"

# ------------------------------------------------------------------------------------------------
# Eaglercraft 26.4.1 (renderpearl GPU API, renderer/pipeline/RenderPipelines.java; the level
# renderer's translucent pass is executeTranslucent, which already has an open RenderPass).

if (JAVA / "com" / "mojang" / "renderpearl").is_dir():
    files = {}
    lite_files = [
        f"{CLIENT}/Minecraft.java",
        f"{CLIENT}/renderer/LevelRenderer.java",
        f"{CLIENT}/renderer/pipeline/RenderPipelines.java",
    ]
    present = [rel for rel in lite_files if (JAVA / rel).is_file() and MARKER in (JAVA / rel).read_text(encoding="utf-8")]
    if len(present) == len(lite_files):
        print("[VBV Schematic] hooks already present (26.4.1)")
        raise SystemExit(0)
    if present:
        raise SystemExit(f"::error::VBV Schematic hooks are partly applied ({', '.join(present)}); refusing to continue")
    pending = {}

    def hook_26_4(rel, anchor, replacement, label):
        path = JAVA / rel
        if not path.is_file():
            raise SystemExit(f"::error::{rel} is missing ({label})")
        if rel not in files:
            files[rel] = path.read_text(encoding="utf-8")
            pending[rel] = files[rel]
        count = pending[rel].count(anchor)
        if count != 1:
            raise SystemExit(
                f"::error::VBV Schematic hook '{label}' anchor matched {count} time(s) in {rel}; expected exactly 1"
            )
        pending[rel] = pending[rel].replace(anchor, replacement, 1)

    tick_anchor = "      this.clientTickCount++;\n"
    hook_26_4(
        f"{CLIENT}/Minecraft.java",
        tick_anchor,
        tick_anchor
        + "      // " + MARKER + ": the Schematics key opens the screen; the level renderer draws the ghost.\n"
        "      com.melonman106.vbvclient.VBVLitematica.tick(this);\n",
        "client tick",
    )

    level_anchor = "      featureFrame.executeTranslucentAfterTerrain(renderPass);\n"
    hook_26_4(
        f"{CLIENT}/renderer/LevelRenderer.java",
        level_anchor,
        level_anchor
        + "      // " + MARKER + ": the ghost sits over the terrain and under the HUD\n"
        "      com.melonman106.vbvclient.VBVLitematicaRenderer.render(\n"
        "         this.levelRenderState.cameraRenderState.pos,\n"
        "         renderPass\n"
        "      );\n",
        "translucent pass",
    )

    globals_snippet = "   public static final RenderPipeline.Snippet GLOBALS_SNIPPET = RenderPipeline.builder().withBindGroupLayout(BindGroupLayouts.GLOBALS).buildSnippet();\n"
    hook_26_4(
        f"{CLIENT}/renderer/pipeline/RenderPipelines.java",
        globals_snippet,
        globals_snippet
        + "   // VBV_SCHEMATIC: translucent flat-coloured ghost boxes (core/position_color): blended, no depth write, no culling.\n"
        "   public static final RenderPipeline VBV_SCHEMATIC = RenderPipeline.builder(GLOBALS_SNIPPET)\n"
        "      .withBindGroupLayout(BindGroupLayouts.PROJECTION)\n"
        "      .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)\n"
        "      .withLocation(\"pipeline/vbv_schematic\")\n"
        "      .withVertexShader(\"core/position_color\")\n"
        "      .withFragmentShader(\"core/position_color\")\n"
        "      .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)\n"
        "      .withPrimitiveTopology(PrimitiveTopology.QUADS)\n"
        "      .withCull(false)\n"
        "      .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))\n"
        "      .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))\n"
        "      .build();\n",
        "schematic pipeline",
    )

    needs = {
        f"{CLIENT}/renderer/LevelRenderer.java": "featureFrame.executeTranslucentAfterTerrain(renderPass);",
        f"{CLIENT}/renderer/pipeline/RenderPipelines.java": "import com.mojang.blaze3d.pipeline.RenderPipeline;",
    }
    for rel, line in needs.items():
        if line not in files[rel]:
            raise SystemExit(f"::error::{rel} no longer has `{line}`; the schematic hook needs it")

    for rel, text in pending.items():
        (JAVA / rel).write_text(text, encoding="utf-8")
    print(f"[VBV Schematic] installed {len(pending)} hooks in 3 files (26.4.1)")
    raise SystemExit(0)

# 1. Client tick: the key and the screen.
TICK = f"{CLIENT}/Minecraft.java"
TICK_ANCHOR = "      this.clientTickCount++;\n"
TICK_HOOK = TICK_ANCHOR + (
    "      // " + MARKER + ": the Schematics key opens the screen; the level renderer draws the ghost.\n"
    "      com.melonman106.vbvclient.VBVLitematica.tick(this);\n"
)

# 2. Level renderer: after the translucent terrain, before the frame graph closes.
LEVEL = f"{CLIENT}/renderer/LevelRenderer.java"
LEVEL_ANCHOR = "            featureFrame.executeTranslucentAfterTerrain();\n"
LEVEL_HOOK = LEVEL_ANCHOR + (
    "            // " + MARKER + ": the ghost sits over the terrain and under the HUD\n"
    "            com.melonman106.vbvclient.VBVLitematicaRenderer.render(\n"
    "               this.levelRenderState.cameraRenderState.pos,\n"
    "               mainTarget.get()\n"
    "            );\n"
)

EDITS = [
    (TICK, TICK_ANCHOR, TICK_HOOK, "client tick"),
    (LEVEL, LEVEL_ANCHOR, LEVEL_HOOK, "translucent pass"),
]

files = {}
for rel, _anchor, _hook, label in EDITS:
    path = JAVA / rel
    if not path.is_file():
        raise SystemExit(f"::error::{rel} is missing ({label})")
    if rel not in files:
        files[rel] = path.read_text(encoding="utf-8")

already = [rel for rel, text in files.items() if MARKER in text]
if already and len(already) == len(files):
    print("[VBV Schematic] hooks already present")
    raise SystemExit(0)
if already:
    raise SystemExit(
        "::error::VBV Schematic hooks are partly applied (" + ", ".join(sorted(already)) + "); refusing to continue"
    )

for rel, anchor, _hook, label in EDITS:
    count = files[rel].count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::VBV Schematic hook '{label}' anchor matched {count} time(s) in {rel}; expected exactly 1"
        )

# The draw hook reuses the debug-quads pipeline (translucent, no depth write, no culling).
pipelines = JAVA / f"{CLIENT}/renderer/RenderPipelines.java"
if not pipelines.is_file():
    raise SystemExit(f"::error::{CLIENT}/renderer/RenderPipelines.java is missing")
if "public static final RenderPipeline DEBUG_QUADS" not in pipelines.read_text(encoding="utf-8"):
    raise SystemExit("::error::RenderPipelines no longer has DEBUG_QUADS; the schematic ghost needs it")

pending = {}
for rel, anchor, hook, _label in EDITS:
    pending[rel] = files[rel].replace(anchor, hook, 1)
for rel, text in pending.items():
    (JAVA / rel).write_text(text, encoding="utf-8")
print(f"[VBV Schematic] installed {len(EDITS)} hooks in {len(pending)} files")

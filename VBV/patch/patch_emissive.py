#!/usr/bin/env python3
"""OptiFine emissive textures: a fullbright companion draw for models.

The three hooks are installed together, or none are:

  1. RenderType.vbvTexture - exposes the first texture a render type binds, so the emissive
     lookup can ask which base texture a model draw is using.
  2. SubmitNodeCollection.submitModel - after the normal model submit, when that texture has an
     OptiFine `<texture><suffix>.png` companion, submits the same model again with the emissive
     render type and full light. Entity models, armour layers and model-based block entities pass
     through this method; chunk block models use submitBlockModel (atlas sprites, not a texture the
     render type can bind) and item quads use baked atlas sprites, so neither is covered.
  3. EntityRenderDispatcher.onResourceManagerReload - rescans the selected packs for companions
     and reads optifine/emissive.properties.

Every anchor must match exactly once. A second run is a no-op; a partial application aborts before
writing. The anchors were checked against the pinned U2 workspace commit in
02-compile-eagler-vbv.yml. The code lives in VBVEmissive.java (not modified here).
"""
from pathlib import Path
import sys

MARKER = "VBV_EMISSIVE"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

JAVA = Path(sys.argv[1]).resolve() / "game" / "src" / "main" / "java"
CLIENT = "net/minecraft/client"
VBV = "com.melonman106.vbvclient.VBVEmissive"

# --- 1. render type texture getter ----------------------------------------------------------
RENDER_TYPE = f"{CLIENT}/renderer/rendertype/RenderType.java"
RENDER_TYPE_ANCHOR = (
    "   public RenderPipeline pipeline() {\n"
    "      return this.state.pipeline;\n"
    "   }\n"
)
RENDER_TYPE_HOOK = (
    RENDER_TYPE_ANCHOR
    + "\n"
    + "   // VBV_EMISSIVE: the base texture this render type binds, for the emissive companion lookup.\n"
    + "   public net.minecraft.resources.Identifier vbvTexture() {\n"
    + "      for (net.minecraft.client.renderer.rendertype.RenderSetup.TextureBinding binding : this.state.textures.values()) {\n"
    + "         return binding.location();\n"
    + "      }\n"
    + "      return null;\n"
    + "   }\n"
)

# --- 2. second fullbright submit -------------------------------------------------------------
SUBMITS = f"{CLIENT}/renderer/SubmitNodeCollection.java"
SUBMITS_ANCHOR = (
    "   public <S> void submitModel(\n"
    "      final Model<? super S> model,\n"
    "      final S state,\n"
    "      final PoseStack poseStack,\n"
    "      final RenderType renderType,\n"
    "      final int lightCoords,\n"
    "      final int overlayCoords,\n"
    "      final int tintedColor,\n"
    "      final @Nullable TextureAtlasSprite sprite,\n"
    "      final int outlineColor,\n"
    "      final ModelFeatureRenderer.@Nullable CrumblingOverlay crumblingOverlay\n"
    "   ) {\n"
    "      PoseStack.Pose pose = poseStack.last().copy();\n"
    "      if (!renderType.isOutline()) {\n"
    "         ModelFeatureRenderer.Submit<S> submit = new ModelFeatureRenderer.Submit<>(\n"
    "            renderType, pose, model, state, lightCoords, overlayCoords, tintedColor, sprite, null\n"
    "         );\n"
    "         if (renderType == RenderTypes.waterMask()) {\n"
    "            this.waterMask.submit(submit);\n"
    "         } else if (renderType.hasBlending()) {\n"
    "            this.translucentModels.submit(submit);\n"
    "         } else {\n"
    "            this.solid.submit(submit);\n"
    "         }\n"
    "      }\n"
    "\n"
    "      if (outlineColor != 0) {\n"
)
SUBMITS_HOOK = (
    "   public <S> void submitModel(\n"
    "      final Model<? super S> model,\n"
    "      final S state,\n"
    "      final PoseStack poseStack,\n"
    "      final RenderType renderType,\n"
    "      final int lightCoords,\n"
    "      final int overlayCoords,\n"
    "      final int tintedColor,\n"
    "      final @Nullable TextureAtlasSprite sprite,\n"
    "      final int outlineColor,\n"
    "      final ModelFeatureRenderer.@Nullable CrumblingOverlay crumblingOverlay\n"
    "   ) {\n"
    "      PoseStack.Pose pose = poseStack.last().copy();\n"
    "      if (!renderType.isOutline()) {\n"
    "         ModelFeatureRenderer.Submit<S> submit = new ModelFeatureRenderer.Submit<>(\n"
    "            renderType, pose, model, state, lightCoords, overlayCoords, tintedColor, sprite, null\n"
    "         );\n"
    "         if (renderType == RenderTypes.waterMask()) {\n"
    "            this.waterMask.submit(submit);\n"
    "         } else if (renderType.hasBlending()) {\n"
    "            this.translucentModels.submit(submit);\n"
    "         } else {\n"
    "            this.solid.submit(submit);\n"
    "         }\n"
    "      }\n"
    "\n"
    "      // VBV_EMISSIVE: draw the model once more with the pack's fullbright companion texture.\n"
    "      // The emissive pipeline ignores the lightmap, so the overlay stays visible at night and in caves.\n"
    "      RenderType vbvEmissiveType = " + VBV + ".emissiveRenderType(renderType);\n"
    "      if (vbvEmissiveType != null) {\n"
    "         this.translucentModels.submit(\n"
    "            new ModelFeatureRenderer.Submit<>(\n"
    "               vbvEmissiveType, pose, model, state, 15728880, OverlayTexture.NO_OVERLAY, tintedColor, sprite, null\n"
    "            )\n"
    "         );\n"
    "      }\n"
    "\n"
    "      if (outlineColor != 0) {\n"
)

# --- 3. resource reload scan -----------------------------------------------------------------
RELOAD = f"{CLIENT}/renderer/entity/EntityRenderDispatcher.java"
RELOAD_ANCHOR = "   public void onResourceManagerReload(final ResourceManager resourceManager) {\n"
RELOAD_HOOK = (
    RELOAD_ANCHOR
    + "      // VBV_EMISSIVE: rebuild the base-texture to emissive-companion map for the new packs\n"
    + "      " + VBV + ".reload(resourceManager);\n"
)

EDITS = [
    (RENDER_TYPE, RENDER_TYPE_ANCHOR, RENDER_TYPE_HOOK, "render type texture getter"),
    (SUBMITS, SUBMITS_ANCHOR, SUBMITS_HOOK, "fullbright second submit"),
    (RELOAD, RELOAD_ANCHOR, RELOAD_HOOK, "resource reload scan"),
]

# 26.4.1: RenderType lost pipeline() (its state now holds RenderSetup.TextureBinding values), and
# SubmitNodeCollection.submitModel takes a UvMapping instead of a TextureAtlasSprite.
if (JAVA / "com" / "mojang" / "renderpearl").is_dir():
    RT_ANCHOR_264 = (
        "   public boolean hasBlending() {\n"
        "      return this.hasBlending;\n"
        "   }\n"
    )
    RT_HOOK_264 = (
        RT_ANCHOR_264
        + "\n"
        + "   // VBV_EMISSIVE: the base texture this render type binds, for the emissive companion lookup.\n"
        + "   public net.minecraft.resources.Identifier vbvTexture() {\n"
        + "      for (net.minecraft.client.renderer.rendertype.RenderSetup.TextureBinding binding : this.state.textures.values()) {\n"
        + "         return binding.location();\n"
        + "      }\n"
        + "      return null;\n"
        + "   }\n"
    )
    SM_ANCHOR_264 = (
        "   public <S> void submitModel(\n"
        "      final Model<? super S> model,\n"
        "      final S state,\n"
        "      final PoseStack poseStack,\n"
        "      final RenderType renderType,\n"
        "      final int lightCoords,\n"
        "      final int overlayCoords,\n"
        "      final int tintedColor,\n"
        "      final @Nullable UvMapping uvMapping,\n"
        "      final int outlineColor\n"
        "   ) {\n"
        "      PoseStack.Pose pose = poseStack.last().copy();\n"
        "      if (!renderType.isOutline()) {\n"
        "         ModelFeatureRenderer.Submit<S> submit = new ModelFeatureRenderer.Submit<>(\n"
        "            renderType, pose, model, state, lightCoords, overlayCoords, tintedColor, uvMapping, null\n"
        "         );\n"
        "         if (renderType == RenderTypes.waterMask()) {\n"
        "            this.waterMask.submit(submit);\n"
        "         } else if (!renderType.forceSolidModelPhase() && renderType.hasBlending()) {\n"
        "            this.translucentModels.submit(submit);\n"
        "         } else {\n"
        "            this.solid.submit(submit);\n"
        "         }\n"
        "      }\n"
        "\n"
        "      if (outlineColor != 0) {\n"
    )
    SM_HOOK_264 = SM_ANCHOR_264.replace(
        "      if (outlineColor != 0) {\n",
        "      // VBV_EMISSIVE: draw the model once more with the pack's fullbright companion texture.\n"
        "      // The emissive pipeline ignores the lightmap, so the overlay stays visible at night and in caves.\n"
        "      RenderType vbvEmissiveType = " + VBV + ".emissiveRenderType(renderType);\n"
        "      if (vbvEmissiveType != null) {\n"
        "         this.translucentModels.submit(\n"
        "            new ModelFeatureRenderer.Submit<>(\n"
        "               vbvEmissiveType, pose, model, state, 15728880, OverlayTexture.NO_OVERLAY, tintedColor, uvMapping, null\n"
        "            )\n"
        "         );\n"
        "      }\n"
        "\n"
        "      if (outlineColor != 0) {\n",
        1,
    )
    EDITS = [
        (RENDER_TYPE, RT_ANCHOR_264, RT_HOOK_264, "render type texture getter"),
        (SUBMITS, SM_ANCHOR_264, SM_HOOK_264, "fullbright second submit"),
        (RELOAD, RELOAD_ANCHOR, RELOAD_HOOK, "resource reload scan"),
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
    print("[VBV Emissive] hooks already present")
    raise SystemExit(0)
if already:
    raise SystemExit(
        "::error::VBV Emissive hooks are partly applied ("
        + ", ".join(sorted(already))
        + "); refusing to continue"
    )

for rel, anchor, replacement, label in EDITS:
    count = files[rel].count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::VBV Emissive hook '{label}' anchor matched {count} time(s) in {rel}; expected exactly 1"
        )

pending = {}
for rel, anchor, replacement, label in EDITS:
    text = pending.get(rel, files[rel])
    pending[rel] = text.replace(anchor, replacement, 1)

for rel, text in pending.items():
    (JAVA / rel).write_text(text, encoding="utf-8")
print(f"[VBV Emissive] installed {len(EDITS)} hooks in {len(pending)} files")

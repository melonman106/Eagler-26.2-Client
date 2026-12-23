#!/usr/bin/env python3
"""OptiFine / MCPatcher custom sky layers in resource packs.

Four hooks, all installed or none:

  1. RenderPipelines - registers VBV_SKY_*: the position_tex shader with the fixed-function blend
     each supported OptiFine blend mode needs. They are registered with the rest of the static
     pipelines so the device precompiles them.
  2. SkyRenderer.renderSunriseAndSunset - draws the Overworld layers after the vanilla sky disc
     and sunrise tint, before the sun, moon and stars, which therefore stay on top.
  3. SkyRenderer.renderEndSky - draws the End layers over the vanilla End sky.
  4. EntityRenderDispatcher.onResourceManagerReload - rescans the selected resource packs.

The layers and their textures live in VBVCustomSky. A pack with no sky property files costs one
listResources call per reload and nothing per frame. Every anchor must match exactly once or the
script aborts before writing anything; a second run is a no-op.
"""
from pathlib import Path
import sys

MARKER = "VBV_CUSTOM_SKY"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

JAVA = Path(sys.argv[1]).resolve() / "game" / "src" / "main" / "java"
CLIENT = "net/minecraft/client"

# ------------------------------------------------------------------------------------------------
# Eaglercraft 26.4.1 (renderpearl GPU API, renderer/pipeline/RenderPipelines.java, SkyRenderer now
# draws into an open colour-only sky RenderPass). Same four hooks, adapted to the 26.4.1 code.

if (JAVA / "com" / "mojang" / "renderpearl").is_dir():
    files = {}
    sky_files = [
        f"{CLIENT}/renderer/pipeline/RenderPipelines.java",
        f"{CLIENT}/renderer/SkyRenderer.java",
        f"{CLIENT}/renderer/entity/EntityRenderDispatcher.java",
    ]
    present = [rel for rel in sky_files if (JAVA / rel).is_file() and MARKER in (JAVA / rel).read_text(encoding="utf-8")]
    if len(present) == len(sky_files):
        print("[VBV custom sky] hooks already present (26.4.1)")
        raise SystemExit(0)
    if present:
        raise SystemExit("::error::VBV custom sky hooks are partly applied (" + ", ".join(sorted(present)) + "); refusing to continue")
    pending = {}

    def hook_26_4(rel, anchor, replacement, label):
        path = JAVA / rel
        if not path.is_file():
            raise SystemExit(f"::error::{rel} is missing")
        if rel not in files:
            files[rel] = path.read_text(encoding="utf-8")
            pending[rel] = files[rel]
        count = pending[rel].count(anchor)
        if count != 1:
            raise SystemExit(
                f"::error::VBV custom sky hook '{label}' anchor matched {count} time(s) in {rel}; expected exactly 1"
            )
        pending[rel] = pending[rel].replace(anchor, replacement, 1)

    globals_snippet = "   public static final RenderPipeline.Snippet GLOBALS_SNIPPET = RenderPipeline.builder().withBindGroupLayout(BindGroupLayouts.GLOBALS).buildSnippet();\n"
    hook_26_4(
        f"{CLIENT}/renderer/pipeline/RenderPipelines.java",
        globals_snippet,
        globals_snippet
        + "   // VBV_CUSTOM_SKY: OptiFine custom sky layers. The factors are the ones MCPatcher's Better\n"
        "   // Skies uses for the shared modes; alpha and overlay follow the OptiFine documentation.\n"
        "   // The skybox is seen from inside, so no face is culled. A null blend disables blending.\n"
        "   private static RenderPipeline vbvSkyPipeline(final String name, final BlendFunction blend) {\n"
        "      return RenderPipeline.builder(GLOBALS_SNIPPET)\n"
        "         .withBindGroupLayout(BindGroupLayouts.PROJECTION)\n"
        "         .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)\n"
        "         .withLocation(\"pipeline/\" + name)\n"
        "         .withVertexShader(\"core/position_tex\")\n"
        "         .withFragmentShader(\"core/position_tex\")\n"
        "         .withBindGroupLayout(BindGroupLayouts.SAMPLER0)\n"
        "         .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)\n"
        "         .withPrimitiveTopology(PrimitiveTopology.QUADS)\n"
        "         .withCull(false)\n"
        "         .withColorTargetState(blend == null ? ColorTargetState.DEFAULT : new ColorTargetState(blend))\n"
        "         .build();\n"
        "   }\n"
        "   public static final RenderPipeline VBV_SKY_ADD = vbvSkyPipeline(\n"
        "      \"vbv_sky_add\", new BlendFunction(BlendFactor.SRC_ALPHA, BlendFactor.ONE)\n"
        "   );\n"
        "   public static final RenderPipeline VBV_SKY_ALPHA = vbvSkyPipeline(\"vbv_sky_alpha\", BlendFunction.TRANSLUCENT);\n"
        "   public static final RenderPipeline VBV_SKY_SUBTRACT = vbvSkyPipeline(\n"
        "      \"vbv_sky_subtract\", new BlendFunction(BlendFactor.ONE_MINUS_DST_COLOR, BlendFactor.ZERO)\n"
        "   );\n"
        "   public static final RenderPipeline VBV_SKY_MULTIPLY = vbvSkyPipeline(\n"
        "      \"vbv_sky_multiply\", new BlendFunction(BlendFactor.DST_COLOR, BlendFactor.ONE_MINUS_SRC_ALPHA)\n"
        "   );\n"
        "   public static final RenderPipeline VBV_SKY_DODGE = vbvSkyPipeline(\n"
        "      \"vbv_sky_dodge\", new BlendFunction(BlendFactor.ONE, BlendFactor.ONE)\n"
        "   );\n"
        "   public static final RenderPipeline VBV_SKY_BURN = vbvSkyPipeline(\n"
        "      \"vbv_sky_burn\", new BlendFunction(BlendFactor.ZERO, BlendFactor.ONE_MINUS_SRC_COLOR)\n"
        "   );\n"
        "   public static final RenderPipeline VBV_SKY_SCREEN = vbvSkyPipeline(\n"
        "      \"vbv_sky_screen\", new BlendFunction(BlendFactor.ONE, BlendFactor.ONE_MINUS_SRC_COLOR)\n"
        "   );\n"
        "   public static final RenderPipeline VBV_SKY_OVERLAY = vbvSkyPipeline(\n"
        "      \"vbv_sky_overlay\", new BlendFunction(BlendFactor.DST_COLOR, BlendFactor.SRC_COLOR)\n"
        "   );\n"
        "   public static final RenderPipeline VBV_SKY_REPLACE = vbvSkyPipeline(\"vbv_sky_replace\", null);\n",
        "custom sky pipelines",
    )

    sunrise = "         this.renderSunriseAndSunset(renderPass, poseStack, state.sunAngle, state.sunriseAndSunsetColor);\n"
    hook_26_4(
        f"{CLIENT}/renderer/SkyRenderer.java",
        sunrise,
        sunrise
        + "         // VBV_CUSTOM_SKY: pack layers sit over the vanilla disc and sunrise, under the sun, moon and stars\n"
        "         com.melonman106.vbvclient.VBVCustomSky.render(renderPass, 0, state.sunAngle);\n",
        "overworld sky layers",
    )

    end_sky = (
        "      renderPass.drawIndexed(36, 1, 0, 0, 0);\n"
        "      renderPass.popDebugGroup();\n"
        "   }\n"
        "\n"
        "   private boolean isBelowMinY"
    )
    hook_26_4(
        f"{CLIENT}/renderer/SkyRenderer.java",
        end_sky,
        "      renderPass.drawIndexed(36, 1, 0, 0, 0);\n"
        "      renderPass.popDebugGroup();\n"
        "\n"
        "      // VBV_CUSTOM_SKY: the End's own layers go over the vanilla End sky\n"
        "      com.melonman106.vbvclient.VBVCustomSky.render(renderPass, 1);\n"
        "   }\n"
        "\n"
        "   private boolean isBelowMinY",
        "End sky layers",
    )

    reload = "   public void onResourceManagerReload(final ResourceManager resourceManager) {\n"
    hook_26_4(
        f"{CLIENT}/renderer/entity/EntityRenderDispatcher.java",
        reload,
        reload
        + "      // VBV_CUSTOM_SKY: rescan the selected packs for optifine/sky layer properties\n"
        "      com.melonman106.vbvclient.VBVCustomSky.reload(resourceManager);\n",
        "resource reload",
    )

    needs = {
        f"{CLIENT}/renderer/pipeline/RenderPipelines.java": [
            "import com.mojang.blaze3d.pipeline.RenderPipeline;",
            "import com.mojang.renderpearl.api.pipeline.BlendFactor;",
            "import com.mojang.renderpearl.api.pipeline.BlendFunction;",
            "import com.mojang.renderpearl.api.pipeline.ColorTargetState;",
            "import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;",
            "import com.mojang.blaze3d.vertex.DefaultVertexFormat;",
            "public static final RenderPipeline.Snippet GLOBALS_SNIPPET",
            "BindGroupLayouts.PROJECTION",
            "BindGroupLayouts.SAMPLER0",
        ],
        f"{CLIENT}/renderer/SkyRenderer.java": [
            "private void renderEndSky(final RenderPass renderPass)",
        ],
    }
    for rel, lines in needs.items():
        for line in lines:
            if line not in files[rel]:
                raise SystemExit(f"::error::{rel} no longer has `{line}`; the custom sky hook needs it")

    for rel, text in pending.items():
        (JAVA / rel).write_text(text, encoding="utf-8")
    print(f"[VBV custom sky] installed 4 hooks in {len(pending)} files (26.4.1)")
    raise SystemExit(0)

# ------------------------------------------------------------------------------------------------
# 1. Pipelines. CELESTIAL is a POSITION_TEX / position_tex pipeline with blending, so it is the
#    template for every custom sky blend; only the BlendFunction differs.

CELESTIAL = (
    "   public static final RenderPipeline CELESTIAL = register(\n"
    "      RenderPipeline.builder(GLOBALS_SNIPPET)\n"
    "         .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)\n"
    "         .withLocation(\"pipeline/celestial\")\n"
    "         .withVertexShader(\"core/position_tex\")\n"
    "         .withFragmentShader(\"core/position_tex\")\n"
    "         .withBindGroupLayout(BindGroupLayouts.SAMPLER0)\n"
    "         .withColorTargetState(new ColorTargetState(BlendFunction.OVERLAY))\n"
    "         .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)\n"
    "         .withPrimitiveTopology(PrimitiveTopology.QUADS)\n"
    "         .build()\n"
    "   );\n"
)

PIPELINES = (
    CELESTIAL
    + "   // VBV_CUSTOM_SKY: OptiFine custom sky layers. The factors are the ones MCPatcher's Better\n"
    "   // Skies uses for the shared modes; alpha and overlay follow the OptiFine documentation.\n"
    "   // The skybox is seen from inside, so no face is culled. A null blend disables blending.\n"
    "   private static RenderPipeline vbvSkyPipeline(final String name, final BlendFunction blend) {\n"
    "      RenderPipeline.Builder builder = RenderPipeline.builder(GLOBALS_SNIPPET)\n"
    "         .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)\n"
    "         .withLocation(\"pipeline/\" + name)\n"
    "         .withVertexShader(\"core/position_tex\")\n"
    "         .withFragmentShader(\"core/position_tex\")\n"
    "         .withBindGroupLayout(BindGroupLayouts.SAMPLER0)\n"
    "         .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)\n"
    "         .withPrimitiveTopology(PrimitiveTopology.QUADS)\n"
    "         .withCull(false);\n"
    "      if (blend != null) {\n"
    "         builder.withColorTargetState(new ColorTargetState(blend));\n"
    "      }\n"
    "      return register(builder.build());\n"
    "   }\n"
    "   public static final RenderPipeline VBV_SKY_ADD = vbvSkyPipeline(\n"
    "      \"vbv_sky_add\", new BlendFunction(BlendFactor.SRC_ALPHA, BlendFactor.ONE)\n"
    "   );\n"
    "   public static final RenderPipeline VBV_SKY_ALPHA = vbvSkyPipeline(\"vbv_sky_alpha\", BlendFunction.TRANSLUCENT);\n"
    "   public static final RenderPipeline VBV_SKY_SUBTRACT = vbvSkyPipeline(\n"
    "      \"vbv_sky_subtract\", new BlendFunction(BlendFactor.ONE_MINUS_DST_COLOR, BlendFactor.ZERO)\n"
    "   );\n"
    "   public static final RenderPipeline VBV_SKY_MULTIPLY = vbvSkyPipeline(\n"
    "      \"vbv_sky_multiply\", new BlendFunction(BlendFactor.DST_COLOR, BlendFactor.ONE_MINUS_SRC_ALPHA)\n"
    "   );\n"
    "   public static final RenderPipeline VBV_SKY_DODGE = vbvSkyPipeline(\n"
    "      \"vbv_sky_dodge\", new BlendFunction(BlendFactor.ONE, BlendFactor.ONE)\n"
    "   );\n"
    "   public static final RenderPipeline VBV_SKY_BURN = vbvSkyPipeline(\n"
    "      \"vbv_sky_burn\", new BlendFunction(BlendFactor.ZERO, BlendFactor.ONE_MINUS_SRC_COLOR)\n"
    "   );\n"
    "   public static final RenderPipeline VBV_SKY_SCREEN = vbvSkyPipeline(\n"
    "      \"vbv_sky_screen\", new BlendFunction(BlendFactor.ONE, BlendFactor.ONE_MINUS_SRC_COLOR)\n"
    "   );\n"
    "   public static final RenderPipeline VBV_SKY_OVERLAY = vbvSkyPipeline(\n"
    "      \"vbv_sky_overlay\", new BlendFunction(BlendFactor.DST_COLOR, BlendFactor.SRC_COLOR)\n"
    "   );\n"
    "   public static final RenderPipeline VBV_SKY_REPLACE = vbvSkyPipeline(\"vbv_sky_replace\", null);\n"
)

# ------------------------------------------------------------------------------------------------
# 2. Overworld: after the vanilla disc and the sunrise tint, before the sun/moon/stars.

SUNRISE = (
    "         modelViewStack.popMatrix();\n"
    "         poseStack.popPose();\n"
    "      }\n"
    "   }\n"
    "\n"
    "   public void renderEndSky() {"
)
SUNRISE_HOOK = (
    "         modelViewStack.popMatrix();\n"
    "         poseStack.popPose();\n"
    "      }\n"
    "\n"
    "      // VBV_CUSTOM_SKY: pack layers sit over the vanilla disc and sunrise, under the sun, moon and stars\n"
    "      com.melonman106.vbvclient.VBVCustomSky.render(this.renderTarget, 0, sunAngle);\n"
    "   }\n"
    "\n"
    "   public void renderEndSky() {"
)

# 3. End: draw over the vanilla End sky (depth is disabled by the pipelines, so order is enough).

END_SKY = (
    "         renderPass.setPipeline(RenderPipelines.END_SKY);\n"
    "         RenderSystem.bindDefaultUniforms(renderPass);\n"
    "         renderPass.setUniform(\"DynamicTransforms\", dynamicTransforms);\n"
    "         renderPass.bindTexture(\"Sampler0\", this.endSkyTexture.getTextureView(), this.endSkyTexture.getSampler());\n"
    "         renderPass.setVertexBuffer(0, this.endSkyBuffer.slice());\n"
    "         renderPass.setIndexBuffer(indexBuffer, autoIndices.type());\n"
    "         renderPass.drawIndexed(36, 1, 0, 0, 0);\n"
    "      }\n"
    "   }\n"
    "\n"
    "   public void renderEndFlash"
)
END_SKY_HOOK = (
    "         renderPass.setPipeline(RenderPipelines.END_SKY);\n"
    "         RenderSystem.bindDefaultUniforms(renderPass);\n"
    "         renderPass.setUniform(\"DynamicTransforms\", dynamicTransforms);\n"
    "         renderPass.bindTexture(\"Sampler0\", this.endSkyTexture.getTextureView(), this.endSkyTexture.getSampler());\n"
    "         renderPass.setVertexBuffer(0, this.endSkyBuffer.slice());\n"
    "         renderPass.setIndexBuffer(indexBuffer, autoIndices.type());\n"
    "         renderPass.drawIndexed(36, 1, 0, 0, 0);\n"
    "      }\n"
    "\n"
    "      // VBV_CUSTOM_SKY: the End's own layers go over the vanilla End sky\n"
    "      com.melonman106.vbvclient.VBVCustomSky.render(this.renderTarget, 1);\n"
    "   }\n"
    "\n"
    "   public void renderEndFlash"
)

# 4. Resource reload: read the layers from the newly selected packs.

RELOAD = "   public void onResourceManagerReload(final ResourceManager resourceManager) {\n"
RELOAD_HOOK = (
    "   public void onResourceManagerReload(final ResourceManager resourceManager) {\n"
    "      // VBV_CUSTOM_SKY: rescan the selected packs for optifine/sky layer properties\n"
    "      com.melonman106.vbvclient.VBVCustomSky.reload(resourceManager);\n"
)

EDITS = [
    (
        f"{CLIENT}/renderer/RenderPipelines.java",
        CELESTIAL,
        PIPELINES,
        "custom sky pipelines",
    ),
    (
        f"{CLIENT}/renderer/SkyRenderer.java",
        SUNRISE,
        SUNRISE_HOOK,
        "overworld sky layers",
    ),
    (
        f"{CLIENT}/renderer/SkyRenderer.java",
        END_SKY,
        END_SKY_HOOK,
        "End sky layers",
    ),
    (
        f"{CLIENT}/renderer/entity/EntityRenderDispatcher.java",
        RELOAD,
        RELOAD_HOOK,
        "resource reload",
    ),
]

# Read every file first. A second run sees its marker and stops before looking for anchors that
# the first run has already consumed.
files = {}
for rel, anchor, replacement, label in EDITS:
    path = JAVA / rel
    if not path.is_file():
        raise SystemExit(f"::error::{rel} is missing")
    if rel not in files:
        files[rel] = path.read_text(encoding="utf-8")

already = [rel for rel, text in files.items() if MARKER in text]
if already and len(already) == len(files):
    print("[VBV custom sky] hooks already present")
    raise SystemExit(0)
if already:
    raise SystemExit(
        "::error::VBV custom sky hooks are partly applied (" + ", ".join(sorted(already)) + "); refusing to continue"
    )

# No marker anywhere: every anchor must match exactly once, so a failed anchor never leaves a
# half-patched tree.
for rel, anchor, replacement, label in EDITS:
    count = files[rel].count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::VBV custom sky hook '{label}' anchor matched {count} time(s) in {rel}; expected exactly 1"
        )

# Imports/fields the injected code relies on must already be there.
needs = {
    f"{CLIENT}/renderer/RenderPipelines.java": [
        "import com.mojang.blaze3d.pipeline.BlendFunction;",
        "import com.mojang.blaze3d.platform.BlendFactor;",
        "import com.mojang.blaze3d.vertex.DefaultVertexFormat;",
        "import com.mojang.blaze3d.PrimitiveTopology;",
        "private static final RenderPipeline.Snippet GLOBALS_SNIPPET",
        "BindGroupLayouts.MATRICES_PROJECTION",
        "BindGroupLayouts.SAMPLER0",
    ],
    f"{CLIENT}/renderer/SkyRenderer.java": [
        "import com.mojang.blaze3d.pipeline.RenderTarget;",
        "private final RenderTarget renderTarget;",
    ],
}
for rel, lines in needs.items():
    for line in lines:
        if line not in files[rel]:
            raise SystemExit(f"::error::{rel} no longer has `{line}`; the custom sky hook needs it")

pending = {}
for rel, anchor, replacement, label in EDITS:
    text = pending.get(rel, files[rel])
    pending[rel] = text.replace(anchor, replacement, 1)

for rel, text in pending.items():
    (JAVA / rel).write_text(text, encoding="utf-8")
print(f"[VBV custom sky] installed {len(EDITS)} hooks in {len(pending)} files")

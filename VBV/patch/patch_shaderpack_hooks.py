#!/usr/bin/env python3
"""Let an OptiFine shader pack draw the world's terrain and its shadows (shader pack support, steps S4b and S5).

A few places in the generated game, most of them one or two lines, one new method, and one small new class:

  1. LevelRenderer.prepareChunkRenders  - tells VBVShaderPackFeed a frame's draw list starts, and hands it every terrain draw the
                                          game builds (vertex/index buffer, first index, count, section origin, layer).
     (S5) LevelRenderer.vbvReportShadowCasters - new method, called in the same locked block once the visible sections are done:
                                          hands the feed every section the game has built within the pack's shadow distance, in
                                          view or not, for the shadow maps. Does nothing unless a pack with a shadow program runs.
  2. LevelRenderer.renderLevel          - the opaque terrain line is offered to VBVShaderPack first; when the pack drew the
                                          terrain, the game's own opaque draw and, later, its translucent draw are skipped.
  3. GameRenderer.renderLevel           - hands over the projection matrix the game finally draws the level with (it includes
                                          view bobbing), which the pack needs to rebuild its own view.
  4. WebGL2Backend.createDevice         - installs VbvGlBridgeImpl (written here, into the backend's package) so the shader pack
                                          can reach the page's GL context, the WebGL objects behind the game's buffers and
                                          textures, and can tell the engine that it changed GL state.

With no pack chosen every hook returns at once: the draw-list capture is switched off, renderTerrain() answers false and the game
draws what it always did.

Every anchor must match exactly once or the script aborts before writing anything, so a changed upstream tree fails the build
instead of leaving a half-patched game. Run after patch_perf_hooks.py (it brackets the opaque draw line this script wraps).
"""
from pathlib import Path
import sys

MARKER = "VBV_SHADERPACK_HOOK"
SHADOW_MARKER = "VBV_SHADERPACK_SHADOW"
FEED = "com.melonman106.vbvclient.VBVShaderPackFeed"
PACK = "com.melonman106.vbvclient.VBVShaderPack"

BRIDGE = "com.melonman106.vbvclient.VBVGlBridge"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

workspace = Path(sys.argv[1]).resolve()
game_root = workspace / "game" / "src" / "main" / "java"
backend_root = (
    workspace / "platform-teavm" / "src" / "main" / "java" / "net" / "lax1dude" / "eaglercraft" / "v1_8" / "internal" / "webgl2"
)

LEVEL = "net/minecraft/client/renderer/LevelRenderer.java"
GAME = "net/minecraft/client/renderer/GameRenderer.java"
BACKEND = "WebGL2Backend.java"
BRIDGE_IMPL = "VbvGlBridgeImpl.java"

level_path = game_root / LEVEL
game_path = game_root / GAME
backend_path = backend_root / BACKEND
bridge_path = backend_root / BRIDGE_IMPL

for label, p in (("LevelRenderer", level_path), ("GameRenderer", game_path), ("WebGL2Backend", backend_path)):
    if not p.is_file():
        raise SystemExit(f"::error::{label} is missing at {p}")

# ------------------------------------------------------------------------------------------------
# Eaglercraft 26.4.1: terrain vertices are packed per face (not the 28-byte layout the pack runtime
# reads), so a chosen shader pack fails soft in VBVShaderPack.renderTerrain26_4 and the game draws
# its terrain itself. The only hook needed is the one that offers the opaque terrain draw to it.

if (game_root / "com" / "mojang" / "renderpearl").is_dir():
    level = level_path.read_text(encoding="utf-8")
    if MARKER in level:
        print("[VBV Shader packs] game hooks already present")
        raise SystemExit(0)
    anchor = (
        "      chunkSectionsToRender.renderGroup(\n"
        "         ChunkSectionLayerGroup.OPAQUE,\n"
        "         renderPass,\n"
        "         this.chunkLayerSampler,\n"
        "         blockAtlas,\n"
        "         improvedFogTextures,\n"
        "         this.levelRenderState.renderWireframeTerrain,\n"
        "         hasWaterMask\n"
        "      );\n"
    )
    count = level.count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::Shader pack hook 'opaque terrain' anchor matched {count} time(s) in {LEVEL}; expected exactly 1"
        )
    replacement = (
        "      // " + MARKER + ": a chosen shader pack fails soft here on 26.4.1 (terrain format); the game still draws its terrain.\n"
        "      if (!" + PACK + ".renderTerrain26_4(this.levelRenderState)) {\n"
        + anchor.replace("\n", "\n   ")
        + "      }\n"
    )
    level = level.replace(anchor, replacement, 1)
    if "renderTerrain26_4" not in level:
        raise SystemExit("::error::Shader pack hook was not installed")
    level_path.write_text(level, encoding="utf-8")
    print("[VBV Shader packs] installed the opaque terrain hook (26.4.1); packs fail soft on this game version")
    raise SystemExit(0)

level = level_path.read_text(encoding="utf-8")
game = game_path.read_text(encoding="utf-8")
backend = backend_path.read_text(encoding="utf-8")

if MARKER in level and SHADOW_MARKER in level and MARKER in game and MARKER in backend and bridge_path.is_file():
    print("[VBV Shader packs] game hooks already present")
    raise SystemExit(0)
if MARKER in level or SHADOW_MARKER in level or MARKER in game or MARKER in backend:
    raise SystemExit("::error::Shader pack hooks are only partly present; refusing to patch a half-patched tree")


def replace_once(text: str, label: str, anchor: str, replacement: str, where: str) -> str:
    count = text.count(anchor)
    if count != 1:
        raise SystemExit(f"::error::Shader pack hook '{label}' anchor matched {count} time(s) in {where}; expected exactly 1")
    return text.replace(anchor, replacement, 1)


# 1. LevelRenderer: the draw list.
level = replace_once(
    level,
    "draw list start",
    "      ObjectListIterator<SectionRenderDispatcher.RenderSection> iterator = this.visibleSections.listIterator(0);\n",
    f"      // {MARKER}: a new frame's terrain draw list starts (capture is off unless a shader pack wants it).\n"
    f"      {FEED}.beginDraws();\n"
    "      ObjectListIterator<SectionRenderDispatcher.RenderSection> iterator = this.visibleSections.listIterator(0);\n",
    LEVEL,
)
level = replace_once(
    level,
    "draw list entry",
    "                           baseVertex,\n"
    '                           (sectionUbos, uploader) -> uploader.upload("ChunkSection", sectionUbos[finalUboIndex])\n'
    "                        )\n"
    "                     );\n",
    "                           baseVertex,\n"
    '                           (sectionUbos, uploader) -> uploader.upload("ChunkSection", sectionUbos[finalUboIndex])\n'
    "                        )\n"
    "                     );\n"
    f"                     {FEED}.note(\n"
    "                        layer, vertexBuffer, indexBuffer, indexType, firstIndex, draw.indexCount(), baseVertex,\n"
    "                        vertexFormat.getVertexSize(), renderOffset.getX(), renderOffset.getY(), renderOffset.getZ()\n"
    "                     );\n",
    LEVEL,
)

# 1b. LevelRenderer: the sections for the shadow maps. Called inside the dispatcher lock, after the loop over the visible sections.
level = replace_once(
    level,
    "shadow casters call",
    "            }\n"
    "         } finally {\n"
    "            this.sectionRenderDispatcher.unlock();\n"
    "         }\n"
    "      }\n"
    "\n"
    "      GpuBufferSlice[] chunkSectionInfos = RenderSystem.getDynamicUniforms()",
    "            }\n"
    f"            // {SHADOW_MARKER}: sections outside the view still shade what is in it (does nothing unless the pack has shadows).\n"
    "            this.vbvReportShadowCasters();\n"
    "         } finally {\n"
    "            this.sectionRenderDispatcher.unlock();\n"
    "         }\n"
    "      }\n"
    "\n"
    "      GpuBufferSlice[] chunkSectionInfos = RenderSystem.getDynamicUniforms()",
    LEVEL,
)

SHADOW_METHODS = f"""   // {SHADOW_MARKER}: for a shader pack's shadow maps, reports every section the game has already built within the shadow distance of
   // the camera, in view or not (a mountain behind the player still shades the ground in front of them). The nearest columns come
   // first, so the feed's limit cuts the far ones. Sections the game has not built yet (it builds what it sees) are not there to report.
   // Must be called with the section dispatcher locked, like the loop in prepareChunkRenders it follows.
   private void vbvReportShadowCasters() {{
      final int range = {PACK}.shadowRange(this.levelRenderState);
      if (range <= 0 || this.viewArea == null || this.sectionRenderDispatcher == null) {{
         return;
      }}

      final CameraRenderState shadowCamera = this.levelRenderState.cameraRenderState;
      final double camX = shadowCamera.pos.x;
      final double camY = shadowCamera.pos.y;
      final double camZ = shadowCamera.pos.z;
      final int centerX = Mth.floor(camX) >> 4;
      final int centerY = Mth.floor(camY) >> 4;
      final int centerZ = Mth.floor(camZ) >> 4;
      final int reach = (range + 16 + 15) / 16;
      // a section reaches up to 14 blocks (half its diagonal) from its centre
      final double maxDistance = range + 14.0;
      final double maxDistanceSq = maxDistance * maxDistance;
      final int minSectionY = Math.max(this.viewArea.minSectionY(), centerY - reach);
      final int maxSectionY = Math.min(this.viewArea.maxSectionY(), centerY + reach);
      final BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
      for (int ring = 0; ring <= reach; ring++) {{
         for (int dz = -ring; dz <= ring; dz++) {{
            // the first and last row of a ring are whole, the rows between only have the ring's two ends
            final int step = dz == -ring || dz == ring ? 1 : 2 * ring;
            for (int dx = -ring; dx <= ring; dx += step) {{
               for (int sectionY = minSectionY; sectionY <= maxSectionY; sectionY++) {{
                  final SectionRenderDispatcher.RenderSection section = this.viewArea.getRenderSectionAt(
                     probe.set((centerX + dx) << 4, sectionY << 4, (centerZ + dz) << 4)
                  );
                  if (section == null) {{
                     continue;
                  }}

                  final BlockPos origin = section.getRenderOrigin();
                  final double offsetX = origin.getX() + 8 - camX;
                  final double offsetY = origin.getY() + 8 - camY;
                  final double offsetZ = origin.getZ() + 8 - camZ;
                  if (offsetX * offsetX + offsetY * offsetY + offsetZ * offsetZ > maxDistanceSq) {{
                     continue;
                  }}

                  if (!this.vbvReportShadowSection(section, origin)) {{
                     return;
                  }}
               }}
            }}
         }}
      }}
   }}

   // {SHADOW_MARKER}: one section's draws, worked out the way prepareChunkRenders does for the visible ones. False when the feed is full.
   private boolean vbvReportShadowSection(final SectionRenderDispatcher.RenderSection section, final BlockPos renderOffset) {{
      final SectionMesh sectionMesh = section.getSectionMesh();
      for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {{
         final SectionMesh.SectionDraw draw = sectionMesh.getSectionDraw(layer);
         if (draw == null) {{
            continue;
         }}

         final SectionRenderDispatcher.RenderSectionBufferSlice slice = this.sectionRenderDispatcher.getRenderSectionSlice(sectionMesh, layer);
         if (slice == null || draw.hasCustomIndexBuffer() && slice.indexBuffer() == null) {{
            continue;
         }}

         final VertexFormat vertexFormat = layer.pipeline().getVertexFormatBinding(0);
         final GpuBuffer vertexBuffer = slice.vertexBuffer();
         int firstIndex = 0;
         GpuBuffer indexBuffer = null;
         IndexType indexType = null;
         if (draw.hasCustomIndexBuffer()) {{
            indexBuffer = slice.indexBuffer();
            indexType = draw.indexType();
            firstIndex = (int)(slice.indexBufferOffset() / indexType.bytes);
         }}

         final int baseVertex = (int)(slice.vertexBufferOffset() / vertexFormat.getVertexSize());
         if (!{FEED}.noteShadow(
            layer, vertexBuffer, indexBuffer, indexType, firstIndex, draw.indexCount(), baseVertex,
            vertexFormat.getVertexSize(), renderOffset.getX(), renderOffset.getY(), renderOffset.getZ()
         )) {{
            return false;
         }}
      }}

      return true;
   }}

"""
level = replace_once(
    level,
    "shadow casters methods",
    "   private void compileSections(final CameraRenderState camera) {\n",
    SHADOW_METHODS + "   private void compileSections(final CameraRenderState camera) {\n",
    LEVEL,
)

# 2. LevelRenderer: the opaque and the translucent terrain draws.
level = replace_once(
    level,
    "opaque terrain",
    "            chunkSectionsToRender.renderGroup(ChunkSectionLayerGroup.OPAQUE, this.chunkLayerSampler);\n",
    f"            if (!{PACK}.renderTerrain(this.levelRenderState, chunkSectionsToRender)) {{\n"
    "               chunkSectionsToRender.renderGroup(ChunkSectionLayerGroup.OPAQUE, this.chunkLayerSampler);\n"
    "            }\n",
    LEVEL,
)
level = replace_once(
    level,
    "translucent terrain",
    "            chunkSectionsToRender.renderGroup(ChunkSectionLayerGroup.TRANSLUCENT, this.chunkLayerSampler);\n",
    f"            if (!{PACK}.drewTerrain()) {{\n"
    "               chunkSectionsToRender.renderGroup(ChunkSectionLayerGroup.TRANSLUCENT, this.chunkLayerSampler);\n"
    "            }\n",
    LEVEL,
)

# 3. GameRenderer: the projection the level is finally drawn with.
game = replace_once(
    game,
    "level projection",
    "      RenderSystem.setProjectionMatrix(this.levelProjectionMatrixBuffer.getBuffer(projectionMatrix), ProjectionType.PERSPECTIVE);\n",
    f"      // {MARKER}: the shader pack needs the projection the level is drawn with (view bobbing included).\n"
    f"      {FEED}.levelProjection(projectionMatrix);\n"
    "      RenderSystem.setProjectionMatrix(this.levelProjectionMatrixBuffer.getBuffer(projectionMatrix), ProjectionType.PERSPECTIVE);\n",
    GAME,
)

# 4. The backend: install the bridge as soon as the device exists.
backend = replace_once(
    backend,
    "backend bridge",
    "\t\treturn new GpuDevice(new WebGL2Device(gl, defaultShaderSource, debugOptions), criticalShaderLoader);\n",
    f"\t\t// {MARKER}: lets the shader pack reach the GL context and the objects behind the game's buffers and textures.\n"
    "\t\tfinal WebGL2Device vbvDevice = new WebGL2Device(gl, defaultShaderSource, debugOptions);\n"
    f"\t\t{BRIDGE}.install(new VbvGlBridgeImpl(vbvDevice));\n"
    "\t\treturn new GpuDevice(vbvDevice, criticalShaderLoader);\n",
    BACKEND,
)

BRIDGE_SOURCE = f"""// {MARKER}: written by VBV/patch/patch_shaderpack_hooks.py. Lives in the backend's package because it needs the
// package-private state reset of the command encoder; the game only sees the {BRIDGE} interface.
package net.lax1dude.eaglercraft.v1_8.internal.webgl2;

import com.melonman106.vbvclient.VBVGlBridge;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.CommandEncoderBackend;
import com.mojang.blaze3d.textures.GpuTexture;
import org.teavm.jso.JSObject;

final class VbvGlBridgeImpl implements VBVGlBridge {{

	private final WebGL2Device device;

	VbvGlBridgeImpl(final WebGL2Device device) {{
		this.device = device;
	}}

	@Override
	public JSObject gl() {{
		return this.device.gl();
	}}

	@Override
	public JSObject buffer(final GpuBuffer buffer) {{
		return buffer instanceof WebGL2Buffer ? ((WebGL2Buffer) buffer).handle() : null;
	}}

	@Override
	public JSObject texture(final GpuTexture texture) {{
		return texture instanceof WebGL2Texture ? ((WebGL2Texture) texture).glId() : null;
	}}

	@Override
	public void engineStateChanged() {{
		// createCommandEncoder() hands back the device's one encoder (making it on first use); invalidateStateCache() makes it
		// forget the program, vertex array, pipeline and every cached binding, so its next draw sets all of them again.
		final CommandEncoderBackend encoder = this.device.createCommandEncoder();
		if (encoder instanceof WebGL2CommandEncoder) {{
			((WebGL2CommandEncoder) encoder).invalidateStateCache();
		}}
	}}
}}
"""

# Everything matched: write. The bridge class first, so a half-written tree never references a missing class.
bridge_path.write_text(BRIDGE_SOURCE, encoding="utf-8")
level_path.write_text(level, encoding="utf-8")
game_path.write_text(game, encoding="utf-8")
backend_path.write_text(backend, encoding="utf-8")
print("[VBV Shader packs] installed the terrain hooks (LevelRenderer x4 and the shadow caster scan, GameRenderer x1, WebGL2Backend x1) and the GL bridge")

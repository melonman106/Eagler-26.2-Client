#!/usr/bin/env python3
"""Let an OptiFine shader pack draw the world's terrain (shader pack support, step S4b).

Four places in the generated game, all of them one or two lines, and one small new class:

  1. LevelRenderer.prepareChunkRenders  - tells VBVShaderPackFeed a frame's draw list starts, and hands it every terrain draw the
                                          game builds (vertex/index buffer, first index, count, section origin, layer).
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

level = level_path.read_text(encoding="utf-8")
game = game_path.read_text(encoding="utf-8")
backend = backend_path.read_text(encoding="utf-8")

if MARKER in level and MARKER in game and MARKER in backend and bridge_path.is_file():
    print("[VBV Shader packs] game hooks already present")
    raise SystemExit(0)
if MARKER in level or MARKER in game or MARKER in backend:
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
print("[VBV Shader packs] installed the terrain hooks (LevelRenderer x4, GameRenderer x1, WebGL2Backend x1) and the GL bridge")

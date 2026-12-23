#!/usr/bin/env python3
"""Restore cloud rendering on the WebGL2 client.

The 26.2 setup kit's resource overlay replaces ``rendertype_clouds.vsh`` with a stub whose own
comment says "World cloud rendering wiring is deferred", and the generated ``CloudRenderer`` skips
the whole cloud pass on every web backend because WebGL2 cannot bind a texel buffer. The base
resource is restored to the stock integer ``isamplerBuffer`` shader (desktop keeps its texel buffer),
and the web path is rebuilt around an ``R8_SINT`` 2D texture:

  1. ``rendertype_clouds.vsh``          - stock isamplerBuffer declaration and integer fetches.
  2. ``EaglerHosted``                  - a flag saying the WebGL2 backend is the active one.
  3. ``ClientMain``                    - set the flag when WebGL2 is selected (the default).
  4. ``WebGL2ShaderTranslator``        - rewrite isamplerBuffer cloud shaders for WebGL2.
  5. ``WebGL2Program``                 - bind a used texel-buffer uniform as a sampler.
  6. ``WebGL2CommandEncoder``          - upload R8_SINT textures as GL_BYTE/Int8Array.
  7. ``CloudRenderer``                 - upload the face list to a 2D texture and bind it.

Resource packs still win: the cloud texture is loaded through the normal ResourceManager
(``textures/environment/clouds.png``), and a pack's ``shaders/core/rendertype_clouds`` override is
rewritten by the same translator pass as the built-in shader. Every anchor must match exactly once
and the result is verified, so a future workspace change fails the build instead of silently
turning clouds off again.
"""
from pathlib import Path
import sys

MARKER = "VBV_CLOUD_TEXTURE"
WRAP_MARKER = "VBV_CLOUD_WRAP"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

ROOT = Path(sys.argv[1]).resolve()
GAME = ROOT / "game" / "src" / "main" / "java"
PLATFORM = ROOT / "platform-teavm" / "src" / "main" / "java"
SHADERS = ROOT / "game" / "src" / "main" / "resources" / "assets" / "minecraft" / "shaders" / "core"

CLOUD_RENDERER = GAME / "net" / "minecraft" / "client" / "renderer" / "CloudRenderer.java"
EAGLER_HOSTED = GAME / "net" / "lax1dude" / "eaglercraft" / "v1_8" / "minecraft" / "EaglerHosted.java"
TRANSLATOR = (
    PLATFORM
    / "net"
    / "lax1dude"
    / "eaglercraft"
    / "v1_8"
    / "internal"
    / "webgl2"
    / "WebGL2ShaderTranslator.java"
)
PROGRAM = PLATFORM / "net" / "lax1dude" / "eaglercraft" / "v1_8" / "internal" / "webgl2" / "WebGL2Program.java"
ENCODER = (
    PLATFORM
    / "net"
    / "lax1dude"
    / "eaglercraft"
    / "v1_8"
    / "internal"
    / "webgl2"
    / "WebGL2CommandEncoder.java"
)
CLIENT_MAIN = PLATFORM / "net" / "lax1dude" / "eaglercraft" / "v1_8" / "internal" / "teavm" / "ClientMain.java"
CLOUD_SHADER = SHADERS / "rendertype_clouds.vsh"

if (GAME / "com" / "mojang" / "renderpearl").is_dir():
    # Eaglercraft 26.4.1 already draws clouds on the web target: the cloud shader uses the
    # EAGLER_TEXEL_FETCH_BUFFER macro and the WebGL2 command encoder emulates uniform texel
    # buffers as integer 2D textures (bindTexelBuffer). The 26.2 setup-kit stub shader this
    # script repaired does not exist there, so nothing needs to be patched.
    print("[VBV Cloud] 26.4.1 WebGL2 backend already renders clouds; cloud shader patch skipped")
    raise SystemExit(0)


def read(path):
    if not path.is_file():
        raise SystemExit(f"::error::Cloud rendering patch target is missing: {path}")
    return path.read_text(encoding="utf-8")


def write(path, text, label):
    if MARKER not in text:
        raise SystemExit(f"::error::The {label} patch did not leave its {MARKER} marker behind")
    path.write_text(text, encoding="utf-8")


def replace_once(text, old, new, label):
    count = text.count(old)
    if count != 1:
        raise SystemExit(
            f"::error::Cloud rendering anchor '{label}' matched {count} time(s); expected exactly 1"
        )
    return text.replace(old, new, 1)


def patch_shader():
    text = read(CLOUD_SHADER)
    stub_comment = (
        "// WebGL2/GLSL-ES 3.00 has no texture buffer objects (isamplerBuffer); the\n"
        "// browser-equivalent is an integer 2D texture sampled by texel index along row 0.\n"
        "// The platform binds CloudFaces as an R32I isampler2D on the web target. (World\n"
        "// cloud rendering wiring is deferred; this compiles/links so the required core\n"
        "// pipeline set loads for the title screen.)\n"
    )
    stock_note = (
        "// VBV_CLOUD_TEXTURE: stock integer texel-buffer fetch. The WebGL2 shader translator\n"
        "// rewrites it to a row-packed R8_SINT 2D texture; desktop keeps the real texel buffer.\n"
    )
    changed = False
    # Upstream declares an *integer* buffer (isamplerBuffer). An earlier revision of this
    # patch restored a float samplerBuffer, which cannot feed the shader's int fetches; fix
    # any tree that already carries that form before the marker check below.
    if "uniform samplerBuffer CloudFaces;" in text:
        text = text.replace("uniform samplerBuffer CloudFaces;", "uniform isamplerBuffer CloudFaces;", 1)
        changed = True
    if MARKER not in text:
        if "uniform highp isampler2D CloudFaces;" in text:
            text = text.replace(stub_comment, "", 1)
            text = text.replace(
                "uniform highp isampler2D CloudFaces;", stock_note + "uniform isamplerBuffer CloudFaces;", 1
            )
            text = text.replace("texelFetch(CloudFaces, ivec2(index, 0), 0)", "texelFetch(CloudFaces, index)", 1)
            text = text.replace(
                "texelFetch(CloudFaces, ivec2(index + 1, 0), 0)", "texelFetch(CloudFaces, index + 1)", 1
            )
            text = text.replace(
                "texelFetch(CloudFaces, ivec2(index + 2, 0), 0)", "texelFetch(CloudFaces, index + 2)", 1
            )
        elif "uniform isamplerBuffer CloudFaces;" in text:
            text = text.replace(
                "uniform isamplerBuffer CloudFaces;",
                stock_note + "uniform isamplerBuffer CloudFaces;",
                1,
            )
        else:
            raise SystemExit(
                "::error::rendertype_clouds.vsh is neither the setup-kit stub nor the stock texel-buffer shader"
            )
        changed = True
    if not changed:
        return "already patched"

    required = (
        MARKER,
        "uniform isamplerBuffer CloudFaces;",
        "texelFetch(CloudFaces, index)",
        "texelFetch(CloudFaces, index + 1)",
        "texelFetch(CloudFaces, index + 2)",
    )
    missing = [token for token in required if token not in text]
    if missing:
        raise SystemExit("::error::Cloud shader restore is incomplete; missing: " + ", ".join(missing))
    if "isampler2D" in text:
        raise SystemExit("::error::The cloud shader still declares a 2D integer sampler in the base resource")
    write(CLOUD_SHADER, text, "cloud shader")
    return "restored the stock isamplerBuffer shader"


def patch_cloud_renderer():
    text = read(CLOUD_RENDERER)
    if MARKER in text:
        return "already patched"

    text = replace_once(
        text,
        "import com.mojang.blaze3d.PrimitiveTopology;\n",
        "import com.mojang.blaze3d.GpuFormat;\nimport com.mojang.blaze3d.PrimitiveTopology;\n",
        "CloudRenderer GpuFormat import",
    )
    text = replace_once(
        text,
        "import com.mojang.blaze3d.textures.GpuTextureView;\n",
        "import com.mojang.blaze3d.textures.FilterMode;\n"
        "import com.mojang.blaze3d.textures.GpuTexture;\n"
        "import com.mojang.blaze3d.textures.GpuTextureView;\n",
        "CloudRenderer texture imports",
    )
    text = replace_once(
        text,
        "   private @Nullable MappableRingBuffer utb;\n",
        "   private @Nullable MappableRingBuffer utb;\n"
        "   // VBV_CLOUD_TEXTURE: WebGL2 cloud faces live in an R8_SINT 2D texture; there is no texel buffer.\n"
        "   private static final int WEB_CLOUD_FACES_WIDTH = com.melonman106.vbvclient.VBVCloudShader.CLOUD_FACES_TEXTURE_WIDTH;\n"
        "   private @Nullable ByteBuffer cloudFacesBytes;\n"
        "   private @Nullable GpuTexture cloudFacesTexture;\n"
        "   private @Nullable GpuTextureView cloudFacesView;\n",
        "CloudRenderer fields",
    )
    text = replace_once(
        text,
        "      // Eagler (web): the clouds pipeline samples a TEXEL_BUFFER (isamplerBuffer ->\n"
        "      // isampler2D rewrite) that the WebGL2 backend cannot bind \u2014 the unset integer\n"
        "      // sampler then fails ANGLE validation on EVERY draw (\"Mismatch between texture\n"
        "      // format and sampler type\", 256+/frame until Chrome's error cap). Skip clouds\n"
        "      // entirely until the WebGPU backend restores them properly.\n"
        "      if (net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.webGpuBackendFactory != null) {\n"
        "         return;\n"
        "      }\n",
        "      // VBV_CLOUD_TEXTURE: WebGL2 renders clouds from an R8_SINT 2D texture (the web shader\n"
        "      // translator rewrites the stock isamplerBuffer fetch); the experimental WebGPU backend\n"
        "      // still has no cloud pass.\n"
        "      final boolean webGl2 = net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.webGl2Backend;\n"
        "      if (net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.webGpuBackendFactory != null\n"
        "            && !webGl2) {\n"
        "         return;\n"
        "      }\n",
        "CloudRenderer web guard",
    )
    text = replace_once(
        text,
        "         int utbSize = getSizeForCloudDistance(radiusCells);\n"
        "         if (this.utb == null || this.utb.currentBuffer().size() != utbSize) {\n",
        "         int utbSize = getSizeForCloudDistance(radiusCells);\n"
        "         // VBV_CLOUD_TEXTURE: WebGL2 uploads the face list to an R8_SINT 2D texture instead.\n"
        "         if (!webGl2 && (this.utb == null || this.utb.currentBuffer().size() != utbSize)) {\n",
        "CloudRenderer UTB allocation",
    )
    text = replace_once(
        text,
        "            this.utb.rotate();\n"
        "\n"
        "            try (GpuBufferSlice.MappedView view = this.utb.currentBuffer().map(false, true)) {\n"
        "               this.buildMesh(relativeCameraPos, view.data(), cellX, cellZ, fancyClouds, radiusCells);\n"
        "               this.quadCount = view.data().position() / 3;\n"
        "            }\n",
        "            if (webGl2) {\n"
        "               this.buildWebCloudFaces(relativeCameraPos, cellX, cellZ, fancyClouds, radiusCells, utbSize);\n"
        "            } else {\n"
        "               this.utb.rotate();\n"
        "\n"
        "               try (GpuBufferSlice.MappedView view = this.utb.currentBuffer().map(false, true)) {\n"
        "                  this.buildMesh(relativeCameraPos, view.data(), cellX, cellZ, fancyClouds, radiusCells);\n"
        "                  this.quadCount = view.data().position() / 3;\n"
        "               }\n"
        "            }\n",
        "CloudRenderer mesh build",
    )
    text = replace_once(
        text,
        "               renderPass.setUniform(\"CloudFaces\", this.utb.currentBuffer());\n",
        "               if (webGl2) {\n"
        "                  renderPass.bindTexture(\n"
        "                     \"CloudFaces\",\n"
        "                     this.cloudFacesView,\n"
        "                     RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)\n"
        "                  );\n"
        "               } else {\n"
        "                  renderPass.setUniform(\"CloudFaces\", this.utb.currentBuffer());\n"
        "               }\n",
        "CloudRenderer CloudFaces binding",
    )
    text = replace_once(
        text,
        "   public void markForRebuild() {\n",
        "   /** VBV_CLOUD_TEXTURE: pack the face list into an R8_SINT texture for the WebGL2 shader. */\n"
        "   private void buildWebCloudFaces(\n"
        "      final CloudRenderer.RelativeCameraPos relativePos,\n"
        "      final int centerCellX,\n"
        "      final int centerCellZ,\n"
        "      final boolean extrude,\n"
        "      final int radiusCells,\n"
        "      final int utbSize\n"
        "   ) {\n"
        "      // One padded buffer, reused for every rebuild: the tail of the last row is never\n"
        "      // fetched (the shader only reads indices below quadCount * 3).\n"
        "      final int width = WEB_CLOUD_FACES_WIDTH;\n"
        "      final int padded = width * Math.max(1, (utbSize + width - 1) / width);\n"
        "      if (this.cloudFacesBytes == null || this.cloudFacesBytes.capacity() < padded) {\n"
        "         this.cloudFacesBytes = ByteBuffer.allocate(padded);\n"
        "      }\n"
        "\n"
        "      final ByteBuffer mesh = this.cloudFacesBytes;\n"
        "      mesh.clear();\n"
        "      this.buildMesh(relativePos, mesh, centerCellX, centerCellZ, extrude, radiusCells);\n"
        "      final int used = mesh.position();\n"
        "      this.quadCount = used / 3;\n"
        "      final int height = Math.max(1, (used + width - 1) / width);\n"
        "      mesh.flip();\n"
        "      mesh.limit(width * height);\n"
        "\n"
        "      GpuTexture texture = this.cloudFacesTexture;\n"
        "      if (texture == null || texture.getWidth(0) != width || texture.getHeight(0) < height) {\n"
        "         if (this.cloudFacesView != null) {\n"
        "            this.cloudFacesView.close();\n"
        "            this.cloudFacesView = null;\n"
        "         }\n"
        "         if (texture != null) {\n"
        "            texture.close();\n"
        "         }\n"
        "         texture = RenderSystem.getDevice()\n"
        "            .createTexture(\n"
        "               () -> \"VBV cloud faces\",\n"
        "               GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,\n"
        "               GpuFormat.R8_SINT,\n"
        "               width,\n"
        "               height,\n"
        "               1,\n"
        "               1\n"
        "            );\n"
        "         this.cloudFacesTexture = texture;\n"
        "         this.cloudFacesView = RenderSystem.getDevice().createTextureView(texture);\n"
        "      }\n"
        "\n"
        "      RenderSystem.getDevice()\n"
        "         .createCommandEncoder()\n"
        "         .writeToTexture(texture, mesh, 0, 0, 0, 0, width, height);\n"
        "   }\n"
        "\n"
        "   public void markForRebuild() {\n",
        "CloudRenderer texture upload",
    )
    text = replace_once(
        text,
        "   public void close() {\n"
        "      this.ubo.close();\n"
        "      if (this.utb != null) {\n"
        "         this.utb.close();\n"
        "      }\n"
        "   }\n",
        "   public void close() {\n"
        "      this.ubo.close();\n"
        "      if (this.utb != null) {\n"
        "         this.utb.close();\n"
        "      }\n"
        "      // VBV_CLOUD_TEXTURE\n"
        "      if (this.cloudFacesView != null) {\n"
        "         this.cloudFacesView.close();\n"
        "         this.cloudFacesView = null;\n"
        "      }\n"
        "      if (this.cloudFacesTexture != null) {\n"
        "         this.cloudFacesTexture.close();\n"
        "         this.cloudFacesTexture = null;\n"
        "      }\n"
        "      this.cloudFacesBytes = null;\n"
        "   }\n",
        "CloudRenderer close",
    )
    write(CLOUD_RENDERER, text, "CloudRenderer")
    return "installed the WebGL2 cloud-texture render path"


def patch_eagler_hosted():
    text = read(EAGLER_HOSTED)
    if MARKER in text:
        return "already patched"
    anchor = (
        "\tpublic static java.util.function.Supplier<com.mojang.blaze3d.systems.GpuBackend> webGpuBackendFactory = null;\n"
    )
    text = replace_once(
        text,
        anchor,
        anchor
        + "\n"
        + "\t/**\n"
        + "\t * VBV_CLOUD_TEXTURE: true when ClientMain selected the WebGL2 backend (the default web\n"
        + "\t * client). CloudRenderer uploads cloud faces to an R8_SINT 2D texture there, because\n"
        + "\t * WebGL2 has no texture buffers. False for the experimental WebGPU backend.\n"
        + "\t */\n"
        + "\tpublic static boolean webGl2Backend = false;\n",
        "EaglerHosted webGl2Backend",
    )
    write(EAGLER_HOSTED, text, "EaglerHosted")
    return "added the WebGL2 backend flag"


def patch_client_main():
    text = read(CLIENT_MAIN)
    if MARKER in text:
        return "already patched"
    text = replace_once(
        text,
        "\t\t\t\t\t\t() -> new net.lax1dude.eaglercraft.v1_8.internal.webgpu.WebGPUBackend();\n",
        "\t\t\t\t\t\t() -> new net.lax1dude.eaglercraft.v1_8.internal.webgpu.WebGPUBackend();\n"
        "\t\t\t\tnet.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.webGl2Backend = false; // VBV_CLOUD_TEXTURE\n",
        "ClientMain WebGPU flag",
    )
    text = replace_once(
        text,
        "\t\t\t\t\t\t() -> new net.lax1dude.eaglercraft.v1_8.internal.webgl2.WebGL2Backend();\n",
        "\t\t\t\t\t\t() -> new net.lax1dude.eaglercraft.v1_8.internal.webgl2.WebGL2Backend();\n"
        "\t\t\t\tnet.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.webGl2Backend = true; // VBV_CLOUD_TEXTURE\n",
        "ClientMain WebGL2 flag",
    )
    write(CLIENT_MAIN, text, "ClientMain")
    return "marked the selected web backend in ClientMain"


def patch_translator():
    text = read(TRANSLATOR)
    if MARKER in text:
        return "already patched"
    old_translate = (
        "\tpublic static String translate(final String source, final ShaderType type) {\n"
        "\t\tvalidateCompatible(source);\n"
        "\t\tString precision = type == ShaderType.FRAGMENT ? FRAGMENT_PRECISION : VERTEX_PRECISION;\n"
        "\t\tint versionIdx = source.indexOf(\"#version\");\n"
        "\t\tif (versionIdx < 0) {\n"
        "\t\t\t// no version directive at all \u2014 prepend a full ES header\n"
        "\t\t\treturn ES_HEADER + EAGLER_PACK_HEADER + precision + source;\n"
        "\t\t}\n"
        "\n"
        "\t\t// find the end of the #version line\n"
        "\t\tint lineEnd = source.indexOf('\\n', versionIdx);\n"
        "\t\tif (lineEnd < 0) {\n"
        "\t\t\tlineEnd = source.length();\n"
        "\t\t}\n"
        "\n"
        "\t\tString before = source.substring(0, versionIdx);\n"
        "\t\tString after = lineEnd < source.length() ? source.substring(lineEnd + 1) : \"\";\n"
        "\n"
        "\t\tStringBuilder sb = new StringBuilder(source.length() + 128);\n"
        "\t\tsb.append(before);\n"
        "\t\tsb.append(ES_HEADER);\n"
        "\t\tsb.append(EAGLER_PACK_HEADER);\n"
        "\t\t// only inject default precision if the shader doesn't set its own first\n"
        "\t\tif (!after.contains(\"precision \")) {\n"
        "\t\t\tsb.append(precision);\n"
        "\t\t}\n"
        "\t\tsb.append(after);\n"
        "\t\treturn sb.toString();\n"
        "\t}\n"
    )
    new_translate = (
        "\tpublic static String translate(final String source, final ShaderType type) {\n"
        "\t\t// VBV_CLOUD_TEXTURE: the stock cloud shader (and any resource-pack override of it) uses\n"
        "\t\t// an isamplerBuffer, which WebGL2 cannot bind. Rewrite those fetches to the row-packed\n"
        "\t\t// R8_SINT 2D texture before validating; anything the rewrite cannot handle is still\n"
        "\t\t// rejected by validateCompatible below instead of compiling half-rewritten.\n"
        "\t\tfinal String translated = com.melonman106.vbvclient.VBVCloudShader.forWebGl2(source);\n"
        "\t\tvalidateCompatible(translated);\n"
        "\t\tString precision = type == ShaderType.FRAGMENT ? FRAGMENT_PRECISION : VERTEX_PRECISION;\n"
        "\t\tint versionIdx = translated.indexOf(\"#version\");\n"
        "\t\tif (versionIdx < 0) {\n"
        "\t\t\t// no version directive at all \u2014 prepend a full ES header\n"
        "\t\t\treturn ES_HEADER + EAGLER_PACK_HEADER + SAMPLER_PRECISION + precision + translated;\n"
        "\t\t}\n"
        "\n"
        "\t\t// find the end of the #version line\n"
        "\t\tint lineEnd = translated.indexOf('\\n', versionIdx);\n"
        "\t\tif (lineEnd < 0) {\n"
        "\t\t\tlineEnd = translated.length();\n"
        "\t\t}\n"
        "\n"
        "\t\tString before = translated.substring(0, versionIdx);\n"
        "\t\tString after = lineEnd < translated.length() ? translated.substring(lineEnd + 1) : \"\";\n"
        "\n"
        "\t\tStringBuilder sb = new StringBuilder(translated.length() + 128);\n"
        "\t\tsb.append(before);\n"
        "\t\tsb.append(ES_HEADER);\n"
        "\t\tsb.append(EAGLER_PACK_HEADER);\n"
        "\t\t// VBV_CLOUD_TEXTURE: isampler2D needs a default precision now that the cloud fetch is\n"
        "\t\t// an integer texture instead of a texel buffer.\n"
        "\t\tsb.append(SAMPLER_PRECISION);\n"
        "\t\t// only inject default precision if the shader doesn't set its own first\n"
        "\t\tif (!after.contains(\"precision \")) {\n"
        "\t\t\tsb.append(precision);\n"
        "\t\t}\n"
        "\t\tsb.append(after);\n"
        "\t\treturn sb.toString();\n"
        "\t}\n"
    )
    text = replace_once(text, old_translate, new_translate, "WebGL2ShaderTranslator translate")
    text = replace_once(
        text,
        "\tprivate static final String VERTEX_PRECISION =\n"
        "\t\t\t\"precision highp float;\\nprecision highp int;\\n\";\n",
        "\tprivate static final String VERTEX_PRECISION =\n"
        "\t\t\t\"precision highp float;\\nprecision highp int;\\n\";\n"
        "\t// VBV_CLOUD_TEXTURE: needed once a buffer sampler has become an isampler2D.\n"
        "\tprivate static final String SAMPLER_PRECISION = \"precision highp isampler2D;\\n\";\n",
        "WebGL2ShaderTranslator sampler precision",
    )
    write(TRANSLATOR, text, "WebGL2ShaderTranslator")
    return "added the cloud shader rewrite to the WebGL2 translator"


def patch_program():
    text = read(PROGRAM)
    if MARKER in text:
        return "already patched"
    text = replace_once(
        text,
        "\t\t\t\tcase TEXEL_BUFFER -> {\n"
        "\t\t\t\t\t// WebGL2 has no texel buffers; the recon rewrites the only consumer\n"
        "\t\t\t\t\t// (clouds isamplerBuffer) out of the web shader set.\n"
        "\t\t\t\t\tSystem.err.println(\"eagler-webgl2: TEXEL_BUFFER uniform '\" + uniformName\n"
        "\t\t\t\t\t\t\t+ \"' is unsupported on WebGL2 (TODO 3.3b: clouds rewrite)\");\n"
        "\t\t\t\t}\n",
        "\t\t\t\tcase TEXEL_BUFFER -> {\n"
        "\t\t\t\t\t// VBV_CLOUD_TEXTURE: the translator rewrites texel-buffer samplers to an\n"
        "\t\t\t\t\t// integer 2D texture, so a used uniform binds like a sampler, matching\n"
        "\t\t\t\t\t// GlProgram's Utb index assignment.\n"
        "\t\t\t\t\tWebGLUniformLocation location = this.gl.getUniformLocation(this.programId, uniformName);\n"
        "\t\t\t\t\tif (location != null) {\n"
        "\t\t\t\t\t\tthis.uniformsByName.put(uniformName, new WebGL2Uniform.Sampler(location, nextSamplerIndex++));\n"
        "\t\t\t\t\t} else {\n"
        "\t\t\t\t\t\tSystem.err.println(\"eagler-webgl2: TEXEL_BUFFER uniform '\" + uniformName\n"
        "\t\t\t\t\t\t\t\t+ \"' is not used by \" + this.debugLabel);\n"
        "\t\t\t\t\t}\n"
        "\t\t\t\t}\n",
        "WebGL2Program texel-buffer sampler",
    )
    write(PROGRAM, text, "WebGL2Program")
    return "bound texel-buffer uniforms as samplers in WebGL2Program"


def patch_encoder():
    text = read(ENCODER)
    if MARKER in text:
        return "already patched"
    text = replace_once(
        text,
        "\t\tthis.gl.pixelStorei(WebGL2Const.GL_UNPACK_ALIGNMENT, destination.getFormat().componentCount());\n"
        "\t\tthis.gl.texSubImage2D(target, mipLevel, destX, destY, width, height, WebGL2Const.toGlExternalId(destination.getFormat()), 5121, asUint8(source));\n",
        "\t\tthis.gl.pixelStorei(WebGL2Const.GL_UNPACK_ALIGNMENT, destination.getFormat().componentCount());\n"
        "\t\t// VBV_CLOUD_TEXTURE: the R8_SINT cloud-face texture needs GL_BYTE + Int8Array;\n"
        "\t\t// every other ByteBuffer upload stays unsigned byte.\n"
        "\t\tif (destination.getFormat() == com.mojang.blaze3d.GpuFormat.R8_SINT) {\n"
        "\t\t\tthis.gl.texSubImage2D(target, mipLevel, destX, destY, width, height,\n"
        "\t\t\t\t\tWebGL2Const.toGlExternalId(destination.getFormat()), 5120, asInt8(source));\n"
        "\t\t} else {\n"
        "\t\t\tthis.gl.texSubImage2D(target, mipLevel, destX, destY, width, height,\n"
        "\t\t\t\t\tWebGL2Const.toGlExternalId(destination.getFormat()), 5121, asUint8(source));\n"
        "\t\t}\n",
        "WebGL2CommandEncoder R8_SINT upload",
    )
    write(ENCODER, text, "WebGL2CommandEncoder")
    return "taught ByteBuffer texture uploads about R8_SINT"


def patch_cloud_texture_wrap():
    """Wraps east/west neighbours on the texture width, so non-square cloud textures work."""
    text = read(CLOUD_RENDERER)
    if WRAP_MARKER in text:
        return "already patched"
    text = replace_once(
        text,
        "Math.floorMod(x + 1, height)",
        "Math.floorMod(x + 1, width)",
        "cloud texture east wrap",
    )
    text = replace_once(
        text,
        "Math.floorMod(x - 1, height)",
        "Math.floorMod(x - 1, width)",
        "cloud texture west wrap",
    )
    text = replace_once(
        text,
        "         long[] cells = new long[width * height];\n",
        "         // VBV_CLOUD_WRAP: east/west wrap on width, so non-square pack textures are correct.\n"
        "         long[] cells = new long[width * height];\n",
        "cloud texture wrap marker",
    )
    write(CLOUD_RENDERER, text, "CloudRenderer texture wrap")
    return "fixed the cloud texture neighbour wrap for non-square pack textures"


def main():
    results = [
        patch_shader(),
        patch_cloud_renderer(),
        patch_cloud_texture_wrap(),
        patch_eagler_hosted(),
        patch_client_main(),
        patch_translator(),
        patch_program(),
        patch_encoder(),
    ]
    for result in results:
        print(f"[VBV clouds] {result}")


if __name__ == "__main__":
    main()

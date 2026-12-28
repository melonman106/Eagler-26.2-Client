#!/usr/bin/env python3
"""Inject the VBV client into a generated Eaglercraft 26.4.1 source project.

Usage:
    python3 VBV/patch/apply_vbv_patch_26_4.py <generated-26.4.1-project>

This is the 26.4.1 counterpart of ``apply_vbv_patch.py`` (which stays the
26.2 runner used by workflow 02). It copies the VBV Java sources and the
Fabric compatibility shims, installs the VBV resources, icons, panorama and
the ModsPack resource-pack layers, installs the core 26.4.1 Java hooks
(credit line, HUD callbacks, BetterF3, Gamma Utils lightmap, title/pause
Mods buttons, V/M hotkeys and keybind dispatch, VBV startup/tick/close), and
then runs the same ordered patch stages as the 26.2 pipeline. Finally it runs
via_hooks_26_4.py (ViaVersion dependency, teavm-compat replacements and the
per-server protocol hooks).

Set VBV_PATCH_KEEP_GOING=1 to log failing stages and continue instead of
stopping at the first failure (development aid).
"""
from pathlib import Path
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import zipfile
import zlib

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated Eaglercraft 26.4.1 project path was not supplied")

CLIENT_SIDE = Path(__file__).resolve().parent.parent
REPO_ROOT = CLIENT_SIDE.parent
PATCH_DIR = CLIENT_SIDE / "patch"
ROOT = Path(sys.argv[1]).resolve()
JAVA = ROOT / "game" / "src" / "main" / "java"
RES = ROOT / "game" / "src" / "main" / "resources"
SOURCE = CLIENT_SIDE / "src-26.4/main/java/com/melonman106/vbvclient"
FABRIC_API_SOURCE = CLIENT_SIDE / "src-26.4/main/java/net/fabricmc"
MODS_PACK = REPO_ROOT / "ModsPack"
KEEP_GOING = os.environ.get("VBV_PATCH_KEEP_GOING") == "1"

if not ROOT.is_dir():
    raise SystemExit(f"Generated project directory missing: {ROOT}")
if not (JAVA / "net/minecraft/client/Minecraft.java").is_file() or not (JAVA / "com/mojang/renderpearl").is_dir():
    raise SystemExit(f"Not a generated Eaglercraft 26.4.1 project: {ROOT}")
if not SOURCE.is_dir():
    raise SystemExit(f"VBV source directory missing: {SOURCE}")
if not FABRIC_API_SOURCE.is_dir():
    raise SystemExit(f"Fabric namespace shim sources are missing: {FABRIC_API_SOURCE}")

print("[VBV 26.4] injecting into", ROOT)


# ---------------------------------------------------------------------------
# Utilities
# ---------------------------------------------------------------------------

def find_method_end(text, method_start):
    brace = text.find("{", method_start)
    if brace < 0:
        return None
    depth = 0
    in_string = False
    in_char = False
    in_line_comment = False
    in_block_comment = False
    escaped = False
    i = brace
    while i < len(text):
        c = text[i]
        n = text[i + 1] if i + 1 < len(text) else ""
        if in_line_comment:
            if c == "\n":
                in_line_comment = False
        elif in_block_comment:
            if c == "*" and n == "/":
                in_block_comment = False
                i += 1
        elif in_string:
            if escaped:
                escaped = False
            elif c == "\\":
                escaped = True
            elif c == '"':
                in_string = False
        elif in_char:
            if escaped:
                escaped = False
            elif c == "\\":
                escaped = True
            elif c == "'":
                in_char = False
        else:
            if c == "/" and n == "/":
                in_line_comment = True
                i += 1
            elif c == "/" and n == "*":
                in_block_comment = True
                i += 1
            elif c == '"':
                in_string = True
            elif c == "'":
                in_char = True
            elif c == "{":
                depth += 1
            elif c == "}":
                depth -= 1
                if depth == 0:
                    return i
        i += 1
    return None


def java_string(value):
    return json.dumps(str(value), ensure_ascii=False)


def text_from_component(value):
    if isinstance(value, str):
        return value
    if isinstance(value, list):
        return "".join(text_from_component(v) for v in value)
    if isinstance(value, dict):
        if "text" in value:
            return text_from_component(value["text"])
        if "translate" in value:
            return str(value["translate"])
        if "extra" in value:
            return text_from_component(value["extra"])
    return str(value)


def safe_mod_id(stem):
    value = re.sub(r"[^a-zA-Z0-9._-]+", "-", stem.strip().lower())
    value = re.sub(r"-+", "-", value).strip("-._")
    return value or "resource-pack-mod"


def display_name(stem):
    value = re.sub(r"[_-]+", " ", stem).strip()
    return value or "Resource Pack Mod"


def find_zip_root(names):
    normalized = [n.replace("\\", "/").lstrip("/") for n in names]
    for name in normalized:
        if name == "pack.mcmeta":
            return ""
    for prefix in sorted({n.split("/", 1)[0] for n in normalized if "/" in n}):
        if f"{prefix}/pack.mcmeta" in normalized:
            return prefix + "/"
    return ""


def read_pack_metadata(zf, root):
    description = None
    meta_name = root + "pack.mcmeta"
    try:
        raw = zf.read(meta_name).decode("utf-8")
        meta = json.loads(raw)
        pack = meta.get("pack", {}) if isinstance(meta, dict) else {}
        if isinstance(pack, dict) and "description" in pack:
            description = text_from_component(pack["description"]).strip()
    except (KeyError, UnicodeDecodeError, json.JSONDecodeError):
        pass
    return description


# ---------------------------------------------------------------------------
# 1. Main-menu modder credit
# ---------------------------------------------------------------------------

version_files = list(ROOT.rglob("EaglercraftVersion.java"))
version_file = next((p for p in version_files if "platform" in p.parts and "src" in p.parts), None)
if version_file is None:
    raise SystemExit("EaglercraftVersion.java was not found; cannot add main-menu modder credit")
version_src = version_file.read_text(encoding="utf-8")
old_credit = 'public static final String mainMenuStringF = "Made by " + projectForkVendor;'
new_credit = 'public static final String mainMenuStringF = "Made by " + projectForkVendor + " | Modded by Melonman106";'
if new_credit in version_src:
    print("Main-menu modder credit already present.")
elif old_credit in version_src:
    version_file.write_text(version_src.replace(old_credit, new_credit, 1), encoding="utf-8")
    print("Added 'Modded by Melonman106' beside the existing upstream main-menu credit.")
else:
    raise SystemExit("Expected mainMenuStringF attribution was not found; refusing to patch an unknown version file")


# ---------------------------------------------------------------------------
# 2. Copy VBV Java sources and Fabric shims
# ---------------------------------------------------------------------------

DEST = JAVA / "com/melonman106/vbvclient"
DEST.mkdir(parents=True, exist_ok=True)
source_files = sorted(SOURCE.rglob("*.java"))
for src in source_files:
    relative = src.relative_to(SOURCE)
    target = DEST / relative
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(src, target)
print("Copied", len(source_files), "VBV Java files (including subpackages) to", DEST)

fabric_api_dest = JAVA / "net/fabricmc"
shutil.copytree(FABRIC_API_SOURCE, fabric_api_dest, dirs_exist_ok=True)
print("Copied Eagler Fabric namespace shims to", fabric_api_dest)


# ---------------------------------------------------------------------------
# 3. Resources: icons, language strings, textures, panorama
# ---------------------------------------------------------------------------

GENERATED_PACK_CLASS = DEST / "VBVGeneratedPackMods.java"
RESOURCE_ROOT = RES
RESOURCE_ROOT.mkdir(parents=True, exist_ok=True)
GENERATED_PACK_RESOURCE_ROOT = RESOURCE_ROOT / "assets" / "vbvclient" / "mods"
GENERATED_PACK_ICON_ROOT = RESOURCE_ROOT / "assets" / "vbvclient" / "textures" / "mods"

PACK_ICON_DIR = CLIENT_SIDE / "PackIcons"
NATIVE_PACK_ICONS = {
    "viabackportvisuals-client": "ModMenu.png",
    "ukus-armor-hud": "AmourHud.png",
    "simple-hud-enhanced": "ModMenu.png",
    "mouse-tweaks": "MouseTweaks.jpg",
    "appleskin": "AppleSkin.png",
    "gamma-utils": "gamma.png",
    "zoomify": "Zoomify.png",
    "betterf3": "BetterF3.png",
    "vbv-minimap": "Worldmap.png",
    "jade": "Jade.png",
    "shulkerboxtooltip": "ModMenu.png",
}


def install_native_pack_icons():
    from PIL import Image
    copied = 0
    for mod_id, filename in NATIVE_PACK_ICONS.items():
        source = PACK_ICON_DIR / filename
        if not source.is_file():
            raise SystemExit(f"Required VBV mod icon is missing: {source}")
        destination = RESOURCE_ROOT / "assets" / "vbvclient" / "textures" / "mods" / f"{mod_id}.png"
        destination.parent.mkdir(parents=True, exist_ok=True)
        try:
            with Image.open(source) as image:
                image.convert("RGBA").resize((64, 64), Image.Resampling.LANCZOS).save(destination, format="PNG")
        except Exception as exc:
            raise SystemExit(f"Could not process VBV mod icon {source}: {exc}")
        copied += 1
        print(f"Installed native mod icon: {mod_id} <- {filename}")
    print(f"Installed {copied} native VBV mod icons.")


install_native_pack_icons()

VBV_RESOURCE_SOURCE = PATCH_DIR / "resources"
if not VBV_RESOURCE_SOURCE.is_dir():
    raise SystemExit(f"VBV resource overlay is missing: {VBV_RESOURCE_SOURCE}")
shutil.copytree(VBV_RESOURCE_SOURCE, RESOURCE_ROOT, dirs_exist_ok=True)
print("Installed the VBV resource overlay.")


def png_chunk(kind, payload):
    return struct.pack(">I", len(payload)) + kind + payload + struct.pack(">I", zlib.crc32(kind + payload) & 0xffffffff)


def write_custom_panorama_face(path, face):
    width = height = 256
    rows = []
    for y in range(height):
        row = bytearray([0])
        for x in range(width):
            sky = y < 154
            if sky:
                t = y / 153.0
                base = (int(45 + 75 * t), int(112 + 95 * t), int(190 + 50 * t))
                cloud_x = (x + face * 19) % 256
                cloud = ((y < 66 and ((cloud_x // 24 + y // 11) % 5 in (0, 1)))
                         or (y < 95 and ((cloud_x // 31 + y // 13 + face) % 7 == 2)))
                if cloud:
                    base = (min(255, base[0] + 55), min(255, base[1] + 49), min(255, base[2] + 36))
                color = base
            else:
                xx = (x + face * 7) % 256
                ridge = 150 + ((xx // 16 * 7 + (xx // 37) * 11 + (xx // 9) % 13) % 29)
                if y < ridge:
                    color = (65, 103, 105)
                elif y < 190:
                    color = (51, 111, 66)
                elif y < 224:
                    color = (39, 91, 49)
                else:
                    color = (31, 69, 42)
                if 180 <= y < 220 and ((xx // 12 + y // 8 + face) % 9 == 0):
                    color = (72, 129, 63)
            row.extend(color)
        rows.append(bytes(row))
    raw = b"".join(rows)
    data = b"\x89PNG\r\n\x1a\n"
    data += png_chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
    data += png_chunk(b"IDAT", zlib.compress(raw, 9))
    data += png_chunk(b"IEND", b"")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)


panorama_dir = RESOURCE_ROOT / "assets" / "minecraft" / "textures" / "gui" / "title" / "background"
uploaded_panorama_dir = CLIENT_SIDE / "panorama"
uploaded_faces = [uploaded_panorama_dir / f"panorama_{i}.png" for i in range(6)]

if any(path.is_file() for path in uploaded_faces):
    missing_faces = [path.name for path in uploaded_faces if not path.is_file()]
    if missing_faces:
        raise SystemExit(
            "Custom panorama is incomplete in VBV/panorama/. Upload all six files "
            "panorama_0.png through panorama_5.png. Missing: " + ", ".join(missing_faces)
        )
    for source_face in uploaded_faces:
        with source_face.open("rb") as stream:
            signature = stream.read(8)
        if signature != b"\x89PNG\r\n\x1a\n":
            raise SystemExit(f"Custom panorama face is not a PNG file: {source_face}")
        panorama_dir.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source_face, panorama_dir / source_face.name)
    print("Using all six uploaded custom panorama faces from", uploaded_panorama_dir)
else:
    for panorama_face in range(6):
        write_custom_panorama_face(panorama_dir / f"panorama_{panorama_face}.png", panorama_face)
    print("No uploaded panorama found; generated six default pixel-art panorama faces in", panorama_dir)


# ---------------------------------------------------------------------------
# 4. ModsPack resource-pack layers and generated pack registry
# ---------------------------------------------------------------------------

exec((PATCH_DIR / "pack_json_merge.py").read_text(encoding="utf-8"), globals())
exec((PATCH_DIR / "embedded_pack_extract.py").read_text(encoding="utf-8"), globals())

pack_entries = []
if MODS_PACK.is_dir():
    zip_files = sorted(
        p for p in MODS_PACK.rglob("*.zip")
        if p.is_file() and "__MACOSX" not in p.parts
    )
    print("ModsPack ZIPs found:", len(zip_files))

    for zippath in zip_files:
        mod_id = safe_mod_id(zippath.stem)
        description = extract_resource_pack(zippath, mod_id)
        if not description:
            description = f"Resource-pack client mod imported from {zippath.name}."
        name = display_name(zippath.stem)

        icon = GENERATED_PACK_ICON_ROOT / mod_id / "pack.png"
        if not icon.is_file():
            fallback = CLIENT_SIDE / "pack.png"
            if fallback.is_file():
                icon.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(fallback, icon)
        if icon.is_file():
            try:
                from PIL import Image
                with Image.open(icon) as image:
                    image.convert("RGBA").resize((64, 64), Image.Resampling.LANCZOS).save(icon, format="PNG")
            except Exception as exc:
                raise SystemExit(f"Could not normalize resource-pack icon {icon}: {exc}")

        mod_json = GENERATED_PACK_RESOURCE_ROOT / mod_id / "mod.json"
        mod_json.parent.mkdir(parents=True, exist_ok=True)
        mod_json.write_text(
            json.dumps({
                "id": mod_id,
                "name": name,
                "version": "1.0.0-26.4.1",
                "authors": "Resource pack",
                "description": description,
                "pack": True
            }, ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8"
        )

        pack_entries.append((mod_id, name, description))
        print(f"Imported resource-pack mod: {name} ({mod_id}) from {zippath.name}")
else:
    print("ModsPack/ does not exist; no uploaded resource-pack mods to import.")

generated_lines = [
    "package com.melonman106.vbvclient;",
    "",
    "/** Generated by apply_vbv_patch_26_4.py from ModsPack/*.zip. */",
    "public final class VBVGeneratedPackMods {",
    "    private VBVGeneratedPackMods() {}",
    "",
    "    public static void register() {",
]
for mod_id, name, description in pack_entries:
    generated_lines.extend([
        "        VBVClient.registerMod(new VBVModInfo(",
        f"            {java_string(mod_id)},",
        f"            {java_string(name)},",
        '            "1.0.0-26.4.1",',
        '            "Resource pack",',
        f"            {java_string(description)},",
        f"            {java_string('vbvclient:mods/' + mod_id + '/pack')},",
        "            true",
        "        ));",
    ])
generated_lines.extend([
    "    }",
    "}",
    "",
])
GENERATED_PACK_CLASS.write_text("\n".join(generated_lines), encoding="utf-8")
print("Generated pack-mod registry:", GENERATED_PACK_CLASS)
print("Imported pack mods:", len(pack_entries))


# ---------------------------------------------------------------------------
# 5. Core 26.4.1 Java hooks
# ---------------------------------------------------------------------------

def read_java(rel):
    path = JAVA / rel
    if not path.is_file():
        raise SystemExit(f"Required game source is missing: {path}")
    return path, path.read_text(encoding="utf-8")


# --- 5a. Minecraft: VBVClient.init(), Fabric start/end tick, stop on close ---
mc_path, mc_src = read_java("net/minecraft/client/Minecraft.java")

INIT_CALL = "com.melonman106.vbvclient.VBVClient.init();"
START_CALL = "com.melonman106.vbvclient.fabriccompat.FabricCompatClient.startTick(this);"
END_CALL = "com.melonman106.vbvclient.fabriccompat.FabricCompatClient.endTick(this);"
STOP_CALL = "com.melonman106.vbvclient.fabriccompat.FabricCompatClient.stop(this);"


def end_of_ctor_call(text, start):
    i = text.index("(", start)
    depth = 0
    while i < len(text):
        c = text[i]
        if c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                break
        i += 1
    j = text.index(";", i)
    return j + 1


if INIT_CALL in mc_src:
    print("VBV initialization hook already present.")
else:
    ctor_re = re.compile(r"(?:public|private|protected)\s+Minecraft\s*\([^)]*\)\s*(?:throws\s+[\w.,\s]+)?\{")
    inserted = False
    for m in ctor_re.finditer(mc_src):
        rest = mc_src[m.end():]
        call = re.match(r"\s*(super|this)\s*\(", rest)
        if call and call.group(1) == "this":
            continue
        if call:
            pos = m.end() + end_of_ctor_call(rest, call.start(1))
        else:
            pos = m.end()
        mc_src = mc_src[:pos] + "\n        " + INIT_CALL + "\n" + mc_src[pos:]
        inserted = True
        break
    if not inserted:
        raise SystemExit("Minecraft found, but its constructor hook was not identified")
    print("Inserted VBV initialization into Minecraft.<init>")

tick_match = re.search(r"(?:public|protected|private)\s+void\s+tick\s*\(\s*\)\s*\{", mc_src)
if tick_match is None:
    raise SystemExit("Minecraft.tick() was not identified; Fabric client events cannot run")
if START_CALL not in mc_src:
    mc_src = mc_src[:tick_match.end()] + "\n        " + START_CALL + mc_src[tick_match.end():]
if END_CALL not in mc_src:
    tick_match = re.search(r"(?:public|protected|private)\s+void\s+tick\s*\(\s*\)\s*\{", mc_src)
    tick_end = find_method_end(mc_src, tick_match.start())
    if tick_end is None:
        raise SystemExit("Could not find end of Minecraft.tick() for Fabric client events")
    mc_src = mc_src[:tick_end] + "\n        " + END_CALL + "\n    " + mc_src[tick_end:]
print("Installed Fabric client start/end tick hooks in Minecraft.tick()")

if STOP_CALL not in mc_src:
    close_match = re.search(r"(?:public|protected|private)\s+void\s+close\s*\(\s*\)\s*\{", mc_src)
    if close_match is not None:
        mc_src = mc_src[:close_match.end()] + "\n        " + STOP_CALL + mc_src[close_match.end():]
        print("Installed Fabric client stopping hook in Minecraft.close()")
    else:
        print("Minecraft.close() not found; client-stopping callbacks require an explicit FabricCompatClient.stop() call.")

mc_path.write_text(mc_src, encoding="utf-8")


# --- 5b. Hud hooks (migrated to HudRenderCallback by post_vbv_fixes.py) ---
hud_path, hud_src = read_java("net/minecraft/client/gui/Hud.java")


def insert_hud_call(call, label):
    current = hud_path.read_text(encoding="utf-8")
    if call in current:
        print(label, "hook already present.")
        return
    m = re.search(r"(?:public|private|protected)\s+void\s+extractItemHotbar\s*\([^)]*\)\s*\{", current)
    if not m:
        raise SystemExit("Hud.extractItemHotbar method was not identified for " + label)
    param = re.search(r"GuiGraphicsExtractor\s+(\w+)", m.group(0))
    if not param:
        raise SystemExit("Hud.extractItemHotbar has no GuiGraphicsExtractor parameter for " + label)
    call = call.replace("graphics", param.group(1))
    end = find_method_end(current, m.start())
    if end is None:
        raise SystemExit("Could not find end of Hud.extractItemHotbar for " + label)
    current = current[:end] + "\n        " + call + "\n    " + current[end:]
    hud_path.write_text(current, encoding="utf-8")
    print("Inserted", label, "hook into", hud_path)


insert_hud_call("com.melonman106.vbvclient.VBVSimpleHud.render(graphics);", "VBV Simple HUD")
insert_hud_call("com.melonman106.vbvclient.VBVArmorHud.render(graphics);", "VBV Armor HUD")
insert_hud_call("com.melonman106.vbvclient.VBVExtraFeatures.renderGammaStatus(graphics);", "Gamma status")
insert_hud_call("com.melonman106.vbvclient.VBVAppleSkin.render(graphics);", "AppleSkin-style food information")
insert_hud_call("com.melonman106.vbvclient.VBVMiniMap.render(graphics);", "minimap")
insert_hud_call("com.melonman106.vbvclient.VBVJadeHud.render(graphics);", "Jade-style target overlay")


# --- 5c. DebugScreenOverlay: BetterF3 replacement ---
debug_path, debug_src = read_java("net/minecraft/client/gui/components/DebugScreenOverlay.java")
debug_method = re.search(
    r"(?:public|protected|private)\s+void\s+extractRenderState\s*\(\s*(?:final\s+)?GuiGraphicsExtractor\s+(\w+)\s*\)\s*\{",
    debug_src
)
if debug_method is None:
    raise SystemExit("DebugScreenOverlay.extractRenderState was not identified")
debug_graphics = debug_method.group(1)
if "VBVExtraFeatures.isBetterF3Enabled()" not in debug_src:
    debug_guard = (
        "\n      if (com.melonman106.vbvclient.VBVExtraFeatures.isBetterF3Enabled()) {\n"
        f"         if (com.melonman106.vbvclient.VBVExtraFeatures.isDebugHudEnabled()) "
        f"com.melonman106.vbvclient.VBVExtraFeatures.renderDebug({debug_graphics});\n"
        "         return;\n"
        "      }\n"
    )
    debug_src = debug_src[:debug_method.end()] + debug_guard + debug_src[debug_method.end():]
    debug_path.write_text(debug_src, encoding="utf-8")
    print("Installed BetterF3 replacement in", debug_path)
else:
    print("BetterF3 replacement already present in", debug_path)


# --- 5d. Gamma Utils lightmap override ---
GAMMA_OVERRIDE = "com.melonman106.vbvclient.VBVExtraFeatures.gammaOverride(this.minecraft.options.gamma().get().floatValue())"
lightmap_path, lightmap_src = read_java("net/minecraft/client/renderer/LightmapRenderStateExtractor.java")
if GAMMA_OVERRIDE not in lightmap_src:
    pattern = r"float\s+brightnessOption\s*=\s*this\.minecraft\.options\.gamma\(\)\.get\(\)\.floatValue\(\)\s*;"
    lightmap_src, count = re.subn(pattern, "float brightnessOption = " + GAMMA_OVERRIDE + ";", lightmap_src, count=1)
    if count != 1:
        raise SystemExit("Could not locate gamma brightness input in LightmapRenderStateExtractor.java")
    lightmap_path.write_text(lightmap_src, encoding="utf-8")
    print("Installed Gamma Utils lightmap override in", lightmap_path)
else:
    print("Gamma Utils lightmap override already present.")


# --- 5e. TitleScreen: Mods button ---
title_path, title_src = read_java("net/minecraft/client/gui/screens/TitleScreen.java")
if "VBVModsScreen" not in title_src:
    normal_menu_call = re.search(r"topPos\s*=\s*this\.createNormalMenuOptions\(topPos,\s*24,\s*liteMode\);", title_src)
    if not normal_menu_call:
        raise SystemExit("TitleScreen.createNormalMenuOptions call was not identified")
    insert_at = normal_menu_call.end()
    button = """
      // VBV_MODS_BUTTON: Mods entry below Singleplayer and Multiplayer.
      this.addRenderableWidget(net.minecraft.client.gui.components.Button.builder(
         net.minecraft.network.chat.Component.literal("Mods"),
         button -> com.melonman106.vbvclient.VBVNav.open(
            new com.melonman106.vbvclient.VBVModsScreen(this)
         )
      ).bounds(this.width / 2 - 100, topPos + 24, 200, 20).build());
      topPos += 24;
"""
    title_src = title_src[:insert_at] + button + title_src[insert_at:]
    title_path.write_text(title_src, encoding="utf-8")
    print("Inserted Mods below Multiplayer and shifted lower title buttons.")
else:
    print("Native Mods button already present; keeping existing title-screen hook.")


# --- 5f. PauseScreen: Mods row ---
pause_path, pause_src = read_java("net/minecraft/client/gui/screens/PauseScreen.java")
if "VBVModsScreen" not in pause_src:
    pause_anchor = "      gridLayout.arrangeElements();\n"
    if pause_src.count(pause_anchor) != 1:
        raise SystemExit("PauseScreen layout anchor was not found exactly once")
    pause_row = (
        "      // VBV_MODS_BUTTON: Mods entry in the in-game pause menu.\n"
        "      helper.addChild(Button.builder(net.minecraft.network.chat.Component.literal(\"Mods\"),\n"
        "         button -> this.minecraft.gui.setScreen(new com.melonman106.vbvclient.VBVModsScreen(this)))\n"
        "         .width(204).build(), 2);\n"
    )
    pause_src = pause_src.replace(pause_anchor, pause_row + pause_anchor, 1)
    pause_path.write_text(pause_src, encoding="utf-8")
    print("Inserted Mods row into in-game PauseScreen:", pause_path)
else:
    print("PauseScreen Mods row already present.")


# --- 5g. KeyboardHandler: keybinds, extra features, V/M hotkeys ---
kb_path, kb_src = read_java("net/minecraft/client/KeyboardHandler.java")
if "VBVKeybinds.mods(event)" in kb_src:
    print("VBV keybind, feature and V/M hotkey hooks already present in KeyboardHandler.")
else:
    kb_anchor = "Screen screen = this.minecraft.gui.screen();"
    if kb_src.count(kb_anchor) < 1:
        raise SystemExit("KeyboardHandler screen dispatch anchor was not identified")
    keybind_hook = """if (!event.hasControlDownWithQuirk()
            && (screen == null || !(screen.getFocused() instanceof EditBox))) {
            if (action == 1) com.melonman106.vbvclient.fabriccompat.KeyBindingHelper.onKeyPressed(event.key());
            else if (action == 0) com.melonman106.vbvclient.fabriccompat.KeyBindingHelper.onKeyReleased(event.key());
         }

         """
    feature_hook = """if (!event.hasControlDownWithQuirk()
            && (screen == null || !(screen.getFocused() instanceof EditBox))) {
            com.melonman106.vbvclient.VBVExtraFeatures.handleKey(event.key(), action);
         }

         """
    hotkey_hook = """if (action == 1 && !event.hasControlDownWithQuirk()
            && screen == null) {
            if (com.melonman106.vbvclient.VBVKeybinds.mods(event)) { // VBV_KEYBIND_DISPATCH
               com.melonman106.vbvclient.VBVNav.open(new com.melonman106.vbvclient.VBVModsScreen(screen));
               return;
            }
            if (com.melonman106.vbvclient.VBVKeybinds.map(event)) { // VBV_KEYBIND_DISPATCH
               com.melonman106.vbvclient.VBVNav.open(new com.melonman106.vbvclient.VBVWorldMapScreen(screen));
               return;
            }
         }

         """
    replacement = kb_anchor + "\n         " + keybind_hook + feature_hook + hotkey_hook
    kb_src = kb_src.replace(kb_anchor, replacement, 1)
    kb_path.write_text(kb_src, encoding="utf-8")
    print("Registered V/M, gamma, zoom, keybind and enhanced-debug hooks in KeyboardHandler:", kb_path)


# --- 5h. Optional container hooks module (owned by the container port) ---
container_hooks = PATCH_DIR / "container_hooks_26_4.py"
if container_hooks.is_file():
    import importlib.util
    spec = importlib.util.spec_from_file_location("container_hooks_26_4", container_hooks)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    module.apply(ROOT)
    print("[VBV 26.4] container hooks module applied")
else:
    print("[VBV 26.4] container_hooks_26_4.py not present; container hooks skipped")

sanitize = PATCH_DIR / "sanitize_modpacks.py"
if sanitize.is_file():
    subprocess.run([sys.executable, str(sanitize), str(REPO_ROOT)], check=True)


# ---------------------------------------------------------------------------
# 6. Ordered patch stages (same order as the 26.2 runner)
# ---------------------------------------------------------------------------

STAGES = [
    ("patch_embedded_packs.py", None),
    ("post_vbv_fixes.py", None),
    ("patch_cloud_rendering.py", None),
    ("patch_client_version.py", None),
    ("patch_keybind_dispatch.py", None),
    ("restore_upstream_sleep.py", None),
    ("patch_wasm_runtime.py", None),
    ("patch_wasm_release.py", None),
    ("patch_wasm_i64_guard.py", None),
    ("patch_teavm_version.py", None),
    ("patch_final_runtime_resolver.py", None),
    ("patch_worldmap_import_js.py", None),
    ("apply_dungeons_ui.py", None),
    ("apply_dungeons_home.py", None),
    ("remove_storage_launcher.py", None),
    ("normalize_png_assets.py", RES),
    ("patch_first_person_arms.py", None),
    ("patch_pack_installer_hook.py", None),
    ("patch_pack_modrinth_button.py", None),
    ("patch_screen_resize_guard.py", None),
    ("patch_lod_hooks.py", None),
    ("patch_entity_culling_hooks.py", None),
    ("patch_cem_hooks.py", None),
    ("patch_chat_heads_skin_layers.py", None),
    ("patch_custom_sky_hooks.py", None),
    ("patch_ctm_hooks.py", None),
    ("patch_polytone_hooks.py", None),
    ("patch_emissive.py", None),
    ("patch_cit.py", None),
    ("patch_boot_splash.py", None),
    ("patch_pregame_launcher.py", None),
    ("patch_skip_profile_screen.py", None),
    ("patch_loading_theme.py", None),
    ("patch_epk_yield.py", None),
    ("patch_boot_hooks.py", None),
    ("patch_perf_hooks.py", None),
    ("patch_screenshot_storage.py", None),
    ("patch_inventory_sorter.py", None),
    ("patch_mouse_tweaks.py", None),
    ("patch_mods_hooks.py", None),
    ("patch_mods_events_hooks.py", None),
    ("patch_mods_net_hooks.py", None),
    ("patch_registry_load_fallback.py", None),
    ("patch_punchy_hooks.py", None),
    ("patch_rpo_hooks.py", None),
    ("patch_shaderpack_hooks.py", None),
    ("patch_visuality_hooks.py", None),
    ("patch_time_weather_hooks.py", None),
    ("patch_advancement_enchdesc_hooks.py", None),
    ("patch_social_hook.py", None),
    ("patch_mod_worldgen.py", None),
    ("patch_litematica.py", None),
    ("patch_shieldfixes_hooks.py", None),
    ("patch_shieldstatus_hooks.py", None),
    ("patch_statuseffecttimer_hooks.py", None),
    ("patch_slice_guard.py", None),
    ("patch_world_backup.py", None),
]

failed = []
for script_name, fixed_arg in STAGES:
    script = PATCH_DIR / script_name
    if not script.is_file():
        message = f"Stage script is missing: {script}"
        if KEEP_GOING:
            print("::warning::" + message)
            failed.append(script_name)
            continue
        raise SystemExit("::error::" + message)
    arg = fixed_arg if fixed_arg is not None else ROOT
    print(f"\n===== stage {script_name} =====", flush=True)
    result = subprocess.run([sys.executable, str(script), str(arg)], check=False)
    if result.returncode != 0:
        message = f"Stage {script_name} failed with exit code {result.returncode}"
        if KEEP_GOING:
            print("::warning::" + message)
            failed.append(script_name)
            continue
        raise SystemExit("::error::" + message)

# --- ViaVersion hooks (per-server protocol translation, ported from Incari's client Via) ---
via_hooks = PATCH_DIR / "via_hooks_26_4.py"
if not via_hooks.is_file():
    message = f"ViaVersion hooks module is missing: {via_hooks}"
    if KEEP_GOING:
        print("::warning::" + message)
        failed.append("via_hooks_26_4.py")
    else:
        raise SystemExit("::error::" + message)
else:
    import importlib.util
    spec = importlib.util.spec_from_file_location("via_hooks_26_4", via_hooks)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    module.apply(ROOT)
    print("[VBV 26.4] ViaVersion hooks module applied")

# Scan VBV sources and the patched workspace for long JS boundaries.
js_long_checker = PATCH_DIR / "check_js_long_boundary.py"
scan_roots = [str(CLIENT_SIDE / "src-26.4" / "main" / "java"), str(JAVA)]
result = subprocess.run([sys.executable, str(js_long_checker), *scan_roots], check=False)
if result.returncode != 0:
    message = f"Stage check_js_long_boundary.py failed with exit code {result.returncode}"
    if KEEP_GOING:
        print("::warning::" + message)
        failed.append("check_js_long_boundary.py")
    else:
        raise SystemExit("::error::" + message)

if failed:
    print("\n[VBV 26.4] completed with failing stages:", ", ".join(failed))
    sys.exit(1)
print("\n[VBV 26.4] VBV patched into", ROOT)

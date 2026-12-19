#!/usr/bin/env python3
"""Stable VBV patch runner with local compatibility fixes."""
from pathlib import Path
from urllib.request import Request, urlopen
import hashlib
import os
import subprocess
import struct
import sys
import zipfile
import ast

CLIENT_SIDE = Path(__file__).resolve().parent.parent
REPO_ROOT = CLIENT_SIDE.parent

# Fail before modifying the generated workspace if any patch script has a
# Python syntax error or a required stage is missing.
PATCH_DIR = CLIENT_SIDE / "patch"
REQUIRED_PATCH_SCRIPTS = (
    "sanitize_modpacks.py",
    "post_vbv_fixes.py",
    "restore_upstream_sleep.py",
    "patch_wasm_runtime.py",
    "patch_wasm_i64_guard.py",
    "patch_teavm_version.py",
    "patch_final_runtime_resolver.py",
    "patch_worldmap_import_js.py",
    "apply_dungeons_ui.py",
    "apply_dungeons_home.py",
    "remove_storage_launcher.py",
    "normalize_png_assets.py",
    "check_js_long_boundary.py",
    "patch_first_person_arms.py",
    "patch_pack_installer_hook.py",
    "patch_pack_modrinth_button.py",
    "patch_screenshot_storage.py",
    "patch_inventory_sorter.py",
    "patch_mouse_tweaks.py",
    "patch_client_version.py",
    "patch_screen_resize_guard.py",
    "patch_lod_hooks.py",
    "patch_entity_culling_hooks.py",
    "patch_cem_hooks.py",
    "patch_emissive.py",
    "patch_cit.py",
    "patch_chat_heads_skin_layers.py",
    "patch_custom_sky_hooks.py",
    "patch_ctm_hooks.py",
    "patch_polytone_hooks.py",
    "patch_boot_hooks.py",
    "patch_embedded_packs.py",
    "patch_shieldfixes_hooks.py",
    "patch_shieldstatus_hooks.py",
    "patch_statuseffecttimer_hooks.py",
    "patch_boot_splash.py",
    "patch_pregame_launcher.py",
    "patch_loading_theme.py",
    "patch_perf_hooks.py",
    "pack_json_merge.py",
    "patch_keybind_dispatch.py",
    "patch_mods_hooks.py",
    "patch_mods_events_hooks.py",
    "patch_mods_net_hooks.py",
    "patch_registry_load_fallback.py",
    "patch_punchy_hooks.py",
    "patch_rpo_hooks.py",
    "patch_shaderpack_hooks.py",
    "patch_visuality_hooks.py",
    "patch_time_weather_hooks.py",
    "patch_cloud_rendering.py",
    "patch_advancement_enchdesc_hooks.py",
    "patch_social_hook.py",
    "patch_mod_worldgen.py",
    "patch_litematica.py",
    "patch_slice_guard.py",
    "patch_world_backup.py",
)
missing_scripts = [name for name in REQUIRED_PATCH_SCRIPTS if not (PATCH_DIR / name).is_file()]
if missing_scripts:
    raise SystemExit("::error::Required patch scripts are missing: " + ", ".join(missing_scripts))
for script in sorted(PATCH_DIR.rglob("*.py")):
    try:
        ast.parse(script.read_text(encoding="utf-8"), filename=str(script))
    except SyntaxError as exc:
        raise SystemExit(f"::error::Patch script syntax error in {script}: {exc}") from exc
print(f"[VBV preflight] Python syntax validated for {len(list(PATCH_DIR.rglob('*.py')))} patch scripts.")

# The base resource overlay must always contain AppleSkin's default saturation atlas so the overlay
# still draws when the bundled Unique Dark pack is disabled. Fail early on a local run too.
apple_icons = PATCH_DIR / "resources" / "assets" / "appleskin" / "textures" / "icons.png"
if not apple_icons.is_file():
    raise SystemExit(f"::error::Base AppleSkin saturation atlas is missing: {apple_icons}")
_apple_data = apple_icons.read_bytes()
if _apple_data[:8] != b"\x89PNG\r\n\x1a\n" or struct.unpack(">II", _apple_data[16:24]) != (256, 256):
    raise SystemExit(f"::error::Base AppleSkin saturation atlas is not a valid 256x256 PNG: {apple_icons}")

# Guard the order of transformations that depend on earlier generated files.
runner_source = Path(__file__).read_text(encoding="utf-8")
required_order_tokens = (
    "subprocess.run([sys.executable, str(sanitize)",
    "subprocess.run([sys.executable, str(upstream_path)",
    "subprocess.run([sys.executable, str(embedded_packs)",
    "subprocess.run([sys.executable, str(post)",
    "subprocess.run([sys.executable, str(cloud_rendering)",
    "subprocess.run([sys.executable, str(keybind_dispatch)",
    "subprocess.run([sys.executable, str(sleep_restore)",
    "subprocess.run([sys.executable, str(runtime_patch)",
    "subprocess.run([sys.executable, str(i64_guard)",
    "subprocess.run([sys.executable, str(teavm_version)",
    "subprocess.run([sys.executable, str(final_runtime)",
    "subprocess.run([sys.executable, str(worldmap_import)",
    "subprocess.run([sys.executable, str(dungeons_ui)",
    "subprocess.run([sys.executable, str(dungeons_home)",
    "subprocess.run([sys.executable, str(storage_ui)",
    "subprocess.run(\n        [sys.executable, str(normalize_png)",
    "subprocess.run([sys.executable, str(first_person_arms)",
    "subprocess.run([sys.executable, str(pack_installer_hook)",
    "subprocess.run([sys.executable, str(screen_resize_guard)",
    "subprocess.run([sys.executable, str(lod_hooks)",
    "subprocess.run([sys.executable, str(entity_culling_hooks)",
    "subprocess.run([sys.executable, str(cem_hooks)",
    "subprocess.run([sys.executable, str(chat_skin_layers)",
    "subprocess.run([sys.executable, str(custom_sky_hooks)",
    "subprocess.run([sys.executable, str(ctm_hooks)",
    "subprocess.run([sys.executable, str(polytone_hooks)",
    "subprocess.run([sys.executable, str(boot_splash)",
    "subprocess.run([sys.executable, str(pregame)",
    "subprocess.run([sys.executable, str(loading_theme)",
    "subprocess.run([sys.executable, str(boot_hooks)",
    "subprocess.run([sys.executable, str(screenshot_storage)",
    "subprocess.run([sys.executable, str(inventory_sorter)",
    "subprocess.run([sys.executable, str(mouse_tweaks)",
    "subprocess.run([sys.executable, str(mods_hooks)",
    "subprocess.run([sys.executable, str(shaderpack_hooks)",
    "subprocess.run([sys.executable, str(visuality_hooks)",
    "subprocess.run([sys.executable, str(time_weather_hooks)",
    "subprocess.run([sys.executable, str(advancement_enchdesc_hooks)",
    "subprocess.run([sys.executable, str(social_hook)",
    "subprocess.run([sys.executable, str(mod_worldgen)",
    "subprocess.run([sys.executable, str(litematica)",
    "subprocess.run([sys.executable, str(shieldfixes_hooks)",
    "subprocess.run([sys.executable, str(shieldstatus_hooks)",
    "subprocess.run([sys.executable, str(statuseffecttimer_hooks)",
    "subprocess.run([sys.executable, str(slice_guard)",
    "subprocess.run([sys.executable, str(world_backup)",
    "subprocess.run([sys.executable, str(js_long_checker)",
)
execution_start = runner_source.find("\n_materialize_eagler_overlay()\n")
if execution_start < 0:
    raise SystemExit("::error::Patch runner resource bootstrap stage is missing")
order_positions = [runner_source.find(token, execution_start) for token in required_order_tokens]
if any(position < 0 for position in order_positions):
    raise SystemExit("::error::Patch runner is missing a required ordered stage")
if order_positions != sorted(order_positions):
    raise SystemExit("::error::Patch runner stage order has changed; refusing to build")
print("[VBV preflight] Patch execution order validated.")


def _materialize_eagler_overlay() -> None:
    """Apply the verified native Eagler resource overlay before patching."""
    generated = Path(sys.argv[1]).resolve() if len(sys.argv) >= 2 else None
    if generated is None or not generated.is_dir():
        return

    overlay = REPO_ROOT / "legacy-u1-kit" / "inputs" / "resource-overlay-normal.zip"
    resources = generated / "game" / "src" / "main" / "resources"
    expected = "2ba7e3376891c64f8bf57f3687e05b8dbe1971a75475b6825449e5e5f96d71f3"

    if not overlay.is_file():
        raise SystemExit(
            "::error::Required resource overlay is missing: "
            f"{overlay}. Run the workflow's resource-overlay restore step first."
        )

    digest = hashlib.sha256(overlay.read_bytes()).hexdigest()
    if digest != expected:
        raise SystemExit(
            "::error::VBV resource overlay SHA-256 mismatch: "
            f"expected {expected}, got {digest}"
        )

    print(f"[VBV resource bootstrap] applying verified overlay: {overlay}")
    resources.mkdir(parents=True, exist_ok=True)

    with zipfile.ZipFile(overlay) as zf:
        for info in zf.infolist():
            name = info.filename.replace("\\", "/")
            if not name or name.endswith("/"):
                continue
            target = (resources / name).resolve()
            if os.path.commonpath((str(resources.resolve()), str(target))) != str(resources.resolve()):
                raise SystemExit(f"::error::Unsafe resource-overlay path: {name}")
            target.parent.mkdir(parents=True, exist_ok=True)
            with zf.open(info, "r") as src, target.open("wb") as dst:
                dst.write(src.read())

    critical = [
        "assets/minecraft/shaders/core/text.vsh",
        "assets/minecraft/shaders/core/text.fsh",
        "assets/minecraft/shaders/core/gui.vsh",
        "assets/minecraft/shaders/core/gui.fsh",
        "assets/minecraft/shaders/core/position_tex_color.vsh",
        "assets/minecraft/shaders/core/position_tex_color.fsh",
        "assets/minecraft/textures/gui/title/edition.png",
        "assets/minecraft/textures/gui/title/minecraft.png",
        "assets/minecraft/textures/block/lava_flow.png",
        "assets/minecraft/textures/block/lava_still.png",
        "assets/minecraft/textures/block/water_flow.png",
        "assets/minecraft/textures/block/water_still.png",
        "assets/minecraft/textures/block/water_overlay.png",
        "assets/minecraft/gpu_warnlist.json",
        "assets/minecraft/regional_compliancies.json",
    ]
    missing = [p for p in critical if not (resources / p).is_file()]
    if missing:
        raise SystemExit(
            "::error::Resource overlay extraction is incomplete; missing: "
            + ", ".join(missing)
        )

    count = sum(1 for p in resources.rglob("*") if p.is_file())
    if count < 19000:
        raise SystemExit(
            f"::error::Resource overlay extraction produced only {count} files; "
            "expected the full ~19,515-file tree."
        )

    print(
        f"[VBV resource bootstrap] verified {count} resource files and all "
        "critical shader/runtime assets."
    )


_materialize_eagler_overlay()

sanitize = CLIENT_SIDE / "patch/sanitize_modpacks.py"
if sanitize.is_file():
    subprocess.run([sys.executable, str(sanitize), str(REPO_ROOT)], check=True)

armor = CLIENT_SIDE / "src/main/java/com/melonman106/vbvclient/VBVArmorHud.java"
if armor.is_file():
    text = armor.read_text(encoding="utf-8")
    fixed = text.replace(
        'private static final Identifier WARNING_TEXTURE = Identifier.parse("vbvclient:textures/mods/warn.png");',
        'private static final Identifier WARNING_TEXTURE = Identifier.parse("armor_hud:textures/gui/exclamation_marks.png");',
        1,
    )
    if fixed != text:
        armor.write_text(fixed, encoding="utf-8")

PATCH_URL = (
    "https://raw.githubusercontent.com/melonman106/Eagler-26.2-Client/"
    "284ff62a345779f4773dca86a6881bc7a6df7335/VBV/patch/apply_vbv_patch.py"
)
req = Request(PATCH_URL, headers={"User-Agent": "VBV-native-builder"})
with urlopen(req, timeout=60) as response:
    upstream = response.read()
# Use the dedicated world-map artwork for the renamed Xaero-style map entry.
old_map_icon = b'"vbv-minimap": "Minimap.png"'
new_map_icon = b'"vbv-minimap": "Worldmap.png"'
if old_map_icon in upstream:
    upstream = upstream.replace(old_map_icon, new_map_icon, 1)
elif new_map_icon not in upstream:
    raise SystemExit("::error::Could not locate the native map icon mapping in the pinned upstream patch")


# The pinned injector predates the shader removal. It still declares a Shine ("VBV Shaders") mod
# entry, requires its icon and post-chain assets, and injects lightmap/bloom hooks that call
# ShineConfig. That class is gone from VBV/src, so leaving those parts in means either a hard stop
# (the deleted Shine.png) or Java that references a missing class. Cut them out of the downloaded
# script; every anchor has to match exactly once so a future pin bump fails loudly instead of
# silently bringing the shaders back.
def strip_removed_shaders(script: bytes) -> bytes:
    icon_entry = b'    "shine": "Shine.png",\n'
    if script.count(icon_entry) != 1:
        raise SystemExit("::error::Could not locate the Shine mod icon entry in the pinned upstream patch")
    script = script.replace(icon_entry, b"", 1)

    def cut(blob, start, end, label):
        try:
            begin = blob.index(start)
            finish = blob.index(end, begin) + len(end)
        except ValueError:
            raise SystemExit(f"::error::Could not locate the {label} block in the pinned upstream patch") from None
        return blob[:begin] + blob[finish:]

    # This block also installs VBV/patch/resources, which still holds the language file and the HUD
    # textures, so the copy stays and only the two removed Shine asset checks go.
    assets_old = (
        b"# Install the clean-room Shine post-processing assets into the generated game.\n"
        b'SHINE_RESOURCE_SOURCE = CLIENT_SIDE / "patch" / "resources"\n'
        b'if not (SHINE_RESOURCE_SOURCE / "assets" / "vbvclient" / "post_effect" / "shine_bloom.json").is_file():\n'
        b'    raise SystemExit("Shine bloom post-chain JSON is missing from VBV/patch/resources")\n'
        b'if not (SHINE_RESOURCE_SOURCE / "assets" / "vbvclient" / "shaders" / "post" / "shine_bloom.fsh").is_file():\n'
        b'    raise SystemExit("Shine bloom fragment shader is missing from VBV/patch/resources")\n'
        b'shutil.copytree(SHINE_RESOURCE_SOURCE, RESOURCE_ROOT, dirs_exist_ok=True)\n'
        b'print("Installed Shine screen-space bloom post-chain and shader assets.")\n'
    )
    assets_new = (
        b"# Install the VBV resource overlay (language strings, icons, HUD textures). The Shine\n"
        b"# post-chain JSON and fragment shader that used to sit beside it were removed.\n"
        b'VBV_RESOURCE_SOURCE = CLIENT_SIDE / "patch" / "resources"\n'
        b"shutil.copytree(VBV_RESOURCE_SOURCE, RESOURCE_ROOT, dirs_exist_ok=True)\n"
        b'print("Installed the VBV resource overlay.")\n'
    )
    if script.count(assets_old) != 1:
        raise SystemExit("::error::Could not locate the resource-overlay install block in the pinned upstream patch")
    script = script.replace(assets_old, assets_new, 1)
    script = cut(
        script,
        b"# Apply the supported part of Shine to the actual Eagler lightmap.",
        b'    print("Shine lightmap settings already connected.")\n',
        "Shine lightmap",
    )
    script = cut(
        script,
        b"# Run a real screen-space highlight/bloom pass after the world and optional\n",
        b'    print("Shine screen-space bloom hook already present.")\n',
        "Shine bloom",
    )
    return script


upstream = strip_removed_shaders(upstream)
print("[VBV shaders] Shine icon, assets and injected hooks removed from the pinned upstream patch")
# Keep the custom bitmap font atlases (Qrafty replaces ascii/accented/nonlatin textures) and
# MERGE pack font definitions (Enchant Icons, Boss Bar) into the native ones. Copying a pack's
# font JSON over the native file deleted every native provider and turned all text into tofu;
# skipping it instead meant the packs' custom characters never rendered. pack_json_merge.py
# keeps the native providers, puts the pack's validated glyph providers in front of them, and
# drops anything Eagler's font loader cannot handle.
font_branch = """            elif relative.startswith("assets/"):
                target = RESOURCE_ROOT / relative"""
font_branch_fixed = """            elif relative.startswith("assets/"):
                if (
                    relative.split("/")[2:3] == ["font"]
                    and relative.lower().endswith(".json")
                ):
                    try:
                        vbv_font_bytes = zf.read(raw_name)
                    except KeyError:
                        continue
                    vbv_pack_names = {n.lstrip("/") for n in names}
                    print(vbv_merge_font_definition(
                        vbv_font_bytes,
                        RESOURCE_ROOT / relative,
                        mod_id + " " + relative,
                        lambda ns, path: (root + "assets/" + ns + "/" + path) in vbv_pack_names
                        or (RESOURCE_ROOT / "assets" / ns / path).is_file(),
                    ))
                    continue
                if (
                    relative.split("/")[2:3] == ["atlases"]
                    and relative.lower().endswith(".json")
                ):
                    # Atlas definitions combine across packs. Copying one over the native file
                    # (visual_armor_trims ships items.json with only its own sources) dropped the
                    # `directory item/` source and made every item texture missing.
                    try:
                        vbv_atlas_bytes = zf.read(raw_name)
                    except KeyError:
                        continue
                    print(vbv_merge_atlas_definition(
                        vbv_atlas_bytes,
                        RESOURCE_ROOT / relative,
                        mod_id + " " + relative,
                    ))
                    continue
                if (
                    relative.split("/")[2:3] == ["items"]
                    and relative.lower().endswith(".json")
                ):
                    # The shield's orientation lives in its item definition: the game's own
                    # items/shield.json rotates the special shield model 180 degrees, and a pack
                    # that replaces that file (Enchantment Outlines) drops the rotation, which
                    # draws the shield backwards. It is put back here.
                    try:
                        vbv_item_bytes = zf.read(raw_name)
                    except KeyError:
                        continue
                    vbv_clean_item_bytes = vbv_orient_shield_item_definition(
                        vbv_item_bytes, mod_id + " " + relative
                    )
                    if vbv_clean_item_bytes is not None:
                        target = RESOURCE_ROOT / relative
                        target.parent.mkdir(parents=True, exist_ok=True)
                        target.write_bytes(vbv_clean_item_bytes)
                        continue
                if (
                    relative.split("/")[2:3] == ["models"]
                    and relative.lower().endswith(".json")
                ):
                    # A model parented to "builtin/entity" cannot load here (1.21.4 replaced it with
                    # minecraft:special), and the shield fell back to the missing model. Keeping the
                    # file without its parent is not right either: its 1.20 display transforms put
                    # the shield's handle on the wrong side, so the file is left out completely and
                    # the game's special renderer draws the shield.
                    try:
                        vbv_model_bytes = zf.read(raw_name)
                    except KeyError:
                        continue
                    vbv_clean_model_bytes = vbv_clean_model_definition(
                        vbv_model_bytes, mod_id + " " + relative
                    )
                    if vbv_clean_model_bytes is not None:
                        # b"" means "do not copy this file at all"; None means "copy it unchanged".
                        if vbv_clean_model_bytes:
                            target = RESOURCE_ROOT / relative
                            target.parent.mkdir(parents=True, exist_ok=True)
                            target.write_bytes(vbv_clean_model_bytes)
                        continue
                target = RESOURCE_ROOT / relative"""
if upstream.count(font_branch.encode("utf-8")) != 1:
    raise SystemExit("::error::Expected resource-pack asset extraction branch was not found exactly once")
upstream = upstream.replace(font_branch.encode("utf-8"), font_branch_fixed.encode("utf-8"), 1)

font_helper = (PATCH_DIR / "pack_json_merge.py").read_text(encoding="utf-8")
extract_def = b"def extract_resource_pack(zippath, mod_id):\n"
if upstream.count(extract_def) != 1:
    raise SystemExit("::error::Expected extract_resource_pack definition was not found exactly once")
upstream = upstream.replace(extract_def, (font_helper + "\n\n").encode("utf-8") + extract_def, 1)
print("[VBV font compatibility] pack font definitions are merged into the native ones; custom glyphs are enabled.")

# Embedded packs are now real pack layers rather than a flattened resource merge: each ModsPack zip
# has its own resource tree, so the Mods screen can switch it on or off and reload resource packs.
extract_replacement = (PATCH_DIR / "embedded_pack_extract.py").read_text(encoding="utf-8")
extract_start = upstream.find(b"def extract_resource_pack(zippath, mod_id):\n")
extract_end = upstream.find(b"\npack_entries = []\n", extract_start)
if extract_start < 0 or extract_end < 0:
    raise SystemExit("::error::Expected bundled resource-pack extractor was not found")
upstream = upstream[:extract_start] + extract_replacement.encode("utf-8") + upstream[extract_end:]
print("[VBV packs] bundled resource packs are extracted as layered packs with per-pack toggle support.")

# The V (Mods) and M (World Map) hotkeys fired in every screen unless a text box had focus, so M
# opened the map from the inventory, the creative menu, a book or a sign. Only open them from the
# plain game view.
hotkey_old = b"""&& (screen == null || !(screen.getFocused() instanceof EditBox))) {
            if (event.key() == 86) {"""
hotkey_new = b"""&& screen == null) {
            if (event.key() == 86) {"""
if upstream.count(hotkey_old) != 1:
    raise SystemExit("::error::Expected V/M hotkey dispatch was not found exactly once")
upstream = upstream.replace(hotkey_old, hotkey_new, 1)
print("[VBV hotkeys] V (Mods) and M (World Map) now only open when no menu is showing.")
upstream_path = CLIENT_SIDE / "patch/.upstream_apply_vbv_patch.py"
upstream_path.write_bytes(upstream)
try:
    subprocess.run([sys.executable, str(upstream_path), *sys.argv[1:]], check=True)
finally:
    upstream_path.unlink(missing_ok=True)

embedded_packs = PATCH_DIR / "patch_embedded_packs.py"
if embedded_packs.is_file():
    subprocess.run([sys.executable, str(embedded_packs), *sys.argv[1:]], check=True)

post = CLIENT_SIDE / "patch/post_vbv_fixes.py"
if post.is_file():
    subprocess.run([sys.executable, str(post), *sys.argv[1:]], check=True)

# Clouds: the setup kit's stub cloud shader and CloudRenderer's web early-return are replaced by a
# real R8_SINT 2D-texture path on WebGL2. Resource-pack cloud textures (textures/environment/
# clouds.png) and cloud shader overrides still take precedence through the normal resource reload.
cloud_rendering = PATCH_DIR / "patch_cloud_rendering.py"
subprocess.run([sys.executable, str(cloud_rendering), *sys.argv[1:]], check=True)

# Build version: the workflow asks for the client version and this stage writes it into the copied
# VBVClient.VERSION, which the boot/loading screens, the Mods list and the release check read.
client_version = PATCH_DIR / "patch_client_version.py"
if client_version.is_file():
    subprocess.run([sys.executable, str(client_version), *sys.argv[1:]], check=True)

# The upstream patch injects the V/M hotkeys as two hardcoded key codes. Route those two
# conditions through VBVKeybinds so Options > Modded Settings > Keybinds... can change them.
keybind_dispatch = PATCH_DIR / "patch_keybind_dispatch.py"
if keybind_dispatch.is_file():
    subprocess.run([sys.executable, str(keybind_dispatch), *sys.argv[1:]], check=True)

sleep_restore = CLIENT_SIDE / "patch/restore_upstream_sleep.py"
if sleep_restore.is_file():
    subprocess.run([sys.executable, str(sleep_restore), *sys.argv[1:]], check=True)


runtime_patch = CLIENT_SIDE / "patch/patch_wasm_runtime.py"
if runtime_patch.is_file():
    subprocess.run([sys.executable, str(runtime_patch), *sys.argv[1:]], check=True)

i64_guard = CLIENT_SIDE / "patch/patch_wasm_i64_guard.py"
if i64_guard.is_file():
    subprocess.run([sys.executable, str(i64_guard), *sys.argv[1:]], check=True)

# Upgrade the generated U2 workspace from TeaVM 0.13.0 to 0.13.1 before
# Gradle compiles the game. This is required for the WASM-GC async-method fix.
teavm_version = CLIENT_SIDE / "patch/patch_teavm_version.py"
if teavm_version.is_file():
    subprocess.run([sys.executable, str(teavm_version), *sys.argv[1:]], check=True)

# TeaVM's generated standalone runtime contains a dynamic global resolver.
# Apply the CSP-safe/property-walking replacement after the packager hook is
# installed, so the final HTML cannot reach new Function() for global lookup.
final_runtime = CLIENT_SIDE / "patch/patch_final_runtime_resolver.py"
if final_runtime.is_file():
    subprocess.run([sys.executable, str(final_runtime), *sys.argv[1:]], check=True)

# TeaVM currently emits warnings for the original World Map file-picker
# @JSBody. Replace it with a deliberately simple script before Java compilation.
worldmap_import = CLIENT_SIDE / "patch/patch_worldmap_import_js.py"
if worldmap_import.is_file():
    subprocess.run([sys.executable, str(worldmap_import), *sys.argv[1:]], check=True)

# Dungeons II-style title/loading UI is applied last so the pinned upstream
# patch and post-fixes cannot overwrite its screen-navigation hooks.
dungeons_ui = CLIENT_SIDE / "patch/apply_dungeons_ui.py"
if dungeons_ui.is_file():
    subprocess.run([sys.executable, str(dungeons_ui), *sys.argv[1:]], check=True)

# Apply the Dungeons-style home layout and optional animated panorama overlay
# after the main Dungeons patch has copied the VBV screen sources into the
# generated workspace.
dungeons_home = CLIENT_SIDE / "patch/apply_dungeons_home.py"
if dungeons_home.is_file():
    subprocess.run([sys.executable, str(dungeons_home), *sys.argv[1:]], check=True)

# The storage backend remains filesystem-capable, but its floating JavaScript
# launcher is removed. Storage is now opened only through the native Minecraft
# storage screen and its tabbed UI.
storage_ui = CLIENT_SIDE / "patch/remove_storage_launcher.py"
if storage_ui.is_file():
    subprocess.run([sys.executable, str(storage_ui), *sys.argv[1:]], check=True)

# Some source assets are AVIF/WebP files carrying a .png name. Vanilla's
# Minecraft PNG loader rejects those bytes with "Bad PNG Signature" during
# the initial resource reload, so normalize every PNG-named resource before
# Gradle/TeaVM packages the assets into assets.epk.
normalize_png = CLIENT_SIDE / "patch/normalize_png_assets.py"
if normalize_png.is_file():
    subprocess.run(
        [sys.executable, str(normalize_png), str(Path(sys.argv[1]).resolve() / "game" / "src" / "main" / "resources")],
        check=True,
    )

# Add skin-textured first-person arms after vanilla has been injected. The
# patch only submits the arm mesh; vanilla retains every held-item transform.
first_person_arms = PATCH_DIR / "patch_first_person_arms.py"
if first_person_arms.is_file():
    subprocess.run([sys.executable, str(first_person_arms), *sys.argv[1:]], check=True)

# Let the launcher's Modrinth installer hand downloaded packs to Eagler's own
# pack importer, and make every screen re-layout when the canvas size changes
# (browser fullscreen, window resize) even if no resize event reached it.
pack_installer_hook = PATCH_DIR / "patch_pack_installer_hook.py"
if pack_installer_hook.is_file():
    subprocess.run([sys.executable, str(pack_installer_hook), *sys.argv[1:]], check=True)
# Options > Resource Packs gets a Modrinth button (the Launcher screen no longer carries one).
pack_modrinth_button = PATCH_DIR / "patch_pack_modrinth_button.py"
if pack_modrinth_button.is_file():
    subprocess.run([sys.executable, str(pack_modrinth_button), *sys.argv[1:]], check=True)
screen_resize_guard = PATCH_DIR / "patch_screen_resize_guard.py"
if screen_resize_guard.is_file():
    subprocess.run([sys.executable, str(screen_resize_guard), *sys.argv[1:]], check=True)

# Level of Detail: Options > Modded Settings button, far-terrain draw call, fog/far-plane
# adjustments and chunk capture. Inert while the LOD setting is Off.
lod_hooks = PATCH_DIR / "patch_lod_hooks.py"
if lod_hooks.is_file():
    subprocess.run([sys.executable, str(lod_hooks), *sys.argv[1:]], check=True)

# Entity Culling: skip drawing entities and block entities hidden behind solid blocks. Three
# small hooks in LevelExtractor; inert when the Entity Culling setting is switched off.
entity_culling_hooks = PATCH_DIR / "patch_entity_culling_hooks.py"
if entity_culling_hooks.is_file():
    subprocess.run([sys.executable, str(entity_culling_hooks), *sys.argv[1:]], check=True)

# Custom entity models: resource-pack .jem/.jpm files (OptiFine format) replace parts of the
# vanilla entity models. Three small hooks; inert when the setting is off.
cem_hooks = PATCH_DIR / "patch_cem_hooks.py"
if cem_hooks.is_file():
    subprocess.run([sys.executable, str(cem_hooks), *sys.argv[1:]], check=True)

# Chat Heads: the sender profile from ChatListener is attached to the message and ChatComponent
# indents only that message's own lines to make room for the face.
chat_skin_layers = PATCH_DIR / "patch_chat_heads_skin_layers.py"
if chat_skin_layers.is_file():
    subprocess.run([sys.executable, str(chat_skin_layers), *sys.argv[1:]], check=True)

# Custom sky: OptiFine/MCPatcher sky layer properties in resource packs are read on reload and
# drawn in the sky pass. Inert for packs without optifine/sky properties.
custom_sky_hooks = PATCH_DIR / "patch_custom_sky_hooks.py"
if custom_sky_hooks.is_file():
    subprocess.run([sys.executable, str(custom_sky_hooks), *sys.argv[1:]], check=True)

# Connected textures: OptiFine/MCPatcher standard 47-tile method=ctm rules are read from the
# resource packs, their tiles are added to the block atlas, and full block faces pick a tile from
# the eight neighbours. Inert for packs without optifine/ctm properties, or when CTM is off.
ctm_hooks = PATCH_DIR / "patch_ctm_hooks.py"
if ctm_hooks.is_file():
    subprocess.run([sys.executable, str(ctm_hooks), *sys.argv[1:]], check=True)

# Polytone pack colours: block colormaps replace a face's tint, colors.json biome_colors replace the four
# biome colour functions, and map.* / map_color feed the world map. Inert with no Polytone files in a
# pack, or when Polytone is switched off in the Mods screen.
polytone_hooks = PATCH_DIR / "patch_polytone_hooks.py"
if polytone_hooks.is_file():
    subprocess.run([sys.executable, str(polytone_hooks), *sys.argv[1:]], check=True)

# OptiFine emissive textures: a texture with a <name>_e.png companion is submitted a second time
# with the fullbright emissive pipeline. Off by default only when the feature switch is off; the
# scan is inert when no pack has companions.
emissive_hooks = PATCH_DIR / "patch_emissive.py"
if emissive_hooks.is_file():
    subprocess.run([sys.executable, str(emissive_hooks), *sys.argv[1:]], check=True)

# OptiFine Custom Item Textures: per-stack CIT rules can pick a model and remap the baked item
# sprites. The scanner is reloaded from ModelManager and stays out of the way with no rules.
cit_hooks = PATCH_DIR / "patch_cit.py"
if cit_hooks.is_file():
    subprocess.run([sys.executable, str(cit_hooks), *sys.argv[1:]], check=True)

# Boot pages: the launch countdown and the early-load splash that prints "Unpacking assets..." are
# rebuilt in the same black-and-white Mojang style as the in-game loading overlay. Markup and CSS only.
boot_splash = PATCH_DIR / "patch_boot_splash.py"
if boot_splash.is_file():
    subprocess.run([sys.executable, str(boot_splash), *sys.argv[1:]], check=True)

# Pre-game launcher: the countdown page becomes the launcher, and the game boot waits for
# its Play button. Runs after boot_splash because it replaces that page.
pregame = PATCH_DIR / "patch_pregame_launcher.py"
if pregame.is_file():
    subprocess.run([sys.executable, str(pregame), *sys.argv[1:]], check=True)

# Start-up flow: skip the profile/skin screen that upstream wraps around the title screen, so the
# game opens on the main menu. The editor is still reachable from the title screen.
skip_profile = PATCH_DIR / "patch_skip_profile_screen.py"
if skip_profile.is_file():
    subprocess.run([sys.executable, str(skip_profile), *sys.argv[1:]], check=True)

# World loading: the integrated-server busy screen and the single-thread terrain screen get the VBV
# look, and the first worldgen bursts are shortened so the page repaints while the spawn builds.
loading_theme = PATCH_DIR / "patch_loading_theme.py"
if loading_theme.is_file():
    subprocess.run([sys.executable, str(loading_theme), *sys.argv[1:]], check=True)

# Asset pack unpack: the whole pack is one compressed stream that used to inflate in a single
# blocking call, which is what froze the tab on a slow machine. This slices it and drives the boot
# splash bar; it changes nothing about which assets are unpacked.
epk_yield = PATCH_DIR / "patch_epk_yield.py"
if epk_yield.is_file():
    subprocess.run([sys.executable, str(epk_yield), *sys.argv[1:]], check=True)

# Start-up timer: records how long the resource reload and each of its listeners take.
# Records timestamps only; it never changes what the game loads.
boot_hooks = PATCH_DIR / "patch_boot_hooks.py"
if boot_hooks.is_file():
    subprocess.run([sys.executable, str(boot_hooks), *sys.argv[1:]], check=True)

# Frame phases: three pairs of empty calls in LevelRenderer so the FPS meter can report how much of
# a frame went to building chunk meshes, uploading them and drawing the terrain. No behaviour change.
perf_hooks = PATCH_DIR / "patch_perf_hooks.py"
if perf_hooks.is_file():
    subprocess.run([sys.executable, str(perf_hooks), *sys.argv[1:]], check=True)

# Screenshots: the game's own screenshot key writes the PNG into the managed storage folder and the
# original browser download remains the fallback when the frame cannot be read back.
screenshot_storage = PATCH_DIR / "patch_screenshot_storage.py"
if screenshot_storage.is_file():
    subprocess.run([sys.executable, str(screenshot_storage), *sys.argv[1:]], check=True)

# Inventory Sorter: two tiny helpers on AbstractContainerScreen plus a call at the top of its key
# handler. The sort itself is a short queue of normal pick-up clicks.
inventory_sorter = PATCH_DIR / "patch_inventory_sorter.py"
if inventory_sorter.is_file():
    subprocess.run([sys.executable, str(inventory_sorter), *sys.argv[1:]], check=True)

# Mouse Tweaks: four mouse hooks on AbstractContainerScreen plus four small public helpers. The
# rules stay in VBVMouseTweaks, and every action is an ordinary pick-up click.
mouse_tweaks = PATCH_DIR / "patch_mouse_tweaks.py"
if mouse_tweaks.is_file():
    subprocess.run([sys.executable, str(mouse_tweaks), *sys.argv[1:]], check=True)

# Importable mods: three hooks (item registration before the registries freeze, the mods' resource packs,
# and their creative-tab entries). With no mods imported they change nothing about the game.
mods_hooks = PATCH_DIR / "patch_mods_hooks.py"
if mods_hooks.is_file():
    subprocess.run([sys.executable, str(mods_hooks), *sys.argv[1:]], check=True)

# Importable mods, events.json: calls placed after the game's own item use, block break/place/use, stepping, random
# ticks and mob spawn/hurt/death/attack/tick, plus player join. Each call does nothing unless a loaded mod has a rule.
mods_events_hooks = PATCH_DIR / "patch_mods_events_hooks.py"
if mods_events_hooks.is_file():
    subprocess.run([sys.executable, str(mods_events_hooks), *sys.argv[1:]], check=True)

# Importable mods, per-server rules: the client may send the custom payload "vbvclient:mods" (a JSON list of the
# enabled mods allowed on that server, plus the emulated loader and Fabric API) right after the client brand while
# joining. Skipped for LAN worlds, Realms and ?safe sessions; a problem is logged and never stops the join.
mods_net_hooks = PATCH_DIR / "patch_mods_net_hooks.py"
if mods_net_hooks.is_file():
    subprocess.run([sys.executable, str(mods_net_hooks), *sys.argv[1:]], check=True)

# Network registry load: the server sends its synchronized registries during configuration, and a load this client
# cannot reproduce used to end the connection with "Internal Exception: ... Network Registry Load". The patched
# collector rebuilds the load from the client's own data pack, skipping entries it cannot load; if that also fails,
# the client disconnects with a readable reason instead of the internal exception.
registry_load_fallback = PATCH_DIR / "patch_registry_load_fallback.py"
if registry_load_fallback.is_file():
    subprocess.run([sys.executable, str(registry_load_fallback), *sys.argv[1:]], check=True)

# Punchy resource packs: the pack's first-person animation files are read on every resource reload, and the
# first-person arm/item draw is offered to VBVPunchy first. Needs patch_cem_hooks.py (its reload line is an anchor).
# Inert while Punchy is switched off or no pack is loaded.
punchy_hooks = PATCH_DIR / "patch_punchy_hooks.py"
if punchy_hooks.is_file():
    subprocess.run([sys.executable, str(punchy_hooks), *sys.argv[1:]], check=True)

# Respackopts: resource packs that ship a respackopts.json5 get their .rpo rules applied when the pack is opened
# (Pack.open), and each selected pack with options gets a settings button on its row. Packs without one are unchanged.
rpo_hooks = PATCH_DIR / "patch_rpo_hooks.py"
if rpo_hooks.is_file():
    subprocess.run([sys.executable, str(rpo_hooks), *sys.argv[1:]], check=True)

# Shader packs (OptiFine format): the terrain draw list is captured as the game builds it, the opaque terrain line is offered to the
# shader pack first (the game's own draw and its translucent draw are skipped only when the pack drew), the final level projection is
# handed over, and the WebGL 2 backend installs a bridge so the pack can reach the GL context. Inert until a pack is chosen.
# Runs after patch_perf_hooks.py, which brackets the opaque draw line this wraps.
shaderpack_hooks = PATCH_DIR / "patch_shaderpack_hooks.py"
if shaderpack_hooks.is_file():
    subprocess.run([sys.executable, str(shaderpack_hooks), *sys.argv[1:]], check=True)

# Visuality: native particles from the Visuality mod (water circles, slime blobs, charge bolts, sparkles,
# souls and hit particles). The three game hooks replace slime landing dust, add hurt particles and swap
# the sprint dust on wither base blocks for a soul; clear sprite caches on every resource reload.
visuality_hooks = PATCH_DIR / "patch_visuality_hooks.py"
if visuality_hooks.is_file():
    subprocess.run([sys.executable, str(visuality_hooks), *sys.argv[1:]], check=True)

# Time & Weather: client-only time offset and rain/thunder levels. The two client hooks feed the clock
# timelines, sky, fog, weather particles and renderer; no server state or command is touched.
time_weather_hooks = PATCH_DIR / "patch_time_weather_hooks.py"
if time_weather_hooks.is_file():
    subprocess.run([sys.executable, str(time_weather_hooks), *sys.argv[1:]], check=True)

# Better Advancements and Enchantment Descriptions: the advancement screen opens through a factory
# that can fall back to the vanilla screen, and the enchantment tooltip lines get one description
# under each name. With both mods switched off in the Mods page, the vanilla UI is unchanged.
advancement_enchdesc_hooks = PATCH_DIR / "patch_advancement_enchdesc_hooks.py"
if advancement_enchdesc_hooks.is_file():
    subprocess.run([sys.executable, str(advancement_enchdesc_hooks), *sys.argv[1:]], check=True)

# Social: the pause menu gets a Social button that opens the native Friends screen. With the
# Friends service not set up the screen still opens and offers to create an account.
social_hook = PATCH_DIR / "patch_social_hook.py"
if social_hook.is_file():
    subprocess.run([sys.executable, str(social_hook), *sys.argv[1:]], check=True)

# Imported mods' ores: the rule reader and the position maths are game-free and tested; this one
# call in ChunkGenerator.applyBiomeDecoration puts the ores into a new chunk. Runs after the mods
# hooks, so the server side of the mod list is already in place.
mod_worldgen = PATCH_DIR / "patch_mod_worldgen.py"
if mod_worldgen.is_file():
    subprocess.run([sys.executable, str(mod_worldgen), *sys.argv[1:]], check=True)

# Litematica-style ghost schematics: the .litematic reader and the ghost mesh are VBV classes; the
# two hooks only open the screen on L and draw the mesh after the translucent terrain.
litematica = PATCH_DIR / "patch_litematica.py"
if litematica.is_file():
    subprocess.run([sys.executable, str(litematica), *sys.argv[1:]], check=True)

# Native ports of ShieldFixes, ShieldStatus and Status Effect Timer.
shieldfixes_hooks = PATCH_DIR / "patch_shieldfixes_hooks.py"
if shieldfixes_hooks.is_file():
    subprocess.run([sys.executable, str(shieldfixes_hooks), *sys.argv[1:]], check=True)
shieldstatus_hooks = PATCH_DIR / "patch_shieldstatus_hooks.py"
if shieldstatus_hooks.is_file():
    subprocess.run([sys.executable, str(shieldstatus_hooks), *sys.argv[1:]], check=True)
statuseffecttimer_hooks = PATCH_DIR / "patch_statuseffecttimer_hooks.py"
if statuseffecttimer_hooks.is_file():
    subprocess.run([sys.executable, str(statuseffecttimer_hooks), *sys.argv[1:]], check=True)

# Slice guard: GPU buffer uploads clip to their destination slice instead of throwing, and the CPU
# staging copy builds its view without the injected ByteBuffer.slice(int,int) overload.
slice_guard = PATCH_DIR / "patch_slice_guard.py"
if slice_guard.is_file():
    subprocess.run([sys.executable, str(slice_guard), *sys.argv[1:]], check=True)

# World backups and per-server packs: Minecraft.tick runs the backup job after a world closes, and a
# server join applies the profile's saved packs. Must run after post_vbv_fixes.py, which copies the
# VBVStorage sources this stage edits.
world_backup = PATCH_DIR / "patch_world_backup.py"
if world_backup.is_file():
    subprocess.run([sys.executable, str(world_backup), *sys.argv[1:]], check=True)

# Scan both VBV sources and the fully patched generated workspace. This runs
# after every source-injection stage and before Gradle/TeaVM compilation.
js_long_checker = PATCH_DIR / "check_js_long_boundary.py"
generated_root = Path(sys.argv[1]).resolve() if len(sys.argv) >= 2 else None
java_roots = [CLIENT_SIDE / "src" / "main" / "java"]
if generated_root is not None:
    java_roots.append(generated_root / "game" / "src" / "main" / "java")
scan_roots = [str(root) for root in java_roots if root.is_dir()]
if not scan_roots:
    raise SystemExit("::error::No Java source roots found for the TeaVM JS-boundary check")
subprocess.run([sys.executable, str(js_long_checker), *scan_roots], check=True)

#!/usr/bin/env python3
"""Verify that the VBV mods, launcher, hooks and resource packs were injected into a
generated Eaglercraft 26.4.1 project.

usage: python3 VBV/test/check_26_4_injection.py <generated-26.4.1-project>

Reads VBV_CLIENT_VERSION (default 2.0.0). Uses ModsPack/ and VBV/PackIcons/ from the
repo that contains this script.
"""
from pathlib import Path
import json
import os
import re
import struct
import sys

if len(sys.argv) < 2:
    raise SystemExit("usage: check_26_4_injection.py <generated-26.4.1-project>")
ROOT = Path(sys.argv[1]).resolve()
REPO = Path(__file__).resolve().parent.parent.parent
JAVA = ROOT / "game" / "src" / "main" / "java"
RES = ROOT / "game" / "src" / "main" / "resources"
V = JAVA / "com" / "melonman106" / "vbvclient"
errors = []


def check(cond, message):
    if not cond:
        errors.append(message)


def read(path):
    return path.read_text(encoding="utf-8", errors="ignore") if path.is_file() else ""


def hook(rel, token):
    check(token in read(JAVA / rel), f"Hook {token!r} is missing from {rel}")


def source(rel, token):
    check(token in read(V / rel), f"VBV source {rel} does not contain {token!r}")


def pack(rel, token):
    check(token in read(ROOT / rel), f"Patched file {rel} does not contain {token!r}")


# --- client version ---
expected = re.sub(r"\s+", "", os.environ.get("VBV_CLIENT_VERSION") or "2.0.0")
check(f'public static final String VERSION = "{expected}";' in read(V / "VBVClient.java"),
      f"The client version was not stamped into VBVClient.java (expected {expected})")

# --- generated pack registry ---
registry_path = V / "VBVGeneratedPackMods.java"
registry = read(registry_path)
check("public static VBVEmbeddedPack[] packs()" in registry,
      "Generated pack registry has no packs() accessor")
zip_count = sum(1 for p in (REPO / "ModsPack").rglob("*.zip")
                if p.is_file() and "__MACOSX" not in p.parts)
registered = registry.count("VBVClient.registerMod")
check(zip_count > 0 and registered == zip_count,
      f"Only {registered} of {zip_count} resource packs were imported")
check("qrafty" in registry.lower(), "Qrafty font pack was not registered")
pack_ids = re.findall(r'new VBVEmbeddedPack\("([^"]+)"', registry)
for pack_id in pack_ids:
    check((RES / "vbvclient_packs" / pack_id).is_dir(),
          f"Bundled pack directory is missing: vbvclient_packs/{pack_id}")
    check((RES / "assets/vbvclient/textures/mods" / pack_id / "pack.png").is_file(),
          f"Bundled pack icon is missing: {pack_id}/pack.png")
check(len(pack_ids) == zip_count, f"Generated registry lists {len(pack_ids)} packs, expected {zip_count}")

# --- VBV sources ---
for rel in (
    "VBVClient.java", "VBVSafeMode.java", "VBVCloudShader.java", "VBVHardware.java", "VBVPackIndex.java",
    "VBVSettingsFile.java", "VBVConfigStore.java", "VBVAppleSkin.java", "VBVExtraFeatures.java",
    "VBVFirstPersonAnimations.java", "VBVFirstPersonAnimationsConfigScreen.java", "VBVStorage.java",
    "VBVStorageScreen.java", "VBVGeneratedPackMods.java", "VBVLauncherScreen.java", "VBVModrinth.java",
    "VBVPackInstaller.java", "VBVTheme.java", "VBVUi.java", "VBVLod.java", "VBVLodCache.java",
    "VBVLodRenderer.java", "VBVModdedSettingsScreen.java", "VBVKeybinds.java", "VBVKeybindConfigScreen.java",
    "VBVMapPainter.java", "VBVWorldMapScreen.java", "VBVEntityCulling.java", "VBVPerf.java", "VBVAdaptive.java",
    "VBVMemory.java", "VBVDiagnosticsScreen.java", "VBVCem.java", "VBVCemJem.java", "VBVCemExpr.java",
    "VBVCemRig.java", "VBVCemNames.java", "VBVCemNbt.java", "VBVCtm.java", "VBVCtmCore.java", "VBVFriends.java",
    "VBVFriendsScreen.java", "VBVFriendsConfirmScreen.java", "VBVFriendsOptionScreen.java",
    "VBVVoice.java", "VBVErvVoice.java", "VBVErvVoiceScreen.java",
    "VBVBetterF3.java", "VBVBoot.java", "VBVLoadingTheme.java",
    "VBVPanoramaOverlay.java", "VBVSplashScreen.java", "VBVModrinthScreen.java", "VBVBootScreen.java",
    "VBVDungeonsTitleScreen.java", "VBVNotifications.java", "VBVPotionHud.java", "VBVInventorySorter.java",
    "VBVScreenshots.java", "VBVScreenshotsScreen.java", "VBVModrinthUpdatesScreen.java", "VBVEmbeddedPack.java",
    "VBVEmbeddedPacks.java", "VBVEmbeddedPackResources.java", "VBVEmbeddedPackSource.java", "VBVShieldState.java",
    "VBVShieldFixes.java", "VBVShieldStatus.java", "VBVShieldSpecialSubmitter.java", "VBVStatusEffectTimer.java",
    "VBVDynamicTexture.java", "VBVMouseTweaks.java", "VBVShulkerViewer.java", "VBVPunchy.java", "VBVPolytone.java",
    "VBVPolytoneAtlas.java", "VBVPolytoneParticle.java", "VBVCustomSky.java", "VBVShaderPack.java", "VBVNav.java",
    "VBVEmissive.java", "VBVCit.java", "VBVLitematica.java", "VBVLitematicaRenderer.java", "VBVGlBridge.java",
    "Actually3DStuffCompat.java", "VBVClientTimeWeather.java", "VBVWorldBackup.java", "VBVAdvancements.java",
    "VBVPackPriority.java", "VBVOptifine.java", "HerzVBVBridge.java", "HerzClient.java", "HerzMod.java",
    "HerzModRegistry.java", "mods/ModBootstrap.java", "mods/ModPlatform.java", "mods/ModItemGroups.java",
    "mods/ModPackSource.java", "mods/ModPackResources.java", "mods/ModStore.java", "mods/ModPackage.java",
    "mods/FabricFaker.java", "mods/ModContent.java", "mods/ModContentBootstrap.java", "mods/ModBlock.java",
    "mods/ModCropBlock.java", "mods/ModMobEffect.java", "mods/ModPotionItem.java", "mods/ModHud.java",
    "mods/ModRecipes.java", "fabriccompat/FabricCompatClient.java", "fabriccompat/FabricLoader.java",
    "fabriccompat/ModMetadata.java", "fabriccompat/ModContainer.java", "fabriccompat/ModInitializer.java",
    "fabriccompat/ClientTickEvents.java", "fabriccompat/ClientLifecycleEvents.java", "fabriccompat/KeyBinding.java",
    "fabriccompat/KeyBindingHelper.java", "fabriccompat/EnvType.java",
    "via/VBVVia.java", "via/VBVViaPipeline.java", "via/VBVViaServerVersions.java",
    "via/VBVViaSettings.java", "via/VBVProtocols.java", "via/VBVViaSelectScreen.java",
    "via/VBVViaSync.java",
):
    check((V / rel).is_file(), f"Required VBV source was not injected: {rel}")
for rel in (
    "BetterAdvancementsScreen.java", "BetterAdvancementsResources.java", "BetterAdvancementTab.java",
    "BetterAdvancementTabType.java", "BetterAdvancementWidget.java", "BetterDisplayInfo.java",
    "BetterDisplayInfoRegistry.java", "AdvancementComparer.java", "CriteriaDetail.java",
    "CriterionGrid.java", "CriterionTranslator.java", "RenderUtil.java", "ColorHelper.java",
):
    check((V / rel).is_file(), f"Required Better Advancements source was not injected: {rel}")
for rel in (
    "net/fabricmc/api/ModInitializer.java", "net/fabricmc/api/EnvType.java",
    "net/fabricmc/loader/api/FabricLoader.java", "net/fabricmc/loader/api/ModContainer.java",
    "net/fabricmc/loader/api/metadata/ModMetadata.java",
    "net/fabricmc/fabric/api/client/event/lifecycle/v1/ClientTickEvents.java",
    "net/fabricmc/fabric/api/client/event/lifecycle/v1/ClientLifecycleEvents.java",
    "net/fabricmc/fabric/api/client/event/lifecycle/v1/ClientResourceEvents.java",
    "net/fabricmc/fabric/api/client/screen/v1/ScreenEvents.java",
    "net/fabricmc/fabric/api/client/rendering/v1/HudRenderCallback.java",
    "net/fabricmc/fabric/api/client/keybinding/v1/KeyBindingHelper.java",
):
    check((JAVA / rel).is_file(), f"Required Fabric shim source is missing: {rel}")

# --- VBV startup, Fabric and navigation wiring ---
source("VBVClient.java", "HerzVBVBridge.register")
check("HerzVBVBridge.initialize" not in read(V / "VBVClient.java"),
      "VBVClient.java must not call HerzVBVBridge.initialize directly")
source("fabriccompat/FabricCompatClient.java", "HerzVBVBridge.initialize")
source("HerzClient.java", "FabricCompatClient.initialize")
source("HerzClient.java", "FabricCompatClient.tick")
source("VBVClient.java", "HudRenderCallback.EVENT.register")
source("VBVClient.java", "ClientTickEvents.END_CLIENT_TICK.register")
source("VBVClient.java", "setAfterStorageRecovery(VBVConfigStore::loadAll)")
source("VBVClient.java", "VBVVisuality.setClientHooks(VBVVisualityClient.INSTANCE);")
source("VBVClient.java", "VBVVisualityClient.onReload()")
source("VBVClient.java", "VBVVisualityClient.tick(client)")
source("VBVVisualityClient.java", "class VBVVisualityClient implements VBVVisuality.ClientHooks")
check("net.minecraft.client." not in read(V / "VBVVisuality.java"),
      "VBVVisuality must not reference client classes; keep them in VBVVisualityClient")
source("VBVClient.java", "VBVErvVoice.render")
source("VBVClient.java", "VBVErvVoice.tick()")
source("VBVExtraFeatures.java", "VBVErvVoice.onVoiceKey()")
source("VBVErvVoice.java", "window.VBVErvVoiceBridge")
source("VBVErvVoice.java", "minecraft:register")
source("VBVClient.java", "VBVPotionHud.render")
source("VBVClient.java", "VBVInventorySorter.tick")
source("VBVExtraFeatures.java", "KeyBindingHelper.registerKeyBinding")
source("VBVModrinthScreen.java", "VBVModrinthUpdatesScreen")
source("VBVFirstPersonAnimationsConfigScreen.java", "VBVFirstPersonAnimations.toggle()")
source("VBVFirstPersonAnimations.java", "return enabled;")
source("VBVLauncherScreen.java", "EaglerProfileScreen26")
source("VBVLauncherScreen.java", "EaglerProfile.getActiveSkinResourceLocation")
source("VBVDungeonsTitleScreen.java", "VBVLauncherScreen")
source("VBVDungeonsTitleScreen.java", "VBVSplashScreen")
source("VBVDungeonsTitleScreen.java", "VBVNotifications.onMainMenuShown")
source("VBVDungeonsTitleScreen.java", "VBVNotifications.renderPanel")
source("VBVNav.java", "SafetyScreen")
source("VBVNav.java", "JoinMultiplayerScreen")
source("VBVNav.java", "SelectWorldScreen")
source("VBVNav.java", "EaglerIntegratedServerStartupScreen")
source("VBVNav.java", "OptionsScreen")
check("VBV_STORAGE_MANAGER_V1" in read(REPO / "VBV" / "patch" / "storage_manager.js"),
      "Filesystem storage manager source is missing")
hook("net/minecraft/client/Minecraft.java", "VBVClient.init()")
hook("net/minecraft/client/Minecraft.java", "FabricCompatClient.startTick(this);")
hook("net/minecraft/client/Minecraft.java", "FabricCompatClient.stop(this);")
hook("net/minecraft/client/Minecraft.java", "ClientResourceEvents.fireReload")
hook("net/minecraft/client/Minecraft.java", "VBV_BUNDLED_PACK_SOURCE")
hook("net/minecraft/client/Minecraft.java", "ModPackSource")
hook("net/minecraft/client/Minecraft.java", "VBV_SCHEMATIC")
hook("net/minecraft/client/Minecraft.java", "VBV_WORLD_BACKUP")
check("VBVWorldMap.tick();" not in read(JAVA / "net/minecraft/client/Minecraft.java"),
      "VBVWorldMap.tick() must be called from VBVClient.tick(), not from Minecraft")
check("FabricCompatClient.endTick(this);" in read(JAVA / "net/minecraft/client/Minecraft.java") or
      "FabricCompatClient.endTick(this);" in read(JAVA / "net/minecraft/client/gui/Gui.java") or
      any("FabricCompatClient.endTick(this);" in read(p)
          for p in (JAVA / "net/minecraft/client").rglob("*.java")),
      "FabricCompatClient.endTick(this); is missing from the client tick")
check("KeyBindingHelper.onKeyPressed(event.key())" in
      read(JAVA / "net/minecraft/client/KeyboardHandler.java"),
      "KeyBindingHelper.onKeyPressed(event.key()) is missing from KeyboardHandler")
hook("net/minecraft/client/gui/screens/Screen.java", "ScreenEvents.fireBeforeInit")
hook("net/minecraft/client/gui/screens/Screen.java", "ScreenEvents.fireAfterRender")
hook("net/minecraft/client/gui/Hud.java", "HudRenderCallback.fire")
hook("net/minecraft/client/gui/Hud.java", "VBV_STATUS_EFFECT_TIMER")
hook("net/minecraft/client/gui/components/DebugScreenOverlay.java", "VBVExtraFeatures.isBetterF3Enabled()")

# --- ViaVersion per-server protocol translation ---
hook("net/minecraft/client/multiplayer/ServerData.java", "public int vbvProtocol = -3;")
hook("net/minecraft/client/multiplayer/ServerData.java", 'tag.putInt("vbvVia", this.vbvProtocol)')
hook("net/minecraft/network/Connection.java", "setVbvViaProtocol")
hook("net/minecraft/network/Connection.java", "VBVViaPipeline.install")
hook("net/lax1dude/eaglercraft/v1_8/socket/WebSocketPacketBridge.java", "connection.setVbvViaProtocol(via)")
hook("net/minecraft/client/gui/screens/ConnectScreen.java", "VBV ViaVersion")
hook("net/minecraft/client/gui/screens/ConnectScreen.java", "VBVVia.load(viaTarget)")
hook("net/minecraft/client/gui/screens/ConnectScreen.java", "VBVProtocols.canUseVia(server)")
hook("net/minecraft/client/gui/screens/ConnectScreen.java", "VBVProtocols.acceptAutoRetry(server, viaNext)")
hook("net/minecraft/client/gui/screens/ManageServerScreen.java", "VBVViaSelectScreen")
hook("net/minecraft/client/gui/screens/multiplayer/JoinMultiplayerScreen.java", "current.vbvProtocol = this.editingServer.vbvProtocol")
hook("net/minecraft/client/gui/screens/multiplayer/ServerSelectionList.java", "VBVProtocols.isJoinable")
hook("net/minecraft/client/multiplayer/ClientHandshakePacketListenerImpl.java", "getVbvViaProtocol")
hook("net/minecraft/client/multiplayer/ClientHandshakePacketListenerImpl.java", "VBVProtocols.acceptAutoRetry(this.serverData, viaNext)")
hook("net/minecraft/client/multiplayer/ClientCommonPacketListenerImpl.java", "getVbvViaProtocol")
hook("net/minecraft/client/multiplayer/ClientCommonPacketListenerImpl.java", "VBVProtocols.acceptAutoRetry(this.serverData, viaNext)")
hook("net/minecraft/client/multiplayer/ClientPacketListener.java", "VBVProtocols.onJoined")
hook("net/minecraft/client/multiplayer/ClientPacketListener.java", "VBVViaSync.onJoined(")
player_via = read(JAVA / "net/minecraft/world/entity/player/Player.java")
check(player_via.count("VBVViaSync.attackCooldown()") == 2,
      "Player attack strength and sweep attack are not both gated on VBVViaSync.attackCooldown()")
hud_via = read(JAVA / "net/minecraft/client/gui/Hud.java")
check(hud_via.count("VBVViaSync.attackCooldown()") == 2,
      "The Hud attack indicator (crosshair and hotbar) is not gated on VBVViaSync.attackCooldown()")
hook("net/minecraft/client/multiplayer/ClientSuggestionContext.java", "VBVViaSync.remap(key, vbvNative)")
hook("net/minecraft/client/multiplayer/ClientSuggestionContext.java", "Registries.SOUND_EVENT, identifier))")
hook("net/minecraft/commands/suggestions/SuggestSummonableEntities.java", "VBVViaSync.remap(")
hook("net/minecraft/commands/arguments/item/ItemParser.java", "VBVViaSync.remap(")
hook("net/minecraft/commands/arguments/selector/options/EntitySelectorOptions.java", "VBVViaSync.filter(")
check("viaversion-common" in read(ROOT / "game" / "build.gradle.kts"),
      "The ViaVersion dependency is missing from game/build.gradle.kts")
check("repo.viaversion.com" in read(ROOT / "build.gradle.kts"),
      "The ViaVersion maven repository is missing from build.gradle.kts")
compat_src = ROOT / "teavm-compat" / "src" / "main" / "java"
for rel in ("com/viaversion/viaversion/util/PipelineUtil.java",
            "com/viaversion/viaversion/api/type/types/LongArrayType.java",
            "net/lax1dude/eaglercraft/v1_8/teavmcompat/java/security/TSignatureException.java",
            "net/lax1dude/eaglercraft/v1_8/teavmcompat/java/security/interfaces/TXECPublicKey.java",
            "net/lax1dude/eaglercraft/v1_8/teavmcompat/javax/crypto/TShortBufferException.java",
            "net/lax1dude/eaglercraft/v1_8/teavmcompat/java/time/TInstant.java",
            "net/lax1dude/eaglercraft/v1_8/teavmcompat/java/beans/TIntrospector.java",
            "net/lax1dude/eaglercraft/v1_8/teavmcompat/java/util/concurrent/TForkJoinTask.java",
            "net/lax1dude/eaglercraft/v1_8/teavmcompat/inject/ByteArrayOutputStreamInject.java"):
    check((compat_src / rel).is_file(), f"ViaVersion teavm-compat source is missing: {rel}")
compat_plugin = compat_src / "net/lax1dude/eaglercraft/v1_8/teavmcompat/plugin"
check("assets/viaversion/data/" in read(compat_plugin / "EaglerResourceSupplier.java"),
      "ViaVersion's mapping data is not supplied by EaglerResourceSupplier")
check("defaultForkJoinWorkerThreadFactory" in read(compat_src / "net/lax1dude/eaglercraft/v1_8/teavmcompat/java/util/concurrent/TForkJoinPool.java"),
      "TForkJoinPool lacks the ViaVersion mapping-loader members")
check("ByteArrayOutputStreamInject" in read(compat_plugin / "JdkMethodInjector.java"),
      "JdkMethodInjector lacks the ByteArrayOutputStream.writeBytes donor")

# --- V and M hotkeys ---
keys = read(JAVA / "net/minecraft/client/KeyboardHandler.java")
check("VBVKeybinds.mods(event)" in keys and "VBVKeybinds.map(event)" in keys,
      "The V/M hotkeys are not dispatched through the configurable VBV keybinds")
check(re.search(r"&& screen == null\) \{\s*if \(com\.melonman106\.vbvclient\.VBVKeybinds\.mods\(event\)\)", keys),
      "The V/M hotkeys are not limited to the plain game view; M would open the map from menus")
check("VBVWorldMapScreen(screen)" in keys, "The M (World Map) hotkey was not installed in KeyboardHandler")
check("event.key() == 86" not in keys and "event.key() == 77" not in keys,
      "The V/M hotkeys are still hardcoded, so they could not be rebound")

# --- 26.4.1 key codes ---
# 26.4.1 passes SDL HID scancodes in KeyEvent.key(), so every hotkey must convert the saved GLFW
# key code before it is compared with an event key or given to a KeyMapping.
keybinds_src = read(V / "VBVKeybinds.java")
check("sdlScancode(" in keybinds_src and "glfwFromScancode(" in keybinds_src,
      "VBVKeybinds must convert GLFW key codes to 26.4.1 SDL scancodes")
check("event.key() == scancode" in keybinds_src,
      "VBVKeybinds.matches must compare the event SDL scancode")
extra_src = read(V / "VBVExtraFeatures.java")
check("VBVKeybinds.sdlScancode(71)" in extra_src
      and "VBVKeybinds.actionScancode(VBVKeybinds.GAMMA)" in extra_src
      and "VBVKeybinds.actionScancode(VBVKeybinds.ZOOM)" in extra_src,
      "The Gamma, Zoom and Voice key mappings must use 26.4.1 SDL scancodes")
check("VBVKeybinds.sdlScancode(77)" in read(V / "VBVClient.java"),
      "The Mod buttons key mapping must use the 26.4.1 SDL scancode for M")
check("glfwFromScancode(event.key())" in read(V / "VBVKeybindConfigScreen.java"),
      "The keybind capture screen must convert event SDL scancodes to GLFW key codes")


def sdl_scancode_for_browser(browser_id, location):
    """Python copy of KeyboardConstants.sdlScancodeForBrowser (standard/left/right/numpad)."""
    if location == 3:
        if 96 <= browser_id <= 105:
            return 98 if browser_id == 96 else browser_id - 8
        return {106: 85, 107: 87, 109: 86, 110: 99, 111: 84, 13: 88, 187: 103}.get(browser_id, 0)
    if 65 <= browser_id <= 90:
        return browser_id - 61
    if 48 <= browser_id <= 57:
        return 39 if browser_id == 48 else browser_id - 19
    if 112 <= browser_id <= 123:
        return browser_id - 54
    table = {8: 42, 9: 43, 13: 40, 16: 229 if location == 2 else 225,
             17: 228 if location == 2 else 224, 18: 230 if location == 2 else 226,
             19: 72, 20: 57, 27: 41, 32: 44, 33: 75, 34: 78, 35: 77, 36: 74,
             37: 80, 38: 82, 39: 79, 40: 81, 45: 73, 46: 76, 91: 227, 92: 231,
             144: 83, 145: 71, 186: 51, 187: 46, 188: 54, 189: 45, 190: 55,
             191: 56, 192: 53, 219: 47, 220: 49, 221: 48, 222: 52}
    if browser_id in table:
        return table[browser_id]
    if 124 <= browser_id <= 135:
        return browser_id - 20
    return 0


# The GLFW-to-SDL table must match the browser key registrations in Eaglercraft's
# KeyboardConstants, so a saved GLFW key reaches 26.4.1 as the same physical key.
keyboard_src = read(ROOT / "platform" / "src" / "main" / "java" / "net" / "lax1dude" / "eaglercraft"
                    / "v1_8" / "internal" / "KeyboardConstants.java")
glfw_consts = {}
if "private static final int GLFW_KEY_SPACE" in keyboard_src:
    block = keyboard_src[keyboard_src.index("private static final int GLFW_KEY_SPACE"):
                         keyboard_src.index("private static final int DOM_KEY_LOCATION_STANDARD")]
    glfw_consts = {"GLFW_KEY_" + name: int(value)
                   for name, value in re.findall(r"GLFW_KEY_(\w+)\s*=\s*(\d+)", block)}
locations = {"DOM_KEY_LOCATION_STANDARD": 0, "DOM_KEY_LOCATION_LEFT": 1,
             "DOM_KEY_LOCATION_RIGHT": 2, "DOM_KEY_LOCATION_NUMPAD": 3}
expected_pairs = {}
for glfw_name, browser_id, location in re.findall(
        r"register\(KEY_\w+,\s*(GLFW_KEY_\w+),\s*(\d+),\s*(DOM_KEY_LOCATION_\w+)", keyboard_src):
    scancode = sdl_scancode_for_browser(int(browser_id), locations[location])
    if glfw_name in glfw_consts and scancode:
        expected_pairs[glfw_consts[glfw_name]] = scancode
table_match = re.search(r"GLFW_TO_SDL_PAIRS\s*=\s*\{([^}]*)\}", keybinds_src)
table_values = [int(v) for v in re.findall(r"\d+", table_match.group(1))] if table_match else []
actual_pairs = dict(zip(table_values[0::2], table_values[1::2]))
check(len(expected_pairs) == 101 and len(table_values) == 202 and actual_pairs == expected_pairs,
      "VBVKeybinds GLFW-to-SDL scancode table does not match the 26.4.1 KeyboardConstants table")
check("GLFW_TO_SDL[keyCode] == 0" in keybinds_src,
      "VBVKeybinds must reject key codes without a 26.4.1 SDL scancode")
check("VBVKeybinds.actionScancode(VBVKeybinds.VOICE)" in extra_src,
      "The Voice key mapping must use the 26.4.1 SDL scancode")
check("VBVKeybinds.actionScancode(VBVKeybinds.VOICE_MENU)" in extra_src
      and "VBVKeybinds.sdlScancode(VBVKeybinds.DEFAULT_VOICE_MENU)" in extra_src
      and "key.vbv.voice_menu" in extra_src and "new VBVErvVoiceScreen(null)" in extra_src,
      "The Voice chat menu key mapping must open VBVErvVoiceScreen from the plain game view")
check("VOICE_MENU = 8" in keybinds_src and "DEFAULT_VOICE_MENU = 74" in keybinds_src
      and "Voice chat menu" in keybinds_src,
      "VBVKeybinds must define the Voice chat menu action with its J default")
config_src = read(V / "VBVConfigStore.java")
check("keys.voiceMenu" in config_src
      and "write(\"keys.voiceMenu\", VBVKeybinds.code(VBVKeybinds.VOICE_MENU))" in config_src,
      "The Voice chat menu key must be loaded and saved with the other VBV keybinds")
check('"key.vbv.voice_menu"' in read(REPO / "VBV" / "patch" / "resources" / "assets" / "vbvclient"
                                         / "lang" / "en_us.json"),
      "The Voice chat menu key mapping is missing its name in en_us.json")
check("VBVKeybinds.matches(VBVKeybinds.SORT, event)" in read(V / "VBVInventorySorter.java"),
      "The inventory sort hotkey must compare the 26.4.1 SDL scancode")
litematica_src = read(V / "VBVLitematica.java")
check("VBVKeybinds.actionScancode(VBVKeybinds.SCHEMATIC)" in litematica_src
      and "VBVKeybinds.actionScancode(VBVKeybinds.GHOST)" in litematica_src,
      "The Schematics and Ghost hotkeys must use the 26.4.1 SDL scancode")
check("VBVKeybinds.actionScancode(VBVKeybinds.MODS)" in read(V / "VBVModsScreen.java"),
      "The Mods screen key prompt must use the 26.4.1 SDL scancode")
check("extends BetterAdvancementsScreen" in read(V / "VBVAdvancementsScreen.java"),
      "The Advancements screen must wrap the Better Advancements screen")
adv_settings_src = read(V / "VBVAdvancements.java")
check("CriterionGrid.detailLevel" in adv_settings_src and "CriterionGrid.requiresShift" in adv_settings_src
      and "BetterAdvancementsScreen.orderTabsAlphabetically" in adv_settings_src,
      "VBVAdvancements must map its settings to the Better Advancements screen")
# These keybind files are copied unchanged from VBV/src-26.4, so the injected project must
# carry the same copies as the repo; VBVClient.java is excluded because the client version
# is stamped into it.
for rel in ("VBVKeybinds.java", "VBVExtraFeatures.java", "VBVKeybindConfigScreen.java", "VBVInventorySorter.java",
            "VBVLitematica.java", "VBVModsScreen.java", "VBVAdvancementsScreen.java", "VBVModrinthScreen.java",
            "VBVModServersScreen.java", "VBVFriendsScreen.java", "VBVErvVoice.java", "VBVErvVoiceScreen.java",
            "VBVDungeonsTitleScreen.java", "VBVBedrockTitleScreen.java"):
    check(read(V / rel) == read(REPO / "VBV" / "src-26.4" / "main" / "java" / "com" / "melonman106"
                               / "vbvclient" / rel),
          f"{rel} in the project does not match VBV/src-26.4; refresh the injected project")
# ViaVersion sources are copied unchanged from VBV/src-26.4, and the teavm-compat overlay in
# VBV/via-26.4 is what via_hooks_26_4.py installs, so both must match the injected project.
via_repo = REPO / "VBV" / "src-26.4" / "main" / "java" / "com" / "melonman106" / "vbvclient" / "via"
via_sources = sorted(via_repo.glob("*.java")) if via_repo.is_dir() else []
check(bool(via_sources), "VBV/src-26.4 is missing the ViaVersion sources")
for src in via_sources:
    check(read(V / "via" / src.name) == read(src),
          f"via/{src.name} in the project does not match VBV/src-26.4; refresh the injected project")
overlay_root = REPO / "VBV" / "via-26.4" / "teavm-compat"
overlay_files = sorted(overlay_root.rglob("*.java")) if overlay_root.is_dir() else []
check(bool(overlay_files), "VBV/via-26.4/teavm-compat is missing the ViaVersion browser replacements")
for src in overlay_files:
    rel = src.relative_to(overlay_root)
    check(read(ROOT / "teavm-compat" / rel) == read(src),
          f"teavm-compat/{rel} in the project does not match VBV/via-26.4; refresh the injected project")

# --- 26.4.1 native hooks ---
for rel in (
    "net/minecraft/client/gui/Gui.java", "net/minecraft/client/gui/screens/Screen.java",
    "net/minecraft/client/gui/screens/TitleScreen.java", "net/minecraft/client/gui/screens/PauseScreen.java",
    "net/minecraft/client/gui/screens/options/OptionsScreen.java",
    "net/minecraft/client/gui/screens/LoadingOverlay.java",
    "net/minecraft/client/gui/screens/LevelLoadingScreen.java",
    "net/minecraft/client/gui/screens/packs/PackSelectionScreen.java",
    "net/minecraft/client/gui/screens/packs/TransferableSelectionList.java",
    "net/minecraft/client/gui/screens/inventory/AbstractContainerScreen.java",
    "net/minecraft/client/gui/components/inventory/SlotWidget.java",
    "net/minecraft/client/gui/render/GuiRenderer.java",
    "net/minecraft/client/gui/components/FriendsButton.java",
    "net/minecraft/client/renderer/LevelRenderer.java", "net/minecraft/client/renderer/CloudRenderer.java",
    "net/minecraft/client/renderer/pipeline/RenderPipelines.java",
    "net/minecraft/client/renderer/extract/LevelExtractor.java",
    "net/minecraft/client/renderer/entity/EntityRenderDispatcher.java",
    "net/minecraft/client/renderer/entity/layers/PlayerItemInHandLayer.java",
    "net/minecraft/client/renderer/entity/player/AvatarRenderer.java",
    "net/minecraft/client/renderer/special/ShieldSpecialRenderer.java",
    "net/minecraft/client/renderer/item/ItemStackRenderState.java",
    "net/minecraft/client/renderer/item/ItemModelResolver.java",
    "net/minecraft/client/renderer/item/properties/conditional/IsUsingItem.java",
    "net/minecraft/client/renderer/rendertype/RenderType.java",
    "net/minecraft/client/renderer/SubmitNodeCollection.java",
    "net/minecraft/client/renderer/feature/ModelFeatureRenderer.java",
    "net/minecraft/client/renderer/texture/TextureManager.java",
    "net/minecraft/client/renderer/fog/FogRenderer.java",
    "net/minecraft/client/renderer/FirstPersonHandsAndItemsRenderer.java",
    "net/minecraft/client/resources/model/ModelManager.java",
    "net/minecraft/client/model/geom/EntityModelSet.java",
    "net/minecraft/client/player/LocalPlayer.java",
    "net/minecraft/client/multiplayer/MultiPlayerGameMode.java",
    "net/minecraft/client/multiplayer/ClientPacketListener.java",
    "net/minecraft/client/multiplayer/ClientChunkCache.java",
    "net/minecraft/client/ClientClockManager.java",
    "net/minecraft/client/Camera.java",
    "net/minecraft/client/Screenshot.java",
    "net/minecraft/core/registries/BuiltinRegistryBuilder.java",
    "net/minecraft/world/item/CreativeModeTab.java",
    "net/minecraft/world/item/ItemStack.java",
    "net/minecraft/world/item/enchantment/ItemEnchantments.java",
    "net/minecraft/world/entity/LivingEntity.java",
    "net/minecraft/world/level/chunk/ChunkGenerator.java",
    "net/minecraft/server/packs/repository/PackRepository.java",
    "net/lax1dude/eaglercraft/v1_8/sp/server/EaglerWorldgenExecutor.java",
    "net/lax1dude/eaglercraft/v1_8/sp/gui/EaglerIntegratedServerBusyScreen.java",
):
    check((JAVA / rel).is_file(), f"Patched game source is missing: {rel}")

for rel, token in (
    ("net/minecraft/world/entity/LivingEntity.java", "vbvSetActiveItem"),
    ("net/minecraft/world/entity/LivingEntity.java", "VBV_VISUALITY_HURT"),
    ("net/minecraft/client/player/LocalPlayer.java", "VBV_SHIELD_LOCAL_TICK"),
    ("net/minecraft/client/renderer/entity/player/AvatarRenderer.java", "VBV_SHIELD_ARMPOSE"),
    ("net/minecraft/client/renderer/item/properties/conditional/IsUsingItem.java", "VBV_SHIELD_IS_USING_ITEM"),
    ("net/minecraft/client/multiplayer/MultiPlayerGameMode.java", "VBV_SHIELD_ATTACK_TRACK"),
    ("net/minecraft/client/multiplayer/ClientPacketListener.java", "VBV_SHIELD_EXPLOSION"),
    ("net/minecraft/client/renderer/special/ShieldSpecialRenderer.java", "VBV_SHIELD_STATUS_SUBMITTER"),
    ("net/minecraft/client/renderer/item/ItemStackRenderState.java", "VBV_SHIELD_STATUS_REDIRECT"),
    ("net/minecraft/client/renderer/item/ItemStackRenderState.java", "VBV_CIT"),
    ("net/minecraft/client/gui/render/GuiRenderer.java", "VBV_SHIELD_STATUS_ANIMATE"),
    ("net/minecraft/client/renderer/entity/layers/PlayerItemInHandLayer.java", "VBV_SHIELD_STATUS_FOCUS"),
    ("net/minecraft/server/packs/repository/PackRepository.java", "VBV_PACK_PRIORITY"),
    ("net/minecraft/client/renderer/item/ItemModelResolver.java", "VBV_CIT"),
    ("net/minecraft/client/resources/model/ModelManager.java", "VBV_CIT"),
    ("net/minecraft/client/renderer/rendertype/RenderType.java", "VBV_EMISSIVE"),
    ("net/minecraft/client/renderer/SubmitNodeCollection.java", "VBV_EMISSIVE"),
    ("net/minecraft/client/renderer/entity/EntityRenderDispatcher.java", "VBV_EMISSIVE"),
    ("net/minecraft/client/renderer/entity/EntityRenderDispatcher.java", "VBV_CEM"),
    ("net/minecraft/client/model/geom/EntityModelSet.java", "VBV_CEM"),
    ("net/minecraft/client/renderer/texture/TextureManager.java", "VBV_CEM"),
    ("net/minecraft/client/renderer/feature/ModelFeatureRenderer.java", "VBV_CEM"),
    ("net/minecraft/world/item/enchantment/ItemEnchantments.java", "VBV_ENCHDESC_ITEM"),
    ("net/minecraft/world/item/enchantment/ItemEnchantments.java", "VBV_ENCHDESC_SECOND"),
    ("net/minecraft/world/item/ItemStack.java", "VBV_ENCHDESC_HINT"),
    ("net/minecraft/client/gui/screens/PauseScreen.java", "VBV_FRIENDS_BUTTON"),
    ("net/minecraft/client/gui/screens/PauseScreen.java", "VBVFriendsScreen"),
    ("net/minecraft/network/protocol/common/ServerboundCustomPayloadPacket.java", "VBV_ERV_NET_HOOK: payload"),
    ("net/minecraft/network/protocol/common/ServerboundCustomPayloadPacket.java", "VBV_ERV_NET_HOOK: register-payload"),
    ("net/minecraft/network/protocol/common/ClientboundCustomPayloadPacket.java", "VBV_ERV_NET_HOOK: clientbound-codec"),
    ("net/minecraft/client/multiplayer/ClientCommonPacketListenerImpl.java", "VBV_ERV_NET_HOOK: handler"),
    ("net/minecraft/client/multiplayer/ClientCommonPacketListenerImpl.java", "VBVErvVoice.receive(erv.data())"),
    ("net/minecraft/client/multiplayer/ClientPacketListener.java", "VBV_ERV_NET_HOOK: play-login"),
    ("net/minecraft/client/multiplayer/ClientPacketListener.java", "VBVErvVoice.onJoin(this.connection)"),
    ("net/minecraft/client/gui/screens/TitleScreen.java", "VBV_MODS_BUTTON"),
    ("net/minecraft/client/gui/screens/TitleScreen.java", "VBV_DUNGEONS_SUPPRESS_VANILLA_BRANDING"),
    ("net/minecraft/client/gui/screens/options/OptionsScreen.java", "VBV_LOD_OPTIONS_BUTTON"),
    ("net/minecraft/client/renderer/pipeline/RenderPipelines.java", "VBV_LOD_PIPELINE"),
    ("net/minecraft/client/renderer/pipeline/RenderPipelines.java", "VBV_SKY_ADD"),
    ("net/minecraft/client/renderer/LevelRenderer.java", "VBV_LOD_RENDER"),
    ("net/minecraft/client/renderer/LevelRenderer.java", "VBV_SCHEMATIC"),
    ("net/minecraft/client/renderer/LevelRenderer.java", "VBV_PERF"),
    ("net/minecraft/client/renderer/LevelRenderer.java", "VBVShaderPack.renderTerrain26_4"),
    ("net/minecraft/client/Camera.java", "VBV_LOD_FAR_PLANE"),
    ("net/minecraft/client/renderer/fog/FogRenderer.java", "VBV_LOD_FOG"),
    ("net/minecraft/client/multiplayer/ClientChunkCache.java", "VBV_LOD_CAPTURE"),
    ("net/minecraft/world/level/chunk/ChunkGenerator.java", "VBV_MOD_WORLDGEN"),
    ("net/lax1dude/eaglercraft/v1_8/sp/server/EaglerWorldgenExecutor.java", "VBV_WORLDGEN_BURST"),
    ("net/minecraft/client/gui/screens/packs/PackSelectionScreen.java", "VBV_MODRINTH_BUTTON"),
    ("net/minecraft/client/gui/screens/packs/PackSelectionScreen.java", "VBV_MODRINTH_PACK_INSTALL"),
    ("net/minecraft/client/gui/screens/packs/PackSelectionScreen.java", "VBV_RPO_HOOK: watcher"),
    ("net/minecraft/client/gui/screens/packs/PackSelectionScreen.java", "VBVUi.IconButton"),
    ("net/minecraft/client/gui/screens/packs/TransferableSelectionList.java", "VBV_RPO_HOOK: draw"),
    ("net/minecraft/client/gui/screens/packs/TransferableSelectionList.java", "VBV_RPO_HOOK: click"),
    ("net/minecraft/client/gui/screens/inventory/AbstractContainerScreen.java", "VBV_CONTAINER_HOOKS_26_4"),
    ("net/minecraft/client/gui/screens/inventory/AbstractContainerScreen.java", "VBVMouseTweaks.onMouseScrolled"),
    ("net/minecraft/client/gui/screens/inventory/AbstractContainerScreen.java", "VBVMouseTweaks.onMouseDragged"),
    ("net/minecraft/client/gui/screens/inventory/AbstractContainerScreen.java", "VBVInventorySorter.handleKey"),
    ("net/minecraft/client/gui/screens/inventory/AbstractContainerScreen.java", "VBVShulkerViewer.render"),
    ("net/minecraft/client/gui/components/inventory/SlotWidget.java", "VBVShulkerViewer.shouldPreview"),
    ("net/minecraft/client/Screenshot.java", "VBV_SCREENSHOT_STORAGE"),
    ("net/minecraft/client/gui/Gui.java", "VBV_DUNGEONS_GUI_TITLE_HOOK"),
    ("net/minecraft/client/gui/Gui.java", "VBV_SKIP_PROFILE"),
    ("net/minecraft/client/gui/Gui.java", "VBVAdvancements.open"),
    ("net/minecraft/client/gui/screens/LoadingOverlay.java", "VBV_BOOT_SCREEN"),
    ("net/lax1dude/eaglercraft/v1_8/sp/gui/EaglerIntegratedServerBusyScreen.java", "VBV_LOADING_THEME"),
    ("net/minecraft/client/gui/screens/LevelLoadingScreen.java", "VBV_LOADING_THEME"),
    ("net/minecraft/client/gui/screens/Screen.java", "VBV_PANORAMA_OVERLAY_REPLACE"),
    ("net/minecraft/client/gui/screens/Screen.java", "VBV_SCREEN_RESIZE_GUARD"),
    ("net/minecraft/client/renderer/FirstPersonHandsAndItemsRenderer.java", "VBV_FIRST_PERSON_ITEM_OFFSET"),
    ("net/minecraft/client/renderer/FirstPersonHandsAndItemsRenderer.java", "VBV_FIRST_PERSON_HELD_ARM"),
    ("net/minecraft/core/registries/BuiltinRegistryBuilder.java", "ModBootstrap.registerAll"),
    ("net/minecraft/world/item/CreativeModeTab.java", "ModItemGroups.append"),
    ("net/minecraft/client/ClientClockManager.java", "VBV_TIME_WEATHER"),
):
    hook(rel, token)
check(read(JAVA / "net/minecraft/client/renderer/extract/LevelExtractor.java").count("VBV_ENTITY_CULLING") == 3,
      "Expected 3 VBV_ENTITY_CULLING hooks in LevelExtractor.java")
check(read(JAVA / "net/minecraft/client/gui/Hud.java").count("VBV_STATUS_EFFECT_TIMER") >= 1,
      "VBV_STATUS_EFFECT_TIMER hook is missing from Hud.java")
check("VBV_SCHEMATIC" in read(JAVA / "net/minecraft/client/Minecraft.java"),
      "VBV_SCHEMATIC hook is missing from Minecraft.java")
check("VBV_WORLD_BACKUP" in read(V / "VBVStorageScreen.java"),
      "VBV_WORLD_BACKUP hook is missing from VBVStorageScreen.java")
check("VBVExtraFeatures.handleKey" in read(JAVA / "net/minecraft/client/KeyboardHandler.java"),
      "VBVExtraFeatures.handleKey is missing from KeyboardHandler.java")
pause_java = read(JAVA / "net/minecraft/client/gui/screens/PauseScreen.java")
check("CommonButtons.friends(" in pause_java and "VBV_FRIENDS_BUTTON" in pause_java
      and "FriendsOverlayScreen(this.minecraft" not in pause_java and "VBV_SOCIAL" not in pause_java
      and "VBV_ERV_VOICE" not in pause_java and "VBVErvVoiceScreen" not in pause_java,
      "The pause menu Friends icon must stay enabled and open VBVFriendsScreen, with no separate Social or Voice button")
friends_java = read(V / "VBVFriendsScreen.java")
voice_screen_java = read(V / "VBVErvVoiceScreen.java")
launcher_java = read(V / "VBVLauncherScreen.java")
worldmap_java = read(V / "VBVWorldMapScreen.java")
check("if (event.isLeftMouse()) {" in friends_java and "event.button() ==" not in friends_java
      and "if (event.isLeftMouse()) {" in voice_screen_java and "event.button() ==" not in voice_screen_java
      and "if (event.isLeftMouse()) {" in launcher_java and "event.button() ==" not in launcher_java
      and "if (event.isLeftMouse() && VBVWorldMapOptions.caveMode" in worldmap_java
      and "if (event.isRightMouse()) {" in worldmap_java and "event.button() ==" not in worldmap_java,
      "Hand-drawn click areas must use isLeftMouse()/isRightMouse() on the 26.4.1 mouse button numbering")
check("VBV_MOD_WORLDGEN" in read(JAVA / "net/minecraft/world/level/chunk/ChunkGenerator.java"),
      "VBV_MOD_WORLDGEN hook is missing from ChunkGenerator.java")
check("VBVPotionHud.render" in read(V / "VBVClient.java") and
      "VBVNotifications.onMainMenuShown" in read(V / "VBVDungeonsTitleScreen.java"),
      "VBV HUD/main-menu hooks are missing")

# --- platform patches ---
platform = ROOT / "platform-teavm" / "src" / "main" / "java"
sleep_src = read(platform / "net/lax1dude/eaglercraft/v1_8/internal/PlatformRuntime.java")
check("Window.setTimeout(() -> callback.complete(null), millis);" in sleep_src,
      "PlatformRuntime sleep restore patch is missing")
check("VBVSleepTimer" not in sleep_src and "vbvPendingSleepCallbacks" not in sleep_src,
      "Old PlatformRuntime sleep hack is still present")
check("VBV_SERVER_WORKER_OPT_IN_ONLY" in read(platform / "net/lax1dude/eaglercraft/v1_8/sp/internal/ClientPlatformSingleplayer.java"),
      "VBV_SERVER_WORKER_OPT_IN_ONLY guard is missing")
check("VBV_NO_SERVER_WORKER_GUARD" in read(JAVA / "net/lax1dude/eaglercraft/v1_8/sp/SingleplayerServerController26.java"),
      "VBV_NO_SERVER_WORKER_GUARD is missing")
wbs = read(platform / "net/lax1dude/eaglercraft/v1_8/internal/teavm/WasmWorkerBootstrap.java")
for token in ("VBV_LAZY_SERVER_WASM", "window.__vbvStartServerModule", "window.__vbvServerModulePromise"):
    check(token in wbs, f"{token} is missing from WasmWorkerBootstrap.java")
check("VBV_EPK_YIELD" in read(platform / "net/lax1dude/eaglercraft/v1_8/internal/teavm/EPKDownloadHelper.java"),
      "VBV_EPK_YIELD is missing from EPKDownloadHelper.java")

# --- web shells ---
# The player gets the Wasm-GC shell: the packager reads target_teavm_wasm_gc/src/web/index.html.
wasm_shell = "target_teavm_wasm_gc/src/web/index.html"
html = read(ROOT / wasm_shell)
for token in ('VBV_BOOT_SPLASH', 'VBV_PREGAME_LAUNCHER', 'id="launch_countdown_screen"',
              'await window.__vbvPregameWait;', 'id="vbv-build"', 'window.__vbvBeginLoad'):
    check(token in html, f"{wasm_shell} does not contain {token!r}")
js_shell = "target_teavm/src/web/index.html"
html = read(ROOT / js_shell)
for token in ('VBV_BOOT_SPLASH', 'VBV_PREGAME_LAUNCHER', 'id="launch_countdown_screen"',
              'id="vbv-build"', 'window.__vbvBeginLoad'):
    check(token in html, f"{js_shell} does not contain {token!r}")
# The inline Wasm payload must stay available until the main module has loaded, so the
# shell fallback (TeaVM.wasmGC.load) still has it when instantiation fails. Release only
# on the successful load path, right before window.__loaded = true.
packager_src = read(ROOT / "wasm-toolchain" / "build-single-html.js")
check(re.search(r"window\.__eaglerWasmModule = module;\\n(?:\\t)+window\.__eagReleaseInlineWasm\(\);", packager_src) is None,
      "wasm-toolchain/build-single-html.js releases the inline WASM payload before instantiation")
check(packager_src.count("__eagReleaseInlineWasm();") == 1,
      "wasm-toolchain/build-single-html.js must keep exactly one guarded inline WASM release call")
wasm_shell_src = read(ROOT / wasm_shell)
release_at = wasm_shell_src.find("window.__eagReleaseInlineWasm();")
loaded_at = wasm_shell_src.find("window.__loaded = true;")
check(wasm_shell_src.count("window.__eagReleaseInlineWasm();") == 1
      and wasm_shell_src.count("window.__loaded = true;") == 1 and 0 <= release_at < loaded_at,
      f"{wasm_shell} must release the inline WASM payload once, before window.__loaded = true")

# --- fonts, atlases, language ---
font_path = RES / "assets/minecraft/font/default.json"
try:
    providers = json.loads(font_path.read_text(encoding="utf-8"))["providers"]
except (OSError, ValueError, KeyError) as exc:
    providers = []
    errors.append(f"Native font definition {font_path} is missing or unreadable: {exc}")
check(len(providers) >= 1, "Native font definition has no providers")
pack_root = RES / "vbvclient_packs"
have_enchant = bool(list((REPO / "ModsPack").glob("enchant-icons*.zip")))
enchant_glyph = chr(0xEFE1)
found_glyph = False
font_files = sorted(pack_root.glob("*/assets/minecraft/font/*.json"))
for path in font_files:
    try:
        pack_providers = json.loads(path.read_text(encoding="utf-8-sig"))["providers"]
    except (OSError, ValueError, KeyError) as exc:
        errors.append(f"Bundled pack font definition {path} is unreadable: {exc}")
        continue
    if not isinstance(pack_providers, list) or not pack_providers:
        errors.append(f"Bundled pack font definition {path} has no providers")
        continue
    glyphs = {c for p in pack_providers if p.get("type") == "bitmap" for row in p.get("chars", []) for c in row}
    if enchant_glyph in glyphs:
        found_glyph = True
if have_enchant and not found_glyph:
    errors.append("Enchant Icons glyph U+EFE1 is not in any bundled pack font definition")

atlas_dir = RES / "assets/minecraft/atlases"
for name in ("items.json", "blocks.json"):
    path = atlas_dir / name
    try:
        sources = json.loads(path.read_text(encoding="utf-8"))["sources"]
    except (OSError, ValueError, KeyError) as exc:
        errors.append(f"Native atlas {path} is missing or unreadable: {exc}")
        continue
    directories = [s for s in sources if s.get("type", "").endswith("directory")]
    check(len(directories) > 0, f"Atlas {name} lost its directory sources; every texture in it would be missing")
    if name == "items.json":
        check(any(s.get("type", "").endswith("directory") and s.get("prefix") == "item/" for s in sources),
              "items.json no longer has the `item/` directory source; all item textures would be missing")
pack_atlases = sorted(pack_root.glob("*/assets/minecraft/atlases/*.json"))
for path in pack_atlases:
    try:
        pack_sources = json.loads(path.read_text(encoding="utf-8-sig"))["sources"]
    except (OSError, ValueError, KeyError) as exc:
        errors.append(f"Bundled pack atlas {path} is unreadable: {exc}")
        continue
    check(isinstance(pack_sources, list) and len(pack_sources) > 0,
          f"Bundled pack atlas {path} has no sources")

lang_path = RES / "assets/vbvclient/lang/en_us.json"
try:
    lang = json.loads(lang_path.read_text(encoding="utf-8"))
except (OSError, ValueError) as exc:
    lang = {}
    errors.append(f"VBV language file {lang_path} is missing or unreadable: {exc}")
for key in ("enchantment.minecraft.sharpness.desc", "enchantment.minecraft.mending.desc",
            "enchantment.minecraft.lunge.desc", "enchdesc.activate.message"):
    check(key in lang, f"Missing language key: {key}")
descriptions = [k for k in lang if k.startswith("enchantment.minecraft.") and k.endswith(".desc")]
check(len(descriptions) >= 40, f"Expected at least 40 enchantment descriptions, found {len(descriptions)}")

# --- icons and AppleSkin atlas ---
icon_root = RES / "assets/vbvclient/textures/mods"
for icon in ("viabackportvisuals-client", "ukus-armor-hud", "simple-hud-enhanced", "mouse-tweaks",
             "appleskin", "gamma-utils", "zoomify", "betterf3", "vbv-minimap", "jade", "betteradvancements",
             "enchdesc", "shulkerboxtooltip", "litematica", "shieldfixes", "shieldstatus",
             "statuseffecttimer", "modrinth", "vbv-potion-hud", "vbv-inventory-sorter",
             "vbv-screenshot-manager", "optifine", "polytone", "mod-configuration", "mod-configuration-hover"):
    check((icon_root / f"{icon}.png").is_file(), f"Required VBV mod icon was not installed: {icon}.png")
for source_name, installed_name in (("mod_configuration.png", "mod-configuration.png"),
                                    ("mod_configuration_hover.png", "mod-configuration-hover.png")):
    src = REPO / "VBV" / "PackIcons" / source_name
    dst = icon_root / installed_name
    check(dst.is_file() and src.is_file() and dst.read_bytes() == src.read_bytes(),
          f"Config icon {installed_name} was not installed byte for byte")
apple_icons = RES / "assets/appleskin/textures/icons.png"
apple_data = apple_icons.read_bytes() if apple_icons.is_file() else b""
check(apple_data[:8] == b"\x89PNG\r\n\x1a\n" and struct.unpack(">II", apple_data[16:24]) == (256, 256),
      "Base AppleSkin saturation atlas is missing or not a valid 256x256 PNG")
for name in ("panorama_0.png", "panorama_5.png"):
    check((RES / "assets/minecraft/textures/gui/title/background" / name).is_file(),
          f"Title panorama face {name} is missing")
ba_res = RES / "assets/betteradvancements"
for rel in ("textures/gui/window.png", "textures/gui/tabs.png", "textures/gui/widgets.png",
            "lang/en_us.json"):
    check((ba_res / rel).is_file(), f"Better Advancements resource was not installed: {rel}")

errors = [e for e in errors if e]
if errors:
    for message in errors:
        print(f"::error::{message}")
    raise SystemExit(f"{len(errors)} VBV 26.4.1 injection check(s) failed")
print(f"OK: VBV client, hooks, {registered} resource packs, fonts, atlases and launcher are present in {ROOT}")

#!/usr/bin/env python3
"""Post-process the pinned VBV patch with fixes that must not be overwritten by it."""
from pathlib import Path
import json, re, shutil, sys
ROOT=Path(sys.argv[1]).resolve(); CLIENT=Path(__file__).resolve().parent.parent; SRC=CLIENT/("src-26.4" if (ROOT/"game/src/main/java/com/mojang/renderpearl").is_dir() else "src")/"main/java/com/melonman106/vbvclient"; GAME=ROOT/"game/src/main/java"; RES=ROOT/"game/src/main/resources"
def java_files_named(name):return list(GAME.rglob(name))
def matching_brace(text,brace):
 depth=0;i=brace;state="code";escaped=False
 while i<len(text):
  c=text[i];n=text[i+1] if i+1<len(text) else ""
  if state=="code":
   if c=='"':state="string"
   elif c=="'":state="char"
   elif c=="/" and n=="/":state="line";i+=1
   elif c=="/" and n=="*":state="block";i+=1
   elif c=="{":depth+=1
   elif c=="}":
    depth-=1
    if depth==0:return i
  elif state in ("string","char"):
   q='"' if state=="string" else "'"
   if escaped:escaped=False
   elif c=="\\":escaped=True
   elif c==q:state="code"
  elif state=="line" and c=="\n":state="code"
  elif state=="block" and c=="*" and n=="/":state="code";i+=1
  i+=1
 return -1

dest=GAME/"com/melonman106/vbvclient";dest.mkdir(parents=True,exist_ok=True)
for source in SRC.rglob("*.java"):
 # The upstream injector generates this class from ModsPack/*.zip.
 # Do not overwrite that generated registry with the intentionally empty
 # repository template in VBV/src/main/java.
 if source.name == "VBVGeneratedPackMods.java":
  continue
 target=dest/source.relative_to(SRC);target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(source,target)
icon_root=CLIENT/"PackIcons";icon_dst=RES/"assets/vbvclient/textures/mods";icon_dst.mkdir(parents=True,exist_ok=True)
# The two native ports ship with uploaded icons; those files are part of the build, not an optional
# extra. Fail the patch stage if one disappears instead of shipping a blank button.
for required_icon in ("BetterAdvancements.png", "EnchantmentDescriptions.png", "ShieldFixes.png", "ShieldStatus.png", "StatusEffectTimer.png"):
    if not (icon_root / required_icon).is_file():
        raise RuntimeError(f"Required mod icon is missing: {icon_root / required_icon}")
try:
 from PIL import Image
except ImportError:
 raise SystemExit("::error::Pillow is required to convert the JPEG ShulkerBoxTooltip icon")
PNG_SIGNATURE=b"\x89PNG\r\n\x1a\n"
def install_icon(src,dst,crop=False):
 # Some uploaded icons are JPEG data saved with a .png name, and larger images
 # are cropped because the mod list always samples a 64x64 region. Decode every
 # icon and write a real 64x64 RGBA PNG so the buttons show the whole image.
 with Image.open(src) as image:
  icon=image.convert("RGBA")
 if crop:
  # Uploaded sprites can sit in a corner of a big transparent canvas; cut the empty
  # margin first so the artwork fills the icon instead of shrinking into one corner.
  # Use the alpha channel: transparent pixels can still hold white RGB values, and
  # getbbox() over all bands would then keep the whole empty canvas.
  box=icon.getchannel("A").getbbox()
  if box is not None:icon=icon.crop(box)
 if icon.size!=(64,64):
  icon.thumbnail((64,64),Image.Resampling.LANCZOS)
  canvas=Image.new("RGBA",(64,64),(0,0,0,0))
  canvas.alpha_composite(icon,((64-icon.width)//2,(64-icon.height)//2))
  icon=canvas
 icon.save(dst,"PNG")
for a,b in (("ShulkerBoxTooltips.jpeg","shulkerboxtooltip.png"),("Viabackportvisuals-client.png","viabackportvisuals-client.png"),("PotionHud.png","vbv-potion-hud.png"),("InventorySorter.png","vbv-inventory-sorter.png"),("ScreenshotManager.png","vbv-screenshot-manager.png"),("crosshair.png","crosshair.png"),("chat.png","chatheads.png"),("skin.png","3d-skin-layers.png"),("optifine.jpeg","optifine.png"),("punchy.jpeg","punchy.png"),("polytone.png","polytone.png"),("AppleSkin.png","appleskin.png"),("AmourHud.png","ukus-armor-hud.png"),("BetterF3.png","betterf3.png"),("gamma.png","gamma-utils.png"),("Jade.png","jade.png"),("Minimap.png","vbv-minimap.png"),("MouseTweaks.jpg","mouse-tweaks.png"),("Zoomify.png","zoomify.png"),("BetterAdvancements.png","betteradvancements.png"),("EnchantmentDescriptions.png","enchdesc.png"),("Limatica.png","litematica.png"),("ShieldFixes.png","shieldfixes.png"),("ShieldStatus.png","shieldstatus.png"),("StatusEffectTimer.png","statuseffecttimer.png")):
 src=icon_root/a
 if not src.is_file():continue
 install_icon(src,icon_dst/b)
 with open(icon_dst/b,"rb") as check:
  if check.read(8)!=PNG_SIGNATURE:raise RuntimeError(f"Mod icon {b} is not a valid PNG")
# The Config button's knob icons are copied byte for byte: the button samples them at their own
# pixel size, so cropping or rescaling the uploaded pixel art here would only blur it.
for icon_name,installed_name in (("mod_configuration.png","mod-configuration.png"),("mod_configuration_hover.png","mod-configuration-hover.png")):
 src=icon_root/icon_name
 if not src.is_file():continue
 shutil.copy2(src,icon_dst/installed_name)
 with open(icon_dst/installed_name,"rb") as check:
  if check.read(8)!=PNG_SIGNATURE:raise RuntimeError(f"Mod icon {installed_name} is not a valid PNG")
print("[VBV icons] Mod icons are normalized to real 64x64 PNG files, including JPEG uploads; the Config knob icons are copied unedited.")
mc_candidates=java_files_named("Minecraft.java")
if not mc_candidates:raise RuntimeError("Minecraft.java not found")
minecraft=next((p for p in mc_candidates if p.as_posix().endswith("/net/minecraft/client/Minecraft.java")),mc_candidates[0]);mc=minecraft.read_text(encoding="utf-8")
start="com.melonman106.vbvclient.fabriccompat.FabricCompatClient.startTick(this);";end="com.melonman106.vbvclient.fabriccompat.FabricCompatClient.endTick(this);";legacy="com.melonman106.vbvclient.fabriccompat.FabricCompatClient.tick(this);"
if legacy in mc:mc=mc.replace(legacy,end,1)
if start not in mc:
 m=re.search(r"(?:public|protected|private)\s+void\s+tick\s*\(\s*\)\s*\{",mc)
 if not m:raise RuntimeError("Minecraft.tick() not found")
 b=mc.find("{",m.start());mc=mc[:b+1]+"\n        "+start+mc[b+1:]
if end not in mc:raise RuntimeError("Fabric END tick hook not found")
minecraft.write_text(mc,encoding="utf-8")

# Raise the client render-distance option ceiling to 128 chunks.
def patch_render_distance_limit():
 candidates=java_files_named("Options.java")
 if not candidates:return
 path=next((p for p in candidates if p.as_posix().endswith("/net/minecraft/client/Options.java")),candidates[0])
 text=path.read_text(encoding="utf-8");marker="VBV_RENDER_DISTANCE_128"
 if marker in text:return
 # U2 names the field renderDistance (not viewDistance) and uses a
 # largeDistances ? 32 : 16 cap. Replace only that OptionInstance range.
 pattern=r'(this\.renderDistance\s*=\s*new\s+OptionInstance<>\s*\(.*?new\s+OptionInstance\.IntRange\(2,\s*)largeDistances\s*\?\s*32\s*:\s*16(\s*,\s*false\s*\),)'
 updated,n=re.subn(pattern,r'\g<1>128\g<2>',text,count=1,flags=re.S)
 if n!=1:
  print("[VBV] U2 renderDistance range did not match; leaving cap unchanged.")
  return
 path.write_text("// "+marker+"\n"+updated,encoding="utf-8")
 print("[VBV] Raised U2 render-distance option ceiling to 128 chunks in",path)
patch_render_distance_limit()

# Keep the native F3 debug information as text only, without per-line black boxes.
def remove_vanilla_f3_backgrounds():
 candidates = java_files_named("DebugScreenOverlay.java")
 if not candidates:return
 path = next((p for p in candidates if p.as_posix().endswith("/net/minecraft/client/gui/components/DebugScreenOverlay.java")), candidates[0])
 source = path.read_text(encoding="utf-8")
 marker = "VBV_F3_TEXT_ONLY"
 if marker in source:return
 old = "graphics.fill(left - 1, top - 1, left + width + 1, top + height - 1, -1873784752);"
 if old not in source:
  print("[VBV] Vanilla F3 background draw call not found; custom BetterF3 remains text-only.")
  return
 source = source.replace(old, "// " + marker + ": text-only debug output.", 1)
 path.write_text(source, encoding="utf-8")
 print("[VBV] Removed the vanilla F3 per-line background.")

remove_vanilla_f3_backgrounds()

hud_candidates=list(GAME.rglob("Hud.java"))
if hud_candidates:
 hud=hud_candidates[0];t=hud.read_text(encoding="utf-8")
 # Migrate the native HUD features from individual extractItemHotbar injections
 # to the shared Fabric-shaped HudRenderCallback. This also removes stale calls
 # if the post-patch script is run more than once against the same workspace.
 hud_callbacks = [
  ("VBVSimpleHud", "render"),
  ("VBVArmorHud", "render"),
  ("VBVExtraFeatures", "renderGammaStatus"),
  ("VBVAppleSkin", "render"),
  ("VBVMiniMap", "render"),
  ("VBVJadeHud", "render"),
  ("VBVCrosshair", "render"),
 ]
 for owner, method_name in hud_callbacks:
  pattern = r"(?m)^\s*com\.melonman106\.vbvclient\." + owner + r"\." + method_name + r"\(\s*\w+\s*\);\s*\n?"
  t, removed = re.subn(pattern, "", t)
  if removed:
   print("[VBV] Migrated", owner, "to HudRenderCallback (removed", removed, "legacy hook(s)).")
 marker="VBV_LOW_HEALTH_PULSE_HOOK"
 if marker not in t:
  methods=list(re.finditer(r"(?:public|protected|private)\s+void\s+extractRenderState\s*\([^)]*GuiGraphicsExtractor\s+(\w+)[^)]*\)\s*\{",t))
  if methods:
   m=methods[0];b=t.find("{",m.start());e=matching_brace(t,b)
   if e<0:raise RuntimeError("Could not locate Hud.extractRenderState end")
   g=m.group(1);t=t[:e]+f"\n        // {marker}\n        com.melonman106.vbvclient.VBVLowHealthPulse.render({g});\n    "+t[e:]
 if "VBV_CUSTOM_CROSSHAIR_SUPPRESS" not in t:
  # Wrap only the actual draw call, never the static field declaration.
  t,n=re.subn(r"(?m)^(\s*)(graphics\.blitSprite\([^;\n]*CROSSHAIR_SPRITE[^;\n]*;)",r"\1if (!com.melonman106.vbvclient.VBVCrosshairConfig.enabled) { /* VBV_CUSTOM_CROSSHAIR_SUPPRESS */\n\1    \2\n\1}",t,count=1)
  if n!=1: print("[VBV] Vanilla crosshair draw call not found; leaving it unchanged.")
 # Custom crosshair drawing now runs in the shared HUD callback; retain only
 # the vanilla crosshair suppression guard above.
 t = re.sub(r"(?m)^\s*// VBV_CUSTOM_CROSSHAIR_RENDER\s*\n?", "", t)
 # The native Potion HUD replaces the vanilla effect icon row while it is enabled.
 marker="VBV_POTION_HUD_SUPPRESS"
 old_suppress="if (com.melonman106.vbvclient.VBVPotionHud.enabled) {"
 new_suppress="if (com.melonman106.vbvclient.VBVPotionHud.enabled && !com.melonman106.vbvclient.VBVStatusEffectTimer.enabled) {"
 if marker in t and old_suppress in t:
  t=t.replace(old_suppress,new_suppress,1)
 if marker not in t:
  t,n=re.subn(
   r"(?m)^([ \t]*)private void extractEffects\(final GuiGraphicsExtractor \w+(?:, final DeltaTracker \w+)?\) \{\n",
   lambda m: (
    m.group(0)
    + m.group(1) + "   // " + marker + ": the Potion HUD draws the active effects instead, unless Status Effect Timer takes over.\n"
    + m.group(1) + "   " + new_suppress + "\n"
    + m.group(1) + "      return;\n"
    + m.group(1) + "   }\n"
   ),
   t,count=1
  )
  if n!=1: raise RuntimeError("Could not find Hud.extractEffects for the Potion HUD suppression hook")
 # Fabric-shaped HUD render callback: run after native HUD state collection.
 hud_marker="VBV_FABRIC_HUD_RENDER_CALLBACK"
 if hud_marker not in t:
  method=re.search(r"public\s+void\s+extractRenderState\s*\(\s*final\s+GuiGraphicsExtractor\s+(\w+)\s*,\s*final\s+DeltaTracker\s+(\w+)\s*\)\s*\{",t)
  if method:
   b=t.find("{",method.start());e=matching_brace(t,b)
   if e<0: raise RuntimeError("Could not locate Hud.extractRenderState end for Fabric HUD callback")
   graphics_name,delta_name=method.group(1),method.group(2)
   t=t[:e]+f"\n        // {hud_marker}\n        net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback.fire(this.minecraft, {graphics_name}, {delta_name});\n    "+t[e:]
  else:
   # 26.4.1: Hud.extractRenderState only takes the graphics; the tick DeltaTracker lives on Minecraft.
   method=re.search(r"public\s+void\s+extractRenderState\s*\(\s*final\s+GuiGraphicsExtractor\s+(\w+)\s*\)\s*\{",t)
   if method:
    b=t.find("{",method.start());e=matching_brace(t,b)
    if e<0: raise RuntimeError("Could not locate Hud.extractRenderState end for Fabric HUD callback")
    graphics_name=method.group(1)
    t=t[:e]+f"\n        // {hud_marker}\n        net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback.fire(this.minecraft, {graphics_name}, this.minecraft.getDeltaTracker());\n    "+t[e:]
 hud.write_text(t,encoding="utf-8")

# Connect Fabric-style screen events to the real 26.2 Screen lifecycle.
screen_candidates=java_files_named("Screen.java")
if screen_candidates:
 screen=next((p for p in screen_candidates if p.as_posix().endswith("/net/minecraft/client/gui/screens/Screen.java")),screen_candidates[0])
 st=screen.read_text(encoding="utf-8")
 def inject_screen_event(pattern, marker, before="", after=""):
  # A tree patched by an older build has the call without its marker comment, so test
  # the bare text before tagging: tagging first made this check miss and append a
  # second fireAfterTick/fireRemove on the next run.
  if marker in st:return st
  for snippet in (before,after):
   if snippet.strip() and snippet.strip() in st:
    print("[VBV] Screen hook already present without a marker:",marker)
    return st
  if before and marker not in before:before="\n      // "+marker+before
  if after and marker not in after:after="\n      // "+marker+after
  m=re.search(pattern,st)
  if not m:
   # A silently missing screen hook drops the Fabric screen lifecycle for good; fail the
   # patch stage the same way the startup anchors do.
   raise RuntimeError("Screen hook target not found: "+marker)
  brace=st.find("{",m.start());end=matching_brace(st,brace)
  if end<0:raise RuntimeError("Could not locate Screen method end: "+marker)
  return st[:brace+1]+before+st[brace+1:end]+after+st[end:]
 st=inject_screen_event(r"public\s+final\s+void\s+init\s*\(\s*final\s+int\s+(\w+)\s*,\s*final\s+int\s+(\w+)\s*\)\s*\{",
  "VBV_FABRIC_SCREEN_INIT",
  before="\n      // VBV_FABRIC_SCREEN_INIT\n      net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.fireBeforeInit(this, width, height);",
  after="\n      net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.fireAfterInit(this, width, height);")
 if re.search(r"public\s+void\s+extractRenderState\s*\(\s*final\s+GuiGraphicsExtractor\s+(\w+)\s*,\s*final\s+int\s+(\w+)\s*,\s*final\s+int\s+(\w+)\s*,\s*final\s+float\s+(\w+)\s*\)\s*\{", st) or "VBV_FABRIC_SCREEN_RENDER" in st:
  st=inject_screen_event(r"public\s+void\s+extractRenderState\s*\(\s*final\s+GuiGraphicsExtractor\s+(\w+)\s*,\s*final\s+int\s+(\w+)\s*,\s*final\s+int\s+(\w+)\s*,\s*final\s+float\s+(\w+)\s*\)\s*\{",
   "VBV_FABRIC_SCREEN_RENDER",
   before="\n      // VBV_FABRIC_SCREEN_RENDER\n      net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.fireBeforeRender(this, graphics, mouseX, mouseY, a);",
   after="\n      net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.fireAfterRender(this, graphics, mouseX, mouseY, a);")
 else:
  # 26.4.1: Screen.extractRenderState takes only the graphics; mouse and partial tick come from it.
  st=inject_screen_event(r"public\s+void\s+extractRenderState\s*\(\s*final\s+GuiGraphicsExtractor\s+(\w+)\s*\)\s*\{",
   "VBV_FABRIC_SCREEN_RENDER",
   before="\n      // VBV_FABRIC_SCREEN_RENDER\n      net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.fireBeforeRender(this, graphics, graphics.mouseX(), graphics.mouseY(), graphics.partialTicks());",
   after="\n      net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.fireAfterRender(this, graphics, graphics.mouseX(), graphics.mouseY(), graphics.partialTicks());")
 st=inject_screen_event(r"public\s+void\s+tick\s*\(\s*\)\s*\{",
  "VBV_FABRIC_SCREEN_TICK", after="\n      net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.fireAfterTick(this);")
 st=inject_screen_event(r"public\s+void\s+removed\s*\(\s*\)\s*\{",
  "VBV_FABRIC_SCREEN_REMOVE",
  before="\n      net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.fireRemove(this);")
 screen.write_text(st,encoding="utf-8")

# Fire the client resource reload event after Minecraft reports a successful pack reload.
minecraft_candidates=java_files_named("Minecraft.java")
if minecraft_candidates:
 minecraft=next((p for p in minecraft_candidates if p.as_posix().endswith("/net/minecraft/client/Minecraft.java")),minecraft_candidates[0])
 mt=minecraft.read_text(encoding="utf-8")
 # World-map work now runs through ClientTickEvents.END_CLIENT_TICK.
 mt, map_tick_removed = re.subn(
  r"(?m)^\s*com\.melonman106\.vbvclient\.VBVWorldMap\.tick\(\);\s*\n?", "", mt
 )
 if map_tick_removed:
  print("[VBV] Moved explored-map tick onto ClientTickEvents.END_CLIENT_TICK.")
 reload_marker="VBV_FABRIC_RESOURCE_RELOAD"
 if reload_marker not in mt:
  complete="result.complete(null);"
  if mt.count(complete)==1:
   mt=mt.replace(complete,"net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientResourceEvents.fireReload(this); // "+reload_marker+"\n                  "+complete,1)
   minecraft.write_text(mt,encoding="utf-8")
  else:
   print("[VBV] Could not uniquely locate successful resource reload completion; resource callback remains manually callable.")

storage=Path(__file__).resolve().parent/"storage_manager.js"
if storage.is_file():
 s=storage.read_text(encoding="utf-8")
 s=re.sub(r"\n\s*function addLauncher\(\)\s*\{.*?\n\s*\}\s*\n\s*if \(document\.readyState===\"loading\"\).*?window\.VBVStorage\.initialize\(\);\s*\}\s*else \{.*?\}\(\);","\n  if (document.readyState === \"loading\") document.addEventListener(\"DOMContentLoaded\", () => window.VBVStorage.initialize());\n  else window.VBVStorage.initialize();",s,flags=re.S)
 storage.write_text(s,encoding="utf-8")
# Keep the upstream TeaVM async sleep callback. The custom VBVSleepTimer
# token-map bridge was introduced as a workaround, but the runtime later
# crashed inside VBVSleepTimer.onTimer with a Number/BigInt conversion error.
# Background-tab throttling can delay setTimeout; it does not itself explain
# a Number-to-BigInt type mismatch. Retain the original TimerHandler lambda.
sleep_path = ROOT / "platform-teavm/src/main/java/net/lax1dude/eaglercraft/v1_8/internal/PlatformRuntime.java"
if not sleep_path.is_file():
    raise RuntimeError("platform-teavm PlatformRuntime.java not found for sleep callback validation")
sleep_text = sleep_path.read_text(encoding="utf-8")
sleep_marker = "VBV_ASYNC_SLEEP_CALLBACK_BRIDGE"
custom_start = sleep_text.find("private static final java.util.Map<Integer, AsyncCallback<Void>> vbvPendingSleepCallbacks")
if custom_start >= 0 or sleep_marker in sleep_text:
    method_end = sleep_text.find("\n\tpublic static void postCreate()", custom_start)
    if custom_start < 0 or method_end < 0:
        raise RuntimeError("Found a partial custom VBVSleepTimer bridge; refusing unsafe partial removal")
    upstream_sleep = """private static void sleep(int millis, final AsyncCallback<Void> callback) {
\t\tWindow.setTimeout(() -> callback.complete(null), millis);
\t}"""
    sleep_text = sleep_text[:custom_start] + upstream_sleep + "\n\n" + sleep_text[method_end:]
    sleep_path.write_text(sleep_text, encoding="utf-8")
elif "private static void sleep(int millis, final AsyncCallback<Void> callback)" not in sleep_text:
    raise RuntimeError("Expected upstream PlatformRuntime.sleep implementation was not found")
print("[VBV runtime] using upstream TeaVM async sleep callback; custom VBVSleepTimer bridge is disabled.")
# Server-worker activation follows the page's eaglercraftXOpts.serverWorker option (or ?serverworker)
# instead of upstream's "always on for Wasm-GC", so ?singlethread and the lean build can turn it
# off. The HTML bootstrap keeps that option on by default (see patch_wasm_runtime.py): on Wasm-GC
# the integrated server only exists as a worker, so without it no world could ever start.
sp_path = ROOT / "platform-teavm/src/main/java/net/lax1dude/eaglercraft/v1_8/sp/internal/ClientPlatformSingleplayer.java"
if not sp_path.is_file():
    raise RuntimeError("ClientPlatformSingleplayer.java not found for server-worker opt-in fix")
sp_text = sp_path.read_text(encoding="utf-8")
sp_marker = "VBV_SERVER_WORKER_OPT_IN_ONLY"
if sp_marker not in sp_text:
    # U2's two original gates are fully-qualified in isServerWorkerModeRequested()
    # and local-variable based in startIntegratedServer(). Match both safely.
    gate_pattern = r"(?:net\.lax1dude\.eaglercraft\.v1_8\.internal\.teavm\.)?(?:WasmWorkerBootstrap\.isWasmGC\(\)|\bwasmGC)\s*\|\|\s*isServerWorkerFlagJS()"
    sp_text, gate_count = re.subn(
        gate_pattern,
        "isServerWorkerFlagJS() /* " + sp_marker + " */",
        sp_text,
    )
    if gate_count != 2:
        raise RuntimeError(
            "Expected two U2 WASM-GC server-worker gates, found " + str(gate_count)
        )
    sp_path.write_text(sp_text, encoding="utf-8")
    print("[VBV singleplayer] server-worker gates now follow the page option (on by default, off with ?singlethread).")
else:
    print("[VBV singleplayer] server-worker page-option gate already installed.")

# The original gate includes an outer parenthesized boolean expression.
# Earlier replacement left the trailing call parentheses behind, producing
# isServerWorkerFlagJS() /* marker */() and breaking Java compilation.
broken_gate = r"isServerWorkerFlagJS\(\)\s*/\*\s*" + sp_marker + r"\s*\*/\s*\(\s*\)"
sp_text, repaired_gates = re.subn(
    broken_gate,
    "isServerWorkerFlagJS() /* " + sp_marker + " */",
    sp_text,
)
if repaired_gates:
    sp_path.write_text(sp_text, encoding="utf-8")
    print("[VBV singleplayer] repaired", repaired_gates, "leftover worker-gate call suffix(es).")
if sp_text.count(sp_marker) != 2 or re.search(broken_gate, sp_text):
    raise RuntimeError("Server-worker opt-in gate did not normalize to two valid Java expressions")


# The page used to compile the dedicated server Wasm 1.5 s after __loaded. That second compile
# (and its base64 decode) ran while the title screen loaded textures, which is exactly when a
# small tab runs out of memory. The page now exposes __vbvStartServerModule and compiles on the
# first singleplayer launch. This patch lets the worker URL resolve before the module exists and
# makes spawnWasmWorker wait for the compile before posting the boot payload; the worker queues
# the role messages it receives in the meantime.
wwb_path = ROOT / "platform-teavm/src/main/java/net/lax1dude/eaglercraft/v1_8/internal/teavm/WasmWorkerBootstrap.java"
if not wwb_path.is_file():
    raise RuntimeError("WasmWorkerBootstrap.java not found for the lazy server-Wasm patch")
wwb_text = wwb_path.read_text(encoding="utf-8")
if "VBV_LAZY_SERVER_WASM" not in wwb_text:
    lazy_resolve = r'''public static String resolveServerBootstrapURL() {
        return resolveServerBootstrapURLJS();
    }

    // VBV_LAZY_SERVER_WASM: start the on-demand compile and allow the worker URL before it finishes.
    @JSBody(params = {}, script = "try {"
            + " if (typeof window !== \"undefined\" && typeof window.__vbvStartServerModule === \"function\") {"
            + "   window.__vbvStartServerModule();"
            + "   if (typeof window.__eaglerWasmServerWorkerBootstrapURL === \"string\")"
            + "     return window.__eaglerWasmServerWorkerBootstrapURL;"
            + " }"
            + " if (typeof window !== \"undefined\" && window.__eaglerServerWasmModule) {"
            + "   if (typeof window.__eaglerWasmServerWorkerBootstrapURL === \"string\")"
            + "     return window.__eaglerWasmServerWorkerBootstrapURL;"
            + "   if (typeof window.__eaglerWasmWorkerBootstrapURL === \"string\")"
            + "     return window.__eaglerWasmWorkerBootstrapURL;"
            + " }"
            + " return null; } catch(e) { return null; }")
    private static native String resolveServerBootstrapURLJS();'''
    lazy_post = r'''// VBV_LAZY_SERVER_WASM: post the boot payload when the on-demand compile is ready.
    @JSBody(params = { "w" }, script = "var vbvPostBoot = function () { w.postMessage({ eaglerWasmBoot: {"
            + " module: window.__eaglerServerWasmModule,"
            + " runtime: (typeof window.__eaglerWasmRuntimeURL === \"string\") ? window.__eaglerWasmRuntimeURL : null,"
            + " args: [\"_worker_process_\"],"
            + " perfDebug: window.__eaglerPerfEnabled === true,"
            + " chunkUnloadHardCap: window.__eaglerChunkUnloadHardCap === true,"
            + " logForward: !!(typeof location !== \"undefined\" && location.search"
            + "   && location.search.indexOf(\"workerlog\") >= 0)"
            + " } }); };"
            + " if (window.__vbvServerModulePromise && typeof window.__vbvServerModulePromise.then === \"function\") {"
            + "   window.__vbvServerModulePromise.then(vbvPostBoot, vbvPostBoot);"
            + " } else { vbvPostBoot(); }")
    private static native void postWasmBoot(Worker w);'''
    resolve_pattern = re.compile(
        r"public static String resolveServerBootstrapURL\(\) \{.*?private static native String resolveServerBootstrapURLJS\(\);",
        re.S,
    )
    post_pattern = re.compile(
        r'@JSBody\(params = \{ "w" \}, script = "w\.postMessage\(\{ eaglerWasmBoot: \{".*?private static native void postWasmBoot\(Worker w\);',
        re.S,
    )
    if len(resolve_pattern.findall(wwb_text)) != 1 or len(post_pattern.findall(wwb_text)) != 1:
        raise RuntimeError("WasmWorkerBootstrap.java lazy-boot anchors did not match exactly once")
    wwb_text = resolve_pattern.sub(lambda match: lazy_resolve, wwb_text, count=1)
    wwb_text = post_pattern.sub(lambda match: lazy_post, wwb_text, count=1)
    if wwb_text.count("VBV_LAZY_SERVER_WASM") != 2:
        raise RuntimeError("WasmWorkerBootstrap.java lazy-boot marker count is not two")
    print("[VBV singleplayer] the dedicated server Wasm compiles on the first world launch, not at boot.")
else:
    print("[VBV singleplayer] lazy server-Wasm compile already installed.")
if wwb_text.count("VBV_LAZY_SERVER_WASM") != 2 or "window.__vbvServerModulePromise.then(vbvPostBoot, vbvPostBoot);" not in wwb_text:
    raise RuntimeError("WasmWorkerBootstrap.java has a partial lazy-boot patch")
wwb_path.write_text(wwb_text, encoding="utf-8")


# Fail fast instead of waiting forever. On Wasm-GC, Minecraft.doWorldLoad only calls
# launchLocalServerWorker(): it hands the world to the server worker and has no same-thread
# fallback (the integrated-server classes are stripped from the page image). If the worker is off
# (?singlethread, or the lean build that drops the server image) nothing would ever start the
# server and "Starting Integrated Server" would spin with no error. Report it as a server crash so
# the load loop shows a readable screen and returns.
ctl_path = GAME / "net/lax1dude/eaglercraft/v1_8/sp/SingleplayerServerController26.java"
if not ctl_path.is_file():
    raise RuntimeError("SingleplayerServerController26.java not found for the no-worker launch guard")
ctl_text = ctl_path.read_text(encoding="utf-8")
ctl_marker = "VBV_NO_SERVER_WORKER_GUARD"
if ctl_marker not in ctl_text:
    ctl_anchor = (
        "\tpublic static void launchLocalServerWorker(String worldName) {\n"
        "\t\tbeginLocalServerLaunch(worldName);\n"
        "\t\tsendWorkerLaunch(worldName);\n"
        "\t}"
    )
    if ctl_text.count(ctl_anchor) != 1:
        raise RuntimeError("launchLocalServerWorker anchor not found exactly once; refusing to patch")
    ctl_guard = (
        "\tpublic static void launchLocalServerWorker(String worldName) {\n"
        "\t\t// " + ctl_marker + "\n"
        "\t\tif(!ClientPlatformSingleplayer.isServerWorkerModeRequested()) {\n"
        "\t\t\tlogger.error(\"Singleplayer launch refused: the integrated-server worker is turned off in this page\");\n"
        "\t\t\tpendingCrashReport = \"Singleplayer cannot start in this page.\\n\\n\"\n"
        "\t\t\t\t\t+ \"On the WebAssembly build the integrated server only runs inside its own worker, and the worker is turned off here: \"\n"
        "\t\t\t\t\t+ \"the page was opened with ?singlethread, or this is the lean build, which leaves the server out.\\n\\n\"\n"
        "\t\t\t\t\t+ \"Open the normal single-HTML build without ?singlethread to play singleplayer, or join a server instead.\";\n"
        "\t\t\treturn;\n"
        "\t\t}\n"
        "\t\tbeginLocalServerLaunch(worldName);\n"
        "\t\tsendWorkerLaunch(worldName);\n"
        "\t}"
    )
    ctl_text = ctl_text.replace(ctl_anchor, ctl_guard, 1)
    ctl_path.write_text(ctl_text, encoding="utf-8")
    print("[VBV singleplayer] a world launch with the server worker turned off now shows an error instead of hanging.")
else:
    print("[VBV singleplayer] no-worker launch guard already installed.")


# Make the existing inventory hooks use the container's actual quick-move action.
container_candidates = java_files_named("AbstractContainerScreen.java")
if container_candidates:
    container = next((p for p in container_candidates if p.as_posix().endswith("/net/minecraft/client/gui/screens/inventory/AbstractContainerScreen.java")), container_candidates[0])
    ct = container.read_text(encoding="utf-8")
    wheel_call = "this.slotClicked(this.hoveredSlot, this.hoveredSlot.index, button, ContainerInput.PICKUP);"
    quick_move_call = "this.slotClicked(this.hoveredSlot, this.hoveredSlot.index, 0, ContainerInput.QUICK_MOVE);"
    if wheel_call in ct:
        ct = ct.replace(wheel_call, quick_move_call, 1)
        print("[VBV Mouse Tweaks] Wheel action now transfers the hovered stack between inventories.")
    # Replace the complete qualified expression. Replacing only the
    # inner "Minecraft.getInstance()" substring would produce the invalid
    # package net.minecraft.client.net.minecraft.client.gui.screens.
    # The U2 Screen class has no static hasShiftDown() method. Keep the
    # original key mapping lookup, which is supported by this workspace.
    good_screen = "net.minecraft.client.Minecraft.getInstance().options.keyShift.isDown()"
    bad_expressions = (
        "net.minecraft.client.net.minecraft.client.gui.screens.Screen.hasShiftDown()",
        "net.minecraft.client.gui.screens.Screen.hasShiftDown()",
    )
    for bad_expression in bad_expressions:
        if bad_expression in ct:
            ct = ct.replace(bad_expression, good_screen)
            print("[VBV ShulkerBoxTooltip] Restored the supported keyShift.isDown() lookup.")
    # Normalize the entire qualified expression. The upstream injection may
    # already prepend net.minecraft.client.; replacing only the inner
    # Minecraft token would duplicate that package prefix.
    shift_pattern = r"(?:net\.minecraft\.client\.)*Minecraft\.getInstance\(\)\.options\.keyShift\.isDown\(\)"
    ct, shift_count = re.subn(
        shift_pattern,
        "net.minecraft.client.Minecraft.getInstance().options.keyShift.isDown()",
        ct,
    )
    if shift_count:
        print("[VBV ShulkerBoxTooltip] Normalized", shift_count, "Shift-key lookup(s).")
    container.write_text(ct, encoding="utf-8")


# Keep every generated resource-pack entry on the same client release version.
generated_pack_class = GAME / "com" / "melonman106" / "vbvclient" / "VBVGeneratedPackMods.java"
if generated_pack_class.is_file():
    pack_source = generated_pack_class.read_text(encoding="utf-8")
    pack_source = pack_source.replace('"1.0.0-26.2"', '"1.5.3"')
    generated_pack_class.write_text(pack_source, encoding="utf-8")
pack_registry = ROOT / "game" / "src" / "main" / "resources" / "assets" / "vbvclient" / "mods"
if pack_registry.is_dir():
    for metadata in pack_registry.rglob("mod.json"):
        try:
            data = json.loads(metadata.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            continue
        data["version"] = "1.5.3"
        description = str(data.get("description", ""))
        if description.startswith("Resource-pack client mod imported from "):
            data["description"] = (
                f"Client-side Eaglercraft 26.2 resource pack. {data.get('name', 'This pack')} "
                "provides its bundled textures, models and audio assets through the native resource pipeline."
            )
        metadata.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

# Last-resort startup fallback. The profile read now catches its own storage failures, but a
# future initial screen or title-screen constructor can still throw. Without a screen the game
# loop keeps drawing the cleared framebuffer, which is the black frame users report after the
# loading overlay disappears. Open a plain vanilla title screen instead of leaving it black.
startup_marker = "VBV_STARTUP_FALLBACK"
if minecraft_candidates:
    minecraft = next((p for p in minecraft_candidates if p.as_posix().endswith("/net/minecraft/client/Minecraft.java")), minecraft_candidates[0])
    mt = minecraft.read_text(encoding="utf-8")
    if startup_marker not in mt:
        old_start = (
            "      Runnable showScreen = this.gui.buildInitialScreens(cookie);\n"
            "      showScreen.run();\n"
        )
        new_start = (
            "      try {\n"
            "         Runnable showScreen = this.gui.buildInitialScreens(cookie);\n"
            "         showScreen.run();\n"
            "      } catch (Throwable t) {\n"
            "         // " + startup_marker + ": never leave the client on a cleared black frame.\n"
            "         System.err.println(\"[VBV] the initial screen chain failed; opening a plain title screen: \" + t);\n"
            "         try {\n"
            "            // Bypass the hook that would swap this plain title screen straight back\n"
            "            // to the custom one that may have just failed.\n"
            "            com.melonman106.vbvclient.VBVDungeonsTitleScreen.bypass = true;\n"
            "            try {\n"
            "               this.setScreenAndShow(new net.minecraft.client.gui.screens.TitleScreen(true, new net.minecraft.client.gui.components.LogoRenderer(false)));\n"
            "            } finally {\n"
            "               com.melonman106.vbvclient.VBVDungeonsTitleScreen.bypass = false;\n"
            "            }\n"
            "         } catch (Throwable fallback) {\n"
            "            System.err.println(\"[VBV] the fallback title screen also failed: \" + fallback);\n"
            "         }\n"
            "      }\n"
        )
        if mt.count(old_start) == 1:
            mt = mt.replace(old_start, new_start, 1)
            minecraft.write_text(mt, encoding="utf-8")
            print("[VBV startup] added a plain-title-screen fallback to the initial screen chain.")
        else:
            raise RuntimeError(
                "VBV startup fallback: could not uniquely locate onGameLoadFinished; "
                "refusing to ship a build without the black-screen fallback"
            )

# The boot splash swap and the first options save run after the screen is set. They must not
# throw out of onGameLoadFinished and leave the HTML boot layer covering the menu.
signal_marker = "VBV_STARTUP_SIGNAL_GUARD"
if minecraft_candidates:
    minecraft = next((p for p in minecraft_candidates if p.as_posix().endswith("/net/minecraft/client/Minecraft.java")), minecraft_candidates[0])
    mt = minecraft.read_text(encoding="utf-8")
    if signal_marker not in mt:
        signal_pattern = re.compile(
            r"(?m)^[ \t]*net\.lax1dude\.eaglercraft\.v1_8\.internal\.PlatformBootSignal\.menuReady\(\s*\n"
            r"[ \t]*net\.lax1dude\.eaglercraft\.v1_8\.minecraft\.EaglerHosted\.liteModeEnabled\);\s*\n"
            r"[ \t]*this\.options\.startedCleanly = true;\s*\n"
            r"[ \t]*this\.options\.save\(\);\s*\n"
        )
        new_signal = (
            "      try {\n"
            "         net.lax1dude.eaglercraft.v1_8.internal.PlatformBootSignal.menuReady(\n"
            "\t\t\t     net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.liteModeEnabled);\n"
            "      } catch (Throwable t) {\n"
            "         // " + signal_marker + ": a failed splash hand-off must not abort the first menu frame.\n"
            "         System.err.println(\"[VBV] the menu-ready signal failed: \" + t);\n"
            "      }\n"
            "      this.options.startedCleanly = true;\n"
            "      try {\n"
            "         this.options.save();\n"
            "      } catch (Throwable t) {\n"
            "         System.err.println(\"[VBV] the first options save failed: \" + t);\n"
            "      }\n"
        )
        mt, signal_count = signal_pattern.subn(new_signal, mt, count=1)
        if signal_count:
            minecraft.write_text(mt, encoding="utf-8")
            print("[VBV startup] guarded the menu-ready signal and first options save.")
        else:
            raise RuntimeError(
                "VBV startup guard: could not uniquely locate the menu-ready signal; "
                "refusing to ship a build without the boot-splash guard"
            )

print("Post-VBV fixes complete: icons, client cap, HUD, storage, upstream async sleep callback, lazy server Wasm, and explicit singleplayer worker opt-in.")

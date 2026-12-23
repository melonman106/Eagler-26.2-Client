#!/usr/bin/env python3
"""Inject VBV's Dungeons II-style title and multiplayer loading screens."""
from pathlib import Path
import re, shutil, subprocess, sys
ROOT=Path(sys.argv[1]).resolve(); CLIENT_SIDE=Path(__file__).resolve().parent.parent; GAME=ROOT/"game/src/main/java"; RES=ROOT/"game/src/main/resources"; ASSETS=CLIENT_SIDE/"LoadingScreen"; LOADING_CLASS=CLIENT_SIDE/("src-26.4" if (ROOT/"game/src/main/java/com/mojang/renderpearl").is_dir() else "src")/"main/java/com/melonman106/vbvclient/VBVServerLoadingScreen.java"

def find_minecraft():
    candidates=list(GAME.rglob("Minecraft.java"))
    if not candidates: raise RuntimeError("Minecraft.java not found for Dungeons UI hooks")
    return next((p for p in candidates if p.as_posix().endswith("/net/minecraft/client/Minecraft.java")),candidates[0])

def find_screen_method(text):
    for candidate in ("setScreen","setScreenAndShow"):
        match=re.search(r"\b"+re.escape(candidate)+r"\s*\(\s*(?:final\s+)?(?:[\w.$]+\.)?Screen(?:\s*<[^>]+>)?\s+(\w+)",text)
        if match:return candidate,match.group(1)
    match=re.search(r"\b(?:public|protected|private)\s+(?:(?:static|final|synchronized|native|abstract)\s+)*[\w.$<>?,\[\]\s]+\s+(\w+)\s*\(\s*(?:final\s+)?(?:[\w.$]+\.)?Screen(?:\s*<[^>]+>)?\s+(\w+)",text)
    if not match:raise RuntimeError("Could not locate Minecraft Screen navigation method")
    return match.group(1),match.group(2)

def make_screen_parameter_assignable(text,method_name,param_name):
    pattern=re.compile(r"(\b"+re.escape(method_name)+r"\s*\(\s*)final\s+((?:[\w.$]+\.)?Screen(?:\s*<[^>]+>)?\s+"+re.escape(param_name)+r"\s*\))")
    return pattern.sub(r"\1\2",text,count=1)

def inject_once(text,marker,code,method_name,param_name):
    if marker in text:return text
    pattern=re.compile(r"(\b"+re.escape(method_name)+r"\s*\(\s*(?:final\s+)?(?:[\w.$]+\.)?Screen(?:\s*<[^>]+>)?\s+"+re.escape(param_name)+r"\s*\)\s*\{)")
    match=pattern.search(text)
    if not match:raise RuntimeError(f"Could not find body of {method_name}({param_name})")
    return text[:match.end()]+"\n        "+code+"\n"+text[match.end():]

def _new_screen_expressions(text):
    out=[]
    for match in re.finditer(r"\bnew\s+([A-Za-z_$][\w$]*(?:\.[A-Za-z_$][\w$]*)*)\s*\(",text):
        start=match.end();depth=1;i=start
        while i<len(text) and depth:
            if text[i]=='(':depth+=1
            elif text[i]==')':depth-=1
            i+=1
        if depth==0:out.append((match.group(1),text[start:i-1].strip()))
    return out

def _pick_screen_expression(title_text,preferred_names):
    expressions=_new_screen_expressions(title_text);preferred={name.lower() for name in preferred_names}
    for class_name,args in expressions:
        if class_name.rsplit('.',1)[-1].lower() not in preferred:continue
        adapted=re.sub(r"\bthis\.minecraft\.options\b","Minecraft.getInstance().options",args);adapted=re.sub(r"\bthis\.options\b","Minecraft.getInstance().options",adapted);adapted=re.sub(r"\bminecraft\.options\b","Minecraft.getInstance().options",adapted);adapted=re.sub(r"\bthis\b","parent",adapted)
        # OptionsScreen's valid constructor includes Minecraft.getInstance().options.
        # Reject only unresolved instance references; the options field is intentional.
        if not re.search(r"\bthis\b",adapted):return class_name,adapted
    return None

def _screen_imports(title_text):return {simple:full for full,simple in re.findall(r"^\s*import\s+([\w.$]+\.([A-Za-z_$][\w$]*));",title_text,re.M)}

def configure_navigation_helpers(method):
    nav_files=list(GAME.rglob("VBVNav.java"));title_files=list(GAME.rglob("TitleScreen.java"))
    if not nav_files or not title_files:return
    title_text=title_files[0].read_text(encoding="utf-8");imports=_screen_imports(title_text);targets={"openMultiplayer":_pick_screen_expression(title_text,("JoinMultiplayerScreen",)),"openSingleplayer":_pick_screen_expression(title_text,("SelectWorldScreen",)),"openOptions":_pick_screen_expression(title_text,("OptionsScreen",))};package_match=re.search(r"^\s*package\s+([\w.]+);",title_text,re.M);title_package=package_match.group(1) if package_match else "net.minecraft.client.gui.screens"
    def fqcn(class_name):return class_name if "." in class_name else imports.get(class_name,f"{title_package}.{class_name}")
    def body(name):
        target=targets[name]
        if name == "openMultiplayer":
            return f"""if (net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.isActive()) {{
            net.lax1dude.eaglercraft.v1_8.sp.SingleplayerServerController26.prepareForRemoteMultiplayer();
        }}
        net.minecraft.client.gui.screens.Screen targetScreen =
            Minecraft.getInstance().options.skipMultiplayerWarning
                ? new {fqcn("JoinMultiplayerScreen")}(parent)
                : new {fqcn("SafetyScreen")}(parent);
        Minecraft.getInstance().{method}(targetScreen);"""
        if name == "openSingleplayer":
            if not target:
                raise RuntimeError("Could not locate SelectWorldScreen constructor for Dungeons navigation")
            class_name,args=target
            return f"""if (net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.isActive()) {{
            net.lax1dude.eaglercraft.v1_8.mesh.MeshWorkerRuntime.prewarm();
            net.lax1dude.eaglercraft.v1_8.sp.SingleplayerServerController26.prewarmServerWorker();
        }}
        if (net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.isActive()
                && net.lax1dude.eaglercraft.v1_8.sp.internal.ClientPlatformSingleplayer.isServerWorkerModeRequested()
                && net.lax1dude.eaglercraft.v1_8.sp.SingleplayerServerController26.getState()
                    != net.lax1dude.eaglercraft.v1_8.sp.SingleplayerServerController26.STATE_WORKER_IDLE) {{
            Minecraft.getInstance().{method}(new net.lax1dude.eaglercraft.v1_8.sp.gui.EaglerIntegratedServerStartupScreen(parent));
        }} else {{
            Minecraft.getInstance().{method}(new {fqcn(class_name)}({args}));
        }}"""
        if not target:return "open(parent);"
        class_name,args=target
        return f" Minecraft.getInstance().{method}(new {fqcn(class_name)}({args}));"
    generated=f'''package com.melonman106.vbvclient;\n\nimport net.minecraft.client.Minecraft;\nimport net.minecraft.client.gui.screens.Screen;\n\npublic final class VBVNav {{\n    private VBVNav() {{}}\n    public static void open(Screen screen) {{ Minecraft.getInstance().{method}(screen); }}\n    public static void openMultiplayer(Screen parent) {{ {body("openMultiplayer")} }}\n    public static void openSingleplayer(Screen parent) {{ {body("openSingleplayer")} }}\n    public static void openOptions(Screen parent) {{ {body("openOptions")} }}\n}}\n'''
    nav_files[0].write_text(generated,encoding="utf-8")

def prepare_assets():
    target=RES/"assets/vbvclient/textures/loadingscreen";panorama_target=RES/"assets/vbvclient/textures/panorama/panorama_overlay.png";backgrounds=[]
    for i in range(1,4):
        source=ASSETS/f"LoadingScreen{i}.png"
        if source.is_file():backgrounds.append(source)
    if not backgrounds:return []
    target.mkdir(parents=True,exist_ok=True)
    for source in backgrounds:shutil.copy2(source,target/source.name.lower())
    gif=ASSETS/"slime.gif";frames_dir=target/"slime"
    if gif.is_file():
        frames_dir.mkdir(parents=True,exist_ok=True)
        for old in frames_dir.glob("frame_*.png"):old.unlink()
        try:
            from PIL import Image
            with Image.open(gif) as image:
                for i in range(getattr(image,"n_frames",1)):
                    image.seek(i);image.convert("RGBA").save(frames_dir/f"frame_{i}.png")
        except Exception:
            convert=shutil.which("magick") or shutil.which("convert")
            if not convert:raise RuntimeError("slime.gif is present but neither Pillow nor ImageMagick is available")
            subprocess.run([convert,str(gif),str(frames_dir/"frame_%d.png")],check=True)
    overlay=CLIENT_SIDE/"panorama/panorama_overlay.png"
    if overlay.is_file():panorama_target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(overlay,panorama_target)
    return backgrounds

def configure_slime_frames():
    frames_dir=RES/"assets/vbvclient/textures/loadingscreen/slime";frames=sorted(frames_dir.glob("frame_*.png"),key=lambda p:int(p.stem.split("_")[-1]))
    if not LOADING_CLASS.is_file() or not frames:return
    text=LOADING_CLASS.read_text(encoding="utf-8");start=text.find("    private static Identifier[] buildSlimeFrames() {")
    if start<0:raise RuntimeError("Could not find buildSlimeFrames()")
    end=text.find("\n    }",start)+len("\n    }");lines=",\n            ".join('Identifier.parse("vbvclient:textures/loadingscreen/slime/'+frame.name+'")' for frame in frames)
    replacement="    private static Identifier[] buildSlimeFrames() {\n        return new Identifier[] {\n            "+lines+"\n        };\n    }";LOADING_CLASS.write_text(text[:start]+replacement+text[end:],encoding="utf-8")

def configure_loading_class(backgrounds):
    if not backgrounds or not LOADING_CLASS.is_file():return
    names=",\n        ".join(f'Identifier.parse("vbvclient:textures/loadingscreen/{p.name.lower()}")' for p in backgrounds);text=LOADING_CLASS.read_text(encoding="utf-8");updated,count=re.subn(r"private static final List<Identifier> BACKDROPS = List\.of\(.*?\n    \);","private static final List<Identifier> BACKDROPS = List.of(\n        "+names+"\n    );",text,count=1,flags=re.S)
    if count!=1:raise RuntimeError("Could not configure VBVServerLoadingScreen BACKDROPS list")
    LOADING_CLASS.write_text(updated,encoding="utf-8")

def force_initial_dungeons_screen(text):
    marker="VBV_DUNGEONS_INITIAL_SCREEN"
    if marker in text:return text
    patterns=[r"(this\.screen\s*=\s*)new\s+net\.minecraft\.client\.gui\.screens\.TitleScreen\s*\([^;]*\);",r"(this\.screen\s*=\s*)new\s+TitleScreen\s*\([^;]*\);"]
    for pattern in patterns:
        text,n=re.subn(pattern,r"\1new com.melonman106.vbvclient.VBVDungeonsTitleScreen(); // "+marker,text,count=1,flags=re.S)
        if n:return text
    print("[VBV Dungeons UI] No direct initial TitleScreen assignment found; setScreen hook remains authoritative.")
    return text

minecraft=find_minecraft();text=minecraft.read_text(encoding="utf-8");method,param=find_screen_method(text);text=make_screen_parameter_assignable(text,method,param);configure_navigation_helpers(method)
# Gui.setScreen is also used for the very first screen during boot. Hooking only
# Minecraft.setScreenAndShow misses that direct initial assignment, so the
# Dungeons menu otherwise appears only after a later navigation action.
gui_candidates=list(GAME.rglob("Gui.java"))
if not gui_candidates:raise RuntimeError("Gui.java not found for initial Dungeons title-screen hook")
gui=next((p for p in gui_candidates if p.as_posix().endswith("/net/minecraft/client/gui/Gui.java")),gui_candidates[0])
gui_text=gui.read_text(encoding="utf-8")
gui_marker="VBV_DUNGEONS_GUI_TITLE_HOOK"
if gui_marker not in gui_text:
    gui_anchor="      this.screen = screen;"
    gui_var="screen"
    if gui_text.count(gui_anchor)!=1:
        # 26.4.1: Gui.setScreen assigns its newScreen parameter.
        gui_anchor="      this.screen = newScreen;"
        gui_var="newScreen"
    if gui_text.count(gui_anchor)!=1:raise RuntimeError("Could not uniquely locate Gui.setScreen assignment for Dungeons title hook")
    gui_hook=(f"      // {gui_marker}\n"
              f"      if ({gui_var} instanceof net.minecraft.client.gui.screens.TitleScreen\n"
              f"            && !({gui_var} instanceof com.melonman106.vbvclient.VBVDungeonsTitleScreen)\n"
              f"            && !com.melonman106.vbvclient.VBVDungeonsTitleScreen.bypass) {{\n"
              f"         {gui_var} = new com.melonman106.vbvclient.VBVDungeonsTitleScreen();\n"
              "      }\n")
    gui_text=gui_text.replace(gui_anchor,gui_hook+gui_anchor,1)
    gui.write_text(gui_text,encoding="utf-8")
    print("[VBV Dungeons UI] Hooked Gui.setScreen so the custom menu is active on the first boot.")
# Migrate a hook written by an older build that had no emergency bypass.
gui_old_condition="&& !(screen instanceof com.melonman106.vbvclient.VBVDungeonsTitleScreen)) {"
gui_new_condition=("&& !(screen instanceof com.melonman106.vbvclient.VBVDungeonsTitleScreen)\n"
                   "            && !com.melonman106.vbvclient.VBVDungeonsTitleScreen.bypass) {")
if gui_old_condition in gui_text:
    gui_text=gui_text.replace(gui_old_condition,gui_new_condition,1)
    gui.write_text(gui_text,encoding="utf-8")
    print("[VBV Dungeons UI] Added the emergency title-screen bypass to the Gui hook.")
title_marker="VBV_DUNGEONS_TITLE_HOOK";title_code=f"// {title_marker}\nif ({param} instanceof net.minecraft.client.gui.screens.TitleScreen && !({param} instanceof com.melonman106.vbvclient.VBVDungeonsTitleScreen) && !com.melonman106.vbvclient.VBVDungeonsTitleScreen.bypass) {{\n    this.{method}(new com.melonman106.vbvclient.VBVDungeonsTitleScreen());\n    return;\n}}";text=inject_once(text,title_marker,title_code,method,param)
title_old_condition=f"if ({param} instanceof net.minecraft.client.gui.screens.TitleScreen && !({param} instanceof com.melonman106.vbvclient.VBVDungeonsTitleScreen)) {{"
title_new_condition=f"if ({param} instanceof net.minecraft.client.gui.screens.TitleScreen && !({param} instanceof com.melonman106.vbvclient.VBVDungeonsTitleScreen) && !com.melonman106.vbvclient.VBVDungeonsTitleScreen.bypass) {{"
if title_old_condition in text:
    text=text.replace(title_old_condition,title_new_condition,1)
    print("[VBV Dungeons UI] Added the emergency title-screen bypass to the navigation hook.")
text=force_initial_dungeons_screen(text)
# Custom server connection artwork and animated loading text were removed.
loading_assets = RES/"assets/vbvclient/textures/loadingscreen"
if loading_assets.exists():
    shutil.rmtree(loading_assets)
# ConnectScreen retains Minecraft's original status text and background.
minecraft.write_text(text,encoding="utf-8");print("[VBV Dungeons UI] Patched Minecraft screen navigation:",method,param)

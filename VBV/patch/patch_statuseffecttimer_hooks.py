#!/usr/bin/env python3
"""Install the native Status Effect Timer HUD hook into the pinned 26.2 workspace."""
from pathlib import Path
import sys

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")
ROOT = Path(sys.argv[1]).resolve()
HUD = ROOT / "game" / "src" / "main" / "java" / "net" / "minecraft" / "client" / "gui" / "Hud.java"
if not HUD.is_file():
    raise SystemExit(f"::error::Status Effect Timer hook target is missing: {HUD}")

text = HUD.read_text(encoding="utf-8")
marker = "VBV_STATUS_EFFECT_TIMER"
if marker not in text:
    if (ROOT / "game" / "src" / "main" / "java" / "com" / "mojang" / "renderpearl").is_dir():
        # 26.4.1: render pipelines were split into RenderPipelines (world) and GuiPipeline (GUI).
        old = "               graphics.blitSprite(GuiPipeline.TEXTURED, getMobEffectSprite(effect), x + 3, y + 3, 18, 18, ARGB.white(alpha));\n"
    else:
        old = "               graphics.blitSprite(RenderPipelines.GUI_TEXTURED, getMobEffectSprite(effect), x + 3, y + 3, 18, 18, ARGB.white(alpha));\n"
    new = old + (
        "               // " + marker + "\n"
        "               com.melonman106.vbvclient.VBVStatusEffectTimer.drawOverlay(this.minecraft, graphics, instance, x, y);\n"
    )
    count = text.count(old)
    if count != 1:
        raise SystemExit(
            f"::error::Status Effect Timer anchor matched {count} time(s) in Hud.java; expected 1"
        )
    HUD.write_text(text.replace(old, new, 1), encoding="utf-8")
    print("[VBV StatusEffectTimer] HUD effect icon overlay hook installed")
else:
    print("[VBV StatusEffectTimer] HUD effect icon overlay hook already present")

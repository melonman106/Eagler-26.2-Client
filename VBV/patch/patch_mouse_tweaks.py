#!/usr/bin/env python3
"""Wire Mouse Tweaks into the container screen's mouse handling.

The upstream patch adds a small wheel helper plus two toggles for the old three-switch port. This
stage replaces that with the four hooks of the full port (click, drag, release, scroll) and adds the
four public helpers `VBVMouseTweaks` needs. All four hooks call back into `VBVMouseTweaks`, so the
per-event logic stays in Java where it can be read and tested, and the screen only gains five lines.
"""
from pathlib import Path
import re
import sys

MARKER = "VBV_MOUSE_TWEAKS"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

generated_root = Path(sys.argv[1]).resolve()
java_root = generated_root / "game" / "src" / "main" / "java"
screen = java_root / "net" / "minecraft" / "client" / "gui" / "screens" / "inventory" / "AbstractContainerScreen.java"
helper = java_root / "com" / "melonman106" / "vbvclient" / "VBVMouseTweaks.java"

for required in (screen, helper):
    if not required.is_file():
        raise SystemExit(f"::error::Required Mouse Tweaks source is missing: {required}")

helper_text = helper.read_text(encoding="utf-8")
for method in ("onMouseClicked(", "onMouseDragged(", "onMouseReleased(", "onMouseScrolled("):
    if method not in helper_text:
        raise SystemExit(f"::error::VBVMouseTweaks.{method}) is missing")

# Eaglercraft 26.4.1 rewrote the container screen around SlotWidget and SlotGroup components and
# has no mouseScrolled override. The hooks for that screen live in container_hooks_26_4.py, which
# this stage shares with the Inventory Sorter and ShulkerBoxTooltip hooks.
if (generated_root / "game" / "src" / "main" / "java" / "com" / "mojang" / "renderpearl").is_dir():
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import container_hooks_26_4

    container_hooks_26_4.apply(generated_root)
    print("[VBV mouse tweaks] 26.4.1 container screen hooks installed")
    raise SystemExit(0)

text = screen.read_text(encoding="utf-8")
if MARKER in text:
    print("[VBV mouse tweaks] container screen hooks already present")
    raise SystemExit(0)

# Drop the old three-switch wiring. Shift-click and even dragging must follow the full port now, so
# the vanilla expressions are restored first and the new rules decide behaviour from the hook.
quick_move_new = "boolean quickKey = slotId != -999 && event.hasShiftDown() && com.melonman106.vbvclient.VBVMouseTweaks.isQuickMoveEnabled();"
quick_move_old = "boolean quickKey = slotId != -999 && event.hasShiftDown();"
if quick_move_new in text:
    text = text.replace(quick_move_new, quick_move_old, 1)
drag_new = "this.quickCraftingType = com.melonman106.vbvclient.VBVMouseTweaks.isDragEvenlyEnabled() ? 0 : 1;"
drag_old = "this.quickCraftingType = 0;"
if drag_new in text:
    text = text.replace(drag_new, drag_old, 1)

click_anchor = "   public boolean mouseClicked(final MouseButtonEvent event, final boolean doubleClick) {"
if text.count(click_anchor) != 1:
    raise SystemExit(
        f"::error::AbstractContainerScreen.mouseClicked anchor matched {text.count(click_anchor)} time(s); expected exactly 1"
    )

helpers = (
    f"   // {MARKER}: small public views used by the native Mouse Tweaks port. They only forward to\n"
    "   // members the screen already has, and every click is an ordinary pick-up click.\n"
    "   public net.minecraft.world.inventory.AbstractContainerMenu vbvTweakMenu() {\n"
    "      return this.menu;\n"
    "   }\n\n"
    "   public int vbvTweakSlotAt(final double mouseX, final double mouseY) {\n"
    "      net.minecraft.world.inventory.Slot slot = this.getHoveredSlot(mouseX, mouseY);\n"
    "      return slot == null ? -1 : slot.index;\n"
    "   }\n\n"
    "   public void vbvTweakClick(final int slotIndex, final int button, final boolean quickMove) {\n"
    "      net.minecraft.world.inventory.Slot slot = this.menu.getSlot(slotIndex);\n"
    "      this.slotClicked(slot, slotIndex, button,\n"
    "         quickMove ? net.minecraft.world.inventory.ContainerInput.QUICK_MOVE\n"
    "                   : net.minecraft.world.inventory.ContainerInput.PICKUP);\n"
    "   }\n\n"
    "   public void vbvTweakEndDrag() {\n"
    "      this.isQuickCrafting = false;\n"
    "      this.quickCraftSlots.clear();\n"
    "      this.skipNextRelease = false;\n"
    "      this.doubleclick = false;\n"
    "   }\n\n"
)
# Insert the helpers above the method and above its annotations. Inserting between an `@Override`
# and its method makes the compiler apply the annotation to the first helper, which does not
# override anything, so the build fails with a bare "does not override" error.
click_index = text.index(click_anchor)
prefix_lines = text[:click_index].splitlines(keepends=True)
kept = len(prefix_lines)
while kept > 0:
    line = prefix_lines[kept - 1].strip()
    if line == "" or line.startswith("@"):
        kept -= 1
        continue
    break
insert_at = sum(len(line) for line in prefix_lines[:kept])
text = text[:insert_at] + helpers + text[insert_at:]
if re.search(r"@Override[^\n]*\n\s*// VBV_MOUSE_TWEAKS", text):
    raise SystemExit("::error::Mouse Tweaks helpers were inserted between @Override and its method")

super_click = (
    "      if (super.mouseClicked(event, doubleClick)) {\n"
    "         return true;\n"
    "      }\n"
)
if text.count(super_click) != 1:
    raise SystemExit(
        f"::error::AbstractContainerScreen super mouseClicked block matched {text.count(super_click)} time(s); expected exactly 1"
    )
text = text.replace(
    super_click,
    super_click + "\n      com.melonman106.vbvclient.VBVMouseTweaks.onMouseClicked(this, event);\n",
    1,
)


def method_span(source, signature):
    match = re.search(signature, source)
    if not match:
        return None
    depth = 0
    for index in range(match.end() - 1, len(source)):
        char = source[index]
        if char == "{":
            depth += 1
        elif char == "}":
            depth -= 1
            if depth == 0:
                return match.start(), index + 1
    return None


dragged_span = method_span(text, r"public boolean mouseDragged\s*\([^)]*\)\s*\{")
if dragged_span is None:
    raise SystemExit("::error::AbstractContainerScreen.mouseDragged was not identified")
start, end = dragged_span
method = text[start:end]
open_brace = method.index("{") + 1
method = (
    method[:open_brace]
    + "\n      if (com.melonman106.vbvclient.VBVMouseTweaks.onMouseDragged(this, event)) {\n"
    "         return true;\n"
    "      }\n"
    + method[open_brace:]
)
text = text[:start] + method + text[end:]

released_span = method_span(text, r"public boolean mouseReleased\s*\([^)]*\)\s*\{")
if released_span is None:
    raise SystemExit("::error::AbstractContainerScreen.mouseReleased was not identified")
start, end = released_span
method = text[start:end]
open_brace = method.index("{") + 1
method = (
    method[:open_brace]
    + "\n      if (com.melonman106.vbvclient.VBVMouseTweaks.onMouseReleased(this, event)) {\n"
    "         return true;\n"
    "      }\n"
    + method[open_brace:]
)
text = text[:start] + method + text[end:]

scrolled_span = method_span(text, r"public boolean mouseScrolled\s*\([^)]*\)\s*\{")
if scrolled_span is None:
    raise SystemExit("::error::AbstractContainerScreen.mouseScrolled was not identified")
start, end = scrolled_span
method = text[start:end]
new_call = (
    "      if (com.melonman106.vbvclient.VBVMouseTweaks.onMouseScrolled(this, x, y, scrollY)) {\n"
    "         return true;\n"
    "      }\n\n"
)
if "VBVMouseTweaks.onMouseScrolled" not in method:
    marker_at = method.find("VBVMouseTweaks.isWheelTweakEnabled()")
    if marker_at >= 0:
        # The upstream wheel helper starts at the `if (` that contains the marker. Replace it and
        # everything after it up to the method's own fallback return.
        block_start = method.rfind("if (", 0, marker_at)
        fallback = method.rfind("return false;")
        if block_start < 0 or fallback < block_start:
            raise SystemExit("::error::Could not isolate the old Mouse Tweaks wheel block")
        prefix = method[:block_start].rstrip()
        if not prefix.endswith("\n"):
            prefix += "\n"
        method = prefix + new_call + "      " + method[fallback:]
    else:
        fallback = method.rfind("return false;")
        if fallback < 0:
            raise SystemExit("::error::Could not find the mouseScrolled fallback return")
        prefix = method[:fallback].rstrip()
        if not prefix.endswith("\n"):
            prefix += "\n"
        method = prefix + new_call + "      " + method[fallback:]
text = text[:start] + method + text[end:]

for expected in (
    "VBVMouseTweaks.onMouseClicked",
    "VBVMouseTweaks.onMouseDragged",
    "VBVMouseTweaks.onMouseReleased",
    "VBVMouseTweaks.onMouseScrolled",
    "vbvTweakSlotAt",
    "vbvTweakEndDrag",
):
    if text.count(expected) < 1:
        raise SystemExit(f"::error::Mouse Tweaks hook was not installed: {expected}")
if "isWheelTweakEnabled()" in text:
    raise SystemExit("::error::The old Mouse Tweaks wheel block is still in the container screen")

screen.write_text(text, encoding="utf-8")
print("[VBV mouse tweaks] container screens now forward click, drag, release and scroll to VBVMouseTweaks")

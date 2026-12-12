#!/usr/bin/env python3
"""Check the Mouse Tweaks container-screen patch keeps annotations attached.

The patch inserts four helper methods into `AbstractContainerScreen`, just above `mouseClicked`.
If they land between the method's `@Override` and the method itself, javac applies the annotation
to the first helper and the build fails. This test patches a small fixture with and without the
annotation, checks the result, and runs the patch a second time to prove it is idempotent.
"""
from pathlib import Path
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[2]
PATCH = ROOT / "VBV" / "patch" / "patch_mouse_tweaks.py"

SCREEN = """package net.minecraft.client.gui.screens.inventory;

public abstract class AbstractContainerScreen<T> {
   public boolean mouseDragged(final MouseButtonEvent event) {
      return false;
   }

   public boolean mouseReleased(final MouseButtonEvent event) {
      return false;
   }

   public boolean mouseScrolled(final double x, final double y, final double scrollX, final double scrollY) {
      return false;
   }

ANNOTATION
   public boolean mouseClicked(final MouseButtonEvent event, final boolean doubleClick) {
      if (super.mouseClicked(event, doubleClick)) {
         return true;
      }

      return false;
   }
}
"""

HELPER = """package com.melonman106.vbvclient;

public final class VBVMouseTweaks {
   public static void onMouseClicked(Object screen, Object event) {}
   public static boolean onMouseDragged(Object screen, Object event) { return false; }
   public static boolean onMouseReleased(Object screen, Object event) { return false; }
   public static boolean onMouseScrolled(Object screen, double x, double y, double scrollY) { return false; }
}
"""

failures = []


def check(name, condition, detail=""):
    if condition:
        print(f"  ok  {name}")
    else:
        failures.append(name)
        print(f"  FAIL {name}{': ' + detail if detail else ''}")


def previous_code_line(text, needle):
    head = text[: text.index(needle)].rstrip().splitlines()
    return head[-1].strip() if head else ""


def patch_tree(with_override):
    root = Path(tempfile.mkdtemp(prefix="vbv-mouse-patch-"))
    screen = root / "game/src/main/java/net/minecraft/client/gui/screens/inventory/AbstractContainerScreen.java"
    helper = root / "game/src/main/java/com/melonman106/vbvclient/VBVMouseTweaks.java"
    screen.parent.mkdir(parents=True)
    helper.parent.mkdir(parents=True)
    screen.write_text(SCREEN.replace("ANNOTATION", "@Override" if with_override else ""), encoding="utf-8")
    helper.write_text(HELPER, encoding="utf-8")
    result = subprocess.run([sys.executable, str(PATCH), str(root)], capture_output=True, text=True)
    if result.returncode != 0:
        raise SystemExit(f"Mouse Tweaks patch failed on the {'annotated' if with_override else 'plain'} fixture:\n{result.stdout}{result.stderr}")
    return root, screen


def verify(with_override):
    label = "annotated" if with_override else "plain"
    root, screen = patch_tree(with_override)
    text = screen.read_text(encoding="utf-8")
    check(f"{label}: one helper block", text.count("// VBV_MOUSE_TWEAKS") == 1)
    check(f"{label}: helper methods present", all(name in text for name in ("vbvTweakMenu", "vbvTweakSlotAt", "vbvTweakClick", "vbvTweakEndDrag")))
    check(f"{label}: all four hooks present", all(f"VBVMouseTweaks.{name}" in text for name in ("onMouseClicked", "onMouseDragged", "onMouseReleased", "onMouseScrolled")))
    check(f"{label}: braces balanced", text.count("{") == text.count("}"))
    before = previous_code_line(text, "public boolean mouseClicked")
    if with_override:
        check(f"{label}: @Override stays on mouseClicked", before == "@Override", before)
        check(f"{label}: helpers sit above the annotation", text.index("// VBV_MOUSE_TWEAKS") < text.rindex("@Override", 0, text.index("public boolean mouseClicked")))
    else:
        check(f"{label}: no stray annotation", not before.startswith("@"), before)
    first = text
    result = subprocess.run([sys.executable, str(PATCH), str(root)], capture_output=True, text=True)
    check(f"{label}: second run is a no-op", result.returncode == 0 and screen.read_text(encoding="utf-8") == first, result.stdout.strip())


print("Mouse Tweaks patch placement")
verify(True)
verify(False)
if failures:
    print(f"{len(failures)} check(s) failed")
    raise SystemExit(1)
print("all checks passed")

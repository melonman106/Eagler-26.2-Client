#!/usr/bin/env python3
"""Container-screen hooks for the Eaglercraft 26.4.1 VBV port.

Eaglercraft 26.4.1 rewrote the container screen: slots are SlotWidget objects inside SlotGroup
widgets, the screen only has extractRenderState(GuiGraphicsExtractor), and slot tooltips are
drawn by SlotWidget itself. This module installs the hooks the VBV Mouse Tweaks
(VBVMouseTweaks), Inventory Sorter (VBVInventorySorter) and ShulkerBoxTooltip (VBVShulkerViewer)
ports call, and does nothing at all on the 26.2 workspace.

Usage: apply(<generated 26.4.1 project directory>)
"""
from pathlib import Path

MARKER = "VBV_CONTAINER_HOOKS_26_4"


def is_26_4(root: Path) -> bool:
    """True for a generated Eaglercraft 26.4.1 project."""
    return (root / "game" / "src" / "main" / "java" / "com" / "mojang" / "renderpearl").is_dir()


def _replace_once(text: str, old: str, new: str, label: str) -> str:
    count = text.count(old)
    if count != 1:
        raise SystemExit(
            f"::error::26.4.1 container hook anchor for {label} matched {count} time(s); expected exactly 1"
        )
    return text.replace(old, new, 1)


# The public views VBVMouseTweaks and VBVInventorySorter call. They only forward to members the
# screen already has, so every action is an ordinary container click the server already allows.
SCREEN_HELPERS = f"""   // {MARKER}: public views used by the native Mouse Tweaks, Inventory Sorter and
   // ShulkerBoxTooltip ports. The 26.4.1 screen keeps its slots in SlotWidget objects, so the
   // helpers look up the widget for a slot index and send ordinary container clicks through it.
   public net.minecraft.world.inventory.AbstractContainerMenu vbvTweakMenu() {{
      return this.menu;
   }}

   public net.minecraft.world.inventory.AbstractContainerMenu vbvMenu() {{
      return this.menu;
   }}

   private @Nullable SlotWidget vbvSlotWidgetAt(final double mouseX, final double mouseY) {{
      for (SlotGroup group : this.slotGroups) {{
         for (SlotWidget slotWidget : group.children()) {{
            if (slotWidget.isActive()
                  && mouseX >= slotWidget.getX() && mouseX < slotWidget.getRight()
                  && mouseY >= slotWidget.getY() && mouseY < slotWidget.getBottom()) {{
               return slotWidget;
            }}
         }}
      }}
      return null;
   }}

   public int vbvTweakSlotAt(final double mouseX, final double mouseY) {{
      SlotWidget slotWidget = this.vbvSlotWidgetAt(mouseX, mouseY);
      return slotWidget == null ? -1 : slotWidget.slot().index;
   }}

   public void vbvTweakClick(final int slotIndex, final int button, final boolean quickMove) {{
      SlotWidget slotWidget = null;
      for (SlotGroup group : this.slotGroups) {{
         for (SlotWidget candidate : group.children()) {{
            if (candidate.slot().index == slotIndex) {{
               slotWidget = candidate;
               break;
            }}
         }}
         if (slotWidget != null) {{
            break;
         }}
      }}
      this.slotClicked(slotWidget, slotIndex, button,
         quickMove ? net.minecraft.world.inventory.ContainerInput.QUICK_MOVE
                   : net.minecraft.world.inventory.ContainerInput.PICKUP);
   }}

   public void vbvInventoryClick(final int slotIndex, final int button, final boolean quickMove) {{
      this.vbvTweakClick(slotIndex, button, quickMove);
   }}

   public void vbvTweakEndDrag() {{
      this.setQuickCrafting(false);
      this.quickCraftSlots.clear();
      this.skipNextRelease = false;
      this.doubleclick = false;
   }}

   @Override
   public boolean mouseScrolled(final double x, final double y, final double scrollX, final double scrollY) {{
      if (com.melonman106.vbvclient.VBVMouseTweaks.onMouseScrolled(this, x, y, scrollY)) {{
         return true;
      }}
      return super.mouseScrolled(x, y, scrollX, scrollY);
   }}

"""

SHULKER_SLOT_GUARD = (
    "         if (com.melonman106.vbvclient.VBVShulkerViewer.shouldPreview(this.slot, "
    "this.minecraft.options.keyShift.isDown())) {\n"
    "            return;\n"
    "         }\n"
)


def _apply_screen(root: Path) -> bool:
    screen = (
        root / "game" / "src" / "main" / "java" / "net" / "minecraft" / "client" / "gui"
        / "screens" / "inventory" / "AbstractContainerScreen.java"
    )
    if not screen.is_file():
        raise SystemExit(f"::error::AbstractContainerScreen.java is missing: {screen}")
    text = screen.read_text(encoding="utf-8")
    if MARKER in text:
        print("[VBV containers] AbstractContainerScreen hooks already present")
        return False

    # Helper block and the new mouseScrolled override, placed before the click-button mapping.
    button_anchor = "   private static int getContainerClickButton(final MouseButtonEvent event) {\n"
    text = _replace_once(text, button_anchor, SCREEN_HELPERS + button_anchor, "container helpers")

    # Mouse Tweaks click hook: runs after the screen's widgets saw the click. The screen never
    # returns early on the super result, so the hook records the drag start either way.
    text = _replace_once(
        text,
        "   public boolean mouseClicked(final MouseButtonEvent event, final boolean doubleClick) {\n"
        "      boolean mouseClickedResult = super.mouseClicked(event, doubleClick);\n",
        "   public boolean mouseClicked(final MouseButtonEvent event, final boolean doubleClick) {\n"
        "      boolean mouseClickedResult = super.mouseClicked(event, doubleClick);\n"
        "      com.melonman106.vbvclient.VBVMouseTweaks.onMouseClicked(this, event);\n",
        "mouseClicked",
    )

    # Mouse Tweaks drag hook: before the vanilla quick-craft drag logic.
    text = _replace_once(
        text,
        "   public boolean mouseDragged(final MouseButtonEvent event, final double dx, final double dy) {\n"
        "      SlotWidget slotWidget = this.getHoveredSlot();\n",
        "   public boolean mouseDragged(final MouseButtonEvent event, final double dx, final double dy) {\n"
        "      if (com.melonman106.vbvclient.VBVMouseTweaks.onMouseDragged(this, event)) {\n"
        "         return true;\n"
        "      }\n"
        "      SlotWidget slotWidget = this.getHoveredSlot();\n",
        "mouseDragged",
    )

    # Mouse Tweaks release hook: before the vanilla release click and drag clean-up.
    text = _replace_once(
        text,
        "   public boolean mouseReleased(final MouseButtonEvent event) {\n"
        "      SlotWidget slotWidget = this.getHoveredSlot();\n",
        "   public boolean mouseReleased(final MouseButtonEvent event) {\n"
        "      if (com.melonman106.vbvclient.VBVMouseTweaks.onMouseReleased(this, event)) {\n"
        "         return true;\n"
        "      }\n"
        "      SlotWidget slotWidget = this.getHoveredSlot();\n",
        "mouseReleased",
    )

    # Inventory Sorter key hook: after the text-box capture check, before the screen's own keys.
    text = _replace_once(
        text,
        "   public boolean keyPressed(final KeyEvent event) {\n"
        "      if (this.isInputCaptured()) {\n"
        "         return super.keyPressed(event);\n"
        "      }\n"
        "\n"
        "      boolean keyPressedResult = super.keyPressed(event);\n",
        "   public boolean keyPressed(final KeyEvent event) {\n"
        "      if (this.isInputCaptured()) {\n"
        "         return super.keyPressed(event);\n"
        "      }\n"
        "\n"
        "      if (com.melonman106.vbvclient.VBVInventorySorter.handleKey(this, event)) {\n"
        "         return true;\n"
        "      }\n"
        "      boolean keyPressedResult = super.keyPressed(event);\n",
        "keyPressed",
    )

    # Shift-hover shulker preview: drawn after the slots and the carried stack.
    text = _replace_once(
        text,
        "   @Override\n"
        "   public void extractRenderState(final GuiGraphicsExtractor graphics) {\n"
        "      this.extractContents(graphics);\n"
        "      this.extractCarriedItem(graphics);\n"
        "   }\n",
        "   @Override\n"
        "   public void extractRenderState(final GuiGraphicsExtractor graphics) {\n"
        "      this.extractContents(graphics);\n"
        "      this.extractCarriedItem(graphics);\n"
        f"      // {MARKER}: Shift-hover shulker box preview, drawn over the slots.\n"
        "      SlotWidget vbvHovered = this.vbvSlotWidgetAt(graphics.mouseX(), graphics.mouseY());\n"
        "      if (vbvHovered != null) {\n"
        "         com.melonman106.vbvclient.VBVShulkerViewer.render(graphics, vbvHovered.slot(),\n"
        "            graphics.mouseX(), graphics.mouseY(), this.minecraft.options.keyShift.isDown());\n"
        "      }\n"
        "   }\n",
        "extractRenderState",
    )

    screen.write_text(text, encoding="utf-8")
    print("[VBV containers] installed Mouse Tweaks, Inventory Sorter and shulker preview hooks in AbstractContainerScreen")
    return True


def _apply_slot_widget(root: Path) -> bool:
    widget = (
        root / "game" / "src" / "main" / "java" / "net" / "minecraft" / "client" / "gui"
        / "components" / "inventory" / "SlotWidget.java"
    )
    if not widget.is_file():
        raise SystemExit(f"::error::SlotWidget.java is missing: {widget}")
    text = widget.read_text(encoding="utf-8")
    if "VBVShulkerViewer.shouldPreview(this.slot" in text:
        print("[VBV containers] SlotWidget tooltip guard already present")
        return False
    anchor = (
        "   protected void extractTooltipForNextRenderPass(final GuiGraphicsExtractor graphics) {\n"
        "      if (this.slot.isActive() && (this.isHovered() || this.isFocused() && this.minecraft.getLastInputType().isKeyboard())) {\n"
    )
    text = _replace_once(text, anchor, anchor + SHULKER_SLOT_GUARD, "SlotWidget tooltip guard")
    widget.write_text(text, encoding="utf-8")
    print("[VBV containers] suppressed the vanilla slot tooltip while the shulker preview is showing")
    return True


def apply(root: Path) -> None:
    """Install the 26.4.1 container hooks in the generated project at root. Idempotent."""
    root = Path(root).resolve()
    if not root.is_dir():
        raise SystemExit(f"::error::Generated project directory is missing: {root}")
    if not is_26_4(root):
        print("[VBV containers] not a 26.4.1 project; no 26.4 container hooks installed")
        return
    _apply_screen(root)
    _apply_slot_widget(root)
    print("[VBV containers] 26.4.1 container hooks ready")


if __name__ == "__main__":
    import sys

    if len(sys.argv) < 2:
        raise SystemExit("::error::Generated Eaglercraft 26.4.1 project path was not supplied")
    apply(Path(sys.argv[1]))

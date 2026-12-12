#!/usr/bin/env python3
"""Hook the native Better Advancements and Enchantment Descriptions ports into the game.

Four small edits, each with an exact anchor:

1. `Gui.java` and `PauseScreen.java` open `VBVAdvancements.open(...)` instead of
   constructing the vanilla screen directly. The factory returns the vanilla screen
   when the Mods-page switch is off, so the fallback is real.
2. `ItemStack.addDetailsToTooltip` marks the stack whose tooltip is being built, so
   Enchantment Descriptions can honour its book and enchanting-table modes.
3. `ItemStack.getTooltipLines` adds the "Hold Shift" hint when the descriptions are
   hidden behind the key.
4. `ItemEnchantments.addToTooltip` adds one description line under each enchantment
   name, in both the tooltip-order loop and the remaining-enchantments loop.

Every anchor must match exactly once, and a second run is a no-op.
"""
from pathlib import Path
import sys

MARKER = "VBV_ENCHDESC"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

JAVA = Path(sys.argv[1]).resolve() / "game" / "src" / "main" / "java"


def read_source(relative):
    path = JAVA / relative
    if not path.is_file():
        raise SystemExit(f"::error::{relative} is missing")
    return path, path.read_text(encoding="utf-8")


def replace_once(text, old, new, relative, what):
    count = text.count(old)
    if count != 1:
        raise SystemExit(
            f"::error::{relative}: expected exactly one {what} anchor, found {count}"
        )
    return text.replace(old, new, 1)


# ---------------------------------------------------------------- screen opening --
gui_path, gui = read_source("net/minecraft/client/gui/Gui.java")
pause_path, pause = read_source("net/minecraft/client/gui/screens/PauseScreen.java")

gui_old = "new AdvancementsScreen(this.minecraft.player.connection.getAdvancements())"
gui_new = (
    "com.melonman106.vbvclient.VBVAdvancements.open("
    "this.minecraft.player.connection.getAdvancements(), null)"
)
pause_old = "new AdvancementsScreen(this.minecraft.player.connection.getAdvancements(), this)"
pause_new = (
    "com.melonman106.vbvclient.VBVAdvancements.open("
    "this.minecraft.player.connection.getAdvancements(), this)"
)

if "com.melonman106.vbvclient.VBVAdvancements.open(" in gui:
    print("[VBV advancements] Gui open hook already present")
else:
    gui = replace_once(gui, gui_old, gui_new, "Gui.java", "advancements screen")
    gui_path.write_text(gui, encoding="utf-8")
    print("[VBV advancements] Gui opens the native advancement screen")

if "com.melonman106.vbvclient.VBVAdvancements.open(" in pause:
    print("[VBV advancements] PauseScreen open hook already present")
else:
    pause = replace_once(pause, pause_old, pause_new, "PauseScreen.java",
                         "advancements screen")
    pause_path.write_text(pause, encoding="utf-8")
    print("[VBV advancements] PauseScreen opens the native advancement screen")

# ---------------------------------------------------------------- item stack -----
stack_path, stack = read_source("net/minecraft/world/item/ItemStack.java")

if MARKER + "_STACK" in stack:
    print("[VBV enchdesc] ItemStack stack-context hook already present")
else:
    stack_anchor = (
        "      this.addToTooltip(DataComponents.STORED_ENCHANTMENTS, context, display, builder, tooltipFlag);\n"
        "      this.addToTooltip(DataComponents.ENCHANTMENTS, context, display, builder, tooltipFlag);\n"
    )
    stack_new = (
        "      // VBV_ENCHDESC_STACK: the descriptions need the stack to honour book and table modes.\n"
        "      com.melonman106.vbvclient.VBVEnchantDescriptions.setCurrentStack(this);\n"
        + stack_anchor
        + "      com.melonman106.vbvclient.VBVEnchantDescriptions.clearCurrentStack();\n"
    )
    stack = replace_once(stack, stack_anchor, stack_new, "ItemStack.java",
                         "enchantment tooltip components")
    stack_path.write_text(stack, encoding="utf-8")
    print("[VBV enchdesc] ItemStack marks the stack while its enchantment lines are built")

if MARKER + "_HINT" in stack:
    print("[VBV enchdesc] ItemStack Shift-hint hook already present")
else:
    hint_anchor = (
        "         this.addDetailsToTooltip(context, display, player, tooltipFlag, lines::add);\n"
        "         return lines;\n"
    )
    hint_new = (
        "         this.addDetailsToTooltip(context, display, player, tooltipFlag, lines::add);\n"
        "         // VBV_ENCHDESC_HINT: tells the player how to reveal hidden descriptions.\n"
        "         com.melonman106.vbvclient.VBVEnchantDescriptions.appendHint(this, lines);\n"
        "         return lines;\n"
    )
    stack = replace_once(stack, hint_anchor, hint_new, "ItemStack.java",
                         "tooltip return")
    stack_path.write_text(stack, encoding="utf-8")
    print("[VBV enchdesc] ItemStack adds the Shift hint at the end of the tooltip")

# ---------------------------------------------------------------- enchantments ---
ench_path, ench = read_source(
    "net/minecraft/world/item/enchantment/ItemEnchantments.java"
)

# Each loop is patched and checked on its own, so a partial earlier run can be completed.
changed = False
first_hook = (
    "com.melonman106.vbvclient.VBVEnchantDescriptions."
    "appendDescription(enchantment, level, consumer);"
)
if first_hook in ench:
    print("[VBV enchdesc] ItemEnchantments tooltip-order hook already present")
else:
    first = "            consumer.accept(Enchantment.getFullname(enchantment, level));\n"
    first_new = (
        first
        + "            // VBV_ENCHDESC_ITEM: one description line directly under the name.\n"
        + "            " + first_hook + "\n"
    )
    ench = replace_once(ench, first, first_new, "ItemEnchantments.java",
                        "tooltip-order enchantment line")
    changed = True

second_hook = (
    "com.melonman106.vbvclient.VBVEnchantDescriptions."
    "appendDescription(enchantment, entry.getIntValue(), consumer);"
)
if second_hook in ench:
    print("[VBV enchdesc] ItemEnchantments remaining-enchantment hook already present")
else:
    second = (
        "            consumer.accept(Enchantment.getFullname((Holder<Enchantment>)entry.getKey(), entry.getIntValue()));\n"
    )
    second_new = (
        second
        + "            // VBV_ENCHDESC_SECOND: the same line for an enchantment outside the tooltip order.\n"
        + "            " + second_hook + "\n"
    )
    ench = replace_once(ench, second, second_new, "ItemEnchantments.java",
                        "remaining-enchantment line")
    changed = True

if changed:
    ench_path.write_text(ench, encoding="utf-8")
    print("[VBV enchdesc] ItemEnchantments adds a description under every enchantment name")

print("[VBV advancements] and [VBV enchdesc] hooks complete")

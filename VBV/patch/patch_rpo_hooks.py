#!/usr/bin/env python3
"""Wire Respackopts support (resource-pack options) into the generated Eagler 26.2 sources.

Two small edits, both additions:

* Pack.open(): the resources a pack opens are passed through RpoPacks.wrap. A pack without a respackopts.json5 at its
  root comes back exactly as it was, so packs that do not use options are never touched; a pack with one is served
  through its .rpo rules (files left out or replaced, ${placeholders} filled in).
* PackSelectionScreen.init(): a "Pack options" button in the footer, between "Import Pack..." and "Done", opens the
  list of packs that have options. The anchor is the Done button line, which the Modrinth-button patch also inserts
  in front of without changing, so the two edits do not interfere whichever runs first.

Each edit has its own exact marker, so a re-run never applies one twice. Fail closed: every anchor must match exactly
once, and nothing is written unless all of them do.
"""
from pathlib import Path
import sys

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

JAVA = Path(sys.argv[1]).resolve() / "game" / "src" / "main" / "java"
RPO = "com.melonman106.vbvclient.rpo"
VBV = "com.melonman106.vbvclient"

EDITS = [
    (
        "net/minecraft/server/packs/repository/Pack.java",
        "open",
        "// VBV_RPO_HOOK: open",
        "      return this.resources.openFull(this.location, this.metadata);\n",
        "      // VBV_RPO_HOOK: open\n"
        f"      return {RPO}.RpoPacks.wrap(this.resources.openFull(this.location, this.metadata));\n",
    ),
    (
        "net/minecraft/client/gui/screens/packs/PackSelectionScreen.java",
        "button",
        "// VBV_RPO_HOOK: button",
        "      this.doneButton = footer.addChild(Button.builder(CommonComponents.GUI_DONE, button -> this.onClose()).build());\n",
        "      // VBV_RPO_HOOK: button\n"
        f"      footer.addChild(Button.builder(Component.literal(\"Pack options\"), button -> {VBV}.VBVNav.open(new {VBV}.VBVRpoPackListScreen(this)))\n"
        "         .width(80)\n"
        "         .tooltip(Tooltip.create(Component.literal(\"Options of resource packs that come with them (Respackopts)\")))\n"
        "         .build());\n"
        "      this.doneButton = footer.addChild(Button.builder(CommonComponents.GUI_DONE, button -> this.onClose()).build());\n",
    ),
]

# Validate and stage every edit before writing any file.
staged = {}
for rel, label, marker, anchor, replacement in EDITS:
    path = JAVA / rel
    if not path.is_file():
        raise SystemExit(f"::error::{rel} is missing")

    text = staged.get(path)
    if text is None:
        text = path.read_text(encoding="utf-8")

    if (marker + "\n") in text:
        staged[path] = text
        continue

    count = text.count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::VBV Respackopts hook '{label}' anchor matched {count} time(s) "
            f"in {rel}; expected exactly 1"
        )

    staged[path] = text.replace(anchor, replacement, 1)

changed = []
for path, text in staged.items():
    if text != path.read_text(encoding="utf-8"):
        changed.append(path)

for path in changed:
    path.write_text(staged[path], encoding="utf-8")

print(
    f"[VBV rpo] verified {len(EDITS)} distinct hooks "
    f"({len(changed)} file(s) updated)"
)

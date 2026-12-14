#!/usr/bin/env python3
"""Let the VBV launcher feed downloaded packs into Eagler's own pack importer.

PackSelectionScreen.importBrowserPack(FileChooserResult) already does everything the
"Import Pack..." button does: ZIP validation, unpacking into the browser filesystem,
the OptiFine/CIT compatibility indexes, progress text, error toasts and the re-scan
of the pack list.

The hook hands a queued pack to that method from tick(). It does not mark the pack
installed there: importBrowserPack starts a background import and returns, so a
missing pack.mcmeta or a storage error would otherwise be recorded as success and
the launcher would delete the only stored copy. The screen's finish and fail methods
report the real result instead.
"""
from pathlib import Path
import re
import sys

MARKER = "VBV_MODRINTH_PACK_INSTALL"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

generated_root = Path(sys.argv[1]).resolve()
screen = (generated_root / "game" / "src" / "main" / "java" / "net/minecraft/client/gui/screens/packs/PackSelectionScreen.java")
installer = generated_root / "game" / "src" / "main" / "java" / "com/melonman106/vbvclient/VBVPackInstaller.java"

for required in (screen, installer):
    if not required.is_file():
        raise SystemExit(f"::error::Required pack-installer source is missing: {required}")

text = screen.read_text(encoding="utf-8")
if MARKER in text:
    print("[VBV pack installer] hook already present")
    raise SystemExit(0)

anchor = "   @Override\n   public void tick() {\n"
if text.count(anchor) != 1:
    raise SystemExit(
        f"::error::PackSelectionScreen.tick() anchor matched {text.count(anchor)} time(s); expected exactly 1"
    )
if "private void importBrowserPack(final FileChooserResult result)" not in text:
    raise SystemExit("::error::PackSelectionScreen.importBrowserPack(FileChooserResult) was not found")

finish = re.search(r"(?:void|boolean)\s+finishBrowserOperation\s*\([^)]*\)\s*\{", text)
if finish is None:
    finish = re.search(r"(?:void|boolean)\s+tryFinishBrowserImportDiscovery\s*\([^)]*\)\s*\{", text)
if finish is None:
    raise SystemExit("::error::PackSelectionScreen has no finishBrowserOperation or tryFinishBrowserImportDiscovery method")
fail = re.search(r"(?:void|boolean)\s+failBrowserOperation\s*\([^)]*\)\s*\{", text)
if fail is None:
    raise SystemExit("::error::PackSelectionScreen has no failBrowserOperation method")

hook = (
    anchor
    + f"      // {MARKER}: import a pack the VBV launcher downloaded. The finish/fail\n"
    + "      // methods below mark it only after the game reports the real result.\n"
    + "      if (!this.browserImportInProgress && com.melonman106.vbvclient.VBVPackInstaller.hasPending()) {\n"
    + "         FileChooserResult vbvQueuedPack = com.melonman106.vbvclient.VBVPackInstaller.takePending();\n"
    + "         if (vbvQueuedPack != null) {\n"
    + "            com.melonman106.vbvclient.VBVPackInstaller.beginLauncherImport(vbvQueuedPack.fileName);\n"
    + "            this.importBrowserPack(vbvQueuedPack);\n"
    + "            if (!this.browserImportInProgress) {\n"
    + "               com.melonman106.vbvclient.VBVPackInstaller.failLauncherImport(\"The game did not start the pack import.\");\n"
    + "            }\n"
    + "         }\n"
    + "      }\n"
)
finish_hook = "\n      com.melonman106.vbvclient.VBVPackInstaller.finishLauncherImport();"
fail_hook = '\n      com.melonman106.vbvclient.VBVPackInstaller.failLauncherImport("The game could not import the pack.");'
# Apply the later edit first so the earlier match offset stays valid. Do this before
# the tick hook is inserted: that insertion shifts every offset below it.
for position, addition in sorted(((finish.end(), finish_hook), (fail.end(), fail_hook)), reverse=True):
    text = text[:position] + addition + text[position:]

text = text.replace(anchor, hook, 1)

screen.write_text(text, encoding="utf-8")
print("[VBV pack installer] PackSelectionScreen now imports queued packs and reports the real result")

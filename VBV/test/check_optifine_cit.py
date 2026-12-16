#!/usr/bin/env python3
"""Check that the OptiFine entry controls CIT, emissive textures, CEM and CTM.

CIT and emissive textures have their own switches on the OptiFine page. This test makes sure the
OptiFine master switch in the Mods screen and pre-game launcher reads and changes every switchable
OptiFine feature, and that the launcher text, documentation and build hook checks mention CIT.
"""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[2]


def read(rel):
    return (ROOT / rel).read_text(encoding="utf-8")


failures = []


def check(name, condition, detail=""):
    if condition:
        print(f"  ok  {name}")
    else:
        failures.append(name)
        print(f"  FAIL {name}{': ' + detail if detail else ''}")


print("OptiFine CIT integration")
optifine = read("VBV/src/main/java/com/melonman106/vbvclient/VBVOptifine.java")
for token in ("VBVCem.isEnabled()", "VBVCtm.isEnabled()", "VBVEmissive.isEnabled()", "VBVCit.isEnabled()"):
    check(f"OptiFine group reads {token}", token in optifine)
for token in ("VBVCem.setEnabled(enabled)", "VBVCtm.setEnabled(enabled)", "VBVEmissive.restoreEnabled(enabled)", "VBVCit.setEnabled(enabled)"):
    check(f"OptiFine group sets {token}", token in optifine)
check("OptiFine group does not directly write config", "writeString" not in optifine and "saveAll" not in optifine)

toggles = read("VBV/src/main/java/com/melonman106/vbvclient/VBVModToggles.java")
enabled_match = re.search(r'case "vbv-optifine":\s*return ([^;]+);', toggles, re.S)
check("OptiFine master reads the group state", bool(enabled_match) and "VBVOptifine.isEnabled()" in enabled_match.group(1))
set_start = toggles.index("public static void setEnabled(String id, boolean enabled, boolean save)")
set_match = re.search(r'case "vbv-optifine":(.*?)break;', toggles[set_start:], re.S)
check("OptiFine master sets the group state", bool(set_match) and "VBVOptifine.setEnabled(enabled)" in set_match.group(1))

screen = read("VBV/src/main/java/com/melonman106/vbvclient/VBVOptifineScreen.java")
check("OptiFine page has the CIT button", "VBVCit.toggle();" in screen and "Custom Item Textures (CIT)" in screen)
check("OptiFine page has the emissive button", "VBVEmissive.toggle();" in screen and "Emissive Textures" in screen)
check("OptiFine page reloads after CIT or emissive changes", "wasCit" in screen and "wasEmissive" in screen and "reloadResourcePacks" in screen)
mods_screen = read("VBV/src/main/java/com/melonman106/vbvclient/VBVModsScreen.java")
check("Mods screen reloads packs after toggling OptiFine", '"vbv-optifine".equals(selected.id())' in mods_screen and "bundledPack || optifine" in mods_screen)

launcher = read("VBV/patch/pregame_launcher.html")
launcher_entry = re.search(r'\{ id: "vbv-optifine",[^\n]*\}', launcher)
check("launcher OptiFine description names CIT", bool(launcher_entry) and "CIT" in launcher_entry.group(0), launcher_entry.group(0) if launcher_entry else "")

apply_script = read("VBV/patch/apply_vbv_patch.py")
check("CIT patch is in the patch list", '"patch_cit.py"' in apply_script)
check("CIT patch runs during injection", 'PATCH_DIR / "patch_cit.py"' in apply_script)
check("emissive patch is in the patch list", '"patch_emissive.py"' in apply_script)

workflow = read(".github/workflows/02-compile-eagler-vbv.yml")
for marker in (
    '("net/minecraft/client/renderer/item/ItemModelResolver.java", "VBV_CIT")',
    '("net/minecraft/client/renderer/item/ItemStackRenderState.java", "VBV_CIT")',
    '("net/minecraft/client/resources/model/ModelManager.java", "VBV_CIT")',
    '("net/minecraft/client/renderer/rendertype/RenderType.java", "VBV_EMISSIVE")',
    '("net/minecraft/client/renderer/SubmitNodeCollection.java", "VBV_EMISSIVE")',
    '("net/minecraft/client/renderer/entity/EntityRenderDispatcher.java", "VBV_EMISSIVE")',
):
    check(f"workflow checks {marker}", marker in workflow)
check("workflow runs this test", "python3 VBV/test/check_optifine_cit.py" in workflow)

readme = read("README.md")
check("README lists CIT as supported", "Custom Item Textures (CIT)" in readme and "### Emissive textures and Custom Item Textures (CIT)" in readme)
check("README no longer says CIT is unsupported", "CIT and most other non-model OptiFine features" not in readme)
check("README limits master switch to switchable features", "all switchable OptiFine features" in readme)
vbv_readme = read("VBV/README.md")
check("VBV README documents CIT", "## Custom item textures (OptiFine CIT)" in vbv_readme)

if failures:
    print(f"{len(failures)} check(s) failed")
    raise SystemExit(1)
print("all checks passed")

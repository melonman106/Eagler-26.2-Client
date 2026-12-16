#!/usr/bin/env python3
"""Check the pack-repository priority patch and its layering rules.

The patch must call the single VBVPackPriority helper, keep the patch idempotent, and the helper
must put ordinary resource packs after VBV's bundled and imported-mod packs while leaving the base
vanilla pack first and repositories without VBV packs unchanged.
"""
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PATCH = ROOT / "VBV" / "patch" / "patch_embedded_packs.py"
HELPER = ROOT / "VBV" / "src" / "main" / "java" / "com" / "melonman106" / "vbvclient" / "VBVPackPriority.java"
EMBED_SOURCE = ROOT / "VBV" / "src" / "main" / "java" / "com" / "melonman106" / "vbvclient" / "VBVEmbeddedPackSource.java"
MOD_SOURCE = ROOT / "VBV" / "src" / "main" / "java" / "com" / "melonman106" / "vbvclient" / "mods" / "ModPackSource.java"

failures = []


def check(name, condition, detail=""):
    if condition:
        print(f"  ok  {name}")
    else:
        failures.append(name)
        print(f"  FAIL {name}{': ' + detail if detail else ''}")


def enforce(selected):
    """Mirror VBVPackPriority.enforce for repository-order checks."""
    if not any(pack.id.startswith(("vbvpack/", "vbvuser_mods/")) for pack in selected):
        return list(selected)
    vanilla = [pack for pack in selected if pack.id == "vanilla"]
    vbv = sorted((pack for pack in selected if pack.id != "vanilla" and pack.id.startswith(("vbvpack/", "vbvuser_mods/"))), key=lambda p: p.id)
    ordinary = [pack for pack in selected if pack.id != "vanilla" and not pack.id.startswith(("vbvpack/", "vbvuser_mods/"))]
    return vanilla + vbv + ordinary


@dataclass(frozen=True)
class Pack:
    id: str
    required: bool
    fixed: bool
    pos: str


def opposite(pos):
    return "BOTTOM" if pos == "TOP" else "TOP"


def insert(selected, pack, position, reverse=True):
    """Mirror pinned Pack.Position.insert."""
    self_pos = opposite(position) if reverse else position
    if self_pos == "BOTTOM":
        index = 0
        while index < len(selected) and selected[index].fixed and selected[index].pos == position:
            index += 1
        selected.insert(index, pack)
    else:
        index = len(selected) - 1
        while index >= 0:
            if not selected[index].fixed or selected[index].pos != position:
                break
            index -= 1
        selected.insert(index + 1, pack)


def rebuild(available, selected_names, patched=True):
    selected = [available[name] for name in selected_names if name in available]
    for name in sorted(available):
        pack = available[name]
        if pack.required and pack not in selected:
            insert(selected, pack, pack.pos, False)
    return enforce(selected) if patched else selected


print("PackRepository priority patch")
patch_text = PATCH.read_text(encoding="utf-8")
helper_text = HELPER.read_text(encoding="utf-8")
embed_text = EMBED_SOURCE.read_text(encoding="utf-8")
mod_text = MOD_SOURCE.read_text(encoding="utf-8")
check("patch calls VBVPackPriority.enforce", "VBVPackPriority.enforce(selectedAndPresent);" in patch_text)
check("patch has the hook marker", "VBV_PACK_PRIORITY" in patch_text)
check("patch is guarded as idempotent", "if marker in text:" in patch_text)
check("visibility filter uses shared prefix constant", "VBVEmbeddedPackSource.ID_PREFIX" in patch_text)
check("helper uses embedded-pack prefix constant", "VBVEmbeddedPackSource.ID_PREFIX" in helper_text)
check("helper uses imported-mod prefix constant", "ModPackSource.ID_PREFIX" in helper_text)
check("helper does not hardcode VBV prefixes", '"vbvpack/"' not in helper_text and '"vbvuser_mods/"' not in helper_text)
check("embedded source keeps prefix", 'ID_PREFIX = "vbvpack/"' in embed_text)
check("mod source keeps prefix", 'ID_PREFIX = "vbvuser_mods/"' in mod_text)
check("helper sorts VBV packs by rank id", "vbvPacks.sort(Comparator.comparing(Pack::getId))" in helper_text)

available = {
    "eagler_mod_resources": Pack("eagler_mod_resources", True, False, "BOTTOM"),
    "vanilla": Pack("vanilla", True, False, "BOTTOM"),
    "vbvpack/000-dark": Pack("vbvpack/000-dark", True, True, "BOTTOM"),
    "vbvpack/001-tweaks": Pack("vbvpack/001-tweaks", True, True, "BOTTOM"),
    "vbvuser_mods/0000-mod": Pack("vbvuser_mods/0000-mod", True, True, "BOTTOM"),
    "file/small-tools": Pack("file/small-tools", False, False, "TOP"),
    "file/extra": Pack("file/extra", False, False, "TOP"),
    "programmer_art": Pack("programmer_art", False, False, "TOP"),
    "server/pack": Pack("server/pack", True, True, "TOP"),
}

ids = [pack.id for pack in rebuild(available, [])]
check("default stack is vanilla, VBV, ordinary", ids == ["vanilla", "vbvpack/000-dark", "vbvpack/001-tweaks", "vbvuser_mods/0000-mod", "eagler_mod_resources", "server/pack"], str(ids))
check("VBV packs sit above base vanilla", ids.index("vanilla") < min(ids.index("vbvpack/000-dark"), ids.index("vbvpack/001-tweaks"), ids.index("vbvuser_mods/0000-mod")), str(ids))
check("Eagler mod resources sit above imported mods", ids.index("eagler_mod_resources") > ids.index("vbvuser_mods/0000-mod"), str(ids))

ids = [pack.id for pack in rebuild(available, ["file/small-tools"])]
check("Small Tools is above all VBV packs", ids.index("file/small-tools") > max(i for i, x in enumerate(ids) if x.startswith(("vbvpack/", "vbvuser_mods/"))), str(ids))
check("Small Tools layers above base vanilla", ids.index("file/small-tools") > ids.index("vanilla"), str(ids))

ids = [pack.id for pack in rebuild(available, ["vanilla", "vbvpack/001-tweaks", "vbvpack/000-dark", "vbvuser_mods/0000-mod", "file/small-tools", "file/extra"])]
check("VBV ranks restore after the partition", ids[1:4] == ["vbvpack/000-dark", "vbvpack/001-tweaks", "vbvuser_mods/0000-mod"], str(ids))
check("ordinary pack order stays stable", ids[4:7] == ["eagler_mod_resources", "file/small-tools", "file/extra"], str(ids))

ids = [pack.id for pack in rebuild(available, ["file/extra", "file/small-tools"])]
check("user packs keep their chosen priority", ids[5:7] == ["file/extra", "file/small-tools"], str(ids))

ids = [pack.id for pack in rebuild(available, [], patched=False)]
check("pinned rebuild puts VBV fixed-bottom packs below vanilla before patch", max(ids.index("vbvpack/000-dark"), ids.index("vbvpack/001-tweaks"), ids.index("vbvuser_mods/0000-mod")) < ids.index("vanilla"), str(ids))

data_available = {
    "vanilla": Pack("vanilla", True, False, "BOTTOM"),
    "file/my_data": Pack("file/my_data", False, False, "TOP"),
}
ids = [pack.id for pack in enforce(list(data_available.values()))]
check("repositories without VBV packs are untouched", ids == ["vanilla", "file/my_data"], str(ids))

if failures:
    print(f"{len(failures)} check(s) failed")
    raise SystemExit(1)
print("all checks passed")

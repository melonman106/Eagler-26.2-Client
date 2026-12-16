#!/usr/bin/env python3
"""Check the shield item-model orientation fixer and build gate.

The vanilla shield item definition puts its 180 degree flip on the outer condition wrapper, so
the shared walk must accept an inherited flip. Bundled pack definitions that drop the flip must
be repaired, and identity or translation-only transforms must not pass as a shield flip.
"""
import importlib.util
import json
import pathlib
import zipfile

ROOT = pathlib.Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location(
    "vbv_pack_json_merge", ROOT / "VBV" / "patch" / "pack_json_merge.py"
)
MERGE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MERGE)

failures = []


def check(name, condition, detail=""):
    if condition:
        print(f"  ok  {name}")
    else:
        failures.append(name)
        print(f"  FAIL {name}{': ' + detail if detail else ''}")


def shield_special():
    return {
        "type": "minecraft:special",
        "base": "minecraft:item/shield",
        "model": {"type": "minecraft:shield"},
    }


def shield_definition_valid(definition):
    for node, inherited in MERGE.vbv_shield_specials(definition):
        if not inherited and not MERGE.vbv_shield_transform_is_flip(node.get("transformation")):
            return False
    return True


flip = MERGE.vbv_shield_flip_transformation()
check("canonical vanilla flip is recognized", MERGE.vbv_shield_transform_is_flip(flip))
check(
    "equivalent 180 degree X quaternion is recognized",
    MERGE.vbv_shield_transform_is_flip({"left_rotation": [1, 0, 0, 0]}),
)
check(
    "identity transform is not a flip",
    not MERGE.vbv_shield_transform_is_flip({"left_rotation": [0, 0, 0, 1], "scale": [1, 1, 1]}),
)
check(
    "translation-only transform is not a flip",
    not MERGE.vbv_shield_transform_is_flip({"translation": [0, 1, 0], "scale": [1, 1, 1]}),
)

vanilla = {
    "model": {
        "type": "minecraft:condition",
        "property": "minecraft:using_item",
        "on_true": shield_special(),
        "on_false": shield_special(),
        "transformation": flip,
    }
}
check("vanilla condition wrapper flip is inherited by shield specials", shield_definition_valid(vanilla))
check("vanilla definition is not rewritten", MERGE.vbv_orient_special_shields(vanilla) == 0)

bare = {"model": shield_special()}
check("unrotated shield special is rejected", not shield_definition_valid(bare))
check("unrotated shield special is repaired", MERGE.vbv_orient_special_shields(bare) == 1)
check("repaired shield special passes the gate", shield_definition_valid(bare))

identity_wrapper = {
    "model": {
        "type": "minecraft:condition",
        "property": "minecraft:using_item",
        "on_true": shield_special(),
        "on_false": shield_special(),
        "transformation": {"scale": [1, 1, 1]},
    }
}
check("identity wrapper is rejected by the gate", not shield_definition_valid(identity_wrapper))
check("identity wrapper gets a flip on its shield specials", MERGE.vbv_orient_special_shields(identity_wrapper) == 2)
check("repaired identity wrapper passes the gate", shield_definition_valid(identity_wrapper))

packs = sorted((ROOT / "ModsPack").glob("Enchantment_Outlines*.zip"))
check("Enchantment Outlines pack is present", bool(packs))
if packs:
    with zipfile.ZipFile(packs[0]) as zf:
        for name in (
            "assets/minecraft/items/shield.json",
            "assets/minecraft/items/shield_by_side.json",
            "assets/minecraft/items/vanilla_shield.json",
        ):
            raw = zf.read(name)
            definition = json.loads(raw.decode("utf-8-sig"))
            check(f"{name} starts without a complete shield flip", not shield_definition_valid(definition))
            repaired = MERGE.vbv_orient_shield_item_definition(raw, "check " + name)
            check(f"{name} is repaired", repaired is not None)
            if repaired is not None:
                check(
                    f"{name} passes the gate after repair",
                    shield_definition_valid(json.loads(repaired.decode("utf-8"))),
                )
        vt_shield = json.loads(zf.read("assets/minecraft/items/vt_shield.json").decode("utf-8-sig"))
        check("vt_shield already has the flip and is left unchanged", shield_definition_valid(vt_shield))
        check(
            "vt_shield is not rewritten",
            MERGE.vbv_orient_shield_item_definition(
                zf.read("assets/minecraft/items/vt_shield.json"), "check vt_shield"
            ) is None,
        )

workflow = (ROOT / ".github" / "workflows" / "02-compile-eagler-vbv.yml").read_text(encoding="utf-8")
check("workflow runs this test", "python3 VBV/test/check_shield_models.py" in workflow)
check(
    "workflow PYMODEL uses the shared shield validator",
    "merge.vbv_shield_specials" in workflow and "merge.vbv_shield_transform_is_flip" in workflow,
)
check(
    "workflow PYMODEL checks bundled pack item definitions",
    "*/assets/minecraft/items/*.json" in workflow,
)

if failures:
    raise SystemExit(f"{len(failures)} shield model check(s) failed: " + ", ".join(failures))
print("all checks passed")

#!/usr/bin/env python3
"""Install the native ShieldStatus rendering hooks into the pinned 26.2 workspace."""
from pathlib import Path
import sys

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")
ROOT = Path(sys.argv[1]).resolve()
GAME = ROOT / "game" / "src" / "main" / "java"


def source(relative):
    path = GAME / relative
    if not path.is_file():
        raise SystemExit(f"::error::ShieldStatus hook target is missing: {relative}")
    return path, path.read_text(encoding="utf-8")


def write(path, text, label):
    path.write_text(text, encoding="utf-8")
    print(f"[VBV ShieldStatus] {label}")


def replace_once(text, old, new, label):
    if text.count(old) != 1:
        raise SystemExit(f"::error::ShieldStatus anchor matched {text.count(old)} time(s) for {label}; expected 1")
    return text.replace(old, new, 1)


# ShieldSpecialRenderer constructor: capture the baked shield model and sprite getter.
path, text = source("net/minecraft/client/renderer/special/ShieldSpecialRenderer.java")
if "VBV_SHIELD_STATUS_SUBMITTER" not in text:
    old = (
        "   public ShieldSpecialRenderer(final SpriteGetter sprites, final ShieldModel model) {\n"
        "      this.sprites = sprites;\n"
    )
    new = (
        "   public ShieldSpecialRenderer(final SpriteGetter sprites, final ShieldModel model) {\n"
        "      // VBV_SHIELD_STATUS_SUBMITTER\n"
        "      com.melonman106.vbvclient.VBVShieldStatus.setupShieldSpecialSubmitter(model, sprites);\n"
        "      this.sprites = sprites;\n"
    )
    text = replace_once(text, old, new, "ShieldSpecialRenderer constructor")
write(path, text, "ShieldSpecialRenderer submitter hook installed")

# ItemStackRenderState.LayerRenderState.submit: redirect shield special rendering to the tinted submitter.
path, text = source("net/minecraft/client/renderer/item/ItemStackRenderState.java")
if "VBV_SHIELD_STATUS_REDIRECT" not in text:
    old = (
        "         if (this.specialRenderer != null) {\n"
        "            this.specialRenderer\n"
        "               .submit(\n"
    )
    new = (
        "         if (this.specialRenderer != null) {\n"
        "            // VBV_SHIELD_STATUS_REDIRECT\n"
        "            if (com.melonman106.vbvclient.VBVShieldStatus.redirectShieldSubmit(\n"
        "                  ItemStackRenderState.this.displayContext, this.specialRenderer, this.argumentForSpecialRendering,\n"
        "                  poseStack, submitNodeCollector, lightCoords, overlayCoords,\n"
        "                  this.foilType != ItemStackRenderState.FoilType.NONE)) {\n"
        "               poseStack.popPose();\n"
        "               return;\n"
        "            }\n"
        "            this.specialRenderer\n"
        "               .submit(\n"
    )
    text = replace_once(text, old, new, "LayerRenderState.submit")
write(path, text, "ItemStackRenderState shield renderer redirect installed")

# GuiRenderer.prepareItemElements: keep animated shields from being baked into the static GUI atlas.
path, text = source("net/minecraft/client/gui/render/GuiRenderer.java")
if "VBV_SHIELD_STATUS_ANIMATE" not in text:
    old = "               GuiItemAtlas.SlotView slotView = itemAtlas.getOrUpdate(itemState.itemStackRenderState());\n"
    new = (
        "               // VBV_SHIELD_STATUS_ANIMATE\n"
        "               com.melonman106.vbvclient.VBVShieldStatus.animateShieldItem(itemState.itemStackRenderState());\n"
        + old
    )
    text = replace_once(text, old, new, "GuiRenderer.prepareItemElements")
write(path, text, "GuiRenderer animated shield hook installed")

# PlayerItemInHandLayer: remember which player's shield is being rendered.
path, text = source("net/minecraft/client/renderer/entity/layers/PlayerItemInHandLayer.java")
if "VBV_SHIELD_STATUS_FOCUS" not in text:
    old = "            super.submitArmWithItem(state, item, itemStack, arm, poseStack, submitNodeCollector, lightCoords);\n"
    new = (
        "            // VBV_SHIELD_STATUS_FOCUS\n"
        "            com.melonman106.vbvclient.VBVShieldStatus.setFocusedPlayerFromEntity(state.id);\n"
        + old
    )
    text = replace_once(text, old, new, "PlayerItemInHandLayer.submitArmWithItem")
write(path, text, "PlayerItemInHandLayer focused-player hook installed")

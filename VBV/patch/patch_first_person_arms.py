#!/usr/bin/env python3
"""Add the native Eagler first-person arm and Actually 3D Stuff pose adapter.

26.2 renders the held item and arm in ``ItemInHandRenderer``.
26.4.1 renders them as submit nodes in ``FirstPersonHandsAndItemsRenderer``.
"""
from pathlib import Path
import sys

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

generated_root = Path(sys.argv[1]).resolve()
java_root = generated_root / "game" / "src" / "main" / "java"
helper = java_root / "com/melonman106/vbvclient/VBVFirstPersonAnimations.java"
pose_adapter = java_root / "com/melonman106/vbvclient/Actually3DStuffCompat.java"

if not helper.is_file():
    raise SystemExit(f"::error::Required first-person source is missing: {helper}")
if not pose_adapter.is_file():
    raise SystemExit(f"::error::Required first-person source is missing: {pose_adapter}")

helper_text = helper.read_text(encoding="utf-8")
adapter_text = pose_adapter.read_text(encoding="utf-8")
if "public static boolean isEnabled()" not in helper_text:
    raise SystemExit("::error::VBVFirstPersonAnimations.isEnabled is missing")
if "public static void apply(" not in adapter_text:
    raise SystemExit("::error::Actually3DStuffCompat.apply is missing")

marker = "VBV_FIRST_PERSON_HELD_ARM"


def patch_26_2(renderer):
    text = renderer.read_text(encoding="utf-8")
    hook = """poseStack.pushPose();
         // VBV_FIRST_PERSON_ITEM_OFFSET: nudge the hand/item pair up and toward the camera
         // (user-tunable in the First-Person Animations config; positive Z = closer to the camera).
         if (com.melonman106.vbvclient.VBVFirstPersonAnimations.isEnabled() && !itemStack.isEmpty() && !itemStack.has(DataComponents.MAP_ID)) {
            float vbvHandSide = arm == HumanoidArm.RIGHT ? 1.0F : -1.0F;
            poseStack.translate(vbvHandSide * com.melonman106.vbvclient.VBVFirstPersonAnimations.blocksX(), com.melonman106.vbvclient.VBVFirstPersonAnimations.blocksY(), com.melonman106.vbvclient.VBVFirstPersonAnimations.blocksZ());
            // Actually 3D Stuff's Hold My Items Lua pose layer, ported to native Java.
            com.melonman106.vbvclient.Actually3DStuffCompat.apply(
               poseStack, itemStack, player, hand == InteractionHand.MAIN_HAND, frameInterp
            );
         }
         // VBV_FIRST_PERSON_HELD_ARM: keep the skin arm attached to the item.
         // Vanilla renderPlayerArm already animates attacks; eating and drinking
         // retain the native use transform applied below.
         if (com.melonman106.vbvclient.VBVFirstPersonAnimations.isEnabled()
               && !itemStack.isEmpty()
               && !itemStack.has(DataComponents.MAP_ID)
               && !player.isInvisible()) {
            poseStack.pushPose();
            if (player.isUsingItem() && player.getUseItemRemainingTicks() > 0
                  && player.getUsedItemHand() == hand
                  && (itemStack.getUseAnimation() == ItemUseAnimation.EAT
                      || itemStack.getUseAnimation() == ItemUseAnimation.DRINK)) {
               this.applyEatTransform(poseStack, frameInterp, arm, itemStack, player);
               this.applyItemArmTransform(poseStack, arm, inverseArmHeight);
            }
            this.renderPlayerArm(poseStack, submitNodeCollector, lightCoords, inverseArmHeight, attack, arm);
            poseStack.popPose();
         }

         if (itemStack.isEmpty()) {"""

    if marker in text:
        if text.count(marker) != 1:
            raise SystemExit("::error::Duplicate first-person arm markers found")
        if "Actually3DStuffCompat.apply(" not in text:
            raise SystemExit("::error::Existing arm hook lacks the Actually 3D Stuff adapter")
        print("[VBV first-person] Existing arm and Actually 3D Stuff hooks verified.")
        return

    needle = "poseStack.pushPose();\n         if (itemStack.isEmpty()) {"
    count = text.count(needle)
    if count != 1:
        raise SystemExit(f"::error::Expected exactly one vanilla held-arm branch, found {count}; refusing an unsafe patch")

    text = text.replace(needle, hook, 1)
    if text.count(marker) != 1 or text.count("Actually3DStuffCompat.apply(") != 1:
        raise SystemExit("::error::First-person arm / item-pose hook validation failed")

    renderer.write_text(text, encoding="utf-8")
    print("[VBV first-person] Added native skin-arm rendering and Actually 3D Stuff item poses.")


def patch_26_4(renderer):
    text = renderer.read_text(encoding="utf-8")
    if marker in text:
        if text.count(marker) != 1:
            raise SystemExit("::error::Duplicate first-person arm markers found")
        if "Actually3DStuffCompat.apply(" not in text:
            raise SystemExit("::error::Existing arm hook lacks the Actually 3D Stuff adapter")
        print("[VBV first-person] Existing arm and Actually 3D Stuff hooks verified.")
        return

    needle = "            poseStack.pushPose();\n            if (itemStack.isEmpty()) {\n"
    count = text.count(needle)
    if count != 1:
        raise SystemExit(
            f"::error::Expected exactly one 26.4.1 held-arm branch in FirstPersonHandsAndItemsRenderer, found {count}; refusing an unsafe patch"
        )
    hook = """            // VBV_FIRST_PERSON_ITEM_OFFSET: nudge the hand/item pair up and toward the camera
            // (user-tunable in the First-Person Animations config; positive Z = closer to the camera).
            if (com.melonman106.vbvclient.VBVFirstPersonAnimations.isEnabled() && !itemStack.isEmpty() && !itemStack.has(DataComponents.MAP_ID)) {
               float vbvHandSide = arm == HumanoidArm.RIGHT ? 1.0F : -1.0F;
               poseStack.translate(vbvHandSide * com.melonman106.vbvclient.VBVFirstPersonAnimations.blocksX(), com.melonman106.vbvclient.VBVFirstPersonAnimations.blocksY(), com.melonman106.vbvclient.VBVFirstPersonAnimations.blocksZ());
               // Actually 3D Stuff's Hold My Items Lua pose layer, ported to native Java.
               com.melonman106.vbvclient.Actually3DStuffCompat.apply(
                  poseStack, itemStack, this.minecraft.player, isMainHand, partialTicks
               );
            }
            // VBV_FIRST_PERSON_HELD_ARM: keep the skin arm attached to the item.
            // The 26.4.1 renderer submits the hand through submitPlayerHand; the item keeps
            // the vanilla transforms applied below.
            if (com.melonman106.vbvclient.VBVFirstPersonAnimations.isEnabled()
                  && !itemStack.isEmpty()
                  && !itemStack.has(DataComponents.MAP_ID)
                  && !avatarRenderState.isInvisible) {
               poseStack.pushPose();
               this.applyItemArmTransform(poseStack, arm, inverseArmHeight);
               this.submitPlayerHand(poseStack, submitNodeCollector, lightCoords, arm, playerState);
               poseStack.popPose();
            }

            if (itemStack.isEmpty()) {
"""
    replacement = "            poseStack.pushPose();\n" + hook
    text = text.replace(needle, replacement, 1)
    if text.count(marker) != 1 or text.count("Actually3DStuffCompat.apply(") != 1:
        raise SystemExit("::error::First-person arm / item-pose hook validation failed")
    renderer.write_text(text, encoding="utf-8")
    print("[VBV first-person] Added native skin-arm rendering and Actually 3D Stuff item poses (26.4.1 renderer).")


renderer_26_2 = java_root / "net/minecraft/client/renderer/ItemInHandRenderer.java"
renderer_26_4 = java_root / "net/minecraft/client/renderer/FirstPersonHandsAndItemsRenderer.java"
if renderer_26_2.is_file():
    patch_26_2(renderer_26_2)
elif renderer_26_4.is_file():
    patch_26_4(renderer_26_4)
else:
    raise SystemExit(
        "::error::Required first-person source is missing: "
        + str(renderer_26_2)
        + " (26.2) / "
        + str(renderer_26_4)
        + " (26.4.1)"
    )

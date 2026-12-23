#!/usr/bin/env python3
"""Install the native ShieldFixes hook calls into the pinned 26.2 workspace."""
from pathlib import Path
import sys

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")
ROOT = Path(sys.argv[1]).resolve()
GAME = ROOT / "game" / "src" / "main" / "java"
IS_26_4 = (GAME / "com" / "mojang" / "renderpearl").is_dir()


def source(relative):
    path = GAME / relative
    if not path.is_file():
        raise SystemExit(f"::error::ShieldFixes hook target is missing: {relative}")
    return path, path.read_text(encoding="utf-8")


def write(path, text, label):
    path.write_text(text, encoding="utf-8")
    print(f"[VBV ShieldFixes] {label}")


def replace_once(text, old, new, label):
    if text.count(old) != 1:
        raise SystemExit(f"::error::ShieldFixes anchor matched {text.count(old)} time(s) for {label}; expected 1")
    return text.replace(old, new, 1)


# LivingEntity: setter methods for the remote shield-use sync and the entity-status 30 hook.
path, text = source("net/minecraft/world/entity/LivingEntity.java")
if "VBV_SHIELD_USE_SETTERS" not in text:
    old = "   protected ItemStack useItem = ItemStack.EMPTY;\n   protected int useItemRemaining;\n"
    new = old + (
        "\n   // VBV_SHIELD_USE_SETTERS: remote shield use values copied by ShieldFixes.\n"
        "   public void vbvSetActiveItem(final ItemStack stack) {\n"
        "      this.useItem = stack;\n"
        "   }\n"
        "\n"
        "   public void vbvSetItemUseTime(final int ticks) {\n"
        "      this.useItemRemaining = ticks;\n"
        "   }\n"
    )
    text = replace_once(text, old, new, "LivingEntity use fields")
if "VBV_SHIELD_ENTITY_STATUS" not in text:
    # 26.4.1 annotates the event id parameter with @EntityEvent.Value.
    old = ("   public void handleEntityEvent(final @EntityEvent.Value byte id) {\n" if IS_26_4
           else "   public void handleEntityEvent(final byte id) {\n")
    new = old + (
        "      // VBV_SHIELD_ENTITY_STATUS\n"
        "      com.melonman106.vbvclient.VBVShieldFixes.onEntityStatus(this, id);\n"
    )
    text = replace_once(text, old, new, "LivingEntity.handleEntityEvent")
write(path, text, "remote shield sync setters and entity status 30 hook installed")

# LocalPlayer.tick: sync remote shield use before the vanilla tick processes item use.
path, text = source("net/minecraft/client/player/LocalPlayer.java")
if "VBV_SHIELD_LOCAL_TICK" not in text:
    old = "   public void tick() {\n"
    new = old + (
        "      // VBV_SHIELD_LOCAL_TICK\n"
        "      com.melonman106.vbvclient.VBVShieldFixes.syncRemoteShieldUse();\n"
    )
    text = replace_once(text, old, new, "LocalPlayer.tick")
write(path, text, "LocalPlayer.tick remote shield sync hook installed")

# AvatarRenderer.getArmPose: remote-player shield pose.
path, text = source("net/minecraft/client/renderer/entity/player/AvatarRenderer.java")
if "VBV_SHIELD_ARMPOSE" not in text:
    old = "   private static HumanoidModel.ArmPose getArmPose(final Avatar avatar, final ItemStack itemInHand, final InteractionHand hand) {\n"
    new = old + (
        "      // VBV_SHIELD_ARMPOSE\n"
        "      if (com.melonman106.vbvclient.VBVShieldFixes.enabled && avatar != net.minecraft.client.Minecraft.getInstance().player\n"
        "            && avatar instanceof net.minecraft.world.entity.player.Player vbvPlayer) {\n"
        "         return com.melonman106.vbvclient.VBVShieldFixes.armPose(avatar, vbvPlayer, itemInHand, hand);\n"
        "      }\n"
    )
    text = replace_once(text, old, new, "AvatarRenderer.getArmPose")
write(path, text, "AvatarRenderer.getArmPose remote shield hook installed")

# IsUsingItem: custom item model states for remote players holding a raised shield.
path, text = source("net/minecraft/client/renderer/item/properties/conditional/IsUsingItem.java")
if "VBV_SHIELD_IS_USING_ITEM" not in text:
    old = (
        "   public boolean get(\n"
        "      final ItemStack itemStack, final @Nullable ClientLevel level, final @Nullable LivingEntity owner, final int seed, final ItemDisplayContext displayContext\n"
        "   ) {\n"
    )
    new = old + (
        "      // VBV_SHIELD_IS_USING_ITEM\n"
        "      if (com.melonman106.vbvclient.VBVShieldFixes.enabled && owner != net.minecraft.client.Minecraft.getInstance().player\n"
        "            && owner instanceof net.minecraft.world.entity.player.Player vbvPlayer) {\n"
        "         return com.melonman106.vbvclient.VBVShieldFixes.isUsingShield(vbvPlayer, com.melonman106.vbvclient.VBVShieldFixes.factorDelay);\n"
        "      }\n"
    )
    text = replace_once(text, old, new, "IsUsingItem.get")
write(path, text, "IsUsingItem.get shield hook installed")

# MultiPlayerGameMode.attack: record local axe attacks for break-sound attribution.
path, text = source("net/minecraft/client/multiplayer/MultiPlayerGameMode.java")
if "VBV_SHIELD_ATTACK_TRACK" not in text:
    old = "   public void attack(final Player player, final Entity entity) {\n"
    new = old + (
        "      // VBV_SHIELD_ATTACK_TRACK\n"
        "      if (entity instanceof net.minecraft.world.entity.player.Player vbvTarget) {\n"
        "         com.melonman106.vbvclient.VBVShieldState.handlePlayerAttack(vbvTarget);\n"
        "      }\n"
    )
    text = replace_once(text, old, new, "MultiPlayerGameMode.attack")
write(path, text, "MultiPlayerGameMode.attack shield tracker hook installed")

# Minecraft.startAttack: play the shield block sound when attacking a blocking player.
path, text = source("net/minecraft/client/Minecraft.java")
if "VBV_SHIELD_START_ATTACK" not in text:
    old = "                     this.gameMode.attack(this.player, ((EntityHitResult)this.hitResult).getEntity());\n"
    new = (
        "                     if (this.crosshairPickEntity instanceof net.minecraft.world.entity.player.Player vbvTarget) {\n"
        "                        com.melonman106.vbvclient.VBVShieldFixes.onAttack(vbvTarget); // VBV_SHIELD_START_ATTACK\n"
        "                     }\n"
        + old
    )
    text = replace_once(text, old, new, "Minecraft.startAttack")
write(path, text, "Minecraft.startAttack shield block sound hook installed")

# ClientPacketListener: play block sounds for shields facing client-side explosions and attribute
# shield break sounds to attacked players.
path, text = source("net/minecraft/client/multiplayer/ClientPacketListener.java")
if "VBV_SHIELD_EXPLOSION" not in text:
    old = "   public void handleExplosion(final ClientboundExplodePacket packet) {\n      PacketUtils.ensureRunningOnSameThread(packet, this, this.minecraft.packetProcessor());\n"
    new = old + (
        "      // VBV_SHIELD_EXPLOSION\n"
        "      com.melonman106.vbvclient.VBVShieldFixes.onExplosion(packet.center(), this.minecraft.level, packet.radius());\n"
    )
    text = replace_once(text, old, new, "ClientPacketListener.handleExplosion")
if "VBV_SHIELD_SOUND_PACKET" not in text:
    old = (
        "   public void handleSoundEvent(final ClientboundSoundPacket packet) {\n"
        "      PacketUtils.ensureRunningOnSameThread(packet, this, this.minecraft.packetProcessor());\n"
    )
    new = old + (
        "      // VBV_SHIELD_SOUND_PACKET\n"
        "      com.melonman106.vbvclient.VBVShieldState.onSound(packet.getSound(),\n"
        "         new net.minecraft.world.phys.Vec3(packet.getX(), packet.getY(), packet.getZ()));\n"
    )
    text = replace_once(text, old, new, "handleSoundEvent")
if "VBV_SHIELD_ENTITY_SOUND_PACKET" not in text:
    old = (
        "   public void handleSoundEntityEvent(final ClientboundSoundEntityPacket packet) {\n"
        "      PacketUtils.ensureRunningOnSameThread(packet, this, this.minecraft.packetProcessor());\n"
        "      Entity entity = this.level.getEntity(packet.getId());\n"
    )
    new = old + (
        "      // VBV_SHIELD_ENTITY_SOUND_PACKET\n"
        "      if (entity != null) {\n"
        "         com.melonman106.vbvclient.VBVShieldState.onSound(packet.getSound(), entity.position());\n"
        "      }\n"
    )
    text = replace_once(text, old, new, "handleSoundEntityEvent")
write(path, text, "ClientPacketListener shield break sound hooks installed")

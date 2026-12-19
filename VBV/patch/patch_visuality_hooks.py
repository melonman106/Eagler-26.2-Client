#!/usr/bin/env python3
"""Install the native Visuality hooks into the pinned workspace.

Three small call sites feed the port: slime landing particles, entity hurt particles (carrying the
attacker through the damage source) and sprint particles on wither base blocks. Water circles, block
sparkles and armour sparkles use the ordinary client tick callback and need no game hook.
"""
from pathlib import Path
import sys

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")
ROOT = Path(sys.argv[1]).resolve()
GAME = ROOT / "game" / "src" / "main" / "java"

EDITS = [
    (
        "net/minecraft/world/entity/monster/cubemob/AbstractCubeMob.java",
        "slime",
        "// VBV_VISUALITY_SLIME",
        "               this.level().addParticle(particleType, this.getX() + xd, this.getY(), this.getZ() + zd, 0.0, 0.0, 0.0);\n",
        "               // VBV_VISUALITY_SLIME\n"
        "               if (!com.melonman106.vbvclient.VBVVisuality.slimeLanding(this, this.getX() + xd, this.getY(), this.getZ() + zd)) {\n"
        "                  this.level().addParticle(particleType, this.getX() + xd, this.getY(), this.getZ() + zd, 0.0, 0.0, 0.0);\n"
        "               }\n",
    ),
    (
        "net/minecraft/world/entity/LivingEntity.java",
        "hurt",
        "// VBV_VISUALITY_HURT",
        "      this.lastDamageSource = source;\n"
        "      this.lastDamageStamp = this.level().getGameTime();\n"
        "   }\n",
        "      this.lastDamageSource = source;\n"
        "      this.lastDamageStamp = this.level().getGameTime();\n"
        "      // VBV_VISUALITY_HURT\n"
        "      com.melonman106.vbvclient.VBVVisuality.onHurt(this, source);\n"
        "   }\n",
    ),
    (
        "net/minecraft/world/entity/Entity.java",
        "sprint",
        "// VBV_VISUALITY_SPRINT",
        "         this.level().addParticle(new BlockParticleOption(ParticleTypes.BLOCK, blockState), x, this.getY() + 0.1, z, movement.x * -4.0, 1.5, movement.z * -4.0);\n",
        "         // VBV_VISUALITY_SPRINT\n"
        "         if (!com.melonman106.vbvclient.VBVVisuality.sprintSoul(this.level(), blockState, pos, x, this.getY() + 0.1, z)) {\n"
        "            this.level().addParticle(new BlockParticleOption(ParticleTypes.BLOCK, blockState), x, this.getY() + 0.1, z, movement.x * -4.0, 1.5, movement.z * -4.0);\n"
        "         }\n",
    ),
]

for rel, label, marker, anchor, replacement in EDITS:
    path = GAME / rel
    if not path.is_file():
        raise SystemExit(f"::error::Visuality hook target is missing: {rel}")
    text = path.read_text(encoding="utf-8")
    if marker in text:
        continue
    count = text.count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::Visuality hook '{label}' anchor matched {count} time(s) in {rel}; expected exactly 1"
        )
    path.write_text(text.replace(anchor, replacement, 1), encoding="utf-8")

print("[VBV Visuality] slime landing, hurt particle and sprint soul hooks verified")

#!/usr/bin/env python3
"""Polytone resource-pack support: overlays, colours, attributes, particles and emitters.

All hooks (eleven source files) are installed together, or none are:

  1. ModelBlockRenderer.computeTintColor (twice) - a block modifier's colormap replaces the tint
     for a tinted quad, including blocks with no vanilla tint source. FluidRenderer.tesselate uses
     the same table for the liquid's own faces (water, lava, modded fluids).
  2. BiomeColors.getAverageGrassColor / Foliage / DryFoliage / Water - colors.json biome_colors
     can replace the four global biome colour functions.
  3. Biome.vbvDownfall - a tiny accessor for the climate downfall, which colormap samplers need
     and Biome keeps private.
  4. Biome.getWaterColor - the water's own biome colour, which is asked for by biome without a
     position.
  5. Pack.readPackMetadata - adds the directories selected by polytone_condition, which vanilla
     never selects because they use format 0/0.
  6. EnvironmentAttributeProbe.getValue - biome sky/fog/cloud attribute overrides.
  7. ClientLevel.doAnimateTick and addDestroyBlockEffect - block particle emitters.
  8. ParticleEngine.makeParticle - custom particle replacement and particle_modifiers.
  9. Particle and SingleQuadParticle accessors used by the custom particle runtime.
  10. EntityRenderDispatcher.onResourceManagerReload - rescans the selected packs.
  11. WeatherAttributes.addLayer - honors a dimension modifier's rain/thunder REMOVE.

The parsers, expression interpreter, samplers and scan live in the VBVPolytone* classes. With no
Polytone files in any pack every hook returns the vanilla value; with the Mods switch off they do
nothing at all. Every anchor must match exactly once, or the script aborts before writing
anything; a second run is a no-op. The anchors were checked against the pinned U2 workspace
commit in 02-compile-eagler-vbv.yml.
"""
from pathlib import Path
import sys

MARKER = "VBV_POLYTONE"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

JAVA = Path(sys.argv[1]).resolve() / "game" / "src" / "main" / "java"
CLIENT = "net/minecraft/client"
VBV = "com.melonman106.vbvclient.VBVPolytone"

RENDERER = f"{CLIENT}/renderer/block/ModelBlockRenderer.java"
RENDERER_MISSING_ANCHOR = (
    "      if (tintIndex >= this.tintSources.size()) {\n"
    "         return -1;\n"
    "      } else {\n"
)
RENDERER_MISSING_HOOK = (
    "      if (tintIndex >= this.tintSources.size()) {\n"
    "         // VBV_POLYTONE: a block modifier may give this tint index a colormap even when the\n"
    "         // block has no vanilla tint source for it. Keep the real index: compound colormaps\n"
    "         // use it to choose the texture, and passing -1 would only use the whole-face entry.\n"
    f"         return {VBV}.tint(level, state, pos, tintIndex, -1);\n"
    "      } else {\n"
)

RENDERER_TINT_ANCHOR = (
    "            int computedTintValue = tintSource.colorInWorld(state, level, pos);\n"
    "            this.computedTintValues.set(tintIndex, computedTintValue);\n"
    "            return computedTintValue;\n"
)
RENDERER_TINT_HOOK = (
    "            int computedTintValue = tintSource.colorInWorld(state, level, pos);\n"
    "            // VBV_POLYTONE: a pack colormap replaces this face's tint when the block matches.\n"
    f"            computedTintValue = {VBV}.tint(level, state, pos, tintIndex, computedTintValue);\n"
    "            this.computedTintValues.set(tintIndex, computedTintValue);\n"
    "            return computedTintValue;\n"
)

BIOME_COLORS = f"{CLIENT}/renderer/BiomeColors.java"
BIOME_EDITS = [
    (
        "      return getAverageColor(level, pos, GRASS_COLOR_RESOLVER);\n",
        "      // VBV_POLYTONE: colors.json biome_colors may replace the grass function.\n"
        f"      return {VBV}.grassColor(level, pos, getAverageColor(level, pos, GRASS_COLOR_RESOLVER));\n",
        "grass colour",
    ),
    (
        "      return getAverageColor(level, pos, FOLIAGE_COLOR_RESOLVER);\n",
        "      // VBV_POLYTONE: colors.json biome_colors may replace the foliage function.\n"
        f"      return {VBV}.foliageColor(level, pos, getAverageColor(level, pos, FOLIAGE_COLOR_RESOLVER));\n",
        "foliage colour",
    ),
    (
        "      return getAverageColor(level, pos, DRY_FOLIAGE_COLOR_RESOLVER);\n",
        "      // VBV_POLYTONE: colors.json biome_colors may replace the dry foliage function.\n"
        f"      return {VBV}.dryFoliageColor(level, pos, getAverageColor(level, pos, DRY_FOLIAGE_COLOR_RESOLVER));\n",
        "dry foliage colour",
    ),
    (
        "      return getAverageColor(level, pos, WATER_COLOR_RESOLVER);\n",
        "      // VBV_POLYTONE: colors.json biome_colors may replace the water function.\n"
        f"      return {VBV}.waterColor(level, pos, getAverageColor(level, pos, WATER_COLOR_RESOLVER));\n",
        "water colour",
    ),
]

BIOME = "net/minecraft/world/level/biome/Biome.java"
BIOME_DOWNFALL_ANCHOR = (
    "   public float getBaseTemperature() {\n"
    "      return this.climateSettings.temperature;\n"
    "   }\n"
)
BIOME_DOWNFALL_HOOK = (
    "   // VBV_POLYTONE: colormap samplers read the biome's downfall, which vanilla keeps private.\n"
    "   public float vbvDownfall() {\n"
    "      return this.climateSettings.downfall;\n"
    "   }\n"
    "\n"
    "   public float getBaseTemperature() {\n"
    "      return this.climateSettings.temperature;\n"
    "   }\n"
)

BIOME_WATER_ANCHOR = (
    "   public int getWaterColor() {\n"
    "      return this.specialEffects.waterColor();\n"
    "   }\n"
)
BIOME_WATER_HOOK = (
    "   public int getWaterColor() {\n"
    "      // VBV_POLYTONE: a temp/downfall water colormap may replace the biome's water colour.\n"
    f"      return {VBV}.waterBiomeColor(this, this.specialEffects.waterColor());\n"
    "   }\n"
)

RELOAD = (
    f"{CLIENT}/renderer/entity/EntityRenderDispatcher.java",
    "   public void onResourceManagerReload(final ResourceManager resourceManager) {\n",
    "   public void onResourceManagerReload(final ResourceManager resourceManager) {\n"
    "      // VBV_POLYTONE: rescan the selected packs for block and biome colormaps\n"
    f"      {VBV}.reload(resourceManager);\n",
    "resource reload",
)

FLUID = f"{CLIENT}/renderer/block/FluidRenderer.java"
FLUID_ANCHOR = (
    "         int tintColor = model.tintSource() != null ? ARGB.opaque(model.tintSource().colorInWorld(blockState, level, pos)) : -1;\n"
)
FLUID_HOOK = (
    FLUID_ANCHOR
    + "         // VBV_POLYTONE: fluid_modifiers may tint this liquid's faces.\n"
    + f"         tintColor = {VBV}.fluidColor(level, blockState, pos, tintColor);\n"
)

EDITS = [
    (RENDERER, RENDERER_MISSING_ANCHOR, RENDERER_MISSING_HOOK, "missing tint source"),
    (RENDERER, RENDERER_TINT_ANCHOR, RENDERER_TINT_HOOK, "block tint"),
    (FLUID, FLUID_ANCHOR, FLUID_HOOK, "fluid tint"),
]
for anchor, replacement, label in BIOME_EDITS:
    EDITS.append((BIOME_COLORS, anchor, replacement, label))
EDITS.append((BIOME, BIOME_DOWNFALL_ANCHOR, BIOME_DOWNFALL_HOOK, "biome downfall"))
EDITS.append((BIOME, BIOME_WATER_ANCHOR, BIOME_WATER_HOOK, "biome water colour"))
EDITS.append(RELOAD)

# --- dimension weather removals ---------------------------------------------------------
WEATHER = "net/minecraft/world/attribute/WeatherAttributes.java"
WEATHER_ANCHOR = (
    "      system.addTimeBasedLayer(attribute, (result, cacheTickId) -> {\n"
    "         float thunderLevel = weatherAccess.thunderLevel();\n"
)
WEATHER_HOOK = (
    "      system.addTimeBasedLayer(attribute, (result, cacheTickId) -> {\n"
    "         // VBV_POLYTONE: a dimension modifier's rain/thunder layer may REMOVE this attribute.\n"
    f"         if ({VBV}.weatherRemoved(weatherAccess.level(), attribute)) return result;\n"
    "         float thunderLevel = weatherAccess.thunderLevel();\n"
)
EDITS.append((WEATHER, WEATHER_ANCHOR, WEATHER_HOOK, "dimension weather removals"))

WEATHER_LEVEL_ANCHOR = (
    "      float rainLevel();\n"
    "\n"
    "      float thunderLevel();\n"
)
WEATHER_LEVEL_HOOK = (
    "      Level level();\n"
    "\n"
    "      float rainLevel();\n"
    "\n"
    "      float thunderLevel();\n"
)
EDITS.append((WEATHER, WEATHER_LEVEL_ANCHOR, WEATHER_LEVEL_HOOK, "weather level accessor"))

WEATHER_LEVEL_IMPL_ANCHOR = (
    "         return new WeatherAttributes.WeatherAccess() {\n"
    "            @Override\n"
    "            public float rainLevel() {\n"
)
WEATHER_LEVEL_IMPL_HOOK = (
    "         return new WeatherAttributes.WeatherAccess() {\n"
    "            @Override\n"
    "            public Level level() {\n"
    "               return level;\n"
    "            }\n"
    "\n"
    "            @Override\n"
    "            public float rainLevel() {\n"
)
EDITS.append((WEATHER, WEATHER_LEVEL_IMPL_ANCHOR, WEATHER_LEVEL_IMPL_HOOK, "weather level implementation"))

# --- conditional overlays -------------------------------------------------------------
PACK = "net/minecraft/server/packs/repository/Pack.java"
PACK_ANCHOR = (
    "            List<String> overlaySet = overlays != null ? overlays.overlaysForVersion(currentPackVersion) : List.of();\n"
    "            return new Pack.Metadata(meta.description(), packCompatibility, requiredFlags, overlaySet);\n"
)
PACK_HOOK = (
    "            List<String> overlaySet = overlays != null ? overlays.overlaysForVersion(currentPackVersion) : List.of();\n"
    "            // VBV_POLYTONE: add overlays selected by polytone_condition. They use format 0/0,\n"
    "            // which vanilla never picks, so a pack like Visual Effects+ would otherwise be empty.\n"
    f"            overlaySet = {VBV}.polytoneOverlays(pack, type, overlaySet);\n"
    "            return new Pack.Metadata(meta.description(), packCompatibility, requiredFlags, overlaySet);\n"
)
EDITS.append((PACK, PACK_ANCHOR, PACK_HOOK, "conditional overlays"))

# --- biome environment attributes -----------------------------------------------------
PROBE = "net/minecraft/world/attribute/EnvironmentAttributeProbe.java"
PROBE_ANCHOR = (
    "      return valueProbe.get(attribute, partialTicks);\n"
    "   }\n"
    "\n"
    "   private class ValueProbe<Value> {"
)
PROBE_HOOK = (
    "      // VBV_POLYTONE: biome_modifiers can replace sky/fog/cloud/water-fog colours and fog\n"
    "      // distances. The probe owns the level and camera position the attribute is sampled at.\n"
    f"      return {VBV}.attribute(this.level, this.position, attribute, valueProbe.get(attribute, partialTicks));\n"
    "   }\n"
    "\n"
    "   private class ValueProbe<Value> {"
)
EDITS.append((PROBE, PROBE_ANCHOR, PROBE_HOOK, "environment attributes"))

# --- block and entity particle emitters -----------------------------------------------
CLIENT_LEVEL = f"{CLIENT}/multiplayer/ClientLevel.java"
ANIMATE_ANCHOR = "      state.getBlock().animateTick(state, this, pos, animateRandom);\n"
ANIMATE_HOOK = (
    "      state.getBlock().animateTick(state, this, pos, animateRandom);\n"
    "      // VBV_POLYTONE: block_modifiers may attach particle emitters to this block.\n"
    f"      {VBV}.blockAnimateTick(this, pos, state, animateRandom);\n"
)
EDITS.append((CLIENT_LEVEL, ANIMATE_ANCHOR, ANIMATE_HOOK, "block particle emitters"))
DESTROY_ANCHOR = (
    "   public void addDestroyBlockEffect(final BlockPos pos, final BlockState blockState) {\n"
    "      if (!blockState.isAir() && blockState.shouldSpawnTerrainParticles()) {\n"
)
DESTROY_HOOK = (
    "   public void addDestroyBlockEffect(final BlockPos pos, final BlockState blockState) {\n"
    "      // VBV_POLYTONE: tick_source=block_broken emitters (the leaf-break particles).\n"
    f"      if ({VBV}.blockBroken(this, pos, blockState)) return;\n"
    "      if (!blockState.isAir() && blockState.shouldSpawnTerrainParticles()) {\n"
)
EDITS.append((CLIENT_LEVEL, DESTROY_ANCHOR, DESTROY_HOOK, "block broken emitters"))

# --- custom particle creation and vanilla particle modifiers --------------------------
ENGINE = f"{CLIENT}/particle/ParticleEngine.java"
ENGINE_ANCHOR = (
    "      ParticleProvider<T> provider = (ParticleProvider<T>)this.resourceManager.getProviders().get(BuiltInRegistries.PARTICLE_TYPE.getId(options.getType()));\n"
    "      return provider == null ? null : provider.createParticle(options, this.level, x, y, z, xa, ya, za, this.random);\n"
)
ENGINE_HOOK = (
    "      // VBV_POLYTONE: custom particle ids replace a vanilla particle; the vanilla provider is\n"
    "      // built first so the replacement can keep its sprite. particle_modifiers adjust ordinary\n"
    "      // particles after their provider creates them.\n"
    "      ParticleProvider<T> provider = (ParticleProvider<T>)this.resourceManager.getProviders().get(BuiltInRegistries.PARTICLE_TYPE.getId(options.getType()));\n"
    "      Particle particle = provider == null ? null : provider.createParticle(options, this.level, x, y, z, xa, ya, za, this.random);\n"
    f"      Particle vbvCustom = {VBV}.createParticle(options, this.level, x, y, z, xa, ya, za, this.random, particle);\n"
    "      if (vbvCustom != null) return vbvCustom;\n"
    f"      return {VBV}.modifyParticle(particle, options);\n"
)
EDITS.append((ENGINE, ENGINE_ANCHOR, ENGINE_HOOK, "custom particles"))

# --- accessors used by custom particles and particle modifiers ------------------------
PARTICLE = f"{CLIENT}/particle/Particle.java"
PARTICLE_ANCHOR = (
    "   public void setParticleSpeed(final double xd, final double yd, final double zd) {\n"
    "      this.xd = xd;\n"
    "      this.yd = yd;\n"
    "      this.zd = zd;\n"
    "   }\n"
)
PARTICLE_HOOK = (
    PARTICLE_ANCHOR
    + "\n"
    "   // VBV_POLYTONE: read-only position accessors for particle_modifier expressions.\n"
    "   public double vbvX() { return this.x; }\n"
    "   public double vbvY() { return this.y; }\n"
    "   public double vbvZ() { return this.z; }\n"
)
EDITS.append((PARTICLE, PARTICLE_ANCHOR, PARTICLE_HOOK, "particle position accessors"))
QUAD = f"{CLIENT}/particle/SingleQuadParticle.java"
QUAD_ANCHOR = (
    "   public void setColor(final float r, final float g, final float b) {\n"
    "      this.rCol = r;\n"
    "      this.gCol = g;\n"
    "      this.bCol = b;\n"
    "   }\n"
)
QUAD_HOOK = (
    QUAD_ANCHOR
    + "\n"
    "   // VBV_POLYTONE: particle_modifier expressions read and write the quad's state.\n"
    "   public TextureAtlasSprite vbvSprite() { return this.sprite; }\n"
    "   public float vbvQuadSize() { return this.quadSize; }\n"
    "   public void vbvSetQuadSize(final float value) { this.quadSize = value; }\n"
    "   public float vbvRed() { return this.rCol; }\n"
    "   public float vbvGreen() { return this.gCol; }\n"
    "   public float vbvBlue() { return this.bCol; }\n"
    "   public float vbvAlpha() { return this.alpha; }\n"
    "   public void vbvSetAlpha(final float value) { this.alpha = value; }\n"
)
EDITS.append((QUAD, QUAD_ANCHOR, QUAD_HOOK, "particle quad accessors"))

# 26.4.1: FluidRenderer no longer wraps the tint in ARGB.opaque, and the weather layer is
# added through the builder variable (addLayer helper) instead of a system field.
if (JAVA / "com" / "mojang" / "renderpearl").is_dir():
    FLUID_ANCHOR_264 = "         int tintColor = model.tintSource() != null ? model.tintSource().colorInWorld(blockState, level, pos) : -1;\n"
    FLUID_HOOK_264 = (
        FLUID_ANCHOR_264
        + "         // VBV_POLYTONE: fluid_modifiers may tint this liquid's faces.\n"
        + f"         tintColor = {VBV}.fluidColor(level, blockState, pos, tintColor);\n"
    )
    WEATHER_ANCHOR_264 = (
        "      builder.addTimeBasedLayer(attribute, (result, cacheTickId) -> {\n"
        "         float thunderLevel = weatherAccess.thunderLevel();\n"
    )
    WEATHER_HOOK_264 = (
        "      builder.addTimeBasedLayer(attribute, (result, cacheTickId) -> {\n"
        "         // VBV_POLYTONE: a dimension modifier's rain/thunder layer may REMOVE this attribute.\n"
        f"         if ({VBV}.weatherRemoved(weatherAccess.level(), attribute)) return result;\n"
        "         float thunderLevel = weatherAccess.thunderLevel();\n"
    )
    ENGINE_ANCHOR_264 = (
        "      ParticleProvider<T> provider = this.resourceManager.getProvider(options);\n"
        "      return provider == null ? null : provider.createParticle(options, this.level, x, y, z, xa, ya, za, this.random);\n"
    )
    ENGINE_HOOK_264 = (
        "      // VBV_POLYTONE: custom particle ids replace a vanilla particle; the vanilla provider is\n"
        "      // built first so the replacement can keep its sprite. particle_modifiers adjust ordinary\n"
        "      // particles after their provider creates them.\n"
        "      ParticleProvider<T> provider = this.resourceManager.getProvider(options);\n"
        "      Particle particle = provider == null ? null : provider.createParticle(options, this.level, x, y, z, xa, ya, za, this.random);\n"
        f"      Particle vbvCustom = {VBV}.createParticle(options, this.level, x, y, z, xa, ya, za, this.random, particle);\n"
        "      if (vbvCustom != null) return vbvCustom;\n"
        f"      return {VBV}.modifyParticle(particle, options);\n"
    )
    fixed = []
    for rel, anchor, replacement, label in EDITS:
        if rel == WEATHER and label == "dimension weather removals":
            anchor, replacement = WEATHER_ANCHOR_264, WEATHER_HOOK_264
        elif label == "fluid tint":
            anchor, replacement = FLUID_ANCHOR_264, FLUID_HOOK_264
        elif label == "custom particles":
            anchor, replacement = ENGINE_ANCHOR_264, ENGINE_HOOK_264
        fixed.append((rel, anchor, replacement, label))
    EDITS = fixed

files = {}
for rel, anchor, replacement, label in EDITS:
    path = JAVA / rel
    if not path.is_file():
        raise SystemExit(f"::error::{rel} is missing")
    if rel not in files:
        files[rel] = path.read_text(encoding="utf-8")

already = [rel for rel, text in files.items() if MARKER in text]
if already and len(already) == len(files):
    print("[VBV Polytone] hooks already present")
    raise SystemExit(0)
if already:
    raise SystemExit(
        "::error::VBV Polytone hooks are partly applied (" + ", ".join(sorted(already)) + "); refusing to continue"
    )

for rel, anchor, replacement, label in EDITS:
    count = files[rel].count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::VBV Polytone hook '{label}' anchor matched {count} time(s) in {rel}; expected exactly 1"
        )

pending = {}
for rel, anchor, replacement, label in EDITS:
    text = pending.get(rel, files[rel])
    pending[rel] = text.replace(anchor, replacement, 1)

for rel, text in pending.items():
    (JAVA / rel).write_text(text, encoding="utf-8")
print(f"[VBV Polytone] installed {len(EDITS)} hooks in {len(pending)} files")

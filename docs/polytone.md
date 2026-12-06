# Polytone pack support

[Polytone](https://modrinth.com/mod/polytone) is a client-side Fabric mod that lets a resource pack change colours, sky and fog, and particles. A Fabric mod cannot run in this client, so the pack files are read directly. This is an **independent port**, not Polytone itself: the features below are implemented, the rest is listed honestly so a pack never silently does half of what it looks like it does.

The Mods screen lists both **OptiFine** and **Polytone**. They are not separate downloads; the entries describe the pack-format support built into the client. Polytone has a page with its switch, a report of what the selected packs provided, a **Configure...** editor for the pack's config entries and an in-client self-test.

## Why Visual Effects+ looked empty

Visual Effects+ stores almost every effect in `opt_*` overlay directories. Their `pack.mcmeta` entries use `formats: [0, 0]` (so vanilla never selects them) and a `polytone_condition` such as:

```json
{ "directory": "opt_rain_fx_1", "polytone_condition": "config('davidparticles:rain_fx') == '§bFULL FX'", "formats": [0, 0] }
```

The port reads `polytone/config_entries/*.json` for the config defaults (and saved values), evaluates each condition, and adds the matching directories to the overlay list in `Pack.readPackMetadata`. With the pack's defaults the conditions select 29 overlay directories containing 31 configs, 49 colormaps, 236 particle definitions, 9 particle modifiers, 13 block modifiers, 4 entity modifiers and 60 biome modifiers. Two of the 29 are shader-named overlays and are skipped, leaving 27 applied resource directories.

Overlay directories whose names contain `shader` are skipped because they usually carry post shaders this port cannot apply. Core shaders are different: the engine's `ShaderManager` compiles the selected overlays' `shaders/core` files, so Visual Effects+'s `opt_sky_fog_colormaps` overlay supplies its `sky.vsh`/`sky.fsh` normally. The selected sky/fog/cloud colormaps are 1200×1200 PNGs; they are downsampled to a 512px longest side (within a 20M-pixel budget) because they are sampled, not displayed. The particle atlas shares pages for definitions with identical texture lists, scales frames to 256px and allows eight 1024px pages, which covers the selected pack's texture set.

## What is applied

| Feature | Pack file | Applied to |
| --- | --- | --- |
| Config entries | `polytone/config_entries/<name>.json` | Defaults and saved values used by `config(...)` expressions and overlay conditions |
| Conditional overlays | `pack.mcmeta` `overlays.entries[].polytone_condition` | The overlay directories vanilla would skip |
| Block colormaps | `polytone/block_modifiers/<block>.json`, `colormap` | Tinted block-model faces, any tint index; references, inline samplers, single colours and compounds |
| Implicit block colormaps | `polytone/block_modifiers/<block>.png`, `<block>_<tint>.png` | Same, with the default temperature/downfall sampler |
| Biome colour functions | `polytone/colors.json`, `biome_colors` | Grass, foliage, dry foliage and water, including the position-less `Biome.getWaterColor` |
| Biome environment attributes | `polytone/biome_modifiers/**` | Sky, fog, cloud and water-fog colours; sky light colour/factor; fog start/end distances |
| Map palette | `colors.json` / `color.properties`, `map.*` | The client's world map and minimap |
| Per-block map colour | `block_modifiers/<block>.json`, `map_color` | The client's world map and minimap |
| Custom particles | `polytone/custom_particles/**` and `assets/<namespace>/particles/<name>.json` | Initializer/ticker expressions, lifetime, size, colours, roll, physics, removal, random/animated sprites and colormaps |
| Particle modifiers | `polytone/particle_modifiers/**` | Size, red/green/blue/alpha and colormap of ordinary particles |
| Block emitters | `block_modifiers`, `particle_emitters` | `animate_tick` and `block_broken` emitters, direct blocks and `#block` tags |
| Entity emitters | `polytone/entity_modifiers/**` | `emitters` attached to entity ids |
| Nested emitters | `custom_particles`, `particle_emitters` | Child particles emitted by a running custom particle, with parent `AGE`/`CUSTOM` |
| Break suppression | block modifiers, `spawn_particles_on_break: false` | Hides the vanilla block-break particles; the pack's `block_broken` emitters still run |
| Fluid modifiers | `polytone/fluid_modifiers/**` | Liquid tint from a `colormap`, an inline colormap or a lone `<fluid>.png`; targets are fluid ids such as `minecraft:water` and `minecraft:flowing_water` |
| Dimension attributes | `polytone/dimension_modifiers/**` | `base`, `rain`, `thunder` and `post_process` environment-attribute layers, including `sunrise_sunset_color: "#00000000"` |
| Config editor | `polytone/config_entries/**` | The Polytone page's **Configure...** screen changes booleans, allowed strings and numbers, persists them and reloads the packs |

`colors.json` and `color.properties` are both read from `assets/<namespace>/polytone/`. All colour keys are parsed and counted; only `map.*` and `biome_colors` are applied. Dye, particle, text, splash, lightning, outline, environment and GUI colours are counted but not applied, and the Polytone page adds one note when keys like those are present.

## Config entries and overlays

* A config entry has `default_value`, optional `allowed_values`, and an `id` of namespace + file name (`davidparticles:rain_fx`).
* Saved values come from `VBVConfigStore`; the pack defaults are used otherwise, which is what makes `§bFULL FX` rain, blue-moon glare and the other non-first options active.
* Conditions can be a JSON boolean, number, object or expression string. Expressions support `config('id') == 'value'`, `config('id')` truthiness, `modloaded('id')` (`minecraft`, `eaglercraft` and `polytone` answer yes; OptiFine is deliberately not claimed), string/number comparisons and arithmetic.
* Only the client-resource overlay list is changed. A pack's normal format-compatible overlays are kept; the conditional ones are appended when they are not already there.
* **Configure...** on the Polytone page lists the entries, five per page. `<`/`>` toggle a boolean, cycle an allowed string or add/subtract a number's `step`; `Reset` restores the pack default. The values are saved immediately and closing the editor reloads the packs so conditional overlays follow them. A string with no `allowed_values` is shown read-only.

## Block modifiers

```json
{
  "targets": ["minecraft:stone", "minecraft:andesite"],
  "map_color": "gold",
  "colormap": "my_pack:stone_colours",
  "particle_emitters": [
    { "particle": "my_pack:spark", "tick_source": "animate_tick", "chance": "0.05", "x": "0.5", "y": "0.5", "z": "0.5" }
  ]
}
```

* Without `targets`, the file name is the block: `block_modifiers/dirt.json` targets `minecraft:dirt`.
* `targets` may be a string or a list. Direct block ids are used for tint modifiers; `#tags` are read for **emitters** and resolved against the block tag at runtime.
* `colormap` may be a reference, an inline object (`x_axis`, `y_axis`, `default_color`, `triangular`, `rounds`), a single colour, or a compound keyed by tint index (`-1` is the fallback; a specific index wins).
* Textures live next to the JSON: `<block>.png` for one colormap, or `<block>_<tint>.png` for several. A referenced colormap uses `polytone/colormaps/<name>.png` / `<name>_<tint>.png`.
* `map_color` accepts a `minecraft:` prefix or a colour value instead of a material name.
* Emitters support `tick_source` (`animate_tick` by default, or `block_broken`), `chance`, `count`, `x/y/z`, `dx/dy/dz`, `roll`, `spawn_location` (`center`, `lower_corner`), `max_distance`, `biomes`, `state_predicate` and `particle_emitters`.
* `sound_type`, `offset_type`, `render_type`, `voxel_flags` and other fields this port does not use are listed in the config screen's notes.

## Colormaps

```json
{
  "x_axis": "biome_id",
  "y_axis": "0.5 + RAIN*0.5 - (SKY_LIGHT == 0)*0.25",
  "default_color": "62803d",
  "biome_id_mapper": {
    "minecraft:plains": 0,
    "minecraft:desert": 8,
    "texture_size": 256
  }
}
```

* `x_axis` and `y_axis` default to `temperature` and `downfall`, reproducing vanilla grass colouring. `1` is the left/top edge and `0` the right/bottom edge.
* `biome_id` uses `biome_id_mapper`, with `texture_size` as Polytone does: `x = 1 - index/(texture_size - 1)`. `texture_size` may also sit at the top level.
* Expressions support numbers, `+ - * / % ^`, parentheses, comparisons (`< <= > >= == !=`), `&&`, `||`, `!`, conditionals (`cond ? a : b`), `sin cos tan abs floor ceil round sqrt pow min max clamp lerp noise`, `o.x/y/z`, `o.temperature`, `o.downfall`, `o.blockStateValue('age')`, `POS_X/POS_Y/POS_Z`, `RAIN`, `DAY_TIME`, `TIME`, `SKY_LIGHT`, `PLAYER_X/Y/Z`, `RENDER_DISTANCE`, and the bare `temperature`, `downfall`, `zero`, `one`, `y_level`.
* Built-ins match Polytone: `minecraft:biome_sample`, `minecraft:triangular_biome_sample`, `minecraft:fixed`, `minecraft:original`.
* `noise(x, y)` is a deterministic 2-D value noise in `0..1`. Polytone's custom `noises/*.json` octave definitions are not read, so patterns differ while keeping the same scale.
* `triangular` multiplies the y sample by x; `rounds` (default true) picks the nearest pixel.
* A fully transparent pixel falls back to the colour the block, biome or water had before Polytone. `default_color` is used where there is no world position.
* Biome-sampled rules keep a small block tint cache (at most 16 rules); state-dependent rules skip the cache.
* `color_modifier`, biome-compound `"biomes"` objects and non-`original` fallbacks are rejected with a note.

## Biome environment attributes

Biome modifiers are used by Visual Effects+ for per-biome sky and fog colours. The port applies `base` modifiers for the 26.x environment attribute names:

* Colours: `visual/sky_color`, `visual/fog_color`, `visual/cloud_color`, `visual/water_fog_color`, `visual/sky_light_color`, `visual/sunrise_sunset_color`.
* Numbers: `visual/fog_start_distance`, `visual/fog_end_distance`, `visual/water_fog_start_distance`, `visual/water_fog_end_distance`, `visual/sky_light_factor`, `visual/cloud_height`.

A colour value is a hex colour or a colormap reference such as `davidparticles:biomes/snowy_sky`; the sampler is evaluated at the player's biome and position. A number is an expression with the same variables as colormap axes, plus `v` for the value the previous layers produced.

Dimension modifiers use the same parser with `base`, `rain`, `thunder` and `post_process` groups, and the file name is the default target. The client applies the groups in that order after the vanilla attribute layers, so `override`, `add`, `subtract`, `multiply`, `minimum`, `maximum` and `REMOVE` behave as a last layer rather than as a layer at their exact vanilla position; unusual `alpha_blend`/`blend_to_gray` and boolean modifiers are skipped. Colour colormaps are sampled at the player's position. Visual Effects+ uses `rain` and `thunder` `REMOVE` for `visual/sky_color`, `visual/fog_color`, `visual/sky_light_color` and `visual/sky_light_factor`, and sets `sunrise_sunset_color` to `#00000000`, which now applies. The game-side weather hook still skips vanilla's rain/thunder layer for the removed attributes.

## Custom particles and emitters

A particle definition has `initializer` and `ticker` maps of expressions, plus flags such as `has_physics`, `gravity`, `friction`, `kill_on_contact`, `kill_when_still`, `kill_when_not_in_view`, `kill_below_heightmap`, `liquid_affinity`, `render_type`, `rotation_mode`, `random_sprite`, `lit`, `light_level`, `limit`, `tick_rate` and `exclusion_radius`.

* Initializer values set `lifetime`, `size`, `alpha`, `red`, `green`, `blue`, `roll`, `custom`, `dx`, `dy`, `dz`, `friction` and `has_physics`; unknown keys are kept in the map but have no runtime meaning.
* Ticker values update `dx`, `dy`, `dz`, `alpha`, `size`, `red`, `green`, `blue`, `roll`, `custom` and `remove_condition`. The object setters `o.custom(v)`, `o.roll(v)` and the getters `o.age()`, `o.x()`, `o.life()`, `o.roll()`, `o.custom()` and friends are supported.
* `p.` is the player, `g.` the world (`rain`, `daytime`, `time`, `renderdistance`, `dimensiontype`), `r.`/`random` the random source (`rand()`, `gaussian()`, `randint()`).
* `assets/<namespace>/particles/<name>.json` provides the `textures` list (strings or `{ "path": ... }`). The atlas builder decodes those PNGs, packs every frame into generated `vbvpolytone:particles/page_N` pages, and makes UV sprites for the ordinary quad-particle renderer. Frames can be random once or animated over the lifetime.
* A definition with **no** texture list replaces a vanilla particle; it keeps the vanilla particle's sprite and only applies the pack's initializer/ticker. A definition with its own textures uses them. Textures larger than the page frame budget are downscaled instead of dropped.
* Nested `particle_emitters` on a running particle receive the parent's `AGE` and `CUSTOM`; `state_predicate` is checked at the emitted position.
* Entity modifiers are sampled once per client tick, which is what drives the pack's rain, fog, snow, desert-wind and soul-sand weather emitters.
* `block_modifiers` with `spawn_particles_on_break: false` suppress the vanilla break particles; `block_broken` emitters are still emitted first.
* A 3-D `model` or GPU shader is drawn as a flat sprite; that is the one deliberate visual simplification. GPU `area` spreading, continuous `fade`/`size_end`/`color_end` and custom shaders are not simulated.

## What is not ported

Custom lightmaps and sky textures, post shaders (shader-named overlays are skipped), 3-D particle models, GPU particle shaders (effects run as CPU sprites; `area` spread and `fade` are applied, additive blending is approximated as translucent), shader uniforms, particle sound emitters, GUI slot moves and GUI elements, item modifiers and tooltips, fluid **fog** fields (`fog_colormap`, `fog_radius`, `fog_fade`; the liquid tint itself is applied), legacy `polytone/block_properties`, biome-compound colormaps, `color_modifier`, block tags on **tint** modifiers, custom `noises` definitions and seeds, cross-references between the four biome colour functions, the vanilla map item's colours, creative tabs, spawn egg colours, entity shadows and custom sun/moon textures. Dimension attribute modifiers are evaluated after the vanilla layers, so exotic blend operations can differ from Polytone; `alpha_blend`, `blend_to_gray` and boolean modifiers are skipped.

Where a file is detected, the Polytone page or the console (`[VBV Polytone]`) adds a note. A pack author can use those notes to see why a feature did nothing. Already-captured map terrain keeps its old palette until it is captured again.

## Using it

1. Put the pack in the resource-pack list and enable it under **Options > Resource Packs**.
2. Press **F3+T** after changing packs. The scan runs on the resource reload; colours, attributes and particles then apply on the next frame.
3. **Mods > Polytone** switches the feature off or on, reports how many block/biome/dimension/fluid modifiers, colormaps, particles, emitters and overlays loaded, and opens **Configure...**. **Self-test** runs the colour, expression, `modloaded`, attribute-group and rain-removal checks inside the browser build and reports the pass count. Safe mode (`?safe`) turns the feature off as well.
4. `Options > Modded Settings` keeps the existing OptiFine-format switches (Custom Models, CTM); Polytone is independent of them.

## Verification and licensing

* The colour/expression/colormap parsers, overlay selection, particle/emitter/biome/dimension definitions and pixel sampling are covered by plain-JVM tests: `VBV/test/run-polytone-core-tests.sh` (172 core checks, 24 pack checks and 4,120 deterministic fuzz checks). The fluid parser and the attribute application path are compiled into the pinned build but are not exercised by a standalone test; the first in-game run is their real test.
* The Polytone hooks in ten patched source files were checked against the exact source commit the build pins (`U2_COMMIT` in `.github/workflows/02-compile-eagler-vbv.yml`), and `:game:compileJava` succeeds with them. The client-side scan and render paths have **not** been run in a real Minecraft client, so treat the first in-game run as the real test and report the pack name with anything that looks wrong.
* Polytone's published format is used as the behavioural reference; this is an independent implementation and no Polytone code was copied. OptiFine is proprietary; the client reads its documented pack formats and ships no OptiFine code or artwork.

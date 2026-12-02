# Polytone pack colours (partial port)

[Polytone](https://modrinth.com/mod/polytone) is a client-side Fabric mod that lets a resource pack change colours the game normally hard-codes: block and biome tints, map colours, particles, dyes, GUI slots and more. A Fabric mod cannot run in this client, so the pack files are read directly. This is a **partial port**: the colour features that can be applied without a mod loader are in, and the rest is listed below so a pack never silently does half of what it looks like it does.

The Mods screen lists both **OptiFine** and **Polytone**. They are not separate downloads; the entries describe the pack-format support built into the client. Polytone has a Config page with its switch and a report of what the selected packs provided.

## What is applied

| Feature | Pack file | Applied to |
| --- | --- | --- |
| Block colormaps | `assets/<namespace>/polytone/block_modifiers/<block>.json`, `colormap` field | Tinted block-model faces (`tintindex` in the model), including tint indexes the block has no vanilla tint source for |
| Implicit block colormaps | `assets/<namespace>/polytone/block_modifiers/<block>.png` (and `<block>_<tint>.png`) | Same, with Polytone's default temperature/downfall sampler |
| Biome colour functions | `assets/<namespace>/polytone/colors.json`, `biome_colors` | Grass, foliage, dry foliage and water colours, in both the blended biome-colour lookup and (for water) the position-less `Biome.getWaterColor`; a colormap that reads the position is skipped in the position-less one |
| Map palette | `colors.json` / `color.properties`, `map.*` | The world map and minimap (`map.grass`, `map.stone`, ...) |
| Per-block map colour | `block_modifiers/<block>.json`, `map_color` | The world map and minimap |

`colors.json` and `color.properties` are both read from `assets/<namespace>/polytone/`. All of their colour keys are parsed and counted; only `map.*` and `biome_colors` are applied. Dye, particle, text, splash, lightning, outline, environment and GUI colours are counted but not applied, and the Polytone page adds one note when keys like those are present. A legacy OptiFine `color.properties` at the root of the pack is not read by the game's resource manager, so put it under `assets/<namespace>/polytone/`.

## Block modifiers

```json
{
  "targets": ["minecraft:stone", "minecraft:andesite"],
  "map_color": "gold",
  "colormap": "my_pack:stone_colours"
}
```

* Without `targets`, the file name is the block: `block_modifiers/dirt.json` targets `minecraft:dirt`.
* `targets` may be a string or a list of block ids. `#tags` are not resolved, and are reported in the config screen.
* `colormap` may be:
  * a reference to a colormap in `polytone/colormaps` (`my_pack:stone_colours`);
  * an inline object (`x_axis`, `y_axis`, `default_color`, `triangular`, `rounds`);
  * a single colour as a JSON number, or as a `#rrggbb` / `0xrrggbb` string;
  * a compound keyed by tint index: `{ "0": ..., "1": ..., "-1": ... }`. `-1` applies to every index; a specific index wins over it.
* The textures live next to the JSON: `<block>.png` for a single colormap, or `<block>_<tint>.png` when several tints are used. A referenced colormap uses `polytone/colormaps/<name>.png` / `<name>_<tint>.png`.
* `map_color` also accepts a `minecraft:` prefix, or a colour value instead of a material name.
* Other fields (`sound_type`, `offset_type`, `particle_emitters`, `render_type`, `voxel_flags`, ...) are ignored and listed in the config screen's notes.

## Colormaps

```json
{
  "x_axis": "0.5+cos(o.x*0.2)*0.5",
  "y_axis": "o.downfall",
  "default_color": "62803d",
  "triangular": false,
  "rounds": true
}
```

* `x_axis` and `y_axis` default to `temperature` and `downfall`, which reproduces vanilla grass colouring. `1` is the left/top edge and `0` the right/bottom edge, as Polytone documents.
* The built-in types match Polytone: `minecraft:biome_sample` is temperature × downfall (not triangular), `minecraft:triangular_biome_sample` is the same with `triangular`, `minecraft:fixed` samples the `0,0` pixel (bottom-right), and `minecraft:original` used as a tint is white (no tint). The last one is normally only a fallback.
* `triangular` multiplies the y sample by x (the vanilla lower-left triangle); `rounds` (default true) picks the nearest pixel instead of the one below.
* A fully transparent pixel falls back to the colour the block, biome or water had before Polytone. `default_color` is used where there is no world position (an item icon or `BlockAndTintGetter.EMPTY`).
* A biome-sampled rule keeps its own small block tint cache, the way vanilla keeps one per biome colour; at most 16 rules keep a cache and any further rules sample without one. State-dependent rules skip the cache so a growing crop does not keep its first age.
* Sampler expressions support numbers, `+ - * / % ^`, parentheses, `sin cos tan abs floor ceil round sqrt pow min max clamp lerp`, `o.x`, `o.y`, `o.z`, `o.temperature`, `o.downfall`, `o.blockStateValue('age')`, and the bare samplers `temperature`, `downfall`, `zero`, `one`, `y_level`.
* Not supported, and rejected with a note rather than guessed: `r.rand()`, `r.noise(...)`, `g.time`, `biome_id`, `season`, `item_damage`, `color_modifier`, `biome_id_mapper`, and any `fallback_colormap` other than `original`. A modifier that needs one keeps the vanilla colour.

## Biome colours and the map palette

```json
{
  "biome_colors": {
    "grass": "my_pack:grass_colours",
    "foliage": "#4f7f2a",
    "water": 4159204
  },
  "map": {
    "grass": "62803d",
    "sand": "fcefc1"
  }
}
```

* `biome_colors` accepts the four names `grass`, `foliage`, `dry_foliage` and `water`. A value may be a flat colour (decimal, `#rrggbb` or `0xrrggbb`) or a reference to a colormap in `polytone/colormaps`. Inline biome colormaps are not read because their texture folder is not defined by the format; the note says to move it into `colormaps`. Naming a different built-in biome function (`grass_color`, `foliage_color`, `dry_foliage_color` or `water_color`) is a no-op here, because that would call the same four hooked functions again. `minecraft:original` keeps the vanilla biome colour in this section (the fallback meaning), not the white it gives as a block tint.
* `map.*` changes the map colour of a material; `map_color` in a block modifier changes which material a block uses. Both are applied by the client's own world map and minimap. The vanilla map item is drawn by the game and is not changed.
* Map colours are baked in when a chunk is captured. A pack change therefore recolours newly explored/captured terrain only; chunks already in the world map keep their old palette until they are captured again. The Polytone page says this when map colours are loaded.
* If several namespaces define the same key, the file whose resource id sorts last wins.

## What is not ported

Custom lightmaps, custom sky colours, biome variant textures, animated day-time textures, block sounds and sound events, custom particles and particle emitters, GUI slot moves and GUI elements, item modifiers and tooltips (so a block's inventory icon stays untinted), the vanilla map item's colours, creative tabs, post shaders, spawn egg colours, entity shadows, and all the other Polytone features that are not a colour lookup. Target tags and nested `polytone/` subfolders are not read either. `polytone/fluid_modifiers` (including `water.png`), legacy `polytone/block_properties`, biome-compound colormaps (`"biomes"`), `biome_blend: false`, `color_modifier`, `texture_size`, non-`original` `fallback_colormap` values and cross-references between the four biome functions are not applied; where a file is detected, the Polytone page or the console (`[VBV Polytone]`) adds a note. A pack author can use those notes to see why a feature did nothing.

## Using it

1. Put the pack's Polytone files in a resource pack and enable it under **Options > Resource Packs**.
2. Press **F3+T** after changing packs. The scan runs on the resource reload; block and biome colours then apply on the next frame.
3. **Mods > Polytone** switches the feature off or on, and shows how many modifiers, colormaps and colours loaded plus any notes. Safe mode (`?safe`) turns it off as well.
4. `Options > Modded Settings` keeps the existing OptiFine-format switches (Custom Models, CTM); Polytone is independent of them.

## Verification and licensing

* The parser, colour files, sampler expressions, PNG header checks, targeting, compound colormaps and pixel sampling are covered by plain-JVM tests: `VBV/test/run-polytone-core-tests.sh` (149 checks).
* The nine game hooks in four files were checked against the exact source commit the build pins (`U2_COMMIT` in `.github/workflows/02-compile-eagler-vbv.yml`): every anchor matches once, and a second run of the patch is a no-op. The client-side scan and tint paths have **not** been run in a game yet, so treat the first in-game run as the real test and report a pack name with anything that looks wrong.
* Polytone's published format is used as the behavioural reference; this is an independent implementation and no Polytone code was copied. Polytone's Modrinth page lists GPL-3.0-or-later while its repository carries its own licence, so the format documentation was used rather than the source. OptiFine is proprietary; the client reads its documented pack formats and ships no OptiFine code or artwork.

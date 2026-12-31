# Eaglercraft 26.2 VBV Client

A heavily modified, browser-based Eaglercraft 26.2 client featuring native Java client modifications, an expanded UI, custom storage management, resource-pack integration, and ViaBackportVisuals (VBV).

Built using the Eaglercraft 26.2 u2 workspace and compiled into a standalone HTML client using GitHub Actions.

**Repository:** [melonman106/Eagler-26.2-Client](https://github.com/melonman106/Eagler-26.2-Client)

---

## Main Menu
<img width="1365" height="767" alt="MainMenu" src="https://github.com/user-attachments/assets/2ac051aa-24b9-4352-9fa7-1d98ca26037d" />

## Overview

This project aims to bring a more complete modded Minecraft experience to Eaglercraft 26.2.

Instead of relying on browser-side JavaScript mod loaders or converted Fabric mods, the client implements its modifications directly in Java before compiling the game into WebAssembly using TeaVM.

The result is a standalone browser client with native modifications, custom interfaces, additional HUD elements, improved storage management, and integrated resource-pack features.

### Custom OptiFine Support
The client includes custom compatibility support for OptiFine-style resource packs: Custom Entity Models (CEM), Connected Textures (CTM), Custom Sky, emissive textures and Custom Item Textures (CIT).
- Supports custom entity model rendering through the client's custom rendering implementation.
- Designed to bring OptiFine CEM-style model support to the browser client without requiring OptiFine itself.
- Allows compatible resource packs to customise the appearance and models of supported entities.
- Integrated into the client rather than relying on a separate OptiFine installation.
- Reads models from both `optifine/cem/` and `emf/cem/`, the folder Fresh Animations' Player Add-on uses (including its `21-2` / `21-5` version overlay folders).
- Player models, cape and the four armor layers (`player_inner_armor`, `player_outer_armor`) are replaced and animated, not just the main body.
- Animation expressions support `nbt()` (held item, equipment slots, off hand, sleeping, flying), `wraprad()` / `wrapdeg()`, `log10`, `sinh`/`cosh`/`tanh` and the frame-counter pattern packs use for smoothing.
- Variables shared between a player's body, armor, cape and elytra models are kept per entity, so the add-on's smoothing and state carry over between parts.
- Layered models follow their main model: a sheep's `wool` / `wool_undercoat` (and baby sheep) layers, saddles and similar overlays are mapped by name and copy the animated body's pose, so the fleece moves with the body instead of staying frozen over it.
- `sin` / `cos` in animation expressions use Minecraft's own lookup-table sine, because packs such as Fresh Animations detect a vanilla attack swing by comparing against it exactly; with a different sine the player's arms never moved when attacking.
- `is_swinging_right_arm` / `is_swinging_left_arm` follow EMF's meaning (swinging **or** using an item with that arm), which Fresh Animations needs to pose a blocking shield arm and item-use arms.
- Toggling custom models rebuilds the resource pack; press **F3+T** to apply.

OptiFine CEM variant rules are also supported (including `.properties` model and texture selection, numbered `.jem` models and random entity textures), along with OptiFine emissive textures and Custom Item Textures (CIT); see [VBV/README.md](VBV/README.md) for their formats and limits. What is still not supported: first-person hand animations from OptiFine-style packs (Punchy packs are handled separately, below) and most other non-model OptiFine features. Some colormap colouring is available through the Polytone port below, which reads Polytone's pack format rather than OptiFine's root `color.properties`. `nbt()` only answers the paths packs are known to use.

Note: This is a custom Eaglercraft implementation, not the original OptiFine mod. Compatibility depends on the entity model formats and features supported by the implementation. The Mods screen lists it as **OptiFine** so the pack-format support is visible beside the other client mods; it is not a separate download.

### Connected textures
Resource packs can replace full block faces with OptiFine / MCPatcher **Connected Textures**. A pack puts `assets/minecraft/optifine/ctm/<folder>/<name>.properties` (older packs use `mcpatcher/ctm/`) next to the 47 tile PNGs it lists; the properties choose the blocks or sprites, the tiles, the faces and how neighbours connect.
- Read: standard `method=ctm` (the 47-tile, 8-way layout), `tiles=0-46` as ranges, numbers or paths, `matchBlocks` (including `property=value` lists), `matchTiles`, `faces` (`all`, `sides`, `top`, `bottom`, `north`, `south`, `east`, `west`), `connect=block|state`, and the `block_<name>.properties` shorthand for `matchBlocks`.
- The tiles are stitched into the block atlas when the resource pack reloads, and each rendered full block face picks its tile from the eight surrounding blocks. Switch it off under **Mods > OptiFine > Connected Textures (CTM)**; turning it on or changing a pack applies after **F3+T**.
- Not read: `ctm_compact`, overlays, `horizontal`, `vertical`, `top`, `random`, `repeat` and `fixed` methods, `biomes`, `heights`, block entity `name`, `innerSeams`, and texture-of-texture matching for `connect=tile` (it is approximated by block identity). Rules that need those are skipped and reported in the log.
- The properties parser and the 47-tile table are covered by plain-JVM tests (`VBV/test/run-ctm-core-tests.sh`); the face rendering has not been checked in-game against a connected-textures pack yet, so report anything that looks like the wrong edge tile together with the pack name.

### Custom skyboxes
Resource packs can replace the sky with OptiFine / MCPatcher **Custom Sky** layers. A pack puts `assets/minecraft/optifine/sky/world0/sky<N>.properties` (Overworld) or `.../world1/...` (End) next to one PNG per layer; older packs' `mcpatcher/sky/` folder is read too. The PNG holds the six cube faces in a 3x2 grid: the top row is bottom, top and south, and the bottom row is west, north and east (the layout of OptiFine's skybox template). Layers draw in number order over the vanilla sky and under the sun, moon and stars.
- Read: `source` (`~/`, `./`, `namespace:` and bare paths), `blend` (all nine modes), `startFadeIn` / `endFadeIn` / `startFadeOut` / `endFadeOut`, `rotate`, `speed`, `axis`, `days` / `daysLoop`, `weather`, and MCPatcher's `fade=false`.
- Not read yet: `biomes`, `heights`, `transition`, custom `sun.properties` / `moon_phases.properties`, animated sky textures (only the first frame is used), and the Nether (which has no vanilla sky pass to replace).
- The properties parser is covered by plain-JVM tests (`VBV/test/run-sky-core-tests.sh`); the skybox itself has not been checked against a pack in-game yet, so report anything that looks rotated or mirrored together with the pack name.

### Emissive textures and Custom Item Textures (CIT)
OptiFine-style **emissive textures** draw a fullbright second copy of models that have a `<texture>_e.png` companion; the suffix can be changed in `optifine/emissive.properties`. Entity models, armor layers and model-based block entities are covered.

**Custom Item Textures (CIT)** let a pack replace an item's model or baked sprites with rules in `assets/<namespace>/optifine/cit/**/*.properties` (older packs use `mcpatcher/cit/`). The client reads the common item rules: `items`, `texture`, `model`, damage and stack size, enchantments, `hand`, `weather`, `biomes`, `heights`, `mobs`, `professions` and common `nbt.*` conditions. A rule with an unsupported condition is skipped and logged, never half-applied.

Switch both features on or off under **Mods > OptiFine > Emissive Textures** and **Custom Item Textures (CIT)**. Closing the OptiFine page reloads the packs when either switch changed. The **OptiFine** switch in the Mods list and the pre-game launcher controls all switchable OptiFine features together. Armor and potion CIT, texture layers, regex NBT patterns and per-slot rules are not read; see [VBV/README.md](VBV/README.md#custom-item-textures-optifine-cit) for the full limits.

### Clouds

The client draws the stock 26.2 cloud pass again, including **Clouds: Fast/Fancy** and the cloud render distance. WebGL2 has no texture buffers, so the engine's cloud-cell list is uploaded to an `R8_SINT` 2D texture instead of the desktop texel buffer, and the shader translator rewrites the stock `rendertype_clouds.vsh` `isamplerBuffer` fetch to sample it. The desktop build keeps the real texel buffer.

Resource packs still control the look: `assets/minecraft/textures/environment/clouds.png` is read from the selected packs on every resource reload, and a pack's `shaders/core/rendertype_clouds.vsh` / `.fsh` override is compiled normally; the translator only rewrites the buffer-sampler declaration and its integer fetches. Neighbour flags wrap on the texture width, so non-square cloud textures are handled correctly too. A pack that overrides the cloud shader should keep the stock `isamplerBuffer CloudFaces` form; the setup kit's temporary `isampler2D` stub (a three-argument `texelFetch` that only reads row 0) is not a supported pack format. The experimental WebGPU backend (`?webgpu`) still has no cloud pass. The shader rewrite is covered by plain-JVM tests (`VBV/test/run-cloud-web-tests.sh`), and the real translator integration by `VBV/test/run-cloud-translator-tests.sh` (run after injection, as workflow 02 does). The translated cloud vertex and fragment shaders were also compiled and linked in a headless Chromium WebGL2 context, and an `R8I` texture upload plus a row-packed integer fetch were exercised there; the client itself has not been booted from this repository yet.

### Polytone pack colours (partial port)
Resource packs can recolour block models, the four biome colour functions and the map through [Polytone](https://modrinth.com/mod/polytone)'s pack format. The client reads the files itself and applies the colour parts; it is not the Fabric mod.
- **Block colormaps**: `assets/<namespace>/polytone/block_modifiers/<block>.json` with a `colormap` (a reference, an inline sampler, a single colour, or a compound keyed by tint index), or just `<block>.png` beside no JSON. Faces whose model has a `tintindex` take the sampled colour, including tint indexes the block has no vanilla tint source for.
- **Biome colours**: `colors.json` / `color.properties` under `assets/<namespace>/polytone/`; `biome_colors` can replace the grass, foliage, dry foliage and water functions with a colour or a colormap reference. Water's own surface colour follows a colormap only when its sampler does not need a position.
- **Map colours**: `map.*` palette entries and a block modifier's `map_color` are applied by the client's world map and minimap.
- **Samplers** support numbers, arithmetic, `sin cos tan abs floor ceil round sqrt pow min max clamp lerp`, `o.x` / `o.y` / `o.z`, `o.temperature` / `o.downfall`, `o.blockStateValue('age')` and the bare `temperature`, `downfall`, `zero`, `one` and `y_level` samplers. Random and noise functions, `biome_id`, `color_modifier` and non-`original` fallbacks are rejected with a note instead of guessed.
- **Not ported**: lightmaps, custom sky, biome variant textures, sounds, particles, GUI edits, item modifiers, block sounds and spawn egg colours. Target tags and nested modifier folders are not read. **Mods > Polytone** has the switch and a report of what loaded and what was skipped; press **F3+T** after changing packs.
- The parser and sampler maths are covered by `VBV/test/run-polytone-core-tests.sh` (149 checks); the game hooks were checked against the pinned Eagler source but the feature has not been run in a game yet. See [`docs/polytone.md`](docs/polytone.md) for the formats and the full limit list.

### Punchy resource packs
The client can play the first-person hand animations of **Punchy** resource packs such as HyperPunchy. Switch it on under **Mods > Punchy**; while it is on and a pack is loaded it replaces the client's own hand animations.
- Reads the pack's `punchy/animations`, `punchy/compat` and (optionally) `punchy/geo/player.geo.json`, and plays the right clip for attacking, mining, eating, drawing a bow, blocking and equipping items.
- It has not been run in the game yet: the maths and rules are covered by plain-JVM tests, but how the arm and held item sit still needs checking in the game (the item offsets on the Punchy page nudge it). Mining is detected approximately, and the `interaction` / `inspect` rules and the pack's camera shake are not used yet.
- See [`docs/punchy.md`](docs/punchy.md) for the files it reads, what triggers what and the known limits.

### Main Features

- Native Java-based VBV client modifications.
- OptiFine / MCPatcher connected textures (standard 47-tile `method=ctm`) for resource packs.
- Resource-pack custom skyboxes in OptiFine / MCPatcher format (Overworld and End).
- OptiFine-style custom entity models, emissive textures and Custom Item Textures (CIT) for resource packs.
- Herz-style client API and mod registration.
- Custom mod management interface.
- Integrated resource-pack client mods.
- Customizable brightness and gamma.
- Zoom controls.
- AppleSkin-style food information (Survival and Adventure only).
- Jade-style block and entity information.
- Shulker box previews.
- Armor HUD (hidden in Spectator mode) and additional HUD elements.
- Potion HUD with effect icons, amplifiers and remaining time; while it is enabled it replaces the vanilla effect icons.
- Inventory Sorter for the 27 backpack slots, or the open chest, barrel, ender chest or shulker box; partial stacks of the same item are merged into full stacks (normal pick-up clicks, hotbar untouched).
- Screenshot Manager: F2 captures are written into the storage folder's `Screenshots/` directory.
- Chat Heads: each player message shows the sender's head in chat
- BetterF3-style debug information.
- Mouse Tweaks.
- Minimap and explored-chunk world map.
- Custom filesystem storage manager.
- Per-server profiles.
- Resource-pack and datapack organization.
- Custom first-person functionality.
- Pressing F1 hides the whole HUD, including the VBV HUD overlays; press F1 again to show it.
- Browser-compatible standalone HTML output.

---

## Native VBV Architecture

One of the main goals of this project is to implement modifications natively rather than relying on external JavaScript mod loaders.

The client uses Java source injection to integrate the modifications directly into the Eaglercraft source before compilation.

### Native Client Modifications

| Modification | Functionality |
|---|---|
| AppleSkin | Food and saturation information (Survival and Adventure only) |
| Gamma Utils | Configurable brightness and gamma |
| Jade | Target information and position controls |
| Zoomify | Hold and toggle zoom |
| ShulkerBoxTooltip | Shulker box previews |
| Litematica | Schematics as a ghost with a layer view and rotation, plus Place blocks from the hotbar |
| BetterF3 | Expanded debug information |
| Better Advancements | 1:1 port of Better Advancements: full-window advancement tree with side tabs, zoom, drag, requirement details and saved scroll history |
| Enchantment Descriptions | A short description under each enchantment name in item tooltips |
| Armor HUD | Displays equipped armor information (hidden in Spectator mode) |
| Simple HUD Enhanced | Additional HUD functionality |
| Mouse Tweaks | Improved inventory interaction |
| Worldmap | Worldmap and explored-chunk mapping |
| Potion HUD | Active effect icons, amplifier and remaining time (replaces the vanilla icons while enabled; yielded to Status Effect Timer when that is on) |
| ShieldFixes | Fixes shield blocking for remote players and restores shield block/break sounds |
| ShieldStatus | Colours player shields by their status, with optional interpolation, grayscale textures and enabled/disabled/rising/using tints |
| Status Effect Timer | Effect duration, amplifier and timer text on the HUD (takes over from Potion HUD while enabled) |
| Inventory Sorter | Orders the 27 backpack slots or the open storage block and merges partial stacks (R by default) |
| Screenshot Manager | Saves screenshots into the storage folder and lists them |
| Chat Heads | Draws the sender's skin head beside each player chat line (only that message is indented) and in the Tab player list |

Every resource pack bundled from the `ModsPack/` directory is imported as its own embedded resource pack and listed in the Mods screen. Each one has its own on/off switch in the **Resource packs** section of the pre-game launcher's Mods page: turning a pack off stops it from supplying any resources on the next resource reload, and turning it back on restores them. Ordinary resource packs that players add, such as vanilla-style packs like Small Tools, always layer above the bundled VBV packs and imported mod packs so they can override their assets; the pack repository enforces the low-to-high order: base vanilla assets, bundled VBV packs, imported mod packs, ordinary resource packs. The base game Default pack stays below the bundled packs so the bundled packs still work. The Resource Packs screen hides the bundled packs because the pre-game launcher manages them. The switches are saved with the rest of the config and appear in the launcher; the 3D Skin Layers pack is one of these toggleable packs and its player models still go through the custom entity model pipeline.

Built-in mods have on/off switches in the pre-game launcher. The in-game Mods list shows their state but has no turn-off button; a mod that is off stays listed with its Config button dimmed. The switch is the same one the mod's own config page uses, so the two always agree, and the choice is saved like any other setting.

These features are registered through the native `VBVClient` system and displayed through the VBV Mods interface.

**Important:** These are native implementations and ports, not arbitrary Fabric mod JARs running inside the browser.

Shine was removed because its post-processing implementation caused rendering instability in Eaglercraft.

---

## Custom Mod Management

The client includes a native VBV Mods interface for managing integrated client modifications.

Modifications are registered during the build process and made available through the client rather than being loaded through an external JavaScript mod loader.

The project also supports configurable features and additional client-side functionality through its native mod architecture.

### Importable mods (.zip)

Mods can also be imported at runtime from **Mods → Imported Mods... → Import .zip**. An importable mod is a `.zip` with an
`info.json` (or a Fabric-style `fabric.mod.json`), an `items.json`, a `pack.png` and an `assets/` folder; it contains no code.
Mods that depend on Fabric Loader or Fabric API load because the client reports those as present (faked), while the
parts of Fabric API a data mod can really use — item settings, vanilla creative tabs, resource loading and item
registration — are backed by real code. A mod can add items, blocks, crops, effects, potions, HUD panels and crafting recipes, and (in `events.json`) rules that react to item use, block breaking, mob deaths and similar events with effects, items, sounds, particles or — once the player switches on **Allow cmds** — game commands (entities and tags are accepted but ignored). See
[`docs/importable-mods.md`](docs/importable-mods.md) for the format, the Fabric table, safe mode (`?nomods=1`, `?safe`) and the
limits, and `VBV/examples/` for three example mods (items; Fabric-style; events). Zips can also be dropped into a `Mods` folder inside the Storage folder: the game reads it at every start, so mods can be added, replaced and removed while it is closed (**Set folder** on the Imported Mods screen). A mod can also declare `permissions` (`hud`, `chat`, `commands`, `world_map`, `server`) so its details page shows what it uses before it is trusted, and `VBV/tools/check-mod.sh <mod.zip>` checks a zip's textures, tags, icon and limits with the same reader the game uses. `VBV/tools/mod-bundle.sh` builds and checks shareable `.vbvpack` packs and `vbvmods:` links, and **Open pack** on the Imported Mods screen reads one from the clipboard through the same verified installer. Mods can also ship `entities.json` and `worldgen.json`; both are read and checked, and the ores in `worldgen.json` are placed in newly generated chunks when you host the world (singleplayer or LAN). New mob types, plant patches and loot or spawn changes are still read only. Each mod has a per-server rule (**Servers** button: off, every server, or only chosen servers); when you join a server the client sends it a list of the enabled mods allowed there, plus the loader and Fabric API entries clearly marked as emulated. Forge, NeoForge and Quilt are accepted as faked dependencies only. It has not been run in the game yet.

### Resource pack options (Respackopts)

A resource pack that ships a `respackopts.json5` (the [Respackopts](https://modrinth.com/mod/respackopts) format, version 8 or newer) gets a Mod Menu-style settings button on its row in the **Selected** list of **Options → Resource Packs**: toggles, choices, sliders, numbers, texts, categories and presets. The pack's `.rpo` files then switch files or folders on and off, swap in fallbacks and fill `${placeholders}` in text files according to the choices, and the choices are kept in the browser (`vbv/rpo/`). Packs without a `respackopts.json5` are never touched. The condition language is a documented subset written from the public docs, and `Shaders`-capability packs and format 1–7 packs are not handled yet. See [`docs/respackopts.md`](docs/respackopts.md) for the format, the language, the limits and what differs from the original. The game-free core is covered by plain-JVM tests; it has not been run in the game yet.

OptiFine-style **shader packs** are being built in stages and are **not known to work in the game yet**. The reader for them (zip, includes, options, `shaders.properties`), a translator from their GLSL to WebGL2's GLSL ES, a pass plan (which buffers, which programs, in what order), an in-page runtime that runs that plan, and the game-side hook (a patch that hands the game's terrain draw list and level projection to the runtime, which draws the terrain through the pack and composes the result back into the game's main target; a **Shader Packs** screen under Options > Modded Settings to import and choose a pack) are written. The first three run on plain-JVM tests, the runtime and the page side of the hook in a headless browser (Complementary Reimagined runs end to end there), and the game-side Java is compile-checked against the game's real source and its patch applies to the generated game; **none of it has been run in the game**, so expect a first run to need fixes. Shadows are drawn (from the terrain sections the game has already built, within the pack's shadow distance; a **Shadows** switch on the screen turns them off because they are slow), and the pack's own sky is drawn (a **Sky** switch next to it; no sun or moon quads or stars yet), and the terrain's face normals are worked out on the page instead of every face pointing up. The runtime reuses its uniform buffers and draw matrices, caches framebuffer checks and checks GL errors once per frame, and supplies `velocity` as zero, smoothed `centerDepthSmooth`, `worldDay` and `moonPhase`. Terrain sections reuse the frame's view inverse and normal matrix, write their model-view and inverse matrices straight into the float uniform buffers, upload the normal matrix once per program and frame, and skip passes for empty layers. The **Options...** button on the Shader Packs screen edits the switches, choices, constants with a list and profiles that the pack names on its screens, sliders or profiles; the choices are saved per pack and the pack starts again when the screen closes. Entities, the hand, particles, weather, clouds and block ids are still not drawn by the pack yet, and sliders or constants without a list are not drawn on the options page. The staged plan is in [`docs/shader-packs.md`](docs/shader-packs.md). Shader packs are never stored in this repository.

An example pack that uses every kind of option is in `VBV/examples/packs/respackopts_demo`; `python3 VBV/examples/build_example_packs.py` builds it into a zip you can import.

---

## Server-side mods

The [`ServerSideMod/`](ServerSideMod/) folder holds **server-side Fabric 26.2 mods**. They run on a Fabric 26.2 server and need no client mod.

- **Required mods (`vbv-required-mods-1.0.0.jar`)**: reads the mods list a VBV client sends on joining, checks it against `config/vbv-required-mods.json` and asks the client to install anything missing. It also provides `vbvclient:mod_data` for imported client mods. See [`ServerSideMod/README.md`](ServerSideMod/README.md).
- **Dungeon dimension**: part of the same jar. `/dungeon` opens a difficulty menu for four connected room-and-hallway dungeons in the custom `vbv_required_mods:dungeon` dimension: **Coal Caverns** (normal CoalCave cave rooms), the **End Citadel** (End City rooms and bridges), the **Hard Dungeon** (the supplied HardDungeon layout rebuilt in the Abyss theme with illagers, Abyss mobs and 10x stats) and **Boss Rush** (all 10 bosses plus 4 Abyss variants in the Abyss arena, 10x stats). The dungeon is one run of rooms joined by 3-block hallways, not floors; before entry every mob in the player's lane is killed. Kill all ordinary mobs, then the final boss, and step on the gold exit pad to return to spawn. There is no shop floor inside the dungeon: `/dungeon shop` opens the token shop anywhere (for example at server spawn) once you clear a dungeon, with stock improving every clear and God Apples at 10+ clears. Dungeon blocks cannot be broken, players can place and break only their own blocks, keep inventory is active only inside the dungeon, a dungeon death ends the run and respawns you normally, dropped items and old mobs are cleaned up per lane, and optional LuckPerms chat titles unlock by clearing difficulties (True Demon for all four). See [`ServerSideMod/README.md`](ServerSideMod/README.md#dungeon-dimension).

---

## Eaglercraft Filesystem Storage

The client includes an expanded browser storage manager.

It uses the Chromium File System Access API when available, while retaining the existing browser storage system as a fallback.

### Storage Features

- **Import Existing Storage:** Connect an existing folder without copying its contents.
- **Choose New Storage Folder:** Create a new managed storage directory.
- **Reconnect Existing Folder:** Reconnect a previously selected folder when browser permissions allow.
- **Storage Information:** View managed file sizes and browser storage estimates.
- **Write Protection:** Detect filesystem write failures and report errors.
- **World Map Backups:** Preserve previous world-map versions.
- **World Backups:** A `.vbvworld` copy of a singleplayer world is written to `Worlds/` after it closes, and the Worlds screen can back up, list and restore one. A restore always lands in a new save folder, so an existing world is never overwritten.

### Managed Directory Structure

When a new storage folder is created, the client organizes its files into the following structure:

```text
Eaglercraft/
├── Worlds/
├── WorldMap/
├── Resource Packs/
│   ├── Global/
│   └── Servers/
├── Datapacks/
│   ├── Global/
│   └── Servers/
├── Server Profiles/
├── Backups/
│   └── WorldMap/
├── Screenshots/
├── Cache/
└── Settings/
```

### World Map Storage

The explored-chunk world map uses the filesystem bridge to read and write per-world map data when a folder is connected.

Map writes are coalesced to reduce unnecessary filesystem operations.

Previous map versions are preserved under:

```text
Backups/WorldMap/
```

### Server Profiles

Server profiles allow individual servers to have their own saved configuration.

Profiles store:

- Server addresses.
- Selected global resource packs.
- Server-specific resource packs.
- Selected global datapacks.
- Server-specific datapacks.
- Graphics preferences.
- Performance preferences.

This provides the foundation for keeping different server configurations separate.

### Storage Limitations

Some browser restrictions still apply:

- Browsers do not expose the exact remaining free space of an arbitrary selected folder.
- Folder permissions may need to be granted again after restarting the browser.
- IndexedDB is still required for saved folder handles and fallback metadata.
- Singleplayer world saves still live in browser storage, because the game writes them synchronously and a picked folder is asynchronous. The client copies a closed world into `Worlds/<name>.vbvworld` instead, and restores from that copy. A world is not saved into the folder while it is open.
- Automatic application of stored resource packs, datapacks, and server settings still requires integration with the corresponding Eaglercraft runtime systems.

---

## Resource-Pack Compatibility

The build system integrates resource-pack assets into the client while protecting important Eaglercraft resources.

Special handling is used for font resources because incompatible font overrides can cause characters to render as unknown-glyph rectangles.

The build preserves the core Minecraft font atlas while supporting additional font assets and custom glyph providers.

### Included Resource Assets

- AppleSkin default saturation atlas, bundled as a base resource so the overlay still draws when the Unique Dark UI pack is disabled. Unique Dark overrides it while enabled.
- Embedded resource-pack client modifications.
- Custom font resources.
- Animated menu panoramas (one entry per file in `VBV/panorama/`).
- Six panorama faces when available.

### Menu panoramas

Drop any `.mp4`, `.webm`, `.mov`, `.gif` or `.png` into:

```text
VBV/panorama/
```

On the next build every file is converted to numbered frames (5 fps, up to 1280 px wide) and shows up
in **Extras > Panoramas** under a name made from the file name (`LoadingScreenNight.mp4` becomes
"Loading Screen Night"). The choice is saved with your settings. `panorama_overlay` is the default;
the **Minecraft** card in Extras switches back to the vanilla panorama. Only a short ring of frames
is kept in memory at a time, so long clips cost build size (PNG frames) rather than game memory.
When a stored panorama is selected, the menu draws that frame and skips the 3D camera panorama that
used to sit underneath it; and if the menu still renders below about eight FPS with Motion on, the
overlay holds its current frame for the rest of the session so it is not also paying a decode,
a texture upload and a second full-screen blend (the saved Motion choice is unchanged).

Frame quality is a size trade-off, and it is also load time: the game downloads and unpacks every frame of
every clip when it starts. At 10 fps and 1280 px the four bundled clips came to about 152 MB of a 178 MB
assets pack. The frames are now stored at 5 fps and the game fades the next frame in over the current one
(on the bundled clips the blended frame is within 34-42 dB PSNR of the frame that was dropped, so slow camera
moves still look smooth); `panorama_overlay` keeps 1280 px, the other clips use 1024 px. The settings live in
the `env:` block at the top of `.github/workflows/02-compile-eagler-vbv.yml`:

| Setting | Default | Effect |
| --- | --- | --- |
| `VBV_PANORAMA_WIDTH` | `1280` | Width of the default panorama (`1920` is sharper on a 1080p screen, ~1.7x the size) |
| `VBV_PANORAMA_EXTRA_WIDTH` | `1024` | Width of every other clip |
| `VBV_PANORAMA_FPS` | `5` | Stored frames per second (the game blends between them) |
| `VBV_PANORAMA_DITHER` | `sierra2` | `sierra2`, `sierra2_4a`, `floyd_steinberg`, `bayer` or `none` |

The fastest start is to keep only the clips you actually use in `VBV/panorama/`.

## Main menu (2.0.0)

The title screen is a compact, left-aligned list of wide-spaced capitals (PLAY, SINGLEPLAYER, MODS,
OPTIONS) over the panorama, with **EXTRAS** in the bottom-right corner. The selected row gets a light
highlight bar with a slanted edge; hover with the mouse or use the up/down keys and Enter. No version
or credit text is drawn at the bottom of the screen. The wordmark, rows and text are sized from the GUI
height (row pitch about 5.6% of the screen height, label capitals about 1.9%) so the menu looks the same
proportion at any window size or GUI scale (a lower GUI scale just makes the text sharper).

- After the game finishes loading you land on a "press any button to begin" screen over the panorama
  (once per launch). The bottom-left corner shows how long the resource reload took.
- The top-right corner has a **notification bell**. It is only part of the main menu: the first time
  the menu appears it asks the public GitHub Releases API for
  `melonman106/Eagler-26.2-Client`, and when a newer release exists the bell shows an unread badge.
  Clicking the bell opens the notification list (client updates, saved screenshots and Modrinth
  updates); an announcement that was already shown is remembered, so it is not repeated every
  launch. Each row has a small **X** on its right edge that dismisses that notification. Hovering the
  bell shows its tooltip. The panel is drawn above the menu and closes when you click outside it.
- The early-load boot page that prints "Unpacking assets..." uses the same monochrome Mojang
  screen as the in-game loader: a pure black page with the white "Mojang Studios" wordmark in the
  centre, a white percentage readout above the bar and a white frame with a white progress fill
  near the bottom, so a cold start is one continuous screen instead of two white pages followed by
  the real one. The bar and the percentage count through the values in between the reported steps
  (1, 12, 54, ...) instead of only jumping from 20 to 40. The legacy launch countdown page (not
  shown by the shipped launcher) draws the same logo and bar.
- The world-loading screens use the same monochrome Mojang screen: while the integrated server starts
  ("Starting up integrated server", "Preparing spawn area") and while the single-thread path builds
  terrain, you get the pure black backdrop, the white "Mojang Studios" wordmark, the percentage
  above the bar and the white bar instead of the old VBV gold look, tiled dirt screen, chunk map
  and thin green vanilla bar. The percentage eases through the numbers in between coarse progress
  reports (1, 12, 54, ...). The elapsed timer and Cancel button stay on the integrated-server
  screen, and the first worldgen bursts are shorter (48 ms instead of 128 ms), so the page repaints
  more often while the spawn area is generated.
- The game opens on the main menu. The profile/skin screen that upstream puts in front of the title
  screen is skipped at start-up (it is still one click away on the title screen and in Extras > Hero).
- **Loading screen**: while resources reload, the red Mojang screen is replaced by a black screen
  with the white "Mojang Studios" wordmark in the centre, the percentage readout above the bar and
  a white frame with a white progress fill near the bottom, matching the classic monochrome Mojang
  loading screen. It is drawn with two logo blits, one text line and a few flat rectangles per frame
  so it stays cheap on low-power machines. The asset pack is one compressed stream that used to be
  unpacked in a single blocking call, which froze the tab for seconds on a slow machine; it is now
  unpacked in 24 ms slices (only after the first 1.5 s, so fast machines pay nothing) and the bar
  moves through it, with the asset count and unpack time written to the log. The page that appears before the game starts (the browser
  page and WebAssembly download) is not part of it.
- **Extras** has a sidebar: Panoramas, Hero (skin and name), Friends, Party, Storage and Appearance
  (accent colour).
- **Options > Resource Packs** now has a **Modrinth** icon in the top-right corner (the Modrinth mark from
  `VBV/PackIcons/modrinth.png`) that opens the Modrinth pack browser. The footer keeps only
  *Import Pack...* and *Done*. The bundled `ModsPack` resource packs have their own **Resource packs**
  section on the pre-game launcher's Mods page, where each one can be switched on and off; other resource packs still work through Options > Resource Packs
  exactly as before. Installs also fetch the pack's **required dependency packs** (up to eight, three
  levels deep) and queue them behind it, so a pack that depends on another one works on the first
  try. The browser's **UPDATES** button compares every pack it installed with the newest Modrinth
  version and offers a one-click update; found updates are also added to the main-menu notification
  centre.

Resource-pack client modifications are imported from `ModsPack/` during the build.

---

## Friends (Cloudflare Worker + D1)

The Friends icon button on the pause menu and Extras > Friends open a friends list: add players by name, accept
or decline requests, and see who is online and which server they are on. It is backed by a small Cloudflare
Worker with a D1 (SQLite) database, in [`cloudflare/vbv-friends`](cloudflare/vbv-friends).

- **Accounts are anonymous.** The first time, you pick a name (it defaults to your Eagler name). The browser
  creates a random account key; only a hash of it is stored. Names are first come, first served, because
  Eaglercraft has no account system to check them against. **Copy key** saves the key so the account can be
  restored in another browser with **Sign in with name + key**.
- **Presence** is a heartbeat every 30 seconds with the server address (or "Singleplayer"). **Appear: offline**
  hides you and your server from friends. Nothing else about you, and no IP address, is stored.
- **The screen** is laid out like the official Mojang 26.4 friends menu: the *Friends* and *Requests* tabs,
  the profile strip, the *Enter Profile Name* add row with sort and presence buttons, 29 px rows with the 26 px
  face and presence line, Accept / Reject / Cancel on requests, the empty-list picture and the footer links
  *Appear offline* / *Copy key* / *Sign out*. Typing in the add box filters the list and the send button sends
  a friend request. The list is ordered the official way (people in a voice chat or on a server first, offline
  friends last, then A-Z); the sort button switches to A-Z only. The voice chat strip under the list has
  START / MUTE / LEAVE and shows who is in the call. Clicking a friend opens the Player Options screen with
  *Join Voice Chat* and *Remove Friend*; removing a friend and signing out ask for confirmation on the dark
  friends confirm screen first. A click outside the panel closes it, as in the official screen.
- Limits: 100 friends, 50 waiting requests, and rate limits on registering and sending requests.

### Deploying the Friends service (one time)

Nothing is created in your Cloudflare account until you run the workflow yourself.

1. In Cloudflare, create an API token with **Workers Scripts: Edit** and **D1: Edit** permissions, and copy your
   account id (Workers & Pages overview).
2. In this repository, Settings > Secrets and variables > Actions, add the secrets `CLOUDFLARE_API_TOKEN` and
   `CLOUDFLARE_ACCOUNT_ID`.
3. Actions > **06 - Deploy VBV Friends** > Run workflow. It runs the tests, creates the `vbv-friends` D1
   database if it does not exist, applies the migrations, deploys the Worker and checks `/health`.

The Worker is called `vbv-friends`, so it is served at `https://vbv-friends.<your-subdomain>.workers.dev`. The
client assumes the subdomain of the existing party relay (`u2471966200`); if yours differs, paste the address
shown in the workflow summary into the service address box on the Friends screen while signed out.
To run the tests locally: `cd cloudflare/vbv-friends && npm test` (Node 22; they use the real schema and also run the
browser bridge from `VBVFriends.java` against the Worker).

### Voice chat (Cloudflare Realtime)

Friend voice chat uses Cloudflare Realtime: a friend who is in a room shows *In a voice chat* in the list and
gets **Join Voice Chat** on the Player Options screen, and everyone in the room is listed with a dot that lights
up while they talk. In game, a small panel on the right edge shows whether you are muted, the mute key (default
**B**, rebindable in Options > Modded Settings > Keybinds) and who is speaking. The **Voice chat menu** key
(default **J**, rebindable in Options > Modded Settings > Keybinds) opens the in-game voice chat (joining, groups,
password groups, microphone settings); the voice screen is not in the pause menu. It follows the layout, colours
and controls of Simple Voice Chat, with its own code and icons.

- **Who can join:** only friends of someone in the room, up to 8 people. Starting or joining needs a Friends
  account and microphone permission, and the page has to be served over `https://` (browsers refuse the
  microphone otherwise).
- **How it works:** the browser sends your microphone to the Cloudflare Realtime SFU and plays everyone else's
  from it; the audio does not pass through the Worker. The Worker only creates the sessions (it holds the Realtime
  app secret, so the secret is never in the game) and keeps the room list in D1. A call ends when you leave, close
  the page (the browser tells the service right away), or the service stops answering for about 15 seconds; if a
  browser simply vanishes, the room drops it after about 45 seconds.
- **Not included:** positional (in-world) audio, push-to-talk, per-person volume.
- **School and other restricted networks** often block direct WebRTC. Without a TURN key the call may fail with a
  message saying so; adding one (below) is the fix. Voice also needs the microphone to be allowed for the site,
  which a managed device can block.

Setup (once, after the Friends service is deployed), in the Cloudflare dashboard:

1. Realtime > SFU > **Create application**. Copy its App ID and App Secret.
2. Optional but recommended: Realtime > TURN > **Create key**. Copy its Key ID and API Token.
3. Add repository secrets `CF_REALTIME_APP_ID` and `CF_REALTIME_APP_SECRET` (and `TURN_KEY_ID` and
   `TURN_KEY_API_TOKEN`), then run **06 - Deploy VBV Friends** again. The workflow summary says whether voice and
   TURN are ready; until then the voice buttons report that the service is not set up.

The Worker's voice routes and the browser bridge in `VBVVoice.java` are tested together
(`cloudflare/vbv-friends/test/voice.test.mjs`, `voice-bridge.test.mjs`) with a simulated Cloudflare SFU and a
simulated browser (WebRTC, microphone and audio output are fakes). Real audio over a real network has not been
tried yet.

## HUD, diagnostics and performance controls

- **HUD Editor** (Mods screen) cycles through the overlays that can be dragged: the Jade target
tooltip, the Simple HUD information block, the FPS meter and the Potion HUD. Each one is shown at its real size and
position, the offset is saved on mouse release, and **Reset position** puts the current overlay back
where its anchor puts it. The minimap is not part of the editor; its own config page no longer links
there either.
- **Options > Modded Settings > Diagnostics...** prints the frame breakdown, what the resource packs
supplied (models found, baked rigs, layer followers, remembered poses), the LOD mesh and sample
counts, and the heap state. **Copy** puts the same text on the clipboard.
- **Auto Quality** lowers the render distance while the smoothed FPS stays under 42: one chunk at a
  time normally, two at a time below 25 FPS, down to a floor of 2. Below 22 FPS it first switches LOD
  off, because the far-terrain mesh can cost more than the chunks it hides. It walks the render
  distance back up to where it started once the frame rate recovers, at least eight seconds between
  changes, saved like any other setting. If the frame rate stays below 15 FPS for two windows
  (about four seconds), it applies **Low-End Mode** once instead of slowly stepping down.
- **Low-End Mode** (Modded Settings) is the one-click profile for a machine in single-digit FPS. It
  starts from the engine's web `FAST` preset and goes below it: render distance 2, simulation 3,
  clouds off, particles minimal, entity distance 0.5, biome blend 0, ambient occlusion, entity
  shadows, the vignette and the menu background blur off, LOD off, custom entity models,
  animations and connected textures off, auto quality and entity culling on, world-map terrain
  capture off, a still menu
  backdrop and the FPS meter on. Every value is an
  ordinary setting that can be raised again afterwards; nothing here is permanent. The older
  **Performance Preset** name still applies the same profile.
- **20 Chunk Mode** (Modded Settings) is the profile for a long view in a tab with a small heap
  (Chromium gives this page about 2 GB). It applies the engine's web `FAST` graphics preset for the
  fill-rate options, then sets the render distance back to **20**, so the view gets longer, never
  shorter: clouds, particles, ambient occlusion, entity shadows, biome blend and the vignette are the
  cheap-wins, and the optional client extras that double the work are trimmed on top. Far-terrain
  LOD, connected textures, long-range custom-model animation, the minimap and explored-map sampling
  are off, its LOD cache is dropped, entity culling and the heap watchdog stay on, and Auto Quality
  is switched off so the 20 chunks are not quietly walked back down. Sky, textures, HUDs and the
  simulation distance are not touched; the FPS meter is off until you switch it back on. Every value
  is an ordinary setting, so anything can be raised again afterwards.
- **Memory** figures come from the browser (`performance.memory`) when it exposes them, because
  `Runtime.maxMemory()` is constant-folded to a meaningless donor value inside TeaVM. Chrome gives
  this tab about 2 GB of heap on an 8 GB machine, the embedded asset pack lives in that same heap, and
  the page cannot raise the limit, so the client measures against the real number instead of a fake
  one. The watchdog sheds the far LOD cache once the heap passes 78 % or has under 256 MB free, and
  drops LOD altogether after three sheds, rather than let the tab be killed with the session in it.
  **Diagnostics** includes a heap audit (heap used, limit and free, LOD cache size, panorama frame
  count, entity counts) so it is clear which cache is worth shrinking.
- **LOD** remembers its sampled terrain in browser storage, so far terrain is drawn immediately on
the next visit instead of filling in as you explore. The saved set is capped at 8192 chunks around
the player (under a megabyte). The three levels reach 32, 64 and 128 chunks, and the first ring
always starts two chunks inside the real render distance, so the far terrain stacks with any render
distance you pick - including 30. The mesh has a quad budget that follows the frame rate: below
about 45 FPS it drops to 70k quads (and below 30 FPS to 40k) and stops rebuilding until the camera
has moved 96 blocks, so the far terrain costs least when the machine can least afford it.
- **Entity Culling** also drops anything outside the camera's view cone, before the block ray walk:
  this covers the near range the block test skips, and everything far above, below or behind the
  crosshair. The cone uses the widest half-angle a screen can show (about 82°, enough for a 32:9
  window at maximum FOV) plus the object's own radius, so it never removes something on screen; the
  ray-walk distance limit stays at 96 blocks because a longer walk would cost more than it saves.
  The cone test compares squared terms (no square roots), and the box and distance checks run before
  the glowing and passenger checks.
- **WASM calls and global lookups (with or without shader packs).** The WebAssembly export guard
  (`patch_wasm_i64_guard.py`) copies each export once into a plain object of fixed-arity wrappers, so a
  normal call has no exports Proxy, Map lookup or rest array; the BigInt retry search runs only after a
  TypeError that mentions BigInt or i64. The global-name resolver (`patch_final_runtime_resolver.py`)
  returns one- and two-part names without an iterator or a loop.
- **Custom models** refresh far rigs every second or third frame and put the last pose back on the
frames in between, so distant animated mobs cost less without snapping to the vanilla pose.
- **FPS meter** adds the chunk build / upload / terrain draw phases, the LOD mesh size and rebuild
time, the auto-quality line and a low-memory warning.
- **BetterF3** (F3) is a native port of the mod's layout: gold section titles, dim `Label:` with a
bright value, a left/right split, and sections for the player, the world, the targeted block or
entity, the system and rendering (with the frame breakdown and LOD state).
Each section can be switched off in Mods > BetterF3; the compact layout tightens the spacing.
- **Shields**: a pack written for 1.20 that ships `models/item/shield.json` parented to
`builtin/entity` has that file skipped at build time. The parent was removed in this version, and its
old display transforms turn the shield the wrong way round, so the game's own special shield renderer
draws it (with the pack's textures) in the vanilla orientation. The build fails if such a file is ever
copied again. A pack that replaces the shield's item definition (`items/shield.json`, as Enchantment
Outlines does for its glowing overlay) also gets the game's own 180 degree shield rotation put back on
every special shield model, because without it the shield faces the player instead of the world.

- **ShieldFixes** is a native port of the 26.2 Fabric mod. It syncs remote players' shield use and
arm poses, adds the missing block and break sounds for remote shields, and handles shield break-sound
attribution and explosion block sounds. Its **Factor delay** switch is in its config page.
- **ShieldStatus** is a native port of the 26.2 Fabric mod. It colours player shields by status
(enabled, disabled, rising and using) with optional colour interpolation and grayscale textures, and
lets the player choose which players are shown. The original mod's custom cropped banner textures are
not shipped; the shield colours are still drawn with the vanilla shield model, and each colour cycles
through a fixed palette in the config page.
- **Status Effect Timer** is a native port of the 26.2 Fabric mod. It draws the remaining duration,
timer text and amplifier on the HUD effects. While it is enabled it takes precedence over the built-in
Potion HUD so the two rows do not overlap; turning it off brings the Potion HUD back when that is on.
All three mods have config pages for their options and per-instance on/off switches in the pre-game
launcher.

## Herz Client API

The project includes a lightweight Herz-style client API integrated with VBV.

It provides an organized registration system for client-side modifications.

Core components include:

- `HerzMod`
- `HerzModRegistry`
- `HerzClient`
- `HerzVBVBridge`

The API handles mod registration and connects the client initialization process with the native VBV system.

This implementation is designed for the Eaglercraft 26.2 environment rather than relying on an incompatible upstream implementation.

---

## Eagler Fabric Compatibility Layer

The project includes a lightweight Fabric compatibility layer for manually porting client-side modifications.

Location:

```text
VBV/src/main/java/com/melonman106/vbvclient/fabriccompat/
```

It provides browser-safe implementations and compatibility interfaces for selected Fabric APIs.

### Supported Components

- `FabricLoader`
- `ModContainer`
- `ModMetadata`
- `Version`
- `ModInitializer`
- `ClientTickEvents`
- `ClientLifecycleEvents`
- `KeyBinding`
- `KeyBindingHelper`

Additional compatibility hooks include:

- Screen events.
- HUD rendering callbacks.
- Resource reload events.
- Client lifecycle integration.
- Keyboard input registration.

**This is not the official Fabric Loader or Fabric API.**

It does not load arbitrary Fabric mod JARs. It is a compatibility layer intended to help manually port selected functionality into the native Eaglercraft environment.

`FabricLoader.getInstance()` also reports the faked Fabric pieces (`fabricloader`, `fabric-api` and its modules, `minecraft`, `java`) and every imported mod that loaded, so a dependency check on them succeeds. See [`docs/importable-mods.md`](docs/importable-mods.md) for what is real, partly real or faked.

---

## Experimental Litematica Support

The repository also contains experimental work toward bringing Litematica functionality to Eaglercraft.

The separate preparation workflow imports upstream Litematica and MaLiLib source snapshots and generates a compatibility audit.

The current browser-compatible implementation covers the ghost view and block placement:

- Imports `.litematic` files: gzip NBT, both of Litematica's packed block-state layouts, and regions with a negative size.
- Reads the palette (with block properties), the block states and the union box of all regions.
- Draws the schematic as a translucent ghost with a bright frame at the origin, a one-layer view, a 90° rotation and a move-to-player control.
- **Place blocks** (in the Schematics screen, or the Config button of Litematica in the Mods list) builds the schematic near the player. Every couple of ticks it finds the nearest schematic block inside your reach that is air or replaceable in the world, switches to the hotbar slot with the matching block item and uses normal right-click placement. Blocks with no matching hotbar stack are skipped and listed on the screen. Block-state properties are not copied, so stairs, logs and similar blocks face the default way for the clicked face, and there is no undo yet.
- Shows the dimensions, the palette, the block count and how many blocks Place blocks has placed. **N** opens the screen in a world, or use Options > Modded Settings > Tools > Schematics. **H** turns the ghost on or off while you play, and the **Ghost** button on the Tools page does the same. Change both keys in Options > Modded Settings > Keybinds.

Litematica is listed in the Mods screen with the other native mods, has an on/off switch in the pre-game launcher like them, and its Config button opens the Schematics screen. Selection tools, blockstate-property decoding, tool requirements and undo are not implemented yet. The screen and Place blocks have not been run in the game yet on the machine that wrote them, because this repository has no full build there.

Remaining work includes turning a palette entry back into a real block state, placement with an undo, and additional configuration features.

The upstream Fabric JARs are reference builds only and are not injected into the browser client.

---

## Building the Client

The project uses GitHub Actions to compile and package the client.

You do not need to install Java, Gradle, or Node.js locally to run the repository's GitHub Actions workflows.

### Build Workflow

The repository has three client build workflows:

| Workflow | Purpose |
|---|---|
| `02 - Compile HTML (Eaglercraft 26.2 VBV + Herz)` | Builds the native VBV + Herz browser client, then boots it headlessly |
| `compile 26.4.1 fast` | Builds the Eaglercraft 26.4.1 client from the 26.4-SRC patcher source with the VBV mods, launcher and resource packs |
| `03 - Compile Signed Web Bundle (.swbn)` | Packages the browser build from workflow 02 as a signed Chrome Isolated Web App |

The build workflows can be started by hand and use the branch they are started from
(select `Dev-Beta` instead of `main` for development builds). Workflow 03 starts
automatically after a successful 02 run, or can be run manually against the latest
successful 02 build on the selected branch (or a specific build run ID).

The repository also has the `publish to pages` workflow. It does not build the
client. After a successful `compile 26.4.1 fast` run on `main`, it publishes the
split web build to GitHub Pages. You can also start it by hand; see
[Eaglercraft 26.4.1 Build](#eaglercraft-2641-build).

### Step 1: Compile the Client

1. Open the repository's **Actions** tab.
2. Select `02 - Compile HTML (Eaglercraft 26.2 VBV + Herz)`.
3. Select **Run workflow**.
4. Type the **Client version** the build should report (for example `2.5.0`; default `2.0.0`).
   It is stamped into `VBVClient.VERSION`, shown on the world-loading screens, in the Mods list
   and in F3, and it is the version the GitHub release check compares against, so a release tagged
   `2.5.0` is not offered as an update to a `2.5.0` build.
5. Wait for the build to finish successfully.

The workflow performs the following operations:

1. Checks out the VBV project.
2. Retrieves the pinned Eaglercraft 26.2 u2 workspace.
3. Sets up Java 25 and Node.js 24.
4. Restores and verifies the resource overlay.
5. Installs image-processing dependencies.
6. Injects VBV and Herz client modifications.
7. Imports and verifies resource-pack client modifications.
8. Compiles the modified Java sources.
9. Builds the WebAssembly client.
10. Packages the standalone HTML.
11. Verifies the generated client.
12. Uploads the build artifacts.

### Step 2: Retrieve the Standalone HTML

When workflow 02 finishes, open its run page and download the
`Eaglercraft-26.2-VBV-Herz-Single-HTML-<run id>` artifact. The standalone client
inside it is:

```text
eaglercraft-26.2-vbv-herz.html
```

### Step 3: Compile the Signed Web Bundle

Workflow `03 - Compile Signed Web Bundle (.swbn)` packages the browser build from a
successful workflow 02 run. It starts automatically when 02 completes; to package an
older build, run it manually and optionally pass that build's run ID. It produces:

```text
eaglercraft-26.2-vbv-herz.swbn
eaglercraft-26.2-vbv-herz-swbn.txt
```

Download `Eaglercraft-26.2-VBV-Herz-SWB-<run id>` and install the `.swbn` from
`chrome://web-app-internals` (with the Isolated Web App developer mode flag enabled)
using **Install IWA from Signed Web Bundle**. The bundle contains its own web app
manifest at `/.well-known/manifest.webmanifest` plus 192, 512 and maskable 512 icons
generated from `VBV/pack.png`.

The Web Bundle ID is derived from the signing key, so the app identity is stable only
if the key is. Add a repository secret named `IWA_SIGNING_KEY` holding an Ed25519
private key in PEM form (or the base64 of that PEM). To keep the key encrypted at
rest, also add `IWA_SIGNING_KEY_PASSPHRASE`:

```bash
openssl genpkey -algorithm Ed25519 -out private_key.pem
openssl pkcs8 -in private_key.pem -topk8 -out encrypted_key.pem
```

Without the secret each run signs with a fresh key and gets a new Web Bundle ID (so
it installs as a new app). The workflow summary prints the ID and `isolated-app://`
origin used for that run.

Chrome applies its Isolated Web App content security policy to the bundle, which is
stricter than a normal page (inline scripts are blocked and `blob:` workers are not
allowed). The `.swbn` is packaged for IWA testing; the website and standalone HTML
remain the supported clients until the shell is adapted to that policy.

### Eaglercraft 26.4.1 Build

The `compile 26.4.1 fast` workflow is the only Eaglercraft 26.4.1 build workflow. It
builds the client from source made by the 26.4.1 patcher
([melonman106/26.4-SRC](https://github.com/melonman106/26.4-SRC), pinned in the
workflow). Start it from the **Actions** tab. It checks out the patcher at the pinned
commit, runs `VBV/tools/build-26.4-src.sh` to port the 26.2 source patches and create
the 26.4.1 source project, applies the 26.4 web overlay, and then injects the VBV
client with `VBV/patch/apply_vbv_patch_26_4.py`: the VBV sources from `VBV/src-26.4`,
the VBV resources, mod icons and panorama, the embedded `ModsPack` resource packs, the
boot splash, the pre-game launcher, and the 26.4.1 hooks for the HUD, menus, keyboard,
world, rendering and container screens. `VBV/test/check_26_4_injection.py` then checks
that every hook, source, icon, pack, font, atlas and web-shell marker is present. The
workflow compiles the game Java with Java 25, checks the 26.4.1 items, blocks and mobs,
builds one lean standalone HTML client (no background-music pack), and injects the VBV
runtime console. The optional `client_version` input sets the version shown in the
client (default `2.0.0`).
Download the `Eaglercraft-26.4-Single-HTML-<run id>` artifact:

```text
eaglercraft-26.4.html
```

The workflow does not make or upload the optional music resource-pack ZIP. The
artifact holds only the HTML file.

The workflow also prepares the split web build of the same client (`index.html`
with the runtime, Wasm and EPK files) and uploads it as the
`Eaglercraft-26.4-Web-<run id>` artifact. The split page gets the same VBV
runtime fixes as the single HTML file: the runtime console, the storage tools,
the low-memory worker bootstrap (the server Wasm compiles on the first world
launch, mesh workers use `?workers`), the i64 guards, the Mods and launcher
waits, and the TeaVM async i64 bridge in `classes.wasm-runtime.js`. The
`publish to pages` workflow (`.github/workflows/publish-to-pages.yml`) runs after
every successful `compile 26.4.1 fast` build on `main` and publishes that split
build to GitHub Pages. It can also be started by hand with a build run id. Set
its `build` input to `single` to publish the
`Eaglercraft-26.4-Single-HTML-<run id>` file as `index.html` instead, or leave it
on `auto` to use the split build and fall back to the single HTML file when the
run has no split web artifact. Older successful runs (made before the split build
was added to the workflow) have only the single HTML artifact, so `auto`
publishes that file until a new `compile 26.4.1 fast` run finishes. Both
published pages carry `vbv-sw.js` beside
`index.html`: the service worker adds the cross-origin isolation headers that
GitHub Pages cannot set, and it keeps the site files in the browser cache so
later visits load the Wasm, EPK and runtime files from disk instead of the
network. The cache is named after `vbv-build.txt`, so a new build replaces the
old cache; `index.html`, `vbv-build.txt` and `vbv-version.txt` still go to the
network first. The split site leaves out the precompressed `.br` and `.gz`
copies because Pages serves the raw files. Set **Settings > Pages > Build
and deployment > Source** to **GitHub Actions** once before the first
deployment.

The `Eaglercraft-26.4-Src-<run id>` artifact holds the generated 26.4.1 source
project and its port report.

The workflow builds from the patcher every time, so there is no stored source
snapshot to refresh. Change the patcher pin (`SRC_26_4_COMMIT`) in
`.github/workflows/compile-26.4.1-fast.yml` to move to a new patcher commit; the
input hashes in `VBV/tools/build-26.4-src.sh` must match that commit.

The ViaVersion version list (the Via button on a server) shows the exact Java Edition
releases for every protocol, such as `1.20.3-1.20.4` with `protocol 765` on the right.
The release names and protocol numbers are in `VBVReleases.java`; they come from the
`version.json` inside the official client jars linked on
[mcversions.net](https://mcversions.net/) (1.14 and newer) and the published numbers
for 1.8 to 1.13.2. Run `python3 VBV/tools/mc-release-protocols.py` to check the table
against the game files, or add `--write` to refresh it.

When a server connection uses Via, the client's own suggestions follow the server's
version: command suggestions that come from the game's registries (`/give`,
`/setblock`, `/summon`, `/particle`, `/playsound`, selector `type=`, item components)
use Via's protocol mappings to hide names that the server's version does not have
(for example, the sulfur items and the sulfur cube entity are hidden on 1.21.11 and
older) and to suggest renamed entries under the name that version knows (for
example, `grass` instead of `short_grass` on 1.20.2). Registry tags, registries
without Via identifier mappings and unknown versions are left unchanged.
The attack cooldown also matches the server version: on servers older than 1.9,
hits stay at full strength, no cooldown indicator is drawn and no sweep attack is
predicted.

The 26.2 VBV workflow (`02`) is unchanged: the 26.2 sources in `VBV/src` and the 26.2
runner `VBV/patch/apply_vbv_patch.py` still feed that workflow, and the 26.4.1 client
uses its own sources in `VBV/src-26.4`. The VBV hotkeys work on 26.4.1: the saved
GLFW key codes are converted to the SDL scancodes that 26.4.1 keyboard events and
native key mappings use.

A few mods that depend on the old 26.2 renderer are limited on 26.4.1: OptiFine shader
packs report that they cannot read the new terrain format yet, the Punchy hand
animation does not draw, and the Mouse Tweaks quick-move and drag-evenly toggles are
not wired to the new slot widgets. The 26.2 cloud-rendering and command-encoder
repairs are skipped because the 26.4.1 WebGL2 backend already covers them. The other
VBV features are injected on 26.4.1.

### Development branch (Dev-Beta)

`Dev-Beta` is for client work that has not been through a full in-game pass yet;
`main` stays the release branch. The build workflow checks out whichever branch
it is started from, so pick `Dev-Beta` in the run dialog.

**Headless boot check.** After the compile job, a `smoke` job serves the built
HTML with the cross-origin isolation headers, opens it in headless Chromium
(SwiftShader, so no GPU is needed) and waits for `window.__loaded`. It uploads
`smoke-report.txt` and `smoke.png`; a client that never reaches the loading
screen transition fails with the last screen text in the log. It is slow and it
cannot judge how the game looks.

**Safe mode and the crash journal.** The runtime console writes the current boot
stage and the last errors to `localStorage` every five seconds. If a launch never
finishes loading, the next one says so and offers **Reload in safe mode**;
`?safe` can also be added to the address by hand. Safe mode turns custom entity
models and their animations, connected textures, LOD, world-map capture and the moving panorama off,
keeps entity culling on, and refuses to save settings for that session,
so a rescue cannot overwrite a working configuration. **Save report** downloads
the console text.

**Hardware-aware first run.** On the first launch the client reads
`navigator.deviceMemory` and `hardwareConcurrency` once. At 4 GB or less of
reported memory, or 4 cores or fewer (an N100 reports 4), it starts with LOD Low,
cheaper custom-model animations, terrain capture off and the automatic quality
governor on. Every value is an ordinary setting, and the choice is never made
again after the first run.

**Pack provenance.** The build merges every `ModsPack/` archive and writes a short
index of what each pack contributed and which item, model, CEM and font paths
more than one pack supplies. It is embedded in the standalone HTML and printed by
**Options > Modded Settings > Diagnostics...**, so "which pack changed this" is
answerable without the CI log. **Save Settings** on that screen downloads the
saved key/value configuration as a text file.

### Worker modes and singleplayer

The standalone HTML decides at start-up which Web Workers it uses:

| URL | Integrated server worker | Mesh workers | Singleplayer |
|---|---|---|---|
| (default) | on | off | works |
| `?workers` | on | on | works |
| `?singlethread` | off | off | **not available** |

On the Wasm-GC build a world can only be started by the integrated-server worker (the single-thread
fallback has no server classes), so the server worker is on by default. Its WebAssembly module is compiled
a moment *after* the game has booted, so it does not slow down start-up or raise the peak memory while
loading. Mesh workers speed up chunk meshing but cost extra memory, so they stay opt-in.

With `?singlethread`, or in the lean build (`eaglercraft-26.2-vbv-herz-lean.html`, which has the server and
mesh payloads removed), creating a singleplayer world shows a "Singleplayer cannot start in this page"
screen instead of waiting forever on "Starting integrated server". Use the normal single HTML for
singleplayer; use the lean build only for joining servers on very low-memory devices.

### Build Artifacts

Workflows 02 and 03 produce:

| Artifact | Description |
|---|---|
| Single HTML | Standalone browser client (02) |
| COI Website | Cross-origin-isolated website bundle (02) |
| Web Build | Raw browser website output (02) |
| Signed Web Bundle | `.swbn` Chrome Isolated Web App package and its Web Bundle ID (03) |

Artifacts are retained for 14 days.

---

## Build Technology

| Technology | Purpose |
|---|---|
| Java 25 | Client compilation |
| Gradle Wrapper | Build management |
| Node.js 24 | WebAssembly and HTML packaging |
| TeaVM | Java-to-WebAssembly compilation |
| WebAssembly | Browser execution |
| Python 3 | Build scripts and asset processing |
| Pillow | Image processing |
| FFmpeg | Image asset normalization |
| GitHub Actions | Automated builds |

The project uses a pinned Eaglercraft 26.2 u2 workspace commit:

```text
f0dafd1e3c1fb39006735ffc0bc6fd879fa98de3
```

The Gradle Wrapper is used instead of installing or managing a separate Gradle version.

Build caching is enabled where supported, and Java compilation is kept separate from the memory-intensive WebAssembly packaging stages.

---

## Repository Structure

```text
Eagler-26.2-Client/
│
├── .github/workflows/        02 compile, 03 signed web bundle (.swbn), 06 deploy Friends, 07 plain-JVM checks, 08 server mod, compile 26.4.1 fast, publish to pages
│
├── VBV/
│   ├── src/main/java/        native client code (com.melonman106.vbvclient)
│   ├── patch/                build-time patch scripts (apply_vbv_patch.py runs the others)
│   ├── test/                 plain-JVM checks (importable mods, Punchy, Respackopts)
│   ├── examples/             example importable mods, a Respackopts example pack, a demo shader pack
│   ├── webmods/              browser-side mods
│   ├── panorama/             menu panorama videos
│   └── LoadingScreen/        loading-screen art
│
├── ServerSideMod/            server-side Fabric 26.2 mod (required mods + dungeon dimension)
├── cloudflare/vbv-friends/   Friends and voice-chat Worker (D1, Realtime) and its tests
├── docs/                     importable-mods.md, punchy.md, respackopts.md, shader-packs.md, sodium-voxy-reference.md
├── ModsPack/                 resource packs imported during compilation
├── mods/                     Litematica / MaLiLib sources (experimental)
│
└── README.md
```

### Important Directories

- `VBV/` — Native client modifications, compatibility code, and patching scripts.
- `VBV/src/` — Java source files for the native client modifications.
- `VBV/patch/` — Build injection scripts and browser-side storage integration.
- `VBV/test/` — Plain-JVM checks for the parts that use no game classes.
- `VBV/panorama/` — Optional panorama assets.
- `ServerSideMod/` — Server-side Fabric 26.2 mod: required-mods check and the `/dungeon` dimension with token rewards.
- `cloudflare/vbv-friends/` — The Friends / voice Cloudflare Worker.
- `docs/` — Longer write-ups for importable mods, Punchy packs, resource pack options, the (unfinished) shader pack work and how Sodium and Voxy are built.
- `ModsPack/` — Resource-pack client modifications imported during compilation.
- `.github/workflows/` — Automated compilation, deployment and test workflows.

---

## Project Goals

The long-term goal is to expand Eaglercraft 26.2 into a more complete modded browser Minecraft experience.

Planned development areas include:

- Expanding native client modification support.
- Improving the Mods interface and configuration options.
- Expanding filesystem storage integration.
- Improving server profile management.
- Further developing minimap and world map functionality.
- Improving first-person animations and visual effects.
- Expanding compatibility with selected Minecraft and Fabric modifications.
- Continuing development of the Litematica port.
- Improving browser performance and memory management.

---

## Important Notes

This is an experimental community-developed Eaglercraft modification project.

Not every feature is guaranteed to work identically to its original Java Edition modification.

Browser security restrictions, WebAssembly limitations, memory constraints, and differences in Eaglercraft's internal APIs can affect compatibility.

The project does not support installing arbitrary Minecraft Fabric `.jar` modifications directly into the browser client. Sodium and Voxy are two such mods: they cannot run here, but [docs/sodium-voxy-reference.md](docs/sodium-voxy-reference.md) records how they work and which of their ideas this client can use.

---

## Credits

- **Eaglercraft** — Original browser-based Minecraft implementation.
- **Minecraft** — Original game and assets.
- **ViaBackportVisuals (VBV)** — Visual and client modification project.
- **Herz** — Inspiration for the client-side mod API architecture.
- **Fabric** — API compatibility references.
- **TeaVM** — Java-to-WebAssembly compilation.
- **Litematica** — Schematic functionality reference.
- **MaLiLib** — Litematica dependency and reference implementation.

Additional credit belongs to the developers of the integrated client modifications and resource packs.

---

**Developed and maintained by [melonman106](https://github.com/melonman106).**

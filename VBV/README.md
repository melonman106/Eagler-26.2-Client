# ViaBackportVisuals 26.2 Client Side

Native Eaglercraft 26.2 u2 client-side mod suite with a Herz-style adapter and a small Eagler-native Fabric compatibility API.

This project does **not** embed upstream Fabric Loader, Fabric API, or Mixin. The compatibility package provides selected familiar interfaces so features can be ported incrementally without requiring the full Fabric runtime.

## Eagler Fabric compatibility layer

Sources are under `src/main/java/com/melonman106/vbvclient/fabriccompat/` and are copied into the generated Eagler game source by the existing recursive Java-source injection step.

Initial APIs:

- `net.fabricmc.loader.api.FabricLoader.getInstance()`: environment type, registered mod lookup, `isModLoaded`, `getModContainer`, and `getAllMods`.
- `net.fabricmc.api.ModInitializer`, `ClientModInitializer`, and `EnvType`, plus a minimal metadata/version view under `net.fabricmc.loader.api`.
- `ModMetadata` and `ModContainer`: basic metadata access.
- `ModInitializer`: familiar initializer contract for manually integrated ports.
- `net.fabricmc.fabric.api.event.Event` and `EventFactory.createArrayBacked(...)`: listener registration, invoker generation, and listener counts for the common Fabric event pattern.
- `ClientTickEvents.START_CLIENT_TICK / END_CLIENT_TICK`: client tick callbacks backed by the shared event factory. The explored world map now records player-chunk visits through `END_CLIENT_TICK`.
- `ClientLifecycleEvents.CLIENT_STARTED / CLIENT_STOPPING`: client startup/shutdown callbacks backed by the shared event factory.
- `ClientResourceEvents.RELOAD`: callback after Minecraft successfully reloads client resource packs.
- `HudRenderCallback.EVENT`: shared post-vanilla HUD rendering callback with the live Eagler render context and tick tracker. AppleSkin, Uku's Armor HUD, Simple HUD Enhanced, Gamma status, VBV Minimap, Jade, and Custom Crosshair now register through this event instead of separate per-feature HUD injections.
- `ScreenEvents`: before/after screen init and render, after screen tick, and screen removal callbacks, wired into the native `Screen` lifecycle.
- `net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper`: Fabric-shaped registration for native `KeyMapping` objects. Gamma Utils and Zoomify now use registered key mappings, with click/hold behaviour polled through `ClientTickEvents.END_CLIENT_TICK`; Zoomify also uses `ScreenEvents.AFTER_INIT` to restore normal FOV immediately when a screen opens.
- `FabricCompatClient.registerClientInitializer(id, initializer)`: manual registration of Fabric-style client entrypoints.

Existing native VBV mod metadata is exposed through the compatibility registry. The layer is intentionally browser-safe and has no dependency on Fabric Loader JARs or Mixin.

## Compatibility limits

This is a **porting shim, not a drop-in Fabric runtime**. It does not load mod JARs, parse `fabric.mod.json`, resolve dependencies, apply Mixins, transform bytecode, or implement the full Fabric API. The build patch connects registered keybindings to browser keydown/keyup events. Mod-specific inventory behavior still needs explicit integration, and APIs that rely on unsupported Minecraft internals must be adapted manually.

The intended workflow is to port one small mod feature at a time, add only the API surface it needs, and verify it through the Eaglercraft 26.2 u2 GitHub Actions compile. Screen and HUD callbacks are connected to the native render lifecycle; resource reload callbacks fire only after a successful resource-pack reload.

## Existing client features

- Native mod viewer and mod details screens, available from the main menu and the in-game Escape menu. The Mods screen turns a mod off and on again from a square button beside Config; a turned-off mod cannot open its Config page, and the button flips the same switch the config page does.
- `V` opens the Mods screen; `M` opens the explored-chunk world map.
- Uku's Armor HUD, Simple HUD Enhanced, AppleSkin-style hunger information, Gamma Utils, Zoomify, and other native client features.
- Embedded resource-pack assets are copied into Minecraft's actual `assets/<namespace>/...` resource tree.
- Client-only explored-chunk world map and waypoints, with an Export Backup download and a visible warning if browser storage writes fail.
- GitHub Actions compile and single-HTML packaging pipeline.

## Intentionally not included

- Full upstream Fabric Loader or Fabric API.
- Mixin/bytecode transformation.
- Automatic discovery or loading of third-party Fabric JARs.
- Fabric server-side APIs.
- 26.3 texture and blockstate recreation.
- Better Clouds or Low Fire.

The client project preserves normal 26.2 textures rather than replacing them with 26.3 placeholders.


## 26.2 U2 client fixes and configuration

- The animated panorama is attached only to the custom title screen; it is not installed on the base `Screen` class, so inventory, chat, pause, HUD editor, crafting and furnace screens remain unaffected.
- The title screen no longer draws the temporary black menu panels, profile footer label, VBV/Eaglercraft footer or upstream `o_xer` credit.
- The native crosshair editor has a dedicated Mod Menu entry and now supports pattern editing, 1x–4x scale, color presets and persistent settings.
- First-person arms use the vanilla attack swing transform, receive the eating/drinking use transform, and share a small forward alignment offset with the held item. The arm layer is **off by default** and switched on in Mods > First-Person Animations.
- The minimap scans one nearby chunk per tick rather than sampling the whole area in a single frame. Its map size, scan radius, frame, player marker and north indicator are configurable. Explored-chunk saves are batched every 100 ticks and flushed when leaving a world to avoid a full-map storage write on every chunk entry.
- Jade, AppleSkin, BetterF3, Gamma, Mouse Tweaks, ShulkerBoxTooltip, Simple HUD, first-person animation and Armor HUD settings are persisted through the Eagler runtime storage API. Uku's Armor HUD screen layout is unchanged.
- Server profiles can be listed, applied and deleted. Their saved render-distance setting is applied when the matching server is joined; the profile editor supports up to 128 chunks.
- The U2 render-distance option ceiling is raised to 128. Actual server view distance and browser/GPU memory limits can still impose a lower effective distance.
- Options > Modded Settings > **Entity Culling** skips drawing entities and block entities (chests, signs, banners...) that are fully hidden behind solid blocks, and anything outside the camera's view cone (about 82° plus the object's radius, so only what cannot be on screen). Entities closer than 10 blocks or farther than 96 blocks, beacon beams and end portals are never culled, results are cached for 6 frames, and the ray work is capped per frame. If the culler ever throws it switches itself off for the session.
- **20 Chunk Mode** (same screen) is the long-view profile for a small heap: it applies the engine's web `FAST` graphics preset, sets the render distance to **20** (the preset never lowers it), turns far-terrain LOD, CTM, long-range custom-model animation, the minimap and explored-map sampling off, drops the LOD cache, keeps entity culling and the heap watchdog on, and switches Auto Quality off so the 20 chunks stay 20. Sky, textures and the simulation distance are left alone.
- **FPS Meter** (same screen) draws an FPS readout with a frame-time graph and a spike log on the HUD, plus a `Models:` line (how many entities ran their animation formulas this frame, how many were beyond the range, and the milliseconds they cost); **Copy Perf Report** copies average/1%-low FPS and the worst spikes to the clipboard, so lag can be reported with numbers.

## Custom entity models (OptiFine `.jem` / `.jpm`)

Resource packs can replace entity models with OptiFine's Custom Entity Models format: `assets/minecraft/optifine/cem/<entity>.jem` (for example `creeper.jem`, `zombie.jem`), optionally pulling parts and animation lists from `.jpm` files through `"model"` references. This is what the **Fresh Animations** pack is built from. Options > Modded Settings > **Custom Models** turns this on or off (on by default; entity models are baked during a resource reload, so press **F3+T** after changing it or after switching packs) and **Model Anim** cycles the pack's animation formulas through OFF, ALWAYS and a range of 96 / 64 / 48 / 32 / 24 / 16 blocks (it applies immediately; the default is 48). Entities beyond the range keep the model's rest pose instead of running the formulas, which are the expensive part of a Fresh Animations frame; with Fresh Animations the formulas also place the parts, so do not pick OFF unless you want a stiff pose everywhere.

How it works (the same model Entity Model Features uses): the game builds the vanilla model, then every top-level JEM part is attached as a child of the vanilla part it names (`head`, `body`, `left_arm`, `leg1`, `root`, ...; the OptiFine names that differ from the game's, such as `leg1` for a creeper's hind leg, are translated with a table). Unless the part says `attach`, the vanilla boxes of that part are removed and the vanilla child parts the pack does not mention are hidden. Nested `submodels` become child parts. `translate`, `rotate`, `invertAxis`, `mirrorTexture`, `boxes` (standard `textureOffset` boxes, `sizeAdd`, and custom per-face `uvNorth`/`uvUp`/... boxes, which only draw the faces they give UVs for), `attach`, `scale` and the model-level `textureSize` / `texture` are read; `shadow_size` and `render.*` lines are ignored. When the JEM names a texture, the entity's vanilla texture is swapped for it (15 common entities); otherwise the pack's normal entity texture is used.

Animations: after the vanilla model has posed itself for an entity, the pack's `animations` lines run in order and write straight into the parts (`head.rx = ...`, `body.ty = ...`, `leg1.visible = ...`) or into `var.*` / `varb.*` variables. Functions: `sin cos tan asin acos atan atan2 torad todeg abs sqrt exp log pow floor ceil round frac signum fmod min max clamp lerp between equals in random if ifb print`. Inputs the game's entity state can provide are available (`limb_swing`, `limb_speed`, `age`, `head_yaw`, `head_pitch`, `swing_progress`, `death_time`, `pos_x/y/z`, `rot_y`, `frame_time`, `frame_counter`, `is_child`, `is_in_water`, `is_hurt`, `is_riding`, `is_sitting`, `is_aggressive`, `is_sneaking`, `is_burning`, ...). Anything else reads as 0 / false, and `hurt_time`, `is_on_ground`, `id`, `health` are approximations (hurt is a constant 10 while the red flash shows, on-ground means "not in water", `id` is the same for every entity of a type, health is 20). A line that cannot be parsed is skipped and logged.

Limits: no `.properties` rules (variants by name, NBT, biome or height), no random entity textures, no per-part `texture`, and only each entity's main model is replaced (armor, saddle, collar, charge and other layer models keep the vanilla look). If a JEM cannot be parsed or baked, that entity falls back to its vanilla model and a line is written to the browser console (`[VBV CEM]`, including a summary of how many parts and animation lines each model got). The placement rules were checked against real Fresh Animations files with an offline test (a creeper, zombie and pig end up where the vanilla bodies are) and every one of the pack's 189 `.jem` files and 16,697 animation lines parse, but the result has not been run in-game: report any entity that looks wrong together with the pack name.

The format handling follows the OptiFine format as implemented by [Entity Model Features](https://github.com/Traben-0/Entity_Model_Features) (LGPL-3.0), which was used as a behavioural reference; VBV's code is its own.

## Custom skyboxes (OptiFine / MCPatcher)

Resource packs can replace the sky with OptiFine / MCPatcher **Custom Sky** layers. `VBVSky` parses `assets/minecraft/optifine/sky/world<N>/sky<M>.properties` (and `mcpatcher/sky/...`), `VBVCustomSky` loads each layer's 3x2-face PNG and draws the cube after the vanilla sky disc / sunrise tint and before the sun, moon and stars. Supported keys are `source`, `blend` (all nine modes), the four fade times, `rotate`, `speed`, `axis`, `days` / `daysLoop`, `weather` and MCPatcher's `fade=false`; `biomes`, `heights`, `transition`, custom sun/moon textures, animated sky textures and the Nether are not read. The parser is checked by `VBV/test/run-sky-core-tests.sh`; the rendering path follows OptiFine's documented face layout and MCPatcher's blend factors but has not been verified in-game.

## Polytone pack support

Resource packs written for [Polytone](https://modrinth.com/mod/polytone) can change block and biome colours, the sky and fog, and particles. The client reads the files directly; it is not the Fabric mod and no Polytone code is used. `VBVPolytoneCore` / `VBVPolytoneExpr` / `VBVPolytoneMeta` / `VBVPolytoneParticles` / `VBVPolytoneBiomes` parse the format without game imports and are checked by plain-JVM tests; `VBVPolytone` scans the selected packs on each resource reload, keeps an immutable snapshot and serves the hooks installed by `patch_polytone_hooks.py`.

**Why a pack looked empty:** Visual Effects+ puts almost everything in overlays whose `polytone_condition` reads a config entry and whose formats are `0/0`. Vanilla never selects those overlays. `Pack.readPackMetadata` now adds every overlay whose condition is true, using the pack's own config defaults (or a saved value). That is the difference between loading 27 applied overlay directories with 236 particles and loading nothing. Overlays whose names contain `shader` are skipped because they usually carry post shaders this port cannot apply. Core shaders in the other overlays are compiled by the engine's `ShaderManager`; Visual Effects+'s `opt_sky_fog_colormaps` overlay supplies its sky core shader this way.

Read and applied:

* `polytone/config_entries/<name>.json` and conditional overlays from `pack.mcmeta`, with saved values kept in `VBVConfigStore`.
* `polytone/block_modifiers/<block>.json`: `colormap` (reference, inline sampler, single colour or compound by tint index), implicit `<block>.png` / `<block>_<tint>.png`, `map_color`, and block particle emitters with `tick_source` `animate_tick` or `block_broken`. Direct block targets and `#block` tags are supported for emitters.
* `polytone/colormaps/**`: nested folders, `default_color`, `triangular`, `rounds`, `biome_id` / `biome_id_mapper` / `texture_size`, `o.x` / `o.y` / `o.z`, `o.temperature` / `o.downfall`, `o.blockStateValue('age')`, `temperature` / `downfall` / `zero` / `one` / `y_level`, `POS_X` / `POS_Y` / `POS_Z`, `RAIN`, `DAY_TIME`, `SKY_LIGHT`, `PLAYER_X/Y/Z` and `RENDER_DISTANCE`. Comparisons, `&&`, `||`, conditionals and `noise()` parse as well as arithmetic.
* `colors.json` / `color.properties` with `biome_colors` and `map.*`, plus per-block `map_color`.
* `polytone/biome_modifiers/**`: `base` environment attributes for sky colour, fog colour, cloud colour, water fog colour, sky light colour/factor and the fog distances. Colormap arguments are sampled per biome and position.
* `polytone/custom_particles/**` with the `assets/<namespace>/particles/<name>.json` texture list, initializer/ticker expressions, physics and removal flags, random or animated sprites and colormaps. A custom particle for a vanilla id uses the vanilla particle's sprite unless it has its own texture list.
* `polytone/particle_modifiers/**` for size, colour, alpha and colormap changes to ordinary particles.
* Block modifiers (`particle_emitters`) and entity modifiers (`emitters`), including nested emitters, `chance`, `count`, expressions, state predicates, biome filters and block tags. Entity modifiers run every client tick, which drives the pack's rain, fog, snow and wind weather.
* `spawn_particles_on_break: false` suppresses vanilla break particles while the pack's `block_broken` emitters still run.

Not ported: custom lightmaps and sky textures, post shaders (shader-named overlays are skipped), 3-D particle models (drawn flat), GPU particle shaders (effects are drawn as CPU sprites; `area` spread and `fade` are applied, additive rendering is approximated as translucent), particle sounds, GUI edits, item modifiers, dimension modifiers other than the `rain`/`thunder` `REMOVE` of weather sky/fog attributes (that removal is applied), `polytone/fluid_modifiers` (including `water.png`), legacy `polytone/block_properties`, biome-compound colormaps (`"biomes"`), `color_modifier`, block tags on tint modifiers, custom noise definitions (the client uses its own value noise), and biomes/`biome_blend: false` cross-references. Where a file is detected, the Mods screen's Polytone page or the console (`[VBV Polytone]`) says why it did nothing. Map overrides are used by the client's world map and minimap, not the vanilla map item.

The parsers, overlay selection, expressions, colormaps, particle/emitter/biome definitions and pixel sampling are covered by `VBV/test/run-polytone-core-tests.sh` (162 core checks and 24 pack checks). The hooks were checked against the pinned U2 source commit and `:game:compileJava` succeeds, but the scan and render paths have not been run in a real Minecraft client. See [`docs/polytone.md`](../docs/polytone.md).

## Actually 3D Stuff Eagler 26.2 U2 port

The pinned U2 source already contains the native 26.x item-definition pipeline, including `select`, `condition`, `display_context`, and cuboid item-model baking. The Actually 3D Stuff pack can therefore keep its custom item definitions and cuboid geometry; it does not need a separate replacement renderer.

The build now injects `Actually3DStuffCompat` and hooks it into the first-person held-item pose. It ports the simple whole-item transforms from the pack's Hold My Items add-ons for candles, seed items, fishing rods, carrot/warped-fungus-on-a-stick, brush, stick, string, paper/maps, name tags, writable books, armor stands, hanging items and banner patterns.

This is a partial native animation port, not a Lua interpreter. The original scripts' per-cuboid animation, fish/boat/totem/harness motion, particles, shearing controls, and stateful movement still need a model-part animation system. The pack's Java Edition GLSL shader overrides are not installed because they require a tested WebGL2 shader translation. Its RespackOpts `.rpo` rules are handled by VBV's own Respackopts support when the pack's `respackopts.json5` is format 8 or newer (older formats are served unchanged); see [`docs/respackopts.md`](../docs/respackopts.md).

Use the matching `Actually-3D-Stuff-Eagler-26.2-U2.zip` resource pack with a build containing `Actually3DStuffCompat`. The ZIP alone does not add client-side animation code.

## Resource-pack compatibility

Every ZIP under `ModsPack/` is imported automatically during the build, including the newer Creepers Revamped and Emissive End Portal packs. The sanitizer preserves normal textures, models, sounds and language files, and removes third-party shader/post-effect files that cannot run in the Eagler WebGL2 pipeline. A pack's `font/*.json` custom glyphs (Enchant Icons, the Boss Bar pack) and `atlases/*.json` sprite sources (visual_armor_trims) are merged into the game's own definitions instead of replacing them, and any entry Eagler cannot load is dropped on its own. Replacing the native atlas file is what made every item texture go missing. Generated pack entries use the client release version `1.5.3`.

## Online party service

The client party manager uses the existing Eagler relay Worker HTTP endpoint at `/party`. The D1-backed Worker implementation and SQL schema are in the companion `melonman106/Wisp-Relay` repository branch `vbv-party-d1-2026-11-04`. Before parties can connect, deploy that Worker code, create the D1 database, run `cloudflare/schema/0001_vbv_parties.sql`, and bind the database as `VBV_PARTIES`. The client polls every five seconds; inactive members are removed after 30 seconds and a stale host causes the party to be deleted.

**Storage limitation:** server profiles and feature settings use the VBV storage bridge, but Minecraft singleplayer world saves still use the native Eagler filesystem/IndexedDB backend. The selected external folder is currently for VBV files, backups and imports; it does not yet replace the native world-save backend.

## Performance notes (2.0.0)

- **Animation formulas.** The expression engine folds constants, evaluates `sin`/`cos` from a lookup table instead of calling out to JavaScript, and skips entities beyond the Model Anim range. Against every one of Fresh Animations' 16,697 formula lines the new engine matches the old one (apart from `random(sin(id))`-style noise, which is a hash of a float and so changes with any rounding) and runs roughly a third faster on a desktop JVM; the browser build has not been measured, so use the `Models:` line of the FPS Meter to see the real cost.
- **HUD text.** Simple HUD Enhanced rebuilds its lines ten times a second instead of every frame, and the Jade tooltip rebuilds when the target changes (or four times a second), so `String.format` and the world lookups no longer run per frame.
- **Start-up timer.** Three small hooks (`patch_boot_hooks.py`) time the resource reload and every reload listener (textures, models, fonts, sounds ...). The result is printed to the browser console (`[VBV boot]`) and added to **Copy Perf Report**, so a slow start can be traced to a specific step. The hooks only record timestamps.

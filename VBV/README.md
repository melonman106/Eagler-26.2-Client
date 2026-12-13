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

- Native mod viewer and mod details screens, available from the main menu and the in-game Escape menu. The Mods screen lists only the mods that are on and opens the launcher from its footer.
- **Pre-game Launcher** on the web page before the game boots, in the Modrinth App 0.24.2 layout: a 48px title bar with the back and forward buttons, a 64px icon rail, Jump in instance rows, a Library search with cards, and a 300px right sidebar. It uses the app's dark colours, 36px controls, 12px rounding, 20px cards, green Play buttons and Inter text. The game code downloads, but assets do not unpack and the game does not start until **Play**. The launcher reads the saved instances and built-in switches, and Play hands the chosen set to the game. Imported mods stay as loaded for this boot; their switches are managed by the in-game Launcher. Storage can choose the computer folder and import a mod zip before Play; imported zips load during the boot. The page keeps the VBV mark and draws its own cube instance tiles: Modrinth does not allow its logo or artwork to be reused, so only the layout follows the app.
- The launcher has pages for Home, Instances, Mods, Storage and Settings. Home shows the active instance first, then the library. Mods lists every built-in switch for the active set, with All on and All off. Storage wraps the folder picker, reconnect, import and rescan. A small toast reports each action; the right sidebar shows the account, the sets and a short tip.
- The in-game Launcher, opened from Mods and Settings, manages the same instances: named sets (Default, PvP, Shaders) remember their built-in and imported switches. The Mods page turns mods on and off; the Mods screen hides a mod while it is off. Imported mod switches wait for the page Reload button.
- Options > Modded Settings uses the Create World tab bar: transparent Performance, Visuals, UI and Tools tabs over a header separator, with the selected tab joined to the page below.
- Options > Modded Settings > UI > **Menu Style** switches the main menu between the normal VBV menu and a Bedrock-style one: dark-mode Bedrock texture-pack buttons on the left (a blue Play, then Settings, Mods, Extras), a 3D player on the right whose head turns toward the mouse, Social and Dressing Room in the corners, and the same panorama behind both. Play opens a small Singleplayer/Multiplayer chooser so both stay one click away. The dark button, panel and blue Play textures come from the Dark Mode UI pack by @ALEX34MC_YT; that pack says all rights are reserved, so check permission before you publish a build that includes them.
- `V` opens the Mods screen and closes it again while it is open; `M` opens the explored-chunk world map.
- Config pages use a card of wide rows: the setting name on the left and its value on the right, with a chevron on rows that open another screen. The Keybinds page uses the same rows.
- Uku's Armor HUD, Simple HUD Enhanced, AppleSkin-style hunger information, Gamma Utils, Zoomify, and other native client features.
- Better Advancements: the advancement screen uses the whole window, with a tab column on each side, drag and Ctrl+wheel zoom, a saved scroll position per tab, and a requirement list with completed and missing criteria in each tooltip. `R` puts the tree back in the middle. The Mods page can turn it off, which opens the vanilla screen instead.
- Enchantment Descriptions: one short description under each enchantment name in an item tooltip, read from `enchantment.<namespace>.<id>.desc` keys, so resource packs can replace the text. Mods page options cover books only, enchanting table only, Shift only and the Shift hint.
- Embedded resource-pack assets are copied into Minecraft's actual `assets/<namespace>/...` resource tree.
- Client-only explored-chunk world map and waypoints, with an Export Backup download and a visible warning if browser storage writes fail.
- GitHub Actions compile and single-HTML packaging pipeline.

## Intentionally not included

- Full upstream Fabric Loader or Fabric API.
- Mixin/bytecode transformation.
- Automatic discovery or loading of third-party Fabric JARs.
- Sodium (0.9.4+mc26.2) and Voxy (0.2.19-beta). Both are Java code mods: Sodium adds 91 Mixin hooks to client classes, and Voxy needs Sodium 0.9.2, native LMDB/RocksDB libraries and GLSL 4.5 compute shaders, which WebGL2 cannot run. Importing either is refused with a message that says so; use far-terrain LOD and Entity Culling instead. How both mods are built, and which of their ideas this client can use, is written up in [docs/sodium-voxy-reference.md](../docs/sodium-voxy-reference.md).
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
- Start-up no longer compiles the integrated-server Wasm module: it compiles on the first singleplayer launch and releases its decoded bytes right after compiling. A lost WebGL context now shows a clear Reload panel instead of a grey screen. The heap watchdog plans against a 2 GB tab budget and keeps 384 MB back while singleplayer runs, because the browser's heap counter does not include the server worker. The runtime console also records the heap size at each boot stage.
- **20 Chunk Mode** (same screen) is the long-view profile for a small heap: it applies the engine's web `FAST` graphics preset, sets the render distance to **20** (the preset never lowers it), turns far-terrain LOD, CTM, long-range custom-model animation, the minimap and explored-map sampling off, drops the LOD cache, keeps entity culling and the heap watchdog on, and switches Auto Quality off so the 20 chunks stay 20. Sky, textures and the simulation distance are left alone.
- **FPS Meter** (same screen) draws an FPS readout with a frame-time graph and a spike log on the HUD, plus a `Models:` line (how many entities ran their animation formulas this frame, how many were beyond the range, and the milliseconds they cost); **Copy Perf Report** copies average/1%-low FPS and the worst spikes to the clipboard, so lag can be reported with numbers.

## Custom entity models (OptiFine `.jem` / `.jpm`)

Resource packs can replace entity models with OptiFine's Custom Entity Models format: `assets/minecraft/optifine/cem/<entity>.jem` (for example `creeper.jem`, `zombie.jem`), optionally pulling parts and animation lists from `.jpm` files through `"model"` references. This is what the **Fresh Animations** pack is built from. Options > Modded Settings > **Custom Models** turns this on or off (on by default; entity models are baked during a resource reload, so press **F3+T** after changing it or after switching packs) and **Model Anim** cycles the pack's animation formulas through OFF, ALWAYS and a range of 96 / 64 / 48 / 32 / 24 / 16 blocks (it applies immediately; the default is 48). Entities beyond the range keep the model's rest pose instead of running the formulas, which are the expensive part of a Fresh Animations frame; with Fresh Animations the formulas also place the parts, so do not pick OFF unless you want a stiff pose everywhere.

How it works (the same model Entity Model Features uses): the game builds the vanilla model, then every top-level JEM part is attached as a child of the vanilla part it names (`head`, `body`, `left_arm`, `leg1`, `root`, ...; the OptiFine names that differ from the game's, such as `leg1` for a creeper's hind leg, are translated with a table). Unless the part says `attach`, the vanilla boxes of that part are removed and the vanilla child parts the pack does not mention are hidden. Nested `submodels` become child parts. `translate`, `rotate`, `invertAxis`, `mirrorTexture`, `boxes` (standard `textureOffset` boxes, `sizeAdd`, and custom per-face `uvNorth`/`uvUp`/... boxes, which only draw the faces they give UVs for), `attach`, `scale` and the model-level `textureSize` / `texture` are read; `shadow_size` and `render.*` lines are ignored. When the JEM names a texture, the entity's vanilla texture is swapped for it (15 common entities); otherwise the pack's normal entity texture is used.

Animations: after the vanilla model has posed itself for an entity, the pack's `animations` lines run in order and write straight into the parts (`head.rx = ...`, `body.ty = ...`, `leg1.visible = ...`) or into `var.*` / `varb.*` variables. Functions: `sin cos tan asin acos atan atan2 torad todeg abs sqrt exp log pow floor ceil round frac signum fmod min max clamp lerp between equals in random if ifb print`. Inputs the game's entity state can provide are available (`limb_swing`, `limb_speed`, `age`, `head_yaw`, `head_pitch`, `swing_progress`, `death_time`, `pos_x/y/z`, `rot_y`, `frame_time`, `frame_counter`, `is_child`, `is_in_water`, `is_hurt`, `is_riding`, `is_sitting`, `is_aggressive`, `is_sneaking`, `is_burning`, ...). Anything else reads as 0 / false, and `hurt_time`, `is_on_ground`, `id`, `health` are approximations (hurt is a constant 10 while the red flash shows, on-ground means "not in water", `id` is the same for every entity of a type, health is 20). A line that cannot be parsed is skipped and logged.

Variants: `<entity>.properties` in `optifine/cem` can pick a model and/or texture per entity with `models.N`, `textures.N` / `skins.N`, `weights.N`, `name.N`, `biomes.N` (including `!` inversion), `heights.N`, `health.N`, `professions.N` and `baby.N`; alternatives are `<entity>2.jem`, `<entity>3.jem` and so on. Rules are first-match, weighted choices use the entity's UUID, and unsupported conditions such as `nbt.N`/`blocks.N` never match rather than matching everything. Random entity textures from `optifine/random/**` are resolved through the same picker. `rule_index` is available to the variant's animation formulas. Malformed properties files fall back to the vanilla model/texture with one console note, and the parser is capped at 16 variants, 256 rules and 1 MiB per file. The rule parser is covered by `VBV/test/run-cem-variant-tests.sh` (25 checks); the bake/show path has not been run in-game.

Limits: `nbt`/`blocks` variant conditions are not evaluated, no per-part `texture`, and only each entity's main model is replaced (armor, saddle, collar, charge and other layer models keep the vanilla look). If a JEM cannot be parsed or baked, that entity falls back to its vanilla model and a line is written to the browser console (`[VBV CEM]`, including a summary of how many parts and animation lines each model got). The placement rules were checked against real Fresh Animations files with an offline test (a creeper, zombie and pig end up where the vanilla bodies are) and every one of the pack's 189 `.jem` files and 16,697 animation lines parse, but the result has not been run in-game: report any entity that looks wrong together with the pack name.

The format handling follows the OptiFine format as implemented by [Entity Model Features](https://github.com/Traben-0/Entity_Model_Features) (LGPL-3.0), which was used as a behavioural reference; VBV's code is its own.

## Emissive textures (OptiFine)

A texture with a companion `<name>_e.png` is drawn a second time with the fullbright emissive pipeline, so the pack's glow stays visible at night and in caves. The suffix comes from `optifine/emissive.properties` (`suffix.emissive`, default `_e`). Companions are looked up when a model first draws (bounded to 100k base textures and 64 KiB of properties), not by walking every pack texture during loading, so a large pack cannot stall the boot screen. The **OptiFine** Mods page switches the feature; changes reload when that page closes. The hook covers entity models, armour layers and model-based block entities; chunk block models and ordinary baked item quads are not covered, and a translucent base model can sort against its overlay. The companion draw uses the entity's own model and geometry, so it is not a separate PNG mesh. Not visually verified in-game.

## Custom item textures (OptiFine CIT)

`assets/<namespace>/optifine/cit/**/*.properties` (and `mcpatcher/cit`) can replace an item's model or its baked sprites. Supported conditions are `items` (exact, namespace or trailing `*`), `texture`, `model`, `damage`/`damageMask` (numbers, ranges, `%`), `stackSize`, `enchantments` (any/exact/range, `!` negation), `hand`, `weather`, `biomes`, `heights`, `mobs`, `professions` and common `nbt.*` conditions (`display.Name`, `display.Lore`, `display.Lore.N`, `CustomModelData`, `Damage`, `Unbreakable`). A rule with an unsupported condition is skipped whole and logged, never half-applied. Limits: 256 rules, 1 MiB/properties, 4 MiB total; armour/potion CIT, texture layers, `enchantmentIds`, regex NBT patterns and `slots` are not read. Textures must already be stitched into the item/block atlas (normally `textures/item/...`); unstitched PNGs are left unchanged with a note, and special-renderer items without quads (shields/banners) only respond to `model=`. The **OptiFine** Mods page has the switch and changes reload on close. The parser and sprite remap are compiled into the pinned build but have no standalone test and have not been run in a real client.

## Custom skyboxes (OptiFine / MCPatcher)

Resource packs can replace the sky with OptiFine / MCPatcher **Custom Sky** layers. `VBVSky` parses `assets/minecraft/optifine/sky/world<N>/sky<M>.properties` (and `mcpatcher/sky/...`), `VBVCustomSky` loads each layer's 3x2-face PNG and draws the cube after the vanilla sky disc / sunrise tint and before the sun, moon and stars. Supported keys are `source`, `blend` (all nine modes), the four fade times, `rotate`, `speed`, `axis`, `days` / `daysLoop`, `weather` and MCPatcher's `fade=false`; `biomes`, `heights`, `transition`, custom sun/moon textures, animated sky textures and the Nether are not read. The parser is checked by `VBV/test/run-sky-core-tests.sh`; the rendering path follows OptiFine's documented face layout and MCPatcher's blend factors but has not been verified in-game.

## Clouds (WebGL2)

The WebGL2 client draws the stock 26.2 cloud pass again. The setup kit shipped a stub `rendertype_clouds.vsh` ("world cloud rendering wiring is deferred") and the generated `CloudRenderer` skipped the whole pass on every web backend, because WebGL2 cannot bind the texel buffer the stock shader samples. `patch_cloud_rendering.py` restores the stock shader, flags the active web backend in `ClientMain`, rewrites the cloud shader's `isamplerBuffer` fetches to an `R8_SINT` 2D texture in `WebGL2ShaderTranslator`, binds that uniform as a sampler in `WebGL2Program`, and uploads the face list to the texture from `CloudRenderer`. Desktop keeps the real texel buffer.

Resource packs keep control. `assets/minecraft/textures/environment/clouds.png` is loaded through the normal resource manager, so a pack's cloud texture replaces the vanilla one on the next reload. A pack that overrides `shaders/core/rendertype_clouds.vsh` or `.fsh` is compiled like any core shader; the translator only rewrites the `isamplerBuffer` declaration and the two-argument integer `texelFetch` calls, leaving the pack's fog and colour code intact. The neighbour flags wrap on the texture width, so non-square cloud textures are correct too. A pack override should keep the stock `isamplerBuffer CloudFaces` form; the setup kit's temporary `isampler2D` stub (three-argument `texelFetch`, row 0 only) is not a supported pack format. **Clouds: Off/Fast/Fancy** and the cloud distance option are unchanged. The experimental WebGPU backend (`?webgpu`) still skips the cloud pass.

The rewrite is covered by `VBV/test/run-cloud-web-tests.sh` (plain JVM), and the real translator entry point by `VBV/test/run-cloud-translator-tests.sh <injected tree>` (workflow 02 runs it after injection). `:game:compileJava` and `:platform-teavm:compileJava` succeed with the patch applied. The translated cloud vertex and fragment shaders were compiled and linked in a headless Chromium WebGL2 context, and an `R8I` texture upload plus a row-packed integer fetch were exercised there; the client itself has not been booted from this repository yet, so report anything that looks wrong together with the pack name.

## Polytone pack support

Resource packs written for [Polytone](https://modrinth.com/mod/polytone) can change block and biome colours, the sky and fog, and particles. The client reads the files directly; it is not the Fabric mod and no Polytone code is used. `VBVPolytoneCore` / `VBVPolytoneExpr` / `VBVPolytoneMeta` / `VBVPolytoneParticles` / `VBVPolytoneBiomes` parse the format without game imports and are checked by plain-JVM tests; `VBVPolytone` scans the selected packs on each resource reload, keeps an immutable snapshot and serves the hooks installed by `patch_polytone_hooks.py`.

**Why a pack looked empty:** Visual Effects+ puts almost everything in overlays whose `polytone_condition` reads a config entry and whose formats are `0/0`. Vanilla never selects those overlays. `Pack.readPackMetadata` now adds every overlay whose condition is true, using the pack's own config defaults (or a saved value). That is the difference between loading 27 applied overlay directories with 236 particles and loading nothing. Overlays whose names contain `shader` are skipped because they usually carry post shaders this port cannot apply. Core shaders in the other overlays are compiled by the engine's `ShaderManager`; Visual Effects+'s `opt_sky_fog_colormaps` overlay supplies its sky core shader this way.

Read and applied:

* `polytone/config_entries/<name>.json` and conditional overlays from `pack.mcmeta`, with saved values kept in `VBVConfigStore`.
* `polytone/block_modifiers/<block>.json`: `colormap` (reference, inline sampler, single colour or compound by tint index), implicit `<block>.png` / `<block>_<tint>.png`, `map_color`, and block particle emitters with `tick_source` `animate_tick` or `block_broken`. Direct block targets and `#block` tags are supported for emitters.
* `polytone/colormaps/**`: nested folders, `default_color`, `triangular`, `rounds`, `biome_id` / `biome_id_mapper` / `texture_size`, `o.x` / `o.y` / `o.z`, `o.temperature` / `o.downfall`, `o.blockStateValue('age')`, `temperature` / `downfall` / `zero` / `one` / `y_level`, `POS_X` / `POS_Y` / `POS_Z`, `RAIN`, `DAY_TIME`, `SKY_LIGHT`, `PLAYER_X/Y/Z` and `RENDER_DISTANCE`. Comparisons, `&&`, `||`, conditionals and `noise()` parse as well as arithmetic.
* `colors.json` / `color.properties` with `biome_colors` and `map.*`, plus per-block `map_color`.
* `polytone/biome_modifiers/**`: `base` and `post_process` environment attributes for sky colour, fog colour, cloud colour, water fog colour, sky light colour/factor, sunrise colour, angles, star brightness and the fog distances. Colormap arguments are sampled per biome and position.
* `polytone/dimension_modifiers/**`: `base`, `rain`, `thunder` and `post_process` attribute groups (including `REMOVE` and `sunrise_sunset_color: "#00000000"`), plus file-name default targets. They are applied after the vanilla layers, so exotic blend operations can differ.
* `polytone/fluid_modifiers/**`: liquid tint from `colormap`, inline colormaps or a lone `<fluid>.png`, targeting fluid ids such as `minecraft:water` and `minecraft:flowing_water`. Fluid fog overrides are noted but not applied.
* `polytone/custom_particles/**` with the `assets/<namespace>/particles/<name>.json` texture list, initializer/ticker expressions, physics and removal flags, random or animated sprites and colormaps. A custom particle for a vanilla id uses the vanilla particle's sprite unless it has its own texture list.
* `polytone/particle_modifiers/**` for size, colour, alpha and colormap changes to ordinary particles.
* Block modifiers (`particle_emitters`) and entity modifiers (`emitters`), including nested emitters, `chance`, `count`, expressions, state predicates, biome filters and block tags. Entity modifiers run every client tick, which drives the pack's rain, fog, snow and wind weather.
* `spawn_particles_on_break: false` suppresses vanilla break particles while the pack's `block_broken` emitters still run.

Not ported: custom lightmaps and sky textures, post shaders (shader-named overlays are skipped), 3-D particle models (drawn flat), GPU particle shaders (effects are drawn as CPU sprites; `area` spread and `fade` are applied, additive rendering is approximated as translucent), particle sounds, GUI edits, item modifiers, fluid fog fields, legacy `polytone/block_properties`, biome-compound colormaps (`"biomes"`), `color_modifier`, block tags on tint modifiers, custom noise definitions (the client uses its own value noise), and biomes/`biome_blend: false` cross-references. Where a file is detected, the Mods screen's Polytone page or the console (`[VBV Polytone]`) says why it did nothing. Map overrides are used by the client's world map and minimap, not the vanilla map item.

The parsers, overlay selection, expressions, colormaps, particle/emitter/biome/dimension definitions and pixel sampling are covered by `VBV/test/run-polytone-core-tests.sh` (172 core checks, 24 pack checks and 4,120 deterministic fuzz checks). The Polytone page's **Configure...** editor changes the pack's config entries and reloads; **Self-test** runs a small in-browser check of the colour, expression, `modloaded`, attribute-group, dimension, attribute-operation and rain-removal paths. The hooks were checked against the pinned U2 source commit and `:game:compileJava` succeeds, but the scan and render paths have not been run in a real Minecraft client. See [`docs/polytone.md`](../docs/polytone.md).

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

# Importable mods (.zip)

VBV can import mods that are plain `.zip` files. A mod describes what it adds in JSON and ships its pictures in an
`assets/` folder; there is **no Java code** in an importable mod, so nothing a player imports can run code in the page.

The system also *pretends to be* the Fabric pieces a mod normally depends on, so a mod written the Fabric way
(`fabric.mod.json` asking for Fabric Loader, Fabric API, Minecraft and Java) imports and loads, while the parts of Fabric
API that a data mod can really use (item settings, creative tabs, resource loading, registering items) are backed by
real code in this client.

> **Status:** importable mods can add **items, blocks, crops, effects, potions, HUD panels and crafting recipes**. Entities
> and tags are still accepted but ignored. Nothing here has been run in the game yet; it is compile-checked and covered by
> plain-JVM tests of the parts that use no game classes (`VBV/test/run-mods-core-tests.sh`).

## Quick start

1. Build the two example mods: `python3 VBV/examples/build_example_mods.py` (writes `VBV/examples/dist/*.zip`).
2. In the game open **Mods → Imported Mods... → Import .zip** and choose `ruby_tools.zip` or `fabric_style_demo.zip`.
3. Press **Reload page** when asked. The mod's items are in the creative inventory (Ingredients, Combat, Tools & Utilities).
   The example mods only add items. Blocks, crops, effects, potions, HUD panels and recipes (the `content.json` file,
   described below) have no ready-made example zip in the repository.

Mods are stored in the browser (the same storage the worlds use), under `vbv/mods/`.

## The Mods folder

Instead of importing each zip by hand you can drop mods into a folder on your computer:

1. Open the Imported Mods screen and press **Set folder**. The browser asks you to choose a storage folder (the same one
   the Storage screen uses; it needs a browser that can open folders, such as Chrome or Edge). VBV creates a `Mods`
   folder inside it.
2. Put mod `.zip` files in that `Mods` folder. Replace a file to update a mod; delete it to remove the mod. You can do
   this while the game is closed.
3. Every time the game starts it reads the folder first and copies what changed into the mod store, so the change is
   already in effect for that start. With the game open, press **Sync folder** and then **Reload page**.

What the sync does and does not do:

* A file is read again only when its size or modified time changed. A mod keeps its switches (turned off, commands
  allowed) when its file is replaced by a newer version of the same mod.
* **Remove** on the Mods screen takes the mod out of the game but cannot delete your file. The file is then ignored until
  it changes, so a mod you removed does not come back at the next start, and a mod you imported by hand is not overwritten
  by an unchanged file. Delete the `.zip` as well to get rid of it for good.
* A file that is gone removes the mod it supplied, and only that one: mods you imported by hand are never removed by the
  folder, and an empty folder removes nothing it did not give.
* Two files with the same mod id: the first by name is used and the other is reported. A file that is not a valid mod, or
  is over 24 MB (or the folder holds more than 96 MB of mods), is reported and left out. A folder with more than 200 zips is
  reported as an error and nothing is changed.
* If the browser wants the folder allowed again, **nothing is changed** (a lost permission can never delete mods). The
  screen says so; press **Allow folder** once per visit. A school-managed browser may block folder access altogether, in
  which case **Import .zip** keeps working as before.
* `?safe` and `?nomods=1` sessions do not read the folder at all.

## A mod's files

```text
my_mod.zip
├── info.json            (or fabric.mod.json)   required
├── pack.png             icon, PNG, up to 512 KB  (any size; 64x64 is typical)
├── items.json           items, food and potion items
├── content.json         optional: effects, potions, blocks, crops, HUD, buttons and recipes
├── models.json          optional: conditional item models (OptiFine-style item rules)
├── projectiles.json     optional: turn an item into a throwable
├── events.json          optional: rules that react to things in the world (see below)
├── assets/<mod id>/
│   ├── textures/item/<item>.png     one per item (textures/block/ also works)
│   ├── textures/block/<block>.png   block and crop textures
│   ├── textures/mob_effect/<id>.png effect icon
│   ├── models/item/<item>.json      optional: your own model instead of the generated one
│   ├── blockstates/, models/block/  block and crop models
│   ├── sounds.json, sounds/<name>.ogg  optional: custom sounds
│   └── lang/en_us.json             optional: extra translations
└── entities.json, tags.json         accepted, ignored for now
```

A folder wrapping everything inside the zip is unwrapped. `.class` and `.jar` files are ignored with a warning.

### info.json

```json
{
  "schema": 1,
  "id": "ruby_tools",
  "name": "Ruby Tools",
  "version": "1.0.0",
  "description": "A ruby, a ruby sword and a ruby apple.",
  "authors": ["Example Author"],
  "provides": ["item"],
  "survival": true,
  "multiplayer": false,
  "requires": { "vbvclient": ">=2.0.0", "fabricloader": ">=0.15.0", "fabric-api": "*" }
}
```

* `id`: lower case letters, digits, `_` and `-`, starting with a letter, 2–64 characters. It is also the namespace of the
  items (`ruby_tools:ruby_sword`). Ids used by the Fabric pieces (`fabric-*`, `fabric_api`, `fabric_loader`, `fabric`,
  `minecraft`, `java`, `c`) and by the client (`vbv`, `vbvclient`, `eaglercraft`, `realms`) are refused. Do not reuse the id
  of a built-in VBV mod either; an imported mod with such an id is not listed in the main Mods list.
* `requires`, `recommends`, `conflicts`, `breaks`: an object of `id: version range`, a list of such objects, or a list of
  strings like `"othermod >=1.2"`. Ranges follow Fabric: `>= <= > < =`, `~1.2`, `^1.2`, `1.x`, spaces for AND, `||` for OR.
* `survival`: the author's own statement, shown on the details page. It does not change behaviour.
* `multiplayer`: the author's statement, and also the starting point of the mod's per-server rule (see
  [Servers and the mods list](#servers-and-the-mods-list)): `true` means "every server", `false` means "no server" until the
  player chooses otherwise.
* `command_level` (optional, 0 to 2): the permission level commands in `events.json` run at. Default 2 when the mod has any
  command, and anything above 2 is lowered to 2.

### fabric.mod.json

A normal `fabric.mod.json` (schema 1) works too: `id`, `version`, `name`, `description`, `authors`, `icon` (a path, or a
size map where the biggest wins) and `depends` / `recommends` / `conflicts` / `breaks`. Its `entrypoints`, `mixins` and
`jars` are **reported and not run** (the details page says so). The mod still loads if it only needs items.

### items.json

```json
{ "items": [
  { "id": "ruby_sword", "name": "Ruby Sword",
    "attack_damage": 8, "attack_speed": 1.6, "durability": 1800, "enchantability": 15,
    "rarity": "rare", "repair_with": "minecraft:diamond",
    "creative_tab": ["combat", "tools_and_utilities"] },
  { "id": "ruby_apple", "name": "Ruby Apple", "rarity": "epic", "glint": true,
    "food": { "nutrition": 6, "saturation": 9.6, "always_edible": true } }
] }
```

| Field | Meaning |
| --- | --- |
| `id` | required; same character rules as the mod id |
| `name` | English name (also written to `lang/en_us.json` as `item.<mod>.<item>`) |
| `texture` | `assets/<mod>/textures/<path>.png`; defaults to `item/<id>` |
| `model` | `generated` or `handheld`; weapons default to `handheld` |
| `stack_size` | 1–99 (default 64; 1 when it has durability) |
| `durability` | up to 1,000,000; cannot stack and cannot be food |
| `attack_damage`, `attack_speed` | what the tooltip shows (damage 8 = "8 Attack Damage", speed 1.6 = 1.6 swings per second) |
| `rarity` | `common`, `uncommon`, `rare`, `epic` |
| `repair_with` | an item id that repairs it in an anvil (ignored with a message if that id does not exist) |
| `enchantability` | enchantment value |
| `fire_resistant`, `glint` | booleans |
| `food` | `nutrition`, `saturation`, `always_edible` |
| `potion` | a potion id from `content.json`; the item is a drinkable potion and must have `"stack_size": 1` |
| `creative_tab` | one tab id or a list: `building_blocks`, `colored_blocks`, `natural_blocks`, `functional_blocks`, `redstone_blocks`, `tools_and_utilities`, `combat`, `food_and_drinks`, `ingredients`, `spawn_eggs`, `op_blocks`, or `none` to hide it. Defaults by kind (food, weapon, tool, ingredient). |
| `tags` | read and reported, **not applied** in this version |

At most 256 items per mod.

### models.json

`models.json` is optional. It chooses a different model for an item when a condition holds, the way OptiFine's custom
item textures do. The model itself is an ordinary item model under `assets/<mod>/models/`; a mod can also replace a
vanilla model directly by shipping `assets/minecraft/models/item/<name>.json`, which needs no rule here.

```json
{ "item_models": [
  { "item": "ruby_sword", "model": "item/ruby_sword_charged",
    "when": { "name": "*Charged*", "damage": 0.5 } },
  { "item": "minecraft:diamond_sword", "model": "item/ruby_sword",
    "when": { "damage": [0.0, 0.25] } }
] }
```

| Field | Meaning |
| --- | --- |
| `item` | an item id, or `*` for every item. A bare id means this mod's own namespace. |
| `model` | the model to draw, for example `item/ruby_sword_charged`; a bare id means this mod's own namespace. |
| `when.name` | optional; a custom-name pattern. `*` matches any run and `?` one character, ignoring case. |
| `when.damage` | optional; damage taken as a fraction from 0 to 1 (`0` is undamaged). A single number matches up to it; `[min, max]` matches a range. Defaults to any damage. |

Rules are checked in the order the mods loaded, and the first matching rule wins. At most 64 rules per mod.

### projectiles.json

`projectiles.json` is optional. It turns an item from `items.json` into a throwable. The thrown thing is a **vanilla**
projectile entity, so the integrated server already knows it and the mod needs no custom entity type.

```json
{ "projectiles": [
  { "id": "ruby_dart", "item": "ruby_dart", "entity": "snowball",
    "speed": 1.8, "damage": 4, "knockback": 0.4, "ignite": 0, "crit": false },
  { "id": "ruby_arrow", "item": "ruby_arrow", "entity": "arrow", "damage": 6, "crit": true }
] }
```

| Field | Meaning |
| --- | --- |
| `id` | required; the projectile's own id, unique in the mod |
| `item` | required; the item from `items.json` that is thrown. It cannot be food or a potion. |
| `entity` | `snowball` (default), `egg`, `experience_bottle`, `arrow` or `spectral_arrow` |
| `speed` | 0.1–10, default 1.5; how fast it leaves the hand |
| `damage` | 0–1000, default 0. For snowballs, eggs and bottles this is the damage on hit; for arrows it replaces the arrow's base damage when above 0. |
| `knockback` | 0–5, default 0 |
| `ignite` | seconds, default 0; sets the target on fire |
| `crit` | arrows only; draws the critical-hit particles |

A snowball, egg or experience bottle is drawn with the item's own texture while it flies. The item stacks and is used up
like a snowball unless the player is in creative. At most 64 projectiles per mod.

### content.json

`content.json` is optional. It holds the content that is not a plain item:

```json
{
  "effects": [
    { "id": "slime_body", "name": "Slime Body", "color": "#66D9FF", "category": "beneficial",
      "heal_interval": 40, "heal_amount": 1 }
  ],
  "potions": [
    { "id": "slime_body", "name": "Slime Body",
      "effects": [{ "effect": "vbvslime:slime_body", "duration": 900, "amplifier": 0 }] }
  ],
  "blocks": [
    { "id": "magicule_crystal_block", "name": "Magicule Crystal Block",
      "texture": "block/magicule_crystal_block", "hardness": 0.6, "resistance": 1.5,
      "light": 9, "sound": "amethyst", "creative_tab": "natural_blocks" }
  ],
  "crops": [
    { "id": "slime_herb", "name": "Slime Herb", "block": "slime_herb_crop",
      "seed": "slime_herb_seeds", "drop": "slime_herb", "texture": "block/slime_herb",
      "seed_texture": "item/slime_herb_seeds", "stages": 4, "creative_tab": "natural_blocks" }
  ],
  "hud": {
    "id": "slime_body", "title": "SLIME BODY", "effect": "vbvslime:slime_body",
    "show_timer": true, "nearby_entity": "minecraft:slime", "always_show": false
  },
  "buttons": [
    { "id": "slime_help", "label": "Slime help", "anchor": "top_right", "x": 4, "y": 4,
      "width": 80, "height": 18, "message": "Slime Body heals you every two seconds." },
    { "id": "slime_home", "label": "Home", "anchor": "bottom_left", "x": 4, "y": 40,
      "width": 50, "height": 18, "command": "spawn" }
  ],
  "recipes": [
    { "type": "minecraft:crafting_shapeless",
      "ingredients": ["minecraft:slime_ball", "minecraft:wheat_seeds"],
      "result": { "id": "vbvslime:slime_herb_seeds", "count": 2 } }
  ]
}
```

* **effects:** `id`, `name`, `color` (`#RRGGBB`), `category` (`beneficial`, `harmful` or `neutral`), `heal_interval` in ticks
  and `heal_amount` per tick of that interval. The icon is `assets/<mod>/textures/mob_effect/<id>.png`.
* **potions:** `id`, `name`, and up to eight `effects` with `effect`, `duration` and `amplifier`. Use the potion from an
  item with `"potion": "<mod>:<potion>"`.
* **blocks:** `id`, `name`, optional `texture` (default `block/<id>`), `hardness`, `resistance`, `light` (0–15), `sound`,
  and `creative_tab`. The block item uses the block id. Supply `assets/<mod>/blockstates/<id>.json`, a block model and an
  item definition/model for each.
* **crops:** `id`, `name`, `block` (default `<id>_crop`), `seed` (default `<id>_seeds`), `drop` (default `<id>`), and
  `stages` (1–7; the generated assets use `_stage0`, `_stage1`, …). Breaking a mature crop drops the crop item and seeds;
  breaking an immature one drops a seed.
* **hud:** one panel per mod, shown while `effect` is active (or always with `"always_show": true`). `nearby_entity`
  optionally counts matching entities within 16 blocks. The panel is drawn above the hotbar.
* **buttons:** up to 16 on-screen buttons per mod. Each has `id`, `label`, `anchor` (`top_left`, `top_right`,
  `bottom_left`, `bottom_right` or `center`), `x`/`y` offsets, `width` and `height`, and exactly one of `command` or
  `message`. The buttons are drawn on the HUD, but the normal HUD has no mouse cursor: press **M** (the "Mod buttons"
  key, rebindable in Controls) to open a transparent overlay where they can be clicked. A `command` is sent as the
  player, so the server's own permissions apply; a `message` is shown in the player's chat. A command the game refuses (`op`, `stop`, `ban`, `reload`,
  or one hidden after `execute ... run`) makes the mod fail to import, and the same check runs again when the
  button is clicked.
* **recipes:** ordinary Minecraft recipe JSON. Up to 256 per mod. They are merged after the game's own recipes, so they can
  use vanilla and imported ingredients.

### events.json

`events.json` is optional. Each rule says: when this happens (`on`), to this item, block or mob (`target`), and
(optionally) only if these conditions hold (`if`), do these actions (`do`). Rules run **after** the game has done its own
thing; they never cancel or change it. A mod needs no code for this.

```json
{
  "events": [
    { "on": "item_use", "target": "ember_wand", "cooldown": 20,
      "do": [ { "particle": "flame", "count": 25, "spread": 0.6 },
              { "sound": "item.firecharge.use", "pitch": 1.2 },
              { "effect": "minecraft:fire_resistance", "duration": 200 },
              { "damage_item": 1 } ] },
    { "on": "block_break", "target": "minecraft:stone",
      "if": { "holding": "ember_wand", "chance": 0.25 },
      "do": [ { "give": "minecraft:coal", "count": 1 }, { "message": "Warm stone.", "actionbar": true } ] },
    { "on": "item_hit_entity", "target": "ember_wand",
      "do": [ { "command": "execute as @e[tag=vbv_other,limit=1] at @s run particle minecraft:lava ~ ~1 ~ 0.3 0.3 0.3 0 12" } ] }
  ]
}
```

* **`on`:** `item_use`, `item_use_on_block`, `item_hit_entity`, `item_finish_using` (eating, drinking), `item_hold_tick`;
  `block_break`, `block_place`, `block_use`, `block_step_on`, `block_random_tick`; `mob_spawn`, `mob_death`, `mob_hurt`,
  `mob_attack`, `mob_tick`; `projectile_launch` (a player shoots a projectile); `player_join`.
  `projectile_launch` has no `target`: it fires for whatever projectile the player shoots.
* **`target`:** an item, block or mob id, or a `#tag`. A bare id (`ember_wand`) means this mod's own; use `minecraft:stone`
  for the game's. Leave it out for `player_join` and `projectile_launch`.
* **`cooldown`** (ticks, per player or mob) and **`interval`** (ticks, at least 10, for the `*_tick` events).
* **`if`** (every entry must hold): `chance` (0 to 1), `sneaking`, `dimension`, `biome` (ids or `#tags`), `time` (`day` or
  `night`), `weather` (`clear`, `rain`, `thunder`), `y_min`, `y_max`, `holding` (item id or `#tag`), `health_below` (a
  fraction). Bare dimension, biome, sound and particle ids mean `minecraft:`.
* **Actions that need no approval** (plain ids, numbers and text only): `effect` (`duration` in ticks, `amplifier`, and
  `"to": "other"` for the other party), `give` (an item and a `count`), `message` (plain text, `"actionbar": true`), `sound`
  (`volume`, `pitch`), `particle` (`count`, `spread`), `damage_item`, `consume_item`.
* **`velocity`:** `{ "velocity": 0.5 }` multiplies the other party's motion by 0.1–10. It only has an effect on
  `projectile_launch`, where the other party is the projectile that was just shot. A multiplier below 1 slows it down;
  above 1 speeds it up.
* **`command`:** any game command, with `{x}`, `{y}`, `{z}` replaced by the block position. It runs **only after the player
  switches on "Allow cmds"** for the mod on the Mods screen (the button asks twice and lists the commands). Allowing applies
  the next time the game starts. Commands run at permission level 2 or lower, with chat output off. Commands that could
  harm the server or the world's settings (`op`, `stop`, `ban`, `whitelist`, `save-*`, `reload`, `kick`, `publish`, `debug`,
  `transfer` and similar) are always refused, even after `execute ... run`.
* **Who is `@s`:** the player, or the mob the event is about. The other party (the one hit, the attacker, the killer) carries
  the tag `vbv_other` while the commands run, so `@e[tag=vbv_other,limit=1]` reaches it. `block_random_tick` has no `@s`:
  its commands run as the server at the block.
* **Limits:** 256 rules, 8 actions each, 512 characters per command, and a budget of commands and actions per tick so a rule
  that triggers itself cannot freeze the game. A rule that goes over is skipped and a warning is logged once.
* **Good to know:** `block_step_on` fires at most every 10 ticks per creature. `mob_spawn` fires for mobs that just
  appeared, not for mobs loaded back from a saved chunk. Block events are for players, except `block_step_on` (also mobs).
  Rules run in the game's own world (single player and the LAN host). On someone else's server they do nothing.
* **Sounds:** a mod can ship its own `assets/<mod>/sounds.json` and `.ogg` files; the resource pack serves them like a
  normal resource pack, so `{ "sound": "<mod>:<name>" }` and the game's own sound events can use them.

### Limits

A zip may be up to 24 MB, 4000 entries, 8 MB per file and 48 MB unpacked; textures up to 4096 px. Paths containing `..`,
absolute paths and odd characters are rejected, and only known kinds of file are kept.

## The Fabric pieces

| Piece | What a mod gets |
| --- | --- |
| Fabric Loader | **faked**: reported as present (0.16.14) so dependency checks pass; nothing is discovered, no entrypoints or mixins run |
| Forge, NeoForge, Quilt Loader, Quilted Fabric API | **faked**: reported as present with round placeholder versions (`forge` and `neoforge` 99.0.0, `quilt_loader` 0.99.0, `quilted_fabric_api` 99.0.0+26.2) so a mod that names them as a dependency can load; nothing of them is ported, and `mods.toml`/`quilt.mod.json` files are not read (only `info.json` and `fabric.mod.json`) |
| Fabric API | **partly real**: the modules below |
| `minecraft`, `java` | real versions; a mismatch only warns |
| `fabric-api-base`, `fabric-resource-loader-v0` | **real**: `assets/` is served as a resource pack |
| `fabric-object-builder-api-v1`, `fabric-item-api-v1` | **partly real**: item settings from `items.json`, plus blocks and crops from `content.json` |
| `fabric-item-group-api-v1` | **partly real**: `creative_tab` puts items into the vanilla tabs (no custom tabs yet) |
| `fabric-registry-sync-v0` | **partly real**: items, blocks, crops, effects and potions are registered before the registry freezes; no id sync with servers |
| `fabric-rendering-v1` | **partly real**: content-defined HUD panels work; custom drawing code only for Java ports |
| lifecycle events, key bindings, screens | present for mods ported to Java *into this client*; a zip mod cannot use them yet |
| ~33 other Fabric API modules | **faked**: accepted so the mod loads, nothing behind them |

The Fabric pieces never conflict with or break anything, and a version range they do not satisfy only produces a warning
("asked for fabric-api >=9.0; the faked one says 0.121.0+26.2 and is accepted anyway"). A *real* dependency on another
imported mod that is missing or too old keeps the mod from loading, and the details page says which.

Mods ported to Java into the client see the same picture through `FabricLoader.getInstance().isModLoaded("fabric-api")`,
`getModContainer(...)` and `getAllMods()`.

## Servers and the mods list

Each mod has a **per-server rule**, changed with the **Servers** button on the Imported Mods screen:

| Rule | Meaning |
| --- | --- |
| Off | the mod is not used on any server |
| Every server | the mod is used on every server |
| Only these | the mod is used only on the servers in the list (pick from your saved servers, or type an address) |

A mod with no rule of its own follows its author's `multiplayer` setting (`true` = every server, `false` = off). The player's
rule is stored in `state.json` under `"servers"` and takes effect immediately, with no reload. Server addresses are compared
without caring about case, the `ws://`/`wss://` scheme, a default port or a trailing `/`; an address without a port
matches that host on any port. Singleplayer, worlds shared over LAN and Realms count as "no server": every mod is always
used there.

What a rule really controls, and what it cannot:

* **The mods list.** When you join a server the client sends it a small JSON message on the channel `vbvclient:mods` right
  after the usual client brand (in the configuration phase) and again when the play phase starts. It lists the game, the
  loader and Fabric API entries (marked `"emulated": true`, with a `"backing"` of `faked` or `partial`, because that is
  what they are), this client, and every imported mod that is **loaded, turned on and allowed on that server**. Mods that
  are turned off or not allowed are not in it. A mod that names Forge, NeoForge, Quilt or a Fabric API module as a
  dependency also brings that emulated entry along. The text is cut to 24,000 bytes (`"truncated": true`) so it always
  stays under the 32767 bytes a vanilla server accepts. The play-phase copy is the one a normal server plugin can read;
  the configuration copy is only for a server that reads payloads in that phase. A server that does not know the channel
  ignores both.
* **HUD panels** of a mod are only drawn on servers its rule allows.
* **Not items and blocks.** Those are registered once while the game starts and the game has no way to sync ids with a
  server, so a rule cannot add or remove them per server.
* A server that does not know the channel ignores the message. The client brand is **not** changed to claim a Fabric,
  Forge or Quilt install. Nothing is sent to LAN worlds or Realms, nor in a session opened with `?safe` or `?nomods=1`
  (the way out if a server dislikes the extra message). If sending fails, the problem is logged and joining continues.

Format 1 of the message (all values are text unless shown):

```json
{"format":1,"client":"vbvclient","clientVersion":"2.0.0","minecraft":"26.2",
 "mods":[
  {"id":"minecraft","name":"Minecraft","version":"26.2","kind":"game"},
  {"id":"fabricloader","name":"Fabric Loader (faked)","version":"0.16.14","kind":"loader","emulated":true,"backing":"faked"},
  {"id":"fabric-api","name":"Fabric API (faked)","version":"0.121.0+26.2","kind":"api","emulated":true,"backing":"partial"},
  {"id":"vbvclient","name":"ViaBackportVisuals Client","version":"2.0.0","kind":"client"},
  {"id":"ember_demo","name":"Ember Demo","version":"1.0.0","kind":"mod"}]}
```

(The exact names and versions of the emulated entries come from the client; the sample above only shows the shape.)

### Servers that ask you to install mods

The mods list above only *tells* a server what you have. A server that wants everyone to use the same client-side packs
can send one more message after the player joins, on `vbvclient:required_mods` (format 1):

```json
{"format":1,"message":"This server uses the Arena weapon pack.",
 "mods":[
  {"id":"arena_pack","name":"Arena Weapon Pack","version":">=1.2.0",
   "url":"https://packs.example.com/arena_pack-1.2.0.zip",
   "sha256":"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef","size":48213}]}
```

The client checks each entry against the mods list it would send to that server and against every installed mod. If
everything is there, nothing is shown. Otherwise a **This server needs mods** screen lists what is missing, with the
size and the download host. Nothing is downloaded until you press **Download and install**. Each file must be HTTPS, at
most 24 MiB, exactly the size the server gave, start like a ZIP, and its SHA-256 must match; anything else is discarded.
Installed packs go into the same store as an imported mod and can be removed on the Imported Mods screen. Mods are
registered only at start-up, so the screen then offers **Reload page**; join again afterwards and the normal mods list
tells the server what arrived.

What this cannot do:

* **It needs a server that sends the message.** Vanilla servers ignore unknown payloads. The server needs a plugin (or a
  server mod) that sends `vbvclient:required_mods`, reads `vbvclient:mods` and enforces its own rule. This client cannot
  make an unrelated server accept modded content, and the list is self-reported by the client.
* **Only client-side content can be required.** A data mod cannot add items to a server's registry. The useful case is a
  pack that supplies textures, models, sounds or HUD art - for example weapons and armour the server hands out as vanilla
  items with custom model data. A required mod's own items still exist only on the client.
* The server chooses the files, so only install packs from a server you would trust with a resource pack anyway. The
  checksum proves the file is the one the server meant to send, not that its contents are harmless.
* `?safe` and `?nomods=1` sessions ignore the message, as they ignore every imported mod. Mods that are installed but
  turned off, blocked, or not allowed on that server are shown as such and are not downloaded again.

For a server author: send the JSON as a custom payload on `vbvclient:required_mods` after the player joins (the play
phase; the client registers the type for gameplay only). Read the client's `vbvclient:mods` list at play login and
compare ids and versions; the `emulated` entries are the client's fakes, not real mods. A server that kicks immediately
should give the player a moment to download and reload. The client sends its list twice (configuration and play login),
but a normal play-phase plugin only sees the second copy.

## How loading works

Items, blocks, effects, potions and crops must exist in the game's registry before it freezes, so mods are decided **once,
at start-up**:

* The page computes the list of mods that will load (enabled, dependencies satisfied) and registers their content; the
  integrated-server worker must register exactly the same content. The page therefore publishes what it registered
  (`vbv/mods/applied.json` and content-named copies under `vbv/mods/applied/`) and the worker only reads that. If the
  worker cannot reproduce it, it stops with a message instead of starting with different ids.
* Recipes are merged into the recipe map after the game loads its own recipes, so they need no data pack of their own.
* Importing, removing or turning a mod off only changes the stored files. The screen shows **Reload page** until the page
  has been reloaded; each mod shows whether it is *Loaded*, *Loads after restart*, *Turns off after restart*, etc.
* Every mod becomes a required resource pack named `vbvmod/<id>` that sits above the base game and below the player's own
  packs; later ids override earlier ones.

### If a mod breaks the game

* **Safe mode** (button on the screen) loads no imported mod at every start until you turn it off.
* Open the page with `?nomods=1` (or `?safe`, the client's general safe mode) to start **one session** without any imported
  mod. Nothing is stored; open the page normally afterwards and the mods load again.
* If the previous start stopped while mods were being registered, safe mode switches on by itself and says why.

## Limits worth knowing

* Items, blocks, crops, effects, potions, HUD panels, buttons, conditional item models, throwable projectiles, recipes
  and event rules. Custom entity types, tags and loot tables are not loaded yet; `projectiles.json` uses vanilla
  projectile entities instead.
* No Java: entrypoints, mixins and jars are never run.
* **Multiplayer:** there is no id sync. A server that does not know the items cannot use them; do not expect imported
  items to work on servers. The per-server rules only decide what the server is told, which HUD panels show, and whether
  a server-required pack is offered for download. The mods list and the required-mods flow have not been tried against
  real servers or proxies (EaglerXServer, Via*) yet.
* Removing a mod whose items are in your worlds or inventories may make those items disappear or fail to load. Keep a
  backup of worlds you care about.
* Browser storage can be cleared by the browser or the school's policy; keep the `.zip` files.

## Where things live

```text
VBV/src/main/java/com/melonman106/vbvclient/mods/   core (ModVersion, FabricFaker, ModManifest, ModItems, ModContent,
                                                     ModModels, ModProjectiles, ModPackage, ModAssets, ModStore,
                                                     ModView use no game classes and are tested on a plain JVM;
                                                     so are ModFolderSource and
                                                     ModFolderSync, the Mods folder sync, ModServers, the
                                                     per-server rules, ModsList, the list sent to a server, and
                                                     RequiredMods, the server-required-mods format and checks)
                                                     + game side (ModPlatform,
                                                     JsModFolderSource, ModServerContext, ModsListSender,
                                                     ModsListPayload, RequiredModsPayload, RequiredModsHandler,
                                                     ServerModDownload,
                                                     ModBootstrap, ModContentBootstrap, ModBlock, ModCropBlock,
                                                     ModMobEffect, ModPotionItem, ModProjectileItem, ModModelHooks,
                                                     ModButtonsScreen, ModHud, ModRecipes, ModItemGroups,
                                                     ModPackSource, ModPackResources)
VBV/src/main/java/com/melonman106/vbvclient/VBVImportedModsScreen.java
VBV/src/main/java/com/melonman106/vbvclient/VBVRequiredModsScreen.java
VBV/patch/patch_mods_hooks.py        five exact-once hooks: BuiltInRegistries.bootStrap(), the Minecraft pack
                                     repository, CreativeModeTab.buildContents(), RecipeManager.apply() and
                                     ItemModelResolver.appendItemLayers() (models.json)
VBV/patch/patch_mods_events_hooks.py 20 exact-once calls placed after the game's own item use, block, mob, player
                                     and projectile actions (events.json); ModEvents, EventDispatcher and
                                     CommandGuard are the game-free core, ModEventRuntime and ModEventHooks the
                                     game side
VBV/patch/patch_registry_load_fallback.py  six exact-once edits in two files: a failed load of the server's
                                     synchronized registries is rebuilt from this client's own data pack (opened
                                     directly, even when no known pack was negotiated) without changing the server's
                                     element order, a missing-tag component update no longer ends the connection, and a
                                     remaining failure is a readable disconnect, never "Network Registry Load"
VBV/patch/storage_manager.js         also reads the Mods folder before start-up (modsReady and the mods* getters);
                                     patch_wasm_runtime.py makes the generated start-up script wait for it (8 s at most)
VBV/test/run-mods-core-tests.sh      plain-JVM checks (needs a Gson jar; also builds and imports the examples)
VBV/test/mods_folder_browser_test.js Chromium check of the folder reader (needs Playwright; not part of the workflows)
VBV/examples/                        three example mods (ruby_tools, fabric_style_demo, ember_demo) and the script that zips them
```

# ServerSideMod

Server-side **Fabric 26.2** features for a VBV server. The jar holds the required-mods check and the server-side
dungeon dimension.

The first part is the server half of the client's "this server needs mods" feature: it reads the mods
list a VBV client sends on joining and asks the client to install anything the server requires.

It is what makes the client's required-mods screen work end to end:

1. A VBV client sends its mods list on `vbvclient:mods` while it is still configuring the connection, before it can
   join the world (and again at play login).
2. This mod checks the list against `config/vbv-required-mods.json`, by exact mod id and version range.
3. If something is missing it sends `vbvclient:required_mods`, which opens the client's **This server needs mods**
   screen with the download links.
4. The client downloads and installs the packs, reloads the page and joins again; this time the list satisfies the
   config.
5. With `"enforce": true` the client is held in the configuration phase until its list arrives, and a player whose
   list is missing a mod is disconnected right there - before joining the world, with no grace period.

A client that is not VBV never sends the list and never shows the screen; with `enforce` on, it is disconnected before
it joins, once `modsListTimeoutSeconds` passes without a list (give it a message that says the client is required).
Nothing is ever downloaded or installed by the server.

## Driving an imported client mod (`vbvclient:mod_data`)

The same jar can send the server-to-mod messages documented in `docs/importable-mods.md`: a HUD panel, a chat or
action-bar line, an interop channel, a map palette, map chunks, or a clear. The client applies one only when that mod is
loaded, allowed on this server by the player's rule, and opted in with `info.json` `"server"`; nothing can run a
command, place a block or hand out an item.

```java
import com.melonman106.vbv.serverside.VBVModData;

VBVModData.hud(player, "quest_board", "QUEST", List.of("Bring 3 rubies", "Talk to the smith"));
VBVModData.channel(player, "quest_board", "boss_phase", "2");
VBVModData.clear(player, "quest_board");
```

`VBVModData` has `hud`, `message`, `channel`, `palette`, `chunks` and `clear`; each returns false when the input is invalid
or the packet cannot be sent. A client that does not know the channel discards it on arrival. `VBVModData.send(player,
json)` sends a message a plugin built ahead of time, `ModDataMessage` has the same checked JSON builders without
networking, and `ModDataPayload` is the packet for a plugin that owns its own sending. The builders are checked by
`test/run-protocol-tests.sh`.

## Dungeon dimension

The same jar adds a difficulty-based dungeon in the custom dimension `vbv_required_mods:dungeon`. No client mod is
needed. A run is one connected dungeon of rooms and hallways in the player's private lane, not a stack of floors.
There is no shop floor inside the dungeon: the token shop is a menu that can be opened anywhere, for example at the
server spawn.

### Commands

| Command | What it does |
| --- | --- |
| `/dungeon` | Opens a chest-style difficulty menu to choose Coal Caverns, the End Citadel, the Hard Dungeon or Boss Rush. |
| `/dungeon start <coal\|end\|hard\|rush>` | Starts that difficulty directly from outside the dungeon. |
| `/dungeon leave` | Ends your current run and returns you to the overworld spawn. |
| `/dungeon status` | Shows your selected difficulty, cleared difficulties, total clears, live run progress, token balance and shop/title hints. |
| `/dungeon titles` | Opens a chest-style menu to choose your dungeon chat title. |
| `/dungeon shop` | Opens the token shop menu anywhere, once you have cleared at least one dungeon. |
| `/dungeons start <coal\|end\|hard\|rush>` | Admin only: starts a difficulty for yourself. Needs permission level 2 or higher (ops by default). |
| `/tokens` | Shows your token balance. Tokens are never items and cannot be dropped or traded. |

Each player has a private lane 512 blocks apart along x inside the vanilla world border. Every dungeon fits inside a
81 x 261 area around its lane (`x` origin +/- 40, `z` -130 to 130), so players do not share rooms, hallways or mobs.
Lanes wrap after 50,000 players; on a very large server two players could reuse a lane.

**Before a player enters, every mob in their lane area is killed.** Entering loads the whole lane area, discards
every non-player living entity in it at any height (including flying or knocked-up mobs), and removes dropped items
and experience orbs before the shell is checked, any missing blocks are built and the player is teleported. Old mobs
from an earlier run, a death, a summoned vex or a server crash cannot be left behind. Other players' lanes are not
touched.

### Difficulties, rooms and hallways

Each dungeon is a chain of rooms joined by 3-block-wide hallways (straight or L-shaped) with a one-block wall ring
and a closed ceiling. The floor layer is at y=63 and players stand at y=64. Floor patterns vary by room theme, with
inlay diamonds and crosses; walls have skirting, pillars, a two-block crown moulding and themed blocks; ceilings have
coffers and cross beams. Rooms are dressed with corner columns, themed floor features, wall banners, hanging chains
and lanterns, wall lighting, carpets and clutter such as crates, barrels, rails, dripstone, crystals, chorus plants,
ender chests, sculk and soul lanterns. Hallways have periodic ceiling lights. The floor and ceiling layers and the
hard-dungeon layout follow the supplied HardDungeon room-and-hallway pack (small, medium and large rooms, hallways,
L-turns and a boss room), rebuilt procedurally in the Abyss theme.

| Difficulty | Shape and theme | Ordinary mobs | Final boss | Clear reward | First clear title |
| --- | --- | --- | --- | --- | --- |
| Coal Caverns (`coal`, Normal) | 5 rooms and 4 hallways; CoalCave cave themes (Coal Mine Entrance, Dripstone Grotto, Mossy Ruins, Amethyst Geode, CoalCave Boss Arena) | 24 cave mobs (zombie, skeleton, spider, cave spider, stray, husk, silverfish, witch, enderman) | Coal Caverns Colossus (ravager, 180 health, 10 damage) | 40 tokens | Coal Delver |
| End Citadel (`end`, Normal) | 5 End City rooms and 4 zigzag bridges; End City theme (end stone bricks, purpur, obsidian, magenta concrete, end rods, chorus plants, ender chests) | 30 End and non-natural mobs (shulker, enderman, endermite, phantom, silverfish) | Void Sovereign (enderman, 360 health, 19.5 damage) | 75 tokens | Endbreaker |
| Hard Dungeon (`hard`, Hard - 10x) | 6 Abyss rooms and 5 hallways; HardDungeon layout; Abyss theme (deepslate tiles, blackstone, sculk, polished blackstone bricks, crying obsidian, amethyst, soul lanterns) | 40 illagers and non-natural mobs (vindicator, pillager, evoker, vex, wither skeleton, shulker, blaze) with **10x health and 3x melee attack damage** | The Abyss Warden (warden, 1000 health, 54 damage) | 300 tokens | Abyss Survivor |
| Boss Rush (`rush`, Hard - 10x) | 2 Abyss rooms and 1 hallway: an entry room and a large 45 x 45 Abyss arena | None; 14 boss waves | All 10 base bosses, then 4 variants: Abyssal Ravager, Void Shulker, Illager King, True Abyss Sovereign (2x size, 10x health, 3x attack damage; caps 1000 health and 60 damage) | 750 tokens | Rush Sovereign |

- **Normal flow:** kill every ordinary mob in the rooms and hallways. The final boss then appears in the boss room
  with a boss bar, name and particles. Defeat it to complete the dungeon. The exit pad in the boss room is redstone
  blocks while locked and turns to gold blocks on completion; step on any of its three blocks to return to the
  overworld spawn, or use `/dungeon leave`. The exit refuses to work while enemies remain.
- **Boss Rush flow:** the first wave boss spawns in the arena on entry. Each boss defeated starts the next wave 3
  seconds later. The 10 base bosses are Bramble Behemoth, Tide Reaper, Mossbound Revenant, Dripstone Stalker,
  Sporelight Oracle, Deepslate Brute, Amethyst Stalker, Basalt Inferno, Ruin Keeper and Abyss Sovereign. The four
  variants have extra buffs, 2x size, 80% knockback resistance, netherite chestplates and the `[VARIANT]` name tag.
  Defeating the 14th boss completes the run.
- Hard Dungeon and Boss Rush are the 10x Hard modes: ordinary mob health x10, ordinary melee attack damage x3, boss
  health x10 and boss attack damage x3, with health capped at 1000 and damage capped at 60. End Citadel uses x1.5
  health and x1.25 melee damage. Ranged arrows, evoker fangs and other special mob attacks keep their normal damage.
  Warden bosses are kept angry at their owner so they attack without waiting for noise.
- Mobs are kept inside the connected walkable plan; a boss is kept inside its boss room. Mobs and knockback cannot
  leave them outside the walls or roof.
- A difficulty is rebuilt once in the player's lane when it is missing or belongs to another difficulty. The old lane
  area is cleared to air, the shell and dressing are built again, and saved placed-block records inside the lane are
  cleared with the rebuild. Clearing the same difficulty again is repeatable and pays its tokens again; repeat clears
  count toward shop stock but do not add a new title unlock.

### Block protection

- **Dungeon blocks cannot be broken.** Breaking the floor, walls, ceiling, pillars, lights, entry pad or exit pad is
  cancelled and shows an action-bar message explaining that only your own placed blocks can be broken.
- **You can place your own blocks, and only you can break them.** Each block you place in the dungeon is recorded as
  yours in saved player data. Breaking that block by hand removes the record. Another player cannot break it, and a
  natural room block can never become breakable.
- A player can own up to 512 placed blocks at once. When the limit is reached, placing another block is refused with a
  message until you break some of your blocks. A door or bed counts as more than one block. Ownership is kept when you
  leave, die, disconnect or restart the server; when your lane is rebuilt, only the placed-block records inside that
  lane are cleared.
- Explosions, fire, fluid buckets and block-moving tricks are disabled in the dungeon: placing or using TNT, TNT
  minecarts, respawn anchors, end crystals, flint and steel, fire charges, empty/water/lava buckets, pistons or sticky
  pistons is refused. Soul sand and wither skeleton skulls cannot be placed, so a wither cannot be built, and falling
  blocks (sand, gravel, concrete powder and similar) cannot be placed because they would fall away from their saved
  position. Beds cannot explode in the dungeon dimension.

### Death, keep inventory and cleanup

- **A dungeon death ends the run.** The active mobs and boss bar are removed and the player respawns at the normal
  overworld respawn point. There is no floor or boss checkpoint to return to. Progress already saved (tokens, cleared
  difficulties and titles) stays saved.
- **Keep inventory is per player and only in the dungeon.** The server's `keepInventory` game rule is not changed, so
  players outside the dungeon keep the normal death rules. When a player dies inside the dungeon, the mod saves a
  copy of their inventory (including armor and offhand) and experience before the death drops happen, then puts it
  back when they respawn. Outside the dungeon, or after `/dungeon leave`, death drops items normally.
- **Dropped items and old mobs are removed.** Leaving, dying, disconnecting, completing a run or entering a lane
  removes every dropped item and experience orb in that lane. Entering a lane also kills every non-player mob left in
  it, as described above. Other lanes and players are not touched.
- If a player is found in the dungeon dimension without an active run (after a server restart or an unexpected
  teleport), the mod returns them to the overworld spawn. Keep inventory does not save items if the server stops while
  a player is dead and waiting to respawn; the saved copy is kept in memory until they respawn.

### Token shop

The dungeon has **no shop floor, Shopkeeper, Healer or fountain**. The shop is a vanilla chest-style menu opened
anywhere with `/dungeon shop`, for example at your server spawn. It unlocks after the first dungeon clear.

- Shop clicks are handled by the mod: clicking an offer buys it with tokens, and clicks on the player inventory,
  filler or outside the menu never move items. Buying takes the price from the saved balance and gives the whole
  bundle; if the inventory is full, the rest drops at the player's feet. Offers can be bought as often as affordable.
- **Stock improves every clear, and prices drop every clear.** Clear 1 unlocks the 7 starter offers, each later clear
  adds more stock up to all 36 offers at clear 10. Every clear after an offer's first clear cuts its price by 1 token,
  down to half its catalog price (rounded up). **10 or more clears** sell God Apples (enchanted golden apples): 500
  tokens for 1 (499 at 11 clears, 400 at 110 clears, down to 250 at 260+ clears) or 3 for 1,400, plus a Totem of
  Undying for 450 tokens and a crate of 8 golden apples for 160 tokens. The table lists each offer's catalog price at
  its first clear.

| First clear | Offers unlocked (bundle size for catalog price) |
| --- | --- |
| 1 | Bread (8 for 4), Apples (8 for 4), Steak (4 for 6), Arrows (16 for 5), Torches (16 for 3), Shield (1 for 12), Iron Sword (1 for 18) |
| 2 | Baked Potatoes (6 for 8), Cooked Porkchops (4 for 9), Pumpkin Pies (4 for 10), Bow (1 for 18) |
| 3 | Golden Apple (1 for 30), Golden Carrots (4 for 22), Honey Bottles (2 for 12), Crossbow (1 for 24) |
| 4 | Cooked Mutton (6 for 12), Ender Pearls (2 for 25), Diamond Sword (1 for 70) |
| 5 | Rabbit Stew (1 for 15), Cooked Salmon (6 for 14), Bottles o' Enchanting (8 for 35) |
| 6 | Diamond Chestplate (1 for 120), Steak Bundle (8 for 12), Golden Apple Pair (2 for 50) |
| 7 | Golden Carrot Bundle (8 for 36), Ender Pearl Bundle (4 for 45), Diamond Helmet (1 for 90) |
| 8 | Golden Apple Bundle (3 for 70), Diamond Boots (1 for 90), Bottle o' Enchanting Bundle (16 for 60) |
| 9 | Golden Apple Crate (4 for 85), Diamond Leggings (1 for 110) |
| 10+ | God Apple (1 for 500), God Apple Bundle (3 for 1,400), Totem of Undying (1 for 450), Golden Apple Crate (8 for 160) |

### LuckPerms titles

If the **LuckPerms** mod (`luckperms`) is installed on the server, the dungeon gives each player a chat title as a
LuckPerms prefix. Without LuckPerms the dungeon still works; the menu still opens and saves choices, but no prefix is
written until LuckPerms is added. Titles now unlock by clearing difficulties instead of reaching floors.

| Requirement | Title | Colour code |
| --- | --- | --- |
| Starter title | Dungeon Delver | `&7` (gray) |
| Clear Coal Caverns | Coal Delver | `&a` (green) |
| Clear the End Citadel | Endbreaker | `&b` (aqua) |
| Clear the Hard Dungeon | Abyss Survivor | `&d` (light purple) |
| Clear Boss Rush | Rush Sovereign | `&6` (gold) |
| Clear all four difficulties | True Demon | `&5` (dark purple) |

- Run `/dungeon titles` to open a 3-row chest-style menu. Every title is shown; locked titles are grey and show the
  requirement that unlocks them. Click an unlocked title to use it, click the nether star (**Automatic**) to use your
  highest unlocked title, or click the barrier (**No title**) to hide your title.
- **Automatic is the default:** until you choose, your title is the highest one unlocked by your cleared difficulties,
  and it updates when you clear a new difficulty. If you choose a title in the menu, that title stays until you pick
  another one, **Automatic**, or **No title**. A title can only be chosen when your cleared difficulties unlock it.
- Your choice is saved in the dungeon player data, so it is kept across joins and restarts. The menu is display-only:
  clicks in it never move or drop items.
- The prefix value is the colour code, the title, a space and a reset, for example `&5True Demon &r`. It uses priority
  `100` (`prefix.100.<title>` in LuckPerms). The mod removes its own old dungeon title prefixes before adding the new
  one, and leaves other prefixes alone. **No title** removes the old dungeon prefix.
- The prefix is updated when you choose in the menu, when you join, and when a dungeon is completed. A chat or tab
  plugin that reads LuckPerms prefixes is needed to display them in chat; the standard LuckPerms prefix is what the
  mod sets. The LuckPerms API is a build-only dependency (`net.luckperms:api:5.5`); it is not bundled. The jar only
  loads the title code when LuckPerms is present.

### Data files

- `data/vbv_required_mods/dimension/dungeon.json`: void flat dimension with `type: vbv_required_mods:dungeon` and the
  `minecraft:the_void` biome. Dungeons are built by the mod when a player enters.
- `data/vbv_required_mods/dimension_type/dungeon.json`: dimension type (no skylight, fixed time, 256-block height).
- The balance, difficulty list, themes, mob pools and boss rules live in `protocol/DungeonDifficulty.java`,
  `protocol/DungeonBalance.java` and `protocol/DungeonShop.java`; room and hallway plans live in
  `protocol/DungeonLayout.java`; title rules and colour codes in `protocol/DungeonTitles.java`; saved player data
  (tokens, selected difficulty, cleared mask, clears, lane, title choice and placed blocks) in
  `protocol/DungeonLedger.java` and `DungeonState.java`. Version 2 ledger saves are read; version 1 floor saves keep
  tokens, lane, placed blocks and Coal clears (a paid floor-10 boss becomes a Coal Caverns clear) and drop old floor
  titles. Keep-inventory handling is in `DungeonInventory.java`; block protection in `DungeonProtection.java`;
  LuckPerms writing in `LuckPermsTitles.java`; the title, shop and difficulty menus in `DungeonTitleMenu.java`,
  `DungeonShopMenu.java` and `DungeonDifficultyMenu.java`; and commands, spawning, waves, boss fights and lane cleanup
  in `VBVDungeons.java` and the shell and room builder in `DungeonArena.java`.

### Limits and checks

- The dungeon is built and ticked on the server thread. It needs no client mod: `/dungeon`, `/dungeon titles` and
  `/dungeon shop` use vanilla chest-style menus, and the rest is chat, action-bar text and the boss bar. A first build
  of a lane clears and rebuilds its area, so expect a short pause while the shell and dressing are placed.
- The plain-JVM checks (`bash test/run-protocol-tests.sh`) cover the four difficulties and their themes, the 10x Hard
  stats, mob pools including illagers and non-natural mobs, the 10 base bosses and 4 Rush variants, stat caps, clear
  rewards, the 14 Boss Rush waves, the 6-room HardDungeon-style layout, all room/hallway plans (bounds, protected
  markers, walls closed, every room and exit reachable from the entry), shop stock and prices by clears, ledger
  save/load and version 1 migration, title unlocks and choices, placed-block ownership and caps, and lane cleanup
  rules. Building a room in a live world, mob spawning and pathing, boss scale/gear/effects, menus and clicks,
  `/dungeon` start teleports, keep-inventory restore, block protection, the upload of this jar to a real server and
  play-throughs of all four difficulties were not run with a real player here, so check those on your server. The
  Bloom, Breezy and Solas shader scenes ran in headless Chromium WebGL2 without GL errors; the games' own 20-chunk FPS
  and 2 GB memory target was not measured here because the workspace has no runnable game client, so test that in the
  built client.

## Requirements

- A **Fabric 26.2 server** (Minecraft 26.2 is non-obfuscated, so there are no Yarn mappings to pick).
- **Fabric Loader 0.20.1+** and **Fabric API 0.161.0+26.2** in the server's `mods/` folder (the mod uses Fabric API's
  networking, join event and command APIs).
- Optional: **LuckPerms** (5.x) for dungeon chat titles. It is not needed for the dungeon itself.
- Java 25 to build; the built jar runs on the server's Java 25. Building needs Maven Central once for the LuckPerms
  API (`compileOnly`); it is not packaged into the jar.

## Build

```bash
cd ServerSideMod
./gradlew build          # jar in build/libs/vbv-required-mods-1.0.0.jar (needs Maven Central for the LuckPerms API at build time)
```

The `.github/workflows/08-compile-serverside-mod.yml` workflow does the same on every change under `ServerSideMod/`
and uploads the jar as a build artifact. The game-free protocol code is checked first with
`bash test/run-protocol-tests.sh`, which needs only a JDK.

## Install

1. Put `vbv-required-mods-1.0.0.jar` and Fabric API into the server's `mods/` folder. Add LuckPerms too if you want the dungeon titles.
2. Start the server once: it writes `config/vbv-required-mods.json` with nothing required.
3. Fill in the mods, then run `/vbvmods reload` (or restart).

## Config

```json
{
  "message": "This server uses the Arena weapon pack.",
  "enforce": false,
  "allowClientsWithoutRegistrySync": true,
  "modsListTimeoutSeconds": 5,
  "mods": [
    {
      "id": "critical_strike",
      "name": "Critical Strike",
      "version": ">=1.0.0",
      "url": "https://packs.example.com/critical_strike-1.0.6.zip",
      "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
      "size": 48213
    }
  ]
}
```

| Field | Meaning |
| --- | --- |
| `message` | Text at the top of the client's screen (240 characters at most). |
| `enforce` | `true` disconnects a player whose list does not satisfy the config while they are still joining, before they reach the world; `false` only shows the screen. |
| `allowClientsWithoutRegistrySync` | `true` marks the registries Fabric would sync optional at server start, so Fabric API does not disconnect a VBV client during registry sync before this mod can check it; `false` keeps Fabric's protection. |
| `modsListTimeoutSeconds` | How long the configuration phase waits for a client's mods list; 1-300, default 5. A VBV client sends it immediately; after this an enforcing server refuses a client that sent nothing. |
| `mods[].id` | **Exact** mod id: `[a-z][a-z0-9_-]{1,63}`. No `vbv:` or `vbvclient:` prefix. |
| `mods[].name` | Shown on the client's screen; defaults to the id. |
| `mods[].version` | A range: `*`, `1.2.3`, `>=1.2`, `1.2.x`, `~1.2`, `^1.2`, `>=1.0 <2.0`, `1.0 || 2.0`. Defaults to `*`. |
| `mods[].url` | `https://` address of the pack zip, on a host with a dot in it. |
| `mods[].sha256` | 64 hex characters, checked by the client after the download. |
| `mods[].size` | The zip's exact size in bytes (1 to 24 MiB). |

The client's own limits are enforced here too: at most 16 mods, 24 MiB per file and 96 MiB in total. A broken entry is
reported in the log and on `/vbvmods reload`, and is left out instead of failing the whole config.

## The Fabric API registry-sync disconnect

A Fabric server with modded registry entries (items, blocks, ...) disconnects any client that cannot handle
`fabric:registry/sync` during the configuration phase, with "This server requires Fabric Loader and Fabric API installed
on your client!" and the namespaces of the modded entries. That happens before this mod's own check, so the client
never reaches the required-mods screen while it is on.

With `allowClientsWithoutRegistrySync` on (the default), the mod marks those registries optional at server start. Fabric
API then lets the client through and this mod's check decides. Fabric clients are still synced normally. The trade-off:
a client that does not know the server's extra registry entries may show wrong blocks or items, so turn the switch off
if the server adds content that joining clients must have. The log lists the registries and entry namespaces that were
marked, so it is clear when the switch did something.

`size` and `sha256` must be of the exact file the URL serves: the client discards a download that does not match. Build
the zip with the client's importer (for example `artifacts/build_critical_strike_mod.py`), then read its size and
`sha256sum` for the config.

The version is the version in the pack's own manifest (`fabric.mod.json`/`info.json`), not the file name.

## Protocol

| Channel | Direction | Body |
| --- | --- | --- |
| `vbvclient:mods` | client to server | one JSON string (format 1): `client`, `clientVersion`, `minecraft`, `mods[{id, version, kind, emulated?, backing?}]`, `truncated?` |
| `vbvclient:required_mods` | server to client | one JSON string (format 1): `message`, `mods[{id, name, version, url, sha256, size}]` |

Both payloads write their text with `writeUtf` (a VarInt length, then UTF-8), which is what the client uses. The client
sends its list twice - during the configuration phase, before it can join, and again at play login. Both copies are
registered here; the configuration copy decides, and with `enforce` on it is judged before the player enters the world.
Nothing else about the connection is changed.

The list is **self-reported by the client**: this mod stops honest players from forgetting to install a pack, and it is
not an anti-cheat. Entries the client marks `emulated` (its faked Fabric Loader and Fabric API) are matched like any
other entry, exactly as the client's own check does.

## Commands

| Command | What it does |
| --- | --- |
| `/vbvmods reload` | Re-reads the config and re-checks everyone online. Reports config problems. |
| `/vbvmods status` | Shows what is required and, for each player online, whether their list satisfies it. |

Both need command permission level 3 (ops have it). Players with that level also skip the requirement themselves,
which keeps the server usable while the config is being set up.

## What this cannot do

- It cannot make a client install anything: the player presses **Download and install** on the client's screen.
- It cannot verify the pack's contents; the client checks the size, the ZIP header and the SHA-256 the server gave.
- A server without this mod never asks anything, and the client then has nothing to reply to. A client without this
  mod (or any non-VBV client) never sends a list, so with `enforce` on it is kicked with the same message.

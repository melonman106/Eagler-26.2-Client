package com.melonman106.vbvclient.mods;

import static com.melonman106.vbvclient.mods.TestKit.check;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Checks for the content kinds added after projectiles: tools, armor, tags, interop, server messages and the rest. */
final class ModFeatureTests {
    private ModFeatureTests() {}

    static void run() {
        tools();
        armor();
        tags();
        interop();
        serverMessages();
        mapData();
        loot();
        spawns();
        render();
        packaging();
        newActions();
        permissionsAndAudit();
        bundles();
        entities();
        worldgen();
        applicationHelpers();
    }

    // ---- tools ----

    private static ModItems.ItemDef item(String json) {
        ModItems.Result result = ModItems.parse("m", "{\"items\":[" + json + "]}");
        check(result.problems().isEmpty(), "item parses: " + result.problems());
        return result.items().isEmpty() ? null : result.items().get(0);
    }

    static void tools() {
        ModItems.ItemDef pick = item("{\"id\":\"ruby_pick\",\"durability\":1200,"
            + "\"tool\":{\"type\":\"pickaxe\",\"tier\":\"diamond\",\"speed\":9,\"correct_for\":[\"#minecraft:mineable/pickaxe\"]}}");
        check(pick != null && pick.tool() != null, "a tool parses");
        check(pick != null && pick.tool().type().equals("pickaxe") && pick.tool().harvestLevel() == 3,
            "the tier becomes a harvest level (diamond 3)");
        check(pick != null && Math.abs(pick.tool().speed() - 9.0F) < 0.001F, "the speed is what the mod asked for");
        check(pick != null && pick.tool().correctFor().equals(List.of("#minecraft:mineable/pickaxe")),
            "correct_for keeps a tag");

        ModItems.Result noDurability = ModItems.parse("m",
            "{\"items\":[{\"id\":\"t\",\"tool\":{\"type\":\"axe\",\"tier\":\"iron\"}}]}");
        check(noDurability.problems().stream().anyMatch(problem -> problem.contains("durability")),
            "a tool without durability is refused: " + noDurability.problems());

        ModItems.Result badType = ModItems.parse("m",
            "{\"items\":[{\"id\":\"t\",\"durability\":10,\"tool\":{\"type\":\"laser\"}}]}");
        check(!badType.problems().isEmpty(), "an unknown tool type is refused");

        ModItems.ItemDef stone = item("{\"id\":\"s\",\"durability\":10,\"tool\":{\"type\":\"shovel\",\"tier\":\"stone\"}}");
        check(stone != null && stone.tool().harvestLevel() == 1, "stone is harvest level 1");
        check(stone != null && stone.tool().correctFor().equals(List.of("#minecraft:mineable/shovel")),
            "a tool with no correct_for mines its own type's blocks");
        check(stone != null && stone.tool().speed() > 1.0F, "a default speed is faster than by hand");

        ModItems.Result both = ModItems.parse("m", "{\"items\":[{\"id\":\"b\",\"durability\":10,"
            + "\"tool\":{\"type\":\"axe\"},\"armor\":{\"slot\":\"helmet\"}}]}");
        check(both.problems().stream().anyMatch(problem -> problem.contains("both") || problem.contains("and a")),
            "an item cannot be a tool and armor: " + both.problems());
    }

    // ---- armor ----

    static void armor() {
        ModItems.ItemDef chest = item("{\"id\":\"ruby_chest\",\"durability\":592,"
            + "\"armor\":{\"slot\":\"chestplate\",\"defense\":8,\"toughness\":2,\"knockback_resistance\":0.1}}");
        check(chest != null && chest.armor() != null, "armor parses");
        check(chest != null && chest.armor().defense() == 8 && Math.abs(chest.armor().toughness() - 2.0) < 1.0E-6,
            "armor keeps its points and toughness");
        check(chest != null && chest.armor().texture().equals("m_chestplate"), "the default texture names the mod and slot");
        check(chest != null && chest.armor().soundId().equals("minecraft:item.armor.equip_iron"), "the default equip sound is iron");

        ModItems.ItemDef helmet = item("{\"id\":\"h\",\"durability\":100,\"armor\":{\"slot\":\"helmet\"}}");
        check(helmet != null && helmet.armor().defense() == 2, "a helmet's armor points default to iron's");

        ModItems.Result badSlot = ModItems.parse("m", "{\"items\":[{\"id\":\"h\",\"durability\":100,\"armor\":{\"slot\":\"cape\"}}]}");
        check(!badSlot.problems().isEmpty(), "an unknown armor slot is refused");

        ModItems.Result noDurability = ModItems.parse("m", "{\"items\":[{\"id\":\"h\",\"armor\":{\"slot\":\"helmet\"}}]}");
        check(!noDurability.problems().isEmpty(), "armor without durability is refused");

        ModItems.Result badSound = ModItems.parse("m",
            "{\"items\":[{\"id\":\"h\",\"durability\":100,\"armor\":{\"slot\":\"helmet\",\"equip_sound\":\"kazoo\"}}]}");
        check(!badSound.problems().isEmpty(), "an unknown equip sound is refused");
    }

    // ---- tags ----

    static void tags() {
        ModTags.Result result = ModTags.parse("ruby", "{\"items\":{\"gems\":[\"ruby\",\"ruby_shard\",\"minecraft:diamond\"]}}");
        check(result.problems().isEmpty(), "tags parse: " + result.problems());
        check(result.tags().of("items").get("ruby:gems").equals(List.of("ruby:ruby", "ruby:ruby_shard", "minecraft:diamond")),
            "a bare member gets the mod's namespace");

        ModTags.Result reserved = ModTags.parse("ruby", "{\"items\":{\"minecraft:planks\":[\"ruby\"]}}");
        check(!reserved.problems().isEmpty(), "a mod cannot redefine the game's tags");

        ModTags.Result badMember = ModTags.parse("ruby", "{\"items\":{\"gems\":[\"Ruby Gem!\"]}}");
        check(!badMember.problems().isEmpty(), "an invalid member is refused");

        ModPackage one = ModPackage.read(zip(Map.of(
            "info.json", "{\"schema\":1,\"id\":\"ruby\",\"name\":\"Ruby\",\"version\":\"1.0.0\"}",
            "tags.json", "{\"items\":{\"gems\":[\"ruby\"]}}",
            "interop.json", "{\"provide\":{\"tags\":{\"gems\":[\"ruby\"]}}}")));
        ModPackage two = ModPackage.read(zip(Map.of(
            "info.json", "{\"schema\":1,\"id\":\"sapphire\",\"name\":\"Sapphire\",\"version\":\"1.0.0\"}",
            "interop.json", "{\"provide\":{\"tags\":{\"gems\":[\"sapphire\"]}}}")));
        check(one.ok() && two.ok(), "both tag mods read: " + one.problems + two.problems);
        ModTags.Index index = ModTags.build(List.of(one, two));
        check(index.member("items", "ruby:gems", "ruby:ruby"), "a mod's own tag keeps its members");
        check(index.member("items", "vbvinterop:gems", "ruby:ruby") && index.member("items", "vbvinterop:gems", "sapphire:sapphire"),
            "two mods contribute to one #vbvinterop tag");
        check(index.contributors("items", "ruby:gems").contains("ruby"), "the index remembers who published a tag");
    }

    // ---- interop ----

    static void interop() {
        ModInterop.Result result = ModInterop.parse("ruby", "{\"provide\":{\"tags\":{\"gems\":[\"ruby\"]},"
            + "\"values\":{\"gem_power\":4,\"greeting\":\"hi\",\"hard\":true}},"
            + "\"listen\":[{\"channel\":\"gem_used\",\"do\":[{\"message\":\"The gem hums.\"}]}],"
            + "\"send\":[{\"on\":\"item_use\",\"target\":\"ruby\",\"channel\":\"gem_used\",\"value\":\"ruby\"}]}");
        check(result.problems().isEmpty() && result.warnings().isEmpty(),
            "interop parses: " + result.problems() + result.warnings());
        ModInterop.Def def = result.interop();
        check(def.contributions().size() == 1 && def.contributions().get(0).tag().equals("vbvinterop:gems"),
            "provide.tags publishes under #vbvinterop:gems");
        check(def.values().size() == 3, "three values are published");
        check(def.bindings().size() == 2, "a listener and a sender become two event rules: " + def.bindings().size());
        ModEvents.Binding listen = def.bindings().get(0);
        check(listen.event() == ModEvents.Event.INTEROP_MESSAGE && "gem_used".equals(listen.target()),
            "listening is an interop_message rule for that channel");
        ModEvents.Binding send = def.bindings().get(1);
        check(send.event() == ModEvents.Event.ITEM_USE && send.actions().size() == 1
            && send.actions().get(0).kind() == ModEvents.Kind.INTEROP
            && "gem_used".equals(send.actions().get(0).id()), "sending is an interop action on the event");

        ModInterop.Result badChannel = ModInterop.parse("m",
            "{\"send\":[{\"on\":\"item_use\",\"target\":\"a\",\"channel\":\"Bad Channel!\"}]}");
        check(!badChannel.problems().isEmpty(), "an invalid channel is refused");

        check(ModInterop.owns("ruby", "ruby:gem_power") && ModInterop.owns("ruby", "self:gem_power"),
            "a mod owns its own values and the self: form");
        check(!ModInterop.owns("ruby", "other:gem_power"), "a mod cannot write another mod's value");
        check(ModInterop.resolve("ruby", "self:gem_power").equals("ruby:gem_power"), "self: resolves to the mod's id");

        ModPackage pkg = ModPackage.read(zip(Map.of(
            "info.json", "{\"schema\":1,\"id\":\"ruby\",\"name\":\"Ruby\",\"version\":\"1.0.0\"}",
            "events.json", "{\"events\":[{\"on\":\"item_use\",\"target\":\"a\",\"do\":[{\"message\":\"x\"}]}]}",
            "interop.json", "{\"listen\":[{\"channel\":\"gem_used\",\"do\":[{\"message\":\"y\"}]}]}")));
        check(pkg.ok(), "a mod with events and interop reads: " + pkg.problems);
        check(pkg.allEvents().size() == 2, "allEvents merges events.json and interop");
        check(pkg.allEvents().get(1).index() >= 1000, "interop rules get their own index range");
    }

    // ---- server messages ----

    static void serverMessages() {
        check(ModServerMessages.parse("{\"format\":1,\"mod\":\"rpg\",\"type\":\"hud\",\"title\":\"QUEST\","
            + "\"lines\":[\"Talk to the smith\"]}").messages().size() == 1, "a hud message parses");
        check(!ModServerMessages.parse("{\"format\":2,\"mod\":\"rpg\",\"type\":\"hud\",\"title\":\"Q\",\"lines\":[]}").problems().isEmpty(),
            "another format is refused");
        check(!ModServerMessages.parse("{\"format\":1,\"mod\":\"RPG!\",\"type\":\"hud\"}").problems().isEmpty(),
            "an invalid mod id is refused");
        check(!ModServerMessages.parse("{\"format\":1,\"mod\":\"rpg\",\"type\":\"command\",\"command\":\"op @s\"}").problems().isEmpty(),
            "there is no command message type");

        ModServerMessages.Result channel = ModServerMessages.parse(
            "{\"format\":1,\"mod\":\"rpg\",\"type\":\"channel\",\"channel\":\"boss_phase\",\"value\":\"2\"}");
        check(channel.messages().size() == 1 && "boss_phase".equals(channel.messages().get(0).channel()),
            "a channel message parses");

        ModServerMessages.Result palette = ModServerMessages.parse(
            "{\"format\":1,\"mod\":\"worldmap\",\"type\":\"palette\",\"colors\":[\"#7a7a7a\",\"#8b5a2b\"]}");
        check(palette.messages().size() == 1 && palette.messages().get(0).palette().length == 2, "a palette parses");

        String cells = "A".repeat(ModMapData.CELLS);
        ModServerMessages.Result chunks = ModServerMessages.parse("{\"format\":1,\"mod\":\"worldmap\",\"type\":\"chunks\","
            + "\"chunks\":[{\"x\":0,\"z\":0,\"c\":\"" + cells + "\"}]}");
        check(chunks.messages().size() == 1 && chunks.messages().get(0).chunks().size() == 1, "a chunk parses");
        check(!ModServerMessages.parse("{\"format\":1,\"mod\":\"worldmap\",\"type\":\"chunks\","
            + "\"chunks\":[{\"x\":0,\"z\":0,\"c\":\"short\"}]}").problems().isEmpty(), "a short chunk is refused");
        check(!ModServerMessages.parse("{\"format\":1,\"mod\":\"worldmap\",\"type\":\"chunks\","
            + "\"chunks\":[{\"x\":0,\"z\":0,\"c\":\"" + "!".repeat(ModMapData.CELLS) + "\"}]}").problems().isEmpty(),
            "a chunk with a character outside the alphabet is refused");
        check(!ModServerMessages.parse("{\"format\":1,\"mod\":\"worldmap\",\"type\":\"chunks\","
            + "\"chunks\":[{\"x\":1.5,\"z\":0,\"c\":\"" + cells + "\"}]}").problems().isEmpty(),
            "a fractional chunk position is refused");
        check(!ModServerMessages.parse("{\"format\":1,\"mod\":\"worldmap\",\"type\":\"chunks\","
            + "\"chunks\":[{\"x\":0,\"z\":0,\"c\":\"" + cells + "\",\"d\":\"Not A Dimension\"}]}").problems().isEmpty(),
            "an invalid chunk dimension is refused");

        ModPackage pkg = ModPackage.read(zip(Map.of(
            "info.json", "{\"schema\":1,\"id\":\"rpg\",\"name\":\"RPG\",\"version\":\"1.0.0\",\"server\":[\"hud\",\"map\"]}")));
        check(pkg.ok(), "a mod can declare server kinds: " + pkg.problems);
        check(ModServerMessages.accepts(pkg, "hud"), "the mod accepts hud");
        check(ModServerMessages.accepts(pkg, "chunks") && ModServerMessages.accepts(pkg, "palette"),
            "map covers the palette and chunk kinds");
        check(!ModServerMessages.accepts(pkg, "channel"), "a kind it did not list is refused");
        check(ModServerMessages.accepts(pkg, "clear"), "a mod with map can be cleared");
        ModPackage hudOnly = ModPackage.read(zip(Map.of(
            "info.json", "{\"schema\":1,\"id\":\"hudmod\",\"name\":\"HUD\",\"version\":\"1.0.0\",\"server\":[\"hud\"]}")));
        check(ModServerMessages.accepts(hudOnly, "clear") && !ModServerMessages.accepts(hudOnly, "chunks"),
            "a hud-only mod can be cleared but not sent map chunks");

        ModPackage none = ModPackage.read(zip(Map.of(
            "info.json", "{\"schema\":1,\"id\":\"quiet\",\"name\":\"Quiet\",\"version\":\"1.0.0\"}")));
        check(!ModServerMessages.accepts(none, "hud"), "a mod that did not opt in accepts nothing");

        ModPackage bad = ModPackage.read(zip(Map.of(
            "info.json", "{\"schema\":1,\"id\":\"rpg\",\"name\":\"RPG\",\"version\":\"1.0.0\",\"server\":[\"everything\"]}")));
        check(!bad.ok(), "an unknown server kind rejects the mod");
    }

    // ---- map data ----

    static void mapData() {
        int[] indices = new int[ModMapData.CELLS];
        for (int i = 0; i < indices.length; i++) indices[i] = i % ModMapData.MAX_PALETTE;
        String encoded = ModMapData.encode(indices);
        check(encoded != null && encoded.length() == ModMapData.CELLS, "a chunk of indices encodes to 256 characters");
        check(java.util.Arrays.equals(ModMapData.decode(encoded), indices), "encode and decode round-trip");
        check(ModMapData.decode("x") == null, "a short chunk does not decode");
        check(ModMapData.decode("!".repeat(ModMapData.CELLS)) == null, "a bad character does not decode");

        int[] palette = {0x7a7a7a, 0x8b5a2b};
        int[] colours = ModMapData.colors("A".repeat(ModMapData.CELLS), palette);
        check(colours != null && colours[0] == (0xFF000000 | 0x7a7a7a), "the palette gives each cell a colour");
        check(ModMapData.colors("C".repeat(ModMapData.CELLS), palette) == null, "an index outside the palette is refused");
        check(ModMapData.nearest(palette, 0x7b7b7b) == 0 && ModMapData.nearest(palette, 0x8b5a2b) == 1,
            "the nearest palette entry is found");
        check(ModMapData.encodeColors(new int[] {0xFF7A7A7A}, palette) == null, "a chunk must have 256 cells");
    }

    // ---- loot ----

    static void loot() {
        String pool = "{\"loot\":[{\"table\":\"minecraft:chests/simple_dungeon\",\"pool\":{"
            + "\"rolls\":1,\"entries\":[{\"type\":\"minecraft:item\",\"name\":\"ruby_tools:ruby\",\"weight\":5}]}}]}";
        ModLoot.Result ok = ModLoot.parse("ruby_tools", pool);
        check(ok.problems().isEmpty() && ok.pools().size() == 1, "an allowed loot pool parses: " + ok.problems());
        check(ModLoot.poolsFor(ok.pools(), "minecraft:chests/simple_dungeon").size() == 1, "the pool is found by table");

        ModLoot.Result badFunction = ModLoot.parse("m", "{\"loot\":[{\"table\":\"minecraft:chests/simple_dungeon\","
            + "\"pool\":{\"rolls\":1,\"entries\":[{\"type\":\"minecraft:item\",\"name\":\"minecraft:stick\","
            + "\"functions\":[{\"function\":\"minecraft:set_nbt\"}]}]}}]}");
        check(!badFunction.problems().isEmpty(), "a function outside the whitelist is refused");

        ModLoot.Result badEntry = ModLoot.parse("m", "{\"loot\":[{\"table\":\"minecraft:chests/simple_dungeon\","
            + "\"pool\":{\"rolls\":1,\"entries\":[{\"type\":\"minecraft:loot_table\",\"name\":\"x\"}]}}]}");
        check(!badEntry.problems().isEmpty(), "an entry type outside the whitelist is refused");

        ModLoot.Result badKey = ModLoot.parse("m", "{\"loot\":[{\"table\":\"minecraft:chests/simple_dungeon\","
            + "\"pool\":{\"rolls\":1,\"nested\":true,\"entries\":[{\"type\":\"minecraft:item\",\"name\":\"minecraft:stick\"}]}}]}");
        check(!badKey.problems().isEmpty(), "a pool field outside the whitelist is refused");
    }

    // ---- spawns ----

    static void spawns() {
        ModSpawns.Result result = ModSpawns.parse("rpg", "{\"spawns\":["
            + "{\"mob\":\"minecraft:zombie\",\"mode\":\"remove\",\"biomes\":[\"minecraft:desert\"]},"
            + "{\"mob\":\"minecraft:pig\",\"mode\":\"set_weight\",\"weight\":30,\"biomes\":[\"#minecraft:is_forest\"]},"
            + "{\"mob\":\"ember_hound\",\"weight\":8,\"group\":[1,3],\"biomes\":[\"minecraft:desert\"],"
            + "\"if\":{\"light_max\":7,\"block_below\":[\"minecraft:sand\"]}}]}");
        check(result.problems().isEmpty() && result.rules().size() == 3, "spawn rules parse: " + result.problems());
        List<ModSpawns.Entry> vanilla = new ArrayList<>(List.of(
            new ModSpawns.Entry("minecraft:zombie", 100), new ModSpawns.Entry("minecraft:pig", 10)));
        List<ModSpawns.Entry> desert = ModSpawns.apply(result.rules(), "minecraft:desert", vanilla);
        check(desert.stream().noneMatch(entry -> entry.mob().equals("minecraft:zombie")), "remove drops the mob in that biome");
        check(desert.stream().anyMatch(entry -> entry.mob().equals("rpg:ember_hound") && entry.weight() == 8),
            "add appends the mod mob, namespaced");
        List<ModSpawns.Entry> forest = ModSpawns.apply(result.rules(), "minecraft:birch_forest", vanilla);
        check(forest.stream().anyMatch(entry -> entry.mob().equals("minecraft:pig") && entry.weight() == 30),
            "set_weight changes the weight in a biome tag");
        check(forest.stream().anyMatch(entry -> entry.mob().equals("minecraft:zombie")), "a rule for another biome leaves this one alone");
        ModSpawns.Rule placement = ModSpawns.placementFor(result.rules(), "rpg:ember_hound", "minecraft:desert");
        check(placement != null && placement.placement().lightMax() == 7, "the placement conditions are kept");

        ModSpawns.Result bad = ModSpawns.parse("m", "{\"spawns\":[{\"mob\":\"x\",\"biomes\":[\"plains\"],\"if\":{\"moon\":\"full\"}}]}");
        check(!bad.problems().isEmpty(), "an unknown spawn condition is refused");
        check(!ModSpawns.parse("m", "{\"spawns\":[{\"mob\":\"x\"}]}").problems().isEmpty(), "a spawn rule needs a biome");
    }

    // ---- render ----

    static void render() {
        ModRender.Result result = ModRender.parse("ruby", "{\"tints\":{\"ruby_ore\":\"#E0115F\"},"
            + "\"sky\":{\"minecraft:overworld\":{\"sky\":\"#6A5ACD\",\"fog\":\"#C8B6FF\"}}}");
        check(result.problems().isEmpty(), "render rules parse: " + result.problems());
        check(result.render().tints().get("ruby:ruby_ore") == 0xE0115F, "a tint is a block id and a colour");
        check(result.render().skies().get("minecraft:overworld").skyColor() == 0x6A5ACD, "a sky colour is kept");
        check(!ModRender.parse("m", "{\"tints\":{\"a\":\"#GGGGGG\"}}").problems().isEmpty(), "a bad colour is refused");
        check(!ModRender.parse("m", "{\"sky\":{\"minecraft:overworld\":{}}}").problems().isEmpty(),
            "a sky entry needs a colour");
    }

    // ---- whole packages ----

    static void packaging() {
        ModPackage pkg = ModPackage.read(zipBytes(allKindFiles()));
        check(pkg.ok(), "the combined mod reads: " + pkg.problems);
        check(pkg.kinds.contains("tool"), "its tool kind is reported");
        check(pkg.kinds.contains("tag") && pkg.kinds.contains("interop") && pkg.kinds.contains("server"),
            "its tag, interop and server kinds are reported: " + pkg.kinds);
        check(pkg.manifest.serverKinds.equals(List.of("hud", "channel")), "its server kinds are kept");
        check(pkg.items.get(0).tool() != null && pkg.items.get(0).tool().isSword(), "the sword is a tool");
        check(pkg.allEvents().isEmpty(), "no events means no rules");
    }

    // ---- the new actions and conditions ----

    static void newActions() {
        ModEvents.Result result = ModEvents.parse("m", "{\"events\":["
            + "{\"on\":\"item_use\",\"target\":\"a\",\"do\":["
            + "{\"heal\":4},{\"feed\":6},{\"clear_effects\":true},{\"ignite\":5},{\"xp\":10},"
            + "{\"title\":\"Welcome\",\"subtitle\":\"Hero\"},{\"cooldown\":40},"
            + "{\"add_value\":\"self:phase\",\"by\":1}]},"
            + "{\"on\":\"item_use\",\"target\":\"b\",\"do\":["
            + "{\"set_value\":\"self:phase\",\"to\":2},{\"interop\":\"gem_used\",\"value\":\"ruby\"}]}]}");
        check(result.problems().isEmpty() && result.warnings().isEmpty(),
            "the new actions parse: " + result.problems() + result.warnings());
        List<ModEvents.Action> actions = result.bindings().get(0).actions();
        check(actions.size() == 8, "all eight actions of the first rule are kept: " + actions.size());
        check(actions.get(0).kind() == ModEvents.Kind.HEAL && Math.abs(actions.get(0).volume() - 4.0F) < 0.001F, "heal");
        check(actions.get(3).kind() == ModEvents.Kind.IGNITE && actions.get(3).amount() == 5, "ignite is seconds");
        check(actions.get(5).kind() == ModEvents.Kind.TITLE && "Welcome".equals(actions.get(5).text()), "title");
        check(actions.get(7).kind() == ModEvents.Kind.ADD_VALUE && "m:phase".equals(actions.get(7).id()),
            "self: resolves to the mod's own value");
        List<ModEvents.Action> second = result.bindings().get(1).actions();
        check(second.size() == 2 && second.get(0).kind() == ModEvents.Kind.SET_VALUE, "a second rule is separate");
        check(second.get(1).kind() == ModEvents.Kind.INTEROP && "gem_used".equals(second.get(1).id()), "interop");

        ModEvents.Result foreign = ModEvents.parse("m",
            "{\"events\":[{\"on\":\"item_use\",\"target\":\"a\",\"do\":[{\"set_value\":\"other:phase\",\"to\":2}]}]}");
        check(foreign.bindings().isEmpty() && !foreign.warnings().isEmpty(),
            "a mod cannot write another mod's value: " + foreign.warnings());

        ModEvents.Result conditions = ModEvents.parse("m", "{\"events\":[{\"on\":\"item_use\",\"target\":\"a\","
            + "\"if\":{\"light_max\":7,\"block_below\":\"#minecraft:dirt\",\"offhand\":true,\"in_water\":false,"
            + "\"on_ground\":true,\"entity_type\":[\"minecraft:zombie\"],\"has_effect\":\"minecraft:speed\","
            + "\"value\":{\"key\":\"m:phase\",\"at_least\":2}},"
            + "\"do\":[{\"message\":\"x\"}]}]}");
        check(conditions.problems().isEmpty() && conditions.bindings().size() == 1,
            "the new conditions parse: " + conditions.problems() + conditions.warnings());
        ModEvents.Extra extra = conditions.bindings().get(0).condition().extra();
        check(extra.lightMax() == 7 && "#minecraft:dirt".equals(extra.blockBelow()), "light and block_below");
        check(Boolean.TRUE.equals(extra.offhand()) && extra.entityType().contains("minecraft:zombie"), "offhand and entity_type");
        check(extra.value() != null && extra.value().atLeast() == 2.0 && "m:phase".equals(extra.value().key()), "value test");

        ModEvents.Result badValue = ModEvents.parse("m", "{\"events\":[{\"on\":\"item_use\",\"target\":\"a\","
            + "\"if\":{\"value\":{\"key\":\"m:x\"}},\"do\":[{\"message\":\"x\"}]}]}");
        check(badValue.bindings().isEmpty(), "a value test with no comparison is dropped");

        ModEvents.Result channel = ModEvents.parse("m",
            "{\"events\":[{\"on\":\"interop_message\",\"target\":\"gem_used\",\"do\":[{\"message\":\"x\"}]}]}");
        check(channel.bindings().size() == 1 && "gem_used".equals(channel.bindings().get(0).target()),
            "interop_message uses its target as the channel");
        ModEvents.Result badChannel = ModEvents.parse("m",
            "{\"events\":[{\"on\":\"interop_message\",\"target\":\"Not A Channel\",\"do\":[{\"message\":\"x\"}]}]}");
        check(badChannel.bindings().isEmpty(), "a channel with spaces is refused");

        // A channel's value reaches {value}, and the listener's conditions still apply.
        EventTests.FakeEnv env = new EventTests.FakeEnv();
        env.channelValue = "7";
        EventTests.RecordingSink sink = new EventTests.RecordingSink();
        List<ModEvents.Binding> listeners = ModEvents.parse("m", "{\"events\":[{\"on\":\"interop_message\","
            + "\"target\":\"phase\",\"if\":{\"sneaking\":true},"
            + "\"do\":[{\"message\":\"phase {value}\"},{\"title\":\"Turn {value}\"}]}]}").bindings();
        EventDispatcher dispatcher = new EventDispatcher(List.of(new EventDispatcher.ModRules("m", false, 0, listeners)));
        dispatcher.fire(ModEvents.Event.INTEROP_MESSAGE, "phase", "p1", 1L, 0, 0, 0, env, sink);
        check(sink.log.isEmpty(), "a channel listener's if condition is checked: " + sink.log);
        env.sneaking = true;
        dispatcher.fire(ModEvents.Event.INTEROP_MESSAGE, "phase", "p1", 2L, 0, 0, 0, env, sink);
        check(sink.log.equals(List.of("message:phase 7", "title:Turn 7:null")), "{value} is filled: " + sink.log);
        sink.log.clear();
        dispatcher.fire(ModEvents.Event.INTEROP_MESSAGE, "other", "p1", 3L, 0, 0, 0, env, sink);
        check(sink.log.isEmpty(), "a channel nobody listens for does nothing");
    }

    // ---- permissions and the mod checker ----

    static void permissionsAndAudit() {
        ModManifest.Result declared = ModManifest.parse(ModManifest.Format.VBV,
            "{\"schema\":1,\"id\":\"ruby\",\"name\":\"Ruby\",\"version\":\"1.0.0\",\"permissions\":[\"HUD\",\" chat \"]}");
        check(declared.ok() && declared.manifest().permissions.equals(List.of("hud", "chat")),
            "permissions parse, trimmed and lower-cased: " + declared.problems());
        ModManifest.Result unknown = ModManifest.parse(ModManifest.Format.VBV,
            "{\"schema\":1,\"id\":\"ruby\",\"name\":\"Ruby\",\"version\":\"1.0.0\",\"permissions\":[\"teleport\"]}");
        check(unknown.ok() && unknown.manifest().permissions.isEmpty() && !unknown.warnings().isEmpty(),
            "an unknown permission is a warning, not a rejection: " + unknown.warnings());
        ModManifest.Result notList = ModManifest.parse(ModManifest.Format.VBV,
            "{\"schema\":1,\"id\":\"ruby\",\"name\":\"Ruby\",\"version\":\"1.0.0\",\"permissions\":\"hud\"}");
        check(!notList.ok(), "permissions must be a list");

        ModPackage quiet = ModPackage.read(itemMod(
            "{\"schema\":1,\"id\":\"ruby\",\"name\":\"Ruby\",\"version\":\"1.0.0\",\"provides\":[\"item\"]}",
            "{\"items\":[{\"id\":\"gem\"}]}"));
        check(quiet.ok(), "a minimal mod reads: " + quiet.problems);
        check(ModAudit.permissions(quiet).used().isEmpty(), "nothing is used by a mod with only items");

        ModPackage loud = ModPackage.read(itemMod(
            "{\"schema\":1,\"id\":\"ruby\",\"name\":\"Ruby\",\"version\":\"1.0.0\","
                + "\"provides\":[\"item\",\"button\"],\"permissions\":[\"hud\"]}",
            "{\"items\":[{\"id\":\"gem\"}]}",
            "events.json", "{\"events\":[{\"on\":\"item_use\",\"target\":\"gem\",\"do\":[{\"message\":\"hi\"}]}]}"));
        check(loud.ok(), "the loud mod reads: " + loud.problems);
        ModAudit.Permissions used = ModAudit.permissions(loud);
        check(used.used().contains("hud") && used.used().contains("chat"),
            "HUD and chat are derived from the content: " + used.used());
        check(used.undeclared().equals(List.of("chat")), "chat is used but not declared: " + used.undeclared());
        check(used.line().contains("chat") && used.line().startsWith("Uses"), "the line reads well: " + used.line());

        ModPackage declaredAll = ModPackage.read(itemMod(
            "{\"schema\":1,\"id\":\"ruby\",\"name\":\"Ruby\",\"version\":\"1.0.0\","
                + "\"provides\":[\"item\",\"button\"],\"permissions\":[\"hud\",\"chat\"]}",
            "{\"items\":[{\"id\":\"gem\"}]}",
            "events.json", "{\"events\":[{\"on\":\"item_use\",\"target\":\"gem\",\"do\":[{\"message\":\"hi\"}]}]}"));
        check(ModAudit.permissions(declaredAll).declaresEverything(), "a full declaration leaves nothing undeclared");

        ModAudit.Check good = ModAudit.check(itemMod(
            "{\"schema\":1,\"id\":\"ruby\",\"name\":\"Ruby\",\"version\":\"1.0.0\",\"provides\":[\"item\"],\"permissions\":[\"hud\"]}",
            "{\"items\":[{\"id\":\"gem\"}]}"));
        check(good.ok(), "a complete mod passes the checker: " + good.text());
        check(good.text().contains("Notes") && good.text().contains("Permissions:"),
            "the report has notes: " + good.text());

        ModAudit.Check missingTexture = ModAudit.check(zip(Map.of(
            "info.json", "{\"schema\":1,\"id\":\"ruby\",\"name\":\"Ruby\",\"version\":\"1.0.0\",\"provides\":[\"item\"]}",
            "items.json", "{\"items\":[{\"id\":\"gem\"}]}")));
        check(!missingTexture.ok() && missingTexture.errors().stream().anyMatch(e -> e.contains("textures/item/gem.png")),
            "a missing item texture is reported: " + missingTexture.errors());

        ModAudit.Check badTag = ModAudit.check(itemMod(
            "{\"schema\":1,\"id\":\"ruby\",\"name\":\"Ruby\",\"version\":\"1.0.0\",\"provides\":[\"item\"]}",
            "{\"items\":[{\"id\":\"gem\"}]}",
            "tags.json", "{\"items\":{\"gems\":[\"ruby:missing\"]}}"));
        check(badTag.warnings().stream().anyMatch(w -> w.contains("ruby:missing")), "a tag naming a missing item is reported");

        ModAudit.Check broken = ModAudit.check(text("not a zip"));
        check(!broken.ok() && broken.text().contains("NOT LOADABLE"),
            "a file that is not a zip is refused: " + broken.text());
    }

    // ---- mod bundles and share links ----

    static void bundles() {
        String hashA = "a".repeat(64);
        String hashB = "b".repeat(64);
        ModBundle.Bundle bundle = ModBundle.create("Camp", "A small pack", List.of(
            new ModBundle.Member("ruby", "Ruby", "1.0.0", hashA, 1200L, "https://example.com/ruby.zip"),
            new ModBundle.Member("ember", "Ember", "2.0.0", hashB, 800L, "")));
        check(bundle.ok() && bundle.members().size() == 2, "a bundle is built: " + bundle.problems());
        check(!bundle.installable(), "a bundle with a member that has no URL is not one-click installable");

        String link = ModBundle.link(bundle);
        check(link != null && link.startsWith(ModBundle.PREFIX), "a bundle has a link");
        ModBundle.Bundle read = ModBundle.fromLink(link);
        check(read.ok() && read.name().equals("Camp") && read.members().size() == 2, "the link reads back: " + read.problems());
        check(read.members().get(0).sha256().equals(hashA) && read.members().get(0).url().startsWith("https://"),
            "the link keeps the hash and URL");
        check(read.members().get(1).url().isEmpty(), "a member without a URL stays without one");

        ModBundle.Bundle reparsed = ModBundle.parse(ModBundle.toJson(bundle));
        check(reparsed.ok() && reparsed.members().get(1).id().equals("ember"), "the .vbvpack JSON reads back");

        ModBundle.Bundle badHash = ModBundle.create("Bad", "", List.of(
            new ModBundle.Member("ruby", "Ruby", "1.0.0", "abc", 10L, "")));
        check(!badHash.ok(), "a bad SHA-256 is refused");
        ModBundle.Bundle badUrl = ModBundle.create("Bad", "", List.of(
            new ModBundle.Member("ruby", "Ruby", "1.0.0", hashA, 10L, "http://example.com/ruby.zip")));
        check(!badUrl.ok(), "a plain http download is refused");
        ModBundle.Bundle duplicate = ModBundle.create("Bad", "", List.of(
            new ModBundle.Member("ruby", "Ruby", "1.0.0", hashA, 10L, ""),
            new ModBundle.Member("ruby", "Ruby again", "1.0.1", hashB, 10L, "")));
        check(!duplicate.ok(), "a duplicate id is refused");
        check(!ModBundle.fromLink("https://example.com").ok(), "a non-pack link is refused");

        Map<String, String> held = Map.of("ruby", hashA);
        List<ModBundle.Match> matches = ModBundle.match(bundle, held, Map.of("ruby", "1.0.0"));
        check(matches.get(0).state() == ModBundle.State.PRESENT, "an identical file is present");
        check(matches.get(1).state() == ModBundle.State.MISSING, "an absent mod is missing");
        check(ModBundle.match(bundle, Map.of("ruby", hashB), Map.of()).get(0).state() == ModBundle.State.DIFFERENT_FILE,
            "a different file with the same id is noticed");
        check(!ModBundle.create("Bad", "", List.of(
                new ModBundle.Member("a".repeat(70), "Long", "1.0.0", hashA, 10L, ""))).ok(),
            "an overlong id is refused instead of truncated");
        check(!ModBundle.create("Bad", "", List.of(
                new ModBundle.Member("ruby", "R", "1".repeat(41), hashA, 10L, ""))).ok(),
            "an overlong version is refused");
        check(!ModBundle.create("Bad", "", List.of(
                new ModBundle.Member("ruby", "R", "1.0.0", "a".repeat(65), 10L, ""))).ok(),
            "a 65-character hash is refused, not cut down to 64");
        check(!ModBundle.create("Bad", "", List.of(
                new ModBundle.Member("ruby", "R", "1.0.0", hashA, 10L, "https://example.com/" + "a".repeat(400)))).ok(),
            "an overlong URL is refused, not cut down");
        check(ModBundle.match(bundle, Map.of("ruby", hashB), Map.of("ruby", "0.9.0")).get(0).state()
                == ModBundle.State.DIFFERENT_VERSION,
            "an older installed version is named as a version difference");
        check(ModBundle.match(bundle, Map.of("ruby", hashB), Map.of("ruby", "1.0.0")).get(0).state()
                == ModBundle.State.DIFFERENT_FILE,
            "the same version with different bytes is named as a file difference");

        check(ModBundle.sha256("abc".getBytes(StandardCharsets.UTF_8))
                .equals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"),
            "SHA-256 matches the standard vector for abc");
        check(ModBundle.sha256(new byte[0])
                .equals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"),
            "SHA-256 matches the empty vector");

        List<ModBundle.Member> many = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            many.add(new ModBundle.Member("mod" + i, "A pack member with a name long enough to share " + i,
                "1.0.0", hashA, 10L, ""));
        }
        ModBundle.Bundle huge = ModBundle.create("Huge", "", many);
        check(ModBundle.link(huge) == null, "a pack too large for a link says so instead of producing one");
    }

    // ---- mobs and world generation ----

    static void entities() {
        String info = "{\"schema\":1,\"id\":\"ruby\",\"name\":\"Ruby\",\"version\":\"1.0.0\",\"provides\":[\"entity\"]}";
        String def = "{\"entities\":[{\"id\":\"ember_hound\",\"name\":\"Ember Hound\",\"category\":\"monster\","
            + "\"body\":\"quadruped\",\"texture\":\"entity/ember_hound\",\"size\":{\"width\":0.6,\"height\":0.85},"
            + "\"attributes\":{\"health\":20,\"attack_damage\":4,\"speed\":0.3,\"follow_range\":24},"
            + "\"goals\":[\"float\",{\"melee_attack\":{\"speed\":1.2}},\"look_at_player\"],"
            + "\"targets\":[\"hurt_by\",{\"nearest\":[\"minecraft:player\"]}],"
            + "\"flags\":{\"fire_immune\":true},\"sounds\":{\"ambient\":\"minecraft:entity.wolf.growl\"},"
            + "\"spawn_egg\":{\"base\":\"#7A2E1B\",\"spots\":\"#F2A33A\"}}]}";
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("info.json", text(info));
        files.put("entities.json", text(def));
        files.put("assets/ruby/textures/entity/ember_hound.png", PNG);
        ModPackage pkg = ModPackage.read(zipBytes(files));
        check(pkg.ok(), "a mod with a mob reads: " + pkg.problems);
        check(pkg.entities.size() == 1 && pkg.kinds.contains("entity"), "the mob is kept as an entity kind");
        ModEntities.Def mob = pkg.entities.get(0);
        check(mob.id().equals("ember_hound") && mob.category().equals("monster") && mob.health() == 20.0D,
            "the mob's identity and stats are read");
        check(mob.goals().size() == 3 && mob.goals().get(1).type().equals("melee_attack")
            && Math.abs(mob.goals().get(1).speed() - 1.2D) < 1.0E-6, "goals and their settings are read");
        check(mob.targets().size() == 2 && mob.targets().get(1).entities().equals(List.of("minecraft:player")),
            "targets are read");
        check(mob.flags().fireImmune() && mob.egg().base() == 0x7A2E1B, "flags and the spawn-egg colours are read");
        check(mob.textureFile("ruby").equals("assets/ruby/textures/entity/ember_hound.png"), "the texture path is derived");

        Map<String, byte[]> noTexture = new LinkedHashMap<>(files);
        noTexture.remove("assets/ruby/textures/entity/ember_hound.png");
        ModPackage missing = ModPackage.read(zipBytes(noTexture));
        check(missing.ok() && TestKit.any(missing.warnings, "is missing"), "a missing mob texture is a warning");

        ModEntities.Result badBody = ModEntities.parse("ruby", "{\"entities\":[{\"id\":\"x\",\"body\":\"dragon\"}]}");
        check(!badBody.problems().isEmpty(), "an unknown body is refused");
        ModEntities.Result badGoal = ModEntities.parse("ruby", "{\"entities\":[{\"id\":\"x\",\"goals\":[\"fly_away\"]}]}");
        check(!badGoal.problems().isEmpty(), "an unknown goal is refused");
        ModEntities.Result badTarget = ModEntities.parse("ruby", "{\"entities\":[{\"id\":\"x\",\"targets\":[{\"nearest\":[]}]}]}");
        check(!badTarget.problems().isEmpty(), "an empty nearest target is refused");

        ModManifest.Result declared = ModManifest.parse(ModManifest.Format.VBV,
            "{\"schema\":1,\"id\":\"ruby\",\"name\":\"Ruby\",\"version\":\"1.0.0\",\"provides\":[\"worldgen\"]}");
        check(declared.ok(), "worldgen is a known content kind");
    }

    static void worldgen() {
        String json = "{\"ores\":[{\"block\":\"ruby_ore\",\"replace\":[\"#minecraft:stone_ore_replaceables\"],"
            + "\"size\":6,\"per_chunk\":4,\"y\":[-48,32],\"biomes\":[\"#minecraft:is_overworld\"]}],"
            + "\"patches\":[{\"block\":\"ruby_flower\",\"on\":[\"minecraft:grass_block\"],"
            + "\"per_chunk\":0.15,\"tries\":24,\"spread\":6,\"biomes\":[\"minecraft:plains\"]}]}";
        ModWorldgen.Result parsed = ModWorldgen.parse("ruby", json);
        check(parsed.problems().isEmpty(), "worldgen parses: " + parsed.problems());
        check(parsed.worldgen().ores().size() == 1 && parsed.worldgen().patches().size() == 1, "ores and patches are kept");
        ModWorldgen.Ore ore = parsed.worldgen().ores().get(0);
        check(ore.block().equals("ruby:ruby_ore") && ore.replace().equals(List.of("#minecraft:stone_ore_replaceables")),
            "the block and a tag replace list are read");
        check(ore.size() == 6 && ore.perChunk() == 4 && ore.yMin() == -48 && ore.yMax() == 32, "the ore numbers are read");

        List<ModWorldgen.Placement> first = ModWorldgen.place(parsed.worldgen(), 4242L, 3, -7);
        List<ModWorldgen.Placement> again = ModWorldgen.place(parsed.worldgen(), 4242L, 3, -7);
        check(!first.isEmpty() && first.equals(again), "ore placement is deterministic for a chunk");
        boolean inBounds = true;
        for (ModWorldgen.Placement placement : first) {
            if (placement.x() < 0 || placement.x() > 15 || placement.z() < 0 || placement.z() > 15
                || placement.y() < -48 || placement.y() > 32) inBounds = false;
        }
        check(inBounds, "every ore position stays inside the chunk and the y range");
        check(first.size() <= parsed.worldgen().ores().get(0).size() * parsed.worldgen().ores().get(0).perChunk(),
            "a vein never places more blocks than it asks for");
        check(!ModWorldgen.place(parsed.worldgen(), 4242L, 4, -7).equals(first), "another chunk gets another arrangement");

        ModWorldgen.Result badY = ModWorldgen.parse("ruby", "{\"ores\":[{\"block\":\"ore\",\"y\":[10,0]}]}");
        check(!badY.problems().isEmpty(), "an inverted y range is refused");
        ModWorldgen.Result badBlock = ModWorldgen.parse("ruby", "{\"ores\":[{\"block\":\"Not A Block\"}]}");
        check(!badBlock.problems().isEmpty(), "an invalid block id is refused");

        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("info.json", text("{\"schema\":1,\"id\":\"ruby\",\"name\":\"Ruby\",\"version\":\"1.0.0\",\"provides\":[\"worldgen\"]}"));
        files.put("worldgen.json", text(json));
        ModPackage pkg = ModPackage.read(zipBytes(files));
        check(pkg.ok() && pkg.worldgen != null && pkg.kinds.contains("worldgen"), "a worldgen mod reads: " + pkg.problems);
        check(TestKit.any(pkg.warnings, "ores are placed in new chunks"), "the details say the ores are placed and the plants are not");
    }

    static void applicationHelpers() {
        ModPackage one = ModPackage.read(zip(Map.of(
            "info.json", "{\"schema\":1,\"id\":\"ruby\",\"name\":\"Ruby\",\"version\":\"1.0.0\"}",
            "tags.json", "{\"items\":{\"gems\":[\"ruby\",\"ruby_shard\"]}}")));
        ModPackage two = ModPackage.read(zip(Map.of(
            "info.json", "{\"schema\":1,\"id\":\"sapphire\",\"name\":\"Sapphire\",\"version\":\"1.0.0\"}",
            "interop.json", "{\"provide\":{\"tags\":{\"gems\":[\"sapphire\"]}}}")));
        check(one.ok() && two.ok(), "the tag mods read: " + one.problems + two.problems);
        ModTags.Index index = ModTags.build(List.of(one, two));
        List<String> expanded = index.expand("items", "#ruby:gems");
        check(expanded.equals(List.of("ruby:ruby", "ruby:ruby_shard")),
            "a tag expands to its members in order: " + expanded);
        check(index.expand("items", "#vbvinterop:gems").equals(List.of("sapphire:sapphire")),
            "an interop tag expands too: " + index.expand("items", "#vbvinterop:gems"));
        check(index.expand("items", "minecraft:diamond").equals(List.of("minecraft:diamond")),
            "a plain id is its own expansion");
        check(index.expand("items", "#ruby:missing").isEmpty(), "an unknown tag expands to nothing");

        ModLoot.Result loot = ModLoot.parse("ruby", "{\"loot\":["
            + "{\"table\":\"minecraft:chests/simple_dungeon\",\"pool\":{\"rolls\":1,\"entries\":[{\"type\":\"minecraft:item\",\"name\":\"ruby:ruby\"}]}},"
            + "{\"table\":\"minecraft:chests/simple_dungeon\",\"pool\":{\"rolls\":1,\"entries\":[{\"type\":\"minecraft:item\",\"name\":\"ruby:ruby_shard\"}]}},"
            + "{\"table\":\"ruby:chests/camp\",\"pool\":{\"rolls\":1,\"entries\":[{\"type\":\"minecraft:item\",\"name\":\"ruby:ruby\"}]}}]}");
        check(loot.problems().isEmpty(), "the loot pools parse: " + loot.problems());
        Map<String, List<com.google.gson.JsonObject>> byTable = ModLoot.byTable(loot.pools());
        check(byTable.size() == 2 && byTable.get("minecraft:chests/simple_dungeon").size() == 2,
            "pools are grouped by table without dropping duplicates");
    }

    // ---- helpers ----

    /** A 1x1 PNG, so a test item can have a real texture file. */
    private static final byte[] PNG = {
        (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 'I', 'H', 'D', 'R',
        0, 0, 0, 1, 0, 0, 0, 1, 8, 6, 0, 0, 0, 0x1F, 0x15, (byte) 0xC4, (byte) 0x89,
        0, 0, 0, 0x0A, 'I', 'D', 'A', 'T', 0x78, (byte) 0x9C, 0x63, 0, 1, 0, 0, 5, 0, 1,
        0x0D, 0x0A, 0x2D, (byte) 0xB4, 0, 0, 0, 0, 'I', 'E', 'N', 'D', (byte) 0xAE, 'B', '`', (byte) 0x82
    };

    /** The files of a mod that uses every new content kind at once. */
    private static Map<String, byte[]> allKindFiles() {
        Map<String, byte[]> out = new LinkedHashMap<>();
        out.put("info.json", text("{\"schema\":1,\"id\":\"rpg\",\"name\":\"RPG\",\"version\":\"1.0.0\","
            + "\"provides\":[\"item\",\"tag\",\"interop\",\"loot\",\"spawn\",\"render\",\"server\"],"
            + "\"server\":[\"hud\",\"channel\"]}"));
        out.put("items.json", text("{\"items\":[{\"id\":\"blade\",\"durability\":500,\"attack_damage\":7,"
            + "\"tool\":{\"type\":\"sword\",\"tier\":\"iron\"}}]}"));
        out.put("assets/rpg/textures/item/blade.png", PNG);
        out.put("tags.json", text("{\"items\":{\"blades\":[\"blade\"]}}"));
        out.put("interop.json", text("{\"provide\":{\"values\":{\"phase\":1}}}"));
        out.put("loot.json", text("{\"loot\":[{\"table\":\"rpg:chests/camp\",\"pool\":{\"rolls\":1,"
            + "\"entries\":[{\"type\":\"minecraft:item\",\"name\":\"rpg:blade\"}]}}]}"));
        out.put("spawns.json", text("{\"spawns\":[{\"mob\":\"minecraft:zombie\",\"mode\":\"remove\","
            + "\"biomes\":[\"minecraft:plains\"]}]}"));
        out.put("render.json", text("{\"tints\":{\"rpg:campfire\":\"#FF8800\"}}"));
        return out;
    }

    /** A one-item mod with its texture, plus optional extra files given as name/value pairs after the items.json. */
    private static byte[] itemMod(String info, String items, String... extra) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("info.json", text(info));
        files.put("items.json", text(items));
        files.put("assets/ruby/textures/item/gem.png", PNG);
        files.put("pack.png", PNG);
        for (int i = 0; i + 1 < extra.length; i += 2) files.put(extra[i], text(extra[i + 1]));
        return zipBytes(files);
    }

    private static byte[] text(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    static byte[] zipBytes(Map<String, byte[]> files) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> entry : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        } catch (java.io.IOException ex) {
            throw new IllegalStateException(ex);
        }
        return bytes.toByteArray();
    }

    static byte[] zip(Map<String, String> files) {
        Map<String, byte[]> bytes = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : files.entrySet()) bytes.put(entry.getKey(), text(entry.getValue()));
        return zipBytes(bytes);
    }
}

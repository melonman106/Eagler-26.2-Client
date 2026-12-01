package com.melonman106.vbvclient.mods;

import static com.melonman106.vbvclient.mods.TestKit.check;
import static com.melonman106.vbvclient.mods.TestKit.bytes;
import static com.melonman106.vbvclient.mods.TestKit.goodMod;
import static com.melonman106.vbvclient.mods.TestKit.read;

import java.util.List;
import java.util.Map;

/** Plain-JVM checks for the projectile, conditional-model and on-screen-button parts of the importable mods format. */
final class FeaturesTests {
    private FeaturesTests() {}

    static void run() {
        projectiles();
        conditionalModels();
        buttons();
        launchEvent();
        packageIntegration();
    }

    private static void projectiles() {
        ModProjectiles.Result ok = ModProjectiles.parse("demo", "{\"projectiles\":["
            + "{\"id\":\"dart\",\"item\":\"dart\",\"entity\":\"minecraft:snowball\",\"speed\":2,\"damage\":4.5,\"knockback\":0.4},"
            + "{\"id\":\"bolt\",\"item\":\"bolt\",\"entity\":\"arrow\",\"damage\":7,\"crit\":true}]}");
        check(ok.problems().isEmpty(), "projectiles.json: valid definitions are accepted");
        check(ok.projectiles().size() == 2, "projectiles.json: both definitions are read");
        check("snowball".equals(ok.projectiles().get(0).entity()), "projectiles.json: the minecraft: prefix is dropped");
        check(ok.projectiles().get(0).damage() == 4.5F, "projectiles.json: the damage is kept");
        check(ok.projectiles().get(1).crit(), "projectiles.json: crit is kept");

        ModProjectiles.Result bad = ModProjectiles.parse("demo", "{\"projectiles\":["
            + "{\"id\":\"dart\",\"item\":\"dart\",\"entity\":\"cow\"},"
            + "{\"id\":\"dart\",\"item\":\"other\"}]}");
        check(!bad.problems().isEmpty(), "projectiles.json: an unknown entity and a duplicate id are problems");

        ModProjectiles.Result defaults = ModProjectiles.parse("demo", "{\"projectiles\":[{\"id\":\"dart\",\"item\":\"dart\"}]}");
        check(defaults.problems().isEmpty(), "projectiles.json: entity defaults to snowball");
        check("snowball".equals(defaults.projectiles().get(0).entity()), "projectiles.json: the default entity is snowball");
    }

    private static void conditionalModels() {
        ModModels.Result result = ModModels.parse("demo", "{\"item_models\":["
            + "{\"item\":\"minecraft:diamond_sword\",\"model\":\"item/ruby_sword\",\"when\":{\"name\":\"*Ruby*\",\"damage\":[0,0.5]}},"
            + "{\"item\":\"*\",\"model\":\"demo:item/fallback\"}]}");
        check(result.problems().isEmpty(), "models.json: valid rules are accepted");
        check(result.rules().size() == 2, "models.json: both rules are read");
        check("demo:item/ruby_sword".equals(result.rules().get(0).model()), "models.json: the model gets the mod namespace");
        ModModels.Rule rule = result.rules().get(0);
        check(rule.matches("minecraft:diamond_sword", "My Ruby Blade", 0.25), "models.json: name and damage match");
        check(!rule.matches("minecraft:diamond_sword", "My Ruby Blade", 0.75), "models.json: damage outside the range does not match");
        check(!rule.matches("minecraft:iron_sword", "My Ruby Blade", 0.25), "models.json: another item does not match");
        check(!rule.matches("minecraft:diamond_sword", "Plain Sword", 0.25), "models.json: another name does not match");
        check(ModModels.glob("a*b?c", "aXXbYc"), "models.json: * and ? wildcards work");
        check(!ModModels.glob("a*b?c", "aXXbc"), "models.json: ? needs one character");

        ModModels.Result bad = ModModels.parse("demo", "{\"item_models\":[{\"item\":\"demo:sword\",\"model\":\"demo:item/x\",\"when\":{\"damage\":[0.8,0.2]}}]}");
        check(!bad.problems().isEmpty(), "models.json: a damage range with min > max is a problem");
    }

    private static void buttons() {
        ModContent.Result result = ModContent.parse("demo", "{\"buttons\":["
            + "{\"id\":\"heal\",\"label\":\"Heal\",\"x\":4,\"y\":4,\"command\":\"/heal\"},"
            + "{\"id\":\"wave\",\"label\":\"Wave\",\"message\":\"Hello\"}]}");
        check(result.problems().isEmpty(), "content.json: valid buttons are accepted");
        check(result.content().buttons().size() == 2, "content.json: both buttons are read");
        check("heal".equals(result.content().buttons().get(0).command()), "content.json: a button command is kept without the slash");
        check("Hello".equals(result.content().buttons().get(1).message()), "content.json: a button message is kept");
        ModContent.Result bad = ModContent.parse("demo", "{\"buttons\":[{\"id\":\"none\"}]}");
        check(!bad.problems().isEmpty(), "content.json: a button without an action is a problem");

        ModContent.Result guarded = ModContent.parse("demo", "{\"buttons\":[{\"id\":\"bad\",\"command\":\"op\"}]}");
        check(!guarded.problems().isEmpty() && guarded.content().buttons().isEmpty(),
            "content.json: a guarded command is refused at import: " + guarded.problems());
        ModContent.Result chained = ModContent.parse("demo", "{\"buttons\":[{\"id\":\"bad\",\"command\":\"execute as @a run stop\"}]}");
        check(!chained.problems().isEmpty() && chained.content().buttons().isEmpty(),
            "content.json: a guarded command after run is refused too");
        ModContent.Result safe = ModContent.parse("demo", "{\"buttons\":[{\"id\":\"ok\",\"command\":\"spawn\"}]}");
        check(safe.problems().isEmpty() && safe.content().buttons().size() == 1,
            "content.json: a normal player command is accepted");
    }

    private static void packageIntegration() {
        Map<String, byte[]> files = goodMod("demo");
        files.put("projectiles.json", bytes("{\"projectiles\":[{\"id\":\"dart\",\"item\":\"ruby_sword\",\"entity\":\"snowball\",\"damage\":3}]}"));
        files.put("models.json", bytes("{\"item_models\":[{\"item\":\"ruby_sword\",\"model\":\"item/ruby_sword_charged\"}]}"));
        files.put("content.json", bytes("{\"buttons\":[{\"id\":\"help\",\"label\":\"Help\",\"message\":\"Use the sword.\"}]}"));
        ModPackage pkg = read(files);
        check(pkg.ok(), "a zip with items, projectiles, models and buttons reads cleanly: " + pkg.problems);
        check(pkg.projectiles.size() == 1 && "snowball".equals(pkg.projectiles.get(0).entity()), "the package keeps its projectile");
        check(pkg.models.size() == 1 && "demo:item/ruby_sword_charged".equals(pkg.models.get(0).model()), "the package keeps its model rule");
        check(pkg.content != null && pkg.content.buttons().size() == 1, "the package keeps its button");
        check(pkg.kinds.containsAll(List.of("item", "model", "projectile", "button")), "the package reports all four kinds: " + pkg.kinds);
    }

    private static void launchEvent() {
        ModEvents.Result result = ModEvents.parse("demo", "{\"events\":["
            + "{\"on\":\"projectile_launch\",\"do\":[{\"velocity\":1.25}]}]}");
        check(result.problems().isEmpty() && result.bindings().size() == 1, "events.json: projectile_launch is accepted");
        ModEvents.Binding binding = result.bindings().get(0);
        check(binding.event() == ModEvents.Event.PROJECTILE_LAUNCH, "events.json: the launch event is read");
        check(binding.actions().get(0).kind() == ModEvents.Kind.VELOCITY, "events.json: the velocity action is read");
        check(binding.actions().get(0).volume() == 1.25F, "events.json: the velocity multiplier is kept");
    }
}

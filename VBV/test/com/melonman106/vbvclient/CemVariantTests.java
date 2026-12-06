package com.melonman106.vbvclient;

/**
 * Plain-JVM checks for OptiFine CEM/random-entity variant rules. The parser is game-free; the
 * entity-side subject is built by {@code VBVCem}, so these checks only need the properties text.
 */
public final class CemVariantTests {
    private static int checks;
    private static int failed;

    public static void main(String[] args) {
        rules();
        matching();
        unsupported();
        System.out.println(checks + " CEM variant checks, " + failed + " failed");
        if (failed != 0) System.exit(1);
    }

    private static void rules() {
        VBVCemVariants.Set set = VBVCemVariants.parse("test:creeper", """
            models.1=1-3 5
            textures.1=2
            weights.1=1 2 3 4
            name.1=*obby
            biomes.1=!minecraft:desert
            heights.1=(-3)-64
            health.1=4-10
            """);
        eq(1, set.rules.size(), "one rule");
        VBVCemVariants.Rule rule = set.rules.get(0);
        eq(4, rule.models.length, "model range plus one");
        eq(1, rule.models[0], "first model is 1-based");
        eq(5, rule.models[3], "single model after the range");
        eq(2, rule.textures[0], "texture index");
        eq(4, rule.weights.length, "weights");
        eq("*obby", rule.name, "name pattern");
        eq(true, rule.biomesInverted, "negation is stored on the biome list");
        eq(true, rule.biomes.contains("minecraft:desert"), "biome id without the negation");
        eq(1, rule.heights.size(), "height range");
        eq(1, rule.health.size(), "health range");
        eq(null, set.note, "no parse note");
    }

    private static void matching() {
        VBVCemVariants.Set set = VBVCemVariants.parse("test:creeper", """
            name.1=Bob
            models.1=2
            textures.1=3
            name.2=*
            models.2=1
            """);
        VBVCemVariants.Subject bob = new VBVCemVariants.Subject();
        bob.name = "Bob";
        bob.seed = 42L;
        eq(1, set.ruleIndex(bob), "first matching rule wins");
        eq(2, set.modelIndex(bob, 3), "model index from the rule");
        eq(3, set.textureIndex(bob, 3), "texture index from the rule");

        VBVCemVariants.Subject alex = new VBVCemVariants.Subject();
        alex.name = "Alex";
        alex.seed = 7L;
        eq(2, set.ruleIndex(alex), "fallback rule");
        eq(1, set.modelIndex(alex, 3), "fallback model");

        VBVCemVariants.Subject desert = new VBVCemVariants.Subject();
        desert.biome = "minecraft:desert";
        VBVCemVariants.Set biome = VBVCemVariants.parse("test:cow", """
            biomes.1=minecraft:plains
            models.1=2
            biomes.2=!minecraft:desert
            models.2=3
            """);
        eq(1, biome.modelIndex(desert, 4), "the excluded biome matches no rule");
        VBVCemVariants.Subject plains = new VBVCemVariants.Subject();
        plains.biome = "minecraft:plains";
        eq(2, biome.modelIndex(plains, 4), "the first exact biome rule wins");
        VBVCemVariants.Subject taiga = new VBVCemVariants.Subject();
        taiga.biome = "minecraft:taiga";
        eq(3, biome.modelIndex(taiga, 4), "the inverted rule matches elsewhere");

        VBVCemVariants.Subject baby = new VBVCemVariants.Subject();
        baby.hasBaby = true;
        baby.baby = true;
        VBVCemVariants.Set babies = VBVCemVariants.parse("test:villager", """
            baby.1=true
            models.1=2
            """);
        eq(2, babies.modelIndex(baby, 2), "baby condition");
    }

    private static void unsupported() {
        VBVCemVariants.Set set = VBVCemVariants.parse("test:bed", """
            nbt.1=color:red
            models.1=2
            name.2=*
            models.2=3
            """);
        VBVCemVariants.Subject subject = new VBVCemVariants.Subject();
        subject.name = "Bed";
        eq(2, set.ruleIndex(subject), "an unevaluable rule never matches");
        eq(3, set.modelIndex(subject, 3), "the next readable rule still applies");

        VBVCemVariants.Set empty = VBVCemVariants.parse("test:pig", "");
        eq(0, empty.ruleIndex(subject), "empty properties are the vanilla variant");
        eq(1, empty.modelIndex(subject, 3), "empty properties keep model one");
    }

    private static void eq(Object expected, Object actual, String message) {
        checks++;
        if (expected == null ? actual == null : expected.equals(actual)) return;
        failed++;
        System.out.println("FAIL: " + message + ": expected <" + expected + "> but was <" + actual + ">");
    }

    private CemVariantTests() {}
}

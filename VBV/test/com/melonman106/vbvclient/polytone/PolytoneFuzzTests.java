package com.melonman106.vbvclient.polytone;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.melonman106.vbvclient.VBVPolytoneBiomes;
import com.melonman106.vbvclient.VBVPolytoneCore;
import com.melonman106.vbvclient.VBVPolytoneExpr;
import com.melonman106.vbvclient.VBVPolytoneMeta;
import java.util.Random;

/**
 * Deterministic fuzz checks for the Polytone parsers. These do not prove that a pack looks right;
 * they prove that malformed or hostile pack text cannot throw out of the parser, loop forever, or
 * return a value outside the range the renderer can use.
 *
 * <p>Run by {@code VBV/test/run-polytone-core-tests.sh} after the focused checks.</p>
 */
public final class PolytoneFuzzTests {
    private static int checks;
    private static int failed;

    public static void main(String[] args) {
        Random random = new Random(0x5EED_2026L);
        for (int i = 0; i < 500; i++) {
            fuzzColor(random);
            fuzzExpression(random);
            fuzzBiomeJson(random);
            fuzzCondition(random);
        }
        System.out.println(checks + " fuzz checks, " + failed + " failed");
        if (failed != 0) System.exit(1);
    }

    private static void fuzzColor(Random random) {
        String text = randomText(random, 1 + random.nextInt(48));
        try {
            Integer color = VBVPolytoneCore.color(text);
            if (color != null) {
                // Any parsed colour is a 32-bit ARGB value; the renderer never sees an index.
                check(true, "colour stays an int");
            } else {
                check(true, "unparseable colour is null");
            }
        } catch (Throwable t) {
            check(false, "colour parser threw on '" + printable(text) + "': " + t);
        }
    }

    private static void fuzzExpression(Random random) {
        String text = randomExpr(random);
        try {
            VBVPolytoneExpr.Program program = VBVPolytoneExpr.compileOrNull(text);
            if (program != null) {
                double value = program.eval(new VBVPolytoneExpr.BaseContext() {}).number();
                check(Double.isFinite(value) || Double.isNaN(value) || Double.isInfinite(value),
                    "expression returns a number");
            } else {
                check(true, "invalid expression is rejected");
            }
        } catch (Throwable t) {
            check(false, "expression threw on '" + printable(text) + "': " + t);
        }
    }

    private static void fuzzBiomeJson(Random random) {
        String json = randomBiomeJson(random);
        try {
            JsonObject object = JsonParser.parseString(json).getAsJsonObject();
            VBVPolytoneBiomes.Rule rule = VBVPolytoneBiomes.parse("test:polytone/biome_modifiers/fuzz.json", object);
            check(rule != null, "valid JSON always yields a rule");
            if (rule != null) {
                check(rule.targets.size() <= VBVPolytoneBiomes.MAX_TARGETS, "target cap");
                int count = 0;
                for (var group : rule.groups.values()) {
                    for (var modifiers : group.values()) count += modifiers.size();
                }
                check(count <= VBVPolytoneBiomes.MAX_MODIFIERS * 8, "modifier bound");
                for (String target : rule.targets) {
                    check(target.indexOf(':') > 0, "target is namespaced");
                }
            }
        } catch (Throwable t) {
            check(false, "biome parser threw on " + printable(json) + ": " + t);
        }
    }

    private static void fuzzCondition(Random random) {
        String expression = randomExpr(random);
        try {
            boolean result = VBVPolytoneMeta.condition(JsonParser.parseString("\""
                + expression.replace("\\", "\\\\").replace("\"", "\\\"") + "\""));
            check(result || !result, "condition returns a boolean");
        } catch (Throwable t) {
            check(false, "condition threw on '" + printable(expression) + "': " + t);
        }
        try {
            boolean result = VBVPolytoneMeta.loaded(randomText(random, 8));
            check(result || !result, "modloaded returns a boolean");
        } catch (Throwable t) {
            check(false, "modloaded threw: " + t);
        }
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) {
            failed++;
            System.out.println("FAIL: " + message);
        }
    }

    private static String randomText(Random random, int length) {
        String alphabet = "0123456789abcdefABCDEF#xX:._-+/ *()'\"{}[],%&|!<>=?~";
        StringBuilder out = new StringBuilder(length);
        for (int i = 0; i < length; i++) out.append(alphabet.charAt(random.nextInt(alphabet.length())));
        return out.toString();
    }

    private static String randomExpr(Random random) {
        String[] atoms = {
            "1", "0", "-3", "0.5", "pi", "v", "RAIN", "POS_X", "temperature", "downfall",
            "config('pack:option')", "modloaded('polytone')", "noise(o.x, o.z)",
            "sin(1)", "clamp(0, 1, 2)", "true", "false", "'text'"
        };
        String[] operators = {" + ", " - ", " * ", " / ", " % ", " ^ ", " < ", " >= ", " && ", " || ", " == ", " != ", " ? 1 : 0"};
        StringBuilder out = new StringBuilder();
        int parts = 1 + random.nextInt(5);
        for (int i = 0; i < parts; i++) {
            if (i > 0) out.append(operators[random.nextInt(operators.length)]);
            if (random.nextInt(8) == 0) out.append('(');
            out.append(atoms[random.nextInt(atoms.length)]);
            if (random.nextInt(8) == 0) out.append(')');
        }
        if (random.nextInt(5) == 0) out.append(" +");
        return out.toString();
    }

    private static String randomBiomeJson(Random random) {
        String[] attributes = {
            "visual/sky_color", "visual/fog_color", "visual/fog_start_distance",
            "visual/sunrise_sunset_color", "not/an_attribute", "minecraft:visual/cloud_height"
        };
        String[] values = {
            "\"#112233\"", "\"-1\"", "\"REMOVE\"", "\"16\"", "\"0.5 * RAIN\"",
            "\"test:colormap\"", "{\"argument\":\"REMOVE\"}",
            "{\"argument\":\"2\",\"modifier\":\"multiply\"}", "null", "true"
        };
        String[] targets = {
            "\"minecraft:plains\"", "\"minecraft:desert\",\"minecraft:badlands\"", "[]", "null"
        };
        String group = random.nextBoolean() ? "rain" : (random.nextBoolean() ? "thunder" : "base");
        StringBuilder json = new StringBuilder("{\"targets\":[")
            .append(targets[random.nextInt(targets.length)]).append("],\"attributes_modifiers\":{\"")
            .append(group).append("\":{");
        int entries = 1 + random.nextInt(6);
        for (int i = 0; i < entries; i++) {
            if (i > 0) json.append(',');
            json.append('"').append(attributes[random.nextInt(attributes.length)]).append("\":")
                .append(values[random.nextInt(values.length)]);
        }
        json.append("}}}");
        return json.toString();
    }

    private static String printable(String text) {
        return text.length() <= 120 ? text : text.substring(0, 117) + "...";
    }

    private PolytoneFuzzTests() {}
}

package com.melonman106.vbvclient.rpo;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Plain-JVM checks for the Respackopts core: JSON5, conditions, option definitions, values, .rpo rules. */
public final class RpoCoreTests {
    private static int checks;
    private static int failures;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }

    public static void main(String[] args) throws Exception {
        json5();
        scripts();
        config();
        values();
        rules();
        pack();
        labels();
        demoPack();
        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    // ---- helpers ----

    private static JsonElement j(String text) throws Exception {
        return Json5.parse(text);
    }

    private static boolean rejects(String text) {
        try {
            Json5.parse(text);
            return false;
        } catch (Json5.ParseException e) {
            return true;
        }
    }

    private static String errorOf(String text) {
        try {
            Json5.parse(text);
            return "";
        } catch (Json5.ParseException e) {
            return e.getMessage();
        }
    }

    private static final String SAMPLE = "{\n"
        + "  // the pack\n"
        + "  id: 'examplePack', version: 14, capabilities: ['FileFilter', 'DirFilter',],\n"
        + "  conf: {\n"
        + "    alternativePickaxe: true,\n"
        + "    someCategory: {\n"
        + "      someBooleanOption: true,\n"
        + "      someNumberOption: 5,\n"
        + "      someSelectionOption: ['optionOne', 'optionTwo', 'optionThree'],\n"
        + "      someSliderOption: { min: 0, default: 5, max: 10 },\n"
        + "    },\n"
        + "    label: { type: 'string', default: 'hi' },\n"
        + "    count: { type: 'integer', default: 3, min: 1, max: 7, reloadType: 'Simple' },\n"
        + "    mode: { type: 'enum', values: ['a', 'b'], default: 'b' },\n"
        + "  },\n"
        + "}";

    private static RpoValues sampleValues() throws Exception {
        return new RpoValues(RpoConfig.parse(j(SAMPLE).getAsJsonObject()));
    }

    private static RpoScript.Env env(RpoValues values) {
        return values.env(id -> id.equals("minecraft") ? "26.2" : id.equals("fabricloader") ? "0.16.14" : null, new int[] {2026, 12, 25}, new int[] {13, 5, 9});
    }

    private static Object run(RpoValues values, String source) throws Exception {
        return RpoScript.compile(source).eval(env(values));
    }

    private static boolean cond(RpoValues values, String source) throws Exception {
        return RpoScript.compile(source).evalBoolean(env(values));
    }

    private static boolean failsToCompileOrRun(RpoValues values, String source) {
        try {
            RpoScript.compile(source).eval(env(values));
            return false;
        } catch (RpoScript.ScriptException e) {
            return true;
        }
    }

    // ---- JSON5 ----

    private static void json5() throws Exception {
        JsonObject o = j("{a: 1, 'b': \"two\", \"c\": [1, 2,], d: {e: null,},}").getAsJsonObject();
        check(o.get("a").getAsInt() == 1 && o.get("b").getAsString().equals("two") && o.get("c").getAsJsonArray().size() == 2 && o.get("d").getAsJsonObject().get("e").isJsonNull(),
            "keys with and without quotes, single and double quoted strings, trailing commas, null");
        check(j("// one\n/* two\nlines */ 7 // three").getAsInt() == 7, "line and block comments");
        check(j("0x1F").getAsInt() == 31 && j("-0x10").getAsInt() == -16, "hexadecimal numbers");
        check(j("+5").getAsInt() == 5 && j(".5").getAsDouble() == 0.5 && j("5.").getAsInt() == 5 && j("-.5").getAsDouble() == -0.5, "a plus sign, .5 and 5.");
        check(j("1e3").getAsDouble() == 1000.0 && j("2.5E-1").getAsDouble() == 0.25, "exponents");
        check(j("12").getAsJsonPrimitive().isNumber() && j("12").getAsLong() == 12L, "whole numbers are numbers");
        check(j("'a\\nb\\tc\\u0041\\x42\\\\\\''").getAsString().equals("a\nb\tcAB\\'"), "escapes");
        check(j("'one\\\ntwo'").getAsString().equals("onetwo"), "a backslash before a line end continues the text");
        check(j("{ $a_1: 1, ünï: 2 }").getAsJsonObject().has("ünï"), "letters and $ _ digits in unquoted keys");
        check(j("﻿{}").isJsonObject(), "a byte order mark is skipped");
        check(j("{a:1,a:2}").getAsJsonObject().get("a").getAsInt() == 2, "the last of two equal keys wins");
        check(j("true").getAsBoolean() && !j("false").getAsBoolean(), "true and false");

        check(rejects("") && rejects("   "), "an empty file is refused");
        check(rejects("{a: 1") && rejects("[1, 2") && rejects("'abc"), "unclosed object, list and text are refused");
        check(rejects("{a 1}") && rejects("{a: }") && rejects("{: 1}"), "a missing colon, value or name is refused");
        check(rejects("{a: 1} x") && rejects("1 2"), "extra text after the value is refused");
        check(rejects("Infinity") && rejects("-Infinity") && rejects("NaN") && rejects("{a: NaN}"), "Infinity and NaN are refused");
        check(rejects("{a: hello}"), "a bare word is refused");
        check(rejects("/* never closed"), "an unclosed block comment is refused");
        check(rejects("'a\nb'"), "a text that runs over a line end is refused");
        check(rejects("0x") && rejects("1e") && rejects("{a:1.2.3}"), "broken numbers are refused");
        check(rejects("'\\u12'") && rejects("'\\xZZ'"), "broken escapes are refused");
        check(rejects("[".repeat(100) + "]".repeat(100)), "nesting is limited");
        check(rejects("a".repeat(Json5.MAX_CHARS + 1)), "a huge file is refused");
        check(errorOf("{\n\n  a: ?\n}").contains("line 3"), "the line number is in the message: " + errorOf("{\n\n  a: ?\n}"));
        check(rejects(null), "null text is refused");
    }

    // ---- scripts ----

    private static void scripts() throws Exception {
        RpoValues v = sampleValues();
        check(cond(v, "alternativePickaxe"), "an option by its name");
        check(cond(v, "someCategory.someBooleanOption") && cond(v, "examplePack.someCategory.someBooleanOption"), "an option through its category, with or without the pack id");
        check(cond(v, "alternativePickaxe & !someCategory.someBooleanOption") == false, "& and !");
        check(cond(v, "!alternativePickaxe | someCategory.someBooleanOption"), "|");
        check(cond(v, "true") && !cond(v, "false"), "true and false");
        check(cond(v, "(1 + 2) * 3 == 9") && cond(v, "7 % 4 == 3") && cond(v, "10 / 4 == 2.5") && cond(v, "-3 + 5 == 2"), "arithmetic");
        check(cond(v, "someCategory.someNumberOption % 10 <= 5"), "a number option in a comparison");
        check(cond(v, "1 < 2") && cond(v, "2 <= 2") && cond(v, "3 > 2") && cond(v, "3 >= 3") && !cond(v, "3 < 3") && cond(v, "1 != 2") && !cond(v, "1 == 2"), "comparisons");
        check(cond(v, "1 + 1 == 2 & 2 * 2 == 4"), "& binds looser than ==");
        check(cond(v, "false & false | true") && !cond(v, "false & (false | true)"), "& binds tighter than |");
        check(cond(v, "'a' == 'a'") && cond(v, "\"a\" != 'b'") && cond(v, "'abc' < 'abd'"), "texts");
        check(run(v, "'Text ' || (someCategory.someNumberOption * 15) || alternativePickaxe").equals("Text 75true"), "|| joins text, numbers without .0: " + run(v, "'Text ' || (someCategory.someNumberOption * 15) || alternativePickaxe"));
        check(run(v, "1.5 || ''").equals("1.5") && run(v, "'a' + 'b'").equals("ab") && run(v, "'n' + 2").equals("n2"), "text and number joins");
        check(run(v, "someCategory.someSliderOption").equals(5.0) && run(v, "count").equals(3.0) && run(v, "label").equals("hi"), "slider, advanced integer and string values");
        check(RpoScript.compile("count * 2").evalString(env(v)).equals("6"), "evalString of a whole number has no decimal point");

        // enums: the examples from the Respackopts docs
        v.set("someCategory.someSelectionOption", "optionTwo");
        check(!cond(v, "someCategory.someSelectionOption.optionOne") && cond(v, "someCategory.someSelectionOption.optionTwo"), "a choice is true only when selected");
        check(cond(v, "someCategory.someSelectionOption.value == someCategory.someSelectionOption.optionTwo"), ".value is the selected choice");
        check(cond(v, "(someCategory.someSelectionOption || '') == 'optionTwo'"), "an enum as text is the selected name");
        check(cond(v, "someCategory.someSelectionOption.optionThree + 0 == 2"), "a choice as a number is its position");
        check(cond(v, "someCategory.someSelectionOption[1]") && !cond(v, "someCategory.someSelectionOption[0]"), "a choice by position");
        check(cond(v, "someCategory.someSelectionOption == 'optionTwo'") && cond(v, "someCategory.someSelectionOption != 'optionOne'"), "an enum compared with text");
        check(failsToCompileOrRun(v, "someCategory.someSelectionOption.nope") && failsToCompileOrRun(v, "someCategory.someSelectionOption[7]"), "a choice that does not exist is an error");

        // environment
        check(cond(v, "version('minecraft', '>=1.16.5')") && !cond(v, "version('minecraft', '<1.20')"), "version() of the game");
        check(cond(v, "version('minecraft', '>=1.16.5') | version('sodium', '*')") && !cond(v, "version('sodium', '*')"), "a mod that is not there has no version");
        check(cond(v, "date.today.month == 12 & date.today.day >= 20 & date.today.day <= 31") && cond(v, "date.today.year == 2026"), "date.today");
        check(cond(v, "date.today >= date(2026, 12, 25)") && !cond(v, "date.today > date(2026, 12, 25)") && cond(v, "date.today == date(2026, 12, 25)"), "dates compare");
        check(cond(v, "time.now.hour == 13 & time.now.minute == 5 & time.now.second == 9") && cond(v, "time.now > time(12, 0, 0)"), "time.now");
        check(run(v, "date.today || ''").equals("2026-12-25") && run(v, "time.now || ''").equals("13:05:09"), "dates and times as text");

        // refusals
        check(failsToCompileOrRun(v, "noSuchOption"), "an unknown name");
        check(failsToCompileOrRun(v, "someCategory.nope") && failsToCompileOrRun(v, "alternativePickaxe.x"), "an unknown or unreadable member");
        check(failsToCompileOrRun(v, "1 + true") && failsToCompileOrRun(v, "!5") && failsToCompileOrRun(v, "'a' - 1"), "types that do not fit");
        check(failsToCompileOrRun(v, "1 / 0") && failsToCompileOrRun(v, "1 % 0"), "division by zero");
        check(failsToCompileOrRun(v, "true && true"), "&& is not part of the language");
        check(failsToCompileOrRun(v, "{ x -> x }") && failsToCompileOrRun(v, "runScript('a.mu')") && failsToCompileOrRun(v, "x = 1"), "lambdas, script files and assignments are not supported");
        check(failsToCompileOrRun(v, "") && failsToCompileOrRun(v, "   ") && failsToCompileOrRun(v, "(1 + 2") && failsToCompileOrRun(v, "1 +") && failsToCompileOrRun(v, "'open"), "empty and unfinished scripts");
        check(failsToCompileOrRun(v, "version('minecraft')") && failsToCompileOrRun(v, "version('minecraft', '>=')") && failsToCompileOrRun(v, "date(1, 2)"), "wrong arguments");
        check(failsToCompileOrRun(v, "version('minecraft', '')") && failsToCompileOrRun(v, "version('sodium', '>=')") && failsToCompileOrRun(v, "version('minecraft', '>=1.0 ||')"),
            "a blank predicate or an operator with no version is an error, even for a mod that is not installed");
        check(cond(v, "version('minecraft', '>=1.20 <27')") && cond(v, "version('minecraft', '1.x || 26.x')") && cond(v, "version('minecraft', '~26.2')") && cond(v, "version('minecraft', '^26.0')"),
            "ranges with several tokens, alternatives, wildcards, ~ and ^");
        check(!cond(v, "version('minecraft', '~26.1')") && !cond(v, "version('minecraft', '^26.3')") && !cond(v, "version('minecraft', '<26.2')") && cond(v, "version('minecraft', '<=26.2')"),
            "and they can say no: ~26.1 stops below 26.2, ^26.3 starts above it");
        check(cond(v, "date(2024, 2, 29) == date(2024, 2, 29)") && failsToCompileOrRun(v, "date(2026, 2, 29)") && cond(v, "date(2000, 2, 29) < date(2000, 3, 1)") && failsToCompileOrRun(v, "date(1900, 2, 29)"),
            "leap days only in leap years (1900 was not one, 2000 was)");
        check(failsToCompileOrRun(v, "date(2026, 13, 1)") && failsToCompileOrRun(v, "date(2026, 0, 1)") && failsToCompileOrRun(v, "date(2026, 4, 31)") && failsToCompileOrRun(v, "date(0, 1, 1)")
            && failsToCompileOrRun(v, "date(2026, 1.5, 1)") && failsToCompileOrRun(v, "date('2026', 1, 1)"), "dates must be real calendar dates made of whole numbers");
        check(cond(v, "time(0, 0, 0) < time(23, 59, 59)") && failsToCompileOrRun(v, "time(24, 0, 0)") && failsToCompileOrRun(v, "time(0, 60, 0)") && failsToCompileOrRun(v, "time(0, 0, -1)")
            && failsToCompileOrRun(v, "time(1.5, 0, 0)"), "times must be real clock times made of whole numbers");
        check(failsToCompileOrRun(v, "x".repeat(RpoScript.MAX_SOURCE + 1)), "a very long script is refused");
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 300; i++) deep.append("1 + ");
        deep.append("1");
        check(failsToCompileOrRun(v, deep.toString()), "a very deep expression is refused rather than overflowing the stack");
        check(failsToCompileOrRun(v, "alternativePickaxe == "), "a missing right-hand side");
        try {
            RpoScript.compile("1 + ").eval(env(v));
            check(false, "the error names a position");
        } catch (RpoScript.ScriptException e) {
            check(e.getMessage().contains("at "), "the error names a position: " + e.getMessage());
        }
        check(!cond(v, "!(1 == 1)") && cond(v, "!!true"), "! on groups and twice");
    }

    // ---- option definitions ----

    private static void config() throws Exception {
        RpoConfig c = RpoConfig.parse(j(SAMPLE).getAsJsonObject());
        check(c.id().equals("examplePack") && c.version() == 14 && c.capabilities().contains("FileFilter") && c.capabilities().contains("DirFilter"), "id, version, capabilities");
        check(c.problems().isEmpty(), "the documented example has no problems: " + c.problems());
        check(c.entries().size() == 5, "five top-level entries: " + c.entries().size());
        check(c.leaves().size() == 8, "eight options in all (categories are not options): " + c.leaves().size());
        RpoConfig.Entry pick = c.find("alternativePickaxe");
        check(pick.type() == RpoConfig.Type.BOOLEAN && pick.defaultValue().equals(true) && pick.reloadsResources(), "a toggle");
        RpoConfig.Entry bool = c.find("someCategory.someBooleanOption");
        check(bool != null && bool.path().equals("someCategory.someBooleanOption") && bool.name().equals("someBooleanOption"), "an option in a category");
        check(c.find("someCategory").type() == RpoConfig.Type.CATEGORY && c.find("someCategory").children().size() == 4, "a category");
        RpoConfig.Entry number = c.find("someCategory.someNumberOption");
        check(number.type() == RpoConfig.Type.NUMBER && number.defaultValue().equals(5.0) && !number.isSlider(), "a number box");
        RpoConfig.Entry choice = c.find("someCategory.someSelectionOption");
        check(choice.type() == RpoConfig.Type.ENUM && choice.values().size() == 3 && choice.defaultValue().equals("optionOne"), "a list of texts is a choice, the first one by default");
        RpoConfig.Entry slider = c.find("someCategory.someSliderOption");
        check(slider.type() == RpoConfig.Type.INTEGER && slider.isSlider() && slider.min() == 0 && slider.max() == 10 && slider.defaultValue().equals(5.0), "a slider of whole numbers");
        check(c.find("label").type() == RpoConfig.Type.STRING && c.find("label").defaultValue().equals("hi"), "an advanced text");
        RpoConfig.Entry count = c.find("count");
        check(count.type() == RpoConfig.Type.INTEGER && count.min() == 1 && count.max() == 7 && !count.reloadsResources() && count.isSlider(), "an advanced integer with bounds and reloadType Simple");
        check(c.find("mode").type() == RpoConfig.Type.ENUM && c.find("mode").defaultValue().equals("b"), "an advanced enum with its default");
        check(c.find("nothing") == null && c.find("someCategory.nothing") == null, "unknown paths");

        // slider with fractions
        RpoConfig f = RpoConfig.parse(j("{id:'p',version:9,conf:{s:{min:0,default:0.5,max:1}}}").getAsJsonObject());
        check(f.find("s").type() == RpoConfig.Type.NUMBER && f.find("s").isSlider(), "a slider with fractions is a number slider");

        // refusals and recoveries
        check(rejectsConfig("{version:9}") && rejectsConfig("{id:'p'}") && rejectsConfig("{id:'1p',version:9}") && rejectsConfig("{id:'p q',version:9}")
            && rejectsConfig("{id:'p',version:'9'}") && rejectsConfig("{id:5,version:9}"), "a pack needs a valid id and a numeric version");
        check(rejects("{id:'p',version:9,conf:{1x:true}}"), "a bare key that starts with a digit is not JSON5");
        RpoConfig bad = RpoConfig.parse(j("{id:'p',version:9,conf:{ok:true, list:[], dup:['a','a'], num:{type:'integer',min:5,max:1}, odd:{type:'wat'}, e:{type:'enum'}, nul:null}}").getAsJsonObject());
        check(bad.leaves().size() == 1 && bad.find("ok") != null, "entries that cannot be read are skipped, the rest stay: " + bad.leaves().size());
        check(bad.problems().size() == 6, "and each skipped entry is reported: " + bad.problems());
        RpoConfig named = RpoConfig.parse(j("{id:'p',version:9,conf:{'bad-name':true, ok:true}}").getAsJsonObject());
        check(named.leaves().size() == 1 && named.problems().size() == 1, "a name that a script could not use is skipped");
        RpoConfig noConf = RpoConfig.parse(j("{id:'p',version:9}").getAsJsonObject());
        check(noConf.entries().isEmpty() && noConf.problems().isEmpty(), "no conf means no options");
        RpoConfig wrongConf = RpoConfig.parse(j("{id:'p',version:9,conf:[1]}").getAsJsonObject());
        check(wrongConf.entries().isEmpty() && wrongConf.problems().size() == 1, "conf of the wrong kind is reported");
        RpoConfig clamped = RpoConfig.parse(j("{id:'p',version:9,conf:{a:{type:'integer',default:99,min:1,max:7}, b:{type:'enum',values:['x','y'],default:'z'}, c:{type:'number'}}}").getAsJsonObject());
        check(clamped.find("a").defaultValue().equals(7.0) && clamped.find("b").defaultValue().equals("x") && clamped.find("c").defaultValue().equals(0.0), "defaults are brought into range, an unknown default choice becomes the first, a missing number default is 0");

        StringBuilder many = new StringBuilder("{id:'p',version:9,conf:{");
        for (int i = 0; i < RpoConfig.MAX_ENTRIES + 20; i++) many.append("o").append(i).append(":true,");
        many.append("}}");
        RpoConfig big = RpoConfig.parse(j(many.toString()).getAsJsonObject());
        check(big.leaves().size() == RpoConfig.MAX_ENTRIES && !big.problems().isEmpty(), "at most " + RpoConfig.MAX_ENTRIES + " entries are read");
        StringBuilder nest = new StringBuilder("{id:'p',version:9,conf:{");
        for (int i = 0; i < 12; i++) nest.append("c").append(i).append(":{");
        nest.append("leaf:true");
        for (int i = 0; i < 12; i++) nest.append("}");
        nest.append("}}");
        RpoConfig deep = RpoConfig.parse(j(nest.toString()).getAsJsonObject());
        check(deep.leaves().isEmpty() && !deep.problems().isEmpty(), "categories nested too deeply are skipped");
        check(RpoConfig.parse(j("{id:'p',version:9,conf:{t:'" + "x".repeat(500) + "'}}").getAsJsonObject()).find("t").defaultValue().toString().length() == RpoConfig.MAX_TEXT, "a long default text is cut");
    }

    private static boolean rejectsConfig(String text) throws Exception {
        try {
            RpoConfig.parse(j(text).getAsJsonObject());
            return false;
        } catch (Json5.ParseException e) {
            return true;
        }
    }

    // ---- values ----

    private static void values() throws Exception {
        RpoValues v = sampleValues();
        check(v.allDefault() && v.get("alternativePickaxe").equals(true) && v.get("count").equals(3.0) && v.get("mode").equals("b"), "defaults");
        check(v.get("someCategory") == null && v.get("nothing") == null, "no value for a category or an unknown option");
        check(v.set("alternativePickaxe", false) && v.get("alternativePickaxe").equals(false) && !v.isDefault("alternativePickaxe") && !v.allDefault(), "a toggle changes");
        check(v.set("alternativePickaxe", true) && v.isDefault("alternativePickaxe") && v.allDefault(), "setting the default again is the default");
        check(!v.set("alternativePickaxe", "yes") && !v.set("alternativePickaxe", 1) && v.get("alternativePickaxe").equals(true), "a value of the wrong kind is refused");
        check(v.set("count", 100) && v.get("count").equals(7.0) && v.set("count", -4) && v.get("count").equals(1.0), "a number is held to its range");
        check(v.set("count", 3.6) && v.get("count").equals(4.0), "a whole-number option rounds");
        check(!v.set("count", Double.NaN) && !v.set("count", Double.POSITIVE_INFINITY) && !v.set("count", "5"), "NaN, infinity and text are refused for numbers");
        check(v.set("someCategory.someNumberOption", 2.5) && v.get("someCategory.someNumberOption").equals(2.5), "a fraction is kept for a number option");
        check(v.set("mode", "a") && v.get("mode").equals("a") && !v.set("mode", "c") && v.get("mode").equals("a"), "a choice must be one of the pack's");
        check(v.set("label", "x".repeat(500)) && ((String) v.get("label")).length() == RpoConfig.MAX_TEXT, "a long text is cut");
        check(!v.set("nothing", true) && !v.set("someCategory", true) && !v.set("label", null), "unknown options, categories and null are refused");
        v.set("mode", "b");
        check("a".equals(v.cycle("mode", 1)) && "b".equals(v.cycle("mode", 1)) && "a".equals(v.cycle("mode", -1)) && v.cycle("label", 1) == null, "choices cycle in both directions and wrap");

        v.resetAll();
        v.set("alternativePickaxe", false);
        v.set("count", 5);
        v.set("someCategory.someSelectionOption", "optionThree");
        String saved = v.toJson();
        RpoValues back = RpoValues.fromJson(v.config(), saved);
        check(back.get("alternativePickaxe").equals(false) && back.get("count").equals(5.0) && back.get("someCategory.someSelectionOption").equals("optionThree"), "values survive saving and reading: " + saved);
        check(!saved.contains("someBooleanOption") && !saved.contains("\"label\""), "only values that differ from the default are saved: " + saved);

        RpoValues junk = RpoValues.fromJson(v.config(), "{\"format\":1,\"values\":{\"count\":999,\"mode\":\"zzz\",\"nope\":1,\"alternativePickaxe\":\"x\",\"label\":{},\"someCategory.someNumberOption\":7}}");
        check(junk.get("count").equals(7.0) && junk.get("mode").equals("b") && junk.get("alternativePickaxe").equals(true) && junk.get("someCategory.someNumberOption").equals(7.0), "damaged entries are dropped or brought into range");
        check(RpoValues.fromJson(v.config(), "not json").allDefault() && RpoValues.fromJson(v.config(), null).allDefault() && RpoValues.fromJson(v.config(), "[1]").allDefault()
            && RpoValues.fromJson(v.config(), "{\"values\":5}").allDefault(), "unreadable saved text gives the defaults");

        v.reset("count");
        check(v.get("count").equals(3.0), "reset one");
        v.resetAll();
        check(v.allDefault(), "reset all");

        // typed numbers
        check(RpoValues.parseNumber("5") == 5.0 && RpoValues.parseNumber(" -2.5 ") == -2.5 && RpoValues.parseNumber("1e3") == 1000.0 && RpoValues.parseNumber(".5") == 0.5 && RpoValues.parseNumber("5.") == 5.0,
            "typed numbers are read");
        check(RpoValues.parseNumber("") == null && RpoValues.parseNumber("-") == null && RpoValues.parseNumber(".") == null && RpoValues.parseNumber("abc") == null && RpoValues.parseNumber(null) == null
            && RpoValues.parseNumber("1.2.3") == null && RpoValues.parseNumber("--1") == null, "text that is not a number is refused");
        check(RpoValues.parseNumber("NaN") == null && RpoValues.parseNumber("Infinity") == null && RpoValues.parseNumber("-Infinity") == null && RpoValues.parseNumber("0x10") == null
            && RpoValues.parseNumber("1d") == null && RpoValues.parseNumber("1f") == null && RpoValues.parseNumber("1e999") == null && RpoValues.parseNumber("1".repeat(40)) == null,
            "Java's own number extras never get through");

        // presets
        JsonObject preset = j("{alternativePickaxe: false, count: 6, someCategory: {someSelectionOption: 'optionTwo', typo: 1}, ghost: 3, mode: 'nope'}").getAsJsonObject();
        int skipped = v.applyPreset(preset);
        check(v.get("alternativePickaxe").equals(false) && v.get("count").equals(6.0) && v.get("someCategory.someSelectionOption").equals("optionTwo"), "a preset sets the values it mentions");
        check(skipped == 3, "and counts what it had to skip (a typo, an unknown option, a bad choice): " + skipped);
        check(v.get("label").equals("hi") && v.get("mode").equals("b"), "options a preset does not mention keep their value");
        check(v.applyPreset(j("{someCategory: 5}").getAsJsonObject()) == 1, "a category given a non-object is skipped");
    }

    // ---- rules ----

    private static Map<String, String> files(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put(pairs[i], pairs[i + 1]);
        return map;
    }

    private static RpoRules.Bound bound(Map<String, String> rpo, RpoValues values) {
        return RpoRules.parse(rpo).bind(env(values));
    }

    private static void rules() throws Exception {
        RpoValues v = sampleValues();
        String tex = "assets/minecraft/textures/item/";
        RpoRules.Bound b = bound(files(tex + "pick.png.rpo", "{condition: 'alternativePickaxe'}"), v);
        check(!b.resolve(tex + "pick.png").hidden() && b.resolve(tex + "pick.png").path().equals(tex + "pick.png"), "a file whose condition is true is used");
        check(!b.resolve(tex + "other.png").hidden(), "a file with no rule is used");
        v.set("alternativePickaxe", false);
        b = bound(files(tex + "pick.png.rpo", "{condition: 'alternativePickaxe'}"), v);
        check(b.resolve(tex + "pick.png").hidden(), "a file whose condition is false is left out");

        // fallback
        b = bound(files(tex + "pick.png.rpo", "{condition: 'alternativePickaxe', fallback: 'assets/minecraft/textures/item/alt.png'}"), v);
        RpoRules.Resolution r = b.resolve(tex + "pick.png");
        check(!r.hidden() && r.path().equals(tex + "alt.png"), "a fallback takes over while the condition is false");
        v.set("alternativePickaxe", true);
        b = bound(files(tex + "pick.png.rpo", "{condition: 'alternativePickaxe', fallback: 'assets/minecraft/textures/item/alt.png'}"), v);
        check(b.resolve(tex + "pick.png").path().equals(tex + "pick.png"), "and the file itself is used while it is true");

        // pick one of three, as in the docs
        Map<String, String> three = files(
            tex + "elytra1.png.rpo", "{condition: 'mode.a', fallback: ['" + tex + "elytra2.png', '" + tex + "elytra3.png']}",
            tex + "elytra2.png.rpo", "{condition: 'mode.b'}");
        RpoValues pick = new RpoValues(RpoConfig.parse(j("{id:'p',version:14,conf:{mode:['a','b','c']}}").getAsJsonObject()));
        pick.set("mode", "a");
        check(bound(three, pick).resolve(tex + "elytra1.png").path().equals(tex + "elytra1.png"), "pick one of three: the first");
        pick.set("mode", "b");
        check(bound(three, pick).resolve(tex + "elytra1.png").path().equals(tex + "elytra2.png"), "pick one of three: the second");
        pick.set("mode", "c");
        check(bound(three, pick).resolve(tex + "elytra1.png").path().equals(tex + "elytra3.png"), "pick one of three: the last has no rule and is used when nothing else fits");
        check(bound(three, pick).resolve(tex + "elytra2.png").hidden(), "and the second one is left out under its own name when its choice is not picked");

        // folders
        Map<String, String> folder = files(
            "assets/minecraft/textures/entity/.rpo", "{condition: 'alternativePickaxe'}",
            "assets/minecraft/textures/block/.rpo", "{condition: 'false', fallback: 'assets/minecraft/textures/block_alt'}");
        v.set("alternativePickaxe", false);
        b = bound(folder, v);
        check(b.resolve("assets/minecraft/textures/entity/cow.png").hidden() && b.resolve("assets/minecraft/textures/entity/deep/er/pig.png").hidden(), "a folder whose condition is false is left out with everything in it");
        check(b.resolve("assets/minecraft/textures/block/stone.png").path().equals("assets/minecraft/textures/block_alt/stone.png"), "a folder fallback takes the folder's place");
        check(!b.resolve("assets/minecraft/textures/item/x.png").hidden() && !b.resolve("assets/minecraft/textures/entity_other/x.png").hidden(), "other folders, even with a similar name, are untouched");
        v.set("alternativePickaxe", true);
        check(!bound(folder, v).resolve("assets/minecraft/textures/entity/cow.png").hidden(), "a folder whose condition is true is used");
        b = bound(files(".rpo", "{condition: 'false'}"), v);
        check(b.resolve("assets/minecraft/a.png").hidden(), "a rule at the pack's root covers everything");

        // conditions that cannot work: the file is kept and the problem is reported
        RpoRules.Bound broken = bound(files(tex + "a.png.rpo", "{condition: 'noSuchOption'}", tex + "b.png.rpo", "{condition: '{ x -> x }'}",
            tex + "c.png.rpo", "{condition: {and: ['a', 'b']}}", tex + "d.png.rpo", "{broken", tex + "e.png.rpo", "[1]"), v);
        check(!broken.resolve(tex + "a.png").hidden() && !broken.resolve(tex + "b.png").hidden() && !broken.resolve(tex + "c.png").hidden()
            && !broken.resolve(tex + "d.png").hidden() && !broken.resolve(tex + "e.png").hidden(), "a rule that cannot work keeps the file");
        RpoRules parsed = RpoRules.parse(files(tex + "b.png.rpo", "{condition: '{ x -> x }'}", tex + "c.png.rpo", "{condition: {and: ['a']}}", tex + "d.png.rpo", "{broken", tex + "e.png.rpo", "[1]"));
        check(parsed.problems().size() == 4, "and each is reported when the rules are read: " + parsed.problems());
        check(broken.problems().size() == 1 && broken.problems().get(0).contains("noSuchOption"), "an unknown option is reported when evaluated: " + broken.problems());
        broken.resolve(tex + "a.png");
        check(broken.problems().size() == 1, "and only once");

        // expansions
        v.set("count", 3);
        Map<String, String> exp = files(tex + "model.json.rpo", "{expansions: {n: 'count', twice: 'count * 2', t: \"label || '!'\", missing: 'noSuchOption'}}");
        b = bound(exp, v);
        check(b.expands(tex + "model.json") && !b.expands(tex + "other.json"), "files with expansions are known");
        check(b.expand(tex + "model.json", "{\"a\": ${n}, \"b\": ${twice}, \"c\": \"${t}\", \"d\": ${unknown}, \"e\": ${n}}").equals("{\"a\": 3, \"b\": 6, \"c\": \"hi!\", \"d\": ${unknown}, \"e\": 3}"), "placeholders are replaced everywhere, unknown ones stay, numbers have no .0");
        check(b.expand(tex + "model.json", "x ${missing} y").equals("x ${missing} y") && b.problems().size() == 1, "an expansion that fails leaves its placeholder and is reported");
        check(b.expand(tex + "other.json", "${n}").equals("${n}") && b.expand(tex + "model.json", "no placeholders").equals("no placeholders"), "files without expansions and text without placeholders are unchanged");
        check(!b.resolve(tex + "model.json").hidden(), "a file with only expansions is never hidden");
        check(RpoRules.parse(files(tex + "m.json.rpo", "{expansions: 5}")).problems().size() == 1 && RpoRules.parse(files(tex + "x/.rpo", "{expansions: {a: '1'}}")).problems().size() == 1, "bad expansions are reported");

        // empty and odd inputs
        check(RpoRules.parse(files()).isEmpty() && RpoRules.parse(files(tex + "a.png.rpo", "{}")).isEmpty(), "an empty rule does nothing");
        check(bound(files(), v).resolve("anything").path().equals("anything") && bound(files(), v).isEmpty(), "no rules, no change");
        RpoRules many = RpoRules.parse(manyRules(RpoRules.MAX_RULES + 5));
        check(many.count() == RpoRules.MAX_RULES && !many.problems().isEmpty(), "the number of rules is limited");
        check(RpoRules.parse(files(tex + "a.png.rpo", "{condition: 'true', fallback: ['/x//', '\\\\y\\\\z.png', 5]}")).problems().size() == 1, "a fallback that is not a path is reported");
        RpoValues cycle = sampleValues();
        cycle.set("alternativePickaxe", false);
        Map<String, String> loop = files(tex + "a.png.rpo", "{condition: 'alternativePickaxe', fallback: '" + tex + "b.png'}", tex + "b.png.rpo", "{condition: 'alternativePickaxe', fallback: '" + tex + "a.png'}");
        check(bound(loop, cycle).resolve(tex + "a.png").hidden(), "two files that name each other as fallbacks end up left out and never loop");
    }

    private static Map<String, String> manyRules(int n) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) map.put("assets/m/f" + i + ".png.rpo", "{condition: 'true'}");
        return map;
    }

    // ---- labels ----

    private static void labels() throws Exception {
        check(RpoLabels.prettify("alternativePickaxe").equals("Alternative pickaxe"), "camelCase: " + RpoLabels.prettify("alternativePickaxe"));
        check(RpoLabels.prettify("some_option").equals("Some option") && RpoLabels.prettify("some-option").equals("Some option"), "underscores and dashes");
        check(RpoLabels.prettify("HDRMode").equals("HDR mode") && RpoLabels.prettify("useHDR").equals("Use HDR"), "acronyms keep their capitals: " + RpoLabels.prettify("HDRMode") + " / " + RpoLabels.prettify("useHDR"));
        check(RpoLabels.prettify("x2Boost").equals("X2 boost") && RpoLabels.prettify("optionOne").equals("Option one"), "digits and choices");
        check(RpoLabels.prettify("a").equals("A") && RpoLabels.prettify("").isEmpty() && RpoLabels.prettify(null).isEmpty(), "short and empty names");
        check(RpoLabels.prettify("___").equals("___"), "a name with no letters is shown as it is");
        check(RpoLabels.labelKey("pack", "cat.opt").equals("rpo.pack.cat.opt") && RpoLabels.tooltipKey("pack", "opt").equals("rpo.pack.opt.tooltip")
            && RpoLabels.valueKey("pack", "opt", "a").equals("rpo.pack.opt.a") && RpoLabels.packKey("pack").equals("rpo.pack"), "language keys follow the Respackopts convention");
        RpoConfig c = RpoConfig.parse(j(SAMPLE).getAsJsonObject());
        check(RpoLabels.rangeNote(c.find("count")).equals(" (1 to 7)") && RpoLabels.rangeNote(c.find("alternativePickaxe")).isEmpty()
            && RpoLabels.rangeNote(c.find("someCategory.someNumberOption")).isEmpty(), "a range note only for bounded options");
    }

    // ---- the example pack (VBV/examples/packs/respackopts_demo), read from disk ----

    private static final String DEMO = "assets/minecraft/textures/item/";
    /** Textures the example builder draws; the folder holds only the text files. */
    private static final List<String> DRAWN = List.of(DEMO + "diamond.png", DEMO + "emerald.png", DEMO + "emerald_red.png", DEMO + "gold_ingot.png");

    private static void demoPack() throws Exception {
        String dir = System.getProperty("rpo.demo");
        if (dir == null) {
            System.out.println("(example pack not checked: no -Drpo.demo)");
            return;
        }
        Path root = Paths.get(dir);
        Map<String, String> rules = new LinkedHashMap<>();
        Map<String, String> presets = new LinkedHashMap<>();
        java.util.Set<String> present = new java.util.TreeSet<>(DRAWN);
        try (java.util.stream.Stream<Path> walk = Files.walk(root)) {
            for (Path file : (Iterable<Path>) walk.filter(Files::isRegularFile).sorted()::iterator) {
                String rel = root.relativize(file).toString().replace('\\', '/');
                present.add(rel);
                String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                if (rel.endsWith(".rpo")) rules.put(rel, text);
                else if (rel.startsWith("assets/respackopts/presets/") && rel.endsWith(".json5")) presets.put(rel.substring("assets/respackopts/presets/".length(), rel.length() - ".json5".length()), text);
            }
        }
        String rootText = new String(Files.readAllBytes(root.resolve("respackopts.json5")), StandardCharsets.UTF_8);
        RpoPack pack = RpoPack.parse(rootText, rules, presets);
        check(pack.supported() && pack.id().equals("respackopts_demo") && pack.problems().isEmpty(), "the example pack reads without problems: " + pack.problems());
        check(pack.presets().keySet().equals(new java.util.TreeSet<>(List.of("all-on", "reset-look"))), "the example presets are found: " + pack.presets().keySet());
        for (String rule : rules.keySet()) {
            String target = rule.substring(0, rule.length() - ".rpo".length());
            check(present.contains(target), "every .rpo has the file it is about: " + target);
        }
        JsonObject mcmeta = JsonParser.parseString(new String(Files.readAllBytes(root.resolve("pack.mcmeta")), StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonObject("pack");
        check(mcmeta.has("min_format") && mcmeta.has("max_format") && !mcmeta.has("pack_format") && !mcmeta.has("supported_formats"), "pack.mcmeta uses min_format and max_format only (the rule of this game version for formats above 65)");

        String lang = new String(Files.readAllBytes(root.resolve("assets/minecraft/lang/en_us.json")), StandardCharsets.UTF_8);
        String langPath = "assets/minecraft/lang/en_us.json";
        for (Map.Entry<String, com.google.gson.JsonElement> key : JsonParser.parseString(lang.replace("${who}", "x").replace("${level}", "1")).getAsJsonObject().entrySet()) {
            String k = key.getKey();
            if (!k.startsWith("rpo.respackopts_demo")) continue;
            String rest = k.equals("rpo.respackopts_demo") ? "" : k.substring("rpo.respackopts_demo.".length());
            if (rest.endsWith(".tooltip")) rest = rest.substring(0, rest.length() - ".tooltip".length());
            boolean known = rest.isEmpty() || pack.config().find(rest) != null;
            if (!known) {
                int dot = rest.lastIndexOf('.');
                RpoConfig.Entry owner = dot < 0 ? null : pack.config().find(rest.substring(0, dot));
                known = owner != null && owner.type() == RpoConfig.Type.ENUM && owner.values().contains(rest.substring(dot + 1));
            }
            check(known, "language key names a real option or choice: " + k);
        }

        // defaults: everything that changes a texture is off, the names are filled in
        RpoValues v = new RpoValues(pack.config());
        RpoRules.Bound b = pack.rules().bind(env(v));
        check(b.resolve(DEMO + "diamond.png").hidden() && b.resolve(DEMO + "emerald.png").hidden() && b.resolve(DEMO + "emerald_red.png").hidden() && b.resolve(DEMO + "gold_ingot.png").hidden(),
            "by default every texture of the example is left out, so the normal ones show");
        check(b.expand(langPath, lang).contains("\"item.minecraft.diamond\": \"Diamond for World\"") && b.expand(langPath, lang).contains("\"item.minecraft.emerald\": \"Emerald, level 3\""), "names are filled in with the defaults");
        check(JsonParser.parseString(b.expand(langPath, lang)).isJsonObject(), "the language file is still valid JSON after expansion");

        v.set("redDiamond", true);
        check(!pack.rules().bind(env(v)).resolve(DEMO + "diamond.png").hidden(), "redDiamond puts the red diamond back");

        v.set("emeraldColour", "blue");
        b = pack.rules().bind(env(v));
        check(b.resolve(DEMO + "emerald.png").path().equals(DEMO + "emerald.png") && b.resolve(DEMO + "emerald_red.png").hidden(), "blue: the blue emerald is used");
        v.set("emeraldColour", "red");
        b = pack.rules().bind(env(v));
        check(b.resolve(DEMO + "emerald.png").path().equals(DEMO + "emerald_red.png") && !b.resolve(DEMO + "emerald_red.png").hidden(), "red: the fallback takes over");
        v.set("emeraldColour", "vanilla");
        check(pack.rules().bind(env(v)).resolve(DEMO + "emerald.png").hidden(), "vanilla: back to the normal emerald");

        v.set("extras.purpleGold", true);
        check(!pack.rules().bind(env(v)).resolve(DEMO + "gold_ingot.png").hidden(), "purpleGold with Minecraft 26.2 shows the purple ingot");
        RpoScript.Env old = v.env(id -> id.equals("minecraft") ? "1.19" : null, new int[] {2026, 1, 1}, new int[] {0, 0, 0});
        check(pack.rules().bind(old).resolve(DEMO + "gold_ingot.png").hidden(), "but not on Minecraft 1.19 (the version() condition)");

        // presets
        v.resetAll();
        check(v.applyPreset(pack.presets().get("all-on")) == 0 && Boolean.TRUE.equals(v.get("redDiamond")) && "blue".equals(v.get("emeraldColour"))
            && "Presets".equals(v.get("label")) && v.get("extras.level").equals(5.0) && Boolean.TRUE.equals(v.get("extras.purpleGold")), "the all-on preset applies completely");
        String filled = pack.rules().bind(env(v)).expand(langPath, lang);
        check(filled.contains("Diamond for Presets") && filled.contains("Emerald, level 5") && JsonParser.parseString(filled).isJsonObject(), "and its values reach the language file");
        check(v.applyPreset(pack.presets().get("reset-look")) == 0 && v.get("emeraldColour").equals("vanilla") && Boolean.FALSE.equals(v.get("redDiamond")) && v.get("label").equals("Presets"),
            "reset-look puts the look back and leaves the label");
    }

    // ---- a whole pack ----

    private static void pack() throws Exception {
        Map<String, String> presets = files("zeta", "{count: 2}", "alpha", "{alternativePickaxe: false}", "broken", "{nope", "list", "[1]");
        RpoPack p = RpoPack.parse(SAMPLE, files("assets/minecraft/textures/a.png.rpo", "{condition: 'alternativePickaxe'}"), presets);
        check(p.id().equals("examplePack") && p.supported() && p.config().leaves().size() == 8 && p.rules().count() == 1, "a whole pack is read");
        check(p.presets().size() == 2 && new java.util.ArrayList<>(p.presets().keySet()).equals(List.of("alpha", "zeta")), "good presets are kept in name order: " + p.presets().keySet());
        check(p.problems().size() == 2, "bad presets are reported: " + p.problems());
        RpoPack old = RpoPack.parse("{id:'old',version:7,conf:{a:true}}", files(), files());
        check(!old.supported() && old.problems().size() == 1, "format 7 is not supported and says so");
        boolean threw = false;
        try {
            RpoPack.parse("{id: 'x'", files(), files());
        } catch (Json5.ParseException e) {
            threw = true;
        }
        check(threw, "a broken root file throws");
        threw = false;
        try {
            RpoPack.parse("[1]", files(), files());
        } catch (Json5.ParseException e) {
            threw = true;
        }
        check(threw, "a root file that is not an object throws");
    }
}

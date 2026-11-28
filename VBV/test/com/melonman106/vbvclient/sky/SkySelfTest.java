package com.melonman106.vbvclient.sky;

import com.melonman106.vbvclient.VBVSky;
import java.util.Map;

/** Plain-JVM checks for {@link VBVSky}. Run with VBV/test/run-sky-core-tests.sh. */
public final class SkySelfTest {
    private SkySelfTest() {}

    static int checks;
    static int failures;

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }

    static void eq(Object expected, Object actual, String what) {
        check(expected == null ? actual == null : expected.equals(actual), what + " (expected " + expected + ", got " + actual + ")");
    }

    static void near(float expected, float actual, String what) {
        check(Math.abs(expected - actual) <= 1.0E-4F, what + " (expected " + expected + ", got " + actual + ")");
    }

    static VBVSky.Layer layer(String text) {
        return layer(text, id -> true);
    }

    static VBVSky.Layer layer(String text, java.util.function.Predicate<String> exists) {
        Map<String, String> props = VBVSky.properties(text);
        return VBVSky.layer("optifine/sky/world0", "sky1", props, exists);
    }

    public static void main(String[] args) {
        properties();
        times();
        sourceResolution();
        defaultsAndBlends();
        fades();
        daysAndWeather();
        turns();

        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) {
            System.exit(1);
        }
    }

    static void properties() {
        Map<String, String> props = VBVSky.properties(
            "\uFEFF# comment\n"
            + "  source = ./sky.png  \n"
            + "blend=Multiply\n"
            + "! another comment\n"
            + "bad line\n"
            + "=empty key\n"
            + "empty=\n"
        );
        eq("./sky.png", props.get("source"), "properties trims the value and the BOM");
        eq("Multiply", props.get("blend"), "properties keeps the value case");
        check(!props.containsKey("bad line"), "properties ignores a line without '='");
        check(!props.containsKey(""), "properties ignores an empty key");
        eq("", props.get("empty"), "properties keeps an empty value");
    }

    static void times() {
        eq(0, VBVSky.time("6:00"), "sunrise is tick 0");
        eq(6000, VBVSky.time("12:00"), "noon is tick 6000");
        eq(12000, VBVSky.time("18:00"), "sunset is tick 12000");
        eq(18000, VBVSky.time("0:00"), "midnight is tick 18000");
        eq(23500, VBVSky.time("05:30"), "5:30 is 23:30 before sunrise");
        eq(-1, VBVSky.time("24:00"), "24:00 is invalid");
        eq(-1, VBVSky.time("noon"), "a word is invalid");
        eq(-1, VBVSky.time("12:60"), "minute 60 is invalid");
    }

    static void sourceResolution() {
        eq(
            "minecraft:optifine/sky/world0/sky1.png",
            VBVSky.source("optifine/sky/world0", "sky1", null, id -> true),
            "default source is next to the properties file"
        );
        eq(
            "minecraft:optifine/sky/clouds.png",
            VBVSky.source("optifine/sky/world0", "sky1", "~/sky/clouds", id -> true),
            "~/ is under optifine/"
        );
        eq(
            "minecraft:optifine/sky/world0/stars.png",
            VBVSky.source("optifine/sky/world0", "sky1", "./stars", id -> true),
            "./ is next to the properties file"
        );
        eq(
            "mysky:sky/blue.png",
            VBVSky.source("optifine/sky/world0", "sky1", "mysky:sky/blue", id -> true),
            "an explicit namespace is kept"
        );
        eq(
            "minecraft:sky/day.png",
            VBVSky.source("optifine/sky/world0", "sky1", "sky/day", id -> true),
            "a bare path is relative to assets/minecraft first"
        );
        eq(
            "minecraft:optifine/sky/world0/clouds.png",
            VBVSky.source(
                "optifine/sky/world0", "sky1", "clouds", id -> id.equals("minecraft:optifine/sky/world0/clouds.png")
            ),
            "a bare path can also sit next to the properties file"
        );
        eq(
            "minecraft:textures/sky/day.png",
            VBVSky.source("optifine/sky/world0", "sky1", "sky/day", id -> id.equals("minecraft:textures/sky/day.png")),
            "a bare path falls back to the textures folder"
        );
        eq(null, VBVSky.source("optifine/sky/world0", "sky1", "../../secret", id -> true), ".. is rejected");
        eq(null, VBVSky.source("optifine/sky/world0", "sky1", null, id -> false), "a missing default texture rejects the layer");
    }

    static void defaultsAndBlends() {
        VBVSky.Layer layer = layer("");
        check(layer != null, "an empty properties file is a layer with the default source");
        if (layer == null) {
            return;
        }
        eq(VBVSky.Blend.ADD, layer.blend, "add is the default blend");
        eq(null, layer.fade, "no fade times means always full brightness");
        near(1.0F, layer.brightness(1234L), "a layer without fades is always bright");
        check(layer.rotate, "rotation is on by default");
        near(1.0F, layer.speed, "speed is 1 by default");
        near(0.0F, layer.axisX, "default axis x");
        near(0.0F, layer.axisY, "default axis y");
        near(1.0F, layer.axisZ, "default axis z is south");
        eq(8, layer.daysLoop, "daysLoop defaults to 8");
        check(layer.clear && !layer.rain && !layer.thunder, "weather defaults to clear alone");

        eq(VBVSky.Blend.ALPHA, layer("blend=alpha").blend, "blend is case-insensitive");
        eq(VBVSky.Blend.SCREEN, layer("blend=SCREEN").blend, "blend value case does not matter");
        check(layer("blend=lighten") == null, "an unknown blend rejects the layer");

        VBVSky.Layer rotated = layer("rotate=false\nspeed=0.5\naxis=0 2 0");
        check(!rotated.rotate, "rotate=false turns rotation off");
        near(0.5F, rotated.speed, "speed is parsed");
        near(1.0F, rotated.axisY, "axis is normalised");

        VBVSky.Layer badAxis = layer("axis=0 0 0");
        near(0.0F, badAxis.axisX, "a zero axis falls back to x");
        near(1.0F, badAxis.axisZ, "a zero axis falls back to south");
    }

    static void fades() {
        VBVSky.Layer night = layer("startFadeIn=18:00\nendFadeIn=20:00\nendFadeOut=6:00");
        check(night.fade != null, "complete fade times make a fade");
        near(0.0F, night.brightness(12000), "18:00 is the start of the fade in");
        near(0.5F, night.brightness(13000), "19:00 is halfway into the fade in");
        near(1.0F, night.brightness(18000), "midnight is fully in");
        near(0.5F, night.brightness(23000), "5:00 is halfway out (fade out starts at 4:00)");
        near(0.0F, night.brightness(0), "6:00 is fully out again");
        near(0.0F, night.brightness(6000), "noon is out");
        near(0.5F, night.brightness(24000L * 3 + 13000), "the fade repeats every day");

        VBVSky.Layer explicit = layer("startFadeIn=6:00\nendFadeIn=7:00\nstartFadeOut=10:00\nendFadeOut=14:00\nblend=alpha");
        near(0.75F, explicit.brightness(5000), "an explicit startFadeOut is kept (11:00 is a quarter out)");

        VBVSky.Layer noFade = layer("fade=false\nstartFadeIn=18:00\nendFadeIn=20:00\nendFadeOut=6:00");
        eq(null, noFade.fade, "fade=false drops the fade times");
        near(1.0F, noFade.brightness(6000), "fade=false keeps the layer at full brightness");

        VBVSky.Layer bad = layer("startFadeIn=25:00\nendFadeIn=26:00\nendFadeOut=6:00");
        eq(null, bad.fade, "an invalid time drops the fade");
        near(1.0F, bad.brightness(0), "a layer with a broken fade stays visible");

        VBVSky.Layer replace = layer("startFadeIn=18:00\nendFadeIn=20:00\nendFadeOut=6:00\nblend=replace");
        near(1.0F, replace.brightness(13000), "replace is full once its fade is above 0");
        near(0.0F, replace.brightness(6000), "replace is off while its fade is 0");

        VBVSky.Layer noOut = layer("startFadeIn=6:00\nendFadeIn=8:00\nendFadeOut=20:00");
        near(0.5F, noOut.brightness(13000), "the derived fade out lasts as long as the fade in");
    }

    static void daysAndWeather() {
        VBVSky.Layer days = layer("days=0 2-3\ndaysLoop=4");
        check(days.shows(100, false, false), "day 0 shows");
        check(!days.shows(24_100, false, false), "day 1 is not listed");
        check(days.shows(48_100, false, false), "day 2 is listed");
        check(days.shows(72_100, false, false), "day 3 is listed");
        check(days.shows(96_100, false, false), "the loop repeats at day 4");
        check(days.shows(96_000L * 2 + 100, false, false), "the loop keeps repeating");

        VBVSky.Layer rain = layer("weather=rain");
        check(!rain.shows(0, false, false), "a rain layer is hidden in clear weather");
        check(rain.shows(0, true, false), "a rain layer shows in rain");
        check(!rain.shows(0, true, true), "thunder is its own weather");

        VBVSky.Layer storm = layer("weather=rain thunder");
        check(storm.shows(0, true, false), "a rain+thunder layer shows in rain");
        check(storm.shows(0, false, true), "a rain+thunder layer shows in thunder");
        check(!storm.shows(0, false, false), "a rain+thunder layer is hidden when clear");
    }

    static void turns() {
        VBVSky.Layer layer = layer("");
        near(0.0F, layer.turns(6000), "noon is turn 0");
        near(0.25F, layer.turns(12000), "sunset is a quarter turn");
        near(0.5F, layer.turns(18000), "midnight is half a turn");
        near(0.75F, layer.turns(0), "sunrise is three quarters of a turn");

        VBVSky.Layer slow = layer("speed=0.5");
        near(0.0F, slow.turns(6000), "half speed starts at noon");
        near(0.5F, slow.turns(30000), "half speed is half a turn on the next noon");
        near(0.625F, slow.turns(36000), "half speed carries the extra quarter turn");
        near(0.75F, layer("speed=-1").turns(12000), "a negative speed turns the other way");

        near(0.5F, layer("").turns(6000, 0.5F), "the sun's actual turn is used when supplied");
        near(0.0F, layer("rotate=false").turns(12000), "rotate=false never turns");
    }
}

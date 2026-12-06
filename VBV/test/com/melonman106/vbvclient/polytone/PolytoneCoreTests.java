package com.melonman106.vbvclient.polytone;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.melonman106.vbvclient.VBVPolytoneBiomes;
import com.melonman106.vbvclient.VBVPolytoneCore;
import com.melonman106.vbvclient.VBVPolytoneMeta;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Plain-JVM checks for the Polytone pack parser and its sampler expressions. */
public final class PolytoneCoreTests {
    private static int checks;
    private static int failed;

    private PolytoneCoreTests() {}

    public static void main(String[] args) {
        colors();
        colorsJson();
        materials();
        ids();
        fileIds();
        targets();
        compounds();
        expressions();
        colormaps();
        implicitTints();
        pngs();
        biomeAndModifiers();
        dimensionRemovals();
        dimensionGroups();
        modloaded();
        System.out.println(checks + " checks, " + failed + " failed");
        if (failed != 0) System.exit(1);
    }

    // ------------------------------------------------------------------------------------------------

    private static void colors() {
        eq(0xFFFF00FF, VBVPolytoneCore.color("#ff00ff"), "#rrggbb is opaque");
        eq(0xFFFF00FF, VBVPolytoneCore.color("0xff00ff"), "0x hex is opaque");
        eq(0xFF62803D, VBVPolytoneCore.color("62803d"), "bare hex with letters");
        eq(777, VBVPolytoneCore.color("777"), "bare digits stay decimal");
        eq(0, VBVPolytoneCore.color("0"), "zero is a colour");
        eq(-1, VBVPolytoneCore.color("-1"), "minus one is white");
        eq(23532, VBVPolytoneCore.color(" 23532 "), "surrounding space is trimmed");
        eq(0x220000FF, VBVPolytoneCore.color("220000ff"), "eight hex digits keep their alpha");
        eq(0x7FFFFFFF, VBVPolytoneCore.color("7fffffff"), "eight bare hex digits");
        eq(null, VBVPolytoneCore.color("sparkle"), "a word is not a colour");
        eq(null, VBVPolytoneCore.color(""), "empty text");
        eq(null, VBVPolytoneCore.color("123456789"), "more than eight characters");

        String properties = """
            # a comment
            ! another comment
            map.grass = 62803d
              MAP.SAND= 16247203
            dye.white = 0

            particle.minecraft:portal = 23223
            broken line without a separator
            map.none = not-a-colour
            """;
        Map<String, Integer> parsed = VBVPolytoneCore.properties(properties);
        eq(0xFF62803D, parsed.get("map.grass"), "properties hex");
        eq(16247203, parsed.get("map.sand"), "properties key is lower-cased and trimmed");
        eq(0, parsed.get("dye.white"), "decimal zero");
        eq(null, parsed.get("map.none"), "a bad value is left out");
        eq(4, parsed.size(), "only the four readable lines");
    }

    private static void colorsJson() {
        JsonObject json = obj("""
            {
              "map": { "grass": "62803d", "sand": 16247203 },
              "dye": { "white": { "firework": "04343", "text": 8 } },
              "entity_shadows": false,
              "biome_colors": { "grass": "my_pack:grass_color" },
              "text": { "splash": "0x00ff22" }
            }
            """);
        Map<String, Integer> colors = VBVPolytoneCore.colors(json);
        eq(0xFF62803D, colors.get("map.grass"), "nested map colour");
        eq(16247203, colors.get("map.sand"), "nested number");
        eq(4343, colors.get("dye.white.firework"), "a bare digit string is decimal");
        eq(8, colors.get("dye.white.text"), "small decimal");
        eq(null, colors.get("entity_shadows"), "booleans are not colours");
        eq(null, colors.get("biome_colors.grass"), "a colormap reference is not a colour");
        eq(0xFF00FF22, colors.get("text.splash"), "0x hex");
    }

    private static void materials() {
        eq("grass", VBVPolytoneCore.material(1), "id 1");
        eq("glow_lichen", VBVPolytoneCore.material(61), "last material");
        eq(null, VBVPolytoneCore.material(62), "past the table");
        eq(null, VBVPolytoneCore.material(-1), "negative id");
        eq(1, VBVPolytoneCore.materialId("grass"), "name to id");
        eq(30, VBVPolytoneCore.materialId("minecraft:gold"), "namespaced name to id");
        eq(30, VBVPolytoneCore.materialId(" GOLD "), "case and space are ignored");
        eq(-1, VBVPolytoneCore.materialId("sparkle"), "unknown name");

        Map<String, Integer> colors = Map.of("map.grass", 0xFF00FF00);
        eq(0xFF00FF00, VBVPolytoneCore.mapColor(colors, 1), "palette override");
        eq(null, VBVPolytoneCore.mapColor(colors, 2), "no override");
        eq(null, VBVPolytoneCore.mapColor(colors, 99), "unknown material");
    }

    private static void ids() {
        eq("minecraft:stone", VBVPolytoneCore.id("stone"), "default namespace");
        eq("minecraft:stone", VBVPolytoneCore.id("Minecraft:Stone"), "case is normalised");
        eq("my_pack:block/some_stone", VBVPolytoneCore.id("my_pack:block/some_stone"), "slashed path");
        eq(null, VBVPolytoneCore.id("my pack:stone"), "space in the namespace");
        eq(null, VBVPolytoneCore.id(""), "empty");
        eq(null, VBVPolytoneCore.id(null), "null");
        eq(null, VBVPolytoneCore.id("pack:Ünicode"), "non-ascii path");
    }

    private static void targets() {
        VBVPolytoneCore.Targets implicit = VBVPolytoneCore.targets(obj("{}"), "dirt");
        eq(List.of("minecraft:dirt"), implicit.ids(), "the file name is the target");
        eq(0, implicit.tags().size(), "no tags");

        VBVPolytoneCore.Targets explicit = VBVPolytoneCore.targets(obj("""
            { "targets": ["minecraft:stone", "#minecraft:leaves", "bad target", "my_pack:x"] }
            """), "dirt");
        eq(List.of("minecraft:stone", "my_pack:x"), explicit.ids(), "explicit ids");
        eq(List.of("minecraft:leaves"), explicit.tags(), "tags are reported separately");
        eq(List.of("bad target"), explicit.rejected(), "an invalid target is reported");

        VBVPolytoneCore.Targets single = VBVPolytoneCore.targets(obj("{ \"targets\": \"#minecraft:logs\" }"), null);
        eq(List.of("minecraft:logs"), single.tags(), "a tag string");
        eq(0, single.ids().size(), "a tag is not an id");

        VBVPolytoneCore.Targets none = VBVPolytoneCore.targets(obj("{}"), null);
        eq(0, none.ids().size(), "nothing implicit");
    }

    private static void compounds() {
        eq(true, VBVPolytoneCore.compound(obj("{ \"0\": 77777, \"1\": \"minecraft:grass_color\", \"-1\": 1 }")),
            "numeric keys are a compound");
        eq(false, VBVPolytoneCore.compound(obj("{ \"x_axis\": 0, \"y_axis\": 0 }")), "axes are a single colormap");
        eq(false, VBVPolytoneCore.compound(obj("{}")), "empty");
        eq(false, VBVPolytoneCore.compound(obj("{ \"0\": 1, \"9\": 2 }")), "tint 9 is out of range");

        Map<Integer, com.google.gson.JsonElement> entries =
            VBVPolytoneCore.compoundEntries(obj("{ \"1\": 2, \"-1\": \"minecraft:grass_color\" }"));
        eq(2, entries.size(), "both entries");
        eq(2, entries.get(1).getAsInt(), "tint 1");
        eq("minecraft:grass_color", entries.get(-1).getAsString(), "all tints");
    }

    private static void expressions() {
        eq(7.0, eval("1+2*3", new Env()), "precedence");
        eq(9.0, eval("(1+2)*3", new Env()), "parentheses");
        eq(-4.0, eval("-(2+2)", new Env()), "unary minus");
        eq(512.0, eval("2^3^2", new Env()), "power is right-associative");
        eq(1.0, eval("5 % 2", new Env()), "remainder");
        eq(0.0, eval("sin(0)", new Env()), "sin");
        eq(1.0, eval("cos(0)", new Env()), "cos");
        eq(3.0, eval("abs(-3)", new Env()), "abs");
        eq(2.0, eval("floor(2.9)", new Env()), "floor");
        eq(3.0, eval("ceil(2.1)", new Env()), "ceil");
        eq(2.0, eval("round(2.4)", new Env()), "round");
        eq(4.0, eval("sqrt(16)", new Env()), "sqrt");
        eq(8.0, eval("pow(2,3)", new Env()), "pow");
        eq(1.0, eval("min(3,1,2)", new Env()), "min is variadic");
        eq(4.0, eval("max(3,1,4)", new Env()), "max is variadic");
        eq(1.0, eval("clamp(5,0,1)", new Env()), "clamp high");
        eq(0.0, eval("clamp(-5,0,1)", new Env()), "clamp low");
        eq(15.0, eval("lerp(10,20,0.5)", new Env()), "lerp");
        eq(Math.PI, eval("pi", new Env()), "pi");

        Env env = new Env();
        eq(3.5, eval("o.x", env), "o.x");
        eq(-2.0, eval("o.y", env), "o.y");
        eq(7.0, eval("o.z", env), "o.z");
        eq(0.25, eval("o.temperature", env), "o.temperature");
        eq(0.75, eval("o.downfall", env), "o.downfall");
        eq(0.25, eval("temperature", env), "bare temperature sampler");
        eq(0.75, eval("downfall", env), "bare downfall sampler");
        eq(0.0, eval("zero", env), "zero sampler");
        eq(1.0, eval("one", env), "one sampler");
        eq(1.0, eval("y_level", new Env(0.0D, 200.0D)), "y_level is clamped");
        eq(0.5, eval("y_level", new Env(0.0D, 64.0D)), "y_level maps 64 to 0.5");
        eq(5.0, eval("o.blockStateValue('age')", new Env()), "state value, single quotes");
        eq(5.0, eval("o.blockStateValue(\"age\")", new Env()), "state value, double quotes");
        eq(Double.NaN, eval("o.blockStateValue('missing')", new Env()), "a missing property is NaN");

        eq(true, expr("temperature").usesBiome(), "temperature needs a biome");
        eq(false, expr("o.x").usesBiome(), "position does not need a biome");
        eq(true, expr("o.blockStateValue('age')").usesPosition(), "a state value needs the block");
        eq(true, expr("o.blockStateValue('age')").usesProperty(), "a state value depends on the property");
        eq(false, expr("o.x").usesProperty(), "a position does not depend on a property");
        eq(false, expr("0.5").usesPosition(), "a constant needs nothing");

        rejects("r.rand()", "random functions are not reproducible");
        eq(0.0, eval("g.time", new Env()), "global time is supported");
        eq(0.0, eval("noise(0,0)", new Env()), "noise is supported");
        eq(1.0, eval("(PLAYER_Y <= 57)", new Env()), "comparisons are supported");
        eq(2.0, eval("(PLAYER_Y <= 57) * 2", new Env()), "comparisons compose with arithmetic");
        eq(1.0, eval("RAIN == 0 ? 1 : 0", new Env()), "conditionals are supported");
        rejects("biome_id", "bare biome ids need a biome_id_mapper");
        rejects("unknown(1)", "unknown functions are rejected");
        rejects("sin()", "a function needs an argument");
        rejects("clamp(1,2)", "clamp needs three arguments");
        rejects("(1+2", "an unclosed parenthesis is rejected");
        rejects("1 +", "a trailing operator is rejected");
    }

    private static void fileIds() {
        eq("davidparticles:pollen", VBVPolytoneCore.fileId("davidparticles:polytone/custom_particles/pollen.json"),
            "fileId uses namespace and filename");
        eq("config:rain_fx", VBVPolytoneCore.fileId("config:polytone/config_entries/rain_fx.json"),
            "fileId keeps the overlay namespace");
    }

    private static void implicitTints() {
        String base = "minecraft:polytone/block_modifiers/foo";
        eq(List.of(-1), VBVPolytoneCore.implicitTints(Set.of(base + ".png"), base, 8),
            "a plain implicit texture is one rule");
        eq(List.of(0, 2), VBVPolytoneCore.implicitTints(Set.of(base + "_0.png", base + "_2.png"), base, 8),
            "only the tinted textures that exist");
        eq(List.of(-1, 0), VBVPolytoneCore.implicitTints(Set.of(base + ".png", base + "_0.png"), base, 8),
            "a plain and a tinted texture");
        eq(List.of(), VBVPolytoneCore.implicitTints(Set.of(base + "_9.png"), base, 8),
            "an out-of-range tint is ignored");
    }

    private static void dimensionGroups() {
        VBVPolytoneBiomes.Rule rule = VBVPolytoneBiomes.parse(
            "pack:polytone/biome_modifiers/overworld.json", obj("""
                { "attributes_modifiers": {
                    "base": { "minecraft:visual/fog_color": "#112233" },
                    "rain": { "visual/sky_color": { "argument": "REMOVE" } },
                    "thunder": { "visual/sunrise_sunset_color": "#00000000" },
                    "post_process": { "visual/cloud_height": "70" }
                } }
                """));
        eq(List.of("pack:overworld"), rule.targets, "the file name is the default target");
        eq("#112233", rule.get("base", "visual/fog_color").get(0).argument, "base group");
        eq(true, rule.get("rain", "visual/sky_color").get(0).remove, "REMOVE marker");
        eq("#00000000", rule.get("thunder", "visual/sunrise_sunset_color").get(0).argument,
            "transparent sunrise override");
        eq("70", rule.get("post_process", "visual/cloud_height").get(0).argument, "post process group");
        VBVPolytoneBiomes.Rule flat = VBVPolytoneBiomes.parse(
            "pack:polytone/biome_modifiers/flat.json",
            obj("{ \"attributes_modifiers\": { \"minecraft:visual/sky_color\": \"#010203\" } }"));
        eq("#010203", flat.get("visual/sky_color").get(0).argument, "an ungrouped map is the base group");
    }

    private static void modloaded() {
        eq(true, VBVPolytoneMeta.loaded("polytone"), "polytone is built into the client");
        eq(false, VBVPolytoneMeta.loaded("minecraft:optifine"), "OptiFine is not claimed");
        eq(false, VBVPolytoneMeta.loaded("iris"), "Iris is not present");
        eq(true, VBVPolytoneMeta.condition(JsonParser.parseString("\"modloaded('polytone')\"")),
            "a conditional overlay can ask for polytone");
    }

    private static void dimensionRemovals() {
        JsonObject groups = obj("""
            { "rain": { "minecraft:visual/sky_color": "REMOVE",
                        "visual/fog_color": { "argument": "REMOVE" },
                        "visual/sunrise_sunset_color": "#00000000" },
              "thunder": { "visual/sky_light_factor": "remove" } }
            """);
        eq(Set.of("visual/sky_color", "visual/fog_color"), VBVPolytoneBiomes.removed(groups, "rain"),
            "rain REMOVE accepts a value and an argument");
        eq(Set.of("visual/sky_light_factor"), VBVPolytoneBiomes.removed(groups, "thunder"),
            "thunder REMOVE is case-insensitive");
        eq(Set.of(), VBVPolytoneBiomes.removed(groups, "base"), "a missing weather group removes nothing");
        Set<String> target = Set.of("minecraft:overworld");
        eq(true, VBVPolytoneBiomes.removes(target, Set.of("visual/sky_color"), Set.of(),
            "minecraft:overworld", true, false, "visual/sky_color"), "rain removal matches the overworld");
        eq(true, VBVPolytoneBiomes.removes(target, Set.of(), Set.of("visual/sky_color"),
            "minecraft:overworld", false, true, "visual/sky_color"), "thunder removal applies while thundering");
        eq(false, VBVPolytoneBiomes.removes(target, Set.of(), Set.of("visual/sky_color"),
            "minecraft:overworld", true, false, "visual/sky_color"), "thunder removal does not leak into rain");
        eq(false, VBVPolytoneBiomes.removes(target, Set.of("visual/sky_color"), Set.of(),
            "minecraft:the_nether", true, false, "visual/sky_color"), "a different dimension keeps vanilla weather");
    }

    private static void colormaps() {
        // 4 columns by 2 rows, every pixel distinct. x 1 -> left, y 1 -> top.
        int[] pixels = new int[8];
        for (int row = 0; row < 2; row++) {
            for (int column = 0; column < 4; column++) {
                pixels[row * 4 + column] = 0xFF000000 | (row << 8) | column;
            }
        }
        VBVPolytoneCore.Colormap defaults = VBVPolytoneCore.colormap(obj("{}"));
        eq(0xFF000000, VBVPolytoneCore.sample(defaults, pixels, 4, 2, Env.biome(1.0D, 1.0D), 0x12345678),
            "temperature 1 and downfall 1 pick the top-left pixel");
        eq(0xFF000103, VBVPolytoneCore.sample(defaults, pixels, 4, 2, Env.biome(0.0D, 0.0D), 0x12345678),
            "0/0 picks the bottom-right pixel");
        eq(0xFF000102, VBVPolytoneCore.sample(defaults, pixels, 4, 2, Env.biome(0.5D, 0.0D), 0x12345678),
            "0.5 rounds to column 2 at width 4");

        VBVPolytoneCore.Colormap floored = VBVPolytoneCore.colormap(obj("{ \"x_axis\": 0.25, \"y_axis\": 0, \"rounds\": false }"));
        eq(0xFF000103, VBVPolytoneCore.sample(floored, pixels, 4, 2, new Env(), 0),
            "without rounding the pixel below is used");

        VBVPolytoneCore.Colormap triangular = VBVPolytoneCore.colormap(obj("""
            { "x_axis": 0.5, "y_axis": 1, "triangular": true }
            """));
        eq(0xFF000102, VBVPolytoneCore.sample(triangular, pixels, 4, 2, new Env(), 0),
            "triangular multiplies y by x, so 0.5/1 lands halfway down");

        VBVPolytoneCore.Colormap transparent = VBVPolytoneCore.colormap(obj("{ \"x_axis\": 0, \"y_axis\": 0 }"));
        int[] clear = new int[8];
        eq(0x99ABCDEF, VBVPolytoneCore.sample(transparent, clear, 4, 2, new Env(), 0x99ABCDEF),
            "a transparent pixel falls back to the original colour");
        eq(0x44AABBCC, VBVPolytoneCore.defaultColor(
            VBVPolytoneCore.colormap(obj("{ \"default_color\": \"#44aabbcc\" }")), pixels, 4, 2),
            "default_color wins for the world-less case");
        int[] centre = new int[8];
        centre[1 * 4 + 2] = 0xFF334455;
        eq(0xFF334455, VBVPolytoneCore.defaultColor(
            VBVPolytoneCore.colormap(obj("{}")), centre, 4, 2), "the centre pixel is the default");
        eq(0xFFFFFFFF, VBVPolytoneCore.defaultColor(
            VBVPolytoneCore.colormap(obj("{}")), clear, 4, 2), "a transparent centre is white");
        eq(-7, VBVPolytoneCore.sample(VBVPolytoneCore.colormap(obj("{}")), null, 0, 0, null, -7),
            "no texture returns the fallback");

        eq(true, defaults.usesBiome(), "the default axes read the biome");
        eq(true, VBVPolytoneCore.colormap(obj("{ \"x_axis\": \"temperature\" }")).usesBiome(), "biome sampler");
        eq(true, VBVPolytoneCore.colormap(obj("{ \"x_axis\": \"o.x\" }")).usesPosition(), "x uses the position");

        rejectsColormap("{ \"x_axis\": \"r.noise(o.x)\" }");
        rejectsColormap("{ \"color_modifier\": { \"red\": 0.5 } }");
        rejectsColormap("{ \"fallback_colormap\": \"my_pack:other\" }");
        rejectsColormap("{ \"biomes\": { \"minecraft:forest\": \"minecraft:grass_color\" } }");
        acceptsColormap("{ \"texture_size\": \"16\" }");
        int[] biomePixels = new int[16];
        for (int i = 0; i < 16; i++) biomePixels[i] = 0xFF000000 | i;
        VBVPolytoneCore.Colormap biomeMap = VBVPolytoneCore.colormap(obj("""
            { "x_axis": "biome_id", "y_axis": 0,
              "biome_id_mapper": { "minecraft:forest": 0, "minecraft:desert": 8, "texture_size": 16 } }
            """));
        eq(0xFF000000, VBVPolytoneCore.sample(biomeMap, biomePixels, 16, 1, new Env(0, 0, 0, 0, 0, "minecraft:forest"), 0),
            "biome_id_mapper column 0");
        eq(0xFF000008, VBVPolytoneCore.sample(biomeMap, biomePixels, 16, 1, new Env(0, 0, 0, 0, 0, "minecraft:desert"), 0),
            "biome_id_mapper column 8");
        acceptsColormap("{ \"fallback_colormap\": \"original\" }");
        eq(true, VBVPolytoneCore.colormap(obj("{ \"x_axis\": \"o.blockStateValue('age')\" }")).usesProperty(),
            "a colormap can depend on a property");
        eq(false, VBVPolytoneCore.colormap(obj("{ \"x_axis\": 0.5 }")).triangular(), "triangular defaults off");
        eq(true, VBVPolytoneCore.colormap(obj("{ \"x_axis\": 0.5 }")).rounds(), "rounds defaults on");
        eq(false, VBVPolytoneCore.colormap(obj("{ \"x_axis\": 0.5, \"rounds\": false }")).rounds(),
            "rounds can be turned off");
    }

    private static void pngs() {
        eq(256, VBVPolytoneCore.pngSize(pngHeader(256, 128))[0], "PNG width");
        eq(128, VBVPolytoneCore.pngSize(pngHeader(256, 128))[1], "PNG height");
        eq(null, VBVPolytoneCore.pngSize(null), "null bytes");
        eq(null, VBVPolytoneCore.pngSize(new byte[10]), "too short");
        byte[] wrong = pngHeader(16, 16);
        wrong[0] = 0;
        eq(null, VBVPolytoneCore.pngSize(wrong), "wrong signature");
        eq(null, VBVPolytoneCore.pngSize(pngHeader(0, 16)), "zero width");
        eq(null, VBVPolytoneCore.pngSize(pngHeader(20000, 16)), "too wide");
        byte[] wrongType = pngHeader(16, 16);
        wrongType[12] = 'X';
        eq(null, VBVPolytoneCore.pngSize(wrongType), "not an IHDR chunk");
    }

    private static void biomeAndModifiers() {
        JsonObject root = obj("""
            {
              "biome_colors": {
                "grass": "my_pack:grass_color",
                "foliage": 1193046,
                "water": { "x_axis": 0.5 },
                "dry_foliage": "#445566",
                "sky": "ignored"
              }
            }
            """);
        Map<String, com.google.gson.JsonElement> biome = VBVPolytoneCore.biomeColors(root);
        eq(4, biome.size(), "the four biome functions, not sky");
        eq("my_pack:grass_color", biome.get("grass").getAsString(), "grass reference");
        eq(1193046, biome.get("foliage").getAsInt(), "foliage colour");

        eq("gold", VBVPolytoneCore.mapColorName(obj("{ \"map_color\": \"gold\" }")), "map colour name");
        eq("plant", VBVPolytoneCore.mapColorName(obj("{ \"map_color\": \"minecraft:plant\" }")), "namespaced name");
        eq(null, VBVPolytoneCore.mapColorName(obj("{ \"map_color\": \"sparkle\" }")), "unknown name");
        eq(null, VBVPolytoneCore.mapColorName(obj("{ \"map_color\": 1234 }")), "a number is not a name");
        eq(null, VBVPolytoneCore.mapColorName(obj("{}")), "no map colour");
    }

    // ------------------------------------------------------------------------------------------------

    private static final class Env implements VBVPolytoneCore.Env {
        private final double x;
        private final double y;
        private final double z;
        private final double temperature;
        private final double downfall;
        private final String biomeId;

        Env() {
            this(3.5D, -2.0D);
        }

        Env(double x, double y) {
            this(x, y, 7.0D, 0.25D, 0.75D);
        }

        Env(double x, double y, double z) {
            this(x, y, z, 0.25D, 0.75D);
        }

        Env(double x, double y, double z, double temperature, double downfall) {
            this(x, y, z, temperature, downfall, null);
        }

        Env(double x, double y, double z, double temperature, double downfall, String biomeId) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.temperature = temperature;
            this.downfall = downfall;
            this.biomeId = biomeId;
        }

        static Env biome(double temperature, double downfall) {
            return new Env(0.0D, 0.0D, 0.0D, temperature, downfall);
        }

        public double x() {
            return x;
        }

        public double y() {
            return y;
        }

        public double z() {
            return z;
        }

        public double temperature() {
            return temperature;
        }

        public double downfall() {
            return downfall;
        }

        public double property(String name) {
            return "age".equals(name) ? 5.0D : Double.NaN;
        }

        public String biomeId() {
            return biomeId;
        }
    }

    private static VBVPolytoneCore.Expr expr(String text) {
        return VBVPolytoneCore.expr(text);
    }

    private static double eval(String text, VBVPolytoneCore.Env env) {
        return VBVPolytoneCore.expr(text).eval(env);
    }

    private static JsonObject obj(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static byte[] pngHeader(int width, int height) {
        byte[] data = new byte[33];
        data[0] = (byte) 0x89;
        data[1] = 'P';
        data[2] = 'N';
        data[3] = 'G';
        data[4] = 0x0D;
        data[5] = 0x0A;
        data[6] = 0x1A;
        data[7] = 0x0A;
        data[8] = 0;
        data[9] = 0;
        data[10] = 0;
        data[11] = 13;
        data[12] = 'I';
        data[13] = 'H';
        data[14] = 'D';
        data[15] = 'R';
        intAt(data, 16, width);
        intAt(data, 20, height);
        return data;
    }

    private static void intAt(byte[] data, int offset, int value) {
        data[offset] = (byte) (value >>> 24);
        data[offset + 1] = (byte) (value >>> 16);
        data[offset + 2] = (byte) (value >>> 8);
        data[offset + 3] = (byte) value;
    }

    private static void rejects(String expression, String why) {
        try {
            VBVPolytoneCore.expr(expression);
            fail("expression '" + expression + "' should have been rejected (" + why + ")");
        } catch (IllegalArgumentException expected) {
            pass();
        }
    }

    private static void rejectsColormap(String json) {
        try {
            VBVPolytoneCore.colormap(obj(json));
            fail("colormap " + json + " should have been rejected");
        } catch (IllegalArgumentException expected) {
            pass();
        }
    }

    private static void acceptsColormap(String json) {
        try {
            VBVPolytoneCore.colormap(obj(json));
            pass();
        } catch (IllegalArgumentException unexpected) {
            fail("colormap " + json + " should be accepted: " + unexpected.getMessage());
        }
    }

    private static void eq(Object expected, Object actual, String message) {
        if (expected == null ? actual == null : expected.equals(actual)) {
            pass();
        } else {
            fail(message + ": expected <" + expected + "> but was <" + actual + ">");
        }
    }

    private static void pass() {
        checks++;
    }

    private static void fail(String message) {
        checks++;
        failed++;
        System.out.println("FAIL: " + message);
    }
}
